package pl.ktotaniej.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import pl.ktotaniej.data.AppData
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.OfferFilter
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.ProductOffers
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.WebOffers
import java.time.LocalDate

data class ProductState(
    val product: Product? = null,
    val loading: Boolean = true,
    val error: Boolean = false,
)

/** Zawężenie porównania: za 1 szt. bez warunków, jedno opakowanie (indeks w [ProductPrices.packs]), bez innych wariantów. */
data class ProductFilters(
    val singleUnit: Boolean = false,
    val packIndex: Int = -1,
    val sameVariant: Boolean = false,
)

/** Ceny produktu w sieciach (po filtrach) i to, które filtry mają sens dla tego produktu. */
data class ProductPrices(
    val packs: List<Pair<Double, String>>,
    val hasConditions: Boolean,
    val hasVariants: Boolean,
    val offers: ProductOffers,
    val deals: List<Deal>,
)

class ProductViewModel(
    private val repo: Repository,
    private val key: String,
    /** Filtry przetrwają zamknięcie aplikacji przez system (jak wcześniej rememberSaveable). */
    private val saved: SavedStateHandle = SavedStateHandle(),
) : PricesViewModel() {
    private val _state = MutableStateFlow(ProductState(product = repo.cachedProduct(key)))
    val state = _state.asStateFlow()

    private val _filters = MutableStateFlow(
        ProductFilters(
            singleUnit = saved[SINGLE_UNIT] ?: false,
            packIndex = saved[PACK_INDEX] ?: -1,
            sameVariant = saved[SAME_VARIANT] ?: false,
        ),
    )
    val filters: StateFlow<ProductFilters> = _filters.asStateFlow()

    private class Inputs(
        val product: Product?,
        val data: AppData,
        val web: WebOffers,
        val today: LocalDate,
        val filters: ProductFilters,
    )

    val prices: StateFlow<ProductPrices?> = computedOffMain(
        combine(_state, repo.data, repo.web, today, _filters) { s, d, w, t, f -> Inputs(s.product, d, w, t, f) },
        // produkt po wczytaniu uzupełnia pamięć Repository (gramatura), więc też liczymy od nowa
        same = { a, b ->
            a.product === b.product && a.web === b.web && a.today == b.today && a.filters == b.filters &&
                samePriceData(a.data, b.data)
        },
    ) { i -> compute(i) }.asScreenState()

    private fun compute(i: Inputs): ProductPrices {
        val selected = i.data.settings.selectedStores
        val current = OfferLogic.current(repo.observations(key, i.data, i.web), i.today).filter { it.storeId in selected }
        val packs = current.mapNotNull { o -> o.amount?.takeIf { !o.perKg } }.distinct().sortedBy { it.first }
        val hasConditions = current.any { PromoMath.requiredQty(it.promo) > 1 && it.promo.type != PromoType.NONE }
        val hasVariants = current.any { it.variant != null }
        val filter = OfferFilter(
            singleUnit = i.filters.singleUnit && hasConditions,
            pack = packs.getOrNull(i.filters.packIndex)?.takeIf { packs.size > 1 },
            sameVariant = i.filters.sameVariant && hasVariants,
        )
        return ProductPrices(
            packs = packs,
            hasConditions = hasConditions,
            hasVariants = hasVariants,
            offers = repo.offers(key, i.data, i.web, i.today, filter),
            deals = i.product?.let { repo.productDeals(it, i.data, i.web, i.today) }.orEmpty(),
        )
    }

    init {
        load(false)
    }

    fun setFilters(transform: (ProductFilters) -> ProductFilters) {
        val f = _filters.updateAndGet(transform)
        saved[SINGLE_UNIT] = f.singleUnit
        saved[PACK_INDEX] = f.packIndex
        saved[SAME_VARIANT] = f.sameVariant
    }

    fun load(force: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = false) }
            if (force) launch { runCatching { repo.refreshWebOffers(force = true) } }
            val product = try {
                repo.product(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = true) }
                null
            }
            val shown = product ?: _state.value.product ?: Product(key = key, name = "")
            _state.update { it.copy(product = shown, loading = false) }
            if (product != null) repo.addRecent(product)
        }
    }

    private companion object {
        const val SINGLE_UNIT = "singleUnit"
        const val PACK_INDEX = "packIndex"
        const val SAME_VARIANT = "sameVariant"
    }
}
