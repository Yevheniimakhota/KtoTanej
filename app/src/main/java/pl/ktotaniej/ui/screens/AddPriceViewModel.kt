package pl.ktotaniej.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.data.Ean
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.ocr.FlyerParse
import pl.ktotaniej.ocr.FlyerParser
import pl.ktotaniej.ocr.OcrBlock
import pl.ktotaniej.ocr.TextRecognizer
import pl.ktotaniej.util.Fmt
import java.time.LocalDate
import pl.ktotaniej.util.AppClock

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
        if (source == OfferSource.FLYER && promo.isPromo && validTo == null) (validFrom ?: AppClock.today()).plusDays(6) else null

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
                createdAt = createdAt ?: AppClock.today().toString(),
            ),
        )
        return key
    }
}
