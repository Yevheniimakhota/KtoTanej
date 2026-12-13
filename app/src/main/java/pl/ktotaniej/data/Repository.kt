package pl.ktotaniej.data

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class SearchResult(val products: List<Product>, val hasMore: Boolean)

class Repository(
    private val api: OpenPricesApi,
    private val local: LocalStore,
    private val webStore: WebOffersStore? = null,
) {

    val data: StateFlow<AppData> get() = local.data

    /** Wszystkie pobrane promocje, także z alkoholem. */
    private val rawWeb: StateFlow<WebOffers> = webStore?.offers ?: MutableStateFlow(WebOffers.EMPTY)

    /** Ostatnio policzone oferty bez alkoholu – żeby nie liczyć indeksów od nowa przy każdej zmianie ustawień. */
    @Volatile private var hiddenMemo: Pair<WebOffers, WebOffers>? = null

    private fun visible(w: WebOffers, showAlcohol: Boolean): WebOffers {
        if (showAlcohol) return w
        hiddenMemo?.let { (raw, hidden) -> if (raw === w) return hidden }
        return Alcohol.hide(w).also { hiddenMemo = w to it }
    }

    /**
     * Promocje pobrane automatycznie ze stron sklepów i z gazetek; alkohol dopiero po potwierdzeniu
     * „mam ukończone 18 lat” ([Settings.showAlcohol]). Liczone od razu w wątku, który zmienił dane
     * (Unconfined): nowe oferty publikuje [WebOffersStore.refresh] na [Dispatchers.Default], więc
     * [Alcohol.hide] liczy się tam; przełącznik alkoholu – w wątku ustawień, z pamięcią [hiddenMemo].
     */
    val web: StateFlow<WebOffers> = combine(
        rawWeb,
        local.data.map { it.settings.showAlcohol }.distinctUntilChanged(),
        ::visible,
    ).stateIn(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        SharingStarted.Eagerly,
        visible(rawWeb.value, local.data.value.settings.showAlcohol),
    )
    val webRefreshing: StateFlow<Boolean> = webStore?.refreshing ?: MutableStateFlow(false)
    val webStoreIds: List<String> get() = webStore?.storeIds.orEmpty()
    val flyerStoreIds: List<String> get() = webStore?.flyerStoreIds.orEmpty()

    /** Pobiera promocje, jeśli są z poprzedniego dnia lub starsze niż kilka godzin ([force] – zawsze). */
    suspend fun refreshWebOffers(force: Boolean = false): Int = webStore?.refresh(force) ?: 0

    val images = ImageFiles(File(local.dir, "images"))

    private val productCache = ConcurrentHashMap<String, Product>()

    init {
        // nowe oferty: karty ofert („web:…”) i owoców/warzyw („cat:…”) liczymy od nowa – nazwa, zdjęcie
        // i gramatura mogły się zmienić (produkty z bazy po kodzie EAN zostają)
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch {
            rawWeb.drop(1).collect {
                productCache.keys.removeIf { k -> k.startsWith(WebOffer.KEY_PREFIX) || k.startsWith(ProduceItem.KEY_PREFIX) }
            }
        }
    }

    // ---------- produkty ----------

    suspend fun product(key: String): Product? {
        productCache[key]?.takeIf { it.name.isNotBlank() }?.let { return it }
        val result = when {
            key.startsWith(ProduceItem.KEY_PREFIX) -> produceProduct(key)
            key.startsWith(Product.CUSTOM_PREFIX) -> localProduct(key)
            key.startsWith(WebOffer.KEY_PREFIX) -> web.value.offer(key)?.let(web.value::product) ?: localProduct(key)
            else -> try {
                val remote = api.product(key)
                if (remote == null || remote.name.isBlank()) {
                    val off = runCatching { api.offProduct(key) }.getOrNull()
                    mergeProducts(remote, off) ?: localProduct(key)
                } else remote
            } catch (e: IOException) {
                localProduct(key) ?: web.value.offerForEan(key)?.toProduct() ?: throw e
            }
        }
        // nazwa nadana ręcznie ma pierwszeństwo, gdy w bazie produkt nie ma nazwy
        val named = if (result != null && result.name.isBlank()) {
            localProduct(key)?.let { result.copy(name = it.name, brand = result.brand ?: it.brand) } ?: result
        } else result
        // kod EAN z gazetki sklepu (Dino): nazwa, gramatura i zdjęcie z oferty, jeśli baza ich nie zna
        val fromOffer = web.value.offerForEan(key)?.toProduct()
        val withLocalName = when {
            fromOffer == null -> named
            named == null || named.name.isBlank() -> fromOffer.copy(brand = named?.brand)
            named.imageUrl == null -> named.copy(imageUrl = fromOffer.imageUrl)
            else -> named
        }
        withLocalName?.let { productCache[key] = it }
        return withLocalName
    }

    /** Karta owocu lub warzywa – ze zdjęciem z ofert sieci, jeśli któraś je ma. */
    private fun produceProduct(key: String, w: WebOffers = web.value): Product? =
        Produce.product(key)?.let { p -> w.imageFor(key)?.let { p.copy(imageUrl = it) } ?: p }

    /**
     * Karty owoców i warzyw dla zapytania: na kg i – gdy jakaś sieć sprzedaje je na sztuki – na sztuki
     * („Kaki · 1 kg” w Dino, „Kaki · 1 szt.” w Aldi i Lidlu): ceny za kg i za sztukę nie da się porównać.
     */
    private fun produceHits(q: String, d: AppData, w: WebOffers): List<Product> = Produce.search(q).flatMap { item ->
        listOfNotNull(
            produceProduct(item.key, w),
            produceProduct(item.pieceKey, w)?.takeIf { localObservations(it.key, d, w).isNotEmpty() },
        )
    }

    private fun mergeProducts(a: Product?, b: Product?): Product? = when {
        a == null -> b
        b == null -> a
        else -> a.copy(
            name = a.name.ifBlank { b.name },
            brand = a.brand ?: b.brand,
            quantity = a.quantity ?: b.quantity,
            quantityValue = a.quantityValue ?: b.quantityValue,
            quantityUnit = a.quantityUnit ?: b.quantityUnit,
            imageUrl = a.imageUrl ?: b.imageUrl,
        )
    }

    fun cachedProduct(key: String): Product? = productCache[key]

    private fun localProduct(key: String): Product? {
        val d = data.value
        return d.compare.firstOrNull { it.product.key == key }?.product
            ?: d.recent.firstOrNull { it.key == key && it.name.isNotBlank() }
            ?: d.userPrices.lastOrNull { it.productKey == key }?.toProduct()
    }

    // ---------- wyszukiwanie ----------

    /**
     * [onlyWithPrices] – tylko produkty z cenami z gazetek i Twoimi (bez sieci);
     * bez filtra dochodzą produkty z bazy Open Food Facts (nazwa, zdjęcie – bez cen).
     */
    suspend fun search(query: String, onlyWithPrices: Boolean, page: Int): SearchResult {
        val original = query.trim()
        // po rosyjsku / ukraińsku: „масло” → „masło” (nazwy w gazetkach są po polsku)
        val polish = QueryTranslate.toPolish(original)
        val q = polish ?: original
        if (onlyWithPrices) {
            if (page > 1) return SearchResult(emptyList(), false)
            // przegląd wszystkich ofert i cen – poza wątkiem głównym
            return withContext(Dispatchers.Default) {
                val d = data.value
                val w = web.value
                val produce = (produceHits(original, d, w) + (polish?.let { produceHits(it, d, w) } ?: emptyList()))
                val hits = (produce + searchLocal(q))
                    .distinctBy { it.key }
                    .filter { p -> localObservations(p.key, d, w).isNotEmpty() }
                    // „Pomarańcza siatka 1kg” z Dino jest na karcie „Pomarańcze” – nie pokazujemy jej drugi raz
                    .distinctBy { w.groupOf(it.key) ?: it.key }
                hits.forEach { if (it.name.isNotBlank()) productCache.putIfAbsent(it.key, it) }
                SearchResult(hits, false)
            }
        }
        val remote = searchRemote(q, page)
        if (page > 1) return SearchResult(remote.products, remote.page < remote.pages)
        return withContext(Dispatchers.Default) {
            val localHits = searchLocal(q)
            val w = web.value
            val produce = produceHits(original, data.value, w) + (polish?.let { produceHits(it, data.value, w) } ?: emptyList())
            val seen = HashSet<String>()
            val merged = (produce + localHits + remote.products)
                .filter { seen.add(it.key) && w.groupOf(it.key)?.let { g -> seen.add("group:$g") } != false }
            merged.forEach { if (it.name.isNotBlank()) productCache.putIfAbsent(it.key, it) }
            SearchResult(merged, remote.page < remote.pages)
        }
    }

    private suspend fun searchRemote(q: String, page: Int): ProductPage {
        val byName = api.searchProducts(q, "product_name", false, page, PAGE_SIZE)
        if (byName.products.isNotEmpty() || page > 1) {
            if (page == 1 && byName.products.size < PAGE_SIZE / 2) {
                // dopełniamy wynikami po marce, np. „mlekovita”
                val byBrand = runCatching { api.searchProducts(q, "brands", false, 1, PAGE_SIZE) }.getOrNull()
                if (byBrand != null) return byName.copy(products = byName.products + byBrand.products)
            }
            return byName
        }
        val byBrand = api.searchProducts(q, "brands", false, page, PAGE_SIZE)
        if (byBrand.products.isNotEmpty()) return byBrand
        // kilka słów („mleko 2%”) – szukamy po najdłuższym i filtrujemy resztą
        val words = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size < 2) return byBrand
        val longest = words.maxBy { it.length }
        val wide = api.searchProducts(longest, "product_name", false, 1, 100)
        val normalizedWords = words.map { it.normalized() }
        val filtered = wide.products.filter { p ->
            val text = (p.name + " " + (p.brand ?: "") + " " + (p.quantity ?: "")).normalized()
            normalizedWords.all { text.contains(it) }
        }
        return ProductPage(filtered, filtered.size, 1, 1)
    }

    private fun searchLocal(q: String): List<Product> {
        val words = q.normalized().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val d = data.value
        val today = LocalDate.now()
        // z pobranych promocji te, które obowiązują, zaczną się albo mają znaną cenę regularną
        val w = web.value
        val webProducts = w.all.filter { !it.isEnded(today) || it.regularPrice != null }
            .sortedByDescending { it.isCurrent(today) } // ta sama oferta z dwóch gazetek – karta aktualnej
            .map { w.product(it) }
        val candidates = d.userPrices.map { it.toProduct() } + webProducts + d.compare.map { it.product } + d.recent
        return candidates.filter { p ->
            val text = (p.name + " " + (p.brand ?: "")).normalized()
            words.all { text.contains(it) }
        }.distinctBy { it.key }
            .sortedByDescending { matchScore(it, words) } // stabilnie: przy remisie zostaje dotychczasowa kolejność
            // ten sam produkt z kilku sieci – jedna karta z cenami wszystkich ([localObservations])
            .distinctBy { w.groupOf(it.key) ?: it.key }
    }

    /** Całe słowo („mleko”) przed początkiem słowa („mlekoma”), a to przed fragmentem w środku. */
    private fun matchScore(p: Product, words: List<String>): Int {
        val tokens = (p.name + " " + (p.brand ?: "")).normalized().split(Regex("[^a-z0-9%]+"))
        return words.sumOf { w ->
            when {
                tokens.any { it == w } -> 2
                tokens.any { it.startsWith(w) } -> 1
                else -> 0
            }.toInt()
        }
    }

    // ---------- ceny ----------

    /**
     * Ceny produktu: z gazetek i stron sklepów oraz wpisane przez Ciebie, a do tego ten sam produkt w innych
     * ofertach i sieciach ([WebOffers.related]) – gdy znamy jego gramaturę, bo różne opakowania porównujemy
     * ceną za litr albo kg.
     */
    fun localObservations(key: String, d: AppData = data.value, w: WebOffers = web.value): List<PriceObservation> {
        // oferta z koszyka lub ostatnio oglądanych, której już nie ma w pobranych gazetkach – ten sam produkt dziś
        if (key.startsWith(WebOffer.KEY_PREFIX) && w.forKey(key).isEmpty()) {
            val saved = productCache[key] ?: d.compare.firstOrNull { it.product.key == key }?.product
                ?: d.recent.firstOrNull { it.key == key }
            saved?.let { w.sameAs(it) }?.takeIf { it != key }?.let { same ->
                return localObservations(same, d, w) + d.userPrices.filter { it.productKey == key }.map { it.toObservation() }
            }
        }
        val own = d.userPrices.filter { it.productKey == key }.map { it.toObservation() } +
            w.forKey(key).map { it.toObservation(key, w.fetchedDate(it.storeId), w.amountOf(it)) }
        val amount = own.firstNotNullOfOrNull { it.amount } ?: productCache[key]?.baseAmount
            ?: (1.0 to (if (ProduceItem.isPieceKey(key)) "szt" else "kg")).takeIf { key.startsWith(ProduceItem.KEY_PREFIX) }
        val baseName = w.forKey(key).firstOrNull()?.name ?: productCache[key]?.name
            ?: d.userPrices.firstOrNull { it.productKey == key }?.productName
        // owoce i warzywa: nazwa oferty jest pod ceną, a odmiana – w grupie, więc różnic nie wypisujemy
        val produce = w.isProduce(key)
        val related = w.related(key).filter { it.amount?.second == amount?.second }
            .map { o ->
                val a = w.amountOf(o)
                o.toObservation(key, w.fetchedDate(o.storeId), a).copy(
                    variant = baseName?.takeIf { !produce }?.let { SameProduct.variant(it, o.name) },
                    otherPack = o.packaging?.takeIf {
                        !o.perKg && a != null && amount != null && abs(a.first - amount.first) > 0.01 * amount.first
                    },
                )
            }
        return own.map { if (amount != null && it.amount == null && !it.perKg) it.copy(amount = amount) else it } + related
    }

    /** Bieżące i przyszłe promocje bez ceny w wybranych sieciach – kolejność: trwające, po sieciach, kończące się. */
    private fun liveDeals(d: AppData, w: WebOffers, today: LocalDate): List<Deal> {
        val order = d.settings.selectedStores.withIndex().associate { it.value to it.index }
        return w.deals.filter { it.storeId in order && !it.isEnded(today) }
            .sortedWith(compareBy<Deal>({ it.isUpcoming(today) }, { order[it.storeId] }, { it.validTo ?: "9999" }))
    }

    /** Promocje bez ceny pasujące do zapytania (także po rosyjsku i ukraińsku – jak wyszukiwarka). */
    fun deals(query: String, d: AppData, w: WebOffers, today: LocalDate): List<Deal> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val live = liveDeals(d, w, today)
        if (live.isEmpty()) return emptyList()
        val polish = QueryTranslate.toPolish(q)
        val found = DealMatch.forQuery(q, live) + (polish?.let { DealMatch.forQuery(it, live) } ?: emptyList())
        val ids = found.map { it.id }.toSet()
        return live.filter { it.id in ids }
    }

    /** Promocje bez ceny, które obejmują produkt („Wszystkie jogurty Danone” dla „Jogurt Danone Activia”). */
    fun productDeals(product: Product, d: AppData, w: WebOffers, today: LocalDate): List<Deal> =
        if (product.name.isBlank()) emptyList() else DealMatch.forProduct(product.name, liveDeals(d, w, today))

    fun offers(
        key: String,
        d: AppData,
        w: WebOffers = web.value,
        today: LocalDate = LocalDate.now(),
        filter: OfferFilter = OfferFilter(),
    ): ProductOffers =
        OfferLogic.build(filter.apply(observations(key, d, w)), d.settings.selectedStores, today, d.settings.loyaltyPrograms)

    // ---------- dane użytkownika ----------

    fun addRecent(p: Product) {
        if (p.name.isBlank()) return
        local.update { d -> d.copy(recent = (listOf(p) + d.recent.filter { it.key != p.key }).take(30)) }
    }

    fun clearRecent() = local.update { it.copy(recent = emptyList()) }

    fun addToCompare(p: Product) = local.update { d ->
        if (d.compare.any { it.product.key == p.key }) d else d.copy(compare = d.compare + CompareItem(p))
    }

    fun setCompareQty(key: String, qty: Int) = local.update { d ->
        d.copy(compare = d.compare.map { if (it.product.key == key) it.copy(qty = qty.coerceIn(1, 99)) else it })
    }

    fun removeFromCompare(key: String) = local.update { d -> d.copy(compare = d.compare.filter { it.product.key != key }) }

    fun clearCompare() = local.update { it.copy(compare = emptyList()) }

    fun saveUserPrice(p: UserPrice) {
        local.update { d -> d.copy(userPrices = d.userPrices.filter { it.id != p.id } + p) }
        productCache.remove(p.productKey)
    }

    fun deleteUserPrice(id: String) = local.update { d -> d.copy(userPrices = d.userPrices.filter { it.id != id }) }

    fun restoreUserPrice(p: UserPrice) = saveUserPrice(p)

    // ---------- zdjęcia produktów ----------

    /** Plik ze zdjęciem zrobionym przez użytkownika (ma pierwszeństwo przed zdjęciem z bazy). */
    fun userImage(key: String, d: AppData = data.value): File? = d.productImages[key]?.let(images::file)

    suspend fun setProductImage(key: String, bitmap: Bitmap) {
        val name = images.save(bitmap)
        val old = data.value.productImages[key]
        local.update { d -> d.copy(productImages = d.productImages + (key to name)) }
        if (old != null && old != name) withContext(Dispatchers.IO) { images.delete(old) }
    }

    fun removeProductImage(key: String) {
        val old = data.value.productImages[key] ?: return
        local.update { d -> d.copy(productImages = d.productImages - key) }
        images.delete(old)
    }

    /** Sprzątanie przy starcie: pliki bez wpisu w danych. */
    fun cleanupImages() = images.deleteAllExcept(data.value.productImages.values.toSet())

    fun setSelectedStores(ids: List<String>) = local.update { d -> d.copy(settings = d.settings.copy(selectedStores = ids)) }

    fun setBasketOtherPacks(on: Boolean) = local.update { d -> d.copy(settings = d.settings.copy(basketOtherPacks = on)) }

    fun updateSettings(transform: (Settings) -> Settings) = local.update { d -> d.copy(settings = transform(d.settings)) }

    fun setShowAlcohol(on: Boolean) = local.update { d -> d.copy(settings = d.settings.copy(showAlcohol = on)) }

    /** Ile ukrytych ofert i promocji z alkoholem pasuje do zapytania (0, gdy alkohol jest widoczny). */
    fun hiddenAlcohol(query: String, d: AppData = data.value, today: LocalDate = LocalDate.now()): Int {
        if (d.settings.showAlcohol) return 0
        val q = query.trim()
        if (q.length < 2) return 0
        return Alcohol.matching(listOfNotNull(q, QueryTranslate.toPolish(q)), rawWeb.value, d.settings.selectedStores, today)
    }

    /** Karty i aplikacje sieci, które użytkownik ma (odpowiedź na pytanie albo zmiana w „Sklepy”). */
    fun setLoyaltyPrograms(owned: Set<String>) = local.update { d ->
        d.copy(settings = d.settings.copy(loyaltyPrograms = owned, loyaltyAsked = true))
    }

    /** „Pomiń”: więcej nie pytamy, ceny „z kartą” liczymy jak dotąd. */
    fun skipLoyaltyQuestion() = local.update { d -> d.copy(settings = d.settings.copy(loyaltyAsked = true)) }

    /** Ceny produktu z uwzględnieniem kart użytkownika (cena bez karty zamiast ceny „z kartą” innej sieci). */
    fun observations(key: String, d: AppData = data.value, w: WebOffers = web.value): List<PriceObservation> =
        Loyalty.adjust(localObservations(key, d, w), d.settings.loyaltyPrograms)

    fun newId(): String = UUID.randomUUID().toString()

    companion object {
        private const val PAGE_SIZE = 30
    }
}

/**
 * Zawężenie porównania na karcie produktu: [singleUnit] – cena za 1 szt. bez warunków promocji,
 * [pack] – tylko to opakowanie (1,75 l, a nie 5 l), [sameVariant] – bez innych wariantów („gaz.” przy niegazowanej).
 */
data class OfferFilter(
    val singleUnit: Boolean = false,
    val pack: Pair<Double, String>? = null,
    val sameVariant: Boolean = false,
) {
    fun apply(list: List<PriceObservation>): List<PriceObservation> = list
        .filter { pack == null || it.amount == pack }
        .filter { !sameVariant || it.variant == null }
        .let { l -> if (singleUnit) l.mapNotNull(OfferLogic::singleUnit) else l }
}
