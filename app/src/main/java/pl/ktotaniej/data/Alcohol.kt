package pl.ktotaniej.data

import java.time.LocalDate

/**
 * Alkohol (piwo, wino, wódka…) z gazetek ma własną kategorię [CATEGORY] (tools/flyers/ktfeed/model.py).
 * Pokazujemy go dopiero, gdy użytkownik potwierdzi, że ma ukończone 18 lat ([Settings.showAlcohol]) –
 * sprzedaż alkoholu niepełnoletnim jest w Polsce zabroniona, a reklama alkoholu ograniczona.
 */
object Alcohol {
    const val CATEGORY = "alkohol"

    /** Gazetki z samym alkoholem: „Barek Kauflandu”, „Katalog alkoholi mocnych i win”, „Czas na Toast”. */
    private val FLYER = Regex("""alkohol|barek|toast|\bpiw|\bwin[oa]?\b""", RegexOption.IGNORE_CASE)

    fun isAlcohol(o: WebOffer): Boolean = o.category == CATEGORY
    fun isAlcohol(d: Deal): Boolean = d.category == CATEGORY
    fun isAlcohol(f: StoreFlyer): Boolean = FLYER.containsMatchIn(f.title)

    /** Oferty bez alkoholu – ten sam obiekt, gdy alkoholu w nich nie ma (indeksy liczą się od nowa tylko w razie potrzeby). */
    fun hide(w: WebOffers): WebOffers {
        val any = w.all.any(::isAlcohol) || w.deals.any(::isAlcohol) || w.flyers.any(::isAlcohol)
        if (!any) return w
        return WebOffers(
            w.feeds.mapValues { (_, f) ->
                f.copy(
                    offers = f.offers.filterNot(::isAlcohol),
                    deals = f.deals.filterNot(::isAlcohol),
                    flyers = f.flyers.filterNot(::isAlcohol),
                )
            },
        )
    }

    /**
     * Ile ofert i promocji z alkoholem w wybranych sieciach pasuje do zapytania – do podpowiedzi
     * „pokaż alkohol (18+)” w wyszukiwarce, gdy alkohol jest ukryty. [queries] – zapytanie i jego wersja po polsku.
     */
    fun matching(queries: List<String>, w: WebOffers, stores: Collection<String>, today: LocalDate): Int {
        val wordSets = queries.map { q -> q.normalized().split(Regex("\\s+")).filter { it.isNotBlank() } }
            .filter { it.isNotEmpty() && it.joinToString("").length >= 2 }
        if (wordSets.isEmpty()) return 0
        val offers = w.all.count { o ->
            isAlcohol(o) && o.storeId in stores && !o.isEnded(today) &&
                o.name.normalized().let { text -> wordSets.any { ws -> ws.all { text.contains(it) } } }
        }
        val deals = w.deals.filter { isAlcohol(it) && it.storeId in stores && !it.isEnded(today) }
        val dealHits = if (deals.isEmpty()) 0 else queries.flatMap { DealMatch.forQuery(it, deals) }.distinctBy { it.id }.size
        return offers + dealHits
    }
}
