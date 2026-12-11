package pl.ktotaniej

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Repository
import java.io.File

/** Zapisywanie, podmiana, usuwanie i sprzątanie zdjęć produktów. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ImageStorageTest {

    private val key = "name:maslo extra laciate 200 g"

    @Test
    fun saveReplaceRemoveAndCleanup() = runBlocking {
        val dir = File(System.getProperty("java.io.tmpdir"), "ktotaniej-img-" + System.nanoTime()).apply { mkdirs() }
        val dataFile = File(dir, "data.json")
        val repo = Repository(OpenPricesApi(OkHttpClient()), LocalStore(dataFile, CoroutineScope(Dispatchers.IO)))
        val photo = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }

        // zapis: plik JPEG zmniejszony do 800 px
        repo.setProductImage(key, photo)
        val first = repo.userImage(key)!!
        assertTrue(first.exists())
        val decoded = BitmapFactory.decodeFile(first.path)
        assertEquals(800, decoded.width)
        assertEquals(600, decoded.height)

        // podmiana: nowy plik, stary usunięty
        repo.setProductImage(key, photo)
        val second = repo.userImage(key)!!
        assertNotEquals(first.name, second.name)
        assertFalse(first.exists())
        assertTrue(second.exists())

        // dane trafiają do pliku – po ponownym uruchomieniu zdjęcie nadal jest przypisane
        val deadline = System.currentTimeMillis() + 5_000
        while (!(dataFile.exists() && dataFile.readText().contains(second.name)) && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val reopened = Repository(OpenPricesApi(OkHttpClient()), LocalStore(dataFile, CoroutineScope(Dispatchers.IO)))
        assertEquals(second, reopened.userImage(key))

        // sprzątanie: plik bez wpisu znika, przypisany zostaje
        val orphan = File(repo.images.dir, "p_orphan.jpg").apply { writeText("x") }
        repo.cleanupImages()
        assertFalse(orphan.exists())
        assertTrue(second.exists())

        // usunięcie
        repo.removeProductImage(key)
        assertNull(repo.userImage(key))
        assertFalse(second.exists())
    }
}
