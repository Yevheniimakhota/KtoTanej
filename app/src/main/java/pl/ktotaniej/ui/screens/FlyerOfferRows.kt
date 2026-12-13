package pl.ktotaniej.ui.screens

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.ui.graphics.vector.ImageVector
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.R
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Stores
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffers
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.ui.components.effectiveText
import pl.ktotaniej.ui.components.noteConditions
import pl.ktotaniej.ui.components.promoText
import pl.ktotaniej.ui.components.sourceText
import pl.ktotaniej.ui.components.validityText
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.time.LocalDate

// Wiersze list promocji: oferta z gazetki (z akcjami) i cena dodana przez użytkownika.

@Composable
internal fun WebOfferRow(
    o: WebOffer,
    web: WebOffers,
    today: LocalDate,
    onOpen: () -> Unit,
    onOpenFlyer: (url: String, title: String, storeId: String?, from: String?) -> Unit,
) {
    val store = Stores.byId(o.storeId)
    val colors = LocalPriceColors.current
    // naciśnięcie promocji otwiera gazetkę na jej stronie; bez gazetki (Dino, Carrefour) – porównanie cen
    val flyer = FlyerLinks.of(o.storeId, o.url, o.note)
    val context = LocalContext.current
    val flyerTitle = flyer?.let { flyerTitle(context, store?.name ?: o.storeId, it) }
    val openFlyer = flyer?.let { { onOpenFlyer(it.url, flyerTitle.orEmpty(), o.storeId, null) } }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = openFlyer ?: onOpen),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            // gazetki w PDF nie mają zdjęć – zdjęcie tego samego produktu z innej oferty, jeśli jest
            ProductImage(web.product(o), 56.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (store != null) StoreBadge(store, small = true)
                    validityText(o.validFromDate(), o.validToDate(), today)?.let {
                        Spacer(Modifier.width(6.dp))
                        val urgent = o.validToDate()?.let { !it.isAfter(today.plusDays(1)) } == true
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (urgent) FontWeight.Bold else FontWeight.Normal,
                            color = if (urgent) colors.promoFg else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(o.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                val pack = if (o.perKg) null else o.packaging
                pack?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                promoText(o.promo)?.let {
                    Text(it, color = colors.promoFg, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }
                noteConditions(o.note)?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (flyer != null) {
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RowAction(
                            Icons.AutoMirrored.Outlined.MenuBook,
                            flyer.page?.let { stringResource(R.string.open_flyer_page, it) } ?: stringResource(R.string.open_flyer),
                            openFlyer!!,
                        )
                        RowAction(Icons.Outlined.CompareArrows, stringResource(R.string.compare_prices), onOpen)
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.End) {
                FlyerLists.discountPercent(o)?.let {
                    Text(
                        stringResource(R.string.discount_percent, it),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.promoFg,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(colors.promoBg).padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Text(
                    Fmt.price(o.price) + if (o.perKg) "/kg" else "",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (o.promo.type != PromoType.NONE) colors.promoFg else MaterialTheme.colorScheme.onSurface,
                )
                effectiveText(o.price, o.promo)?.let {
                    Text(stringResource(R.string.promo_effective, it), style = MaterialTheme.typography.labelSmall, color = colors.promoFg)
                }
                o.regularPrice?.takeIf { it > o.price + 0.004 }?.let {
                    Text(Fmt.price(it), style = MaterialTheme.typography.labelSmall, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Mały przycisk w wierszu promocji: „Gazetka, str. 76”, „Porównaj ceny”. */
@Composable
private fun RowAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Spacer(Modifier.width(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
internal fun UserPriceRow(p: UserPrice, today: LocalDate, onClick: () -> Unit, onDelete: () -> Unit) {
    val store = Stores.byId(p.storeId)
    val expired = p.isExpired(today)
    val colors = LocalPriceColors.current
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick).then(if (expired) Modifier.alpha(0.55f) else Modifier),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Row(Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ProductImage(p.toProduct(), 48.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (store != null) StoreBadge(store, small = true)
                    Spacer(Modifier.width(6.dp))
                    val from = p.validFromDate()
                    val to = p.validToDate()
                    val validity = when {
                        expired -> stringResource(R.string.expired)
                        from != null && from.isAfter(today) -> validityText(from, to, today)
                        to != null && from != null -> stringResource(R.string.valid_range, Fmt.date(from), Fmt.date(to))
                        to != null -> validityText(null, to, today)
                        else -> stringResource(R.string.no_expiry)
                    }
                    Text(
                        sourceText(p.source) + " · " + validity,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(p.productName, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                promoText(p.promo)?.let { Text(it, color = colors.promoFg, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    Fmt.price(p.price) + if (p.perKg) "/kg" else "",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    textDecoration = if (expired) TextDecoration.LineThrough else null,
                )
                effectiveText(p.price, p.promo)?.let {
                    Text(stringResource(R.string.promo_effective, it), style = MaterialTheme.typography.labelSmall, color = colors.promoFg)
                }
                p.regularPrice?.let {
                    Text(Fmt.price(it), style = MaterialTheme.typography.labelSmall, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
        }
    }
}
