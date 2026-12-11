package pl.ktotaniej.data

import kotlinx.coroutines.Dispatchers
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
    suspend fun fetch(): List<WebOffer>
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
 * Odświeżanie: przy starcie i powrocie do aplikacji, jeśli dane są z poprzedniego dnia albo starsze niż [maxAgeMs].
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
        // po błędzie nie ponawiamy od razu przy każdym powrocie do aplikacji
        if (feed.error != null && now - feed.lastAttempt < RETRY_MS) return false
        return feed.fetchedAt <= 0 || now - feed.fetchedAt > MAX_AGE_MS || date(feed.fetchedAt) != date(now)
    }

    /** Zwraca liczbę sieci, których nie udało się odświeżyć. */
    suspend fun refresh(force: Boolean): Int = mutex.withLock {
        val todo = allStoreIds.filter { force || needsRefresh(it) }
        if (todo.isEmpty()) return 0
        _refreshing.value = true
        var errors = 0
        try {
            for (storeId in todo) {
                val now = clock()
                val old = _offers.value.feeds[storeId]
                val feed = try {
                    StoreFeed(
                        storeId,
                        fetchedAt = now,
                        offers = providers.firstOrNull { it.storeId == storeId }?.fetch().orEmpty(),
                        flyers = flyerProviders.firstOrNull { it.storeId == storeId }?.fetchFlyers(old?.flyers.orEmpty()).orEmpty(),
                        lastAttempt = now,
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
                _offers.value = WebOffers(_offers.value.feeds + (storeId to feed))
                save()
            }
        } finally {
            _refreshing.value = false
        }
        errors
    }

    private suspend fun save() = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(WebOffersFile.serializer(), WebOffersFile(_offers.value.feeds)))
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
