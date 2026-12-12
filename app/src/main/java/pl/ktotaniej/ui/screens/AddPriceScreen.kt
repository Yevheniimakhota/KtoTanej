package pl.ktotaniej.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material3.AssistChip
import androidx.compose.ui.draw.clip
import pl.ktotaniej.ui.LocalAppScope
import pl.ktotaniej.ui.components.CropDialog
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.components.rememberPhotoSource
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.data.Ean
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.Stores
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.ocr.FlyerParse
import pl.ktotaniej.ocr.FlyerParser
import pl.ktotaniej.ocr.OcrBlock
import pl.ktotaniej.ocr.TextRecognizer
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.ui.components.promoText
import pl.ktotaniej.ui.components.sourceText
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class AddPriceViewModel(
    private val repo: Repository,
    productKey: String?,
    editId: String?,
    presetStore: String?,
) : ViewModel() {
    var name by mutableStateOf("")
    var ean by mutableStateOf("")
    var storeId by mutableStateOf(presetStore)
    var price by mutableStateOf("")
    var regular by mutableStateOf("")
    var promoType by mutableStateOf(PromoType.NONE)
    var qty by mutableStateOf("2")
    var free by mutableStateOf("1")
    var percent by mutableStateOf("50")
    var loyalty by mutableStateOf(false)
    var perKg by mutableStateOf(false)
    var validFrom by mutableStateOf<LocalDate?>(null)
    var validTo by mutableStateOf<LocalDate?>(null)
    var source by mutableStateOf(OfferSource.FLYER)
    var error by mutableStateOf<Int?>(null)

    var ocrBitmap by mutableStateOf<Bitmap?>(null)
    var ocrBlocks by mutableStateOf<List<OcrBlock>>(emptyList())
    var selected by mutableStateOf<Set<Int>>(emptySet())
    var ocrBusy by mutableStateOf(false)
    var ocrMessage by mutableStateOf<Int?>(null)

    /** Nowe zdjęcie produktu – zapisywane razem z ceną. */
    var pendingImage by mutableStateOf<Bitmap?>(null)

    private var fixedKey: String? = productKey
    private var editingId: String? = editId
    private var createdAt: String? = null
    private var product: Product? = null
    private var fullTextParse: FlyerParse? = null

    /** Data początku gazetki otwartej w aplikacji – gdy na stronie nie ma dat. */
    var flyerFrom: LocalDate? = null

    /** Zrzut gazetki przekazany z przeglądarki gazetek – rozpoznajemy go tylko raz. */
    var initialImageHandled = false

    val isEdit get() = editingId != null

    init {
        val existing = editId?.let { id -> repo.data.value.userPrices.firstOrNull { it.id == id } }
        if (existing != null) {
            fixedKey = existing.productKey
            name = existing.productName
            ean = existing.productKey.takeIf { k -> k.all(Char::isDigit) }.orEmpty()
            storeId = existing.storeId
            price = Fmt.amount(existing.price)
            regular = existing.regularPrice?.let(Fmt::amount).orEmpty()
            promoType = existing.promo.type
            if (existing.promo.qty > 0) qty = existing.promo.qty.toString()
            if (existing.promo.free > 0) free = existing.promo.free.toString()
            if (existing.promo.percent > 0) percent = existing.promo.percent.toString()
            loyalty = existing.promo.loyalty
            perKg = existing.perKg
            validFrom = existing.validFromDate()
            validTo = existing.validToDate()
            source = existing.source
            createdAt = existing.createdAt
            product = existing.toProduct()
        } else if (productKey != null) {
            if (productKey.all(Char::isDigit)) ean = productKey
            if (productKey.startsWith(pl.ktotaniej.data.ProduceItem.KEY_PREFIX) &&
                !pl.ktotaniej.data.ProduceItem.isPieceKey(productKey)
            ) perKg = true
            viewModelScope.launch {
                val p = runCatching { repo.product(productKey) }.getOrNull()
                product = p
                if (p != null && name.isBlank()) name = listOfNotNull(p.name.ifBlank { null }, p.quantity).joinToString(" ")
            }
        }
    }

    val keyLocked: Boolean get() = fixedKey != null && !fixedKey!!.startsWith(Product.CUSTOM_PREFIX)

    fun onEan(value: String) {
        ean = value.filter(Char::isDigit).take(14)
        val code = Ean.normalize(ean)
        if (Ean.isValid(code)) {
            viewModelScope.launch {
                val p = runCatching { repo.product(code) }.getOrNull() ?: return@launch
                product = p
                if (name.isBlank() && p.name.isNotBlank()) name = listOfNotNull(p.name, p.quantity).joinToString(" ")
            }
        }
    }

    fun runOcr(context: Context, uri: Uri) {
        viewModelScope.launch {
            ocrBusy = true
            ocrMessage = null
            try {
                val r = TextRecognizer.recognize(context, uri)
                ocrBitmap = r.bitmap
                ocrBlocks = r.blocks
                selected = emptySet()
                if (r.blocks.isEmpty()) {
                    ocrMessage = R.string.ocr_no_text
                } else {
                    // z całej strony bierzemy sklep i daty ważności
                    val whole = FlyerParser.parse(r.fullText)
                    fullTextParse = whole
                    if (storeId == null) whole.storeId?.let { storeId = it }
                    if (validFrom == null) validFrom = whole.validFrom ?: flyerFrom
                    if (validTo == null) validTo = whole.validTo
                    // jeśli tekstu jest mało (np. zdjęcie jednej cenówki) – od razu wszystko
                    if (r.blocks.size <= 4) {
                        selected = r.blocks.indices.toSet()
                        applySelection()
                    }
                }
            } catch (e: Exception) {
                ocrMessage = R.string.ocr_failed
            } finally {
                ocrBusy = false
            }
        }
    }

    fun toggleBlock(i: Int) {
        selected = if (i in selected) selected - i else selected + i
        applySelection()
    }

    val selectedText: String
        get() = ocrBlocks.filterIndexed { i, _ -> i in selected }.joinToString("\n") { it.text }

    private fun applySelection() {
        if (selected.isEmpty()) return
        val p = FlyerParser.parse(selectedText)
        p.price?.let { price = Fmt.amount(it) }
        regular = p.regularPrice?.let(Fmt::amount).orEmpty()
        promoType = p.promo.type
        if (p.promo.qty > 0) qty = p.promo.qty.toString()
        if (p.promo.free > 0) free = p.promo.free.toString()
        if (p.promo.percent > 0) percent = p.promo.percent.toString()
        loyalty = p.promo.loyalty || (fullTextParse?.promo?.loyalty == true && p.promo.isPromo)
        perKg = p.perKg
        p.storeId?.let { storeId = it }
        p.validFrom?.let { validFrom = it }
        p.validTo?.let { validTo = it }
    }

    fun useSelectedAsName() {
        // pierwsza linia bez cen i procentów
        val line = selectedText.lines()
            .map { it.trim() }
            .firstOrNull { l -> l.length >= 3 && l.count(Char::isLetter) >= 3 && !l.contains(Regex("""\d+[,.]\d{2}""")) }
        if (line != null) name = line
    }

    fun clearOcr() {
        ocrBitmap = null
        ocrBlocks = emptyList()
        selected = emptySet()
        ocrMessage = null
    }

    fun buildPromo(): Promo {
        val q = qty.toIntOrNull() ?: 0
        val f = free.toIntOrNull() ?: 0
        val pc = percent.toIntOrNull() ?: 0
        return when (promoType) {
            PromoType.MULTI_BUY -> Promo(PromoType.MULTI_BUY, qty = q.coerceAtLeast(2), loyalty = loyalty)
            PromoType.BUY_GET -> Promo(PromoType.BUY_GET, qty = q.coerceAtLeast(1), free = f.coerceAtLeast(1), loyalty = loyalty)
            PromoType.NTH_DISCOUNT -> Promo(PromoType.NTH_DISCOUNT, qty = q.coerceAtLeast(2), percent = pc.coerceIn(1, 100), loyalty = loyalty)
            else -> Promo(promoType, loyalty = loyalty)
        }
    }

    /** Klucz produktu, pod którym zapiszemy cenę: zablokowany, kod EAN albo nazwa. */
    fun currentKey(): String {
        val code = Ean.normalize(ean)
        return when {
            keyLocked -> fixedKey!!
            code.length >= 8 && Ean.isValid(code) -> code
            else -> Product.customKey(name.trim())
        }
    }

    /** Produkt do podglądu zdjęcia w formularzu. */
    fun previewProduct(): Product {
        val key = currentKey()
        val known = product?.takeIf { it.key == key }
        return Product(key = key, name = name, imageUrl = known?.imageUrl)
    }

    /** Koniec promocji z gazetki, gdy nie podano daty: 7 dni od początku (gazetki są tygodniowe). */
    fun defaultValidTo(promo: Promo = buildPromo()): LocalDate? =
        if (source == OfferSource.FLYER && promo.isPromo && validTo == null) (validFrom ?: LocalDate.now()).plusDays(6) else null

    /** Zapisuje cenę i zwraca klucz produktu albo null, gdy formularz ma błędy. */
    fun save(): String? {
        val p = Fmt.parsePrice(price)
        val cleanName = name.trim()
        error = when {
            cleanName.isEmpty() -> R.string.error_name_required
            storeId == null -> R.string.error_store_required
            p == null -> R.string.error_price_required
            else -> null
        }
        if (error != null) return null
        val key = currentKey()
        val promo = buildPromo()
        // promocja z gazetki bez daty końca nie może obowiązywać miesiącami – liczymy ją tydzień
        val end = validTo ?: defaultValidTo(promo)
        repo.saveUserPrice(
            UserPrice(
                id = editingId ?: repo.newId(),
                productKey = key,
                productName = cleanName,
                productBrand = product?.brand,
                productQuantity = product?.quantity,
                productImage = product?.imageUrl,
                storeId = storeId!!,
                price = p!!,
                regularPrice = Fmt.parsePrice(regular)?.takeIf { it != p },
                promo = promo,
                perKg = perKg,
                validFrom = validFrom?.toString(),
                validTo = end?.toString(),
                source = source,
                createdAt = createdAt ?: LocalDate.now().toString(),
            ),
        )
        return key
    }
}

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

@Composable
private fun OcrSection(vm: AddPriceViewModel, onPhoto: () -> Unit, onPick: () -> Unit) {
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
private fun PhotoRow(vm: AddPriceViewModel, onCamera: () -> Unit, onGallery: () -> Unit, onFromFlyer: (() -> Unit)?) {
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
private fun StorePicker(storeId: String?, isError: Boolean, onSelect: (String) -> Unit) {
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
private fun NumberField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier, decimal: Boolean = false, isError: Boolean = false) {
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
private fun CheckRow(checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(label: String, value: LocalDate?, modifier: Modifier, onChange: (LocalDate?) -> Unit) {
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
            initialSelectedDateMillis = (value ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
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
