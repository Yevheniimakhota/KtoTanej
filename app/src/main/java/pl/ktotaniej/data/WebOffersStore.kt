package pl.ktotaniej.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException

/** Źródło promocji jednej sieci. */
interface OfferProvider {
    val storeId: String

    /** Po jakim czasie pobieramy oferty ponownie (plik ofert z serwera – częściej, strona sieci – rzadziej). */
    val maxAgeMs: Long get() = WebOffersStore.MAX_AGE_MS

    suspend fun fetch(): List<WebOffer>

    /** Promocje bez ceny jednego produktu (tylko z pliku ofert). */
    suspend fun fetchDeals(): List<Deal> = emptyList()
}

/**
 * Lidl: strona „Żywność i napoje” i pierwsze strony kategorii spożywczych (ok. 10 zapytań co kilka godzin,
 * po kolei, z przerwami). Zgodnie z robots.txt nie pobieramy kolejnych stron (`?offset=`).
 */
class LidlProvider(private val client: OkHttpClient, private val pauseMs: Long = 600) : OfferProvider {
    override val storeId = LidlParser.STORE_ID

    override suspend fun fetch(): List<WebOffer> {
        val offers = LinkedHashMap<String, WebOffer>()
        val start = get(LidlParser.BASE + LidlParser.START_PATH)
        start?.let { html -> LidlParser.parsePage(html, null).forEach { offers.putIfAbsent(it.id, it) } }
        val categories = start?.let(LidlParser::categoryLinks).orEmpty().ifEmpty { LidlParser.DEFAULT_CATEGORY_PATHS }
        var failed: IOException? = null
        for ((path, name) in categories) {
            delay(pauseMs)
            val html = try {
                get(LidlParser.BASE + path)
            } catch (e: IOException) {
                failed = e
                null
            } ?: continue
            // ta sama oferta bywa na stronie startowej i w kategorii – zostawiamy wersję z kategorią
            LidlParser.parsePage(html, name).forEach { offers[it.id] = it }
        }
        if (offers.isEmpty()) throw failed ?: IOException("Brak ofert na stronie")
        return offers.values.toList()
    }

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("Accept", "text/html")
            .header("Accept-Language", "pl-PL,pl;q=0.9")
            .build()
        client.newCall(request).execute().use { r ->
            when {
                r.code == 404 -> null
                !r.isSuccessful -> throw IOException("HTTP ${r.code}")
                else -> r.body?.string()
            }
        }
    }
}

/**
 * Pobrane promocje sklepów, zapisane w osobnym pliku (to pamięć podręczna, nie dane użytkownika).
 * Odświeżanie: przy starcie i powrocie do aplikacji, jeśli dane są z poprzedniego dnia albo starsze niż
 * [OfferProvider.maxAgeMs]; sieć bez ofert (np. dopiero dodana do pliku ofert) sprawdzamy znowu po [RETRY_MS].
 * Listy gazetek pobieramy najwyżej co [MAX_AGE_MS] (raz dziennie po północy też).
 */
class WebOffersStore(
    private val file: File,
    private val providers: List<OfferProvider>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val flyerProviders: List<FlyerProvider> = emptyList(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private val mutex = Mutex()

    private val _offers = MutableStateFlow(WebOffers(load().feeds))
    val offers: StateFlow<WebOffers> = _offers.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Sieci z ofertami pobieranymi jako dane. */
    val storeIds: List<String> get() = providers.map { it.storeId }

    /** Sieci z listą gazetek do obejrzenia. */
    val flyerStoreIds: List<String> get() = flyerProviders.map { it.storeId }

    private val allStoreIds: List<String> get() = (storeIds + flyerStoreIds).distinct()

    private fun load(): WebOffersFile = try {
        if (file.exists()) json.decodeFromString(WebOffersFile.serializer(), file.readText()) else WebOffersFile()
    } catch (e: Exception) {
        WebOffersFile()
    }

    private fun date(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate()

    fun needsRefresh(storeId: String, now: Long = clock()): Boolean {
        val feed = _offers.value.feeds[storeId] ?: return true
        val provider = providers.firstOrNull { it.storeId == storeId }
        // po błędzie nie ponawiamy od razu przy każdym powrocie do aplikacji
        if (now - feed.lastAttempt < RETRY_MS && (feed.error != null || feed.offers.isEmpty())) return false
        if (provider != null && feed.offers.isEmpty()) return true
        val maxAge = provider?.maxAgeMs ?: MAX_AGE_MS
        return feed.fetchedAt <= 0 || now - feed.fetchedAt > maxAge || date(feed.fetchedAt) != date(now)
    }

    private fun flyersFresh(feed: StoreFeed?, now: Long): Boolean =
        feed != null && feed.flyers.isNotEmpty() && now - feed.flyersFetchedAt <= MAX_AGE_MS &&
            date(feed.flyersFetchedAt) == date(now)

    /**
     * Zwraca liczbę sieci, których nie udało się odświeżyć. Całość poza wątkiem głównym ([Dispatchers.Default]:
     * rozbiór pliku ofert, indeksy [WebOffers]); nowe oferty publikujemy i zapisujemy raz – na końcu.
     */
    suspend fun refresh(force: Boolean): Int = withContext(Dispatchers.Default) { mutex.withLock { refreshLocked(force) } }

    private suspend fun refreshLocked(force: Boolean): Int {
        val todo = allStoreIds.filter { force || needsRefresh(it) }
        if (todo.isEmpty()) return 0
        _refreshing.value = true
        var errors = 0
        val feeds = LinkedHashMap(_offers.value.feeds)
        var changed = false
        try {
            for (storeId in todo) {
                val now = clock()
                val old = feeds[storeId]
                val feed = try {
                    val provider = providers.firstOrNull { it.storeId == storeId }
                    val offers = provider?.fetch().orEmpty()
                    // promocje bez ceny są dodatkiem – ich błąd nie psuje ofert
                    val deals = try {
                        provider?.fetchDeals().orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        old?.deals.orEmpty()
                    }
                    val flyerProvider = flyerProviders.firstOrNull { it.storeId == storeId }
                    // plik ofert sprawdzamy co godzinę, ale listę gazetek ze strony sieci – rzadziej
                    val keepFlyers = !force && flyersFresh(old, now)
                    StoreFeed(
                        storeId,
                        fetchedAt = now,
                        offers = offers,
                        deals = deals,
                        flyers = when {
                            flyerProvider == null -> emptyList()
                            keepFlyers -> old!!.flyers
                            else -> flyerProvider.fetchFlyers(old?.flyers.orEmpty())
                        },
                        lastAttempt = now,
                        flyersFetchedAt = if (keepFlyers) old!!.flyersFetchedAt else now,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors++
                    (old ?: StoreFeed(storeId)).copy(
                        error = e.message ?: e.javaClass.simpleName,
                        lastAttempt = now,
                    )
                }
                feeds[storeId] = feed
                changed = true
            }
        } finally {
            // także po przerwaniu – to, co już pobraliśmy, zostaje (jedno przeliczenie indeksów, jeden zapis)
            if (changed) {
                val published = WebOffers(feeds.toMap())
                _offers.value = published
                withContext(NonCancellable) { save(published.feeds) }
            }
            _refreshing.value = false
        }
        return errors
    }

    private suspend fun save(feeds: Map<String, StoreFeed>) = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(WebOffersFile.serializer(), WebOffersFile(feeds)))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    companion object {
        const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
        const val RETRY_MS = 30 * 60 * 1000L
    }
}
