package pl.ktotaniej.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Promocje z publicznych stron kategorii lidl.pl. Każdy kafelek produktu ma w atrybucie
 * `data-grid-data` JSON z ceną, warunkami („cena za 1 szt. przy zakupie 2 szt.”) i datami,
 * w których oferta obowiązuje w sklepach stacjonarnych.
 */
object LidlParser {
    const val STORE_ID = "lidl"
    const val BASE = "https://www.lidl.pl"

    /** Strona „Żywność i napoje” – ma własne promocje i linki do kategorii. */
    const val START_PATH = "/c/zywnosc-i-napoje/s10068374"

    private val ZONE: ZoneId = ZoneId.of("Europe/Warsaw")

    /**
     * Kategorie spożywcze (slug z adresu lidl.pl – nazwy w języku aplikacji są w zasobach).
     * Tylko pierwsze strony kategorii – robots.txt nie pozwala na `?offset=`.
     */
    val FOOD_CATEGORIES: List<String> = listOf(
        "owoce-i-warzywa",
        "mieso-i-drob",
        "ryby-i-owoce-morza",
        "sery-nabial-i-jaja",
        "piekarnia",
        "spizarnia",
        "slodycze-i-przekaski",
        "napoje",
        "mrozonki-mrozona-zywnosc",
    )

    /** Na wypadek, gdyby strona startowa nie miała linków (adresy z grudnia 2026). */
    val DEFAULT_CATEGORY_PATHS: List<Pair<String, String>> = listOf(
        "/h/owoce-i-warzywa/h10071012",
        "/h/mieso-i-drob/h10095752",
        "/h/sery-nabial-i-jaja/h10095761",
        "/h/piekarnia/h10096086",
        "/h/spizarnia/h10096095",
        "/h/slodycze-i-przekaski/h10096205",
        "/h/napoje/h10071022",
        "/h/mrozonki-mrozona-zywnosc/h10071049",
    ).map { it to it.split('/')[2] }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val GRID = Regex("""data-grid-data="([^"]*)"""")
    private val CATEGORY_LINK = Regex("""href="(/h/([a-z0-9-]+)/h\d+)"""")
    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#\d+|quot|amp|lt|gt|apos|nbsp);""")

    private val MARKER = Regex("""przed obniżką|poza promocją""", RegexOption.IGNORE_CASE)
    private val REGULAR = Regex(
        """(?:przed obniżką|poza promocją)(?:\s*/\s*cena poza promocją)?\s*:\s*(?:1 kg = )?(\d+,\d{2})""",
        RegexOption.IGNORE_CASE,
    )
    private val PER_KG = Regex("""1 kg = (\d+,\d{2})""")
    private val MULTI_WITH_PRICE = Regex(
        """przy zakupie (\d+) (?:szt|opak)\.?(?: lub wielokrotności \d+ (?:szt|opak)\.?)?\s*:\s*(\d+,\d{2})""",
        RegexOption.IGNORE_CASE,
    )
    private val MULTI = Regex("""cena za 1 (?:szt|opak)\.? przy zakupie (\d+)""", RegexOption.IGNORE_CASE)
    private val MULTIPLES = Regex("""wielokrotno""", RegexOption.IGNORE_CASE)
    private val LIMIT = Regex("""Limit:\s*(.+?)\.?\s*(?:Szczegóły|$)""", RegexOption.IGNORE_CASE)
    private val DEPOSIT = Regex("""kaucja\s*(\d+,\d{2})\s*zł""", RegexOption.IGNORE_CASE)

    /** Linki (adres → slug) do kategorii spożywczych ze strony startowej, w kolejności [FOOD_CATEGORIES]. */
    fun categoryLinks(html: String): List<Pair<String, String>> {
        val found = CATEGORY_LINK.findAll(html).map { it.groupValues[2] to it.groupValues[1] }.toMap()
        return FOOD_CATEGORIES.mapNotNull { slug -> found[slug]?.let { it to slug } }
    }

    fun parsePage(html: String, category: String?): List<WebOffer> =
        GRID.findAll(html).mapNotNull { m ->
            runCatching {
                val obj = json.parseToJsonElement(unescape(m.groupValues[1])) as? JsonObject
                obj?.let { parseItem(it, category) }
            }.getOrNull()
        }.distinctBy { it.id }.toList()

    fun parseItem(obj: JsonObject, category: String?): WebOffer? {
        val productId = obj.long("productId") ?: obj.long("itemId") ?: return null
        val title = (obj.str("fullTitle") ?: obj.str("title"))?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val prices = obj.obj("regionsPrices")?.let { rp -> rp.obj("1") ?: rp.values.firstOrNull() as? JsonObject }
        val plus = prices?.obj("currentLidlPlusPrice")?.obj("price")
        val standard = prices?.obj("currentPrice")?.let { it.obj("price") ?: it }
        val p = plus ?: standard ?: return null
        val shown = p.double("price")?.takeIf { it > 0 } ?: return null
        val old = p.double("oldPrice") ?: p.obj("discount")?.double("deletedPrice")
        val packaging = p.obj("packaging")?.str("text")?.trim()?.takeIf { it.isNotEmpty() }
        val text = p.obj("basePrice")?.str("text").orEmpty().replace(Regex("\\s+"), " ").trim()

        val zone = obj.str("timezoneId")?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZONE
        val (validFrom, validTo) = window(
            storeStart = obj.long("storeStartDate")?.let { epochDate(it, zone) },
            storeEnd = obj.long("storeEndDate")?.let { epochDate(it, zone) },
            priceStart = p.str("startDate")?.let { isoDate(it, zone) },
            priceEnd = p.str("endDate")?.let { isoDate(it, zone) },
        )

        val packIsKg = packaging?.normalized()?.replace(" ", "") == "1kg"
        val loose = title.normalized().contains("luzem") || (packIsKg && !text.contains("opak"))
        val marker = MARKER.find(text)?.range?.first
        val before = if (marker != null) text.substring(0, marker) else text
        val after = if (marker != null) text.substring(marker) else ""

        var price = shown
        var regular: Double? = if (loose) {
            // na wagę: cena może być podana za 100 g, dlatego bierzemy „1 kg = …”
            PER_KG.find(before)?.let { price = num(it.groupValues[1]) }
            PER_KG.find(after)?.let { num(it.groupValues[1]) } ?: if (packIsKg) old else null
        } else {
            REGULAR.find(text)?.let { num(it.groupValues[1]) } ?: old
        }
        if (regular == null && plus != null && standard != null) {
            regular = standard.double("price")
        }

        val multiPrice = MULTI_WITH_PRICE.find(text)
        val multiQty = MULTI.find(text)?.groupValues?.get(1)?.toIntOrNull()
        val multiples = MULTIPLES.containsMatchIn(text)
        var promo = when {
            multiPrice != null && (multiPrice.groupValues[1].toIntOrNull() ?: 0) > 1 -> {
                // „Cena poza promocją: 4,99/szt. Cena za 1 szt. przy zakupie 2 szt.: 2,49/szt.”
                regular = regular ?: price
                price = num(multiPrice.groupValues[2])
                Promo(PromoType.MULTI_BUY, qty = multiPrice.groupValues[1].toInt(), multiples = multiples)
            }
            multiQty != null && multiQty > 1 -> Promo(PromoType.MULTI_BUY, qty = multiQty, multiples = multiples)
            regular != null && regular > price + 0.004 -> Promo(PromoType.DISCOUNT)
            else -> Promo()
        }
        if (promo.type != PromoType.NONE && plus != null) promo = promo.copy(loyalty = true)
        val reg = regular
        if (reg != null && reg < price - 0.004) regular = null

        val note = listOfNotNull(
            LIMIT.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { "Limit: $it" },
            DEPOSIT.find(text)?.let { "+ kaucja ${it.groupValues[1]} zł" },
            "Lidl Plus".takeIf { plus != null && promo.type == PromoType.NONE },
        ).joinToString(" · ").takeIf { it.isNotEmpty() }

        return WebOffer(
            id = WebOffer.key(STORE_ID, productId.toString()),
            storeId = STORE_ID,
            name = title,
            packaging = packaging,
            imageUrl = obj.str("image"),
            url = obj.str("canonicalUrl")?.let { if (it.startsWith("http")) it else BASE + it },
            category = category,
            price = round2(price),
            regularPrice = regular?.let(::round2),
            promo = promo,
            perKg = loose,
            validFrom = validFrom?.toString(),
            validTo = validTo?.toString(),
            note = note,
            produceKey = if (loose) Produce.matchTitle(title)?.key else null,
        )
    }

    /**
     * Okres ważności w sklepach stacjonarnych. Daty „storeStart/EndDate” to dni, w których produkt jest
     * w sklepach (np. tylko sobota 12.12); daty ceny to okres publikacji na stronie (zwykle dłuższy).
     */
    internal fun window(
        storeStart: LocalDate?,
        storeEnd: LocalDate?,
        priceStart: LocalDate?,
        priceEnd: LocalDate?,
    ): Pair<LocalDate?, LocalDate?> = when {
        storeStart != null && storeEnd != null && !storeEnd.isBefore(storeStart) -> storeStart to storeEnd
        storeStart != null -> storeStart to priceEnd
        // promocja w sklepach skończyła się przed nowym okresem publikacji
        storeEnd != null && priceStart != null && storeEnd.isBefore(priceStart) -> null to storeEnd
        storeEnd != null -> priceStart to storeEnd
        else -> priceStart to priceEnd
    }

    internal fun unescape(s: String): String = ENTITY.replace(s) { m ->
        when (val e = m.groupValues[1]) {
            "quot" -> "\""
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "apos" -> "'"
            "nbsp" -> " "
            else -> {
                val code = if (e.startsWith("#x")) e.substring(2).toIntOrNull(16) else e.substring(1).toIntOrNull()
                code?.let { String(Character.toChars(it)) } ?: m.value
            }
        }
    }

    private fun epochDate(seconds: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(seconds).atZone(zone).toLocalDate()

    private fun isoDate(text: String, zone: ZoneId): LocalDate? =
        runCatching { Instant.parse(text).atZone(zone).toLocalDate() }.getOrNull()
            ?: runCatching { LocalDate.parse(text.take(10)) }.getOrNull()

    private fun num(s: String): Double = s.replace(',', '.').toDouble()

    private fun round2(v: Double): Double = Math.round(v * 100) / 100.0

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.prim(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
    private fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.long(key: String): Long? = prim(key)?.longOrNull
    private fun JsonObject.double(key: String): Double? = prim(key)?.doubleOrNull
}
