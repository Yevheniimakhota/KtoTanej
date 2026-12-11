package pl.ktotaniej.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Najlepsza aktualna oferta danej sieci dla produktu. */
data class StoreOffer(
    val store: Store,
    val obs: PriceObservation,
    /** Cena za sztukę po spełnieniu warunku promocji – do porównań. */
    val unitPrice: Double,
    /** Cena starsza niż limit z ustawień – pokazywana, ale nie porównywana. */
    val stale: Boolean,
    val count: Int,
)

data class ProductOffers(
    val byStore: Map<String, StoreOffer>,
    val cheapestStoreId: String?,
    val history: List<PriceObservation>,
) {
    val cheapest: StoreOffer? get() = cheapestStoreId?.let { byStore[it] }

    /** Najwyższa aktualna cena – do policzenia oszczędności. */
    val maxFresh: Double? get() = byStore.values.filter { !it.stale }.maxOfOrNull { it.unitPrice }

    companion object {
        val EMPTY = ProductOffers(emptyMap(), null, emptyList())
    }
}

data class BasketCell(val total: Double, val promoApplied: Boolean, val approximate: Boolean, val stale: Boolean)

data class BasketResult(
    /** klucz produktu → (sklep → koszt) */
    val cells: Map<String, Map<String, BasketCell>>,
    val rowCheapest: Map<String, String?>,
    val storeTotals: Map<String, Double>,
    val storeCovered: Map<String, Int>,
    val bestStoreId: String?,
    val splitTotal: Double,
    val splitCovered: Int,
    val itemCount: Int,
)

object OfferLogic {

    fun build(
        observations: List<PriceObservation>,
        selected: List<String>,
        maxAgeDays: Int,
        today: LocalDate,
    ): ProductOffers {
        // wygasłe i jeszcze nieaktualne promocje z gazetek pomijamy
        val active = observations.filter { o ->
            (o.validTo == null || !o.validTo.isBefore(today)) && (o.validFrom == null || !o.validFrom.isAfter(today))
        }
        val byStore = LinkedHashMap<String, StoreOffer>()
        for (id in selected) {
            val store = Stores.byId(id) ?: continue
            val list = active.filter { it.storeId == id }
            if (list.isEmpty()) continue
            val best = list.sortedWith(
                compareByDescending<PriceObservation> { it.validTo != null } // aktualna promocja z gazetki
                    .thenByDescending { it.date ?: LocalDate.MIN }
                    .thenBy { it.price },
            ).first()
            val withRegular = if (best.promo.type == PromoType.MULTI_BUY && best.regularPrice == null) {
                // cenę regularną bierzemy z ostatniej zwykłej obserwacji w tej sieci
                val regular = list.filter { !it.promo.isPromo }.maxByOrNull { it.date ?: LocalDate.MIN }?.price
                best.copy(regularPrice = regular)
            } else best
            val stale = maxAgeDays > 0 && best.validTo == null &&
                (best.date?.let { ChronoUnit.DAYS.between(it, today) > maxAgeDays } ?: true)
            byStore[id] = StoreOffer(store, withRegular, PromoMath.bestUnitPrice(best.price, best.promo), stale, list.size)
        }
        val cheapest = byStore.values.filter { !it.stale }.minByOrNull { it.unitPrice }?.store?.id
        val history = observations.sortedByDescending { it.date ?: LocalDate.MIN }
        return ProductOffers(byStore, cheapest, history)
    }

    fun basket(items: List<CompareItem>, offers: Map<String, ProductOffers>, selected: List<String>): BasketResult {
        val cells = LinkedHashMap<String, Map<String, BasketCell>>()
        val rowCheapest = LinkedHashMap<String, String?>()
        val totals = selected.associateWith { 0.0 }.toMutableMap()
        val covered = selected.associateWith { 0 }.toMutableMap()
        var split = 0.0
        var splitCovered = 0
        for (item in items) {
            val key = item.product.key
            val productOffers = offers[key] ?: ProductOffers.EMPTY
            val row = LinkedHashMap<String, BasketCell>()
            for (id in selected) {
                val offer = productOffers.byStore[id] ?: continue
                val t = PromoMath.total(offer.obs.price, offer.obs.regularPrice, offer.obs.promo, item.qty)
                row[id] = BasketCell(t.total, t.promoApplied, t.approximate, offer.stale)
            }
            cells[key] = row
            val best = row.filter { !it.value.stale }.minByOrNull { it.value.total }
            rowCheapest[key] = best?.key
            if (best != null) {
                split += best.value.total
                splitCovered++
            }
            row.forEach { (id, cell) ->
                if (!cell.stale) {
                    totals[id] = (totals[id] ?: 0.0) + cell.total
                    covered[id] = (covered[id] ?: 0) + 1
                }
            }
        }
        val bestStore = selected
            .filter { (covered[it] ?: 0) > 0 }
            .sortedWith(compareByDescending<String> { covered[it] ?: 0 }.thenBy { totals[it] ?: Double.MAX_VALUE })
            .firstOrNull()
        return BasketResult(cells, rowCheapest, totals, covered, bestStore, split, splitCovered, items.size)
    }
}
