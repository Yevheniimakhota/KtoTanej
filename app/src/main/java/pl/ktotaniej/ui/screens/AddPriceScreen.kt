package pl.ktotaniej.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.FlowRow
import pl.ktotaniej.ui.LocalAppScope
import pl.ktotaniej.ui.components.CropDialog
import pl.ktotaniej.ui.components.rememberPhotoSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.ui.components.promoText
import pl.ktotaniej.ui.components.sourceText
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.io.File
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddPriceScreen(
    productKey: String?,
    editId: String?,
    presetStore: String?,
    imageUri: String? = null,
    flyerFrom: String? = null,
    scannedCode: String?,
    onScannedConsumed: () -> Unit,
    onScan: () -> Unit,
    onDone: () -> Unit,
) {
    val repo = LocalRepo.current
    val vm: AddPriceViewModel = viewModel { AddPriceViewModel(repo, productKey, editId, presetStore) }
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val savedText = stringResource(R.string.saved)
    val appScope = LocalAppScope.current
    val photoFailed = stringResource(R.string.photo_failed)

    val onSave: () -> Unit = {
        val key = vm.save()
        if (key != null) {
            val image = vm.pendingImage
            appScope.launch {
                if (image != null) runCatching { repo.setProductImage(key, image) }
                snackbar.showSnackbar(savedText)
            }
            onDone()
        }
    }

    // ---- zdjęcie produktu ----
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    var cropWhole by remember { mutableStateOf(true) }
    val photos = rememberPhotoSource(
        onImage = { cropWhole = true; cropSource = it },
        onError = { scope.launch { snackbar.showSnackbar(photoFailed) } },
    )
    cropSource?.let { source ->
        CropDialog(
            bitmap = source,
            allowWhole = cropWhole,
            onDismiss = { cropSource = null },
            onDone = { vm.pendingImage = it; cropSource = null },
        )
    }

    LaunchedEffect(imageUri) {
        if (imageUri != null && !vm.initialImageHandled) {
            vm.initialImageHandled = true
            vm.flyerFrom = flyerFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            vm.source = OfferSource.FLYER
            vm.runOcr(context, Uri.parse(imageUri))
        }
    }

    LaunchedEffect(scannedCode) {
        if (scannedCode != null) {
            vm.onEan(scannedCode)
            onScannedConsumed()
        }
    }

    var photoUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photoUri
        if (ok && uri != null) vm.runOcr(context, uri)
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.runOcr(context, uri)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (vm.isEdit) R.string.editprice_title else R.string.addprice_title)) },
                navigationIcon = {
                    IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = {
                    TextButton(onClick = onSave) { Text(stringResource(R.string.save), fontWeight = FontWeight.Bold) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---- OCR ----
            OcrSection(
                vm = vm,
                onPhoto = {
                    runCatching {
                        val file = File(context.cacheDir, "ocr/photo.jpg").also { it.parentFile?.mkdirs() }
                        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                    }.onSuccess { uri ->
                        photoUri = uri
                        runCatching { takePhoto.launch(uri) }.onFailure { vm.ocrMessage = R.string.ocr_failed }
                    }.onFailure { vm.ocrMessage = R.string.ocr_failed }
                },
                onPick = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            )

            // ---- produkt ----
            OutlinedTextField(
                value = vm.name,
                onValueChange = { vm.name = it },
                label = { Text(stringResource(R.string.field_product_name)) },
                modifier = Modifier.fillMaxWidth(),
                isError = vm.error == R.string.error_name_required,
            )
            if (!vm.keyLocked) {
                OutlinedTextField(
                    value = vm.ean,
                    onValueChange = vm::onEan,
                    label = { Text(stringResource(R.string.field_ean)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    trailingIcon = {
                        IconButton(onClick = onScan) { Icon(Icons.Outlined.QrCodeScanner, stringResource(R.string.scan_code)) }
                    },
                )
            }

            // ---- zdjęcie ----
            PhotoRow(
                vm = vm,
                onCamera = photos.camera,
                onGallery = photos.gallery,
                onFromFlyer = vm.ocrBitmap?.let { bmp -> { cropWhole = false; cropSource = bmp } },
            )

            // ---- sklep ----
            StorePicker(vm.storeId, isError = vm.error == R.string.error_store_required) { vm.storeId = it }

            // ---- rodzaj ceny ----
            Text(stringResource(R.string.promo_type), style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    PromoType.NONE to R.string.promo_none,
                    PromoType.MULTI_BUY to R.string.promo_type_multibuy,
                    PromoType.BUY_GET to R.string.promo_type_buyget,
                    PromoType.NTH_DISCOUNT to R.string.promo_type_nth,
                    PromoType.DISCOUNT to R.string.promo_type_discount,
                ).forEach { (type, label) ->
                    FilterChip(selected = vm.promoType == type, onClick = { vm.promoType = type }, label = { Text(stringResource(label)) })
                }
            }

            val priceLabel = when (vm.promoType) {
                PromoType.MULTI_BUY -> R.string.field_price_multibuy
                PromoType.BUY_GET, PromoType.NTH_DISCOUNT -> R.string.field_price_single
                else -> R.string.field_price
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(vm.price, { vm.price = it }, stringResource(priceLabel), Modifier.weight(1f), decimal = true, isError = vm.error == R.string.error_price_required)
                when (vm.promoType) {
                    PromoType.MULTI_BUY -> NumberField(vm.qty, { vm.qty = it }, stringResource(R.string.field_min_qty), Modifier.weight(0.6f))
                    PromoType.BUY_GET -> {
                        NumberField(vm.qty, { vm.qty = it }, stringResource(R.string.field_buy), Modifier.weight(0.4f))
                        NumberField(vm.free, { vm.free = it }, stringResource(R.string.field_free), Modifier.weight(0.4f))
                    }
                    PromoType.NTH_DISCOUNT -> {
                        NumberField(vm.qty, { vm.qty = it }, stringResource(R.string.field_nth), Modifier.weight(0.4f))
                        NumberField(vm.percent, { vm.percent = it }, stringResource(R.string.field_percent), Modifier.weight(0.4f))
                    }
                    else -> Unit
                }
            }
            if (vm.promoType != PromoType.NONE) {
                NumberField(vm.regular, { vm.regular = it }, stringResource(R.string.field_regular_price), Modifier.fillMaxWidth(), decimal = true)
            }
            // podgląd
            val parsed = Fmt.parsePrice(vm.price)
            if (parsed != null) {
                val promo = vm.buildPromo()
                val label = promoText(promo)
                val best = PromoMath.bestUnitPrice(parsed, promo)
                val preview = buildString {
                    append(Fmt.price(best))
                    if (vm.perKg) append("/kg") else if (promo.type != PromoType.NONE) append("/szt.")
                    label?.let { append(" · ").append(it) }
                }
                Text(
                    stringResource(R.string.effective_preview, preview),
                    color = LocalPriceColors.current.promoFg,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            CheckRow(vm.loyalty, stringResource(R.string.field_loyalty)) { vm.loyalty = it }
            CheckRow(vm.perKg, stringResource(R.string.field_per_kg)) { vm.perKg = it }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateField(stringResource(R.string.field_valid_from), vm.validFrom, Modifier.weight(1f)) { vm.validFrom = it }
                DateField(stringResource(R.string.field_valid_to), vm.validTo, Modifier.weight(1f)) { vm.validTo = it }
            }
            vm.defaultValidTo()?.let {
                Text(
                    stringResource(R.string.default_valid_to, Fmt.date(it)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(stringResource(R.string.field_source), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(OfferSource.FLYER, OfferSource.PRICE_TAG, OfferSource.RECEIPT).forEach { s ->
                    FilterChip(selected = vm.source == s, onClick = { vm.source = s }, label = { Text(sourceText(s)) })
                }
            }

            vm.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = onSave,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            ) { Text(stringResource(R.string.save)) }
        }
    }
}
