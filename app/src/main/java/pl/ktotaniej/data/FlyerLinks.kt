package pl.ktotaniej.data

/**
 * Gazetka, z której pochodzi oferta, otwarta na stronie z produktem. Strona jest na końcu opisu oferty
 * („Codziennie niskie ceny P - oferta od 07.12, str. 76”), adres gazetki – w [WebOffer.url].
 *
 * - Biedronka: przeglądarka gazetki czyta stronę z „#page=76”;
 * - Lidl, Kaufland: „…/ar/0” → „…/view/flyer/page/76/ar/0”;
 * - Aldi, Auchan, Stokrotka: strony nie da się wskazać w adresie – gazetka otwiera się od początku,
 *   a numer strony jest w tytule.
 * Dino podaje adres produktu, nie gazetki – wtedy null.
 */
object FlyerLinks {
    private val PAGE = Regex(""",?\s*str\.\s*(\d{1,3})\s*$""")
    private val LEAFLET = Regex("""^(https://[^?#]*?)(?:/view/flyer/page/\d+)?/ar/(\d+)/?(?:[?#].*)?$""")
    private val FLYER = Regex("""gazet|leaflet|/press,""", RegexOption.IGNORE_CASE)

    /** Numer strony z opisu: ostatnia część „…, str. 76”. */
    fun page(note: String?): Int? = lastPart(note)?.let { PAGE.find(it) }?.groupValues?.get(1)?.toIntOrNull()
        ?.takeIf { it > 0 }

    /** Tytuł gazetki z opisu, bez numeru strony. */
    fun flyerTitle(note: String?): String? = lastPart(note)?.takeIf { PAGE.containsMatchIn(it) }
        ?.let { PAGE.replace(it, "") }?.trim()?.takeIf { it.isNotEmpty() }

    /** Adres gazetki otwartej na stronie [page]; null, gdy [url] nie prowadzi do gazetki. */
    fun pageUrl(storeId: String?, url: String?, page: Int?): String? {
        val u = url?.takeIf { it.startsWith("https://") && FLYER.containsMatchIn(it) } ?: return null
        if (page == null) return u
        return when (storeId) {
            "biedronka" -> u.substringBefore('#') + "#page=$page"
            "lidl", "kaufland" -> LEAFLET.find(u)?.let { "${it.groupValues[1]}/view/flyer/page/$page/ar/${it.groupValues[2]}" } ?: u
            else -> u
        }
    }

    /** Link do strony gazetki z oferty, null – gdy oferta nie ma gazetki (Dino: strona produktu). */
    fun of(storeId: String?, url: String?, note: String?): Link? {
        val page = page(note)
        val target = pageUrl(storeId, url, page) ?: return null
        return Link(target, page, flyerTitle(note))
    }

    data class Link(val url: String, val page: Int?, val title: String?)

    private fun lastPart(note: String?): String? = note?.split(" · ")?.lastOrNull()?.trim()
}
