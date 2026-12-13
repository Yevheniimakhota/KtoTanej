package pl.ktotaniej.data

import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * Promocja bez ceny jednego produktu z gazetki: „3+3 gratis na wszystkie jogurty”, „drugi tańszy −50% na
 * wszystkie kawy marki X”, „drugi za 1 zł”. Każdy produkt kosztuje inaczej, więc nie ma czego porównać,
 * ale warto wiedzieć, że w sieci jest promocja (tools/flyers/ktfeed/deals.py).
 *  - [upTo] – „do −50%” (procent najwyżej), [atLeast] – „minimum −40%”,
 *  - [secondFor] – cena drugiej sztuki („drugi za 1 zł”),
 *  - [price] – wszystkie produkty promocji w tej samej cenie (rzadko).
 */
@Serializable
data class Deal(
    val id: String,
    val storeId: String,
    val name: String,
    val promo: Promo = Promo(),
    val upTo: Boolean = false,
    val atLeast: Boolean = false,
    val secondFor: Double? = null,
    val price: Double? = null,
    val category: String? = null,
    val url: String? = null,
    val validFrom: String? = null,
    val validTo: String? = null,
    val note: String? = null,
) {
    fun validFromDate(): LocalDate? = validFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun validToDate(): LocalDate? = validTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun isCurrent(today: LocalDate): Boolean =
        validToDate()?.isBefore(today) != true && validFromDate()?.isAfter(today) != true

    fun isUpcoming(today: LocalDate): Boolean = validFromDate()?.isAfter(today) == true

    fun isEnded(today: LocalDate): Boolean = validToDate()?.isBefore(today) == true
}

/**
 * Dopasowanie promocji do zapytania i do produktu.
 *
 * Słowa porównujemy po rdzeniu („jogurt” – „jogurty”, „herbata” – „herbaty”), bez słów ogólnych („wszystkie
 * produkty marki”). Zapytanie pasuje, gdy każde jego słowo jest w nazwie promocji albo promocja jest ogólniejsza
 * („jogurt danone” → „Wszystkie jogurty”). Produkt pasuje ostrożniej: marka promocji (słowo z wielkiej litery) musi
 * być w nazwie produktu, a rodzaj produktu („jogurty”) – też, jeśli promocja go podaje.
 */
object DealMatch {
    private val GENERIC = setOf(
        "wszystkie", "wszystkich", "produkty", "produktow", "artykuly", "art", "marki", "marek", "wybrane", "rodzaje",
        "linii", "oraz", "lub", "dla", "the", "caly", "asortyment", "cala", "oferta",
    )
    private val SMALL = setOf("i", "w", "z", "ze", "do", "na", "od", "o", "a")
    private val WORD = Regex("""[\p{L}\d'’-]+""")

    /** Słowa znaczące nazwy (bez polskich znaków, małymi literami). */
    fun words(text: String): List<String> =
        WORD.findAll(text).map { it.value.normalized().trim('-', '\'', '’') }
            .filter { it.length >= 2 && it !in SMALL && it !in GENERIC && !it.all(Char::isDigit) }
            .toList()

    /** Końcówki odmiany (bez polskich znaków), od najdłuższej. */
    private val ENDINGS = listOf("ami", "ach", "ow", "om", "ek", "ki", "ka", "ko", "a", "e", "i", "o", "u", "y")

    /** Rdzeń słowa: bez końcówki, jeśli zostają co najmniej 3 litery („jogurty” → „jogurt”, „masło” → „masl”). */
    fun stem(word: String): String =
        ENDINGS.firstOrNull { word.endsWith(it) && word.length - it.length >= 3 }?.let { word.dropLast(it.length) } ?: word

    /** Ten sam rdzeń: „jogurt” ~ „jogurty”, „ser” ~ „serek”, ale nie „ser” ~ „sernik” ani „masło” ~ „masy”. */
    fun same(a: String, b: String): Boolean {
        if (a == b) return true
        val sa = stem(a)
        val sb = stem(b)
        if (sa == sb) return true
        // „napój” ~ „napoje”, „herbat” ~ „herbatk” – dłuższe rdzenie różniące się jedną literą na końcu
        return minOf(sa.length, sb.length) >= 5 && kotlin.math.abs(sa.length - sb.length) <= 1 &&
            (sa.startsWith(sb) || sb.startsWith(sa))
    }

    private fun covered(needles: List<String>, hay: List<String>) = needles.all { n -> hay.any { same(n, it) } }

    /** Promocje pasujące do zapytania (już po polsku). */
    fun forQuery(query: String, deals: List<Deal>): List<Deal> {
        val q = words(query).filter { it.length >= 3 }
        if (q.isEmpty()) return emptyList()
        return deals.filter { d ->
            val w = words(d.name)
            w.isNotEmpty() && (covered(q, w) || (q.any { qw -> w.any { same(qw, it) } } && covered(w, q)))
        }
    }

    /** Marki promocji: słowa z wielkiej litery poza pierwszym („Wszystkie herbaty Lipton” → lipton). */
    private fun brands(name: String): List<String> =
        WORD.findAll(name).drop(1).map { it.value }.filter { it.first().isUpperCase() }
            .map { it.normalized() }.filter { it !in GENERIC && it !in SMALL }.toList()

    /** Promocje, które obejmują produkt (karta produktu). */
    fun forProduct(productName: String, deals: List<Deal>): List<Deal> {
        val p = words(productName)
        if (p.isEmpty()) return emptyList()
        return deals.filter { d ->
            val brand = brands(d.name)
            val kinds = words(d.name).filter { k -> brand.none { same(it, k) } }
            when {
                brand.isNotEmpty() -> covered(brand, p) && (kinds.isEmpty() || kinds.any { k -> p.any { same(k, it) } })
                else -> kinds.isNotEmpty() && kinds.size <= 3 && covered(kinds, p)
            }
        }
    }
}
