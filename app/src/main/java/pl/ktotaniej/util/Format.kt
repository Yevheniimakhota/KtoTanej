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

    /** Jednostka ceny: „kg”, „l”, „szt.”. */
    fun unit(u: String): String = if (u == "szt") "szt." else u

    fun date(d: LocalDate?, today: LocalDate = LocalDate.now()): String {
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
