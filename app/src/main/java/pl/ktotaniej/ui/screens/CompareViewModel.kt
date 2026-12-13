package pl.ktotaniej.ui.screens

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import pl.ktotaniej.data.AppData
import pl.ktotaniej.data.BasketResult
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.Stores
import pl.ktotaniej.data.WebOffers
import java.time.LocalDate

/** Koszyk policzony dla tych pozycji ([items] – stan koszyka, z którego liczono). */
data class CompareBasket(val items: List<CompareItem>, val basket: BasketResult)

class CompareViewModel(private val repo: Repository) : PricesViewModel() {
    val loading = MutableStateFlow(false)

    private class Inputs(val data: AppData, val web: WebOffers, val today: LocalDate)

    val basket: StateFlow<CompareBasket?> = computedOffMain(
        combine(repo.data, repo.web, today) { d, w, t -> Inputs(d, w, t) },
        same = { a, b -> a.web === b.web && a.today == b.today && samePriceData(a.data, b.data) },
    ) { i ->
        val d = i.data
        val offers = d.compare.associate { it.product.key to repo.offers(it.product.key, d, i.web, i.today) }
        val stores = d.settings.selectedStores.filter { Stores.byId(it) != null }
        CompareBasket(d.compare, OfferLogic.basket(d.compare, offers, stores, d.settings.basketOtherPacks))
    }.asScreenState()

    /** Ponowne pobranie gazetek. */
    fun refresh() = viewModelScope.launch {
        loading.value = true
        runCatching { repo.refreshWebOffers(force = true) }
        loading.value = false
    }
}
