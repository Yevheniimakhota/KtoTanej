package pl.ktotaniej.ui.components

import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import pl.ktotaniej.R
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.PriceObservation
import pl.ktotaniej.data.Produce
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Store
import pl.ktotaniej.data.StoreOffer
import pl.ktotaniej.util.Fmt
import java.io.File

fun Store.bg(): Color = Color(color)
fun Store.fg(): Color = if (darkText) Color(0xFF1A1A1A) else Color.White

@Composable
fun StoreBadge(store: Store, modifier: Modifier = Modifier, small: Boolean = false) {
    Box(
        modifier
            .clip(RoundedCornerShape(if (small) 4.dp else 6.dp))
            .background(store.bg())
            .padding(horizontal = if (small) 5.dp else 8.dp, vertical = if (small) 1.dp else 3.dp),
    ) {
        Text(
            store.name,
            color = store.fg(),
            fontSize = if (small) 10.sp else 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Zdjęcia zrobione przez użytkownika (klucz produktu → plik); dostarczane przez AppRoot. */
data class UserImages(val files: Map<String, String> = emptyMap(), val dir: File? = null) {
    fun file(key: String): File? = files[key]?.let { name -> dir?.let { File(it, name) } }
}

val LocalUserImages = compositionLocalOf { UserImages() }

/** Czy czcionka telefonu ma ten znak (nowsze emoji nie istnieją na starszych Androidach). */
private val glyphCache = HashMap<String, Boolean>()

private fun hasGlyph(text: String): Boolean = glyphCache.getOrPut(text) { runCatching { Paint().hasGlyph(text) }.getOrDefault(false) }

/** Obrazek zastępczy: emoji owocu/warzywa albo ikona. */
@Composable
fun ProductPlaceholder(product: Product, size: Dp, modifier: Modifier = Modifier) {
    // oferta sieci z owocem lub warzywem („Awokado zielone”) – emoji tego owocu, jak na karcie „Awokado”
    val item = remember(product.key, product.name) {
        when {
            product.isCategory -> Produce.byKey(product.key)
            product.isWebOffer -> Produce.classify(product.name)?.item
            else -> null
        }
    }
    val emoji = item?.emoji?.takeIf(::hasGlyph)
    Box(
        modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (emoji != null) {
            Text(emoji, fontSize = with(LocalDensity.current) { (size * 0.56f).toSp() }, lineHeight = with(LocalDensity.current) { (size * 0.7f).toSp() })
        } else {
            Icon(
                if (product.isCategory) Icons.Outlined.Eco else Icons.Outlined.ShoppingBasket,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size / 2),
            )
        }
    }
}

/** Model obrazka dla Coil: najpierw zdjęcie użytkownika, potem zdjęcie z bazy. */
@Composable
fun productImageModel(product: Product): Any? = LocalUserImages.current.file(product.key) ?: product.imageUrl

@Composable
fun ProductImage(product: Product, size: Dp, modifier: Modifier = Modifier) {
    val model = productImageModel(product)
    if (model == null) {
        ProductPlaceholder(product, size, modifier)
        return
    }
    SubcomposeAsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Color.White),
        loading = { ProductPlaceholder(product, size) },
        error = { ProductPlaceholder(product, size) },
    )
}

/** Opis warunku promocji, np. „przy zakupie 2 szt. · z kartą/aplikacją”. */
@Composable
fun promoText(promo: Promo): String? {
    val parts = mutableListOf<String>()
    when (promo.type) {
        PromoType.MULTI_BUY -> parts += when {
            promo.qty > 1 && promo.multiples -> stringResource(R.string.promo_multibuy_multiples, promo.qty)
            promo.qty > 1 -> stringResource(R.string.promo_multibuy, promo.qty)
            else -> stringResource(R.string.promo_quantity)
        }
        PromoType.BUY_GET -> parts += stringResource(R.string.promo_buyget, promo.qty, promo.free)
        PromoType.NTH_DISCOUNT -> parts += stringResource(R.string.promo_nth, promo.qty, promo.percent)
        PromoType.DISCOUNT -> if (!promo.loyalty) parts += stringResource(R.string.promo_discount)
        PromoType.NONE -> Unit
    }
    if (promo.loyalty) parts += stringResource(R.string.promo_loyalty)
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** Krótki znacznik promocji do małych komórek: „×2”, „2+1”, „-50%”, „%”. */
fun promoShort(promo: Promo): String? = when (promo.type) {
    PromoType.MULTI_BUY -> if (promo.qty > 1) "×${promo.qty}" else "%"
    PromoType.BUY_GET -> "${promo.qty}+${promo.free}"
    PromoType.NTH_DISCOUNT -> "${promo.qty}.−${promo.percent}%"
    PromoType.DISCOUNT -> if (promo.loyalty) "♥%" else "%"
    PromoType.NONE -> if (promo.loyalty) "♥" else null
}

/** Cena efektywna za sztukę, gdy różni się od ceny z etykiety (2+1, druga -50%). */
fun effectiveText(price: Double, promo: Promo): String? {
    val best = PromoMath.bestUnitPrice(price, promo)
    return if (kotlin.math.abs(best - price) > 0.004) Fmt.price(best) else null
}

@Composable
fun sourceText(source: OfferSource): String = stringResource(
    when (source) {
        OfferSource.OPEN_PRICES -> R.string.source_open_prices
        OfferSource.FLYER -> R.string.source_flyer
        OfferSource.PRICE_TAG -> R.string.source_tag
        OfferSource.RECEIPT -> R.string.source_receipt
        OfferSource.OTHER -> R.string.source_other
        OfferSource.STORE_SITE -> R.string.source_store_site
    },
)

/** Cena za kg / l z gramatury tej oferty (inne opakowanie niż produkt na karcie), np. „1,14 zł/l”. */
fun unitPriceText(obs: PriceObservation, offer: StoreOffer): String? {
    val (amount, unit) = obs.amount ?: return null
    val v = offer.perUnit ?: return null
    if (obs.perKg || amount == 1.0) return null
    return "${Fmt.price(v)}/${Fmt.unit(unit)}"
}

/** Cena za kg / l z gramatury produktu, np. „24,95 zł/kg”. */
fun unitPriceText(product: Product?, price: Double, perKg: Boolean): String? {
    if (perKg || product == null) return null
    val (amount, unit) = product.baseAmount ?: return null
    if (amount <= 0 || amount == 1.0) return null
    return "${Fmt.price(price / amount)}/$unit"
}

/**
 * Uwagi oferty bez nazwy gazetki („Codziennie niskie ceny P - oferta od 07.12, str. 76”) i bez powtórzonego
 * warunku („cena za 1 szt. przy zakupie 2 szt.” – jest w opisie promocji): gazetkę opisuje źródło i przycisk ze stroną.
 */
fun noteConditions(note: String?): String? = note?.split(" · ")
    ?.map { it.trim() }
    ?.filter { part -> part.isNotEmpty() && !FLYER_REF.containsMatchIn(part) && !part.startsWith("cena za 1 szt. przy zakupie") }
    ?.joinToString(" · ")
    ?.takeIf { it.isNotBlank() }

private val FLYER_REF = Regex("""(?i)(?:,\s*|^)str\.\s*\d+\s*$|^gazetka\b""")
