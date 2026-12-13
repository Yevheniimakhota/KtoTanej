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

/** Gazetki jednej sieci z pliku ofert (okładki, daty). */
class FeedFlyerProvider(override val storeId: String, private val feed: OfferFeedClient) : FlyerProvider {
    override suspend fun fetchFlyers(previous: List<StoreFlyer>): List<StoreFlyer> =
        feed.feed().stores[storeId]?.flyers.orEmpty()
}
