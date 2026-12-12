package pl.ktotaniej

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.SameProduct
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffersStore
import java.time.LocalDate

/**
 * Ten sam produkt w kilku sieciach (oferty z gazetek z 12.12.2026): woda Żywiec Zdrój 1,75 l w Biedronce,
 * 1,5 l w Dino i 5 l w Kauflandzie – jedna karta, porównanie ceną za litr.
 */
class SameProductTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 12)
    private val all = listOf("biedronka", "lidl", "kaufland", "auchan", "carrefour", "dino", "aldi", "stokrotka")

    private fun offer(
        store: String, id: String, name: String, price: Double, packaging: String?,
        promo: Promo = Promo(), regular: Double? = null,
    ) = WebOffer(
        id = WebOffer.key(store, id), storeId = store, name = name, packaging = packaging, price = price,
        regularPrice = regular, promo = promo, validFrom = "2026-12-07", validTo = "2026-12-13",
    )

    private val biedronka = offer(
        "biedronka", "76-2", "Woda źródlana Żywiec Zdrój, 1,75 l", 1.99, "1,75 l",
        Promo(PromoType.MULTI_BUY, qty = 12), regular = 3.35,
    )
    private val dinoStill = offer(
        "dino", "1", "Woda niegaz. źródlana Żywiec Zdrój 1,5l", 1.89, "1,5 l", Promo(PromoType.MULTI_BUY, qty = 12), 2.89,
    )
    private val dinoSparkling = offer(
        "dino", "2", "Woda gaz. źródlana Żywiec Zdrój 1,5l", 1.89, "1,5 l", Promo(PromoType.MULTI_BUY, qty = 12), 2.89,
    )
    private val kaufland5l = offer("kaufland", "55-3", "Woda źródlana Żywiec Zdrój niegazowana", 5.79, "5 l", regular = 8.85)
    private val juice = offer("biedronka", "70-1", "Napój niegazowany jabłkowy Żywiec Zdrój, 1,2 l", 3.89, "1,2 l")
    private val noVolume = offer("carrefour", "9-5", "Woda źródlana Żywiec Zdrój", 1.89, null)

    private fun repo(vararg offers: WebOffer): Repository = runBlocking {
        val providers = offers.groupBy { it.storeId }.map { (store, list) ->
            object : OfferProvider {
                override val storeId = store
                override suspend fun fetch() = list
            }
        }
        val web = WebOffersStore(tmp.newFile().also { it.delete() }, providers)
        web.refresh(force = true)
        val local = LocalStore(tmp.newFile("data.json").also { it.delete() }, CoroutineScope(Dispatchers.IO))
        local.update { it.copy(settings = it.settings.copy(selectedStores = all)) }
        Repository(OpenPricesApi(OkHttpClient()), local, web)
    }

    @Test
    fun sameWordsWithoutSizeAndVariantMakeOneProduct() {
        val water = SameProduct.signature(biedronka.name)
        assertEquals(water, SameProduct.signature(dinoStill.name))
        assertEquals(water, SameProduct.signature(dinoSparkling.name))
        assertEquals(water, SameProduct.signature(kaufland5l.name))
        assertNotEquals(water, SameProduct.signature(juice.name))
        // za mało słów, żeby uznać oferty różnych sieci za ten sam produkt
        assertNull(SameProduct.signature("Masło"))
        assertNull(SameProduct.signature("Filet z kurczaka"))
    }

    @Test
    fun differentBottlesAreComparedPerLitre() {
        val r = repo(biedronka, dinoStill, dinoSparkling, kaufland5l, juice, noVolume)
        val d = r.data.value
        val offers = r.offers(biedronka.id, d, r.web.value, today)
        assertEquals("l", offers.unit)
        assertEquals(setOf("biedronka", "dino", "kaufland"), offers.byStore.keys)
        // 5,79 zł / 5 l = 1,16 zł/l; Biedronka 1,99 / 1,75 = 1,14 zł/l; Dino 1,89 / 1,5 = 1,26 zł/l
        assertEquals(1.99 / 1.75, offers.byStore.getValue("biedronka").perUnit!!, 1e-6)
        assertEquals(1.26, offers.byStore.getValue("dino").perUnit!!, 1e-6)
        assertEquals(5.79 / 5, offers.byStore.getValue("kaufland").perUnit!!, 1e-6)
        assertEquals("biedronka", offers.cheapestStoreId) // na sztuce tańsze jest Dino, na litrze – Biedronka
        assertEquals(1.26 - 1.99 / 1.75, offers.saving!!, 1e-6)
        // przy ofercie innej sieci widać, jakie to opakowanie
        assertEquals(
            "Woda źródlana Żywiec Zdrój niegazowana, 5 l",
            offers.byStore.getValue("kaufland").obs.offerName,
        )
        // Dino z karty Dino też widzi Biedronkę
        assertEquals("biedronka", r.offers(dinoStill.id, d, r.web.value, today).cheapestStoreId)
    }

    @Test
    fun withoutVolumeNothingIsMerged() {
        val r = repo(biedronka, dinoStill, noVolume)
        val d = r.data.value
        // Carrefour bez gramatury – osobna karta, nie wiadomo, czy to 1,5 l czy 6 x 1,5 l
        val carrefour = r.offers(noVolume.id, d, r.web.value, today)
        assertEquals(setOf("carrefour"), carrefour.byStore.keys)
        assertNull(carrefour.unit)
        assertTrue("carrefour" !in r.offers(biedronka.id, d, r.web.value, today).byStore.keys)
    }

    @Test
    fun sameBottleIsComparedPerItem() {
        val other = offer("kaufland", "5-1", "Woda źródlana Żywiec Zdrój gazowana", 1.79, "1,5 l")
        val r = repo(dinoStill, other)
        val offers = r.offers(dinoStill.id, r.data.value, r.web.value, today)
        assertNull(offers.unit)
        assertEquals("kaufland", offers.cheapestStoreId)
    }

    @Test
    fun searchShowsOneCardForTheSameProduct() = runBlocking {
        val r = repo(biedronka, dinoStill, dinoSparkling, kaufland5l, juice, noVolume)
        val names = r.search("woda żywiec zdrój", onlyWithPrices = true, page = 1).products.map { it.name }
        assertEquals(1, names.count { SameProduct.signature(it) == SameProduct.signature(biedronka.name) && it != noVolume.name })
        assertTrue(noVolume.name in names) // bez gramatury – osobno
    }

    @Test
    fun basketCountsTheSameAmountOfWater() {
        val r = repo(biedronka, dinoStill)
        val d = r.data.value
        val item = CompareItem(biedronka.toProduct(), qty = 12)
        val offers = mapOf(biedronka.id to r.offers(biedronka.id, d, r.web.value, today))
        val basket = OfferLogic.basket(listOf(item), offers, all)
        val dino = basket.cells.getValue(biedronka.id).getValue("dino")
        // 12 butelek po 1,75 l = 21 l; w Dino 21 l to 14 butelek po 1,89 zł
        assertEquals(12 * 1.89 * 1.75 / 1.5, dino.total, 1e-6)
        assertTrue(dino.approximate)
        assertEquals("biedronka", basket.rowCheapest[biedronka.id])
    }
}
