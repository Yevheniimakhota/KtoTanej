package pl.ktotaniej.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Najlepsza aktualna oferta danej sieci dla produktu. */
data class StoreOffer(
    val store: Store,
    val obs: PriceObservation,
    /** Cena za sztukę po spełnieniu warunku promocji – do porównań. */
    val unitPrice: Double,
    /** Cena starsza niż [OfferLogic.MAX_AGE_DAYS] dni – pokazywana, ale nie porównywana. */
    val stale: Boolean,
    val count: Int,
    /** Cena za kg / litr po spełnieniu warunku promocji (gdy znamy gramaturę). */
    val perUnit: Double? = null,
    /** Inne aktualne oferty tej sieci (inne opakowanie, inna gazetka) – pokazywane pod najlepszą. */
    val others: List<PriceObservation> = emptyList(),
) {
    /** Cena tylko z kartą / aplikacją, której użytkownik nie ma (i nie znamy ceny bez niej). */
    val loyaltyOnly: Boolean get() = obs.loyaltyOnly

    /** Bierze udział w porównaniu: aktualna i dostępna dla użytkownika. */
    val comparable: Boolean get() = !stale && !loyaltyOnly

    /** Cena przybliżona: cena sprzed promocji, która się skończyła – w sklepie może być inna („~4,99 zł”). */
    val approximate: Boolean get() = obs.regularOf != null
}

data class ProductOffers(
    val byStore: Map<String, StoreOffer>,
    val cheapestStoreId: String?,
    val history: List<PriceObservation>,
    /** Promocje, które dopiero się zaczną – pokazywane osobno, nie liczone w porównaniu. */
    val upcoming: List<PriceObservation> = emptyList(),
    /** „l”, „kg” albo „szt”: opakowania w sieciach są różne, więc porównujemy cenę za litr / kg / sztukę. */
    val unit: String? = null,
) {
    val cheapest: StoreOffer? get() = cheapestStoreId?.let { byStore[it] }

    /** Wartość, którą porównujemy: cena za sztukę albo – przy różnych opakowaniach – za litr / kg. */
    fun value(offer: StoreOffer): Double? = if (unit != null) offer.perUnit else offer.unitPrice

    /** Najwyższa aktualna cena – do policzenia oszczędności. */
    val maxFresh: Double? get() = byStore.values.filter { it.comparable }.mapNotNull { value(it) }.maxOrNull()

    /**
     * Za co liczona jest oszczędność: „kg” / „l”, gdy porównujemy cenę za kg / litr (różne opakowania albo
     * wszędzie cena za 1 kg / 1 l, np. pomarańcze na wagę), inaczej – za sztukę (null).
     */
    val basis: String?
        get() = unit?.takeIf { it != "szt" } ?: byStore.values.filter { it.comparable }.map { it.obs.amount }.distinct()
            .singleOrNull()?.takeIf { it.first == 1.0 && it.second != "szt" }?.second

    /** Ile najwięcej oszczędzasz w najtańszej sieci (na sztuce albo na litrze / kg). */
    val saving: Double?
        get() {
            val best = cheapest?.let { value(it) } ?: return null
            return maxFresh?.minus(best)
        }

    companion object {
        val EMPTY = ProductOffers(emptyMap(), null, emptyList())
    }
}

/**
 * Koszt produktu z koszyka w jednej sieci.
 * [total] – ile zapłacisz za [CompareItem.qty] sztuk; przy innym opakowaniu ([otherPack]) i bez zgody na zamianę
 * to cena tych innych opakowań, która nie wchodzi do sumy ([counted] = false).
 */
data class BasketCell(
    val total: Double,
    val promoApplied: Boolean,
    val approximate: Boolean,
    val stale: Boolean,
    /** Wchodzi do sumy sieci (nie: inne opakowanie bez zgody na zamianę, stara cena, cena tylko z cudzą kartą). */
    val counted: Boolean = !stale,
    /** Inne opakowanie w tej sieci (5 l zamiast 1,75 l) i jego prawdziwa cena. */
    val otherPack: Pair<Double, String>? = null,
    val packPrice: Double? = null,
    /** Promocja działa od tylu sztuk (np. 2) – przy mniejszej ilości liczona jest cena regularna. */
    val needQty: Int? = null,
    /** Cena promocyjna za sztukę, gdy warunek [needQty] nie jest spełniony. */
    val promoPrice: Double? = null,
    /** Cena tylko z kartą lub aplikacją sieci. */
    val loyalty: Boolean = false,
    val validTo: LocalDate? = null,
    /** Cena tylko z kartą / aplikacją, której użytkownik nie ma – pokazywana, ale nie liczona. */
    val loyaltyOnly: Boolean = false,
)

data class BasketResult(
    /** klucz produktu → (sklep → koszt) */
    val cells: Map<String, Map<String, BasketCell>>,
    /** klucz produktu → sieci z najniższą ceną (przy remisie kilka). */
    val rowCheapest: Map<String, Set<String>>,
    val storeTotals: Map<String, Double>,
    val storeCovered: Map<String, Int>,
    val bestStoreId: String?,
    val splitTotal: Double,
    val splitCovered: Int,
    val itemCount: Int,
    /** Gdzie kupić który produkt, żeby wyszło najtaniej: klucz produktu → sieć. */
    val splitPlan: Map<String, String> = emptyMap(),
) {
    /** Sieci w kolejności: najpierw z kompletem produktów, potem po sumie. */
    val ranking: List<String>
        get() = storeTotals.keys.filter { (storeCovered[it] ?: 0) > 0 }
            .sortedWith(compareByDescending<String> { storeCovered[it] ?: 0 }.thenBy { storeTotals[it] ?: Double.MAX_VALUE })

    /** Ile oszczędzasz, kupując w kilku sieciach zamiast w najlepszej jednej (gdy ta ma te same produkty). */
    val splitSaving: Double?
        get() {
            val best = bestStoreId ?: return null
            if ((storeCovered[best] ?: 0) < splitCovered) return null
            return (storeTotals[best] ?: return null) - splitTotal
        }

    /** Ile sieci trzeba odwiedzić przy zakupach „każdy produkt tam, gdzie najtaniej”. */
    val splitStores: Int get() = splitPlan.values.distinct().size

    companion object {
        /** Poniżej tej oszczędności nie opłaca się jechać do kilku sklepów. */
        const val SPLIT_WORTH = 5.0
    }
}

object OfferLogic {
    /** Ceny bez terminu (Open Prices, dodane ręcznie) starsze niż tyle dni są pokazywane, ale nie porównywane. */
    const val MAX_AGE_DAYS = 30L

    /**
     * Cenę sprzed promocji (regularPrice) z promocji, która się skończyła, liczymy najwyżej tyle dni po jej końcu:
     * na cenówce to zwykle najniższa cena z 30 dni przed promocją, a nie dzisiejsza cena regularna.
     */
    const val REGULAR_AFTER_PROMO_DAYS = 30L

    /**
     * Najlepsza aktualna oferta każdej z wybranych sieci. [loyalty] – karty i aplikacje użytkownika
     * (null – nie pytaliśmy): ceny „z kartą” innych sieci liczymy bez karty ([Loyalty.adjust]).
     */
    fun build(
        observations: List<PriceObservation>,
        selected: List<String>,
        today: LocalDate,
        loyalty: Set<String>? = null,
    ): ProductOffers {
        val adjusted = Loyalty.adjust(observations, loyalty)
        val active = current(adjusted, today)
        // różne opakowania tego samego produktu (1,5 l i 1,75 l) – porównujemy cenę za litr / kg
        val amounts = active.filter { it.storeId in selected }.mapNotNull { it.amount }
        val unit = amounts.map { it.second }.distinct().singleOrNull()
            ?.takeIf { amounts.maxOf { a -> a.first } > amounts.minOf { a -> a.first } * 1.01 }
        val perUnit = { o: PriceObservation ->
            o.amount?.takeIf { it.first > 0 }?.let { PromoMath.bestUnitPrice(o.price, o.promo) / it.first }
        }
        val upcoming = adjusted.filter { it.validFrom?.isAfter(today) == true && it.storeId in selected }
            .sortedWith(compareBy<PriceObservation> { it.validFrom }.thenBy { it.price })
        val byStore = LinkedHashMap<String, StoreOffer>()
        for (id in selected) {
            val store = Stores.byId(id) ?: continue
            val list = active.filter { it.storeId == id }
            if (list.isEmpty()) continue
            // aktualne promocje z gazetek obowiązują naraz – wybieramy najtańszą (1,5 kg po 1,99 zł/kg, a nie
            // późniejszą gazetkę po 2,99 zł/kg); ceny bez terminu – najnowszą
            // cena „tylko z kartą”, której użytkownik nie ma – dopiero gdy sieć nie ma innej
            val sorted = list.sortedWith(
                compareBy<PriceObservation> { it.loyaltyOnly }
                    .thenByDescending { it.validTo != null }
                    .thenByDescending { if (it.validTo != null) LocalDate.MIN else it.date ?: LocalDate.MIN }
                    .thenBy { (if (unit != null) perUnit(it) else null) ?: PromoMath.bestUnitPrice(it.price, it.promo) },
            )
            val best = sorted.first()
            val withRegular = if (best.promo.type == PromoType.MULTI_BUY && best.regularPrice == null) {
                // cenę regularną bierzemy z ostatniej zwykłej obserwacji w tej sieci
                val regular = list.filter { !it.promo.isPromo }.maxByOrNull { it.date ?: LocalDate.MIN }?.price
                best.copy(regularPrice = regular)
            } else best
            val stale = best.validTo == null &&
                (best.date?.let { ChronoUnit.DAYS.between(it, today) > MAX_AGE_DAYS } ?: true)
            val others = sorted.drop(1)
                .filter { it.validTo != null && (it.price != best.price || it.amount != best.amount) }
                .distinctBy { it.price to it.amount }
            byStore[id] = StoreOffer(
                store, withRegular, PromoMath.bestUnitPrice(best.price, best.promo), stale, list.size, perUnit(best), others,
            )
        }
        val cheapest = byStore.values.filter { it.comparable }
            .mapNotNull { o -> (if (unit != null) o.perUnit else o.unitPrice)?.let { o to it } }
            .minByOrNull { it.second }?.first?.store?.id
        val history = adjusted.sortedByDescending { it.date ?: LocalDate.MIN }
        return ProductOffers(byStore, cheapest, history, upcoming, unit)
    }

    /**
     * Cena za 1 sztukę bez warunków: promocja „od 2 szt.”, „1+1” albo „druga −50%” nie działa przy jednej
     * sztuce – zamiast niej cena regularna (a gdy jej nie znamy – tej ceny nie porównujemy).
     */
    fun singleUnit(o: PriceObservation): PriceObservation? {
        if (PromoMath.requiredQty(o.promo) <= 1 || o.promo.type == PromoType.NONE) return o
        val regular = o.regularPrice?.takeIf { it > 0 } ?: return null
        return o.copy(price = regular, regularPrice = null, promo = Promo(), skippedPromo = o)
    }

    /**
     * Ceny obowiązujące [today]. Promocja, która się skończyła (np. była tylko we wtorek, a dziś jest piątek)
     * albo jeszcze się nie zaczęła, nie jest liczona – w jej miejsce wchodzi cena regularna, jeśli ją znamy.
     */
    fun current(observations: List<PriceObservation>, today: LocalDate): List<PriceObservation> {
        val out = ArrayList<PriceObservation>(observations.size)
        for (o in observations) {
            val ended = o.validTo?.isBefore(today) == true
            val notYet = o.validFrom?.isAfter(today) == true
            if (!ended && !notYet) {
                out += o
                continue
            }
            val regular = o.regularPrice ?: continue
            if (regular <= 0) continue
            if (ended && ChronoUnit.DAYS.between(o.validTo, today) > REGULAR_AFTER_PROMO_DAYS) continue
            out += o.copy(
                price = regular,
                regularPrice = null,
                promo = Promo(),
                validFrom = null,
                validTo = null,
                // cena regularna była aktualna w dniu końca promocji; przed promocją – jest aktualna dziś
                date = if (ended) o.validTo else today,
                regularOf = o,
            )
        }
        return out
    }

    /**
     * Koszyk w każdej sieci. Inne opakowanie (5 l zamiast 1,75 l) nie wchodzi do sumy, chyba że [otherPacks]:
     * wtedy liczymy koszt tej samej ilości (litrów, kg) po cenie tego opakowania – w przybliżeniu.
     */
    fun basket(
        items: List<CompareItem>,
        offers: Map<String, ProductOffers>,
        selected: List<String>,
        otherPacks: Boolean = false,
    ): BasketResult {
        val cells = LinkedHashMap<String, Map<String, BasketCell>>()
        val rowCheapest = LinkedHashMap<String, Set<String>>()
        val totals = selected.associateWith { 0.0 }.toMutableMap()
        val covered = selected.associateWith { 0 }.toMutableMap()
        val plan = LinkedHashMap<String, String>()
        var split = 0.0
        var splitCovered = 0
        for (item in items) {
            val key = item.product.key
            val productOffers = offers[key] ?: ProductOffers.EMPTY
            val row = LinkedHashMap<String, BasketCell>()
            val want = item.product.baseAmount ?: productOffers.byStore.values.firstNotNullOfOrNull { o ->
                o.obs.amount?.takeIf { o.obs.offerName == null } // opakowanie samego produktu
            }
            for (id in selected) {
                val offer = productOffers.byStore[id] ?: continue
                val obs = offer.obs
                val t = PromoMath.total(obs.price, obs.regularPrice, obs.promo, item.qty)
                val need = PromoMath.requiredQty(obs.promo).takeIf { it > 1 && item.qty < it && obs.promo.type != PromoType.NONE }
                val has = obs.amount
                val other = want != null && has != null && has.second == want.second && has.first > 0 &&
                    abs(has.first - want.first) > 0.01 * want.first
                row[id] = BasketCell(
                    // inne opakowanie: koszt tej samej ilości (zamiana) albo prawdziwa cena tych opakowań (poza sumą)
                    total = if (other && otherPacks) t.total * want!!.first / has!!.first else t.total,
                    promoApplied = t.promoApplied,
                    approximate = t.approximate || other && otherPacks || offer.approximate,
                    stale = offer.stale,
                    counted = offer.comparable && (!other || otherPacks),
                    otherPack = has.takeIf { other },
                    packPrice = obs.price.takeIf { other },
                    needQty = need,
                    promoPrice = obs.price.takeIf { need != null },
                    loyalty = obs.promo.loyalty && t.promoApplied,
                    validTo = obs.validTo,
                    loyaltyOnly = offer.loyaltyOnly,
                )
            }
            cells[key] = row
            val counted = row.filter { it.value.counted }
            val min = counted.values.minOfOrNull { it.total }
            val cheapest = if (min == null) emptySet() else counted.filter { it.value.total <= min + 0.005 }.keys
            rowCheapest[key] = cheapest
            if (min != null) {
                split += min
                splitCovered++
                plan[key] = cheapest.first()
            }
            counted.forEach { (id, cell) ->
                totals[id] = (totals[id] ?: 0.0) + cell.total
                covered[id] = (covered[id] ?: 0) + 1
            }
        }
        // przy remisie w kilku sieciach – ta, w której i tak kupujemy więcej
        val visits = plan.values.groupingBy { it }.eachCount()
        plan.keys.toList().forEach { key ->
            plan[key] = rowCheapest.getValue(key).maxByOrNull { visits[it] ?: 0 } ?: plan.getValue(key)
        }
        val bestStore = selected
            .filter { (covered[it] ?: 0) > 0 }
            .sortedWith(compareByDescending<String> { covered[it] ?: 0 }.thenBy { totals[it] ?: Double.MAX_VALUE })
            .firstOrNull()
        return BasketResult(cells, rowCheapest, totals, covered, bestStore, split, splitCovered, items.size, plan)
    }
}
