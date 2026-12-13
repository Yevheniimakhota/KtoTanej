package pl.ktotaniej

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.Alcohol
import pl.ktotaniej.data.AppData
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.StoreFeed
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffers
import pl.ktotaniej.data.WebOffersStore
import java.time.LocalDate

/** Alkohol z gazetek: ukryty, dopóki użytkownik nie potwierdzi, że ma 18 lat. */
class AlcoholTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.now()

    private fun offer(store: String, id: String, name: String, price: Double, category: String?) = WebOffer(
        id = WebOffer.key(store, id), storeId = store, name = name, price = price, packaging = "0,5 l",
        category = category, validFrom = today.minusDays(1).toString(), validTo = today.plusDays(5).toString(),
    )

    private val beer = offer("kaufland", "1", "Piwo jasne Tyskie Gronie", 2.99, Alcohol.CATEGORY)
    private val vodka = offer("biedronka", "2", "Wódka Wyborowa", 41.99, Alcohol.CATEGORY)
    private val juice = offer("kaufland", "3", "Sok jabłkowy Tymbark", 3.49, "napoje")
    private val beerDeal = Deal(
        id = "deal:kaufland:piwa", storeId = "kaufland", name = "Wszystkie piwa w puszkach",
        promo = Promo(PromoType.NTH_DISCOUNT, qty = 4, percent = 60), category = Alcohol.CATEGORY,
        validFrom = today.minusDays(1).toString(), validTo = today.plusDays(5).toString(),
    )

    private fun repo(offers: List<WebOffer>): Repository = runBlocking {
        val providers = offers.groupBy { it.storeId }.map { (store, list) ->
            object : OfferProvider {
                override val storeId = store
                override suspend fun fetch() = list
            }
        }
        val web = WebOffersStore(tmp.newFile().also { it.delete() }, providers)
        web.refresh(force = true)
        val local = LocalStore(tmp.newFile().also { it.delete() }, CoroutineScope(Dispatchers.IO))
        Repository(OpenPricesApi(OkHttpClient()), local, web)
    }

    @Test
    fun alcoholIsHiddenUntilAdultConfirms() = runBlocking {
        val r = repo(listOf(beer, vodka, juice))
        assertFalse(r.data.value.settings.showAlcohol)
        assertEquals(listOf(juice.id), r.web.value.all.map { it.id })
        assertTrue(r.search("piwo", onlyWithPrices = true, page = 1).products.isEmpty())
        // podpowiedź w wyszukiwarce: pasujący alkohol jest ukryty
        assertEquals(1, r.hiddenAlcohol("piwo", today = today))
        assertEquals(1, r.hiddenAlcohol("wódka", today = today))
        assertEquals(0, r.hiddenAlcohol("sok", today = today))
        assertEquals(0, r.hiddenAlcohol("p", today = today))

        r.setShowAlcohol(true)
        assertEquals(setOf(beer.id, vodka.id, juice.id), r.web.value.all.map { it.id }.toSet())
        assertEquals(listOf("Piwo jasne Tyskie Gronie"), r.search("piwo", onlyWithPrices = true, page = 1).products.map { it.name })
        assertEquals(0, r.hiddenAlcohol("piwo", today = today))

        r.setShowAlcohol(false)
        assertEquals(listOf(juice.id), r.web.value.all.map { it.id })
    }

    @Test
    fun hideRemovesAlcoholOffersDealsAndAlcoholFlyers() {
        fun flyer(title: String) = StoreFlyer(id = title, storeId = "kaufland", title = title, url = "https://example.invalid/$title")
        val feeds = mapOf(
            "kaufland" to StoreFeed(
                "kaufland",
                offers = listOf(beer, juice),
                deals = listOf(beerDeal, beerDeal.copy(id = "deal:kaufland:jogurty", name = "Wszystkie jogurty", category = "sery-nabial-i-jaja")),
                flyers = listOf(
                    flyer("Barek Kauflandu"), flyer("Katalog alkoholi mocnych i win"), flyer("Czas na Toast"),
                    flyer("Wina świata"), flyer("Gazetka tygodnia"), flyer("Winogrona i owoce"), flyer("Pierniki na święta"),
                ),
            ),
        )
        val hidden = Alcohol.hide(WebOffers(feeds))
        assertEquals(listOf(juice.id), hidden.all.map { it.id })
        assertEquals(listOf("Wszystkie jogurty"), hidden.deals.map { it.name })
        assertEquals(listOf("Gazetka tygodnia", "Winogrona i owoce", "Pierniki na święta"), hidden.flyers.map { it.title })

        // bez alkoholu – ten sam obiekt (indeksy nie są liczone drugi raz)
        val plain = WebOffers(mapOf("kaufland" to StoreFeed("kaufland", offers = listOf(juice))))
        assertSame(plain, Alcohol.hide(plain))
    }

    @Test
    fun hiddenDealsCountForTheSearchHint() {
        val w = WebOffers(mapOf("kaufland" to StoreFeed("kaufland", offers = listOf(juice), deals = listOf(beerDeal))))
        assertEquals(1, Alcohol.matching(listOf("piwo"), w, listOf("kaufland"), today))
        // sieć niewybrana albo promocja już się skończyła
        assertEquals(0, Alcohol.matching(listOf("piwo"), w, listOf("lidl"), today))
        assertEquals(0, Alcohol.matching(listOf("piwo"), w, listOf("kaufland"), today.plusDays(10)))
    }

    @Test
    fun oldSavedSettingsKeepAlcoholHidden() {
        val json = Json { ignoreUnknownKeys = true }
        val old = """{"settings":{"selectedStores":["lidl"],"maxAgeDays":90}}"""
        assertFalse(json.decodeFromString(AppData.serializer(), old).settings.showAlcohol)
    }
}
