package pl.ktotaniej.ui.screens

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.updateAndGet
import pl.ktotaniej.data.Alcohol
import pl.ktotaniej.data.BiedronkaFlyers
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffers
import java.time.LocalDate
import kotlin.math.roundToInt

/** Kolejność promocji „Dziś”: kategoriami, największa obniżka, kończące się najpierw, najtańsze. */
enum class OfferSort { CATEGORY, DISCOUNT, ENDING, PRICE }

/** Wybór na liście promocji: sieć, kolejność, kategoria (null – wszystkie). */
data class FlyerFilters(
    val store: String? = null,
    val sort: OfferSort = OfferSort.CATEGORY,
    val category: String? = null,
)

/** Dział listy „Dziś” przy kolejności kategoriami: najpierw ceny, potem „3+3 na wszystkie …”. */
data class FlyerSection(val category: String?, val offers: List<WebOffer>, val deals: List<Deal>)

/** Listy zakładek „Dziś”, „Wkrótce” i „Gazetki” – gotowe do pokazania. */
data class FlyerLists(
    /** Wszystkie dzisiejsze i przyszłe oferty (liczby na zakładkach i przy sieciach). */
    val allToday: List<WebOffer>,
    val allSoon: List<WebOffer>,
    val todayCounts: Map<String, Int>,
    val soonCounts: Map<String, Int>,
    val storeFlyers: List<StoreFlyer>,
    /** Po wyborze sieci, kategorii i kolejności. */
    val today: List<WebOffer>,
    val soon: List<WebOffer>,
    val dealsToday: List<Deal>,
    val dealsSoon: List<Deal>,
    /** Kategorie z liczbą ofert i promocji bez ceny w wybranej sieci, w kolejności działów. */
    val categories: List<Pair<String?, Int>>,
    /** Tylko przy kolejności [OfferSort.CATEGORY]. */
    val sections: List<FlyerSection>,
) {
    companion object {
        val EMPTY = FlyerLists(
            emptyList(), emptyList(), emptyMap(), emptyMap(), emptyList(),
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        )

        /** Kolejność kategorii jak na stronie sklepu; bez kategorii – na końcu. */
        val CATEGORY_ORDER: List<String> = listOf(
            "owoce-i-warzywa",
            "mieso-i-drob",
            "ryby-i-owoce-morza",
            "sery-nabial-i-jaja",
            "piekarnia",
            "spizarnia",
            "slodycze-i-przekaski",
            "napoje",
            "mrozonki-mrozona-zywnosc",
            "dania-gotowe",
            Alcohol.CATEGORY,
            "chemia-i-kosmetyki",
            "dla-zwierzat",
        )

        fun categoryIndex(category: String?): Int =
            CATEGORY_ORDER.indexOf(category).let { if (it < 0) CATEGORY_ORDER.size else it }

        /** Obniżka w procentach względem ceny regularnej (dla promocji „od 2 szt.” – cena za sztukę w promocji). */
        fun discountPercent(o: WebOffer): Int? {
            val regular = o.regularPrice ?: return null
            if (regular <= 0 || o.price >= regular) return null
            return ((1 - o.price / regular) * 100).roundToInt().takeIf { it >= 1 }
        }

        /** Część niezależna od wyboru na ekranie – liczona raz na nowe oferty, dzień albo wybór sieci w ustawieniach. */
        internal class Base(
            val allToday: List<WebOffer>,
            val allSoon: List<WebOffer>,
            val dealsToday: List<Deal>,
            val dealsSoon: List<Deal>,
            val storeFlyers: List<StoreFlyer>,
        )

        internal fun base(web: WebOffers, today: LocalDate, selected: List<String>): Base = Base(
            // kategoriami; w kategorii najpierw największe obniżki, potem reszta alfabetycznie
            allToday = web.all.filter { it.isCurrent(today) }.sortedWith(
                compareBy<WebOffer> { categoryIndex(it.category) }
                    .thenByDescending { discountPercent(it) ?: -1 }
                    .thenBy { it.name },
            ),
            allSoon = web.all.filter { it.isUpcoming(today) }
                .sortedWith(compareBy<WebOffer> { it.validFrom }.thenBy { categoryIndex(it.category) }.thenBy { it.name }),
            // promocje bez ceny jednego produktu („3+3 na wszystkie jogurty”) – tylko z wybranych sieci
            dealsToday = web.deals.filter { it.isCurrent(today) && it.storeId in selected },
            dealsSoon = web.deals.filter { it.isUpcoming(today) && it.storeId in selected },
            storeFlyers = BiedronkaFlyers.relevant(web.flyers, today),
        )

        internal fun build(base: Base, f: FlyerFilters): FlyerLists {
            val inStore: (String) -> Boolean = { f.store == null || it == f.store }
            val inCategory: (String?) -> Boolean = { f.category == null || it == f.category }
            val filtered = base.allToday.filter { inStore(it.storeId) && inCategory(it.category) }
            val today = when (f.sort) {
                OfferSort.CATEGORY -> filtered
                OfferSort.DISCOUNT -> filtered.sortedWith(compareByDescending<WebOffer> { discountPercent(it) ?: -1 }.thenBy { it.name })
                OfferSort.ENDING -> filtered.sortedWith(
                    compareBy<WebOffer> { it.validToDate() ?: LocalDate.MAX }.thenBy { categoryIndex(it.category) }.thenBy { it.name },
                )
                OfferSort.PRICE -> filtered.sortedWith(compareBy<WebOffer> { it.price }.thenBy { it.name })
            }
            val storeDealsToday = base.dealsToday.filter { inStore(it.storeId) }
            val dealsToday = storeDealsToday.filter { inCategory(it.category) }
                .sortedWith(compareBy<Deal>({ categoryIndex(it.category) }, { it.validTo ?: "9999" }, { it.name }))
            val dealsSoon = base.dealsSoon.filter { inStore(it.storeId) }
                .sortedWith(compareBy<Deal>({ it.validFrom }, { categoryIndex(it.category) }, { it.name }))
            val categories = (base.allToday.filter { inStore(it.storeId) }.map { it.category } + storeDealsToday.map { it.category })
                .groupingBy { it }.eachCount()
                .entries.sortedBy { categoryIndex(it.key) }.map { it.key to it.value }
            val sections = if (f.sort != OfferSort.CATEGORY) emptyList() else {
                val byCat = today.groupBy { it.category }
                val dealsByCat = dealsToday.groupBy { it.category }
                (byCat.keys + dealsByCat.keys).distinct().sortedBy { categoryIndex(it) }
                    .map { FlyerSection(it, byCat[it].orEmpty(), dealsByCat[it].orEmpty()) }
            }
            return FlyerLists(
                allToday = base.allToday,
                allSoon = base.allSoon,
                todayCounts = base.allToday.groupingBy { it.storeId }.eachCount(),
                soonCounts = base.allSoon.groupingBy { it.storeId }.eachCount(),
                storeFlyers = base.storeFlyers,
                today = today,
                soon = base.allSoon.filter { inStore(it.storeId) },
                dealsToday = dealsToday,
                dealsSoon = dealsSoon,
                categories = categories,
                sections = sections,
            )
        }
    }
}

class FlyersViewModel(
    repo: Repository,
    /** Wybór przetrwa zamknięcie aplikacji przez system (jak wcześniej rememberSaveable). */
    private val saved: SavedStateHandle = SavedStateHandle(),
) : PricesViewModel() {
    private val _filters = MutableStateFlow(
        FlyerFilters(
            store = saved[STORE],
            sort = saved.get<String>(SORT)?.let { s -> OfferSort.entries.firstOrNull { it.name == s } } ?: OfferSort.CATEGORY,
            category = saved[CATEGORY],
        ),
    )
    val filters: StateFlow<FlyerFilters> = _filters.asStateFlow()

    private class Inputs(val web: WebOffers, val today: LocalDate, val selected: List<String>)

    private val base = computedOffMain(
        combine(repo.web, today, repo.data) { w, t, d -> Inputs(w, t, d.settings.selectedStores) },
        same = { a, b -> a.web === b.web && a.today == b.today && a.selected == b.selected },
    ) { i -> FlyerLists.base(i.web, i.today, i.selected) }

    val lists: StateFlow<FlyerLists?> = computedOffMain(
        combine(base, _filters) { b, f -> b to f },
        same = { a, b -> a.first === b.first && a.second == b.second },
    ) { (b, f) -> FlyerLists.build(b, f) }.asScreenState()

    fun setFilters(transform: (FlyerFilters) -> FlyerFilters) {
        val f = _filters.updateAndGet(transform)
        saved[STORE] = f.store
        saved[SORT] = f.sort.name
        saved[CATEGORY] = f.category
    }

    private companion object {
        const val STORE = "store"
        const val SORT = "sort"
        const val CATEGORY = "category"
    }
}
