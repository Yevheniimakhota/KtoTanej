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
import pl.ktotaniej.data.FeedOfferProvider
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Packaging
import pl.ktotaniej.data.Produce
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.SameProduct
import pl.ktotaniej.data.StoreFeed
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffers
import pl.ktotaniej.data.WebOffersStore
import java.time.LocalDate

/**
 * Owoce i warzywa w kilku sieciach (oferty z gazetek z 12.12.2026): awokado na sztuki w sześciu sieciach,
 * pomarańcze na kg razem z siatką 1 kg z Dino i opakowaniem 1,5 kg z Biedronki.
 */
class ProduceGroupTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 12)
    private val all = listOf("biedronka", "lidl", "kaufland", "auchan", "carrefour", "dino", "aldi", "stokrotka")

    private fun offer(
        store: String, id: String, name: String, price: Double, packaging: String? = null,
        promo: Promo = Promo(), perKg: Boolean = false, image: String? = null,
        category: String? = WebOffer.PRODUCE_CATEGORY, from: String? = "2026-12-07", to: String? = "2026-12-13",
    ) = FeedOfferProvider.withProduce(
        WebOffer(
            id = WebOffer.key(store, id), storeId = store, name = name, packaging = packaging, price = price,
            promo = promo, perKg = perKg, imageUrl = image, category = category, validFrom = from, validTo = to,
        ),
    )

    private val lidlPhoto = "https://www.lidl.pl/assets/awokado.jpg"
    private val avocados = listOf(
        offer("aldi", "1", "Awokado", 3.49, promo = Promo(PromoType.MULTI_BUY, qty = 2)),
        offer("kaufland", "1", "Awokado zielone", 3.99, "1 szt."),
        offer("lidl", "1", "Awokado zielone", 6.99, "1 szt.", Promo(PromoType.BUY_GET, qty = 1, free = 1, loyalty = true), image = lidlPhoto),
        offer("biedronka", "1", "Awokado, szt", 3.49, promo = Promo(PromoType.MULTI_BUY, qty = 2)),
        offer("auchan", "1", "Awokado RTE", 4.99, "2 szt.", Promo(PromoType.MULTI_BUY, qty = 2)),
        offer("carrefour", "1", "Awokado zielone", 3.99),
    )
    private val bioAvocado = offer("aldi", "2", "BIO Awokado Hass", 11.99, "2 szt.")

    private val dinoKg = offer("dino", "1", "Pomarańcza kg", 4.99)
    private val dinoBag = offer("dino", "2", "Pomarańcza siatka 1kg szt", 1.99, "1 kg", from = "2026-12-11")
    private val dinoBagAgain = offer("dino", "3", "Pomarańcza siatka 1kg szt", 1.99, "1 kg", from = "2026-12-09", to = "2026-12-15")
    private val oranges = listOf(
        dinoKg, dinoBag, dinoBagAgain,
        offer("aldi", "3", "Pomarańcze", 4.99, perKg = true),
        offer("lidl", "3", "Pomarańcze, XXL, luzem", 6.99, perKg = true),
        offer("biedronka", "3", "Pomarańcze, opak. 1,5 kg różne rodzaje", 2.98, "1,5 kg"),
        offer("carrefour", "3", "Pomarańcze Carrefour", 3.49, perKg = true),
    )
    private val bioOranges = offer("kaufland", "3", "Pomarańcze K-Bio", 7.99, "1 kg")

    private fun web(offers: List<WebOffer>) = WebOffers(offers.groupBy { it.storeId }.mapValues { (id, l) -> StoreFeed(id, offers = l) })

    private fun repo(offers: List<WebOffer>): Repository = runBlocking {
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
    fun produceIsRecognisedByTheFirstWordOfTheName() {
        fun key(name: String) = Produce.classify(name)?.let { it.item.key + (it.variety?.let { v -> ":$v" } ?: "") }
        assertEquals("cat:en:avocados", key("Awokado zielone"))
        assertEquals("cat:en:avocados:bio", key("BIO Awokado Hass"))
        assertEquals("cat:en:oranges", key("Pomarańcza siatka 1kg szt"))
        assertEquals("cat:en:apples", key("Ryneczek Lidla Polskie jabłka Szampion, luzem"))
        assertEquals("cat:en:tomatoes:malinow", key("Pomidory malinowe"))
        assertEquals("cat:en:white-cabbage", key("Kapusta biała kg"))
        assertEquals("cat:en:white-cabbage:czerwon", key("Kapusta czerwona"))
        assertEquals("cat:en:celeriac:naciow", key("Seler naciowy"))
        assertEquals("cat:en:leeks", key("Polski por"))
        assertEquals("cat:en:cucumbers", key("Ogórek zielony kg"))
        // przetwory, dania i inne produkty z owocem w nazwie – to nie towar z warzywniaka
        listOf(
            "Ogórki kiszone", "Sałatka warzywna z grzybami", "Łazanki z kapustą Taurus", "Pomidory w puszce Cirio",
            "Mandarynki ALL Seasons", "Minipasztecik z pieczarkami i kapustą", "Śliwka Nałęczowska Solidarność",
            "Sok pomarańczowy Tymbark 1l", "Ogórki Nasza Spiżarnia, 850 g/450 g", "Surówka z kiszonej kapusty z marchewką",
            "Kalafior Mroźna Kraina, 450 g", "Pieczarki krojone",
        ).forEach { assertNull(it, Produce.classify(it)) }
        // odmiana nie trafia na ogólną kartę („Pomidory”)
        assertNull(Produce.matchTitle("Pomidory malinowe"))
        assertEquals("cat:en:tomatoes", Produce.matchTitle("Pomidory")?.key)
    }

    @Test
    fun avocadosPerPieceAreOneProductInSixStores() {
        val w = web(avocados + bioAvocado)
        avocados.forEach { assertEquals(it.name, 1.0 to "szt", it.amount) }
        assertEquals(2.0 to "szt", bioAvocado.amount)
        val group = w.groupOf(avocados[1].id)
        assertEquals(SameProduct.produceGroup("cat:en:avocados", unit = "szt"), group)
        avocados.forEach { assertEquals(group, w.groupOf(it.id)) }
        assertNotEquals(group, w.groupOf(bioAvocado.id))

        val r = repo(avocados + bioAvocado)
        val offers = r.offers(avocados[1].id, r.data.value, r.web.value, today)
        assertEquals(setOf("aldi", "kaufland", "lidl", "biedronka", "auchan", "carrefour"), offers.byStore.keys)
        assertNull(offers.unit) // wszędzie cena za 1 szt.
        assertNull(offers.basis) // oszczędność „na sztuce”
        // Lidl: 1+1 gratis – 3,50 zł za sztukę; najtańsze Aldi i Biedronka (3,49 zł przy zakupie 2)
        assertEquals(6.99 / 2, offers.byStore.getValue("lidl").unitPrice, 1e-6)
        assertTrue(offers.cheapestStoreId in setOf("aldi", "biedronka"))
        // odmiana jest w grupie – nazwy ofert różnią się tylko opisem, więc różnic nie wypisujemy
        assertTrue(offers.byStore.values.all { it.obs.variant == null })
        assertEquals("Awokado RTE", offers.byStore.getValue("auchan").obs.offerName?.substringBefore(","))

        // jedna karta w wyszukiwarce, ze zdjęciem z Lidla
        val hits = runBlocking { r.search("awokado", onlyWithPrices = true, page = 1) }.products
        assertEquals(hits.map { it.name }.toString(), 2, hits.size) // zwykłe i BIO
        assertEquals(lidlPhoto, hits.single { "BIO" !in it.name }.imageUrl)
        assertNull(hits.single { "BIO" in it.name }.imageUrl) // inna odmiana – nie to samo zdjęcie
    }

    @Test
    fun orangesPerKgIncludeBagsAndDinoKgNames() {
        // „Pomarańcza kg” z Dino to cena za kilogram
        assertTrue(dinoKg.perKg)
        assertEquals("cat:en:oranges", dinoKg.produceKey)
        assertTrue(WebOffer.soldByKg("Ser Włoszczowski OSM Włoszczowa kg"))
        assertFalse(WebOffer.soldByKg("Jabłko 1 kg"))

        val r = repo(oranges + bioOranges)
        val offers = r.offers("cat:en:oranges", r.data.value, r.web.value, today)
        assertEquals(setOf("dino", "aldi", "lidl", "biedronka", "carrefour"), offers.byStore.keys)
        assertEquals("kg", offers.unit) // opakowanie 1,5 kg z Biedronki – porównanie za kg
        assertEquals("kg", offers.basis)
        assertEquals(2.98 / 1.5, offers.byStore.getValue("biedronka").perUnit!!, 1e-6)
        assertEquals("1,5 kg", offers.byStore.getValue("biedronka").obs.otherPack)
        assertEquals("biedronka", offers.cheapestStoreId) // 1,5 kg za 2,98 zł – 1,99 zł/kg, o włos taniej niż siatka 1 kg z Dino

        // wyszukiwarka: jedna karta „Pomarańcze”, bez osobnych kart Dino (dwa razy ta sama siatka)
        val hits = runBlocking { r.search("pomarańcza", onlyWithPrices = true, page = 1) }.products
        assertEquals(listOf("Pomarańcze"), hits.map { it.name })
        val wider = runBlocking { r.search("pomarańcz", onlyWithPrices = true, page = 1) }.products
        assertEquals(listOf("Pomarańcze", "Pomarańcze K-Bio"), wider.map { it.name })
    }

    @Test
    fun savingsAreCountedPerKgWhenAllPricesArePerKg() {
        val perKg = oranges.filter { it.perKg }
        val r = repo(perKg)
        val offers = r.offers("cat:en:oranges", r.data.value, r.web.value, today)
        assertNull(offers.unit) // wszędzie 1 kg
        assertEquals("kg", offers.basis) // „oszczędzasz na kilogramie”, nie „na sztuce”
    }

    @Test
    fun piecesInPackaging() {
        assertEquals(1.0 to "szt", Packaging.pieces("2 szt.", eachOf = 2))
        assertEquals(3.0 to "szt", Packaging.pieces("3 szt."))
        assertNull(Packaging.pieces("500 g"))
        val kiwi = offer("kaufland", "9", "Kiwi Gold", 9.99, "3 szt.")
        assertEquals(3.0 to "szt", kiwi.amount)
        // „szt” tylko dla owoców i warzyw – „Mydło 2 szt.” nie ma gramatury
        assertNull(offer("biedronka", "9", "Mydło w kostce", 3.99, "2 szt.", category = null).amount)
    }

    @Test
    fun twoWordNamesWithBrandAreOneProduct() {
        val kasia = listOf(
            offer("aldi", "k", "Margaryna Kasia", 3.49, "250 g", category = null),
            offer("lidl", "k", "Margaryna Kasia", 3.49, "250 g", category = null),
            offer("carrefour", "k", "Margaryna Kasia", 2.49, "250 g", category = null),
        )
        val bun = listOf(
            offer("lidl", "b", "Bułka wysokobiałkowa", 1.26, "80 g", category = null),
            offer("biedronka", "b", "Bułka wysokobiałkowa, 80 g", 1.25, "80 g", category = null),
        )
        val chicken = listOf(
            offer("stokrotka", "c", "Ćwiartka z Kurczaka", 5.99, perKg = true, category = null),
            offer("carrefour", "c", "Ćwiartka z kurczaka", 4.99, perKg = true, category = null),
        )
        // Stokrotka pisze każde słowo wielką literą – to nie znaczy, że „Kiszona” to marka
        val stokrotka = (1..5).map { offer("stokrotka", "s$it", "Ser Żółty Gouda Plastry $it", 3.0, "150 g", category = null) }
        val sauerkraut = listOf(
            offer("stokrotka", "q", "Kapusta Kiszona", 4.99, "1 kg", category = null),
            offer("aldi", "q", "Kapusta kiszona", 14.99, "2,5 kg", category = null),
        )
        val w = web(kasia + bun + chicken + stokrotka + sauerkraut)
        assertEquals(1, kasia.map { w.groupOf(it.id) }.distinct().size)
        assertTrue(w.groupOf(kasia[0].id)!!.startsWith("s:"))
        assertNotEquals(w.groupOf(bun[0].id), w.groupOf(bun[1].id))
        assertEquals(w.groupOf(chicken[0].id), w.groupOf(chicken[1].id))
        assertNotEquals(w.groupOf(sauerkraut[0].id), w.groupOf(sauerkraut[1].id))
    }

    @Test
    fun cansAreComparedByDrainedWeight() {
        val dino = offer("dino", "g", "Groszek konserwowy Bonduelle 400/240g", 3.99, "240 g", category = null)
        val auchan = offer("auchan", "g", "Groszek konserwowy Bonduelle", 3.99, "400 g", category = null)
        val carrefour = offer("carrefour", "g", "Groszek konserwowy Bonduelle", 4.89, "240 g", category = null)
        assertEquals(0.4 to 0.24, Packaging.jar(dino.name))
        assertNull(Packaging.jar("Żel do prania Coccolino 1,485/1,48 l"))
        assertNull(Packaging.jar("Kapusta kiszona 2,2/3 kg"))
        val w = web(listOf(dino, auchan, carrefour))
        assertEquals(0.24, w.amountOf(auchan)!!.first, 1e-9) // ta sama puszka, co 240 g w Dino i Carrefourze
        val r = repo(listOf(dino, auchan, carrefour))
        val offers = r.offers(carrefour.id, r.data.value, r.web.value, today)
        assertNull(offers.unit)
        assertTrue(offers.cheapestStoreId in setOf("dino", "auchan")) // 3,99 zł za tę samą puszkę
        assertNull(offers.byStore.getValue("auchan").obs.otherPack)
    }

    @Test
    fun sameOfferInTwoFlyersIsOneCard() {
        val w = web(listOf(dinoBag, dinoBagAgain))
        assertEquals(w.groupOf(dinoBag.id), w.groupOf(dinoBagAgain.id))
        val soap1 = offer("biedronka", "m1", "Mydło w kostce", 1.5, category = null)
        val soap2 = offer("biedronka", "m2", "Mydło w kostce", 3.99, category = null)
        val soap3 = offer("biedronka", "m3", "Mydło w kostce", 1.5, category = null, from = "2026-12-14", to = "2026-12-20")
        val w2 = web(listOf(soap1, soap2, soap3))
        assertNotEquals(w2.groupOf(soap1.id), w2.groupOf(soap2.id)) // inna cena – może to inne mydło
        assertEquals(w2.groupOf(soap1.id), w2.groupOf(soap3.id))
        assertEquals(listOf(soap3.id), w2.related(soap1.id).map { it.id })
    }

    @Test
    fun photoComesFromTheSameProductInAnotherStore() {
        val w = web(avocados + oranges)
        assertEquals(lidlPhoto, w.product(avocados[1]).imageUrl)
        assertEquals(lidlPhoto, w.imageFor(avocados[3].id))
        assertNull(w.imageFor("cat:en:oranges"))
        assertNull(w.product(dinoKg).imageUrl)
    }
}
