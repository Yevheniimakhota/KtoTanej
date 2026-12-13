package pl.ktotaniej.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AddShoppingCart
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.ui.components.AdultConfirmDialog
import pl.ktotaniej.ui.components.DealsCard
import pl.ktotaniej.ui.components.HiddenAlcoholCard
import pl.ktotaniej.ui.components.UpdateBannerHost
import pl.ktotaniej.ui.components.LoyaltyQuestionHost
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.data.Deal
import androidx.compose.ui.platform.LocalContext
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.ProductOffers
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.Store
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.ui.components.CompactPrices
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.components.SectionTitle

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

class SearchViewModel(private val repo: Repository) : ViewModel() {
    private val _state = MutableStateFlow(SearchState())
    val state = _state.asStateFlow()
    private var job: Job? = null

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

@Composable
fun SearchScreen(
    onOpen: (Product) -> Unit,
    /** Gazetka z promocją bez ceny: adres (ze stroną), tytuł, sieć. */
    onOpenFlyer: (url: String, title: String, storeId: String?) -> Unit = { _, _, _ -> },
) {
    val repo = LocalRepo.current
    val vm: SearchViewModel = viewModel { SearchViewModel(repo) }
    val state by vm.state.collectAsStateWithLifecycle()
    val data by repo.data.collectAsStateWithLifecycle()
    val stores = remember(data.settings.selectedStores) { data.settings.selectedStores.mapNotNull(Stores::byId) }
    val focus = LocalFocusManager.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val addedText = stringResource(R.string.added_to_compare)
    val compareKeys = remember(data.compare) { data.compare.map { it.product.key }.toSet() }

    val showRecent = state.query.trim().length < 2
    val list = if (showRecent) data.recent else state.results
    val web by repo.web.collectAsStateWithLifecycle()
    val today = LocalToday.current
    val offers: Map<String, ProductOffers> = remember(list, data, web, today) {
        list.associate { p -> p.key to repo.offers(p.key, data, web, today) }
    }
    // „3+3 na wszystkie jogurty” – promocje bez ceny jednego produktu pasujące do zapytania
    val deals = remember(state.query, data.settings.selectedStores, web, today) {
        if (showRecent) emptyList() else repo.deals(state.query, data, web, today)
    }
    // alkohol jest ukryty do potwierdzenia wieku – podpowiedź, gdy pasuje do zapytania
    val hiddenAlcohol = remember(state.query, data.settings, web, today) {
        if (showRecent) 0 else repo.hiddenAlcohol(state.query, data, today)
    }
    var askAdult by remember { mutableStateOf(false) }
    if (askAdult) {
        AdultConfirmDialog(
            onConfirm = {
                askAdult = false
                repo.setShowAlcohol(true)
                vm.submit()
            },
            onDismiss = { askAdult = false },
        )
    }
    val context = LocalContext.current
    val openDeal: (Deal, FlyerLinks.Link) -> Unit = { d, link ->
        onOpenFlyer(link.url, flyerTitle(context, Stores.byId(d.storeId)?.name ?: d.storeId, link), d.storeId)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // „Dostępna nowa wersja” – tylko w wersji z Releases
        UpdateBannerHost(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp))
        // jednorazowo: „Które karty lub aplikacje masz?” (gdy w ofertach są ceny „z kartą”)
        LoyaltyQuestionHost()
        OutlinedTextField(
            value = state.query,
            onValueChange = vm::setQuery,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
            placeholder = { Text(stringResource(R.string.search_hint)) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Filled.Close, stringResource(R.string.clear)) }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.submit(); focus.clearFocus() }),
        )
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = state.onlyWithPrices,
                onClick = { vm.setOnlyWithPrices(!state.onlyWithPrices) },
                label = { Text(stringResource(R.string.search_only_with_prices)) },
                leadingIcon = if (state.onlyWithPrices) {
                    { Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) }
                } else null,
            )
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))

        when {
            showRecent && data.recent.isEmpty() -> EmptySearch()
            !showRecent && state.error -> Message(stringResource(R.string.error_network), stringResource(R.string.retry)) { vm.submit() }
            !showRecent && state.searched && !state.loading && state.results.isEmpty() && deals.isEmpty() &&
                hiddenAlcohol == 0 ->
                Message(stringResource(R.string.search_no_results), null, stringResource(R.string.search_no_results_try)) {}
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showRecent) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle(stringResource(R.string.search_recent), Modifier.weight(1f))
                            TextButton(onClick = { repo.clearRecent() }) { Text(stringResource(R.string.search_clear_recent)) }
                        }
                    }
                }
                if (hiddenAlcohol > 0) {
                    item(key = "alcohol") { HiddenAlcoholCard(onShow = { askAdult = true }) }
                }
                if (deals.isNotEmpty()) {
                    item(key = "deals") {
                        DealsCard(
                            title = stringResource(
                                if (state.searched && !state.loading && state.results.isEmpty()) R.string.deals_no_prices
                                else R.string.deals_title,
                            ),
                            deals = deals,
                            today = today,
                            onOpenFlyer = openDeal,
                            key = state.query.trim(),
                            shown = if (state.results.isEmpty()) 8 else 3,
                        )
                    }
                }
                items(list, key = { it.key }) { p ->
                    ProductRow(
                        product = p,
                        stores = stores,
                        offers = offers[p.key],
                        loading = false,
                        inCompare = p.key in compareKeys,
                        onClick = { onOpen(p) },
                        onAdd = {
                            repo.addToCompare(p)
                            scope.launch { snackbar.showSnackbar(addedText) }
                        },
                    )
                }
                if (list.isNotEmpty()) {
                    item(key = "legend") {
                        Text(
                            stringResource(R.string.search_legend),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                if (!showRecent && state.hasMore) {
                    item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (state.loadingMore) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                            } else {
                                OutlinedButton(onClick = vm::loadMore) { Text(stringResource(R.string.load_more)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ProductRow(
    product: Product,
    stores: List<Store>,
    offers: ProductOffers?,
    loading: Boolean,
    inCompare: Boolean,
    onClick: () -> Unit,
    onAdd: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProductImage(product, 48.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        product.name.ifBlank { stringResource(R.string.unknown_product) },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = listOfNotNull(product.brand, product.quantity).joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onAdd, enabled = !inCompare) {
                    Icon(
                        if (inCompare) Icons.Filled.Check else Icons.Outlined.AddShoppingCart,
                        contentDescription = stringResource(if (inCompare) R.string.in_compare else R.string.add_to_compare),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            // najtańsza sieć w jednej linii; reszta po naciśnięciu
            var expanded by rememberSaveable(product.key) { mutableStateOf(false) }
            CompactPrices(stores, offers, expanded, onToggle = { expanded = !expanded })
        }
    }
}

@Composable
private fun EmptySearch() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.Search, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.search_empty_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.search_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun Message(title: String, action: String?, body: String? = null, onAction: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        body?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        action?.let {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onAction) { Text(it) }
        }
    }
}
