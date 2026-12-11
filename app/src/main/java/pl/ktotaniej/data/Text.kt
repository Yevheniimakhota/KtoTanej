package pl.ktotaniej.data

import java.text.Normalizer

private val MARKS = Regex("\\p{M}+")

/** Małe litery bez polskich znaków: „Żółć” → „zolc”. */
fun String.normalized(): String {
    val lower = lowercase().replace('ł', 'l')
    return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(MARKS, "")
}

object Ean {
    /** Kod EAN-8 / UPC-A / EAN-13 / EAN-14 z poprawną cyfrą kontrolną. */
    fun isValid(code: String): Boolean {
        if (code.length !in VALID_LENGTHS || !code.all(Char::isDigit)) return false
        val digits = code.map { it - '0' }
        val body = digits.dropLast(1).reversed()
        val sum = body.mapIndexed { i, d -> if (i % 2 == 0) d * 3 else d }.sum()
        return (10 - sum % 10) % 10 == digits.last()
    }

    /** UPC-A (12 cyfr) zapisujemy jak EAN-13 – tak jak Open Food Facts. */
    fun normalize(code: String): String {
        val digits = code.filter(Char::isDigit)
        return if (digits.length == 12) "0$digits" else digits
    }

    private val VALID_LENGTHS = setOf(8, 12, 13, 14)
}
