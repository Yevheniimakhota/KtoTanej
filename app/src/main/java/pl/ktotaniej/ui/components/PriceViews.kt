package pl.ktotaniej.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.ktotaniej.R
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.data.PriceObservation
import java.time.LocalDate
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.ProductOffers
import pl.ktotaniej.data.Store
import pl.ktotaniej.data.StoreOffer
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt

/**
 * Ceny wybranych sklepów obok siebie – serce wyszukiwarki.
 * Wszystkie sklepy widoczne naraz: do 5 w jednym rzędzie, więcej – w dwóch.
 */
@Composable
fun PriceStrip(stores: List<Store>, offers: ProductOffers?, loading: Boolean, modifier: Modifier = Modifier) {
    if (stores.isEmpty()) return
    val rows = (stores.size + 4) / 5
    val perRow = (stores.size + rows - 1) / rows
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        stores.chunked(perRow).forEach { rowStores ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rowStores.forEach { store ->
                    val offer = offers?.byStore?.get(store.id)
                    PriceCell(
                        store = store,
                        offer = offer,
                        cheapest = offers?.cheapestStoreId == store.id,
                        loading = loading && offer == null,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        unit = offers?.unit,
                    )
                }
                repeat(perRow - rowStores.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun PriceCell(
    store: Store,
    offer: StoreOffer?,
    cheapest: Boolean,
    loading: Boolean,
    modifier: Modifier = Modifier,
    /** „l” / „kg” / „szt” – opakowania są różne, pod ceną pokazujemy cenę za litr / kg / sztukę (po niej wybieramy najtańszą). */
    unit: String? = null,
) {
    val colors = LocalPriceColors.current
    val bg = when {
        cheapest -> colors.cheapBg
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .heightIn(min = 52.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(3.dp).background(store.bg()))
        Text(
            store.name,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 1.dp),
            textAlign = TextAlign.Center,
        )
        val text = when {
            offer != null -> Fmt.amount(offer.obs.price) + if (offer.obs.perKg) "/kg" else ""
            loading -> "…"
            else -> "—"
        }
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = if (offer != null) FontWeight.Bold else FontWeight.Normal,
            color = when {
                offer == null -> MaterialTheme.colorScheme.outline
                offer.stale -> colors.stale
                cheapest -> colors.cheapFg
                else -> MaterialTheme.colorScheme.onSurface
            },
            textDecoration = null,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            textAlign = TextAlign.Center,
        )
        val perUnit = offer?.perUnit?.takeIf { unit != null && !offer.obs.perKg }
        if (perUnit != null) {
            Text(
                "${Fmt.amount(perUnit)}/${Fmt.unit(unit.orEmpty())}",
                fontSize = 10.sp,
                fontWeight = if (cheapest) FontWeight.Bold else FontWeight.Normal,
                color = if (cheapest) colors.cheapFg else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
        val tag = offer?.obs?.promo?.let { promoShort(it) }
        if (tag != null) {
            Text(
                tag,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = colors.promoFg,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                textAlign = TextAlign.Center,
            )
        } else {
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** Duża karta ceny w sklepie na stronie produktu. */
@Composable
fun StoreOfferCard(
    store: Store,
    offer: StoreOffer?,
    cheapest: Boolean,
    product: Product?,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    /** Gazetka z tą ofertą otwarta na jej stronie – null, gdy oferta nie ma gazetki. */
    onOpenFlyer: ((FlyerLinks.Link) -> Unit)? = null,
) {
    val colors = LocalPriceColors.current
    val flyer = offer?.obs?.let { FlyerLinks.of(it.storeId, it.url, it.note) }?.takeIf { onOpenFlyer != null }
    Card(
        modifier = modifier.then(
            if (flyer != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable { onOpenFlyer?.invoke(flyer) } else Modifier,
        ),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (cheapest) colors.cheapBg else MaterialTheme.colorScheme.surfaceContainerLowest,
        ),
        border = if (cheapest) BorderStroke(2.dp, colors.cheapFg) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(10.dp).then(if (offer?.stale == true) Modifier.alpha(0.6f) else Modifier)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StoreBadge(store, Modifier.weight(1f, fill = false))
                if (cheapest) {
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.cheapest), fontSize = 10.sp, fontWeight = FontWeight.Black, color = colors.cheapFg)
                }
            }
            Spacer(Modifier.height(6.dp))
            if (offer == null) {
                Text(stringResource(R.string.no_price_in_store), color = MaterialTheme.colorScheme.outline, fontSize = 14.sp)
                Row(
                    Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onAdd).padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.add_price), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                return@Column
            }
            val obs = offer.obs
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    Fmt.price(obs.price),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (cheapest) colors.cheapFg else MaterialTheme.colorScheme.onSurface,
                )
                if (obs.perKg) Text(stringResource(R.string.per_kg_suffix), fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
            }
            obs.regularPrice?.let {
                Text(Fmt.price(it), fontSize = 12.sp, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            promoText(obs.promo)?.let { label ->
                Text(
                    label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.promoFg,
                    modifier = Modifier.padding(top = 3.dp).clip(RoundedCornerShape(4.dp)).background(colors.promoBg).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            effectiveText(obs.price, obs.promo)?.let {
                Text(stringResource(R.string.promo_effective, it), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.promoFg)
            }
            (unitPriceText(obs, offer) ?: unitPriceText(product, offer.unitPrice, obs.perKg))?.let {
                Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            obs.offerName?.let {
                Text(it, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            differenceText(obs)?.let {
                Text(
                    it,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            obs.note?.let {
                Text(it, fontSize = 11.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            val today = LocalToday.current
            obs.regularOf?.let { promo ->
                // promocja nie obowiązuje dziś – pokazujemy, skąd wzięła się cena regularna
                Text(
                    regularFallbackText(promo, today),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            val meta = buildList {
                add(sourceText(obs.source))
                when {
                    obs.regularOf != null -> Unit
                    obs.validTo != null && obs.validTo == today -> add(stringResource(R.string.valid_only_today))
                    obs.validTo != null -> add(stringResource(R.string.valid_until, Fmt.date(obs.validTo)))
                    obs.date != null -> add(Fmt.date(obs.date))
                }
                obs.city?.let { add(it) }
            }.joinToString(" · ")
            Text(meta, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (offer.stale) {
                Text(stringResource(R.string.old_price), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.stale)
            }
            if (flyer != null) {
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        flyer.page?.let { stringResource(R.string.open_flyer_page, it) } ?: stringResource(R.string.open_flyer),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

/** „Inny wariant: gaz. · inne opakowanie: 5 l” – oferta innego wariantu albo opakowania tego produktu. */
@Composable
fun differenceText(obs: PriceObservation): String? = listOfNotNull(
    obs.variant?.let { stringResource(R.string.diff_variant, it) },
    obs.otherPack?.let { stringResource(R.string.diff_pack, it) },
).takeIf { it.isNotEmpty() }?.joinToString(" · ")

/** „cena regularna, promocja była do 09.12” – gdy promocja już nie obowiązuje. */
@Composable
fun regularFallbackText(promo: PriceObservation, today: LocalDate): String = when {
    promo.validFrom != null && promo.validFrom.isAfter(today) ->
        stringResource(R.string.regular_before_promo, Fmt.date(promo.validFrom))
    else -> stringResource(R.string.regular_after_promo, Fmt.date(promo.validTo))
}

/** Okres ważności promocji: „tylko dziś”, „tylko 12.12”, „do 13.12”, „od 12.12”, „12.12 – 13.12”. */
@Composable
fun validityText(from: LocalDate?, to: LocalDate?, today: LocalDate): String? = when {
    to != null && to.isBefore(today) -> stringResource(R.string.expired)
    from != null && from.isAfter(today) && to != null && to == from -> stringResource(R.string.valid_only_day, Fmt.date(from))
    from != null && from.isAfter(today) && to != null -> stringResource(R.string.valid_range, Fmt.date(from), Fmt.date(to))
    from != null && from.isAfter(today) -> stringResource(R.string.valid_from, Fmt.date(from))
    to != null && to == today -> stringResource(R.string.valid_only_today)
    to != null -> stringResource(R.string.valid_until, Fmt.date(to))
    else -> null
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    )
}

@Composable
fun InfoCard(text: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}
