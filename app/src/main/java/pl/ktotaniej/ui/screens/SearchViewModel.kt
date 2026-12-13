package pl.ktotaniej.ui.screens

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.ktotaniej.data.AppData
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.ProductOffers
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.WebOffers
import java.time.LocalDate

data class SearchState(
    val query: String = "",
    val onlyWithPrices: Boolean = true,
    val results: List<Product> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: Boolean = false,
    val searched: Boolean = false,
    val page: Int = 1,
    val hasMore: Boolean = false,
)

/** Ceny w sieciach dla produktów z listy (wyniki albo ostatnio oglądane). */
data class SearchPrices(val offers: Map<String, ProductOffers>)

/** Podpowiedzi do zapytania: promocje bez ceny („3+3 na wszystkie jogurty”) i ukryte oferty z alkoholem. */
data class SearchHints(val deals: List<Deal>, val hiddenAlcohol: Int)

class SearchViewModel(private val repo: Repository) : PricesViewModel() {
    private val _state = MutableStateFlow(SearchState())
    val state = _state.asStateFlow()
    private var job: Job? = null

    private class ListInputs(val list: List<Product>, val data: AppData, val web: WebOffers, val today: LocalDate)
    private class QueryInputs(val query: String, val data: AppData, val web: WebOffers, val today: LocalDate)

    /** Lista na ekranie: do 2 znaków – ostatnio oglądane, potem wyniki wyszukiwania. */
    private fun shownList(s: SearchState, d: AppData) = if (s.query.trim().length < 2) d.recent else s.results

    val prices: StateFlow<SearchPrices?> = computedOffMain(
        combine(_state, repo.data, repo.web, today) { s, d, w, t -> ListInputs(shownList(s, d), d, w, t) },
        same = { a, b -> a.list === b.list && a.web === b.web && a.today == b.today && samePriceData(a.data, b.data) },
    ) { i -> SearchPrices(i.list.associate { p -> p.key to repo.offers(p.key, i.data, i.web, i.today) }) }
        .asScreenState()

    val hints: StateFlow<SearchHints?> = computedOffMain(
        combine(_state, repo.data, repo.web, today) { s, d, w, t -> QueryInputs(s.query.trim(), d, w, t) },
        same = { a, b -> a.query == b.query && a.web === b.web && a.today == b.today && a.data.settings == b.data.settings },
    ) { i ->
        if (i.query.length < 2) SearchHints(emptyList(), 0)
        else SearchHints(repo.deals(i.query, i.data, i.web, i.today), repo.hiddenAlcohol(i.query, i.data, i.today))
    }.asScreenState()

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        schedule(500)
    }

    fun setOnlyWithPrices(v: Boolean) {
        _state.update { it.copy(onlyWithPrices = v) }
        schedule(0)
    }

    fun submit() = schedule(0)

    private fun schedule(delayMs: Long) {
        job?.cancel()
        val q = _state.value.query.trim()
        if (q.length < 2) {
            _state.update { it.copy(results = emptyList(), loading = false, error = false, hasMore = false, searched = false) }
            return
        }
        job = viewModelScope.launch {
            delay(delayMs)
            _state.update { it.copy(loading = true, error = false) }
            try {
                val r = repo.search(q, _state.value.onlyWithPrices, 1)
                _state.update { it.copy(results = r.products, page = 1, hasMore = r.hasMore, loading = false, searched = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = true, searched = true) }
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loadingMore || !s.hasMore) return
        viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            try {
                val r = repo.search(s.query.trim(), s.onlyWithPrices, s.page + 1)
                val known = s.results.map { it.key }.toSet()
                val fresh = r.products.filter { it.key !in known }
                _state.update { it.copy(results = it.results + fresh, page = s.page + 1, hasMore = r.hasMore, loadingMore = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loadingMore = false) }
            }
        }
    }
}
