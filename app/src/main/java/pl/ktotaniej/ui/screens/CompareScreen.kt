package pl.ktotaniej.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.data.BasketCell
import pl.ktotaniej.data.BasketResult
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.Store
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.components.SectionTitle
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.ui.components.validityText
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt

class CompareViewModel(private val repo: Repository) : ViewModel() {
    val loading = MutableStateFlow(false)

    /** Ponowne pobranie gazetek. */
    fun refresh() = viewModelScope.launch {
        loading.value = true
        runCatching { repo.refreshWebOffers(force = true) }
        loading.value = false
    }
}

/**
 * Koszyk: produkty z ilością, suma w każdej sieci (najpierw sieci z kompletem) i plan „co kupić w którym sklepie”.
 * Zamiast szerokiej tabeli – karty sieci jedna pod drugą, bo 8 kolumn nie mieści się na telefonie.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(onOpen: (String) -> Unit, onSearch: () -> Unit) {
    val repo = LocalRepo.current
    val vm: CompareViewModel = viewModel { CompareViewModel(repo) }
    val data by repo.data.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val stores = data.settings.selectedStores.mapNotNull(Stores::byId)
    val web by repo.web.collectAsStateWithLifecycle()
    val today = LocalToday.current
    val otherPacks = data.settings.basketOtherPacks
    val basket = remember(data, web, today) {
        val offers = data.compare.associate { it.product.key to repo.offers(it.product.key, data, web, today) }
        OfferLogic.basket(data.compare, offers, stores.map { it.id }, otherPacks)
    }
    var confirmClear by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.compare_share_title)
    val shareText = planText(basket, data.compare, stores, shareTitle)

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.compare_title)) },
                actions = {
                    if (data.compare.isNotEmpty()) {
                        if (basket.splitPlan.isNotEmpty()) {
                            IconButton(onClick = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText)
                                context.startActivity(Intent.createChooser(send, shareTitle))
                            }) { Icon(Icons.Outlined.Share, stringResource(R.string.compare_share)) }
                        }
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
            val ranked = basket.ranking.mapNotNull { id -> stores.firstOrNull { it.id == id } }
            LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "summary") { Summary(basket, data.compare, stores) }
                item(key = "items-title") { SectionTitle(stringResource(R.string.compare_items), Modifier.padding(top = 4.dp)) }
                items(data.compare, key = { "item-" + it.product.key }) { item ->
                    ItemRow(
                        item = item,
                        missing = basket.rowCheapest[item.product.key].isNullOrEmpty(),
                        onOpen = { onOpen(item.product.key) },
                        onQty = { repo.setCompareQty(item.product.key, it) },
                        onRemove = { repo.removeFromCompare(item.product.key) },
                    )
                }
                item(key = "stores-title") { SectionTitle(stringResource(R.string.compare_stores), Modifier.padding(top = 8.dp)) }
                items(ranked, key = { "store-" + it.id }) { store ->
                    StoreTotalCard(store, basket, data.compare, isBest = basket.bestStoreId == store.id, onOpen = onOpen)
                }
                item(key = "other-packs") {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.compare_other_packs_switch), fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.compare_other_packs_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = otherPacks, onCheckedChange = repo::setBasketOtherPacks, modifier = Modifier.testTag("other-packs"))
                    }
                }
                item(key = "legend") {
                    Text(
                        stringResource(R.string.compare_legend),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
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

/** Najlepsza jedna sieć, zakupy w kilku sieciach (z oszczędnością) i plan „co gdzie kupić”. */
@Composable
private fun Summary(basket: BasketResult, items: List<CompareItem>, stores: List<Store>) {
    val colors = LocalPriceColors.current
    val best = basket.bestStoreId?.let { id -> stores.firstOrNull { it.id == id } }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = colors.cheapBg)) {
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
            val saving = basket.splitSaving
            if (basket.splitStores > 1 && saving == null) {
                // żadna sieć nie ma wszystkiego – suma „każdy produkt tam, gdzie najtaniej”
                Text(stringResource(R.string.compare_split, Fmt.price(basket.splitTotal)), color = colors.cheapFg, style = MaterialTheme.typography.bodyMedium)
            }
            if (basket.splitStores > 1 && saving != null && saving > 0.005) {
                Text(
                    stringResource(R.string.compare_split_saving, basket.splitStores, Fmt.price(basket.splitTotal), Fmt.price(saving)),
                    color = colors.cheapFg,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (saving < BasketResult.SPLIT_WORTH) {
                    Text(
                        stringResource(R.string.compare_split_not_worth, Fmt.price(BasketResult.SPLIT_WORTH), best.name),
                        color = colors.cheapFg,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            val missing = basket.itemCount - basket.splitCovered
            if (missing > 0) {
                Text(stringResource(R.string.compare_missing_prices, missing), color = colors.cheapFg, style = MaterialTheme.typography.bodySmall)
            }
            if (basket.splitStores > 1) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.compare_plan_title), fontWeight = FontWeight.SemiBold, color = colors.cheapFg)
                planByStore(basket, items, stores).forEach { (store, lines) ->
                    Row(verticalAlignment = Alignment.Top) {
                        StoreBadge(store, small = true)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            lines.joinToString(", ") { it.first.product.name + " ×" + it.first.qty } + " – " + Fmt.price(lines.sumOf { it.second }),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.cheapFg,
                        )
                    }
                }
            }
        }
    }
}

/** Plan zakupów: sieć → (produkt, koszt), w kolejności sieci z ustawień. */
private fun planByStore(basket: BasketResult, items: List<CompareItem>, stores: List<Store>): List<Pair<Store, List<Pair<CompareItem, Double>>>> =
    stores.mapNotNull { store ->
        val lines = items.filter { basket.splitPlan[it.product.key] == store.id }
            .map { it to (basket.cells[it.product.key]?.get(store.id)?.total ?: 0.0) }
        lines.takeIf { it.isNotEmpty() }?.let { store to it }
    }

/** Lista zakupów do wysłania: „Lidl: Mandarynki ×1 – 4,99 zł”. */
private fun planText(basket: BasketResult, items: List<CompareItem>, stores: List<Store>, title: String): String =
    buildString {
        appendLine(title)
        planByStore(basket, items, stores).forEach { (store, lines) ->
            appendLine()
            appendLine(store.name + " – " + Fmt.price(lines.sumOf { it.second }))
            lines.forEach { (item, cost) -> appendLine("• " + item.product.name + " ×" + item.qty + " – " + Fmt.price(cost)) }
        }
    }.trim()

/** Produkt w koszyku: ilość do zmiany i usunięcie na miejscu. */
@Composable
private fun ItemRow(item: CompareItem, missing: Boolean, onOpen: () -> Unit, onQty: (Int) -> Unit, onRemove: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Row(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ProductImage(item.product, 40.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(item.product.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
                val sub = listOfNotNull(item.product.quantity, stringResource(R.string.compare_no_price).takeIf { missing })
                if (sub.isNotEmpty()) {
                    Text(sub.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            IconButton(onClick = { onQty(item.qty - 1) }, enabled = item.qty > 1) { Icon(Icons.Filled.Remove, stringResource(R.string.decrease)) }
            Text("${item.qty}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(24.dp), textAlign = TextAlign.Center)
            IconButton(onClick = { onQty(item.qty + 1) }) { Icon(Icons.Filled.Add, stringResource(R.string.increase)) }
            IconButton(onClick = onRemove) { Icon(Icons.Outlined.Delete, stringResource(R.string.remove)) }
        }
    }
}

/** Suma koszyka w sieci i cena każdego produktu z warunkami („przy 2 szt.”, „z kartą”, „do 13.12”). */
@Composable
private fun StoreTotalCard(store: Store, basket: BasketResult, items: List<CompareItem>, isBest: Boolean, onOpen: (String) -> Unit) {
    val colors = LocalPriceColors.current
    val covered = basket.storeCovered[store.id] ?: 0
    val complete = covered == basket.itemCount
    Card(
        Modifier.fillMaxWidth().alpha(if (complete) 1f else 0.7f),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = if (isBest) colors.cheapBg else MaterialTheme.colorScheme.surfaceContainerLowest),
        border = if (isBest) BorderStroke(2.dp, colors.cheapFg) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StoreBadge(store)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (complete) stringResource(R.string.compare_covered, covered, basket.itemCount)
                    else stringResource(R.string.compare_incomplete, basket.itemCount - covered, basket.itemCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.compare_total) + ": " + Fmt.price(basket.storeTotals[store.id] ?: 0.0),
                    fontWeight = FontWeight.Black,
                    color = if (isBest) colors.cheapFg else MaterialTheme.colorScheme.onSurface,
                )
            }
            items.forEach { item ->
                val cell = basket.cells[item.product.key]?.get(store.id)
                val cheapest = basket.rowCheapest[item.product.key]?.contains(store.id) == true
                CellLine(item, cell, cheapest, onOpen)
            }
        }
    }
}

@Composable
private fun CellLine(item: CompareItem, cell: BasketCell?, cheapest: Boolean, onOpen: (String) -> Unit) {
    val colors = LocalPriceColors.current
    val today = LocalToday.current
    Row(Modifier.fillMaxWidth().clickable { onOpen(item.product.key) }, verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(
                item.product.name + " ×" + item.qty,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (cell != null) {
                val notes = buildList {
                    if (cell.otherPack != null && cell.packPrice != null) {
                        add(
                            if (cell.counted) stringResource(R.string.compare_other_pack_counted, Fmt.pack(cell.otherPack), Fmt.price(cell.packPrice))
                            else stringResource(R.string.compare_other_pack, Fmt.pack(cell.otherPack), Fmt.price(cell.packPrice)),
                        )
                    }
                    if (cell.needQty != null && cell.promoPrice != null) {
                        add(stringResource(R.string.compare_need_qty, Fmt.price(cell.promoPrice), cell.needQty))
                    }
                    if (cell.loyaltyOnly) add(stringResource(R.string.loyalty_only))
                    else if (cell.loyalty) add(stringResource(R.string.compare_loyalty))
                    if (cell.promoApplied) validityText(null, cell.validTo, today)?.let(::add)
                    if (cell.stale) add(stringResource(R.string.old_price))
                }
                if (notes.isNotEmpty()) {
                    Text(notes.joinToString(" · "), fontSize = 11.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            cell == null -> Text(stringResource(R.string.compare_no_price), fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
            !cell.counted -> Text("—", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
            else -> Text(
                (if (cell.approximate) "≈ " else "") + Fmt.price(cell.total) + if (cell.promoApplied) " %" else "",
                fontSize = 14.sp,
                fontWeight = if (cheapest) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    cheapest -> colors.cheapFg
                    cell.promoApplied -> colors.promoFg
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}
