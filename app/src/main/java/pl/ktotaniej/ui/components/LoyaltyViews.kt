package pl.ktotaniej.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pl.ktotaniej.R
import pl.ktotaniej.data.Loyalty
import pl.ktotaniej.ui.LocalRepo

/**
 * Jednorazowe pytanie o karty i aplikacje sieci – tylko gdy w ofertach są ceny „z kartą” i jeszcze nie pytaliśmy.
 * Na ekranie głównym; „Pomiń” zostawia porównanie jak dotąd.
 */
@Composable
fun LoyaltyQuestionHost() {
    val repo = LocalRepo.current
    val data by repo.data.collectAsStateWithLifecycle()
    val web by repo.web.collectAsStateWithLifecycle()
    val settings = data.settings
    if (settings.loyaltyAsked || settings.loyaltyPrograms != null) return
    val programs = remember(web, data.userPrices) { Loyalty.available(web.all, web.deals, data.userPrices) }
    if (programs.isEmpty()) return
    LoyaltyQuestionDialog(
        programs = programs,
        onSave = { repo.setLoyaltyPrograms(it) },
        onSkip = { repo.skipLoyaltyQuestion() },
    )
}

@Composable
fun LoyaltyQuestionDialog(programs: List<Loyalty.Program>, onSave: (Set<String>) -> Unit, onSkip: () -> Unit) {
    var owned by rememberSaveable { mutableStateOf(emptyList<String>()) }
    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text(stringResource(R.string.loyalty_question_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.loyalty_question_text), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                programs.forEach { p ->
                    ProgramCheckbox(p.name, p.storeId in owned) { on ->
                        owned = if (on) owned + p.storeId else owned - p.storeId
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(owned.toSet()) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onSkip) { Text(stringResource(R.string.loyalty_skip)) } },
    )
}

/** Zakładka „Sklepy”: programy sieci obecnych w ofertach; bez odpowiedzi na pytanie – wszystkie zaznaczone. */
@Composable
fun LoyaltySettingsSection() {
    val repo = LocalRepo.current
    val data by repo.data.collectAsStateWithLifecycle()
    val web by repo.web.collectAsStateWithLifecycle()
    val programs = remember(web, data.userPrices) { Loyalty.available(web.all, web.deals, data.userPrices) }
    if (programs.isEmpty()) return
    val owned = data.settings.loyaltyPrograms
    Column {
        SectionTitle(stringResource(R.string.loyalty_title), Modifier.padding(top = 16.dp, bottom = 4.dp))
        Text(
            stringResource(R.string.loyalty_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        programs.forEach { p ->
            ProgramCheckbox(p.name, Loyalty.has(owned, p.storeId)) { on ->
                // pierwsza zmiana bez odpowiedzi na pytanie: dotąd liczyliśmy wszystkie karty
                val now = owned ?: programs.map { it.storeId }.toSet()
                repo.setLoyaltyPrograms(if (on) now + p.storeId else now - p.storeId)
            }
        }
    }
}

@Composable
private fun ProgramCheckbox(name: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge)
    }
}
