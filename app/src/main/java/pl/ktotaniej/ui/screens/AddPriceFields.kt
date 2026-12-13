package pl.ktotaniej.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material3.AssistChip
import androidx.compose.ui.draw.clip
import pl.ktotaniej.ui.components.ProductImage
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import pl.ktotaniej.R
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ocr.OcrBlock
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.util.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import pl.ktotaniej.util.AppClock

// Pola i części formularza „Dodaj cenę” (zdjęcie, rozpoznany tekst, sklep, liczby, daty).
@Composable
internal fun OcrSection(vm: AddPriceViewModel, onPhoto: () -> Unit, onPick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ocr_section), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (vm.ocrBitmap != null) {
                    IconButton(onClick = vm::clearOcr, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPhoto, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ocr_take_photo), maxLines = 1)
                }
                OutlinedButton(onClick = onPick, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Image, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ocr_pick_image), maxLines = 1)
                }
            }
            if (vm.ocrBusy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ocr_processing))
                }
            }
            vm.ocrMessage?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            val bmp = vm.ocrBitmap
            if (bmp != null && vm.ocrBlocks.isNotEmpty()) {
                Text(stringResource(R.string.ocr_tap_hint), style = MaterialTheme.typography.bodySmall)
                OcrImage(bmp, vm.ocrBlocks, vm.selected, vm::toggleBlock)
                if (vm.selected.isNotEmpty()) {
                    Text(stringResource(R.string.ocr_selected), style = MaterialTheme.typography.labelMedium)
                    Text(vm.selectedText, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = vm::useSelectedAsName) { Text(stringResource(R.string.ocr_use_as_name)) }
                }
            }
        }
    }
}

@Composable
internal fun PhotoRow(vm: AddPriceViewModel, onCamera: () -> Unit, onGallery: () -> Unit, onFromFlyer: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val pending = vm.pendingImage
        if (pending != null) {
            val image = remember(pending) { pending.asImageBitmap() }
            Image(
                image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).background(Color.White),
            )
        } else {
            ProductImage(vm.previewProduct(), 72.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.photo_section), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                if (pending != null) {
                    IconButton(onClick = { vm.pendingImage = null }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.delete), Modifier.size(18.dp))
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(
                    onClick = onCamera,
                    label = { Text(stringResource(R.string.photo_camera)) },
                    leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(18.dp)) },
                )
                AssistChip(
                    onClick = onGallery,
                    label = { Text(stringResource(R.string.photo_gallery)) },
                    leadingIcon = { Icon(Icons.Outlined.Image, null, Modifier.size(18.dp)) },
                )
                if (onFromFlyer != null) {
                    AssistChip(
                        onClick = onFromFlyer,
                        label = { Text(stringResource(R.string.photo_from_flyer)) },
                        leadingIcon = { Icon(Icons.Outlined.ContentCut, null, Modifier.size(18.dp)) },
                    )
                }
            }
            Text(
                stringResource(R.string.photo_add_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Zdjęcie z ramkami rozpoznanego tekstu – dotknięcie zaznacza ramkę. */
@Composable
private fun OcrImage(bitmap: Bitmap, blocks: List<OcrBlock>, selected: Set<Int>, onToggle: (Int) -> Unit) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val ratio = bitmap.width.toFloat() / bitmap.height
    val highlight = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio.coerceIn(0.3f, 3f))
            .onSizeChanged { size = it }
            .pointerInput(blocks, size) {
                detectTapGestures { tap ->
                    if (size.width == 0) return@detectTapGestures
                    val scale = size.width.toFloat() / bitmap.width
                    val x = tap.x / scale
                    val y = tap.y / scale
                    val hit = blocks.indices
                        .filter { i -> blocks[i].box.let { b -> x >= b.left - 12 && x <= b.right + 12 && y >= b.top - 12 && y <= b.bottom + 12 } }
                        .minByOrNull { i -> blocks[i].box.width() * blocks[i].box.height() }
                    if (hit != null) onToggle(hit)
                }
            },
    ) {
        Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize()) {
            val scale = this.size.width / bitmap.width
            blocks.forEachIndexed { i, b ->
                val sel = i in selected
                val topLeft = Offset(b.box.left * scale, b.box.top * scale)
                val sz = Size(b.box.width() * scale, b.box.height() * scale)
                if (sel) drawRect(highlight.copy(alpha = 0.25f), topLeft, sz)
                drawRect(
                    if (sel) highlight else Color(0xFFFFA000),
                    topLeft,
                    sz,
                    style = Stroke(width = if (sel) 3.dp.toPx() else 1.5.dp.toPx()),
                )
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StorePicker(storeId: String?, isError: Boolean, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val store = Stores.byId(storeId)
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = store?.name ?: "",
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.field_store)) },
            placeholder = { Text(stringResource(R.string.choose_store)) },
            isError = isError,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Stores.all.forEach { s ->
                DropdownMenuItem(
                    text = { StoreBadge(s) },
                    onClick = { onSelect(s.id); expanded = false },
                )
            }
        }
    }
}

@Composable
internal fun NumberField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier, decimal: Boolean = false, isError: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() || (decimal && (it == ',' || it == '.')) }.take(9)) },
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
internal fun CheckRow(checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateField(label: String, value: LocalDate?, modifier: Modifier, onChange: (LocalDate?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = modifier.height(56.dp)) {
        Icon(Icons.Outlined.CalendarMonth, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            Text(value?.let { Fmt.fullDate(it) } ?: stringResource(R.string.not_set), maxLines = 1)
        }
    }
    if (open) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (value ?: AppClock.today()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    onChange(state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() })
                    open = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { onChange(null); open = false }) { Text(stringResource(R.string.clear)) }
            },
        ) { DatePicker(state) }
    }
}
