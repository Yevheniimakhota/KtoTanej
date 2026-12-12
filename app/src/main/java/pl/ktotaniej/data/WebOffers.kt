package pl.ktotaniej.data

import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * Promocja pobrana automatycznie ze strony sklepu (np. lidl.pl) albo z pliku ofert zebranych z gazetek (Dino, Aldi).
 * [validFrom]..[validTo] to dni, w których cena obowiązuje w sklepach stacjonarnych (daty ISO).
 */
@Serializable
data class WebOffer(
    /** „web:lidl:11150945” – zarazem klucz produktu. */
    val id: String,
    val storeId: String,
    val name: String,
    val packaging: String? = null,
    val imageUrl: String? = null,
    val url: String? = null,
    /** Kategoria sklepu (slug, np. „owoce-i-warzywa”). */
    val category: String? = null,
    val price: Double,
    val regularPrice: Double? = null,
    val promo: Promo = Promo(),
    val perKg: Boolean = false,
    val validFrom: String? = null,
    val validTo: String? = null,
    val note: String? = null,
    /** Owoc/warzywo na wagę, któremu odpowiada oferta („cat:en:apples”), jeśli cena jest za kg. */
    val produceKey: String? = null,
    /** Kod kreskowy produktu (Dino podaje go w gazetce) – oferta trafia wtedy do karty zeskanowanego produktu. */
    val ean: String? = null,
) {
    /** Klucz karty produktu: kod EAN, jeśli jest (wtedy ceny innych sklepów z Open Prices też się pokażą). */
    val productKey: String get() = ean ?: id

    fun validFromDate(): LocalDate? = validFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun validToDate(): LocalDate? = validTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun isCurrent(today: LocalDate): Boolean =
        validToDate()?.isBefore(today) != true && validFromDate()?.isAfter(today) != true

    fun isUpcoming(today: LocalDate): Boolean = validFromDate()?.isAfter(today) == true

    fun isEnded(today: LocalDate): Boolean = validToDate()?.isBefore(today) == true

    fun toProduct(): Product {
        val amount = if (perKg) 1.0 to "kg" else Packaging.parse(packaging)
        return Product(
            key = productKey,
            name = name,
            quantity = if (perKg) "1 kg" else packaging,
            quantityValue = amount?.first,
            quantityUnit = amount?.second,
            imageUrl = imageUrl,
        )
    }

    /** [forKey] – klucz produktu, dla którego liczymy (sama oferta albo owoc/warzywo z [produceKey]). */
    fun toObservation(forKey: String, fetched: LocalDate?): PriceObservation = PriceObservation(
        storeId = storeId,
        storeName = Stores.byId(storeId)?.name ?: storeId,
        price = price,
        regularPrice = regularPrice,
        promo = promo,
        perKg = perKg,
        date = validFromDate() ?: fetched,
        validFrom = validFromDate(),
        validTo = validToDate(),
        source = OfferSource.STORE_SITE,
        note = note,
        offerName = name.takeIf { forKey != id && forKey != ean },
        url = url,
    )

    companion object {
        const val KEY_PREFIX = "web:"
        fun key(storeId: String, id: String) = "$KEY_PREFIX$storeId:$id"
    }
}

/** Gramatura z opisu opakowania: „2 x 250 g” → 500 g, „Dwusztuk, 2 x 1 L” → 2 l. */
object Packaging {
    private val AMOUNT = Regex("""(?:(\d+)\s*[x×]\s*)?(\d+(?:[.,]\d+)?)\s*(kg|g|ml|cl|l)(?![a-ząćęłńóśźż])""", RegexOption.IGNORE_CASE)

    fun parse(text: String?): Pair<Double, String>? {
        val m = AMOUNT.find(text ?: return null) ?: return null
        val count = m.groupValues[1].toIntOrNull() ?: 1
        val value = m.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
        return value * count to m.groupValues[3].lowercase()
    }
}

/** Oferty jednej sieci z ostatniego pobrania. */
@Serializable
data class StoreFeed(
    val storeId: String,
    val fetchedAt: Long = 0,
    val offers: List<WebOffer> = emptyList(),
    /** Gazetki do obejrzenia (sieci, których ofert nie da się pobrać jako danych). */
    val flyers: List<StoreFlyer> = emptyList(),
    /** Błąd ostatniej próby – wtedy pokazujemy oferty z poprzedniego pobrania. */
    val error: String? = null,
    val lastAttempt: Long = 0,
    /** Kiedy pobraliśmy listę gazetek (pobieramy ją rzadziej niż oferty z pliku). */
    val flyersFetchedAt: Long = 0,
)

@Serializable
data class WebOffersFile(val feeds: Map<String, StoreFeed> = emptyMap())

/** Pobrane oferty z indeksem po kluczu produktu. */
class WebOffers(val feeds: Map<String, StoreFeed>) {
    val all: List<WebOffer> = feeds.values.flatMap { it.offers }
    val flyers: List<StoreFlyer> = feeds.values.flatMap { it.flyers }
    private val byId: Map<String, WebOffer> = all.associateBy { it.id }
    private val byEan: Map<String, WebOffer> = all.filter { it.ean != null }.associateBy { it.ean!! }
    private val byKey: Map<String, List<WebOffer>> = buildMap<String, MutableList<WebOffer>> {
        all.forEach { o ->
            getOrPut(o.id) { mutableListOf() } += o
            o.produceKey?.let { getOrPut(it) { mutableListOf() } += o }
            o.ean?.let { getOrPut(it) { mutableListOf() } += o }
        }
    }

    fun offer(id: String): WebOffer? = byId[id]

    /** Oferta dla kodu EAN (nazwa i zdjęcie, gdy produktu nie ma w Open Food Facts). */
    fun offerForEan(ean: String): WebOffer? = byEan[ean]

    fun forKey(key: String): List<WebOffer> = byKey[key].orEmpty()

    fun fetchedDate(storeId: String): LocalDate? = feeds[storeId]?.fetchedAt?.takeIf { it > 0 }?.let {
        java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    }

    companion object {
        val EMPTY = WebOffers(emptyMap())
    }
}
