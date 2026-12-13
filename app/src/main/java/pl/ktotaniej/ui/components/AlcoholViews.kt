package pl.ktotaniej.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pl.ktotaniej.R

/** Pytanie „masz ukończone 18 lat?” przed pokazaniem ofert z alkoholem. */
@Composable
fun AdultConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.alcohol_dialog_title)) },
        text = { Text(stringResource(R.string.alcohol_dialog_text)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.alcohol_dialog_yes)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.alcohol_dialog_no)) } },
    )
}

/** Wyszukiwarka: do zapytania pasuje też alkohol, który jest ukryty do potwierdzenia wieku. */
@Composable
fun HiddenAlcoholCard(onShow: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 2.dp)) {
            Text(
                stringResource(R.string.alcohol_hidden_search),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
            TextButton(onClick = onShow, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.alcohol_hidden_show))
            }
        }
    }
}
