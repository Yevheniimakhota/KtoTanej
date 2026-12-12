package pl.ktotaniej

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.LidlParser
import pl.ktotaniej.data.FlyerProvider
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.Packaging
import pl.ktotaniej.data.PriceObservation
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffers
import pl.ktotaniej.data.WebOffersStore
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Promocje z lidl.pl (prawdziwe kafelki z 11.12.2026, piątek) i liczenie cen na dany dzień. */
class WebOffersTest {
    @get:Rule val tmp = TemporaryFolder()

    private val friday = LocalDate.of(2026, 12, 11)
    private val page by lazy { javaClass.classLoader!!.getResource("lidl_page.html")!!.readText() }
    private val offers by lazy { LidlParser.parsePage(page, "Test") }
    private fun offer(name: String) = offers.first { it.name == name }

    @Test
    fun parsesAllPricedTiles() {
        // drabina PARKSIDE nie ma ceny – pomijamy
        assertEquals(13, offers.size)
        assertTrue(offers.all { it.id.startsWith("web:lidl:") && it.storeId == "lidl" && it.price > 0 })
        assertTrue(offers.all { it.url!!.startsWith("https://www.lidl.pl/p/") && it.imageUrl != null })
        assertEquals("Test", offers.first().category)
    }

    @Test
    fun oneDayOffer() {
        // „tylko w sklepach stacjonarnych 12.12.” – tylko sobota, choć cena na stronie jest do 13.12
        val o = offer("Ptasie Mleczko®")
        assertEquals("2026-12-12", o.validFrom)
        assertEquals("2026-12-12", o.validTo)
        assertTrue(o.isUpcoming(friday))
        assertFalse(o.isCurrent(LocalDate.of(2026, 12, 13)))
        assertEquals(18.89, o.price, 1e-9)
    }

    @Test
    fun endedPromoKeepsRegularPrice() {
        // promocja w sklepach była do środy 09.12; strona wciąż pokazuje ją do 13.12
        val o = offer("Ryneczek Lidla Buraki czerwone, luzem")
        assertEquals("2026-12-03", o.validFrom)
        assertEquals("2026-12-09", o.validTo)
        assertTrue(o.isEnded(friday))
        assertEquals(1.99, o.price, 1e-9)
        assertEquals(2.49, o.regularPrice!!, 1e-9)
        assertTrue(o.perKg)
        assertEquals("cat:en:beetroot", o.produceKey)
    }

    @Test
    fun lidlPlusDiscount() {
        val o = offer("Borówki amerykańskie")
        assertEquals(PromoType.DISCOUNT, o.promo.type)
        assertTrue(o.promo.loyalty)
        assertEquals(19.99, o.price, 1e-9)
        assertEquals(27.99, o.regularPrice!!, 1e-9)
        assertEquals("2026-12-12", o.validFrom)
        assertEquals("2026-12-13", o.validTo)
        assertFalse(o.perKg)
        assertEquals("400 g", o.packaging)
        assertEquals(0.4 to "kg", o.toProduct().baseAmount)
        assertEquals("Limit: 2 opak. na kupon", o.note)
    }

    @Test
    fun multiBuyConditions() {
        // „* cena za 1 szt. przy zakupie 2 szt.” – cena z kafelka obowiązuje od 2 sztuk
        val kiwi = offer("Kiwi")
        assertEquals(Promo(PromoType.MULTI_BUY, qty = 2, loyalty = true), kiwi.promo)
        assertEquals(0.99, kiwi.price, 1e-9)
        assertEquals(2.49, kiwi.regularPrice!!, 1e-9)

        // „Cena poza promocją: 4,99/szt. Cena za 1 szt. przy zakupie 2 szt.: 2,49/szt.”
        val kaki = offer("Kaki")
        assertEquals(PromoType.MULTI_BUY, kaki.promo.type)
        assertEquals(2, kaki.promo.qty)
        assertEquals(2.49, kaki.price, 1e-9)
        assertEquals(4.99, kaki.regularPrice!!, 1e-9)

        // „przy zakupie 6 opak. lub wielokrotności 6 opak.”
        val milk = offer("PILOS Mleko UHT 3,2%, edycja limitowana")
        assertEquals(Promo(PromoType.MULTI_BUY, qty = 6, loyalty = true, multiples = true), milk.promo)
        assertEquals(1.99, milk.price, 1e-9)
        assertEquals(3.29, milk.regularPrice!!, 1e-9)
        // 7 kartonów: 6 w promocji + 1 po cenie regularnej
        assertEquals(6 * 1.99 + 3.29, PromoMath.total(milk.price, milk.regularPrice, milk.promo, 7).total, 1e-9)
    }

    @Test
    fun loosePricedPer100gUsesKiloPrice() {
        // cena na kafelku 0,79 zł jest za 100 g – porównujemy cenę za kg
        val o = offer("Ryneczek Lidla Polska cebula szalotka, luzem")
        assertTrue(o.perKg)
        assertEquals(7.90, o.price, 1e-9)
        assertEquals(11.90, o.regularPrice!!, 1e-9)
        // szalotka to nie zwykła cebula
        assertNull(o.produceKey)

        val apples = offer("Ryneczek Lidla Polskie jabłka Szampion, luzem")
        assertEquals("cat:en:apples", apples.produceKey)
        assertEquals(2.99, apples.price, 1e-9)
        assertEquals(4.99, apples.regularPrice!!, 1e-9)

        val duck = offer("RZEŹNIK Kaczka – tuszka")
        assertTrue(duck.perKg)
        assertNull(duck.produceKey)
        assertEquals(16.99, duck.regularPrice!!, 1e-9)
    }

    @Test
    fun seasonalAndUpcoming() {
        // produkt sezonowy bez ceny regularnej: od 30.11 do końca publikacji 23.12
        val nuts = offer("Deluxe Migdały prażone")
        assertEquals(PromoType.NONE, nuts.promo.type)
        assertNull(nuts.regularPrice)
        assertEquals("2026-11-30", nuts.validFrom)
        assertEquals("2026-12-23", nuts.validTo)

        val cheese = offer("DESKA SERÓW Ser gran reserva")
        assertEquals("2026-12-30", cheese.validFrom)
        assertTrue(cheese.isUpcoming(friday))

        val pepsi = offer("Pepsi, Pepsi Zero, Mirinda lub 7UP")
        assertEquals("+ kaucja 1,00 zł", pepsi.note)
        assertEquals(2.0, pepsi.toProduct().quantityValue!!, 1e-9)
        assertEquals("l", pepsi.toProduct().quantityUnit)
    }

    @Test
    fun categoryLinksOnlyFood() {
        val links = LidlParser.categoryLinks(page)
        assertEquals(listOf("/h/owoce-i-warzywa/h10071012", "/h/napoje/h10071022"), links.map { it.first })
        assertEquals("owoce-i-warzywa", links.first().second)
    }

    @Test
    fun windowAndUnescape() {
        val d = { s: String -> LocalDate.parse(s) }
        // sklepy 10–13.12
        assertEquals(d("2026-12-10") to d("2026-12-13"), LidlParser.window(d("2026-12-10"), d("2026-12-13"), d("2026-12-08"), d("2026-12-13")))
        // tylko początek w sklepach – do końca publikacji
        assertEquals(d("2026-12-07") to d("2026-12-23"), LidlParser.window(d("2026-12-07"), null, d("2026-12-03"), d("2026-12-23")))
        // stary koniec w sklepach (październik) przy nowej publikacji – promocja w sklepach już była
        assertEquals(null to d("2026-10-21"), LidlParser.window(null, d("2026-10-21"), d("2026-12-03"), d("2026-12-13")))
        assertEquals("Max's \"World\" & <b>", LidlParser.unescape("Max&#39;s &quot;World&quot; &amp; &lt;b&gt;"))
        assertEquals("a'b", LidlParser.unescape("a&#x27;b"))
    }

    @Test
    fun packaging() {
        assertEquals(500.0 to "g", Packaging.parse("2 x 250 g"))
        assertEquals(1020.0 to "g", Packaging.parse("12 x 85 g"))
        assertEquals(150.0 to "g", Packaging.parse("150 g (80 g po odsączeniu)"))
        assertEquals(8.0 to "l", Packaging.parse("Czterosztuk, 4 x 2 L"))
        assertEquals(null, Packaging.parse("1 szt."))
    }

    // ---------- które ceny liczą się danego dnia ----------

    private fun web(vararg o: WebOffer) = WebOffers(
        mapOf("lidl" to pl.ktotaniej.data.StoreFeed("lidl", fetchedAt = 1, offers = o.toList())),
    )

    @Test
    fun tuesdayPromoOnFridayCountsRegularPrice() {
        val tuesday = LocalDate.of(2026, 12, 8)
        val o = WebOffer(
            id = "web:lidl:1", storeId = "lidl", name = "Masło", price = 4.49, regularPrice = 6.99,
            promo = Promo(PromoType.DISCOUNT), validFrom = tuesday.toString(), validTo = tuesday.toString(),
        )
        val obs = web(o).forKey("web:lidl:1").map { it.toObservation("web:lidl:1", tuesday) }
        // we wtorek – cena promocyjna
        val onTuesday = OfferLogic.build(obs, listOf("lidl"), 180, tuesday).byStore["lidl"]!!
        assertEquals(4.49, onTuesday.unitPrice, 1e-9)
        assertEquals(PromoType.DISCOUNT, onTuesday.obs.promo.type)
        // w piątek – zwykła cena, z informacją, że promocja była do wtorku
        val onFriday = OfferLogic.build(obs, listOf("lidl"), 180, friday).byStore["lidl"]!!
        assertEquals(6.99, onFriday.unitPrice, 1e-9)
        assertEquals(PromoType.NONE, onFriday.obs.promo.type)
        assertEquals(tuesday, onFriday.obs.regularOf!!.validTo)
        assertFalse(onFriday.stale)
        // w poniedziałek przed promocją – też zwykła cena, a promocja widoczna jako nadchodząca
        val monday = OfferLogic.build(obs, listOf("lidl"), 180, tuesday.minusDays(1))
        assertEquals(6.99, monday.byStore["lidl"]!!.unitPrice, 1e-9)
        assertEquals(listOf(4.49), monday.upcoming.map { it.price })
    }

    @Test
    fun endedPromoWithoutRegularPriceIsNotCounted() {
        val user = PriceObservation(
            "biedronka", "Biedronka", 3.0, null, Promo(PromoType.DISCOUNT), false, friday.minusDays(5),
            validFrom = friday.minusDays(5), validTo = friday.minusDays(3), source = OfferSource.FLYER,
        )
        val open = PriceObservation("biedronka", "Biedronka", 4.5, null, Promo(), false, friday.minusDays(20), source = OfferSource.OPEN_PRICES)
        val offers = OfferLogic.build(listOf(user, open), listOf("biedronka"), 180, friday)
        // wygasła promocja bez ceny regularnej znika, zostaje zwykła cena z Open Prices
        assertEquals(4.5, offers.byStore["biedronka"]!!.unitPrice, 1e-9)
        assertEquals(2, offers.history.size)
    }

    @Test
    fun produceOfferJoinsCategoryComparison() {
        val apples = offer("Ryneczek Lidla Polskie jabłka Szampion, luzem")
        val w = web(apples)
        val obs = w.forKey("cat:en:apples").map { it.toObservation("cat:en:apples", friday) }
        assertEquals(1, obs.size)
        assertEquals("Ryneczek Lidla Polskie jabłka Szampion, luzem", obs.single().offerName)
        assertNull(w.forKey(apples.id).single().toObservation(apples.id, friday).offerName)
        val best = OfferLogic.build(obs, listOf("lidl"), 180, friday).byStore["lidl"]!!
        assertEquals(2.99, best.unitPrice, 1e-9)
        // po 13.12 – cena regularna 4,99 zł/kg
        assertEquals(4.99, OfferLogic.build(obs, listOf("lidl"), 180, LocalDate.of(2026, 12, 14)).byStore["lidl"]!!.unitPrice, 1e-9)
    }

    // ---------- pamięć podręczna i odświeżanie ----------

    private class FakeProvider(var result: () -> List<WebOffer>) : OfferProvider {
        override val storeId = "lidl"
        var calls = 0
        override suspend fun fetch(): List<WebOffer> {
            calls++
            return result()
        }
    }

    @Test
    fun storeRefreshesDailyAndKeepsOffersOnError() = runBlocking {
        val zone = ZoneId.of("Europe/Warsaw")
        var now = ZonedDateTime.of(2026, 12, 11, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val provider = FakeProvider { listOf(offer("Kiwi")) }
        val file = tmp.newFile("offers.json").also { it.delete() }
        val store = WebOffersStore(file, listOf(provider), clock = { now }, zone = { zone })

        assertEquals(0, store.refresh(force = false))
        assertEquals(1, provider.calls)
        assertEquals(1, store.offers.value.all.size)
        // ta sama godzina – bez pobierania
        now += 60 * 60 * 1000L
        store.refresh(force = false)
        assertEquals(1, provider.calls)
        // następny dzień – pobieramy, ale serwer nie odpowiada: zostają stare oferty i opis błędu
        now = ZonedDateTime.of(2026, 12, 12, 7, 0, 0, 0, zone).toInstant().toEpochMilli()
        provider.result = { throw IOException("HTTP 503") }
        assertEquals(1, store.refresh(force = false))
        assertEquals(2, provider.calls)
        assertEquals(1, store.offers.value.all.size)
        assertEquals("HTTP 503", store.offers.value.feeds["lidl"]!!.error)
        // po błędzie nie ponawiamy przy każdym otwarciu, ale „Odśwież” działa
        now += 5 * 60 * 1000L
        store.refresh(force = false)
        assertEquals(2, provider.calls)
        provider.result = { listOf(offer("Kaki"), offer("Kiwi")) }
        assertEquals(0, store.refresh(force = true))
        assertNull(store.offers.value.feeds["lidl"]!!.error)

        // zapisane na dysku
        val reloaded = WebOffersStore(file, listOf(provider), clock = { now }, zone = { zone })
        assertEquals(2, reloaded.offers.value.all.size)
        assertNotNull(reloaded.offers.value.offer(offer("Kaki").id))
        assertFalse(reloaded.needsRefresh("lidl"))
    }

    @Test
    fun offerFileIsCheckedHourlyFlyerListsDaily() = runBlocking {
        val zone = ZoneId.of("Europe/Warsaw")
        var now = ZonedDateTime.of(2026, 12, 12, 12, 58, 0, 0, zone).toInstant().toEpochMilli()
        // plik ofert jeszcze bez Biedronki – 0 ofert; lista gazetek ze strony sieci osobno
        var biedronka = emptyList<WebOffer>()
        var feedCalls = 0
        var flyerCalls = 0
        val feed = object : OfferProvider {
            override val storeId = "biedronka"
            override val maxAgeMs = 60 * 60 * 1000L
            override suspend fun fetch(): List<WebOffer> {
                feedCalls++
                return biedronka
            }
        }
        val flyers = object : FlyerProvider {
            override val storeId = "biedronka"
            override suspend fun fetchFlyers(previous: List<StoreFlyer>): List<StoreFlyer> {
                flyerCalls++
                return listOf(StoreFlyer("biedronka:1", "biedronka", "Gazetka", "https://example.com/g"))
            }
        }
        val store = WebOffersStore(
            tmp.newFile("offers-hourly.json").also { it.delete() }, listOf(feed), clock = { now }, zone = { zone },
            flyerProviders = listOf(flyers),
        )
        store.refresh(force = false)
        assertEquals(1 to 1, feedCalls to flyerCalls)
        // bez ofert – ponownie po pół godzinie (a nie po 6 godzinach); lista gazetek zostaje
        now += 20 * 60 * 1000L
        store.refresh(force = false)
        assertEquals(1, feedCalls)
        now += 15 * 60 * 1000L
        biedronka = listOf(offer("Kiwi").copy(id = "web:biedronka:1", storeId = "biedronka"))
        store.refresh(force = false)
        assertEquals(2 to 1, feedCalls to flyerCalls)
        assertEquals(1, store.offers.value.feeds["biedronka"]!!.offers.size)
        assertEquals(1, store.offers.value.feeds["biedronka"]!!.flyers.size)
        // plik ofert – co godzinę
        now += 30 * 60 * 1000L
        store.refresh(force = false)
        assertEquals(2, feedCalls)
        now += 40 * 60 * 1000L
        store.refresh(force = false)
        assertEquals(3 to 1, feedCalls to flyerCalls)
        // lista gazetek – po 6 godzinach albo przy „Odśwież”
        assertEquals(0, store.refresh(force = true))
        assertEquals(4 to 2, feedCalls to flyerCalls)
    }
}
