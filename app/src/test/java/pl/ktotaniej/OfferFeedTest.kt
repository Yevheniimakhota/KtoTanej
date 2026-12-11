package pl.ktotaniej

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.BiedronkaFlyers
import pl.ktotaniej.data.FeedFlyerProvider
import pl.ktotaniej.data.FeedOfferProvider
import pl.ktotaniej.data.OfferFeedClient
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.Produce
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.data.WebOffersStore
import java.io.IOException
import java.time.LocalDate

/** Plik ofert zbieranych z gazetek Dino, Aldi i Stokrotki (fragment prawdziwego pliku z 11.12.2026). */
class OfferFeedTest {
    @get:Rule val tmp = TemporaryFolder()

    private val text by lazy { javaClass.classLoader!!.getResource("offer_feed.json")!!.readText() }
    private var downloads = 0
    private val feed by lazy { OfferFeedClient(load = { downloads++; text }) }
    private val friday = LocalDate.of(2026, 12, 11)

    private fun store(): WebOffersStore = WebOffersStore(
        tmp.newFile("offers.json").also { it.delete() },
        providers = listOf(FeedOfferProvider("dino", feed), FeedOfferProvider("aldi", feed), FeedOfferProvider("stokrotka", feed)),
        flyerProviders = listOf(FeedFlyerProvider("dino", feed), FeedFlyerProvider("stokrotka", feed)),
    )

    @Test
    fun oneDownloadForAllStores() = runBlocking {
        val s = store()
        assertEquals(0, s.refresh(force = true))
        assertEquals(1, downloads)
        val web = s.offers.value
        assertEquals(3, web.feeds["dino"]!!.offers.size)
        assertEquals(4, web.feeds["aldi"]!!.offers.size)
        assertEquals(4, web.feeds["stokrotka"]!!.offers.size)
        assertEquals(listOf("Weekendowe okazje", "Gazetka 50 / 2026"), web.feeds["dino"]!!.flyers.map { it.title })
    }

    @Test
    fun dinoOfferIsFoundByBarcode() = runBlocking {
        val s = store()
        s.refresh(force = true)
        val web = s.offers.value
        val oshee = web.forKey("5901783950320").single()
        assertEquals("Woda niegaz. witamin wit+min 20% soku Oshee 0,555l", oshee.name)
        // karta produktu to kod EAN – obok ceny Dino pokażą się ceny innych sklepów z gazetek
        assertEquals("5901783950320", oshee.toProduct().key)
        assertEquals("5901783950320", oshee.productKey)
        assertNotNull(web.offerForEan("5901783950320"))

        val obs = oshee.toObservation("5901783950320", friday)
        assertNull(obs.offerName) // ten sam produkt – bez dodatkowej nazwy
        assertEquals(2.89, obs.price, 0.001)
        assertEquals(3.79, obs.regularPrice!!, 0.001)
        assertEquals(PromoType.MULTI_BUY, obs.promo.type)
        assertEquals(3, obs.promo.qty)

        // „2+1”: cena regularna 6,99, za sztukę przy 3 szt. wychodzi 4,66 jak w gazetce
        val masc = web.forKey("5903240806607").single()
        assertEquals(4.66, PromoMath.bestUnitPrice(masc.price, masc.promo), 0.005)
    }

    @Test
    fun pricesCountOnlyOnFlyerDays() = runBlocking {
        val s = store()
        s.refresh(force = true)
        val web = s.offers.value
        val butter = web.forKey("5900512300108").map { it.toObservation("5900512300108", friday) }
        // weekendowa promocja 11–13.12; w poniedziałek 14.12 liczy się cena regularna 5,99
        val monday = OfferLogic.current(butter, LocalDate.of(2026, 12, 14))
        assertEquals(5.99, monday.single().price, 0.001)
        assertEquals(PromoType.NONE, monday.single().promo.type)
        val saturday = OfferLogic.current(butter, LocalDate.of(2026, 12, 12))
        assertEquals(4.49, saturday.single().price, 0.001)
    }

    @Test
    fun aldiConditionsAndLooseProduce() = runBlocking {
        val s = store()
        s.refresh(force = true)
        val aldi = s.offers.value.feeds["aldi"]!!.offers.associateBy { it.name }
        val eggs = aldi.getValue("WESOŁY KURNIK Jaja ściółkowe L")
        assertEquals(PromoType.NTH_DISCOUNT, eggs.promo.type)
        assertEquals(50, eggs.promo.percent)
        val chips = aldi.getValue("LAY'S Chipsy zielona cebulka")
        assertEquals(PromoType.BUY_GET, chips.promo.type)
        assertEquals(2, chips.promo.qty)
        assertEquals(2, chips.promo.free)
        // pomidory na wagę trafiają do wspólnej karty „Pomidory” obok cen innych sklepów
        val tomatoes = aldi.getValue("Pomidory mięsiste")
        assertTrue(tomatoes.perKg)
        assertEquals(Produce.matchTitle("Pomidory")!!.key, tomatoes.produceKey)
        assertTrue(s.offers.value.forKey(tomatoes.produceKey!!).any { it.storeId == "aldi" })
    }

    @Test
    fun stokrotkaFromPdfFlyer() = runBlocking {
        val s = store()
        s.refresh(force = true)
        val web = s.offers.value
        val st = web.feeds["stokrotka"]!!
        assertEquals(4, st.offers.size)
        assertEquals(listOf("Gazetka Supermarket"), st.flyers.map { it.title })
        val o = st.offers.associateBy { it.name }
        // zdjęcie to wycinek strony gazetki
        assertTrue(o.getValue("Mascarpone Galbani").imageUrl!!.endsWith("/img/stokrotka/1498/39-14.jpg"))
        assertEquals(PromoType.MULTI_BUY, o.getValue("Mascarpone Galbani").promo.type)
        // banany z aplikacją tylko w sobotę 12.12 – trafiają do wspólnej karty „Banany”
        val bananas = o.getValue("Banany")
        assertTrue(bananas.promo.loyalty)
        assertEquals(Produce.matchTitle("Banany")!!.key, bananas.produceKey)
        val obs = listOf(bananas.toObservation(bananas.produceKey!!, friday))
        assertEquals(2.99, OfferLogic.current(obs, LocalDate.of(2026, 12, 12)).single().price, 0.001)
        assertEquals(6.99, OfferLogic.current(obs, LocalDate.of(2026, 12, 14)).single().price, 0.001)
        // cena za 100 g przeliczona na kilogram
        val schab = o.getValue("Schab Hetmański")
        assertTrue(schab.perKg)
        assertEquals(19.9, schab.price, 0.001)
        assertTrue(schab.note!!.contains("bez aplikacji"))
    }

    @Test
    fun storeErrorWithoutOffersIsReported() = runBlocking {
        try {
            FeedOfferProvider("netto", feed).fetch()
            fail("oczekiwano błędu")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("403"))
        }
        try {
            FeedOfferProvider("kaufland", feed).fetch()
            fail("oczekiwano błędu")
        } catch (e: IOException) {
            // sieci nie ma w pliku
        }
    }

    @Test
    fun newerFormatAsksForUpdate() = runBlocking {
        val newer = OfferFeedClient(load = { """{"version":2,"stores":{}}""" })
        try {
            newer.feed()
            fail("oczekiwano błędu")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("zaktualizuj"))
        }
    }

    @Test
    fun endedFlyersAreHidden() {
        val flyers = listOf(
            StoreFlyer("dino:382", "dino", "Weekendowe okazje", "u", validFrom = "2026-12-11", validTo = "2026-12-13"),
            StoreFlyer("dino:380", "dino", "Gazetka 50 / 2026", "u", validFrom = "2026-12-09", validTo = "2026-12-15"),
        )
        assertEquals(2, BiedronkaFlyers.relevant(flyers, friday).size)
        assertEquals(listOf("dino:380"), BiedronkaFlyers.relevant(flyers, LocalDate.of(2026, 12, 14)).map { it.id })
    }
}
