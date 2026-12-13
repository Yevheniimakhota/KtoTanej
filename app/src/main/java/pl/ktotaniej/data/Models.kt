package pl.ktotaniej.data

import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * Produkt. [key] to:
 *  - kod EAN (same cyfry),
 *  - „cat:en:bananas” – owoce/warzywa na wagę,
 *  - „name:…” – produkt bez kodu dodany ręcznie (np. z gazetki),
 *  - „web:lidl:123” – produkt z promocji pobranej ze strony sklepu.
 */
@Serializable
data class Product(
    val key: String,
    val name: String,
    val brand: String? = null,
    val quantity: String? = null,
    val quantityValue: Double? = null,
    val quantityUnit: String? = null,
    val imageUrl: String? = null,
    val priceCount: Int = 0,
) {
    val ean: String? get() = key.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    val isCategory: Boolean get() = key.startsWith(ProduceItem.KEY_PREFIX)
    val isCustom: Boolean get() = key.startsWith(CUSTOM_PREFIX)
    val isWebOffer: Boolean get() = key.startsWith(WebOffer.KEY_PREFIX)

    /** Ilość w kg albo litrach – do ceny jednostkowej. */
    val baseAmount: Pair<Double, String>?
        get() = quantityValue?.let { Packaging.base(it, quantityUnit) }

    companion object {
        const val CUSTOM_PREFIX = "name:"
        fun customKey(name: String) = CUSTOM_PREFIX + name.normalized().trim().replace(Regex("\\s+"), " ")
    }
}

@Serializable
enum class PromoType { NONE, MULTI_BUY, BUY_GET, NTH_DISCOUNT, DISCOUNT }

/**
 * Warunki promocji:
 *  - MULTI_BUY: cena za 1 szt. przy zakupie co najmniej [qty] szt. (qty=0 – nieznana liczba),
 *  - BUY_GET: kup [qty], [free] gratis (np. 2+1),
 *  - NTH_DISCOUNT: [qty]-ta sztuka taniej o [percent]%,
 *  - DISCOUNT: zwykła obniżka.
 *  [loyalty] – wymaga karty lub aplikacji (Moja Biedronka, Lidl Plus…),
 *  [multiples] – MULTI_BUY tylko przy zakupie wielokrotności [qty] („lub wielokrotności 2 szt.”).
 */
@Serializable
data class Promo(
    val type: PromoType = PromoType.NONE,
    val qty: Int = 0,
    val free: Int = 0,
    val percent: Int = 0,
    val loyalty: Boolean = false,
    val multiples: Boolean = false,
) {
    val isPromo: Boolean get() = type != PromoType.NONE || loyalty
}

@Serializable
enum class OfferSource { OPEN_PRICES, FLYER, PRICE_TAG, RECEIPT, OTHER, STORE_SITE }

/**
 * Pojedyncza obserwacja ceny (z Open Prices, dodana przez użytkownika albo pobrana ze strony sklepu).
 * [validFrom]..[validTo] – okres promocji; poza nim liczy się cena regularna (patrz [OfferLogic]).
 */
data class PriceObservation(
    val storeId: String?,
    val storeName: String,
    val price: Double,
    val regularPrice: Double?,
    val promo: Promo,
    val perKg: Boolean,
    val date: LocalDate?,
    val validFrom: LocalDate? = null,
    val validTo: LocalDate? = null,
    val city: String? = null,
    val source: OfferSource,
    val userPriceId: String? = null,
    /** Warunki i limity ze strony sklepu, np. „Limit: 2 opak. na kupon”. */
    val note: String? = null,
    /** Nazwa oferty, gdy różni się od produktu (np. „Polskie jabłka Szampion, luzem” dla „Jabłka”). */
    val offerName: String? = null,
    val url: String? = null,
    /** Cena regularna wyliczona z promocji, która już się skończyła albo jeszcze się nie zaczęła. */
    val regularOf: PriceObservation? = null,
    /** Ilość w opakowaniu w kg albo litrach (cena na wagę: 1 kg) – do porównania różnych opakowań. */
    val amount: Pair<Double, String>? = null,
    /** Inny wariant tego samego produktu z innej oferty: słowa, których nie ma w nazwie produktu („gaz.”, „3,2%”). */
    val variant: String? = null,
    /** Inne opakowanie niż produktu („5 l”, „6 x 1,5 l”) – cenę porównujemy wtedy za litr albo kg. */
    val otherPack: String? = null,
    /** Cena „za 1 szt. bez warunków”: promocja od kilku sztuk, która tu nie jest liczona (cena regularna zamiast niej). */
    val skippedPromo: PriceObservation? = null,
    /** Cena dla klientów bez karty / aplikacji sieci przy ofercie „z kartą” (pole nonLoyaltyPrice z feed.json). */
    val nonLoyaltyPrice: Double? = null,
    /** Oferta „z kartą”, której użytkownik nie ma – tu cena bez karty albo regularna ([Loyalty.adjust]). */
    val loyaltyOf: PriceObservation? = null,
    /** Cena tylko z kartą / aplikacją, której użytkownik nie ma, a ceny bez karty nie znamy – nie porównujemy. */
    val loyaltyOnly: Boolean = false,
)

/** Cena zapisana przez użytkownika – z gazetki, cenówki lub paragonu. */
@Serializable
data class UserPrice(
    val id: String,
    val productKey: String,
    val productName: String,
    val productBrand: String? = null,
    val productQuantity: String? = null,
    val productImage: String? = null,
    val storeId: String,
    val price: Double,
    val regularPrice: Double? = null,
    val promo: Promo = Promo(),
    val perKg: Boolean = false,
    val validFrom: String? = null,
    val validTo: String? = null,
    val source: OfferSource = OfferSource.FLYER,
    val createdAt: String,
) {
    fun validToDate(): LocalDate? = validTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun validFromDate(): LocalDate? = validFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun isExpired(today: LocalDate): Boolean = validToDate()?.isBefore(today) == true

    fun toObservation(): PriceObservation = PriceObservation(
        storeId = storeId,
        storeName = Stores.byId(storeId)?.name ?: storeId,
        price = price,
        regularPrice = regularPrice,
        promo = promo,
        perKg = perKg,
        date = validFromDate() ?: runCatching { LocalDate.parse(createdAt) }.getOrNull(),
        validFrom = validFromDate(),
        validTo = validToDate(),
        source = source,
        userPriceId = id,
        amount = if (perKg) 1.0 to "kg" else Packaging.base(productQuantity),
    )

    fun toProduct(): Product = Product(
        key = productKey,
        name = productName,
        brand = productBrand,
        quantity = productQuantity,
        imageUrl = productImage,
    )
}

@Serializable
data class CompareItem(val product: Product, val qty: Int = 1)

@Serializable
data class Settings(
    val selectedStores: List<String> = Stores.defaultSelected,
    /**
     * Karty i aplikacje sieci, które użytkownik ma (identyfikatory sieci, [Loyalty]). null – nie pytaliśmy albo
     * pytanie pominięte: ceny „z kartą” liczymy jak każde inne. Ceny starsze niż [OfferLogic.MAX_AGE_DAYS] dni
     * nie biorą udziału w porównaniu (stała, bez ustawienia).
     */
    val loyaltyPrograms: Set<String>? = null,
    /** Pytanie „Które karty lub aplikacje masz?” już było (odpowiedź albo „Pomiń”). */
    val loyaltyAsked: Boolean = false,
    /** Koszyk: inne opakowanie w sieci (5 l zamiast 1,75 l) liczone w sumie, przeliczone na tę samą ilość. */
    val basketOtherPacks: Boolean = false,
    /** Alkohol z gazetek – dopiero po potwierdzeniu „mam ukończone 18 lat” ([Alcohol]). */
    val showAlcohol: Boolean = false,
    /** Sprawdzanie nowej wersji aplikacji przy starcie i raz na dobę w tle (pl.ktotaniej.update). */
    val autoUpdateCheck: Boolean = true,
    /** Aktualizację pobieramy tylko przez sieć bez limitu (Wi-Fi). */
    val updateWifiOnly: Boolean = false,
    /** Powiadomienie o nowej wersji (Android 13+ pyta o zgodę dopiero przy włączeniu). */
    val updateNotifications: Boolean = false,
    /** Wersja (versionCode) pominięta przyciskiem „Pomiń tę wersję”. */
    val skippedUpdate: Int = 0,
)

@Serializable
data class AppData(
    val userPrices: List<UserPrice> = emptyList(),
    val compare: List<CompareItem> = emptyList(),
    val settings: Settings = Settings(),
    val recent: List<Product> = emptyList(),
    /** Zdjęcia zrobione przez użytkownika: klucz produktu → nazwa pliku w katalogu images/. */
    val productImages: Map<String, String> = emptyMap(),
)
