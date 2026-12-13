package pl.ktotaniej

import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pl.ktotaniej.util.AppLanguage
import pl.ktotaniej.util.AppLanguage.Lang

@RunWith(RobolectricTestRunner::class)
class LanguageTest {

    @Test
    fun tagsMapToLanguages() {
        assertEquals(Lang.PL, AppLanguage.fromTag("pl-PL"))
        assertEquals(Lang.RU, AppLanguage.fromTag("ru"))
        assertEquals(Lang.SYSTEM, AppLanguage.fromTag("uk"))
        assertEquals(Lang.SYSTEM, AppLanguage.fromTag(""))
        assertEquals(Lang.SYSTEM, AppLanguage.fromTag(null))
    }

    @Test
    @Config(sdk = [36])
    fun android13AndNewerUseTheSystemPerAppLanguage() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        assertEquals(Lang.SYSTEM, AppLanguage.current(activity))
        AppLanguage.set(activity, Lang.RU)
        assertEquals(Lang.RU, AppLanguage.current(activity))
        AppLanguage.set(activity, Lang.SYSTEM)
        assertEquals(Lang.SYSTEM, AppLanguage.current(activity))
    }

    @Test
    @Config(sdk = [36], qualifiers = "pl")
    fun olderAndroidGetsTheChosenLanguageThroughTheActivityContext() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        assertEquals("Język aplikacji", activity.getString(R.string.language_title))
        assertEquals("Язык приложения", AppLanguage.localized(activity, "ru").getString(R.string.language_title))
        assertEquals("Język aplikacji", AppLanguage.localized(activity, "pl").getString(R.string.language_title))
        assertEquals("Język aplikacji", AppLanguage.localized(activity, "").getString(R.string.language_title))
        // Na Androidzie 13+ kontekst zostaje bez zmian – język ustawia system.
        assertEquals(activity, AppLanguage.wrap(activity))
    }
}
