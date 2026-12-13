package pl.ktotaniej

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffersStore
import java.time.LocalDate

/** Odświeżanie ofert poza wątkiem głównym, jedna publikacja na odświeżenie i pamięć kart produktów (6.1, 6.3). */
class RefreshTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.now()

    private fun offer(store: String, id: String, name: String, price: Double = 4.99) = WebOffer(
        id = WebOffer.key(store, id), storeId = store, name = name, price = price,
        validFrom = today.minusDays(1).toString(), validTo = today.plusDays(5).toString(),
    )

    private class Provider(override val storeId: String, val fetchBlock: suspend () -> List<WebOffer>) : OfferProvider {
        val threads = mutableListOf<String>()
        override suspend fun fetch(): List<WebOffer> {
            threads += Thread.currentThread().name
            return fetchBlock()
        }
    }

    @Test
    fun refreshRunsOffTheCallerThreadAndPublishesOnce() = runBlocking {
        lateinit var store: WebOffersStore
        val seenDuringRefresh = mutableListOf<Int>()
        val lidl = Provider("lidl") { listOf(offer("lidl", "1", "Kiwi")) }
        val dino = Provider("dino") {
            // oferty Lidla nie są jeszcze opublikowane – indeksy WebOffers liczymy raz, na końcu
            seenDuringRefresh += store.offers.value.all.size
            listOf(offer("dino", "1", "Banany"))
        }
        store = WebOffersStore(tmp.newFile().also { it.delete() }, listOf(lidl, dino))
        assertEquals(0, store.refresh(force = true))
        assertEquals(listOf(0), seenDuringRefresh)
        assertEquals(2, store.offers.value.all.size)
        // runBlocking działa w wątku testu (jak wątek główny) – pobieranie i rozbiór idą na Dispatchers.Default
        (lidl.threads + dino.threads).forEach { assertTrue(it, it.startsWith("DefaultDispatcher")) }
    }

    @Test
    fun interruptedRefreshKeepsWhatWasFetched() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val lidl = Provider("lidl") { listOf(offer("lidl", "1", "Kiwi")) }
        val dino = Provider("dino") {
            started.complete(Unit)
            awaitCancellation()
        }
        val file = tmp.newFile().also { it.delete() }
        val store = WebOffersStore(file, listOf(lidl, dino))
        val job = launch { store.refresh(force = true) }
        started.await()
        job.cancelAndJoin()
        assertEquals(listOf("Kiwi"), store.offers.value.all.map { it.name })
        assertFalse(store.refreshing.value)
        assertEquals(listOf("Kiwi"), WebOffersStore(file, listOf(lidl, dino)).offers.value.all.map { it.name })
    }

    @Test
    fun productCardsFromOffersAreRebuiltAfterNewOffers() = runBlocking {
        var name = "Kiwi zielone"
        val lidl = Provider("lidl") { listOf(offer("lidl", "1", name)) }
        val web = WebOffersStore(tmp.newFile().also { it.delete() }, listOf(lidl))
        web.refresh(force = true)
        val local = LocalStore(tmp.newFile().also { it.delete() }, CoroutineScope(Dispatchers.IO))
        val repo = Repository(OpenPricesApi(OkHttpClient()), local, web)
        val key = WebOffer.key("lidl", "1")
        assertEquals("Kiwi zielone", repo.product(key)!!.name)
        name = "Kiwi złote"
        web.refresh(force = true)
        // bez czyszczenia pamięci karta pokazywałaby starą nazwę z poprzedniej gazetki
        assertEquals("Kiwi złote", repo.product(key)!!.name)
        assertEquals("Kiwi złote", repo.cachedProduct(key)!!.name)
    }
}
