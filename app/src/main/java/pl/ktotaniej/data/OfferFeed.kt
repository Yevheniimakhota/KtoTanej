package pl.ktotaniej.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.round

/**
 * Plik ofert zbieranych dwa razy dziennie z publicznych stron sieci (tools/flyers w repozytorium,
 * zadanie GitHub Actions „Oferty z gazetek”). Jeden mały plik zamiast setek zapytań z każdego telefonu –
 * tak jak aplikacje z gazetkami, które przygotowują dane centralnie.
 */
@Serializable
data class RemoteFeed(
    val version: Int = 0,
    val generatedAt: Long = 0,
    val stores: Map<String, RemoteStore> = emptyMap(),
)

@Serializable
data class RemoteStore(
    /** Kiedy zadanie pobrało dane ze strony sieci. */
    val fetchedAt: Long = 0,
    val offers: List<WebOffer> = emptyList(),
    val flyers: List<StoreFlyer> = emptyList(),
    /** Promocje bez ceny jednego produktu („3+3 na wszystkie jogurty”). */
    val deals: List<Deal> = emptyList(),
    /** Ostatnie pobranie się nie udało – w pliku zostały oferty z poprzedniego. */
    val error: String? = null,
)

/** Pobiera plik ofert raz na odświeżenie (wszystkie sieci z pliku korzystają z jednego pobrania). */
class OfferFeedClient(
    private val load: suspend () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(client: OkHttpClient, url: String = FEED_URL) : this(load = { download(client, url) })

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val mutex = Mutex()
    private var cached: Pair<Long, RemoteFeed>? = null

    suspend fun feed(): RemoteFeed = mutex.withLock {
        cached?.takeIf { clock() - it.first < REUSE_MS }?.let { return it.second }
        val text = load()
        // ok. 1,2 MB JSON – rozbiór poza wątkiem głównym
        val feed = withContext(Dispatchers.Default) { json.decodeFromString(RemoteFeed.serializer(), text) }
        if (feed.version > SUPPORTED_VERSION) throw IOException("Nowy format pliku ofert – zaktualizuj aplikację")
        cached = clock() to feed
        feed
    }

    companion object {
        const val FEED_URL = "https://raw.githubusercontent.com/Yevheniimakhota/KtoTanej/data/feed.json"
        const val SUPPORTED_VERSION = 1
        const val FEED_MAX_AGE_MS = 60 * 60 * 1000L
        private const val REUSE_MS = 2 * 60 * 1000L

        private suspend fun download(client: OkHttpClient, url: String): String = withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                r.body?.string() ?: throw IOException("pusta odpowiedź")
            }
        }
    }
}

/** Oferty jednej sieci z pliku ofert. */
class FeedOfferProvider(override val storeId: String, private val feed: OfferFeedClient) : OfferProvider {
    /** Plik ofert zmienia się kilka razy dziennie; sprawdzenie bez zmian to krótka odpowiedź 304 (pamięć HTTP). */
    override val maxAgeMs = OfferFeedClient.FEED_MAX_AGE_MS

    override suspend fun fetch(): List<WebOffer> {
        val store = feed.feed().stores[storeId] ?: throw IOException("brak danych sieci w pliku ofert")
        if (store.offers.isEmpty() && store.error != null) throw IOException(store.error)
        return store.offers.map(::withProduce)
    }

    override suspend fun fetchDeals(): List<Deal> = feed.feed().stores[storeId]?.deals.orEmpty()

    companion object {
        /**
         * Owoce i warzywa na wagę łączymy z ogólną kartą („Jabłka”), tak jak oferty Lidla. „Pomarańcza kg”
         * (Dino) to cena za kilogram, choć plik tego nie zaznacza.
         */
        internal fun withProduce(offer: WebOffer): WebOffer {
            val o = if (!offer.perKg && offer.packaging == null && WebOffer.soldByKg(offer.name)) offer.copy(perKg = true) else offer
            return if (o.perKg && o.produceKey == null) Produce.matchTitle(o.name)?.let { o.copy(produceKey = it.key) } ?: o else o
        }
    }
}

/**
 * Oferty sieci z dwóch źródeł: [main] – strona sieci (zdjęcia, linki), [extra] – gazetki z pliku ofert.
 * Z [extra] bierzemy tylko oferty, których nie ma w [main]. Błąd jednego źródła nie ukrywa ofert drugiego.
 */
class MergedOfferProvider(private val main: OfferProvider, private val extra: OfferProvider) : OfferProvider {
    init {
        require(main.storeId == extra.storeId)
    }

    override val storeId = main.storeId
    override val maxAgeMs = main.maxAgeMs

    override suspend fun fetch(): List<WebOffer> {
        val first = attempt { main.fetch() }
        val second = attempt { extra.fetch() }
        val mainOffers = first.getOrNull()
        val extraOffers = second.getOrNull()
        if (mainOffers == null && extraOffers == null) throw first.exceptionOrNull()!!
        return OfferMerge.merge(mainOffers.orEmpty(), extraOffers.orEmpty())
    }

    override suspend fun fetchDeals(): List<Deal> =
        (attempt { main.fetchDeals() }.getOrNull().orEmpty() + attempt { extra.fetchDeals() }.getOrNull().orEmpty())
            .distinctBy { it.id }

    private inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}

/** Ta sama promocja ze strony sieci i z gazetki (tak samo jak textflyer.same_offer w tools/flyers). */
internal object OfferMerge {
    private val WORD = Regex("[a-z0-9]+")

    fun words(name: String): Set<String> =
        WORD.findAll(name.normalized()).map { it.value }.filter { it.length >= 3 || it.all(Char::isDigit) }.toSet()

    /**
     * W tych samych dniach i: ta sama cena i co najmniej połowa wspólnych słów nazwy („LIDL Masło” i „Masło
     * Pilos”), albo prawie ta sama nazwa i wspólna cena (strona podaje cenę regularną z „drugi -50%”,
     * gazetka – średnią za sztukę).
     */
    fun same(a: WebOffer, b: WebOffer, wa: Set<String> = words(a.name), wb: Set<String> = words(b.name)): Boolean {
        if ((a.validFrom ?: "") > (b.validTo ?: "9999") || (b.validFrom ?: "") > (a.validTo ?: "9999")) return false
        if (wa.isEmpty() || wb.isEmpty()) return false
        val common = wa.intersect(wb).size.toDouble()
        if (abs(a.price - b.price) < 0.005) return common / minOf(wa.size, wb.size) >= 0.5
        val pa = setOfNotNull(a.price, a.regularPrice).map { round(it * 100).toLong() }
        val pb = setOfNotNull(b.price, b.regularPrice).map { round(it * 100).toLong() }
        return common / maxOf(wa.size, wb.size) >= 0.75 && pa.any { it in pb }
    }

    fun merge(main: List<WebOffer>, extra: List<WebOffer>): List<WebOffer> {
        val mainWords = main.map { it to words(it.name) }
        return main + extra.filter { e ->
            val we = words(e.name)
            mainWords.none { (m, wm) -> same(e, m, we, wm) }
        }
    }
}

/** Gazetki jednej sieci z pliku ofert (okładki, daty). */
class FeedFlyerProvider(override val storeId: String, private val feed: OfferFeedClient) : FlyerProvider {
    override suspend fun fetchFlyers(previous: List<StoreFlyer>): List<StoreFlyer> =
        feed.feed().stores[storeId]?.flyers.orEmpty()
}
