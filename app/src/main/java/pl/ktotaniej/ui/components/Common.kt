package pl.ktotaniej.ui.components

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import pl.ktotaniej.R
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Store
import pl.ktotaniej.util.Fmt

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

@Composable
fun ProductImage(product: Product, size: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    val placeholder: @Composable () -> Unit = {
        Box(
            Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (product.isCategory) Icons.Outlined.Eco else Icons.Outlined.ShoppingBasket,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size / 2),
            )
        }
    }
    if (product.imageUrl == null) {
        Box(modifier) { placeholder() }
        return
    }
    SubcomposeAsyncImage(
        model = product.imageUrl,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.size(size).clip(shape).background(Color.White),
        loading = { placeholder() },
        error = { placeholder() },
    )
}

/** Opis warunku promocji, np. „przy zakupie 2 szt. · z kartą/aplikacją”. */
@Composable
fun promoText(promo: Promo): String? {
    val parts = mutableListOf<String>()
    when (promo.type) {
        PromoType.MULTI_BUY -> parts += if (promo.qty > 1) {
            stringResource(R.string.promo_multibuy, promo.qty)
        } else stringResource(R.string.promo_quantity)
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
    },
)

/** Cena za kg / l z gramatury produktu, np. „24,95 zł/kg”. */
fun unitPriceText(product: Product?, price: Double, perKg: Boolean): String? {
    if (perKg || product == null) return null
    val (amount, unit) = product.baseAmount ?: return null
    if (amount <= 0 || amount == 1.0) return null
    return "${Fmt.price(price / amount)}/$unit"
}
