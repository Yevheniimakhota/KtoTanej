package pl.ktotaniej.ui.screens

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.ui.graphics.vector.ImageVector
import pl.ktotaniej.data.Alcohol
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.data.BiedronkaFlyers
import pl.ktotaniej.data.FlyerPages
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.R
import pl.ktotaniej.ui.components.DealRow
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.LidlParser
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.StoreFeed
import pl.ktotaniej.data.Stores
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffers
import pl.ktotaniej.ui.LocalAppScope
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.ui.components.InfoCard
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.components.SectionTitle
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.ui.components.effectiveText
import pl.ktotaniej.ui.components.noteConditions
import pl.ktotaniej.ui.components.promoText
import pl.ktotaniej.ui.components.sourceText
import pl.ktotaniej.ui.components.validityText
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private enum class FlyerTab { TODAY, SOON, FLYERS, MINE }

/** Kolejność promocji „Dziś”: kategoriami, największa obniżka, kończące się najpierw, najtańsze. */
private enum class OfferSort { CATEGORY, DISCOUNT, ENDING, PRICE }

/** Kolejność kategorii jak na stronie sklepu; bez kategorii – na końcu. */
private val categoryOrder = LidlParser.FOOD_CATEGORIES + listOf("dania-gotowe", Alcohol.CATEGORY, "chemia-i-kosmetyki", "dla-zwierzat")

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
    val data by repo.data.collectAsStateWithLifecycle()
    val web by repo.web.collectAsStateWithLifecycle()
    val refreshing by repo.webRefreshing.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val appScope = LocalAppScope.current
    val today = LocalToday.current
    var tab by rememberSaveable { mutableStateOf(FlyerTab.TODAY) }
    var onlyCurrent by rememberSaveable { mutableStateOf(true) }
    var storeFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(OfferSort.CATEGORY) }
    var categoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var statusOpen by rememberSaveable { mutableStateOf(false) }
    var onlyDeals by rememberSaveable { mutableStateOf(false) }
    val deletedText = stringResource(R.string.deleted)
    val undoText = stringResource(R.string.undo)
    val refreshedText = stringResource(R.string.web_refreshed)

    val allToday = remember(web, today) { sortOffers(web.all.filter { it.isCurrent(today) }) }
    val allSoon = remember(web, today) {
        web.all.filter { it.isUpcoming(today) }.sortedWith(compareBy<WebOffer> { it.validFrom }.thenBy { categoryIndex(it) }.thenBy { it.name })
    }
    val todayOffers = remember(allToday, storeFilter, sort, categoryFilter) {
        val list = allToday.filter { (storeFilter == null || it.storeId == storeFilter) && (categoryFilter == null || it.category == categoryFilter) }
        when (sort) {
            OfferSort.CATEGORY -> list
            OfferSort.DISCOUNT -> list.sortedWith(compareByDescending<WebOffer> { discountPercent(it) ?: -1 }.thenBy { it.name })
            OfferSort.ENDING -> list.sortedWith(compareBy<WebOffer> { it.validToDate() ?: LocalDate.MAX }.thenBy { categoryIndex(it) }.thenBy { it.name })
            OfferSort.PRICE -> list.sortedWith(compareBy<WebOffer> { it.price }.thenBy { it.name })
        }
    }
    val soonOffers = remember(allSoon, storeFilter) { allSoon.filter { storeFilter == null || it.storeId == storeFilter } }
    // promocje bez ceny jednego produktu („3+3 na wszystkie jogurty”) – w tych samych działach co oferty
    val dealsToday = remember(web, today, storeFilter, categoryFilter, data.settings.selectedStores) {
        web.deals.filter {
            it.isCurrent(today) && it.storeId in data.settings.selectedStores && (storeFilter == null || it.storeId == storeFilter) &&
                (categoryFilter == null || it.category == categoryFilter)
        }.sortedWith(compareBy<Deal>({ dealCategoryIndex(it) }, { it.validTo ?: "9999" }, { it.name }))
    }
    val dealsSoon = remember(web, today, storeFilter, data.settings.selectedStores) {
        web.deals.filter {
            it.isUpcoming(today) && it.storeId in data.settings.selectedStores && (storeFilter == null || it.storeId == storeFilter)
        }.sortedWith(compareBy<Deal>({ it.validFrom }, { dealCategoryIndex(it) }, { it.name }))
    }
    val context = LocalContext.current
    val openDeal: (Deal, FlyerLinks.Link) -> Unit = { d, link ->
        onOpenFlyer(link.url, flyerTitle(context, Stores.byId(d.storeId)?.name ?: d.storeId, link), d.storeId, null)
    }
    val storeFlyers = remember(web, today) { BiedronkaFlyers.relevant(web.flyers, today) }
    val mine = data.userPrices
        .filter { !onlyCurrent || !it.isExpired(today) }
        .sortedWith(compareBy<UserPrice> { it.isExpired(today) }.thenByDescending { it.createdAt }.thenBy { it.productName })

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
                    val list = if (tab == FlyerTab.TODAY) todayOffers else soonOffers
                    val all = if (tab == FlyerTab.TODAY) allToday else allSoon
                    val counts = all.groupingBy { it.storeId }.eachCount()
                    if (counts.size > 1 || storeFilter != null) {
                        item(key = "stores") { StoreFilterRow(counts, all.size, storeFilter) { storeFilter = it } }
                    }
                    // jedna linia „Zaktualizowano 12.12 20:24”, szczegóły sieci po naciśnięciu
                    item(key = "status") {
                        FeedSummary(
                            ids = repo.webStoreIds.filter { storeFilter == null || it == storeFilter },
                            feeds = web.feeds,
                            todayCounts = allToday.groupingBy { it.storeId }.eachCount(),
                            soonCounts = allSoon.groupingBy { it.storeId }.eachCount(),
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
                                        onClick = { sort = option; onlyDeals = false },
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
                        val categories = (allToday.filter { storeFilter == null || it.storeId == storeFilter }.map { it.category } +
                            web.deals.filter { it.isCurrent(today) && it.storeId in data.settings.selectedStores && (storeFilter == null || it.storeId == storeFilter) }
                                .map { it.category })
                            .groupingBy { it }.eachCount()
                        if (categories.size > 1) {
                            item(key = "categories") {
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = categoryFilter == null,
                                        onClick = { categoryFilter = null },
                                        label = { Text(stringResource(R.string.filter_all_categories)) },
                                    )
                                    categories.entries.sortedBy { categoryOrder.indexOf(it.key).let { i -> if (i < 0) categoryOrder.size else i } }
                                        .forEach { (cat, n) ->
                                            FilterChip(
                                                selected = categoryFilter == cat && cat != null,
                                                onClick = { categoryFilter = if (categoryFilter == cat) null else cat },
                                                label = { Text(categoryName(cat) + " ($n)") },
                                            )
                                        }
                                }
                            }
                        }
                    }
                    val shownDeals = if (tab == FlyerTab.TODAY) dealsToday else dealsSoon
                    if (list.isEmpty() && shownDeals.isEmpty() && !refreshing) {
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
                        val byCat = list.groupBy { it.category }
                        val dealsByCat = dealsToday.groupBy { it.category }
                        val cats = (byCat.keys + dealsByCat.keys).distinct()
                            .sortedBy { c -> categoryOrder.indexOf(c).let { if (it < 0) categoryOrder.size else it } }
                        cats.forEach { cat ->
                            item(key = "cat-$cat") { SectionTitle(categoryName(cat), Modifier.padding(top = 4.dp)) }
                            byCat[cat].orEmpty().forEach { o ->
                                item(key = o.id) { WebOfferRow(o, web, today, onOpen = { onOpen(o.productKey) }, onOpenFlyer = onOpenFlyer) }
                            }
                            dealsByCat[cat].orEmpty().forEach { d -> item(key = d.id) { DealCard(d, today, openDeal) } }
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

private fun countSuffix(n: Int) = if (n > 0) " ($n)" else ""

/** Wybór sieci: „Wszystkie (408)”, „Dino (322)”… */
@Composable
private fun StoreFilterRow(counts: Map<String, Int>, total: Int, selected: String?, onSelect: (String?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.filter_all_stores) + countSuffix(total)) },
        )
        counts.entries.sortedByDescending { it.value }.forEach { (id, n) ->
            val store = Stores.byId(id) ?: return@forEach
            FilterChip(
                selected = selected == id,
                onClick = { onSelect(if (selected == id) null else id) },
                leadingIcon = { StoreBadge(store, small = true) },
                label = { Text(n.toString()) },
                modifier = Modifier.testTag("store-chip-$id"),
            )
        }
        if (selected != null && selected !in counts) {
            Stores.byId(selected)?.let { store ->
                FilterChip(selected = true, onClick = { onSelect(null) }, leadingIcon = { StoreBadge(store, small = true) }, label = { Text("0") })
            }
        }
    }
}

private fun categoryIndex(o: WebOffer): Int = categoryOrder.indexOf(o.category).let { if (it < 0) categoryOrder.size else it }

private fun dealCategoryIndex(d: Deal): Int = categoryOrder.indexOf(d.category).let { if (it < 0) categoryOrder.size else it }

/** Promocja bez ceny na liście promocji – w karcie jak oferta. */
@Composable
private fun DealCard(deal: Deal, today: LocalDate, onOpenFlyer: (Deal, FlyerLinks.Link) -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        DealRow(deal, today, onOpenFlyer, Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/** Kategoriami; w kategorii najpierw największe obniżki, potem reszta alfabetycznie. */
private fun sortOffers(list: List<WebOffer>): List<WebOffer> = list.sortedWith(
    compareBy<WebOffer> { categoryIndex(it) }
        .thenByDescending { discountPercent(it) ?: -1 }
        .thenBy { it.name },
)

/** Obniżka w procentach względem ceny regularnej (dla promocji „od 2 szt.” – cena za sztukę w promocji). */
private fun discountPercent(o: WebOffer): Int? {
    val regular = o.regularPrice ?: return null
    if (regular <= 0 || o.price >= regular) return null
    return ((1 - o.price / regular) * 100).roundToInt().takeIf { it >= 1 }
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun FeedStatus(storeId: String, feed: StoreFeed?, refreshing: Boolean, compact: Boolean = false) {
    val store = Stores.byId(storeId) ?: return
    val today = LocalToday.current
    // w szczegółach pod liczbą promocji – tylko błąd (czas pobrania jest w linii „Zaktualizowano”)
    if (compact && feed?.error == null) return
    val text = when {
        feed == null || feed.fetchedAt <= 0 && feed.error == null ->
            if (refreshing) stringResource(R.string.web_loading) else null
        feed.fetchedAt <= 0 -> stringResource(R.string.web_error_none, feed.error.orEmpty())
        else -> {
            val at = Instant.ofEpochMilli(feed.fetchedAt).atZone(ZoneId.systemDefault())
            val whenText = Fmt.date(at.toLocalDate(), today) + " " + at.format(timeFormat)
            if (feed.error != null) stringResource(R.string.web_error_old, feed.error, whenText)
            else stringResource(R.string.web_status, store.name, feed.offers.size, whenText)
        }
    } ?: return
    val isError = feed?.error != null
    Row(verticalAlignment = Alignment.CenterVertically) {
        StoreBadge(store, small = true)
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Stan pobrania promocji w jednej linii („Zaktualizowano 12.12 20:24”, błędy na czerwono), a po naciśnięciu –
 * każda sieć z liczbą promocji na dziś i wkrótce (te same liczby co na przyciskach sieci).
 */
@Composable
private fun FeedSummary(
    ids: List<String>,
    feeds: Map<String, StoreFeed>,
    todayCounts: Map<String, Int>,
    soonCounts: Map<String, Int>,
    refreshing: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val today = LocalToday.current
    val shown = ids.mapNotNull { id -> Stores.byId(id)?.let { it to feeds[id] } }
    val latest = shown.mapNotNull { it.second?.fetchedAt?.takeIf { t -> t > 0 } }.maxOrNull()
    val errors = shown.filter { it.second?.error != null }
    val whenText = latest?.let {
        val at = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
        Fmt.date(at.toLocalDate(), today) + " " + at.format(timeFormat)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle).padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    whenText != null -> stringResource(R.string.web_updated, whenText)
                    refreshing -> stringResource(R.string.web_loading)
                    else -> ""
                } + if (errors.isNotEmpty()) " · " + errors.joinToString(", ") { it.first.name } + " ⚠" else "",
                style = MaterialTheme.typography.labelMedium,
                color = if (errors.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.web_details) + if (open) " ▴" else " ▾",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (open) {
            shown.forEach { (store, _) ->
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    StoreBadge(store, small = true)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.web_status_store, store.name, todayCounts[store.id] ?: 0, soonCounts[store.id] ?: 0),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FeedStatus(store.id, feeds[store.id], refreshing, compact = true)
            }
        }
    }
}

/** Okładka gazetki: obrazek ze strony sklepu, tytuł i data początku. */
@Composable
private fun FlyerCard(f: StoreFlyer, today: LocalDate, modifier: Modifier, onClick: () -> Unit) {
    val colors = LocalPriceColors.current
    Card(
        modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (f.coverUrl != null) {
                AsyncImage(model = f.coverUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Column(Modifier.padding(8.dp)) {
            Text(f.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            f.validFromDate()?.let { from ->
                val upcoming = from.isAfter(today)
                Text(
                    stringResource(R.string.valid_from, Fmt.date(from, today)),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (upcoming) FontWeight.Bold else FontWeight.Normal,
                    color = if (upcoming) colors.promoFg else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WebOfferRow(
    o: WebOffer,
    web: WebOffers,
    today: LocalDate,
    onOpen: () -> Unit,
    onOpenFlyer: (url: String, title: String, storeId: String?, from: String?) -> Unit,
) {
    val store = Stores.byId(o.storeId)
    val colors = LocalPriceColors.current
    // naciśnięcie promocji otwiera gazetkę na jej stronie; bez gazetki (Dino, Carrefour) – porównanie cen
    val flyer = FlyerLinks.of(o.storeId, o.url, o.note)
    val context = LocalContext.current
    val flyerTitle = flyer?.let { flyerTitle(context, store?.name ?: o.storeId, it) }
    val openFlyer = flyer?.let { { onOpenFlyer(it.url, flyerTitle.orEmpty(), o.storeId, null) } }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = openFlyer ?: onOpen),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            // gazetki w PDF nie mają zdjęć – zdjęcie tego samego produktu z innej oferty, jeśli jest
            ProductImage(web.product(o), 56.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (store != null) StoreBadge(store, small = true)
                    validityText(o.validFromDate(), o.validToDate(), today)?.let {
                        Spacer(Modifier.width(6.dp))
                        val urgent = o.validToDate()?.let { !it.isAfter(today.plusDays(1)) } == true
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (urgent) FontWeight.Bold else FontWeight.Normal,
                            color = if (urgent) colors.promoFg else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(o.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                val pack = if (o.perKg) null else o.packaging
                pack?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                promoText(o.promo)?.let {
                    Text(it, color = colors.promoFg, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }
                noteConditions(o.note)?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (flyer != null) {
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RowAction(
                            Icons.AutoMirrored.Outlined.MenuBook,
                            flyer.page?.let { stringResource(R.string.open_flyer_page, it) } ?: stringResource(R.string.open_flyer),
                            openFlyer!!,
                        )
                        RowAction(Icons.Outlined.CompareArrows, stringResource(R.string.compare_prices), onOpen)
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.End) {
                discountPercent(o)?.let {
                    Text(
                        stringResource(R.string.discount_percent, it),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.promoFg,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(colors.promoBg).padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Text(
                    Fmt.price(o.price) + if (o.perKg) "/kg" else "",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (o.promo.type != PromoType.NONE) colors.promoFg else MaterialTheme.colorScheme.onSurface,
                )
                effectiveText(o.price, o.promo)?.let {
                    Text(stringResource(R.string.promo_effective, it), style = MaterialTheme.typography.labelSmall, color = colors.promoFg)
                }
                o.regularPrice?.takeIf { it > o.price + 0.004 }?.let {
                    Text(Fmt.price(it), style = MaterialTheme.typography.labelSmall, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Mały przycisk w wierszu promocji: „Gazetka, str. 76”, „Porównaj ceny”. */
@Composable
private fun RowAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Spacer(Modifier.width(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun UserPriceRow(p: UserPrice, today: LocalDate, onClick: () -> Unit, onDelete: () -> Unit) {
    val store = Stores.byId(p.storeId)
    val expired = p.isExpired(today)
    val colors = LocalPriceColors.current
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick).then(if (expired) Modifier.alpha(0.55f) else Modifier),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Row(Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ProductImage(p.toProduct(), 48.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (store != null) StoreBadge(store, small = true)
                    Spacer(Modifier.width(6.dp))
                    val from = p.validFromDate()
                    val to = p.validToDate()
                    val validity = when {
                        expired -> stringResource(R.string.expired)
                        from != null && from.isAfter(today) -> validityText(from, to, today)
                        to != null && from != null -> stringResource(R.string.valid_range, Fmt.date(from), Fmt.date(to))
                        to != null -> validityText(null, to, today)
                        else -> stringResource(R.string.no_expiry)
                    }
                    Text(
                        sourceText(p.source) + " · " + validity,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(p.productName, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                promoText(p.promo)?.let { Text(it, color = colors.promoFg, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    Fmt.price(p.price) + if (p.perKg) "/kg" else "",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    textDecoration = if (expired) TextDecoration.LineThrough else null,
                )
                effectiveText(p.price, p.promo)?.let {
                    Text(stringResource(R.string.promo_effective, it), style = MaterialTheme.typography.labelSmall, color = colors.promoFg)
                }
                p.regularPrice?.let {
                    Text(Fmt.price(it), style = MaterialTheme.typography.labelSmall, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
        }
    }
}
