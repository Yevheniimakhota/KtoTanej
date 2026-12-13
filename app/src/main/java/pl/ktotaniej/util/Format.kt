package pl.ktotaniej.util

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val pl: Locale = Locale.forLanguageTag("pl-PL")
    private val shortDate = DateTimeFormatter.ofPattern("dd.MM")
    private val fullDate = DateTimeFormatter.ofPattern("dd.MM.yy")

    /** 4.99 → „4,99 zł” */
    fun price(v: Double): String = String.format(pl, "%.2f zł", v)

    /** 4.99 → „4,99” */
    fun amount(v: Double): String = String.format(pl, "%.2f", v)

    /** Cena przybliżona (sprzed promocji, która się skończyła): „~4,99 zł”. */
    fun price(v: Double, approximate: Boolean): String = (if (approximate) "~" else "") + price(v)

    /** „~4,99” – jak [price] bez „zł”. */
    fun amount(v: Double, approximate: Boolean): String = (if (approximate) "~" else "") + amount(v)

    /** Jednostka ceny: „kg”, „l”, „szt.”. */
    fun unit(u: String): String = if (u == "szt") "szt." else u

    /** Opakowanie z ilości w kg / l / szt.: (0.5, kg) → „500 g”, (1.75, l) → „1,75 l”, (2, szt) → „2 szt.”. */
    fun pack(a: Pair<Double, String>): String {
        val (v, u) = a
        return when {
            u == "kg" && v < 1 -> num(v * 1000) + " g"
            u == "l" && v < 1 -> num(v * 1000) + " ml"
            else -> num(v) + " " + unit(u)
        }
    }

    private fun num(v: Double): String = if (kotlin.math.abs(v - Math.round(v)) < 1e-6) Math.round(v).toString()
    else String.format(pl, "%.2f", v).trimEnd('0').trimEnd(',')

    fun date(d: LocalDate?, today: LocalDate = AppClock.today()): String {
        if (d == null) return ""
        return if (d.year == today.year) d.format(shortDate) else d.format(fullDate)
    }

    fun fullDate(d: LocalDate): String = d.format(fullDate)

    /** „4,99” / „4.99” / „4 zł” → 4.99 */
    fun parsePrice(text: String): Double? {
        val cleaned = text.trim().lowercase().removeSuffix("zł").removeSuffix("zl").trim().replace(',', '.').replace(" ", "")
        return cleaned.toDoubleOrNull()?.takeIf { it > 0 && it < 100000 }
    }
}
