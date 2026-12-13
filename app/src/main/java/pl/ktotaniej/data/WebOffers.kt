package pl.ktotaniej.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.math.abs
import pl.ktotaniej.util.AppClock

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
    /** Cena bez karty / aplikacji przy ofercie „z kartą” (opcjonalne pole feed.json). */
    val nonLoyaltyPrice: Double? = null,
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
     * Owoc lub warzywo (z odmianą), jeśli to świeży towar z warzywniaka: oferta na wagę albo z działu
     * „owoce i warzywa” („Awokado zielone”, „Pomarańcza siatka 1kg”). Przetwory („Ogórki kiszone”) – null.
     */
    val produce: Produce.Match? by lazy {
        produceKey?.let { k -> Produce.byKey(k)?.let { Produce.Match(it, null) } }
            ?: if (perKg || category == PRODUCE_CATEGORY) Produce.classify(name) else null
    }

    /**
     * Ilość, za którą jest cena, w kg / l: z opisu opakowania albo z nazwy („…, 1,75 l”); cena na wagę – 1 kg.
     * „6 x 1,5 l” z ceną „za 1 szt. przy zakupie 6” to jedna butelka 1,5 l, a bez takiej promocji – cała zgrzewka (9 l).
     * Owoce i warzywa bez wagi są na sztuki („szt”): „Awokado” – 1 szt., „Kiwi Gold 3 szt.” – 3 szt.
     */
    val amount: Pair<Double, String>? by lazy {
        if (perKg) 1.0 to "kg" else Packaging.base(packaging, eachOf) ?: Packaging.base(name, eachOf)
            ?: produce?.let { Packaging.pieces(packaging, eachOf) ?: Packaging.pieces(name, eachOf) ?: (1.0 to "szt") }
    }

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
    fun toObservation(
        forKey: String,
        fetched: LocalDate?,
        amount: Pair<Double, String>? = this.amount,
    ): PriceObservation = PriceObservation(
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
        nonLoyaltyPrice = nonLoyaltyPrice,
    )

    /** „Woda źródlana Żywiec Zdrój niegazowana, 5 l” – przy ofercie innego opakowania widać, które to. */
    private fun nameWithPackaging(): String {
        val p = packaging?.takeIf { !perKg } ?: return name
        val squash = { t: String -> t.normalized().replace(Regex("\\s+"), "") }
        return if (squash(name).contains(squash(p))) name else "$name, $p"
    }

    companion object {
        const val KEY_PREFIX = "web:"
        const val PRODUCE_CATEGORY = "owoce-i-warzywa"
        fun key(storeId: String, id: String) = "$KEY_PREFIX$storeId:$id"

        /** „Pomarańcza kg”, „Jabłko kg” (Dino) – cena za kilogram, choć oferta nie ma tego zaznaczonego. */
        private val SOLD_BY_KG = Regex("""(?:^|[^\d\s.,])\s+kg\.?\s*$""", RegexOption.IGNORE_CASE)

        fun soldByKg(name: String): Boolean = SOLD_BY_KG.containsMatchIn(name) && Packaging.parse(name) == null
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

    private val JAR = Regex(
        """(\d+(?:[.,]\d+)?)\s*(kg|g|ml|l)?\s*/\s*(\d+(?:[.,]\d+)?)\s*(kg|g|ml|l)(?![a-ząćęłńóśźż])""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Puszka albo słoik: „Groszek konserwowy Bonduelle 400/240g”, „Kapusta kiszona 1kg/800g” – masa z zalewą
     * i po odsączeniu (w kg / l). Jedne sieci podają pierwszą, inne drugą – to to samo opakowanie.
     */
    fun jar(text: String?): Pair<Double, Double>? {
        val m = JAR.find(text ?: return null) ?: return null
        val unit = m.groupValues[4]
        val gross = base(m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null, m.groupValues[2].ifEmpty { unit })
        val net = base(m.groupValues[3].replace(',', '.').toDoubleOrNull() ?: return null, unit)
        if (gross == null || net == null || gross.second != net.second) return null
        return (gross.first to net.first).takeIf { it.first > it.second * 1.05 }
    }

    private val PIECES = Regex("""(?:(\d+)\s*[x×]\s*)?(\d+)\s*szt""", RegexOption.IGNORE_CASE)

    /** Liczba sztuk: „2 szt.” → 2 szt; przy cenie „za 1 szt. przy zakupie 2” ([eachOf]) – 1 szt. */
    fun pieces(text: String?, eachOf: Int? = null): Pair<Double, String>? {
        val m = PIECES.find(text ?: return null) ?: return null
        val n = (m.groupValues[2].toIntOrNull() ?: return null) * (m.groupValues[1].toIntOrNull() ?: 1)
        if (n <= 0) return null
        return (if (n == eachOf) 1.0 else n.toDouble()) to "szt"
    }
}

/**
 * Ten sam produkt w różnych sieciach: te same słowa nazwy bez gramatury i wariantu („gaz.”, „niegazowana”,
 * „różne rodzaje”). „Woda źródlana Żywiec Zdrój, 1,75 l” (Biedronka) i „Woda niegaz. źródlana Żywiec Zdrój
 * 1,5l” (Dino) to jedna grupa. Co najmniej trzy słowa – „Masło” albo „Bułka wysokobiałkowa” to za mało, żeby
 * uznać różne oferty za ten sam produkt; dwa słowa wystarczą, gdy drugie to marka („Margaryna Kasia”) albo
 * gdy to towar na wagę („Ćwiartka z kurczaka”). Krótkie marki („Fa”, „MK Café”, „Cafe d’Or”) też się liczą.
 * Owoce i warzywa łączymy po rodzaju i odmianie („Awokado” na sztuki, „Pomarańcze” na kg).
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

    /**
     * Klucz grupy i jednostka (kg, l, a owoce i warzywa także szt) – bez gramatury porównać się nie da:
     * „p:cat:en:avocados|szt”, „p:cat:en:tomatoes:malinow|kg”, „s:woda zdroj zrodlana zywiec|l”.
     * [twoWord] – dwuwyrazowe nazwy, które wolno łączyć ([twoWordGroups]).
     */
    fun groupKey(offer: WebOffer, twoWord: Set<String> = emptySet()): String? {
        val unit = offer.amount?.second ?: return null
        offer.produce?.let { m -> return produceGroup(m.item.key, m.variety, unit) }
        if (unit == "szt") return null
        val words = words(offer.name).toSortedSet()
        val key = "s:${words.joinToString(" ")}|$unit"
        return key.takeIf { words.size >= 3 || words.size == 2 && key in twoWord }
    }

    fun produceGroup(key: String, variety: String? = null, unit: String = "kg") =
        "$PRODUCE${key}${variety?.let { ":$it" }.orEmpty()}|$unit"

    fun isProduceGroup(group: String) = group.startsWith(PRODUCE)

    private const val PRODUCE = "p:"

    /** Ta sama oferta sieci powtórzona w kilku gazetkach (inne dni, ta sama cena) – jedna karta, gdy nie ma innej grupy. */
    fun twinKey(offer: WebOffer): String =
        "n:${offer.storeId}:${offer.name.normalized().filter { it.isLetterOrDigit() }}|" +
            offer.packaging?.normalized()?.filter { it.isLetterOrDigit() }.orEmpty() + "|" + offer.price

    /**
     * Dwuwyrazowe nazwy („Margaryna Kasia”, „Syrop Herbapol”), które wolno łączyć między sieciami: drugie słowo
     * to marka – sieć, która pisze nazwy zdaniem („Masło ekstra”), pisze je wielką literą, i żadna nie pisze
     * małą („Bułka wysokobiałkowa”, „Kawa ziarnista” bez marki – nie). Albo wszystkie oferty to towar na wagę.
     */
    fun twoWordGroups(offers: List<WebOffer>): Set<String> {
        val titleCase = offers.groupBy { it.storeId }.mapValues { (_, list) ->
            val multi = list.map { capitals(it.name) }.filter { it.size >= 2 }
            multi.isNotEmpty() && multi.count { c -> c.all { it } } >= 0.6 * multi.size
        }
        val byKey = HashMap<String, MutableList<WebOffer>>()
        for (o in offers) {
            val unit = o.amount?.second ?: continue
            if (unit == "szt" || o.produce != null) continue
            val words = words(o.name).toSortedSet()
            if (words.size == 2) byKey.getOrPut("s:${words.joinToString(" ")}|$unit") { mutableListOf() } += o
        }
        return byKey.filterValues { list ->
            if (list.map { it.storeId }.distinct().size < 2) return@filterValues false
            if (list.all { it.perKg }) return@filterValues true
            val votes = list.filter { titleCase[it.storeId] != true }.map { capitals(it.name).drop(1) }
            votes.none { v -> v.isNotEmpty() && v.none { it } } && votes.any { v -> v.any { it } }
        }.keys
    }

    /** Czy słowa nazwy (bez gramatury, od trzech liter albo marki „Fa”) zaczynają się wielką literą. */
    private fun capitals(name: String): List<Boolean> = TOKEN.findAll(Packaging.strip(name)).map { it.value }
        .filter { t -> t.length >= 3 && t.first().isLetter() || t.length == 2 && t[0].isUpperCase() && t.normalized() !in SHORT }
        .map { it.first().isUpperCase() }.toList()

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
    /** Promocje bez ceny jednego produktu („3+3 na wszystkie jogurty”). */
    val deals: List<Deal> = emptyList(),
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
    val deals: List<Deal> = feeds.values.flatMap { it.deals }
    private val byId: Map<String, WebOffer> = all.associateBy { it.id }
    private val byEan: Map<String, WebOffer> = all.filter { it.ean != null }.associateBy { it.ean!! }
    private val byKey: Map<String, List<WebOffer>> = buildMap<String, MutableList<WebOffer>> {
        all.forEach { o ->
            getOrPut(o.id) { mutableListOf() } += o
            o.produceKey?.let { getOrPut(it) { mutableListOf() } += o }
            o.ean?.let { getOrPut(it) { mutableListOf() } += o }
        }
    }

    private val twoWord: Set<String> = SameProduct.twoWordGroups(all)

    private fun computeGroup(o: WebOffer): String = SameProduct.groupKey(o, twoWord) ?: SameProduct.twinKey(o)

    private val groupById: Map<String, String> = all.associate { it.id to computeGroup(it) }

    /** Grupa oferty: ten sam produkt w sieciach albo ta sama oferta sieci z kilku gazetek. */
    fun groupKey(o: WebOffer): String = groupById[o.id] ?: computeGroup(o)

    private val byGroup: Map<String, List<WebOffer>> = all.groupBy(::groupKey)

    /**
     * Puszki i słoiki w grupie: gdy któraś sieć podaje „400/240g”, a inna samo „400 g”, to to samo opakowanie –
     * porównujemy masę po odsączeniu (240 g), a nie 400 g z jedną i 240 g z drugą.
     */
    private val netById: Map<String, Pair<Double, String>> = buildMap {
        byGroup.values.forEach { members ->
            val jars = members.mapNotNull { Packaging.jar(it.name) ?: Packaging.jar(it.packaging) }
            if (jars.isEmpty()) return@forEach
            members.forEach { o ->
                val a = o.amount ?: return@forEach
                jars.firstOrNull { (gross, _) -> abs(a.first - gross) <= 0.01 * gross }?.let { put(o.id, it.second to a.second) }
            }
        }
    }

    /** Ilość oferty do porównania (puszka – masa po odsączeniu, patrz [netById]). */
    fun amountOf(o: WebOffer): Pair<Double, String>? = netById[o.id] ?: o.amount

    fun offer(id: String): WebOffer? = byId[id]

    /** Grupy produktu o kluczu [key]: karta owocu lub warzywa („cat:…”) to grupa tego towaru na kg (albo na sztuki). */
    private fun groupsOf(key: String): List<String> =
        if (key.startsWith(ProduceItem.KEY_PREFIX)) listOf(
            SameProduct.produceGroup(
                key.removeSuffix(ProduceItem.PIECE_SUFFIX),
                unit = if (ProduceItem.isPieceKey(key)) "szt" else "kg",
            ),
        )
        else forKey(key).map(::groupKey).distinct()

    /** Grupa „ten sam produkt” – jedna karta w wynikach wyszukiwania (null – brak ofert). */
    fun groupOf(key: String): String? = groupsOf(key).firstOrNull()

    /**
     * Ten sam produkt w innych ofertach (także innych sieci), o znanej gramaturze w tej samej jednostce –
     * porównywany ceną za litr albo kg, gdy opakowania są różne; owoce i warzywa – za kg albo sztukę.
     */
    fun related(key: String): List<WebOffer> {
        val own = forKey(key)
        val ownIds = own.map { it.id }.toSet()
        return groupsOf(key)
            .flatMap { byGroup[it].orEmpty() }
            .filter { it.id !in ownIds }
            .distinctBy { it.id }
    }

    /** Czy to porównanie owoców lub warzyw (nazwy ofert różnią się wtedy tylko opisem: „luzem”, „XXL”). */
    fun isProduce(key: String): Boolean = groupsOf(key).any(SameProduct::isProduceGroup)

    /**
     * Zdjęcie oferty, a gdy jej brak – zdjęcie tego samego produktu z innej oferty (z tej samej sieci najpierw):
     * gazetki w PDF nie mają zdjęć, a strona Lidla albo Open Food Facts – tak.
     */
    fun imageFor(o: WebOffer): String? = o.imageUrl ?: byGroup[groupKey(o)].orEmpty()
        .sortedByDescending { it.storeId == o.storeId }.firstNotNullOfOrNull { it.imageUrl }

    /** Zdjęcie karty produktu o kluczu [key] (także owocu lub warzywa – z ofert tej grupy). */
    fun imageFor(key: String): String? = forKey(key).firstNotNullOfOrNull { imageFor(it) }
        ?: groupsOf(key).firstNotNullOfOrNull { g -> byGroup[g].orEmpty().firstNotNullOfOrNull { it.imageUrl } }

    /** Produkt z oferty ze zdjęciem z grupy ([imageFor]). */
    fun product(o: WebOffer): Product = o.toProduct().let { p -> if (p.imageUrl == null) p.copy(imageUrl = imageFor(o)) else p }

    /**
     * Ten sam produkt w aktualnych ofertach, gdy oferty zapisanej w koszyku już nie ma (gazetka się skończyła
     * albo została przeczytana na nowo): po grupie z nazwy i opakowania, najpierw w tej samej sieci.
     */
    fun sameAs(p: Product, today: LocalDate = AppClock.today()): String? {
        if (!p.key.startsWith(WebOffer.KEY_PREFIX) || forKey(p.key).isNotEmpty()) return null
        val storeId = p.key.removePrefix(WebOffer.KEY_PREFIX).substringBefore(':')
        val perKg = p.quantity == "1 kg"
        val pseudo = WebOffer(
            id = p.key, storeId = storeId, name = p.name, price = 0.0, perKg = perKg,
            packaging = p.quantity.takeIf { !perKg },
            category = WebOffer.PRODUCE_CATEGORY.takeIf { Produce.classify(p.name) != null },
        )
        val name = p.name.normalized().trim()
        val candidates = SameProduct.groupKey(pseudo, twoWord)?.let { byGroup[it] }
            ?: all.filter { it.storeId == storeId && it.name.normalized().trim() == name && it.packaging == pseudo.packaging }
        return candidates.sortedWith(
            compareByDescending<WebOffer> { it.storeId == storeId }.thenByDescending { it.isCurrent(today) },
        ).firstOrNull()?.productKey
    }

    /** Oferta dla kodu EAN (nazwa i zdjęcie, gdy produktu nie ma w Open Food Facts). */
    fun offerForEan(ean: String): WebOffer? = byEan[ean]

    fun forKey(key: String): List<WebOffer> = byKey[key].orEmpty()

    fun fetchedDate(storeId: String): LocalDate? = feeds[storeId]?.fetchedAt?.takeIf { it > 0 }?.let {
        java.time.Instant.ofEpochMilli(it).atZone(AppClock.zone()).toLocalDate()
    }

    companion object {
        val EMPTY = WebOffers(emptyMap())
    }
}
