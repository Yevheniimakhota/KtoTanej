package pl.ktotaniej.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.R
import pl.ktotaniej.ui.components.DealRow
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.StoreFeed
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Zakładki promocji: wybór sieci, stan pobierania gazetek, karty gazetek i promocji bez ceny.

internal fun countSuffix(n: Int) = if (n > 0) " ($n)" else ""

/** Wybór sieci: „Wszystkie (408)”, „Dino (322)”… */
@Composable
internal fun StoreFilterRow(counts: Map<String, Int>, total: Int, selected: String?, onSelect: (String?) -> Unit) {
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

/** Promocja bez ceny na liście promocji – w karcie jak oferta. */
@Composable
internal fun DealCard(deal: Deal, today: LocalDate, onOpenFlyer: (Deal, FlyerLinks.Link) -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        DealRow(deal, today, onOpenFlyer, Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun FeedStatus(storeId: String, feed: StoreFeed?, refreshing: Boolean, compact: Boolean = false) {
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
internal fun FeedSummary(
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
internal fun FlyerCard(f: StoreFlyer, today: LocalDate, modifier: Modifier, onClick: () -> Unit) {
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
