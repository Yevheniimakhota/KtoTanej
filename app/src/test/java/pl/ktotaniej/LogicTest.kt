package pl.ktotaniej

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.Ean
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.PriceObservation
import pl.ktotaniej.data.Produce
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Stores
import pl.ktotaniej.util.Images
import pl.ktotaniej.util.PixelRect
import java.time.LocalDate

class LogicTest {
    private val today = LocalDate.of(2026, 12, 11)

    private fun obs(store: String, price: Double, daysAgo: Long = 1, promo: Promo = Promo(), validTo: LocalDate? = null, regular: Double? = null) =
        PriceObservation(store, store, price, regular, promo, false, today.minusDays(daysAgo), validTo = validTo, source = OfferSource.OPEN_PRICES)

    @Test
    fun promoMath() {
        assertEquals(10.0 * 2 / 3, PromoMath.bestUnitPrice(10.0, Promo(PromoType.BUY_GET, qty = 2, free = 1)), 1e-9)
        assertEquals(7.5, PromoMath.bestUnitPrice(10.0, Promo(PromoType.NTH_DISCOUNT, qty = 2, percent = 50)), 1e-9)
        // 2+1: za 3 płacisz 2, za 4 płacisz 3
        assertEquals(20.0, PromoMath.total(10.0, null, Promo(PromoType.BUY_GET, qty = 2, free = 1), 3).total, 1e-9)
        assertEquals(30.0, PromoMath.total(10.0, null, Promo(PromoType.BUY_GET, qty = 2, free = 1), 4).total, 1e-9)
        // przy zakupie 2 szt. – jedna sztuka po cenie regularnej
        val multi = Promo(PromoType.MULTI_BUY, qty = 2)
        assertEquals(6.49, PromoMath.total(4.99, 6.49, multi, 1).total, 1e-9)
        assertEquals(9.98, PromoMath.total(4.99, 6.49, multi, 2).total, 1e-9)
        assertTrue(PromoMath.total(4.99, null, multi, 1).approximate)
        // druga -50%: 2 szt. = 1,5 ceny
        assertEquals(15.0, PromoMath.total(10.0, null, Promo(PromoType.NTH_DISCOUNT, qty = 2, percent = 50), 2).total, 1e-9)
    }

    @Test
    fun cheapestIgnoresStaleAndExpired() {
        val offers = OfferLogic.build(
            listOf(
                obs("lidl", 4.99),
                obs("biedronka", 3.99, daysAgo = 400), // stara
                obs("kaufland", 2.99, validTo = today.minusDays(1)), // wygasła promocja
                obs("kaufland", 5.49),
            ),
            listOf("biedronka", "lidl", "kaufland"),
            maxAgeDays = 180,
            today = today,
        )
        assertEquals("lidl", offers.cheapestStoreId)
        assertTrue(offers.byStore.getValue("biedronka").stale)
        assertEquals(5.49, offers.byStore.getValue("kaufland").obs.price, 1e-9)
        assertEquals(5.49, offers.maxFresh!!, 1e-9)
    }

    @Test
    fun currentFlyerPromoWinsAndBorrowsRegularPrice() {
        val offers = OfferLogic.build(
            listOf(
                obs("lidl", 6.49, daysAgo = 3),
                obs("lidl", 4.99, daysAgo = 5, promo = Promo(PromoType.MULTI_BUY, qty = 2), validTo = today.plusDays(2)),
            ),
            listOf("lidl"), 180, today,
        )
        val o = offers.byStore.getValue("lidl")
        assertEquals(4.99, o.obs.price, 1e-9)
        assertEquals(6.49, o.obs.regularPrice!!, 1e-9)
    }

    @Test
    fun basketTotals() {
        val a = Product("1", "A")
        val b = Product("2", "B")
        val offers = mapOf(
            "1" to OfferLogic.build(listOf(obs("lidl", 2.0), obs("biedronka", 3.0)), listOf("lidl", "biedronka"), 180, today),
            "2" to OfferLogic.build(listOf(obs("biedronka", 5.0)), listOf("lidl", "biedronka"), 180, today),
        )
        val r = OfferLogic.basket(listOf(CompareItem(a, 2), CompareItem(b, 1)), offers, listOf("lidl", "biedronka"))
        assertEquals(11.0, r.storeTotals.getValue("biedronka"), 1e-9)
        assertEquals(2, r.storeCovered.getValue("biedronka"))
        assertEquals("biedronka", r.bestStoreId) // jedyny z kompletem
        assertEquals(9.0, r.splitTotal, 1e-9) // A w Lidlu (4) + B w Biedronce (5)
        assertEquals(setOf("lidl"), r.rowCheapest["1"])
        assertEquals(mapOf("1" to "lidl", "2" to "biedronka"), r.splitPlan)
        assertEquals(2.0, r.splitSaving!!, 1e-9) // 11 zł w Biedronce, 9 zł w dwóch sieciach
    }

    @Test
    fun storeMatching() {
        assertEquals("carrefour", Stores.match("Carrefour Market")?.id)
        assertEquals("stokrotka", Stores.match("Stokrotka Market")?.id)
        assertNull(Stores.match("Żabka")) // Żabki nie porównujemy
        assertEquals("leclerc", Stores.match("E.Leclerc Warszawa")?.id)
        assertEquals("spar", Stores.match("Eurospar")?.id)
        assertNull(Stores.match("Kasparek"))
        assertEquals("auchan", Stores.matchDomain("https://zakupy.auchan.pl/")?.id)
    }

    @Test
    fun ean() {
        assertTrue(Ean.isValid("5900512300108"))
        assertTrue(Ean.isValid("20857998"))
        assertFalse(Ean.isValid("5900512300109"))
        assertEquals("0012345678905", Ean.normalize("012345678905"))
    }

    @Test
    fun produceSearch() {
        assertEquals("cat:en:bananas", Produce.search("banany").single().key)
        assertEquals("cat:en:apples", Produce.search("яблоки").single().key)
        assertEquals("cat:en:potatoes", Produce.search("ziemn").single().key)
        assertTrue(Produce.search("masło").isEmpty())
    }

    @Test
    fun productUnitAmount() {
        assertEquals(0.2 to "kg", Product("1", "x", quantityValue = 200.0, quantityUnit = "g").baseAmount)
        assertEquals(1.5 to "l", Product("1", "x", quantityValue = 1500.0, quantityUnit = "ml").baseAmount)
        assertEquals("name:maslo extra laciate", Product.customKey("  Masło  Extra ŁACIATE "))
    }

    @Test
    fun cropRectFromSelection() {
        // zaznaczenie od prawego dolnego do lewego górnego rogu
        assertEquals(PixelRect(100, 50, 300, 250), Images.cropRect(400, 500, 0.75f, 0.5f, 0.25f, 0.1f))
        // wychodzi poza obraz – przycinamy do krawędzi
        assertEquals(PixelRect(0, 0, 400, 500), Images.cropRect(400, 500, -0.2f, -1f, 1.5f, 2f))
        // przypadkowe dotknięcie – za mało, by było zdjęciem
        assertNull(Images.cropRect(400, 500, 0.5f, 0.5f, 0.51f, 0.9f))
    }

    @Test
    fun produceEmoji() {
        assertEquals("🍌", Produce.byKey("cat:en:bananas")?.emoji)
        assertEquals("🥔", Produce.byKey("cat:en:potatoes")?.emoji)
        assertTrue(Produce.items.count { it.emoji != null } >= 30)
    }
}
