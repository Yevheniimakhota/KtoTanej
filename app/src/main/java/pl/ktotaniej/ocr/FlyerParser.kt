package pl.ktotaniej.ocr

import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Stores
import pl.ktotaniej.data.normalized
import java.time.LocalDate
import pl.ktotaniej.util.AppClock

/** Wynik rozpoznania fragmentu gazetki / cenówki. */
data class FlyerParse(
    val price: Double? = null,
    val regularPrice: Double? = null,
    val promo: Promo = Promo(),
    val perKg: Boolean = false,
    val validFrom: LocalDate? = null,
    val validTo: LocalDate? = null,
    val storeId: String? = null,
    val prices: List<Double> = emptyList(),
) {
    val isEmpty: Boolean
        get() = price == null && !promo.isPromo && validFrom == null && validTo == null && storeId == null
}

/**
 * Heurystyczne rozpoznawanie cen i warunków promocji z tekstu (OCR) polskich gazetek:
 * „4,99 zł przy zakupie 2 szt.”, „2+1 gratis”, „-50% na drugi produkt”, „2 za 9,99 zł”,
 * „kup 3 zapłać za 2”, „z Moją Biedronką”, „ważne od 11.12 do 14.12”, „3,99 zł/kg”.
 */
object FlyerParser {

    private val PRICE = Regex("""(?<![\d,.])(\d{1,4})\s?,\s?(\d{2})(?!\d)""")
    private val PRICE_DOT_ZL = Regex("""(?<![\d,.])(\d{1,4})\.(\d{2})(?=\s*(zl|pln))""")
    private val PRICE_SPACE_ZL = Regex("""(?<![\d,.])(\d{1,3}) (\d{2})(?=\s*(zl|pln))""")

    private val QUANTITY_AFTER = Regex("""^(g|kg|ml|l|cl|litr\w*|szt|x)\b""")
    private val UNIT_AFTER = Regex("""^(zl|pln)?\s*/\s*(kg|l\b|litr|100\s?g|100\s?ml)""")
    private val UNIT_AFTER_ZA = Regex("""^(zl|pln)\s*za\s*(1\s*)?(kg|l\b|litr)""")
    // „1 kg = 24,95 zł”, „cena za 1 l 5,99” – ale nie „Olej 1 l 7,99 zł” (to gramatura produktu)
    private val UNIT_BEFORE = Regex("""((1\s*kg|1\s*l|1\s*litr|100\s*g|100\s*ml)\s*[=:]|za\s*(1\s*)?(kg|l|litr|100\s*g|100\s*ml))\s*$""")
    private val KG_HINT = Regex("""(/\s*kg|za\s*(1\s*)?kg|1\s*kg\s*[=:])""")

    private val MULTI = listOf(
        Regex("""przy\s*zakupie\s*(?:min\.?\s*|co\s*najmniej\s*)?(\d{1,2})"""),
        Regex("""kupujac\s*(?:min\.?\s*)?(\d{1,2})"""),
        Regex("""(\d{1,2})\s*(?:szt|op|opak)\w*\.?\s*(?:lub|i)\s*wiecej"""),
    )
    private val N_FOR = Regex("""(?<![\d,.+])([2-9])\s*(?:szt\.?\s*)?za\s*(\d{1,4})(?:\s?[,.]\s?(\d{2}))?(?!\d)""")
    private val PLUS = Regex("""(?<![\d,.])(\d)\s*\+\s*(\d)(?![\d,.%])""")
    private val BUY_PAY = Regex("""kup\s*(\d)\s*,?\s*(?:a\s*)?(?:zaplac|placisz)\s*za\s*(\d)""")
    private val NTH_A = Regex("""(drug|trzec|czwart|2\s*\.|3\s*\.|4\s*\.)\w*\s*(?:sztuk\w*|produkt\w*|opakowan\w*)?\s*(?:taniej\s*)?(?:o\s*|za\s*)?-?\s*(\d{1,3})\s*%""")
    private val NTH_B = Regex("""-?\s*(\d{1,3})\s*%\s*(?:taniej\s*)?(?:na|za)\s*(drug|trzec|czwart|2\s*\.|3\s*\.|4\s*\.)""")
    private val PERCENT = Regex("""-\s?(\d{1,2})\s?%""")

    private val LOYALTY = listOf(
        "z karta", "z aplikacja", "w aplikacji", "z aplikacji", "moja biedronka", "lidl plus",
        "kaufland card", "z kuponem", "kuponem", "z kartą", "karta moja", "programem lojal", "mojego auchan",
        "z apka", "w apce",
    )

    private const val D = """(\d{1,2})\.(\d{1,2})(?:\.(\d{2,4}))?"""
    private val RANGE = Regex("""(?<![\d,.])$D\s*(?:r\.?)?\s*(?:-|–|—|do)\s*$D(?![\d,])""")
    private val FROM = Regex("""\bod\s*(?:[a-z]+\s*)?(?:\(?\s*)$D(?![\d,])""")
    private val TO = Regex("""\bdo\s*(?:[a-z]+\s*)?(?:\(?\s*)$D(?![\d,])""")

    fun parse(raw: String, today: LocalDate = AppClock.today()): FlyerParse {
        val n = raw.normalized().replace('\n', ' ').replace(Regex("[ \t]+"), " ")

        // --- ceny ---
        data class Hit(val value: Double, val start: Int, val end: Int)
        val hits = (PRICE.findAll(n) + PRICE_DOT_ZL.findAll(n) + PRICE_SPACE_ZL.findAll(n))
            .map { Hit("${it.groupValues[1]}.${it.groupValues[2]}".toDouble(), it.range.first, it.range.last + 1) }
            .distinctBy { it.start }
            .sortedBy { it.start }
            .toList()
        val main = ArrayList<Double>()
        val perKgPrices = ArrayList<Double>()
        for (h in hits) {
            if (h.value <= 0.0) continue
            val after = n.substring(h.end, minOf(n.length, h.end + 14)).trimStart()
            val before = n.substring(maxOf(0, h.start - 16), h.start)
            when {
                QUANTITY_AFTER.containsMatchIn(after) -> Unit // „0,75 l”, „1,00 kg” – to ilość, nie cena
                UNIT_AFTER.containsMatchIn(after) || UNIT_AFTER_ZA.containsMatchIn(after) || UNIT_BEFORE.containsMatchIn(before) -> {
                    val ctx = before.takeLast(10) + " " + after.take(10)
                    if (ctx.contains("kg")) perKgPrices += h.value
                }
                else -> main += h.value
            }
        }

        // --- promocje ---
        var promo = Promo()
        var nForTotal: Double? = null
        MULTI.firstNotNullOfOrNull { it.find(n) }?.let { m ->
            val q = m.groupValues[1].toInt()
            if (q in 2..20) promo = Promo(PromoType.MULTI_BUY, qty = q)
        }
        if (promo.type == PromoType.NONE) {
            BUY_PAY.find(n)?.let { m ->
                val buy = m.groupValues[1].toInt()
                val pay = m.groupValues[2].toInt()
                if (buy > pay && pay >= 1) promo = Promo(PromoType.BUY_GET, qty = pay, free = buy - pay)
            }
        }
        if (promo.type == PromoType.NONE) {
            N_FOR.find(n)?.let { m ->
                val count = m.groupValues[1].toInt()
                val whole = m.groupValues[2].toInt()
                val cents = m.groupValues[3]
                if (cents.isEmpty() && whole in 1 until count && !n.substring(m.range.last + 1).trimStart().startsWith("zl")) {
                    promo = Promo(PromoType.BUY_GET, qty = whole, free = count - whole) // „3 za 2”
                } else {
                    nForTotal = "$whole.${cents.ifEmpty { "00" }}".toDouble()
                    promo = Promo(PromoType.MULTI_BUY, qty = count) // „2 za 9,99 zł”
                }
            }
        }
        if (promo.type == PromoType.NONE) {
            PLUS.find(n)?.let { m ->
                val a = m.groupValues[1].toInt()
                val b = m.groupValues[2].toInt()
                if (a >= 1 && b >= 1 && a + b <= 10) promo = Promo(PromoType.BUY_GET, qty = a, free = b)
            }
        }
        if (promo.type == PromoType.NONE) {
            val nth = NTH_A.find(n)?.let { ordinal(it.groupValues[1]) to it.groupValues[2].toInt() }
                ?: NTH_B.find(n)?.let { ordinal(it.groupValues[2]) to it.groupValues[1].toInt() }
            if (nth != null && nth.first >= 2 && nth.second in 1..100) {
                promo = Promo(PromoType.NTH_DISCOUNT, qty = nth.first, percent = nth.second)
            }
        }
        if (promo.type == PromoType.NONE && PERCENT.containsMatchIn(n)) promo = Promo(PromoType.DISCOUNT)
        val loyalty = LOYALTY.any { n.contains(it) }
        promo = promo.copy(loyalty = loyalty)

        // --- wybór ceny ---
        val mainDistinct = main.distinct()
        var perKg = false
        var price: Double?
        var regular: Double? = null
        when {
            nForTotal != null -> {
                price = nForTotal!! / promo.qty
                regular = mainDistinct.filter { it != nForTotal && it > price!! }.maxOrNull()
            }
            mainDistinct.isEmpty() && perKgPrices.isNotEmpty() -> {
                perKg = true
                val kg = perKgPrices.distinct()
                price = kg.min()
                regular = kg.max().takeIf { kg.size > 1 && it > price!! && it / price!! <= 5 }
            }
            promo.type == PromoType.BUY_GET || promo.type == PromoType.NTH_DISCOUNT -> price = mainDistinct.maxOrNull()
            mainDistinct.size >= 2 -> {
                price = mainDistinct.min()
                regular = mainDistinct.max().takeIf { it / price!! <= 5 }
            }
            else -> price = mainDistinct.firstOrNull()
        }
        if (!perKg && price != null && mainDistinct.size == 1 && KG_HINT.containsMatchIn(n) && perKgPrices.isEmpty()) {
            // „cena za kg” bez ukośnika przy samej cenie
            perKg = n.contains("za kg") || n.contains("cena za 1 kg")
        }

        // --- daty ---
        var from: LocalDate? = null
        var to: LocalDate? = null
        RANGE.find(n)?.let { m ->
            val g = m.groupValues
            from = date(g[1], g[2], g[3], today)
            to = date(g[4], g[5], g[6], today)
        }
        if (from == null) FROM.find(n)?.let { m -> from = date(m.groupValues[1], m.groupValues[2], m.groupValues[3], today) }
        if (to == null) TO.find(n)?.let { m -> to = date(m.groupValues[1], m.groupValues[2], m.groupValues[3], today) }
        if (from != null && to != null && to!!.isBefore(from!!)) {
            // np. 29.12–04.01: koniec w następnym roku
            to = to!!.plusYears(1)
        }

        return FlyerParse(
            price = price,
            regularPrice = regular,
            promo = promo,
            perKg = perKg,
            validFrom = from,
            validTo = to,
            storeId = Stores.match(raw)?.id,
            prices = (mainDistinct + perKgPrices).distinct(),
        )
    }

    private fun ordinal(s: String): Int = when {
        s.startsWith("drug") -> 2
        s.startsWith("trzec") -> 3
        s.startsWith("czwart") -> 4
        else -> s.filter(Char::isDigit).toIntOrNull() ?: 0
    }

    private fun date(d: String, m: String, y: String, today: LocalDate): LocalDate? {
        val day = d.toIntOrNull() ?: return null
        val month = m.toIntOrNull() ?: return null
        if (day !in 1..31 || month !in 1..12) return null
        val explicitYear = y.toIntOrNull()?.let { if (it < 100) 2000 + it else it }
        return runCatching {
            if (explicitYear != null) return@runCatching LocalDate.of(explicitYear, month, day)
            var candidate = LocalDate.of(today.year, month, day)
            if (candidate.isBefore(today.minusDays(180))) candidate = candidate.plusYears(1)
            if (candidate.isAfter(today.plusDays(180))) candidate = candidate.minusYears(1)
            candidate
        }.getOrNull()
    }
}
