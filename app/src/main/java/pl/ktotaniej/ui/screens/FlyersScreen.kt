package pl.ktotaniej.ui.screens

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import pl.ktotaniej.data.Alcohol
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.data.FlyerPages
import pl.ktotaniej.R
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.Stores
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.ui.LocalAppScope
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.ui.components.InfoCard
import pl.ktotaniej.ui.components.SectionTitle
import pl.ktotaniej.ui.components.StoreBadge

private enum class FlyerTab { TODAY, SOON, FLYERS, MINE }

@Composable
private fun categoryName(slug: String?): String = when (slug) {
    "owoce-i-warzywa" -> stringResource(R.string.cat_fruit_veg)
    "mieso-i-drob" -> stringResource(R.string.cat_meat)
    "ryby-i-owoce-morza" -> stringResource(R.string.cat_fish)
    "sery-nabial-i-jaja" -> stringResource(R.string.cat_dairy)
    "piekarnia" -> stringResource(R.string.cat_bakery)
    "spizarnia" -> stringResource(R.string.cat_pantry)
    "slodycze-i-przekaski" -> stringResource(R.string.cat_sweets)
    "napoje" -> stringResource(R.string.cat_drinks)
    "mrozonki-mrozona-zywnosc" -> stringResource(R.string.cat_frozen)
    "dania-gotowe" -> stringResource(R.string.cat_ready)
    "chemia-i-kosmetyki" -> stringResource(R.string.cat_household)
    "dla-zwierzat" -> stringResource(R.string.cat_pets)
    Alcohol.CATEGORY -> stringResource(R.string.cat_alcohol)
    null -> stringResource(R.string.web_other_category)
    else -> slug.replace('-', ' ').replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlyersScreen(
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onOpen: (String) -> Unit,
    onOpenFlyer: (url: String, title: String, storeId: String?, from: String?) -> Unit,
) {
    val repo = LocalRepo.current
    val vm: FlyersViewModel = viewModel { FlyersViewModel(repo, createSavedStateHandle()) }
    FollowToday(vm)
    val data by repo.data.collectAsStateWithLifecycle()
    val web by repo.web.collectAsStateWithLifecycle()
    val refreshing by repo.webRefreshing.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val appScope = LocalAppScope.current
    val today = LocalToday.current
    var tab by rememberSaveable { mutableStateOf(FlyerTab.TODAY) }
    var onlyCurrent by rememberSaveable { mutableStateOf(true) }
    // sieć, kolejność i kategorię trzyma ViewModel – od nich zależą listy liczone poza wątkiem głównym
    val filters by vm.filters.collectAsStateWithLifecycle()
    val storeFilter = filters.store
    val sort = filters.sort
    val categoryFilter = filters.category
    var statusOpen by rememberSaveable { mutableStateOf(false) }
    var onlyDeals by rememberSaveable { mutableStateOf(false) }
    val deletedText = stringResource(R.string.deleted)
    val undoText = stringResource(R.string.undo)
    val refreshedText = stringResource(R.string.web_refreshed)

    // null – listy jeszcze się liczą
    val computed by vm.lists.collectAsStateWithLifecycle()
    val lists = computed ?: FlyerLists.EMPTY
    val allToday = lists.allToday
    val allSoon = lists.allSoon
    val dealsToday = lists.dealsToday
    val context = LocalContext.current
    val openDeal: (Deal, FlyerLinks.Link) -> Unit = { d, link ->
        onOpenFlyer(link.url, flyerTitle(context, Stores.byId(d.storeId)?.name ?: d.storeId, link), d.storeId, null)
    }
    val storeFlyers = lists.storeFlyers
    val mine = remember(data.userPrices, onlyCurrent, today) {
        data.userPrices
            .filter { !onlyCurrent || !it.isExpired(today) }
            .sortedWith(compareBy<UserPrice> { it.isExpired(today) }.thenByDescending { it.createdAt }.thenBy { it.productName })
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.offers_title)) },
                actions = {
                    if (refreshing) {
                        CircularProgressIndicator(Modifier.padding(end = 14.dp).size(22.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = {
                            appScope.launch {
                                val errors = repo.refreshWebOffers(force = true)
                                if (errors == 0) snackbar.showSnackbar(refreshedText)
                            }
                        }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh)) }
                    }
                },
            )
        },
        floatingActionButton = {
            if (tab == FlyerTab.MINE) {
                ExtendedFloatingActionButton(
                    onClick = onAdd,
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text(stringResource(R.string.add_price)) },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = tab == FlyerTab.TODAY,
                        onClick = { tab = FlyerTab.TODAY },
                        label = { Text(stringResource(R.string.tab_today) + countSuffix(allToday.size)) },
                    )
                    FilterChip(
                        selected = tab == FlyerTab.SOON,
                        onClick = { tab = FlyerTab.SOON },
                        label = { Text(stringResource(R.string.tab_soon) + countSuffix(allSoon.size)) },
                    )
                    FilterChip(
                        selected = tab == FlyerTab.FLYERS,
                        onClick = { tab = FlyerTab.FLYERS },
                        label = { Text(stringResource(R.string.tab_flyers) + countSuffix(storeFlyers.size)) },
                    )
                    FilterChip(
                        selected = tab == FlyerTab.MINE,
                        onClick = { tab = FlyerTab.MINE },
                        label = { Text(stringResource(R.string.tab_mine) + countSuffix(data.userPrices.count { !it.isExpired(today) })) },
                    )
                }
            }
            when (tab) {
                FlyerTab.TODAY, FlyerTab.SOON -> {
                    val list = if (tab == FlyerTab.TODAY) lists.today else lists.soon
                    val all = if (tab == FlyerTab.TODAY) allToday else allSoon
                    val counts = if (tab == FlyerTab.TODAY) lists.todayCounts else lists.soonCounts
                    if (counts.size > 1 || storeFilter != null) {
                        item(key = "stores") { StoreFilterRow(counts, all.size, storeFilter) { id -> vm.setFilters { it.copy(store = id) } } }
                    }
                    // jedna linia „Zaktualizowano 12.12 20:24”, szczegóły sieci po naciśnięciu
                    item(key = "status") {
                        FeedSummary(
                            ids = repo.webStoreIds.filter { storeFilter == null || it == storeFilter },
                            feeds = web.feeds,
                            todayCounts = lists.todayCounts,
                            soonCounts = lists.soonCounts,
                            refreshing = refreshing,
                            open = statusOpen,
                            onToggle = { statusOpen = !statusOpen },
                        )
                    }
                    if (tab == FlyerTab.TODAY) {
                        item(key = "sort") {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (dealsToday.isNotEmpty() || onlyDeals) {
                                    FilterChip(
                                        selected = onlyDeals,
                                        onClick = { onlyDeals = !onlyDeals },
                                        label = { Text(stringResource(R.string.deals_chip, dealsToday.size)) },
                                    )
                                }
                                OfferSort.entries.forEach { option ->
                                    FilterChip(
                                        selected = sort == option && !onlyDeals,
                                        onClick = { vm.setFilters { it.copy(sort = option) }; onlyDeals = false },
                                        label = {
                                            Text(
                                                stringResource(
                                                    when (option) {
                                                        OfferSort.CATEGORY -> R.string.sort_category
                                                        OfferSort.DISCOUNT -> R.string.sort_discount
                                                        OfferSort.ENDING -> R.string.sort_ending
                                                        OfferSort.PRICE -> R.string.sort_price
                                                    },
                                                ),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                        val categories = lists.categories
                        if (categories.size > 1) {
                            item(key = "categories") {
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = categoryFilter == null,
                                        onClick = { vm.setFilters { it.copy(category = null) } },
                                        label = { Text(stringResource(R.string.filter_all_categories)) },
                                    )
                                    categories.forEach { (cat, n) ->
                                            FilterChip(
                                                selected = categoryFilter == cat && cat != null,
                                                onClick = { vm.setFilters { it.copy(category = if (it.category == cat) null else cat) } },
                                                label = { Text(categoryName(cat) + " ($n)") },
                                            )
                                        }
                                }
                            }
                        }
                    }
                    val shownDeals = if (tab == FlyerTab.TODAY) dealsToday else lists.dealsSoon
                    if (list.isEmpty() && shownDeals.isEmpty() && !refreshing && computed != null) {
                        item {
                            Text(
                                stringResource(if (tab == FlyerTab.TODAY) R.string.web_empty_today else R.string.web_empty_soon),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    if (tab == FlyerTab.TODAY && onlyDeals) {
                        items(dealsToday, key = { it.id }) { d -> DealCard(d, today, openDeal) }
                    } else if (tab == FlyerTab.TODAY && sort == OfferSort.CATEGORY) {
                        // działy z ofert i z promocji bez ceny; w dziale najpierw ceny, potem „3+3 na wszystkie …”
                        lists.sections.forEach { section ->
                            val cat = section.category
                            item(key = "cat-$cat") { SectionTitle(categoryName(cat), Modifier.padding(top = 4.dp)) }
                            section.offers.forEach { o ->
                                item(key = o.id) { WebOfferRow(o, web, today, onOpen = { onOpen(o.productKey) }, onOpenFlyer = onOpenFlyer) }
                            }
                            section.deals.forEach { d -> item(key = d.id) { DealCard(d, today, openDeal) } }
                        }
                    } else {
                        items(list, key = { it.id }) { o -> WebOfferRow(o, web, today, onOpen = { onOpen(o.productKey) }, onOpenFlyer = onOpenFlyer) }
                        if (shownDeals.isNotEmpty()) {
                            item(key = "deals-head") { SectionTitle(stringResource(R.string.deals_section), Modifier.padding(top = 8.dp)) }
                            items(shownDeals, key = { it.id }) { d -> DealCard(d, today, openDeal) }
                        }
                    }
                    item { InfoCard(stringResource(R.string.web_info) + "\n\n" + stringResource(R.string.price_disclaimer), Modifier.padding(top = 8.dp)) }
                }
                FlyerTab.FLYERS -> {
                    item { InfoCard(stringResource(R.string.flyers_browse_info)) }
                    repo.flyerStoreIds.forEach { id ->
                        val store = Stores.byId(id) ?: return@forEach
                        val list = storeFlyers.filter { it.storeId == id }
                        item(key = "fl-head-$id") {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                                StoreBadge(store)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.flyers_of_store, store.name), style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        val feed = web.feeds[id]
                        if (list.isEmpty()) item(key = "fl-status-$id") { FeedStatus(id, feed, refreshing) }
                        items(list.chunked(2), key = { row -> "fl-" + row.first().id }) { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { f ->
                                    FlyerCard(f, today, Modifier.weight(1f)) { onOpenFlyer(f.url, f.title, f.storeId, f.validFrom) }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    item(key = "fl-other") { SectionTitle(stringResource(R.string.flyers_other_stores), Modifier.padding(top = 8.dp)) }
                    FlyerPages.byStore.filterKeys { it !in repo.flyerStoreIds }.forEach { (id, url) ->
                        val store = Stores.byId(id) ?: return@forEach
                        item(key = "fl-page-$id") {
                            val title = stringResource(R.string.flyers_of_store, store.name)
                            Card(
                                Modifier.fillMaxWidth().clickable { onOpenFlyer(url, title, id, null) },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StoreBadge(store)
                                    Spacer(Modifier.width(10.dp))
                                    Text(title, modifier = Modifier.weight(1f))
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                FlyerTab.MINE -> {
                    item { InfoCard(stringResource(R.string.flyers_info)) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = onlyCurrent, onClick = { onlyCurrent = true }, label = { Text(stringResource(R.string.filter_current)) })
                            FilterChip(selected = !onlyCurrent, onClick = { onlyCurrent = false }, label = { Text(stringResource(R.string.filter_all)) })
                        }
                    }
                    if (mine.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.flyers_empty),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    items(mine, key = { it.id }) { p ->
                        UserPriceRow(
                            p = p,
                            today = today,
                            onClick = { onEdit(p.id) },
                            onDelete = {
                                repo.deleteUserPrice(p.id)
                                scope.launch {
                                    val r = snackbar.showSnackbar(deletedText, actionLabel = undoText, withDismissAction = true)
                                    if (r == SnackbarResult.ActionPerformed) repo.restoreUserPrice(p)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
