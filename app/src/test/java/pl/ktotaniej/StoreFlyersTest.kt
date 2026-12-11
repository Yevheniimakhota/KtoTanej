package pl.ktotaniej

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.BiedronkaFlyers
import pl.ktotaniej.data.FlyerProvider
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.data.WebOffersStore
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Lista gazetek z biedronka.pl/pl/gazetki (prawdziwa strona z 11.12.2026). */
class StoreFlyersTest {
    @get:Rule val tmp = TemporaryFolder()

    private val friday = LocalDate.of(2026, 12, 11)
    private val page by lazy { javaClass.classLoader!!.getResource("biedronka_gazetki.html")!!.readText() }

    @Test
    fun parsesFlyerList() {
        val list = BiedronkaFlyers.parseList(page, friday)
        assertEquals(13, list.size)
        val weekend = list.first { it.id == "biedronka:j3y7aw8iu" }
        assertEquals("https://www.biedronka.pl/pl/press,id,j3y7aw8iu,title,tani-weekend-od-11-12", weekend.url)
        assertEquals("2026-12-11", weekend.validFrom)
        assertEquals("Tani weekend od 11.12", weekend.title)
        assertTrue(weekend.coverUrl!!.startsWith("https://cdn.biedronka.pl/"))
        assertTrue(list.all { it.storeId == "biedronka" && it.coverUrl != null })
        // katalog bez daty
        assertNull(list.first { it.id == "biedronka:j38cuy1uc" }.validFrom)
    }

    @Test
    fun relevantFlyersOrder() {
        val list = BiedronkaFlyers.relevant(BiedronkaFlyers.parseList(page, friday), friday)
        // gazetki sprzed ponad 3 tygodni pomijamy: „home od 21.11” jest jeszcze 11.12, ale nie 16.12
        assertTrue(list.any { it.url.contains("home-od-21-11") })
        val later = BiedronkaFlyers.relevant(BiedronkaFlyers.parseList(page, friday), friday.plusDays(5))
        assertTrue(later.none { it.url.contains("home-od-21-11") })
        // najpierw aktualne od najnowszej, potem zapowiedziane (12.12), na końcu katalogi bez daty
        assertEquals("2026-12-11", list.first().validFrom)
        val upcoming = list.indexOfFirst { it.validFrom == "2026-12-12" }
        val firstUndated = list.indexOfFirst { it.validFrom == null }
        assertTrue(upcoming in 1 until firstUndated)
        assertTrue(list.drop(firstUndated).all { it.validFrom == null })
    }

    @Test
    fun slugDatesAndTitles() {
        assertEquals(LocalDate.of(2026, 12, 5), BiedronkaFlyers.slugDate("hity-i-inspiracje-od-05-12", friday))
        // na przełomie roku: 28.12 widziane 2 stycznia to poprzedni rok
        assertEquals(LocalDate.of(2026, 12, 28), BiedronkaFlyers.slugDate("tani-weekend-od-28-12", LocalDate.of(2027, 1, 2)))
        assertNull(BiedronkaFlyers.slugDate("magiczna-kraina-zabawek", friday))
        assertEquals("Festiwal nabiau od 8.12", BiedronkaFlyers.humanize("festiwal-nabiau-od-8-12"))
        assertEquals(
            "Festiwal nabiału od 8.12",
            BiedronkaFlyers.pageTitle("<html><head><title>\n  Festiwal nabiału od 8.12 - Gazetka - Biedronka.pl</title></head></html>"),
        )
    }

    @Test
    fun flyerListIsCachedAndTitlesKept() = runBlocking {
        val zone = ZoneId.of("Europe/Warsaw")
        val now = ZonedDateTime.of(2026, 12, 11, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        var calls = 0
        val provider = object : FlyerProvider {
            override val storeId = "biedronka"
            override suspend fun fetchFlyers(previous: List<StoreFlyer>): List<StoreFlyer> {
                calls++
                if (calls > 1) throw IOException("HTTP 500")
                return BiedronkaFlyers.parseList(page, friday)
            }
        }
        val store = WebOffersStore(tmp.newFile("o.json").also { it.delete() }, emptyList(), clock = { now }, zone = { zone }, flyerProviders = listOf(provider))
        assertEquals(listOf("biedronka"), store.flyerStoreIds)
        assertEquals(emptyList<String>(), store.storeIds)
        store.refresh(force = false)
        assertEquals(13, store.offers.value.flyers.size)
        // błąd przy odświeżaniu – lista zostaje
        assertEquals(1, store.refresh(force = true))
        assertEquals(13, store.offers.value.flyers.size)
    }
}
