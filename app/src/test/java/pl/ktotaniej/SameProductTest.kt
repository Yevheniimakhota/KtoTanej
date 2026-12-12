package pl.ktotaniej

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import pl.ktotaniej.data.Packaging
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
        // czym różnią się oferty innych sieci: wariant z nazwy i inne opakowanie
        val kaufland = offers.byStore.getValue("kaufland").obs
        assertEquals("niegazowana", kaufland.variant)
        assertEquals("5 l", kaufland.otherPack)
        val dino = offers.byStore.getValue("dino").obs
        assertTrue(dino.variant in setOf("niegaz.", "gaz."))
        assertEquals("1,5 l", dino.otherPack)
        assertNull(offers.byStore.getValue("biedronka").obs.variant)
    }

    @Test
    fun sixPackPricedPerBottleIsComparedPerLitre() {
        // Carrefour: „6-pak (6 × 1,5 l)”, 1,89 zł za butelkę przy zakupie 6-paku
        val carrefour = offer(
            "carrefour", "9-4", "Woda źródlana Żywiec Zdrój", 1.89, "1,5 l", Promo(PromoType.MULTI_BUY, qty = 6), 2.58,
        )
        // Auchan: cena całej zgrzewki 6 x 1,5 l
        val auchan = offer("auchan", "3-1", "Woda źródlana Żywiec Zdrój", 12.98, "6 x 1,5 l")
        // Biedronka: „6x330 ml” z ceną za puszkę przy zakupie 6 – jedna puszka, nie cała zgrzewka
        val cans = offer("biedronka", "81-1", "Napój gazowany Cola, 6x330 ml", 2.99, "6 x 330 ml", Promo(PromoType.MULTI_BUY, qty = 6))
        assertEquals(1.5 to "l", carrefour.amount)
        assertEquals(9.0, auchan.amount!!.first, 1e-9)
        assertEquals(0.33, cans.amount!!.first, 1e-9)
        assertEquals(0.33, cans.toProduct().baseAmount!!.first, 1e-9)

        val r = repo(biedronka, carrefour, auchan)
        val offers = r.offers(biedronka.id, r.data.value, r.web.value, today)
        assertEquals("l", offers.unit)
        assertEquals(setOf("biedronka", "carrefour", "auchan"), offers.byStore.keys)
        assertEquals(1.26, offers.byStore.getValue("carrefour").perUnit!!, 1e-6)
        assertEquals(12.98 / 9, offers.byStore.getValue("auchan").perUnit!!, 1e-6)
        assertEquals("6 x 1,5 l", offers.byStore.getValue("auchan").obs.otherPack)
        assertEquals("biedronka", offers.cheapestStoreId)
    }

    @Test
    fun packagingRangesAreUnknown() {
        assertNull(Packaging.base("400-450 g"))
        assertNull(Packaging.base("600 - 800 g"))
        assertNull(Packaging.base("150-40 ml"))
        assertNull(Packaging.base("Groszek konserwowy Bonduelle 400/240g"))
        assertEquals(1.48, Packaging.base("1,485/1,48 l")!!.first, 1e-9) // dwa zapisy tej samej butelki
        assertEquals(1.0 to "kg", Packaging.base("2 x 500 g"))
        assertEquals(1.5 to "l", Packaging.base("6 x 1,5 l", eachOf = 6))
        assertEquals(9.0 to "l", Packaging.base("6 x 1,5 l", eachOf = 2))
    }

    @Test
    fun shortBrandsAndCodesInNames() {
        // „MK Café” i „Cafe d’Or” to różne kawy
        assertNotEquals(
            SameProduct.signature("Kawa mielona MK Café Premium"),
            SameProduct.signature("Kawa mielona Cafe d’Or Premium, 500 g"),
        )
        assertEquals(SameProduct.signature("Żel pod prysznic Fa"), SameProduct.signature("Żel pod prysznic Fa, 400 ml"))
        assertNotEquals(SameProduct.signature("Żel pod prysznic Fa"), SameProduct.signature("Żel pod prysznic Palmolive"))
        // kod Dino i gramatura w nazwie nie zmieniają produktu
        assertEquals(
            SameProduct.signature("Uszka z kapustą i grzybami Virtu"),
            SameProduct.signature("Uszka z kapustą i grzybami Virtu 500g BN26"),
        )
        assertEquals(SameProduct.signature("Pasta do zębów Lacalut"), SameProduct.signature("PASTA DO ZĘBÓW LACALUT 75ml"))
    }

    @Test
    fun variantNamesWhatDiffers() {
        assertEquals("gaz.", SameProduct.variant("Woda niegaz. źródlana Żywiec Zdrój 1,5l", "Woda gaz. źródlana Żywiec Zdrój 1,5l"))
        assertEquals("3,2%", SameProduct.variant("Mleko UHT 2% Wypasione 1l", "Mleko UHT Wypasione 3,2%, 1 l"))
        assertEquals("5-jajeczny", SameProduct.variant("Makaron jajeczny Czaniecki", "Makaron 5-jajeczny Czaniecki, 250 g"))
        assertNull(SameProduct.variant("Woda źródlana Żywiec Zdrój, 1,75 l", "Woda źródlana Żywiec Zdrój 1,5l"))
        assertNull(SameProduct.variant("Serek homogenizowany Piątnica", "Serek homogenizowany Piątnica, 150 g różne rodzaje"))
        assertNull(SameProduct.variant("Uszka z kapustą i grzybami Virtu", "Uszka z kapustą i grzybami Virtu 500g BN26"))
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
        // inne opakowanie (1,5 l w Dino zamiast 1,75 l) – widać jego cenę, ale nie wchodzi do sumy
        val basket = OfferLogic.basket(listOf(item), offers, all)
        val dino = basket.cells.getValue(biedronka.id).getValue("dino")
        assertFalse(dino.counted)
        assertEquals(1.5 to "l", dino.otherPack)
        assertEquals(1.89, dino.packPrice!!, 1e-9)
        assertEquals(0, basket.storeCovered.getValue("dino"))
        assertEquals(setOf("biedronka"), basket.rowCheapest[biedronka.id])
        // po zgodzie na zamianę: 12 butelek po 1,75 l = 21 l; w Dino 21 l to 14 butelek po 1,89 zł
        val swapped = OfferLogic.basket(listOf(item), offers, all, otherPacks = true)
        val dino2 = swapped.cells.getValue(biedronka.id).getValue("dino")
        assertEquals(12 * 1.89 * 1.75 / 1.5, dino2.total, 1e-6)
        assertTrue(dino2.approximate && dino2.counted)
    }
}
