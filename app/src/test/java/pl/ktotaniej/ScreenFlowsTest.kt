package pl.ktotaniej

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.StoreFeed
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffers
import pl.ktotaniej.ui.screens.FlyerFilters
import pl.ktotaniej.ui.screens.FlyerLists
import pl.ktotaniej.ui.screens.OfferSort
import pl.ktotaniej.ui.screens.computedOffMain
import pl.ktotaniej.ui.screens.samePriceData
import java.time.LocalDate
import java.util.Collections

/** Wyliczenia ekranów poza wątkiem głównym i tylko przy zmianie potrzebnych danych (6.2). */
class ScreenFlowsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.now()

    @Test
    fun computedOffTheCallerThreadOnlyWhenInputsChange() = runBlocking {
        val inputs = MutableStateFlow(1 to "a")
        val threads = Collections.synchronizedList(mutableListOf<String>())
        val results = Collections.synchronizedList(mutableListOf<Int>())
        val flow = computedOffMain(inputs, same = { a, b -> a.first == b.first }) { (n, _) ->
            threads += Thread.currentThread().name
            n * 10
        }
        val job = launch { flow.collect { results += it } }
        withTimeout(5_000) { while (results.size < 1) kotlinx.coroutines.delay(10) }
        inputs.value = 1 to "b" // zmiana, która nie wpływa na wynik – bez liczenia od nowa
        inputs.value = 2 to "b"
        withTimeout(5_000) { while (results.size < 2) kotlinx.coroutines.delay(10) }
        job.cancel()
        assertEquals(listOf(10, 20), results)
        assertEquals(2, threads.size)
        // runBlocking działa w wątku testu (jak wątek główny) – liczymy na Dispatchers.Default
        threads.forEach { assertTrue(it, it.startsWith("DefaultDispatcher")) }
    }

    @Test
    fun onlyPriceDataTriggersRecalculation() {
        val store = LocalStore(tmp.newFile().also { it.delete() }, CoroutineScope(Dispatchers.IO))
        val product = Product(key = "p1", name = "Masło")
        var before = store.data.value

        store.update { it.copy(recent = listOf(product)) }
        assertTrue("historia nie zmienia cen", samePriceData(before, store.data.value))
        before = store.data.value
        store.update { it.copy(productImages = mapOf("p1" to "a.jpg")) }
        assertTrue("zdjęcie nie zmienia cen", samePriceData(before, store.data.value))

        before = store.data.value
        store.update { it.copy(compare = listOf(CompareItem(product))) }
        assertFalse(samePriceData(before, store.data.value))
        before = store.data.value
        store.update { d ->
            d.copy(userPrices = listOf(UserPrice(id = "u1", productKey = "p1", productName = "Masło", storeId = "lidl", price = 5.99, source = OfferSource.PRICE_TAG, createdAt = today.toString())))
        }
        assertFalse(samePriceData(before, store.data.value))
        before = store.data.value
        store.update { d -> d.copy(settings = d.settings.copy(selectedStores = listOf("lidl"))) }
        assertFalse(samePriceData(before, store.data.value))
    }

    private fun offer(store: String, id: String, name: String, price: Double, regular: Double? = null, category: String? = null, from: Long = -1, to: Long = 5) =
        WebOffer(
            id = WebOffer.key(store, id), storeId = store, name = name, price = price, regularPrice = regular, category = category,
            validFrom = today.plusDays(from).toString(), validTo = today.plusDays(to).toString(),
            promo = if (regular != null) Promo(PromoType.DISCOUNT) else Promo(),
        )

    private fun deal(store: String, id: String, name: String, category: String?, from: Long = -1) = Deal(
        id = "$store:$id", storeId = store, name = name, category = category,
        validFrom = today.plusDays(from).toString(), validTo = today.plusDays(from + 6).toString(),
    )

    private val web = WebOffers(
        mapOf(
            "lidl" to StoreFeed(
                "lidl",
                offers = listOf(
                    offer("lidl", "1", "Jabłka", 2.99, 3.99, "owoce-i-warzywa"),
                    offer("lidl", "2", "Masło", 5.49, 7.99, "sery-nabial-i-jaja", to = 1),
                    offer("lidl", "3", "Chleb", 3.49, category = "piekarnia"),
                    offer("lidl", "4", "Kawa", 19.99, 29.99, "spizarnia", from = 2, to = 8),
                ),
                deals = listOf(deal("lidl", "d1", "Wszystkie jogurty 2+1", "sery-nabial-i-jaja"), deal("lidl", "d2", "Mąki", "spizarnia", from = 3)),
            ),
            "dino" to StoreFeed(
                "dino",
                offers = listOf(offer("dino", "1", "Banany", 4.99, 5.49, "owoce-i-warzywa"), offer("dino", "2", "Ser", 9.99, category = null)),
                deals = listOf(deal("dino", "d1", "Soki 1+1", "napoje")),
            ),
            "stokrotka" to StoreFeed("stokrotka", deals = listOf(deal("stokrotka", "d1", "Herbaty", "napoje"))),
        ),
    )

    @Test
    fun flyerListsAreFilteredAndSortedLikeBefore() {
        val base = FlyerLists.base(web, today, selected = listOf("lidl", "dino"))
        val all = FlyerLists.build(base, FlyerFilters())
        // kategoriami, w kategorii największa obniżka; bez kategorii na końcu
        assertEquals(listOf("Jabłka", "Banany", "Masło", "Chleb", "Ser"), all.today.map { it.name })
        assertEquals(listOf("Kawa"), all.soon.map { it.name })
        assertEquals(mapOf("lidl" to 3, "dino" to 2), all.todayCounts)
        // promocje bez ceny tylko z wybranych sieci (bez Stokrotki)
        assertEquals(listOf("Wszystkie jogurty 2+1", "Soki 1+1"), all.dealsToday.map { it.name })
        assertEquals(listOf("Mąki"), all.dealsSoon.map { it.name })
        assertEquals(
            listOf("owoce-i-warzywa" to 2, "sery-nabial-i-jaja" to 2, "piekarnia" to 1, "napoje" to 1, null to 1),
            all.categories,
        )
        assertEquals(listOf("owoce-i-warzywa", "sery-nabial-i-jaja", "piekarnia", "napoje", null), all.sections.map { it.category })
        assertEquals(listOf("Wszystkie jogurty 2+1"), all.sections[1].deals.map { it.name })

        val lidlDairy = FlyerLists.build(base, FlyerFilters(store = "lidl", category = "sery-nabial-i-jaja"))
        assertEquals(listOf("Masło"), lidlDairy.today.map { it.name })
        assertEquals(listOf("Wszystkie jogurty 2+1"), lidlDairy.dealsToday.map { it.name })
        // liczby przy sieciach i kategorie – bez wybranej kategorii
        assertEquals(mapOf("lidl" to 3, "dino" to 2), lidlDairy.todayCounts)
        assertEquals(listOf("owoce-i-warzywa" to 1, "sery-nabial-i-jaja" to 2, "piekarnia" to 1), lidlDairy.categories)

        assertEquals(listOf("Masło", "Jabłka", "Banany", "Chleb", "Ser"), FlyerLists.build(base, FlyerFilters(sort = OfferSort.DISCOUNT)).today.map { it.name })
        assertEquals(listOf("Masło", "Banany", "Jabłka", "Chleb", "Ser"), FlyerLists.build(base, FlyerFilters(sort = OfferSort.ENDING)).today.map { it.name })
        assertEquals(listOf("Jabłka", "Chleb", "Banany", "Masło", "Ser"), FlyerLists.build(base, FlyerFilters(sort = OfferSort.PRICE)).today.map { it.name })
        assertTrue(FlyerLists.build(base, FlyerFilters(sort = OfferSort.PRICE)).sections.isEmpty())
    }
}
