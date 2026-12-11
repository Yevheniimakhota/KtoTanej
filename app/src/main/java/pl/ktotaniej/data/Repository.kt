package pl.ktotaniej.data

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SearchResult(val products: List<Product>, val hasMore: Boolean)

class Repository(
    private val api: OpenPricesApi,
    private val local: LocalStore,
    private val webStore: WebOffersStore? = null,
) {

    val data: StateFlow<AppData> get() = local.data

    /** Promocje pobrane automatycznie ze stron sklepów. */
    val web: StateFlow<WebOffers> = webStore?.offers ?: MutableStateFlow(WebOffers.EMPTY)
    val webRefreshing: StateFlow<Boolean> = webStore?.refreshing ?: MutableStateFlow(false)
    val webStoreIds: List<String> get() = webStore?.storeIds.orEmpty()
    val flyerStoreIds: List<String> get() = webStore?.flyerStoreIds.orEmpty()

    /** Pobiera promocje, jeśli są z poprzedniego dnia lub starsze niż kilka godzin ([force] – zawsze). */
    suspend fun refreshWebOffers(force: Boolean = false): Int = webStore?.refresh(force) ?: 0

    val images = ImageFiles(File(local.dir, "images"))

    private val productCache = ConcurrentHashMap<String, Product>()

    private data class Cached(val time: Long, val obs: List<PriceObservation>)

    private val priceCache = ConcurrentHashMap<String, Cached>()

    // ---------- produkty ----------

    suspend fun product(key: String): Product? {
        productCache[key]?.takeIf { it.name.isNotBlank() }?.let { return it }
        val result = when {
            key.startsWith(ProduceItem.KEY_PREFIX) -> Produce.byKey(key)?.toProduct()
            key.startsWith(Product.CUSTOM_PREFIX) -> localProduct(key)
            key.startsWith(WebOffer.KEY_PREFIX) -> web.value.offer(key)?.toProduct() ?: localProduct(key)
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

    suspend fun search(query: String, onlyWithPrices: Boolean, page: Int): SearchResult {
        val q = query.trim()
        val remote = searchRemote(q, onlyWithPrices, page)
        if (page > 1) return SearchResult(remote.products, remote.page < remote.pages)
        val localHits = searchLocal(q)
        val produce = Produce.search(q).map { it.toProduct() }
        val seen = HashSet<String>()
        val merged = (produce + localHits + remote.products).filter { seen.add(it.key) }
        merged.forEach { if (it.name.isNotBlank()) productCache.putIfAbsent(it.key, it) }
        return SearchResult(merged, remote.page < remote.pages)
    }

    private suspend fun searchRemote(q: String, onlyWithPrices: Boolean, page: Int): ProductPage {
        val byName = api.searchProducts(q, "product_name", onlyWithPrices, page, PAGE_SIZE)
        if (byName.products.isNotEmpty() || page > 1) {
            if (page == 1 && byName.products.size < PAGE_SIZE / 2) {
                // dopełniamy wynikami po marce, np. „mlekovita”
                val byBrand = runCatching { api.searchProducts(q, "brands", onlyWithPrices, 1, PAGE_SIZE) }.getOrNull()
                if (byBrand != null) return byName.copy(products = byName.products + byBrand.products)
            }
            return byName
        }
        val byBrand = api.searchProducts(q, "brands", onlyWithPrices, page, PAGE_SIZE)
        if (byBrand.products.isNotEmpty()) return byBrand
        // kilka słów („mleko 2%”) – szukamy po najdłuższym i filtrujemy resztą
        val words = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size < 2) return byBrand
        val longest = words.maxBy { it.length }
        val wide = api.searchProducts(longest, "product_name", onlyWithPrices, 1, 100)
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
        val webProducts = web.value.all.filter { !it.isEnded(today) || it.regularPrice != null }.map { it.toProduct() }
        val candidates = d.userPrices.map { it.toProduct() } + webProducts + d.compare.map { it.product } + d.recent
        return candidates.filter { p ->
            val text = (p.name + " " + (p.brand ?: "")).normalized()
            words.all { text.contains(it) }
        }.distinctBy { it.key }
            .sortedByDescending { matchScore(it, words) } // stabilnie: przy remisie zostaje dotychczasowa kolejność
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

    /** Ceny z Open Prices dla wielu produktów naraz (z pamięcią podręczną na 15 min). */
    suspend fun remoteObservations(keys: Collection<String>, force: Boolean = false): Map<String, List<PriceObservation>> {
        val now = System.currentTimeMillis()
        val need = keys.filter { k ->
            !k.startsWith(Product.CUSTOM_PREFIX) && (force || priceCache[k]?.let { now - it.time > CACHE_MS } ?: true)
        }
        val eans = need.filter { it.isNotEmpty() && it.all(Char::isDigit) }
        if (eans.isNotEmpty()) {
            val grouped = api.pricesForCodes(eans).groupBy({ it.first }, { it.second })
            eans.forEach { priceCache[it] = Cached(now, grouped[it].orEmpty()) }
        }
        need.filter { it.startsWith(ProduceItem.KEY_PREFIX) }.forEach { key ->
            val item = Produce.byKey(key) ?: return@forEach
            priceCache[key] = Cached(now, api.pricesForCategory(item.tags))
        }
        return keys.associateWith { priceCache[it]?.obs.orEmpty() }
    }

    fun cachedObservations(key: String): List<PriceObservation>? = priceCache[key]?.obs

    fun localObservations(key: String, d: AppData = data.value, w: WebOffers = web.value): List<PriceObservation> =
        d.userPrices.filter { it.productKey == key }.map { it.toObservation() } +
            w.forKey(key).map { it.toObservation(key, w.fetchedDate(it.storeId)) }

    fun offers(
        key: String,
        remote: List<PriceObservation>,
        d: AppData,
        w: WebOffers = web.value,
        today: LocalDate = LocalDate.now(),
    ): ProductOffers =
        OfferLogic.build(remote + localObservations(key, d, w), d.settings.selectedStores, d.settings.maxAgeDays, today)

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

    fun setMaxAge(days: Int) = local.update { d -> d.copy(settings = d.settings.copy(maxAgeDays = days)) }

    fun newId(): String = UUID.randomUUID().toString()

    companion object {
        private const val PAGE_SIZE = 30
        private const val CACHE_MS = 15 * 60 * 1000L
    }
}
