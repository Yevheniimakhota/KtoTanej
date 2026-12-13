package pl.ktotaniej

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffersStore
import pl.ktotaniej.util.AppClock
import pl.ktotaniej.util.Fmt
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Zrzuty ekranu naprawdę coś sprawdzają: domyślnie Roborazzi porównuje z wzorcami z src/test/screenshots,
 * a zapisuje nowe tylko na życzenie (-Proborazzi.record=true). Wcześniej zapis był włączony zawsze.
 */
class ScreenshotModeTest {

    @After
    fun reset() = resetScreenshotClock()

    @Test
    fun verifyByDefaultRecordOnlyOnRequest() {
        val requested = System.getProperty("ktotaniej.screenshots.record") == "true"
        assertEquals(requested, System.getProperty("roborazzi.test.record") == "true")
        assertEquals(!requested, System.getProperty("roborazzi.test.verify") == "true")
        val baselines = File(SCREENSHOTS_DIR).listFiles { f -> f.name.endsWith(".png") }.orEmpty().map { it.name }
        assertTrue("brak wzorca okna wycinania", "15_crop_pl.png" in baselines)
    }

    @Test
    fun fixedClockForScreenshots() {
        fixScreenshotClock()
        assertEquals(SCREENSHOT_DAY, AppClock.today())
        assertEquals(ZoneId.of("Europe/Warsaw"), AppClock.zone())
        assertEquals("12:00", AppClock.now().toLocalTime().toString())
        // daty bez roku liczone względem dnia zegara aplikacji
        assertEquals("13.12", Fmt.date(LocalDate.of(2026, 12, 13)))
        assertEquals("13.12.27", Fmt.date(LocalDate.of(2027, 12, 13)))
        resetScreenshotClock()
        assertEquals(LocalDate.now(), AppClock.today())
    }

    @Test
    fun storeTimestampsFollowAppClock() {
        fixScreenshotClock()
        val dir = kotlin.io.path.createTempDirectory("clock").toFile()
        val provider = object : OfferProvider {
            override val storeId = "lidl"
            override suspend fun fetch(): List<WebOffer> = emptyList()
        }
        val store = WebOffersStore(File(dir, "offers.json"), listOf(provider))
        runBlocking { store.refresh(force = true) }
        // „Zaktualizowano …” na zrzutach pokazuje czas zegara aplikacji, nie chwilę uruchomienia testu
        assertEquals(AppClock.millis(), store.offers.value.feeds.getValue("lidl").fetchedAt)
        dir.deleteRecursively()
    }
}
