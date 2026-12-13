package pl.ktotaniej

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.AppData
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffersStore
import java.io.File

/** Zapis plików danych (AtomicFile) i uszkodzony plik danych. */
class StorageTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun waitFor(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "nie doczekano się zapisu" }
            Thread.sleep(20)
        }
    }

    @Test
    fun brokenDataIsMovedAsideAndReportedOnce() {
        val file = File(tmp.root, "data.json")
        file.writeText("""{"recent": [{"key": "5900512320335", "name": "Mleko""")
        val store = LocalStore(file, CoroutineScope(Dispatchers.IO))

        assertTrue(store.loadFailed.value)
        assertEquals(AppData(), store.data.value)
        // kopia uszkodzonego pliku do ręcznego odzyskania danych
        assertEquals("""{"recent": [{"key": "5900512320335", "name": "Mleko""", File(tmp.root, "data.json.broken").readText())
        store.loadFailureShown()
        assertFalse(store.loadFailed.value)

        // następny start: zepsutego pliku już nie ma, komunikat się nie powtarza
        val again = LocalStore(file, CoroutineScope(Dispatchers.IO))
        assertFalse(again.loadFailed.value)
        assertEquals(AppData(), again.data.value)
    }

    @Test
    fun goodDataIsNotReported() {
        val file = File(tmp.root, "data.json")
        val first = LocalStore(file, CoroutineScope(Dispatchers.IO))
        assertFalse(first.loadFailed.value)
        first.update { it.copy(recent = listOf(Product("5900512320335", "Mleko 2%"))) }
        waitFor { file.exists() }
        val second = LocalStore(file, CoroutineScope(Dispatchers.IO))
        assertFalse(second.loadFailed.value)
        assertEquals("Mleko 2%", second.data.value.recent.single().name)
        assertFalse(File(tmp.root, "data.json.broken").exists())
    }

    @Test
    fun interruptedWriteKeepsPreviousData() {
        val file = File(tmp.root, "data.json")
        val store = LocalStore(file, CoroutineScope(Dispatchers.IO))
        store.update { it.copy(recent = listOf(Product("5900512320335", "Mleko 2%"))) }
        waitFor { file.exists() && "Mleko 2%" in file.readText() }
        // zapis przerwany w połowie (np. zabity proces): niedokończona nowa wersja obok starego pliku
        File(tmp.root, "data.json.new").writeText("""{"recent": [{"key": "59""")

        val reopened = LocalStore(file, CoroutineScope(Dispatchers.IO))
        assertFalse(reopened.loadFailed.value)
        assertEquals("Mleko 2%", reopened.data.value.recent.single().name)
        assertEquals(listOf("data.json"), tmp.root.list()!!.sorted())
    }

    @Test
    fun savesLeaveOnlyCompleteFiles() {
        val file = File(tmp.root, "data.json")
        val store = LocalStore(file, CoroutineScope(Dispatchers.IO))
        repeat(20) { i -> store.update { it.copy(recent = listOf(Product("k$i", "Produkt $i"))) } }
        waitFor { file.exists() && "Produkt 19" in file.readText() }
        Thread.sleep(100)
        assertEquals("Produkt 19", json.decodeFromString(AppData.serializer(), file.readText()).recent.single().name)
        assertEquals(listOf("data.json"), tmp.root.list()!!.sorted())

        val offersFile = File(tmp.root, "web/offers.json")
        val provider = object : OfferProvider {
            override val storeId = "lidl"
            override suspend fun fetch() = listOf(WebOffer(id = WebOffer.key("lidl", "1"), storeId = "lidl", name = "Kiwi", price = 0.99))
        }
        val web = WebOffersStore(offersFile, listOf(provider))
        runBlocking { web.refresh(force = true) }
        waitFor { offersFile.exists() }
        assertEquals(listOf("offers.json"), offersFile.parentFile!!.list()!!.sorted())
        assertEquals("Kiwi", WebOffersStore(offersFile, listOf(provider)).offers.value.all.single().name)
    }
}
