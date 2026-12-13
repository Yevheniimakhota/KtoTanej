package pl.ktotaniej

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.Deal
import pl.ktotaniej.data.DealMatch
import pl.ktotaniej.data.FeedOfferProvider
import pl.ktotaniej.data.FlyerLinks
import pl.ktotaniej.data.OfferFeedClient
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.WebOffersStore
import java.time.LocalDate

/** Promocje bez ceny jednego produktu: „3+3 na wszystkie jogurty”, „drugi tańszy −50%”. */
class DealsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun deal(name: String, store: String = "biedronka", from: String = "2026-12-11", to: String = "2026-12-13") =
        Deal(id = "deal:$store:${name.hashCode()}", storeId = store, name = name,
            promo = Promo(PromoType.BUY_GET, qty = 3, free = 3), validFrom = from, validTo = to)

    private val yoghurts = deal("Wszystkie jogurty Danone")
    private val allYoghurts = deal("Wszystkie jogurty", "lidl")
    private val poppy = deal("Wszystkie masy makowe", "kaufland")
    private val tea = deal("Wszystkie herbaty marki Lipton", "kaufland")
    private val coffee = deal("Wszystkie kawy marki Tchibo", "carrefour")
    private val bonduelle = deal("Wszystkie produkty Bonduelle")
    private val fish = deal("Wszystkie konserwy rybne niechłodzone", "kaufland")
    private val all = listOf(yoghurts, allYoghurts, poppy, tea, coffee, bonduelle, fish)

    @Test
    fun queryFindsDealsByWordStem() {
        assertEquals(listOf(yoghurts, allYoghurts), DealMatch.forQuery("jogurt", all))
        assertEquals(listOf(yoghurts, allYoghurts), DealMatch.forQuery("jogurty", all))
        assertEquals(listOf(tea), DealMatch.forQuery("herbata", all))
        assertEquals(listOf(coffee), DealMatch.forQuery("kawa", all))
        assertEquals(listOf(bonduelle), DealMatch.forQuery("bonduelle", all))
        // „masło” to nie „masy makowe”, „ser” to nie „sernik”
        assertEquals(emptyList<Deal>(), DealMatch.forQuery("masło", all))
        assertEquals(emptyList<Deal>(), DealMatch.forQuery("ser", listOf(deal("Wszystkie serniki"))))
        assertEquals(1, DealMatch.forQuery("ser", listOf(deal("Wszystkie sery żółte"))).size)
        // promocja ogólniejsza niż zapytanie: „jogurt danone” → „Wszystkie jogurty” (Lidl) też
        assertEquals(listOf(yoghurts, allYoghurts), DealMatch.forQuery("jogurt danone", all))
        assertEquals(emptyList<Deal>(), DealMatch.forQuery("jogurt zott", listOf(yoghurts)))
    }

    @Test
    fun productCardShowsOnlyDealsThatCoverTheProduct() {
        assertEquals(listOf(yoghurts, allYoghurts), DealMatch.forProduct("Jogurt naturalny Danone 180 g", all))
        assertEquals(listOf(allYoghurts), DealMatch.forProduct("Jogurt grecki Piątnica", all))
        assertEquals(listOf(tea), DealMatch.forProduct("Herbata czarna Lipton Yellow Label 100 torebek", all))
        assertEquals(listOf(bonduelle), DealMatch.forProduct("Kukurydza konserwowa Bonduelle 340 g", all))
        assertEquals(emptyList<Deal>(), DealMatch.forProduct("Kawa mielona Jacobs Krönung 500 g", all))
        assertEquals(emptyList<Deal>(), DealMatch.forProduct("Masło Extra Łaciate 200 g", all))
        // bez marki ostrożnie: „konserwy rybne niechłodzone” – nie każdy produkt ze słowem „rybne”
        assertEquals(emptyList<Deal>(), DealMatch.forProduct("Paluszki rybne mrożone", all))
    }

    @Test
    fun dealsComeFromTheFeedAndOpenTheFlyerPage() = runBlocking {
        val text = javaClass.classLoader!!.getResource("offer_feed.json")!!.readText()
        val feed = OfferFeedClient(load = { text })
        val store = WebOffersStore(
            tmp.newFile("offers.json").also { it.delete() },
            providers = listOf(FeedOfferProvider("aldi", feed), FeedOfferProvider("biedronka", feed), FeedOfferProvider("dino", feed)),
        )
        assertEquals(0, store.refresh(force = true))
        val web = store.offers.value
        assertEquals(3, web.feeds["aldi"]!!.deals.size)
        assertEquals(2, web.feeds["biedronka"]!!.deals.size)
        assertEquals(0, web.feeds["dino"]!!.deals.size)
        // oferty z ceną bez zmian (stare wersje aplikacji czytają ten sam plik)
        assertEquals(4, web.feeds["aldi"]!!.offers.size)

        val danone = web.deals.first { it.name == "Wszystkie jogurty Danone" }
        assertTrue(danone.promo.loyalty)
        val link = FlyerLinks.of(danone.storeId, danone.url, danone.note)!!
        assertEquals(3, link.page)
        assertTrue(link.url.endsWith("#page=3"))
        val fairy = web.deals.first { it.name == "Wszystkie produkty Fairy" }
        assertEquals(1.0, fairy.secondFor!!, 0.001)

        // zapisane i wczytane po ponownym uruchomieniu
        val again = WebOffersStore(tmp.root.resolve("offers.json"), providers = emptyList())
        assertEquals(5, again.offers.value.deals.size)

        val friday = LocalDate.of(2026, 12, 11)
        val upcoming = web.deals.first { it.upTo }
        assertTrue(upcoming.isUpcoming(friday))
        assertFalse(upcoming.isCurrent(friday))
    }
}
