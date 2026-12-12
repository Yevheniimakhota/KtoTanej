package pl.ktotaniej.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.math.abs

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

    /**
     * Ilość, za którą jest cena, w kg / l: z opisu opakowania albo z nazwy („…, 1,75 l”); cena na wagę – 1 kg.
     * „6 x 1,5 l” z ceną „za 1 szt. przy zakupie 6” to jedna butelka 1,5 l, a bez takiej promocji – cała zgrzewka (9 l).
     */
    val amount: Pair<Double, String>?
        get() = if (perKg) 1.0 to "kg" else Packaging.base(packaging, eachOf) ?: Packaging.base(name, eachOf)

    /** Cena za sztukę przy zakupie [eachOf] sztuk – opakowanie „[eachOf] x …” to wtedy tyle sztuk, nie jedna. */
    private val eachOf: Int? get() = promo.qty.takeIf { promo.type == PromoType.MULTI_BUY && it > 1 }

    fun toProduct(): Product {
        val amount = if (perKg) 1.0 to "kg" else Packaging.parse(packaging, eachOf)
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
        offerName = if (forKey != id && forKey != ean) nameWithPackaging() else null,
        url = url,
        amount = amount,
    )

    /** „Woda źródlana Żywiec Zdrój niegazowana, 5 l” – przy ofercie innego opakowania widać, które to. */
    private fun nameWithPackaging(): String {
        val p = packaging?.takeIf { !perKg } ?: return name
        val squash = { t: String -> t.normalized().replace(Regex("\\s+"), "") }
        return if (squash(name).contains(squash(p))) name else "$name, $p"
    }

    companion object {
        const val KEY_PREFIX = "web:"
        fun key(storeId: String, id: String) = "$KEY_PREFIX$storeId:$id"
    }
}

/** Gramatura z opisu opakowania: „2 x 250 g” → 500 g, „Dwusztuk, 2 x 1 L” → 2 l. */
object Packaging {
    private val AMOUNT = Regex("""(?:(\d+)\s*[x×]\s*)?(\d+(?:[.,]\d+)?)\s*(kg|g|ml|cl|l)(?![a-ząćęłńóśźż])""", RegexOption.IGNORE_CASE)
    /** „400-450 g”, „600 - 800 g”, „500/400 ml” – przed liczbą z jednostką druga liczba. */
    private val RANGE_START = Regex("""(\d+(?:[.,]\d+)?)\s*[-–/]\s*$""")

    /**
     * [eachOf] – cena jest za jedną sztukę przy zakupie tylu sztuk: „6 x 1,5 l” to wtedy 1,5 l.
     * Zakres („400-450 g”, „różne gramatury”) to nieznana gramatura – porównać się nie da.
     */
    fun parse(text: String?, eachOf: Int? = null): Pair<Double, String>? {
        val t = text ?: return null
        val m = AMOUNT.find(t) ?: return null
        val value = m.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
        if (m.groupValues[1].isEmpty()) {
            RANGE_START.find(t.substring(0, m.range.first))?.let { r ->
                val other = r.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
                if (abs(other - value) > 0.05 * maxOf(other, value)) return null
            }
        }
        val count = m.groupValues[1].toIntOrNull()?.takeIf { it != eachOf } ?: 1
        return value * count to m.groupValues[3].lowercase()
    }

    /** Ilość w kg albo litrach: „500 g” → 0.5 kg, „1,5 l” → 1.5 l. */
    fun base(text: String?, eachOf: Int? = null): Pair<Double, String>? =
        parse(text, eachOf)?.let { (v, unit) -> base(v, unit) }

    fun base(value: Double, unit: String?): Pair<Double, String>? {
        if (value <= 0) return null
        return when (unit?.lowercase()?.trim()) {
            "g" -> value / 1000 to "kg"
            "kg" -> value to "kg"
            "ml" -> value / 1000 to "l"
            "cl" -> value / 100 to "l"
            "l" -> value to "l"
            else -> null
        }
    }

    /** Usuwa gramaturę z tekstu: „Woda Żywiec 1,5l” → „Woda Żywiec ”. */
    fun strip(text: String): String = AMOUNT.replace(text, " ")
}

/**
 * Ten sam produkt w różnych sieciach: te same słowa nazwy bez gramatury i wariantu („gaz.”, „niegazowana”,
 * „różne rodzaje”). „Woda źródlana Żywiec Zdrój, 1,75 l” (Biedronka) i „Woda niegaz. źródlana Żywiec Zdrój
 * 1,5l” (Dino) to jedna grupa. Co najmniej trzy słowa – „Masło” albo „Filet z kurczaka” to za mało, żeby
 * uznać różne oferty za ten sam produkt. Krótkie marki („Fa”, „MK Café”, „Cafe d’Or”) też się liczą.
 */
object SameProduct {
    private val TOKEN = Regex("""[\p{L}\p{N}]+""")
    private val VARIANT = setOf(
        "gaz", "niegaz", "gazowana", "niegazowana", "gazowany", "niegazowany", "gazowane", "niegazowane",
        "lekko", "mocno", "rozne", "rodzaje", "rodzaj", "wybrane", "smaki", "warianty", "mix",
        "szt", "opak", "pak", "butelka", "butelki", "zgrzewka",
    )
    /** Dwuliterowe słowa, które nie są marką: „do”, „na”, jednostki. */
    private val SHORT = setOf("do", "na", "ze", "we", "po", "od", "za", "ml", "kg", "cl", "op", "ok", "xl", "bn")
    /** Słowa, które nie opisują różnicy między produktami. */
    private val NOT_DIFF = setOf("rozne", "rodzaje", "rodzaj", "wybrane", "warianty", "szt", "opak", "i", "z", "w", "lub")

    private fun words(name: String): List<String> = TOKEN.findAll(Packaging.strip(name)).mapNotNull { m ->
        val t = m.value
        val n = t.normalized()
        when {
            !n.all { it in 'a'..'z' } -> null
            n.length >= 3 -> n.takeIf { it !in VARIANT }
            n.length == 2 && t[0].isUpperCase() && n !in SHORT -> n
            else -> null
        }
    }.toList()

    fun signature(name: String): String? {
        val words = words(name).toSortedSet()
        return if (words.size >= 3) words.joinToString(" ") else null
    }

    /** Klucz grupy: słowa nazwy i jednostka (kg albo l) – bez gramatury porównać się nie da. */
    fun groupKey(offer: WebOffer): String? {
        val unit = offer.amount?.second ?: return null
        return signature(offer.name)?.let { "$it|$unit" }
    }

    /**
     * Czym nazwa [other] różni się od [base] – słowa i liczby, których w [base] nie ma (bez gramatury):
     * „Woda gaz. źródlana Żywiec Zdrój” wobec „Woda niegaz. …” → „gaz.”, „Mleko UHT Wypasione 3,2%” wobec
     * „Mleko UHT 2% Wypasione” → „3,2%”. Null, gdy nazwy mówią o tym samym.
     */
    fun variant(base: String, other: String): String? {
        val key = { t: String -> t.normalized().trim('.', ',', ';', ':', '*', '(', ')', '"', '„', '”', '\'') }
        val split = { s: String -> Packaging.strip(s).split(SPLIT).filter { it.isNotBlank() } }
        val have = split(base).map(key).toSet()
        val extra = split(other).filter { t ->
            val k = key(t)
            k.isNotEmpty() && k !in have && k !in NOT_DIFF && !CODE.matches(t) && k.any { it.isLetterOrDigit() }
        }.map { it.trim(',', ';', '(', ')') }.distinct()
        return extra.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    /** Słowa nazwy: spacje, „;”, „/”, przecinek – ale nie w liczbie („3,2%”). */
    private val SPLIT = Regex("""[\s;/]+|,(?!\d)""")

    /** Kody w nazwach Dino („BN26”) – nie są cechą produktu. */
    private val CODE = Regex("""[A-Z]{1,3}\d{1,3}""")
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

    private val byGroup: Map<String, List<WebOffer>> = buildMap<String, MutableList<WebOffer>> {
        all.forEach { o -> SameProduct.groupKey(o)?.let { getOrPut(it) { mutableListOf() } += o } }
    }

    fun offer(id: String): WebOffer? = byId[id]

    /** Grupa „ten sam produkt” oferty o kluczu [key] (null – produkt bez gramatury albo z krótką nazwą). */
    fun groupOf(key: String): String? = forKey(key).firstNotNullOfOrNull { SameProduct.groupKey(it) }

    /**
     * Ten sam produkt w innych ofertach (także innych sieci), o znanej gramaturze w tej samej jednostce –
     * porównywany ceną za litr albo kg, gdy opakowania są różne.
     */
    fun related(key: String): List<WebOffer> {
        val own = forKey(key)
        val ownIds = own.map { it.id }.toSet()
        return own.mapNotNull { SameProduct.groupKey(it) }.distinct()
            .flatMap { byGroup[it].orEmpty() }
            .filter { it.id !in ownIds }
            .distinctBy { it.id }
    }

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
