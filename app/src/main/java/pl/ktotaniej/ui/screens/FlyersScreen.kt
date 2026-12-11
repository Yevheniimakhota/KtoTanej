package pl.ktotaniej.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.data.Stores
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.ui.components.InfoCard
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.ui.components.effectiveText
import pl.ktotaniej.ui.components.promoText
import pl.ktotaniej.ui.components.sourceText
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlyersScreen(onAdd: () -> Unit, onEdit: (String) -> Unit) {
    val repo = LocalRepo.current
    val data by repo.data.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }
    var onlyCurrent by rememberSaveable { mutableStateOf(true) }
    val deletedText = stringResource(R.string.deleted)
    val undoText = stringResource(R.string.undo)
    val list = data.userPrices
        .filter { !onlyCurrent || !it.isExpired(today) }
        .sortedWith(compareBy<UserPrice> { it.isExpired(today) }.thenByDescending { it.createdAt }.thenBy { it.productName })

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.flyers_title)) }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(stringResource(R.string.add_price)) },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { InfoCard(stringResource(R.string.flyers_info)) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = onlyCurrent, onClick = { onlyCurrent = true }, label = { Text(stringResource(R.string.filter_current)) })
                    FilterChip(selected = !onlyCurrent, onClick = { onlyCurrent = false }, label = { Text(stringResource(R.string.filter_all)) })
                }
            }
            if (list.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.flyers_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(list, key = { it.id }) { p ->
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
                    val validity = when {
                        expired -> stringResource(R.string.expired)
                        p.validToDate() != null && p.validFromDate() != null ->
                            stringResource(R.string.valid_range, Fmt.date(p.validFromDate()), Fmt.date(p.validToDate()))
                        p.validToDate() != null -> stringResource(R.string.valid_until, Fmt.date(p.validToDate()))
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
