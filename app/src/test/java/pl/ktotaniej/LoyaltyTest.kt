package pl.ktotaniej

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ktotaniej.data.AppData
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.Loyalty
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.PriceObservation
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.StoreFeed
import pl.ktotaniej.data.WebOffer
import java.time.LocalDate

/** Karty i aplikacje sieci (5.1) i stały limit wieku cen – 30 dni (5.2). */
class LoyaltyTest {
    private val today = LocalDate.of(2026, 12, 11)
    private val card = Promo(PromoType.DISCOUNT, loyalty = true)

    private fun obs(
        store: String,
        price: Double,
        promo: Promo = Promo(),
        regular: Double? = null,
        nonLoyalty: Double? = null,
        date: LocalDate = today.minusDays(1),
        validFrom: LocalDate? = today.minusDays(1),
        validTo: LocalDate? = today.plusDays(2),
        source: OfferSource = OfferSource.STORE_SITE,
    ) = PriceObservation(
        store, store, price, regular, promo, false, date,
        validFrom = validFrom, validTo = validTo, source = source, nonLoyaltyPrice = nonLoyalty,
    )

    // ---------- 5.1 karty i aplikacje ----------

    @Test
    fun withoutCardThePriceWithoutCardIsUsed() {
        // Carrefour: „cena z apką 7,69 zł, najniższa z 30 dni 10,99 zł, bez apki/Kart 8,99 zł”
        val o = obs("carrefour", 7.69, card.copy(percent = 30), regular = 10.99, nonLoyalty = 8.99)
        val a = Loyalty.adjust(o, setOf("lidl"))
        assertEquals(8.99, a.price, 1e-9)
        assertEquals(10.99, a.regularPrice!!, 1e-9)
        assertEquals(Promo(PromoType.DISCOUNT, percent = 18), a.promo) // obniżka bez karty – mniejsza
        assertSame(o, a.loyaltyOf)
        assertFalse(a.loyaltyOnly)
        // „bez nich 15,95 zł” = cena regularna – zwykła cena, bez promocji
        val schab = Loyalty.adjust(obs("carrefour", 9.99, card, regular = 15.95, nonLoyalty = 15.95), emptySet())
        assertEquals(15.95, schab.price, 1e-9)
        assertNull(schab.regularPrice)
        assertEquals(Promo(), schab.promo)
    }

    @Test
    fun withoutCardPriceTheRegularPriceIsUsed() {
        val a = Loyalty.adjust(obs("biedronka", 3.99, card, regular = 5.99), setOf("lidl"))
        assertEquals(5.99, a.price, 1e-9)
        assertNull(a.regularPrice)
        assertEquals(Promo(), a.promo)
        assertNotNull(a.loyaltyOf)
        // „od 2 szt. z aplikacją” z ceną bez aplikacji – nadal od 2 szt., tylko bez karty
        val multi = Promo(PromoType.MULTI_BUY, qty = 2, loyalty = true)
        val m = Loyalty.adjust(obs("stokrotka", 6.99, multi, regular = 9.39, nonLoyalty = 7.99), emptySet())
        assertEquals(7.99, m.price, 1e-9)
        assertEquals(Promo(PromoType.MULTI_BUY, qty = 2), m.promo)
        assertEquals(9.39, m.regularPrice!!, 1e-9)
    }

    @Test
    fun ownedProgramOrNotAskedKeepsTheCardPrice() {
        val o = obs("biedronka", 3.99, card, regular = 5.99)
        assertSame(o, Loyalty.adjust(o, setOf("biedronka")))
        assertSame(o, Loyalty.adjust(o, null)) // jeszcze nie pytaliśmy – jak dotąd
        val plain = obs("lidl", 4.49)
        assertSame(plain, Loyalty.adjust(plain, emptySet()))
    }

    @Test
    fun cardPriceOfOtherChainDoesNotWin() {
        val list = listOf(obs("biedronka", 3.99, card, regular = 5.99), obs("lidl", 4.49))
        val stores = listOf("biedronka", "lidl")
        assertEquals("biedronka", OfferLogic.build(list, stores, today).cheapestStoreId)
        assertEquals("biedronka", OfferLogic.build(list, stores, today, setOf("biedronka")).cheapestStoreId)
        val noCard = OfferLogic.build(list, stores, today, setOf("lidl"))
        assertEquals("lidl", noCard.cheapestStoreId)
        assertEquals(5.99, noCard.byStore.getValue("biedronka").obs.price, 1e-9)
    }

    @Test
    fun cardOnlyPriceIsShownButNeverCheapestNorCounted() {
        val list = listOf(obs("biedronka", 3.99, card), obs("lidl", 4.49))
        val stores = listOf("biedronka", "lidl")
        val offers = OfferLogic.build(list, stores, today, emptySet())
        val biedronka = offers.byStore.getValue("biedronka")
        assertTrue(biedronka.loyaltyOnly)
        assertFalse(biedronka.comparable)
        assertEquals(3.99, biedronka.obs.price, 1e-9)
        assertEquals("lidl", offers.cheapestStoreId)
        assertEquals(4.49, offers.maxFresh!!, 1e-9)
        // koszyk: komórka widoczna („tylko z kartą”), ale poza sumą
        val basket = OfferLogic.basket(listOf(CompareItem(Product("p", "Masło"))), mapOf("p" to offers), stores)
        val cell = basket.cells.getValue("p").getValue("biedronka")
        assertTrue(cell.loyaltyOnly)
        assertFalse(cell.counted)
        assertEquals(setOf("lidl"), basket.rowCheapest["p"])
        assertEquals(0.0, basket.storeTotals.getValue("biedronka"), 1e-9)
        // jedyna cena w sieci – nikt nie jest najtańszy
        assertNull(OfferLogic.build(listOf(obs("biedronka", 3.99, card)), stores, today, emptySet()).cheapestStoreId)
    }

    @Test
    fun otherPriceOfTheSameChainBeatsCardOnlyPrice() {
        val user = obs("biedronka", 4.79, validFrom = null, validTo = null, source = OfferSource.PRICE_TAG)
        val offers = OfferLogic.build(listOf(obs("biedronka", 3.99, card), user), listOf("biedronka"), today, emptySet())
        val best = offers.byStore.getValue("biedronka")
        assertEquals(4.79, best.obs.price, 1e-9)
        assertTrue(best.comparable)
        assertEquals("biedronka", offers.cheapestStoreId)
    }

    @Test
    fun programsOnlyForChainsWithCardPricesInTheFeed() {
        val offers = listOf(
            WebOffer("web:lidl:1", "lidl", "Masło", price = 4.99, promo = card),
            WebOffer("web:dino:1", "dino", "Masło", price = 5.49),
            WebOffer("web:carrefour:1", "carrefour", "Masło", price = 5.49, promo = card),
        )
        assertEquals(listOf("lidl", "carrefour"), Loyalty.available(offers).map { it.storeId })
        assertEquals("Lidl Plus", Loyalty.program("lidl")!!.name)
    }

    @Test
    fun feedFieldAndOldSettingsAreReadWithDefaults() {
        val json = Json { ignoreUnknownKeys = true }
        val feed = """{"storeId":"stokrotka","offers":[{"id":"web:stokrotka:1","storeId":"stokrotka","name":"Schab",
            "price":19.9,"regularPrice":36.9,"nonLoyaltyPrice":29.9,"promo":{"type":"DISCOUNT","loyalty":true}}]}"""
        val offer = json.decodeFromString(StoreFeed.serializer(), feed).offers.single()
        assertEquals(29.9, offer.nonLoyaltyPrice!!, 1e-9)
        assertEquals(29.9, offer.toObservation(offer.id, today).nonLoyaltyPrice!!, 1e-9)
        // stare ustawienia (z „maxAgeDays”) – bez kart: nie pytaliśmy
        val old = json.decodeFromString(AppData.serializer(), """{"settings":{"selectedStores":["lidl"],"maxAgeDays":180}}""")
        assertNull(old.settings.loyaltyPrograms)
        assertFalse(old.settings.loyaltyAsked)
    }

    // ---------- 5.2 stały limit wieku cen: 30 dni ----------

    @Test
    fun regularPriceFromEndedPromoIsUsedForThirtyDaysAndIsApproximate() {
        val promo = { ended: LocalDate ->
            obs("lidl", 4.49, Promo(PromoType.DISCOUNT), regular = 6.99, date = ended, validFrom = ended, validTo = ended)
        }
        val day30 = OfferLogic.build(listOf(promo(today.minusDays(30))), listOf("lidl"), today).byStore.getValue("lidl")
        assertEquals(6.99, day30.obs.price, 1e-9)
        assertTrue(day30.approximate) // „~6,99 zł” – cena sprzed promocji
        assertTrue(day30.comparable)
        assertNull(OfferLogic.build(listOf(promo(today.minusDays(31))), listOf("lidl"), today).byStore["lidl"])
        // trwająca promocja – cena dokładna
        assertFalse(OfferLogic.build(listOf(obs("lidl", 4.49)), listOf("lidl"), today).byStore.getValue("lidl").approximate)
        // koszyk: cena przybliżona
        val offers = OfferLogic.build(listOf(promo(today.minusDays(3))), listOf("lidl"), today)
        val cell = OfferLogic.basket(listOf(CompareItem(Product("p", "Masło"))), mapOf("p" to offers), listOf("lidl"))
            .cells.getValue("p").getValue("lidl")
        assertTrue(cell.approximate)
        assertTrue(cell.counted)
    }

    @Test
    fun pricesWithoutDatesOlderThanThirtyDaysAreStale() {
        val open = { days: Long ->
            obs("biedronka", 4.5, date = today.minusDays(days), validFrom = null, validTo = null, source = OfferSource.OPEN_PRICES)
        }
        assertFalse(OfferLogic.build(listOf(open(30)), listOf("biedronka"), today).byStore.getValue("biedronka").stale)
        val old = OfferLogic.build(listOf(open(31), obs("lidl", 4.99)), listOf("biedronka", "lidl"), today)
        assertTrue(old.byStore.getValue("biedronka").stale)
        assertEquals("lidl", old.cheapestStoreId)
        assertEquals(30L, OfferLogic.MAX_AGE_DAYS)
    }
}
