package pl.ktotaniej.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pl.ktotaniej.R
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.components.AdultConfirmDialog
import pl.ktotaniej.ui.components.SectionTitle
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.util.AppLanguage

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun StoresScreen() {
    val repo = LocalRepo.current
    val data by repo.data.collectAsStateWithLifecycle()
    val selected = data.settings.selectedStores
    val others = Stores.all.filter { it.id !in selected }
    val context = LocalContext.current
    var language by remember { mutableStateOf(AppLanguage.current(context)) }
    var askAdult by remember { mutableStateOf(false) }
    if (askAdult) {
        AdultConfirmDialog(
            onConfirm = {
                askAdult = false
                repo.setShowAlcohol(true)
            },
            onDismiss = { askAdult = false },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.stores_title)) }) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { SectionTitle(stringResource(R.string.stores_selected), Modifier.padding(vertical = 8.dp)) }
            itemsIndexed(selected, key = { _, id -> "s-$id" }) { index, id ->
                val store = Stores.byId(id) ?: return@itemsIndexed
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = true, onCheckedChange = { if (selected.size > 1) repo.setSelectedStores(selected - id) })
                    StoreBadge(store)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { repo.setSelectedStores(selected.swap(index, index - 1)) }, enabled = index > 0) {
                        Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.move_up))
                    }
                    IconButton(onClick = { repo.setSelectedStores(selected.swap(index, index + 1)) }, enabled = index < selected.lastIndex) {
                        Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.move_down))
                    }
                }
            }
            if (others.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.stores_available), Modifier.padding(top = 16.dp, bottom = 8.dp)) }
                items(others, key = { "o-${it.id}" }) { store ->
                    Row(
                        Modifier.fillMaxWidth().clickable { repo.setSelectedStores(selected + store.id) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = false, onCheckedChange = { repo.setSelectedStores(selected + store.id) })
                        StoreBadge(store)
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.max_age), Modifier.padding(top = 16.dp, bottom = 8.dp)) }
            item {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 90, 180, 365, 0).forEach { days ->
                        FilterChip(
                            selected = data.settings.maxAgeDays == days,
                            onClick = { repo.setMaxAge(days) },
                            label = { Text(if (days == 0) stringResource(R.string.no_limit) else stringResource(R.string.days, days)) },
                        )
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.alcohol_title), Modifier.padding(top = 16.dp, bottom = 4.dp)) }
            item {
                val on = data.settings.showAlcohol
                val toggle = { if (on) repo.setShowAlcohol(false) else askAdult = true }
                Row(
                    Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = { toggle() }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(R.string.alcohol_switch), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.alcohol_switch_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = on, onCheckedChange = null)
                }
            }
            item { SectionTitle(stringResource(R.string.language_title), Modifier.padding(top = 16.dp, bottom = 8.dp)) }
            item {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AppLanguage.Lang.SYSTEM to R.string.language_system,
                        AppLanguage.Lang.PL to R.string.language_pl,
                        AppLanguage.Lang.RU to R.string.language_ru,
                    ).forEach { (lang, label) ->
                        FilterChip(
                            selected = language == lang,
                            onClick = {
                                language = lang
                                context.findActivity()?.let { AppLanguage.set(it, lang) }
                            },
                            label = { Text(stringResource(label)) },
                        )
                    }
                }
            }
            item {
                Card(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(stringResource(R.string.about_data_title), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.about_data_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.price_disclaimer), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.off_attribution), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun List<String>.swap(a: Int, b: Int): List<String> {
    if (a !in indices || b !in indices) return this
    val m = toMutableList()
    val t = m[a]
    m[a] = m[b]
    m[b] = t
    return m
}
