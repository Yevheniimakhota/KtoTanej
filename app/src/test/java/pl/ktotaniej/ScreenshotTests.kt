package pl.ktotaniej

import androidx.compose.ui.test.SemanticsNodeInteraction
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.ThresholdValidator
import com.github.takahirom.roborazzi.captureRoboImage
import pl.ktotaniej.util.AppClock
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * Kategoria JUnit testów ze zrzutami ekranów ([ScreenshotTest]). Zwykłe `testDebugUnitTest` je pomija;
 * uruchamia je `testDebugUnitTest -Pscreenshots` (osobny krok w CI).
 */
interface ScreenshotTests

/** Wzorcowe zrzuty (w repozytorium). Domyślnie testy porównują z nimi, `-Proborazzi.record=true` je nadpisuje. */
const val SCREENSHOTS_DIR = "src/test/screenshots"

/** Dzień danych testowych (gazetki i plik ofert z 11.12.2026): stały, żeby zrzuty nie zmieniały się z dnia na dzień. */
val SCREENSHOT_DAY: LocalDate = LocalDate.of(2026, 12, 11)

private val WARSAW: ZoneId = ZoneId.of("Europe/Warsaw")

/** Ustawia zegar aplikacji na 11.12.2026 12:00 w Warszawie; [resetScreenshotClock] przywraca zegar systemowy. */
fun fixScreenshotClock() {
    AppClock.fixed = Clock.fixed(SCREENSHOT_DAY.atTime(12, 0).atZone(WARSAW).toInstant(), WARSAW)
}

fun resetScreenshotClock() {
    AppClock.fixed = null
}

/** Mały margines na różnice wygładzania krawędzi między maszynami (0,1% pikseli); leniwie – potrzebuje Robolectric. */
private val options by lazy {
    RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(resultValidator = ThresholdValidator(0.001f)))
}

/** Zrzut węzła do `src/test/screenshots/<name>.png` (zapis albo porównanie – zależnie od trybu Roborazzi). */
fun SemanticsNodeInteraction.screenshot(name: String) = captureRoboImage("$SCREENSHOTS_DIR/$name.png", roborazziOptions = options)
