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
    /** Promocje, które dopiero się zaczną – pokazywane osobno, nie liczone w porównaniu. */
    val upcoming: List<PriceObservation> = emptyList(),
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
        val active = current(observations, today)
        val upcoming = observations.filter { it.validFrom?.isAfter(today) == true && it.storeId in selected }
            .sortedWith(compareBy<PriceObservation> { it.validFrom }.thenBy { it.price })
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
        return ProductOffers(byStore, cheapest, history, upcoming)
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
