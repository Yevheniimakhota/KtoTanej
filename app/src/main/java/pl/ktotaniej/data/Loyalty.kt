package pl.ktotaniej.data

import kotlin.math.floor

/**
 * Karty i aplikacje sieci. Cena „z kartą / aplikacją” sieci, której programu użytkownik nie ma, nie może wygrać
 * porównania: liczymy cenę bez karty (nonLoyaltyPrice z gazetki), a gdy jej nie ma – cenę regularną. Bez żadnej
 * z nich cena jest pokazywana z dopiskiem „tylko z kartą / aplikacją” i nie bierze udziału w porównaniu.
 */
object Loyalty {
    /** Program lojalnościowy sieci (nazwa własna – bez tłumaczenia). */
    data class Program(val storeId: String, val name: String)

    val programs: List<Program> = listOf(
        Program("biedronka", "Moja Biedronka"),
        Program("lidl", "Lidl Plus"),
        Program("carrefour", "Mój Carrefour / PAYBACK"),
        Program("stokrotka", "Stokrotka"),
        Program("kaufland", "Kaufland Card"),
        Program("auchan", "Auchan"),
        Program("dino", "Dino"),
    )

    fun program(storeId: String?): Program? = programs.firstOrNull { it.storeId == storeId }

    /**
     * Programy sieci, które mają w ofertach ceny „z kartą / aplikacją” – tylko o nie pytamy. [userPrices] – ceny
     * „z kartą” zapisane przez użytkownika (sieć bez takich cen w gazetkach też musi dać się zaznaczyć).
     */
    fun available(
        offers: List<WebOffer>,
        deals: List<Deal> = emptyList(),
        userPrices: List<UserPrice> = emptyList(),
    ): List<Program> {
        val withCard = offers.filter { it.promo.loyalty }.mapTo(HashSet()) { it.storeId } +
            deals.filter { it.promo.loyalty }.map { it.storeId } +
            userPrices.filter { it.promo.loyalty }.map { it.storeId }
        return programs.filter { it.storeId in withCard }
    }

    /** Czy cena „z kartą” tej sieci jest dla użytkownika dostępna (null – nie pytaliśmy: tak jak dotąd). */
    fun has(owned: Set<String>?, storeId: String?): Boolean = owned == null || storeId == null || storeId in owned

    /** Cena, jaką zapłaci użytkownik bez karty sieci (patrz opis obiektu). */
    fun adjust(o: PriceObservation, owned: Set<String>?): PriceObservation {
        if (!o.promo.loyalty || has(owned, o.storeId)) return o
        val withoutCard = o.nonLoyaltyPrice?.takeIf { it > o.price }
        if (withoutCard != null) {
            val regular = o.regularPrice?.takeIf { it > withoutCard + 0.004 }
            val promo = when (o.promo.type) {
                // obniżka bez karty jest mniejsza – procent liczymy od nowa (zaokrąglony w dół jak na cenówkach)
                PromoType.DISCOUNT -> if (regular != null) {
                    Promo(PromoType.DISCOUNT, percent = floor(100 * (1 - withoutCard / regular) + 1e-6).toInt())
                } else Promo()
                PromoType.NONE -> Promo()
                else -> o.promo.copy(loyalty = false) // „od 2 szt.” bez karty – też od 2 szt., tylko drożej
            }
            return o.copy(price = withoutCard, regularPrice = regular, promo = promo, nonLoyaltyPrice = null, loyaltyOf = o)
        }
        val regular = o.regularPrice?.takeIf { it > 0 }
        if (regular != null) {
            return o.copy(price = regular, regularPrice = null, promo = Promo(), nonLoyaltyPrice = null, loyaltyOf = o)
        }
        return o.copy(loyaltyOnly = true)
    }

    fun adjust(list: List<PriceObservation>, owned: Set<String>?): List<PriceObservation> =
        if (owned == null) list else list.map { adjust(it, owned) }
}
