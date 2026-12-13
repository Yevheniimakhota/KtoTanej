package pl.ktotaniej.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.ktotaniej.R
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.time.LocalDate

/** Warunek promocji bez ceny: „3+3 gratis”, „2. szt. −50%”, „drugi za 1 zł”, „do −40%”, „każdy po 4,99 zł”. */
@Composable
fun dealCondition(d: Deal): String {
    val p = d.promo
    val parts = mutableListOf<String>()
    parts += when {
        d.secondFor != null -> stringResource(R.string.deal_second_for, Fmt.price(d.secondFor))
        p.type == PromoType.BUY_GET && p.qty > 0 -> stringResource(R.string.promo_buyget, p.qty, p.free)
        p.type == PromoType.NTH_DISCOUNT && p.percent > 0 ->
            stringResource(if (d.upTo) R.string.deal_nth_up_to else R.string.promo_nth, maxOf(p.qty, 2), p.percent)
        p.type == PromoType.MULTI_BUY && p.qty > 1 -> stringResource(R.string.promo_multibuy, p.qty)
        p.type == PromoType.DISCOUNT && p.percent > 0 -> stringResource(
            when {
                d.upTo -> R.string.deal_up_to
                d.atLeast -> R.string.deal_at_least
                else -> R.string.deal_percent
            },
            p.percent,
        )
        else -> stringResource(R.string.promo_discount)
    }
    d.price?.let { parts += stringResource(R.string.deal_each, Fmt.price(it)) }
    if (p.loyalty) parts += stringResource(R.string.promo_loyalty)
    return parts.joinToString(" · ")
}

/** Jedna promocja: sieć, warunek, czego dotyczy, do kiedy; dotknięcie otwiera gazetkę na tej stronie. */
@Composable
fun DealRow(deal: Deal, today: LocalDate, onOpenFlyer: ((Deal, FlyerLinks.Link) -> Unit)?, modifier: Modifier = Modifier) {
    val colors = LocalPriceColors.current
    val link = FlyerLinks.of(deal.storeId, deal.url, deal.note)?.takeIf { onOpenFlyer != null }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (link != null) Modifier.clickable { onOpenFlyer?.invoke(deal, link) } else Modifier)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Stores.byId(deal.storeId)?.let { StoreBadge(it, Modifier.padding(top = 2.dp), small = true) }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(dealCondition(deal), color = colors.promoFg, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 16.sp)
            Text(deal.name, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(
                validityText(deal.validFromDate(), deal.validToDate(), today),
                link?.let { stringResource(R.string.deal_open_flyer) },
            )
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "),
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Promocje bez ceny w karcie: tytuł, krótkie wyjaśnienie, pierwsze [shown] promocji i „pokaż więcej”.
 * [key] – klucz zapamiętania rozwinięcia (np. zapytanie).
 */
@Composable
fun DealsCard(
    title: String,
    deals: List<Deal>,
    today: LocalDate,
    onOpenFlyer: ((Deal, FlyerLinks.Link) -> Unit)?,
    modifier: Modifier = Modifier,
    key: String = "",
    shown: Int = 4,
) {
    val colors = LocalPriceColors.current
    var expanded by rememberSaveable(key) { mutableStateOf(false) }
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.promoBg.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.deals_hint),
                fontSize = 12.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val list = if (expanded) deals else deals.take(shown)
            list.forEachIndexed { i, d ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DealRow(d, today, onOpenFlyer)
            }
            if (deals.size > shown) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(
                        if (expanded) stringResource(R.string.deals_less)
                        else stringResource(R.string.deals_more, deals.size - shown),
                    )
                }
            }
        }
    }
}
