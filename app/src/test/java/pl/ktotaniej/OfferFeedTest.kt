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
import pl.ktotaniej.data.MergedOfferProvider
import pl.ktotaniej.data.OfferFeedClient
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.OfferMerge
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.Produce
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffersStore
import java.io.IOException
import java.time.LocalDate

/** Plik ofert zbieranych z gazetek Dino, Aldi, Stokrotki, Biedronki, Kauflandu i Lidla (fragment prawdziwego pliku z 11–12.12.2026). */
class OfferFeedTest {
    @get:Rule val tmp = TemporaryFolder()

    private val text by lazy { javaClass.classLoader!!.getResource("offer_feed.json")!!.readText() }
    private var downloads = 0
    private val feed by lazy { OfferFeedClient(load = { downloads++; text }) }
    private val friday = LocalDate.of(2026, 12, 11)

    private fun store(): WebOffersStore = WebOffersStore(
        tmp.newFile("offers.json").also { it.delete() },
        providers = listOf(
            FeedOfferProvider("dino", feed), FeedOfferProvider("aldi", feed), FeedOfferProvider("stokrotka", feed),
            FeedOfferProvider("biedronka", feed),
            FeedOfferProvider("kaufland", feed),
        ),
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
        assertEquals(3, web.feeds["biedronka"]!!.offers.size)
        assertEquals(3, web.feeds["kaufland"]!!.offers.size)
        assertEquals(listOf("Weekendowe okazje", "Gazetka 50 / 2026"), web.feeds["dino"]!!.flyers.map { it.title })
    }

    @Test
    fun biedronkaFromPdfFlyer() = runBlocking {
        val s = store()
        s.refresh(force = true)
        val o = s.offers.value.feeds["biedronka"]!!.offers.associateBy { it.name.substringBefore(",") }
        // „przy zakupie 3” z kartą Moja Biedronka
        val maslo = o.getValue("Masło Ekstra z Polskiej Mleczarni")
        assertEquals(PromoType.MULTI_BUY, maslo.promo.type)
        assertEquals(3, maslo.promo.qty)
        assertTrue(maslo.promo.loyalty)
        assertEquals(5.99, maslo.regularPrice!!, 0.001)
        // „drugi za 5 zł”: cena jednej sztuki przy zakupie dwóch
        val dorsz = o.getValue("Dorsz czarny filet bez skóry Marinero")
        assertEquals(17.5, dorsz.price, 0.001)
        assertTrue(dorsz.note!!.contains("drugi za 5 zł"))
        // cena za 100 g przeliczona na kilogram, oferta tylko od piątku do niedzieli
        val szynka = o.getValue("Szynka klasyczna Kraina Wędlin")
        assertTrue(szynka.perKg)
        assertEquals(19.9, szynka.price, 0.001)
        val obs = listOf(szynka.toObservation("szynka", friday))
        assertEquals(19.9, OfferLogic.current(obs, LocalDate.of(2026, 12, 13)).single().price, 0.001)
        assertEquals(34.9, OfferLogic.current(obs, LocalDate.of(2026, 12, 14)).single().price, 0.001)
    }

    @Test
    fun kauflandFromPdfText() = runBlocking {
        val s = store()
        s.refresh(force = true)
        val o = s.offers.value.feeds["kaufland"]!!.offers.associateBy { it.name }
        // „DRUGI PRODUKT 60% TANIEJ, przy zakupie 2 opak.” – cena jednej sztuki przy zakupie dwóch
        val ser = o.getValue("Ser żółty w plastrach Serenada")
        assertEquals(PromoType.MULTI_BUY, ser.promo.type)
        assertEquals(2, ser.promo.qty)
        assertEquals(5.49, ser.regularPrice!!, 0.001)
        // „TYLKO Z KARTĄ”, cena za kilogram
        val banany = o.getValue("Banany")
        assertTrue(banany.promo.loyalty)
        assertTrue(banany.perKg)
        assertEquals(50, banany.promo.percent)
        // schodki „KUP 1 / 3 / 5 i więcej” – cena za 1 szt., wyższe progi w notatce
        val monte = o.getValue("Deser mleczny Monte")
        assertEquals(2.99, monte.price, 0.001)
        assertTrue(monte.note!!.contains("od 5 szt.: 2,39 zł/szt."))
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
        // zdjęcie z Open Food Facts (nie wycinek gazetki); bez dopasowania – bez zdjęcia
        assertTrue(o.getValue("Mascarpone Galbani").imageUrl!!.startsWith("https://images.openfoodfacts.org/"))
        assertNull(o.getValue("Banany").imageUrl)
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
            FeedOfferProvider("carrefour", feed).fetch()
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

    private fun lidlSite(vararg offers: WebOffer, error: String? = null) = object : OfferProvider {
        override val storeId = "lidl"
        override suspend fun fetch(): List<WebOffer> = if (error != null) throw IOException(error) else offers.toList()
    }

    @Test
    fun lidlFromSiteAndFlyersWithoutRepeats() = runBlocking {
        // ta sama promocja na lidl.pl (ze zdjęciem) i w gazetce – zostaje wersja ze strony
        val pilos = WebOffer(
            id = "web:lidl:100", storeId = "lidl", name = "PILOS Masło ekstra 83%", price = 1.99,
            imageUrl = "https://example.com/pilos.jpg", validFrom = "2026-12-11", validTo = "2026-12-13",
        )
        val apples = WebOffer(id = "web:lidl:101", storeId = "lidl", name = "Jabłka", price = 3.99)
        val offers = MergedOfferProvider(lidlSite(pilos, apples), FeedOfferProvider("lidl", feed)).fetch()
        assertEquals(
            listOf("web:lidl:100", "web:lidl:101", "web:lidl:869633868-28-0", "web:lidl:869633868-13-1"),
            offers.map { it.id },
        )
    }

    @Test
    fun lidlFlyerOffersStayWhenSiteFails() = runBlocking {
        val offers = MergedOfferProvider(lidlSite(error = "HTTP 503"), FeedOfferProvider("lidl", feed)).fetch()
        assertEquals(3, offers.size)
        val offline = OfferFeedClient(load = { throw IOException("brak sieci") })
        try {
            MergedOfferProvider(lidlSite(error = "HTTP 503"), FeedOfferProvider("lidl", offline)).fetch()
            fail("oczekiwano błędu")
        } catch (e: IOException) {
            assertEquals("HTTP 503", e.message)
        }
    }

    @Test
    fun sameOfferFromSiteAndFlyer() {
        fun o(name: String, price: Double, regular: Double? = null, from: String? = null, to: String? = null) =
            WebOffer(id = name, storeId = "aldi", name = name, price = price, regularPrice = regular, validFrom = from, validTo = to)
        assertTrue(OfferMerge.same(o("LAY'S Chipsy zielona cebulka", 7.99), o("Chipsy zielona cebulka Lay's", 7.99)))
        // strona: cena regularna z „drugi -50%”, gazetka: średnia za sztukę przy zakupie 2
        assertTrue(OfferMerge.same(o("KINDER Jajko niespodzianka", 5.99, 5.99), o("Jajko Niespodzianka Kinder", 4.49, 5.99)))
        assertTrue(!OfferMerge.same(o("MIĘSNE SPECJAŁY Polędwiczki z piersi kurczaka", 8.99), o("Tuszka z kurczaka Mięsne Specjały", 11.99, 8.99)))
        assertTrue(!OfferMerge.same(o("Chipsy Lay's", 7.99, from = "2026-12-14", to = "2026-12-20"), o("Chipsy Lay's", 7.99, from = "2026-12-07", to = "2026-12-13")))
    }
}
