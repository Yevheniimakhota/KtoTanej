package pl.ktotaniej.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.ktotaniej.util.AppClock

data class SearchResult(val products: List<Product>, val hasMore: Boolean)

/**
 * Wyszukiwanie produktów (wydzielone z [Repository]): pobrane oferty sieci, Twoje ceny, koszyk i ostatnio
 * oglądane, karty owoców i warzyw oraz baza Open Food Facts. Ceny i karty produktów bierze z [repo].
 */
internal class SearchEngine(private val repo: Repository, private val api: OpenPricesApi) {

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
                val d = repo.data.value
                val w = repo.web.value
                val produce = (produceHits(original, d, w) + (polish?.let { produceHits(it, d, w) } ?: emptyList()))
                val hits = (produce + searchLocal(q))
                    .distinctBy { it.key }
                    .filter { p -> repo.localObservations(p.key, d, w).isNotEmpty() }
                    // „Pomarańcza siatka 1kg” z Dino jest na karcie „Pomarańcze” – nie pokazujemy jej drugi raz
                    .distinctBy { w.groupOf(it.key) ?: it.key }
                hits.forEach { if (it.name.isNotBlank()) repo.cacheProduct(it) }
                SearchResult(hits, false)
            }
        }
        val remote = searchRemote(q, page)
        if (page > 1) return SearchResult(remote.products, remote.page < remote.pages)
        return withContext(Dispatchers.Default) {
            val localHits = searchLocal(q)
            val w = repo.web.value
            val produce = produceHits(original, repo.data.value, w) + (polish?.let { produceHits(it, repo.data.value, w) } ?: emptyList())
            val seen = HashSet<String>()
            val merged = (produce + localHits + remote.products)
                .filter { seen.add(it.key) && w.groupOf(it.key)?.let { g -> seen.add("group:$g") } != false }
            merged.forEach { if (it.name.isNotBlank()) repo.cacheProduct(it) }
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
        val d = repo.data.value
        val today = AppClock.today()
        // z pobranych promocji te, które obowiązują, zaczną się albo mają znaną cenę regularną
        val w = repo.web.value
        val webProducts = w.all.filter { !it.isEnded(today) || it.regularPrice != null }
            .sortedByDescending { it.isCurrent(today) } // ta sama oferta z dwóch gazetek – karta aktualnej
            .map { w.product(it) }
        val candidates = d.userPrices.map { it.toProduct() } + webProducts + d.compare.map { it.product } + d.recent
        return candidates.filter { p ->
            val text = (p.name + " " + (p.brand ?: "")).normalized()
            words.all { text.contains(it) }
        }.distinctBy { it.key }
            .sortedByDescending { matchScore(it, words) } // stabilnie: przy remisie zostaje dotychczasowa kolejność
            // ten sam produkt z kilku sieci – jedna karta z cenami wszystkich ([Repository.localObservations])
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

    /**
     * Karty owoców i warzyw dla zapytania: na kg i – gdy jakaś sieć sprzedaje je na sztuki – na sztuki
     * („Kaki · 1 kg” w Dino, „Kaki · 1 szt.” w Aldi i Lidlu): ceny za kg i za sztukę nie da się porównać.
     */
    private fun produceHits(q: String, d: AppData, w: WebOffers): List<Product> = Produce.search(q).flatMap { item ->
        listOfNotNull(
            repo.produceProduct(item.key, w),
            repo.produceProduct(item.pieceKey, w)?.takeIf { repo.localObservations(it.key, d, w).isNotEmpty() },
        )
    }

    companion object {
        private const val PAGE_SIZE = 30
    }
}
