package pl.ktotaniej.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.ktotaniej.R
import pl.ktotaniej.data.Product
import pl.ktotaniej.util.Images
import java.io.File

/** Źródło zdjęcia: aparat albo galeria. Wczytany obraz trafia do onImage. */
class PhotoSource(val camera: () -> Unit, val gallery: () -> Unit)

const val CROP_AREA_TAG = "crop_area"

/** Dłuższy bok zdjęcia do przycinania – wystarczająco dużo, by wyciąć fragment gazetki czy półki. */
private const val CROP_SOURCE_MAX = 2000

@Composable
fun rememberPhotoSource(onImage: (Bitmap) -> Unit, onError: () -> Unit): PhotoSource {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnImage by rememberUpdatedState(onImage)
    val currentOnError by rememberUpdatedState(onError)
    var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    val load: (Uri) -> Unit = { uri ->
        scope.launch {
            val bmp = runCatching { withContext(Dispatchers.IO) { Images.decode(context, uri, CROP_SOURCE_MAX) } }.getOrNull()
            if (bmp != null) currentOnImage(bmp) else currentOnError()
        }
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photoUri
        if (ok && uri != null) load(uri)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) load(uri)
    }
    return remember {
        PhotoSource(
            camera = {
                runCatching {
                    val file = File(context.cacheDir, "photos/product.jpg").also { it.parentFile?.mkdirs() }
                    FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                }.onSuccess { uri ->
                    photoUri = uri
                    runCatching { takePhoto.launch(uri) }.onFailure { currentOnError() }
                }.onFailure { currentOnError() }
            },
            gallery = {
                runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    .onFailure { currentOnError() }
            },
        )
    }
}

/**
 * Przycinanie: przeciągnięcie palcem zaznacza prostokąt.
 * [allowWhole] – bez zaznaczenia można użyć całego obrazu (zdjęcie z aparatu); dla gazetki trzeba zaznaczyć.
 */
@Composable
fun CropDialog(
    bitmap: Bitmap,
    allowWhole: Boolean,
    onDismiss: () -> Unit,
    onDone: (Bitmap) -> Unit,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    // zaznaczenie w ułamkach szerokości/wysokości obrazu
    var start by remember(bitmap) { mutableStateOf<Offset?>(null) }
    var end by remember(bitmap) { mutableStateOf<Offset?>(null) }
    val rect = start?.let { s -> end?.let { e -> Images.cropRect(bitmap.width, bitmap.height, s.x, s.y, e.x, e.y) } }
    val maxImageHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    val accent = MaterialTheme.colorScheme.primary

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.photo_crop_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.photo_crop_hint), style = MaterialTheme.typography.bodySmall)
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .heightIn(max = maxImageHeight)
                        .aspectRatio((bitmap.width.toFloat() / bitmap.height).coerceIn(0.2f, 5f))
                        .clip(RoundedCornerShape(6.dp))
                        .testTag(CROP_AREA_TAG)
                        .pointerInput(bitmap) {
                            fun frac(p: Offset) = Offset(
                                (p.x / size.width).coerceIn(0f, 1f),
                                (p.y / size.height).coerceIn(0f, 1f),
                            )
                            // róg zaznaczenia dokładnie tam, gdzie palec dotknął ekranu
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                start = frac(down.position)
                                end = start
                                drag(down.id) { change ->
                                    change.consume()
                                    end = frac(change.position)
                                }
                                // samo dotknięcie (bez przeciągnięcia) usuwa zaznaczenie
                                val s0 = start
                                val e0 = end
                                if (s0 == null || e0 == null || Images.cropRect(bitmap.width, bitmap.height, s0.x, s0.y, e0.x, e0.y) == null) {
                                    start = null
                                    end = null
                                }
                            }
                        },
                ) {
                    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(Modifier.fillMaxSize()) {
                        val sel = rect ?: return@Canvas
                        val l = sel.left.toFloat() / bitmap.width * size.width
                        val r = sel.right.toFloat() / bitmap.width * size.width
                        val t = sel.top.toFloat() / bitmap.height * size.height
                        val b = sel.bottom.toFloat() / bitmap.height * size.height
                        val dim = Color.Black.copy(alpha = 0.5f)
                        drawRect(dim, Offset.Zero, Size(size.width, t))
                        drawRect(dim, Offset(0f, b), Size(size.width, size.height - b))
                        drawRect(dim, Offset(0f, t), Size(l, b - t))
                        drawRect(dim, Offset(r, t), Size(size.width - r, b - t))
                        drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(4.dp.toPx()))
                        drawRect(accent, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    Spacer(Modifier.weight(1f))
                    if (rect == null && allowWhole) {
                        Button(onClick = { onDone(bitmap) }) { Text(stringResource(R.string.photo_use_whole)) }
                    } else {
                        Button(
                            onClick = { rect?.let { onDone(Images.crop(bitmap, it)) } },
                            enabled = rect != null,
                        ) { Text(stringResource(R.string.photo_crop_use)) }
                    }
                }
            }
        }
    }
}

/** Podgląd zdjęcia produktu w dużym rozmiarze z możliwością dodania lub zmiany własnego. */
@Composable
fun ProductPhotoDialog(
    product: Product,
    hasUserImage: Boolean,
    onDismiss: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onRemove: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                product.name.ifBlank { stringResource(R.string.unknown_product) },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val model = productImageModel(product)
                if (model != null) {
                    AsyncImage(
                        model = model,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color.White),
                    )
                } else {
                    ProductPlaceholder(product, 140.dp)
                }
                Text(
                    stringResource(
                        when {
                            hasUserImage -> R.string.photo_source_user
                            product.imageUrl != null -> R.string.photo_source_off
                            else -> R.string.photo_none
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCamera, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.photo_camera), maxLines = 1)
                    }
                    OutlinedButton(onClick = onGallery, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Image, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.photo_gallery), maxLines = 1)
                    }
                }
                if (hasUserImage) {
                    TextButton(onClick = onRemove) { Text(stringResource(R.string.photo_remove)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
