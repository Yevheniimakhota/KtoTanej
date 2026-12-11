package pl.ktotaniej

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipe
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.ktotaniej.ui.components.CROP_AREA_TAG
import pl.ktotaniej.ui.components.CropDialog
import pl.ktotaniej.ui.theme.KtoTaniejTheme
import kotlin.math.abs

/** Wycinanie zdjęcia produktu z większego obrazu (np. strony gazetki) przeciągnięciem palca. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w400dp-h860dp-xxhdpi")
class CropDialogTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Udawana strona gazetki: cztery „produkty” w siatce 2×2. */
    private fun flyerPage(): Bitmap {
        val bmp = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(255, 244, 214))
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f; isFakeBoldText = true }
        val items = listOf(Color.rgb(237, 28, 36) to "4,99", Color.rgb(0, 80, 170) to "2,49", Color.rgb(0, 150, 70) to "7,99", Color.rgb(250, 190, 0) to "3,29")
        items.forEachIndexed { i, (color, price) ->
            val x = (i % 2) * 500f
            val y = (i / 2) * 400f
            fill.color = color
            c.drawRoundRect(x + 60, y + 50, x + 300, y + 330, 30f, 30f, fill)
            text.color = Color.BLACK
            c.drawText("$price zł", x + 310, y + 220, text)
        }
        return bmp
    }

    @Test
    fun dragSelectsAreaAndCrops() {
        val page = flyerPage()
        var result: Bitmap? = null
        compose.setContent {
            KtoTaniejTheme { CropDialog(page, allowWhole = true, onDismiss = {}, onDone = { result = it }) }
        }
        // bez zaznaczenia można wziąć całe zdjęcie
        compose.onNodeWithText("Całe zdjęcie").assertExists()

        // zaznaczamy lewą górną ćwiartkę (pierwszy „produkt”)
        compose.onNodeWithTag(CROP_AREA_TAG).performTouchInput {
            swipe(Offset(width * 0.04f, height * 0.04f), Offset(width * 0.5f, height * 0.5f), durationMillis = 400)
        }
        compose.waitForIdle()
        compose.onNode(isDialog()).captureRoboImage("build/screenshots/15_crop_pl.png")

        // dotknięcie usuwa zaznaczenie, kolejne przeciągnięcie zaznacza od nowa
        compose.onNodeWithTag(CROP_AREA_TAG).performTouchInput { click(Offset(width * 0.8f, height * 0.8f)) }
        compose.onNodeWithText("Całe zdjęcie").assertExists()
        compose.onNodeWithTag(CROP_AREA_TAG).performTouchInput {
            swipe(Offset(width * 0.04f, height * 0.04f), Offset(width * 0.5f, height * 0.5f), durationMillis = 400)
        }

        compose.onNodeWithText("Wytnij").performClick()
        val cropped = result
        assertNotNull(cropped)
        // od 4% do 50% szerokości i wysokości: 460 × 368 px (róg tam, gdzie dotknięto)
        assertTrue("width ${cropped!!.width}", abs(cropped.width - 460) <= 6)
        assertTrue("height ${cropped.height}", abs(cropped.height - 368) <= 6)
        // lewy górny róg wycinka to tło, środek – czerwony „produkt”
        assertEquals(Color.rgb(237, 28, 36), cropped.getPixel(cropped.width / 3, cropped.height / 2))
    }
}
