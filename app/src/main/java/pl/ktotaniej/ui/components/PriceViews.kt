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
import pl.ktotaniej.data.Loyalty
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.PriceObservation
import java.time.LocalDate
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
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

/**
 * Ceny w wynikach wyszukiwania w jednej linii: najtańsza sieć z ceną i warunkiem, „+4 sklepy od 3,99 zł”;
 * po naciśnięciu – pozostałe sieci z ceną. Sieci bez ceny nie są pokazywane.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CompactPrices(
    stores: List<Store>,
    offers: ProductOffers?,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalPriceColors.current
    val priced = stores.mapNotNull { s -> offers?.byStore?.get(s.id)?.let { s to it } }
        .sortedWith(compareBy({ !it.second.comparable }, { offers?.value(it.second) ?: Double.MAX_VALUE }))
    if (priced.isEmpty() || offers == null) {
        Text(stringResource(R.string.search_no_prices), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = modifier)
        return
    }
    val best = priced.firstOrNull { it.first.id == offers.cheapestStoreId } ?: priced.first()
    val rest = priced.filter { it !== best }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(if (best.second.comparable) colors.cheapBg else MaterialTheme.colorScheme.surfaceContainerLow)
                .then(if (rest.isNotEmpty()) Modifier.clickable(onClick = onToggle) else Modifier)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StoreBadge(best.first, small = true)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        Fmt.price(best.second.obs.price, best.second.approximate),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = if (best.second.comparable) colors.cheapFg else colors.stale,
                    )
                    priceSuffix(best.second, offers.unit)?.let {
                        Text(it, fontSize = 12.sp, color = colors.cheapFg, modifier = Modifier.padding(start = 2.dp, bottom = 1.dp))
                    }
                }
                val effective = effectiveText(best.second.obs.price, best.second.obs.promo)?.let { stringResource(R.string.promo_effective, it) }
                val onlyCard = stringResource(R.string.loyalty_only).takeIf { best.second.loyaltyOnly }
                listOfNotNull(promoText(best.second.obs.promo), effective, onlyCard).takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString(" · "), fontSize = 11.sp, lineHeight = 13.sp, color = colors.promoFg, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (rest.isNotEmpty()) {
                val from = rest.filter { it.second.comparable }.minOfOrNull { it.second.obs.price }
                Text(
                    stringResource(R.string.search_more_stores, rest.size) +
                        (from?.let { " " + stringResource(R.string.search_from_price, Fmt.price(it)) } ?: "") +
                        if (expanded) " ▴" else " ▾",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
        }
        if (expanded && rest.isNotEmpty()) {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                rest.forEach { (store, offer) ->
                    Row(
                        Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                            .then(if (!offer.comparable) Modifier.alpha(0.6f) else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StoreBadge(store, small = true)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            Fmt.price(offer.obs.price, offer.approximate) + (priceSuffix(offer, offers.unit)?.let { " $it" } ?: "") +
                                (promoTag(offer.obs.promo)?.let { " · $it" } ?: ""),
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

/** Za co jest cena: „/kg”, „/szt.” albo – przy różnych opakowaniach – cena za litr / kg („· 1,14 zł/l”). */
fun priceSuffix(offer: StoreOffer, unit: String?): String? {
    val obs = offer.obs
    return when {
        obs.perKg -> "/kg"
        unit != null && offer.perUnit != null && obs.amount?.first != 1.0 -> "· " + Fmt.price(offer.perUnit) + "/" + Fmt.unit(unit)
        obs.amount?.second == "szt" && obs.amount.first == 1.0 -> "/szt."
        else -> null
    }
}

/** Krótki, ale czytelny warunek promocji: „od 2 szt.”, „1+1”, „2. −50%”, „♥ z kartą”. */
@Composable
fun promoTag(promo: Promo): String? {
    val parts = buildList {
        when (promo.type) {
            PromoType.MULTI_BUY -> if (promo.qty > 1) add(stringResource(R.string.promo_from_qty, promo.qty))
            PromoType.BUY_GET -> add("${promo.qty}+${promo.free}")
            PromoType.NTH_DISCOUNT -> add("${promo.qty}. −${promo.percent}%")
            else -> Unit
        }
        if (promo.loyalty) add(stringResource(R.string.promo_loyalty_short))
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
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
            offer != null -> Fmt.amount(offer.obs.price, offer.approximate) + if (offer.obs.perKg) "/kg" else ""
            loading -> "…"
            else -> "—"
        }
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = if (offer != null) FontWeight.Bold else FontWeight.Normal,
            color = when {
                offer == null -> MaterialTheme.colorScheme.outline
                !offer.comparable -> colors.stale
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
        Column(Modifier.padding(10.dp).then(if (offer != null && !offer.comparable) Modifier.alpha(0.6f) else Modifier)) {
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
                    Fmt.price(obs.price, offer.approximate),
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
            // ile zapłacisz, żeby promocja zadziałała („za 12 szt.: 23,88 zł”)
            val need = PromoMath.requiredQty(obs.promo)
            if (need > 1 && obs.promo.type != PromoType.NONE) {
                Text(
                    stringResource(R.string.condition_total, need, Fmt.price(PromoMath.total(obs.price, obs.regularPrice, obs.promo, need).total)),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            obs.skippedPromo?.let { p ->
                Text(
                    stringResource(R.string.promo_needs_qty, Fmt.price(p.price), PromoMath.requiredQty(p.promo)),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    color = colors.promoFg,
                )
            }
            // oferta z własną gramaturą (1 kg na karcie 500 g) – cena za kg z jej gramatury, nie z karty
            (if (obs.amount != null) unitPriceText(obs, offer) else unitPriceText(product, offer.unitPrice, obs.perKg))?.let {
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
            noteConditions(obs.note)?.let {
                Text(it, fontSize = 11.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            if (offer.others.isNotEmpty()) {
                // inne aktualne oferty tej sieci, np. ten sam ser 500 g obok 1 kg
                Text(
                    stringResource(R.string.also_in_store, offer.others.take(3).joinToString(" · ") { o ->
                        listOfNotNull(o.amount?.takeIf { !o.perKg }?.let(Fmt::pack), Fmt.price(o.price) + if (o.perKg) "/kg" else "")
                            .joinToString(" – ")
                    }),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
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
                // „cena przed obniżką” na cenówce to zwykle najniższa cena z 30 dni przed promocją – tylko przybliżenie
                Text(
                    stringResource(R.string.price_approx_note),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            obs.loyaltyOf?.let { card ->
                // cena „z kartą” sieci, której karty użytkownik nie ma – pokazujemy ją tylko informacyjnie
                Text(
                    stringResource(
                        R.string.loyalty_not_owned,
                        Loyalty.program(card.storeId)?.name ?: store.name,
                        Fmt.price(card.price) + if (card.perKg) "/kg" else "",
                    ),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (offer.loyaltyOnly) {
                Text(stringResource(R.string.loyalty_only), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.stale)
            }
            Spacer(Modifier.height(4.dp))
            // źródło: „gazetka Lidl, 10.12 – 13.12” zamiast „strona sklepu” i nazwy gazetki
            val period = if (obs.regularOf == null && obs.validFrom != null && obs.validTo != null) {
                stringResource(R.string.valid_range, Fmt.date(obs.validFrom), Fmt.date(obs.validTo))
            } else null
            val source = if (obs.source == OfferSource.STORE_SITE && period != null) {
                stringResource(R.string.source_flyer_store, store.name, period)
            } else sourceText(obs.source)
            val meta = buildList {
                add(stringResource(R.string.source_label, source))
                when {
                    obs.regularOf != null || period != null -> Unit
                    obs.validTo != null -> add(stringResource(R.string.valid_until, Fmt.date(obs.validTo)))
                    obs.date != null -> add(Fmt.date(obs.date))
                }
                obs.city?.let { add(it) }
            }.joinToString(" · ")
            Text(meta, fontSize = 11.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            // kończy się dziś / jutro – wyraźnie
            if (obs.regularOf == null && obs.validTo != null && !obs.validTo.isAfter(today.plusDays(1))) {
                validityText(null, obs.validTo, today)?.let {
                    Text(it, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.promoFg)
                }
            }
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
    to != null && to == today.plusDays(1) -> stringResource(R.string.valid_tomorrow)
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
