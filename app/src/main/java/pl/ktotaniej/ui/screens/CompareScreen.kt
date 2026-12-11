package pl.ktotaniej.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.data.BasketResult
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.PriceObservation
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.Store
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.components.bg
import pl.ktotaniej.ui.components.fg
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt

class CompareViewModel(private val repo: Repository) : ViewModel() {
    val remote = MutableStateFlow<Map<String, List<PriceObservation>>>(emptyMap())
    val loading = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            repo.data.map { d -> d.compare.map { it.product.key }.toSet() }.distinctUntilChanged().collectLatest { keys ->
                fetch(keys.filter { it !in remote.value }, false)
            }
        }
    }

    fun refresh() = viewModelScope.launch { fetch(repo.data.value.compare.map { it.product.key }, true) }

    private suspend fun fetch(keys: List<String>, force: Boolean) {
        if (keys.isEmpty()) return
        loading.value = true
        runCatching { repo.remoteObservations(keys, force) }.onSuccess { m -> remote.update { it + m } }
        loading.value = false
    }
}

private val NAME_COL = 146.dp
private val CELL_W = 76.dp
private val HEADER_H = 34.dp
private val ROW_H = 58.dp
private val TOTAL_H = 50.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(onOpen: (String) -> Unit, onSearch: () -> Unit) {
    val repo = LocalRepo.current
    val vm: CompareViewModel = viewModel { CompareViewModel(repo) }
    val data by repo.data.collectAsStateWithLifecycle()
    val remote by vm.remote.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val stores = data.settings.selectedStores.mapNotNull(Stores::byId)
    val web by repo.web.collectAsStateWithLifecycle()
    val today = LocalToday.current
    val basket = remember(data, remote, web, today) {
        val offers = data.compare.associate { it.product.key to repo.offers(it.product.key, remote[it.product.key].orEmpty(), data, web, today) }
        OfferLogic.basket(data.compare, offers, stores.map { it.id })
    }
    var editing by remember { mutableStateOf<CompareItem?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.compare_title)) },
                actions = {
                    if (data.compare.isNotEmpty()) {
                        IconButton(onClick = { vm.refresh() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh)) }
                        IconButton(onClick = { confirmClear = true }) { Icon(Icons.Outlined.DeleteSweep, stringResource(R.string.clear)) }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (data.compare.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Outlined.ShoppingCart, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.compare_empty), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onSearch) { Text(stringResource(R.string.nav_search)) }
                }
                return@Column
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Summary(basket, stores, Modifier.padding(12.dp))
                BasketTable(data.compare, stores, basket, onItem = { editing = it })
                Text(
                    stringResource(R.string.compare_legend),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }

    editing?.let { item ->
        val current = data.compare.firstOrNull { it.product.key == item.product.key } ?: item
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(current.product.name, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.quantity), Modifier.weight(1f))
                    FilledTonalIconButton(onClick = { repo.setCompareQty(current.product.key, current.qty - 1) }, enabled = current.qty > 1) {
                        Icon(Icons.Filled.Remove, null)
                    }
                    Text("${current.qty}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(44.dp), textAlign = TextAlign.Center)
                    FilledTonalIconButton(onClick = { repo.setCompareQty(current.product.key, current.qty + 1) }) {
                        Icon(Icons.Filled.Add, null)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editing = null; onOpen(current.product.key) }) { Text(stringResource(R.string.open)) }
            },
            dismissButton = {
                TextButton(onClick = { repo.removeFromCompare(current.product.key); editing = null }) { Text(stringResource(R.string.remove)) }
            },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            text = { Text(stringResource(R.string.compare_clear_confirm)) },
            confirmButton = { TextButton(onClick = { repo.clearCompare(); confirmClear = false }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Summary(basket: BasketResult, stores: List<Store>, modifier: Modifier) {
    val colors = LocalPriceColors.current
    val best = basket.bestStoreId?.let { id -> stores.firstOrNull { it.id == id } }
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = colors.cheapBg)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (best == null) {
                Text(stringResource(R.string.compare_no_prices), color = colors.cheapFg)
                return@Column
            }
            val covered = basket.storeCovered[best.id] ?: 0
            val total = Fmt.price(basket.storeTotals[best.id] ?: 0.0)
            Text(
                if (covered == basket.itemCount) stringResource(R.string.compare_best_single, best.name, total)
                else stringResource(R.string.compare_best_partial, covered, basket.itemCount, best.name, total),
                fontWeight = FontWeight.Bold,
                color = colors.cheapFg,
            )
            val split = stringResource(R.string.compare_split, Fmt.price(basket.splitTotal))
            val missing = basket.itemCount - basket.splitCovered
            Text(
                if (missing > 0) split + " " + stringResource(R.string.compare_split_missing, missing) else split,
                color = colors.cheapFg,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun BasketTable(items: List<CompareItem>, stores: List<Store>, basket: BasketResult, onItem: (CompareItem) -> Unit) {
    val colors = LocalPriceColors.current
    val line = MaterialTheme.colorScheme.outlineVariant
    Row(Modifier.fillMaxWidth()) {
        // stała kolumna z nazwami
        Column(Modifier.width(NAME_COL)) {
            HeaderCell(stringResource(R.string.product_column), NAME_COL, MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, TextAlign.Start)
            items.forEach { item ->
                Row(
                    Modifier
                        .width(NAME_COL)
                        .height(ROW_H)
                        .clickable { onItem(item) }
                        .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProductImage(item.product, 34.dp)
                    Spacer(Modifier.width(6.dp))
                    Column(verticalArrangement = Arrangement.Center) {
                        Text(item.product.name, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
                        Text(
                            "× ${item.qty}" + (item.product.quantity?.let { "  ·  $it" } ?: ""),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(Modifier.width(NAME_COL).height(1.dp).background(line))
            }
            Box(
                Modifier.width(NAME_COL).height(TOTAL_H).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(stringResource(R.string.compare_total), fontWeight = FontWeight.Bold)
            }
        }
        // przewijane kolumny sklepów
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            stores.forEach { store ->
                Column(Modifier.width(CELL_W)) {
                    HeaderCell(store.name, CELL_W, store.bg(), store.fg(), TextAlign.Center)
                    items.forEach { item ->
                        val cell = basket.cells[item.product.key]?.get(store.id)
                        val cheapest = basket.rowCheapest[item.product.key] == store.id
                        Box(
                            Modifier
                                .width(CELL_W)
                                .height(ROW_H)
                                .background(if (cheapest) colors.cheapBg else Color.Transparent)
                                .clickable { onItem(item) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (cell == null) {
                                Text("—", color = MaterialTheme.colorScheme.outline)
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        Fmt.amount(cell.total) + if (cell.approximate) "*" else "",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = when {
                                            cell.stale -> colors.stale
                                            cheapest -> colors.cheapFg
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                    if (cell.promoApplied) {
                                        Text("%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.promoFg)
                                    }
                                }
                            }
                        }
                        Box(Modifier.width(CELL_W).height(1.dp).background(line))
                    }
                    val covered = basket.storeCovered[store.id] ?: 0
                    val isBest = basket.bestStoreId == store.id
                    Column(
                        Modifier
                            .width(CELL_W)
                            .height(TOTAL_H)
                            .background(if (isBest) colors.cheapBg else MaterialTheme.colorScheme.surfaceContainerHigh),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (covered > 0) {
                            Text(
                                Fmt.amount(basket.storeTotals[store.id] ?: 0.0),
                                fontWeight = FontWeight.Black,
                                color = if (isBest) colors.cheapFg else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                stringResource(R.string.compare_covered, covered, basket.itemCount),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text("—", color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: Dp, bg: Color, fg: Color, align: TextAlign) {
    Box(
        Modifier.width(width).height(HEADER_H).padding(horizontal = 2.dp, vertical = 3.dp).clip(RoundedCornerShape(6.dp)).background(bg),
        contentAlignment = if (align == TextAlign.Start) Alignment.CenterStart else Alignment.Center,
    ) {
        Text(
            text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = align,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}
