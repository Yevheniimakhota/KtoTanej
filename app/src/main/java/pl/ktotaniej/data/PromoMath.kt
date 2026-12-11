package pl.ktotaniej.data

import kotlin.math.max

data class PromoTotal(val total: Double, val promoApplied: Boolean, val approximate: Boolean)

object PromoMath {
    /** Najniższa możliwa cena za sztukę (przy spełnieniu warunku promocji). */
    fun bestUnitPrice(price: Double, promo: Promo): Double = when (promo.type) {
        PromoType.BUY_GET ->
            if (promo.qty > 0 && promo.free > 0) price * promo.qty / (promo.qty + promo.free) else price
        PromoType.NTH_DISCOUNT ->
            if (promo.qty > 0) price * (1 - promo.percent / 100.0 / promo.qty) else price
        else -> price
    }

    /** Ile sztuk trzeba kupić, żeby promocja zadziałała. */
    fun requiredQty(promo: Promo): Int = when (promo.type) {
        PromoType.MULTI_BUY -> max(promo.qty, 1)
        PromoType.BUY_GET -> promo.qty + promo.free
        PromoType.NTH_DISCOUNT -> max(promo.qty, 1)
        else -> 1
    }

    /** Koszt [n] sztuk z uwzględnieniem warunków promocji. */
    fun total(price: Double, regularPrice: Double?, promo: Promo, n: Int): PromoTotal {
        if (n <= 0) return PromoTotal(0.0, false, false)
        return when (promo.type) {
            PromoType.MULTI_BUY -> when {
                promo.multiples && promo.qty > 1 && n >= promo.qty -> {
                    // „lub wielokrotności 2 szt.” – nadmiarowe sztuki po cenie regularnej
                    val inPromo = n / promo.qty * promo.qty
                    val rest = n - inPromo
                    PromoTotal(price * inPromo + (regularPrice ?: price) * rest, true, rest > 0 && regularPrice == null)
                }
                n >= promo.qty -> PromoTotal(price * n, promo.qty > 1, false)
                regularPrice != null -> PromoTotal(regularPrice * n, false, false)
                else -> PromoTotal(price * n, false, true) // nie znamy ceny regularnej
            }
            PromoType.BUY_GET -> {
                if (promo.qty <= 0 || promo.free <= 0) return PromoTotal(price * n, false, false)
                val groups = n / (promo.qty + promo.free)
                val paid = n - groups * promo.free
                PromoTotal(price * paid, groups > 0, false)
            }
            PromoType.NTH_DISCOUNT -> {
                if (promo.qty <= 0) return PromoTotal(price * n, false, false)
                val discounted = n / promo.qty
                PromoTotal(price * n - discounted * price * promo.percent / 100.0, discounted > 0, false)
            }
            else -> PromoTotal(price * n, promo.isPromo, false)
        }
    }
}
