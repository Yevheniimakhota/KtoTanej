package pl.ktotaniej

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.OfferFilter
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.QueryTranslate
import pl.ktotaniej.data.FeedOfferProvider
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Produce
import pl.ktotaniej.data.ProduceItem
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.WebOffersStore
import pl.ktotaniej.ui.components.noteConditions
import pl.ktotaniej.util.Fmt
import java.time.LocalDate

/** Błędy porównania z testów aplikacji na gazetkach z 12.12.2026 (kaki, ser 500 g / 1 kg, pomarańcze, koszyk). */
class ComparisonFixesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 12)
    private val all = listOf("biedronka", "lidl", "kaufland", "auchan", "carrefour", "dino", "aldi", "stokrotka")

    private fun offer(
        store: String, id: String, name: String, price: Double, packaging: String? = null,
        promo: Promo = Promo(), perKg: Boolean = false, regular: Double? = null,
        category: String? = WebOffer.PRODUCE_CATEGORY, from: String? = "2026-12-10", to: String? = "2026-12-13",
    ) = FeedOfferProvider.withProduce(
        WebOffer(
            id = WebOffer.key(store, id), storeId = store, name = name, packaging = packaging, price = price,
            regularPrice = regular, promo = promo, perKg = perKg, category = category, validFrom = from, validTo = to,
        ),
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
        local.update { it.copy(settings = it.settings.copy(selectedStores = all)) }
        Repository(OpenPricesApi(OkHttpClient()), local, web)
    }

    @Test
    fun kakiPerKgAndPerPieceAreTwoCards() {
        val r = repo(
            listOf(
                offer("dino", "k", "Kaki kg", 9.99, perKg = true, regular = 14.99),
                offer("aldi", "k", "Kaki", 1.99, promo = Promo(PromoType.MULTI_BUY, qty = 2), regular = 4.99),
                offer("lidl", "k", "Kaki", 4.99, "1 szt.", Promo(PromoType.BUY_GET, qty = 1, free = 1, loyalty = true)),
                offer("carrefour", "k", "Kaki", 2.5, promo = Promo(PromoType.MULTI_BUY, qty = 2), regular = 4.99),
            ),
        )
        val hits = runBlocking { r.search("kaki", onlyWithPrices = true, page = 1) }.products
        // „Kaki · 1 kg” (Dino) i „Kaki · 1 szt.” (Aldi, Lidl, Carrefour) – bez osobnych kart ofert
        assertEquals(listOf("cat:en:kakis", "cat:en:kakis@szt"), hits.map { it.key })
        assertEquals(listOf("1 kg", "1 szt."), hits.map { it.quantity })
        val kg = r.offers("cat:en:kakis", r.data.value, r.web.value, today)
        assertEquals(setOf("dino"), kg.byStore.keys)
        val pieces = r.offers(ProduceItem.KEY_PREFIX + "en:kakis@szt", r.data.value, r.web.value, today)
        assertEquals(setOf("aldi", "lidl", "carrefour"), pieces.byStore.keys)
        assertEquals("aldi", pieces.cheapestStoreId)
        assertEquals("Kaki", Produce.product("cat:en:kakis@szt")?.name)
    }

    @Test
    fun cheeseInTwoPacksOfOneStore() {
        val half = offer("lidl", "s1", "Ser gouda w plastrach, XXL Pilos", 11.99, "500 g", category = null, regular = 13.99)
        val kilo = offer("lidl", "s2", "Ser gouda w plastrach, XXL Pilos", 22.99, "1 kg", category = null, regular = 29.89)
        val r = repo(listOf(half, kilo))
        val offers = r.offers(half.id, r.data.value, r.web.value, today)
        val lidl = offers.byStore.getValue("lidl")
        assertEquals("kg", offers.unit)
        // za kg taniej 1 kg (22,99 zł/kg, nie 45,98) – a 500 g widać pod spodem
        assertEquals(22.99, lidl.obs.price, 1e-9)
        assertEquals(22.99, lidl.perUnit!!, 1e-9)
        assertEquals(1.0 to "kg", lidl.obs.amount)
        assertEquals(listOf(11.99), lidl.others.map { it.price })
        assertEquals("500 g", Fmt.pack(lidl.others.single().amount!!))
        assertEquals("1,75 l", Fmt.pack(1.75 to "l"))
        assertEquals("2 szt.", Fmt.pack(2.0 to "szt"))
    }

    @Test
    fun cheapestCurrentPromoOfAStoreWinsNotTheNewestFlyer() {
        val bag = offer("biedronka", "o1", "Pomarańcze, opak. 1,5 kg różne rodzaje", 2.98, "1,5 kg", regular = 8.99)
        val loose = offer(
            "biedronka", "o2", "Pomarańcze deserowe na wagę", 2.99, perKg = true, regular = 6.99,
            promo = Promo(PromoType.DISCOUNT, loyalty = true), from = "2026-12-11",
        )
        val lidl = offer("lidl", "o3", "Pomarańcze, XXL, luzem", 6.99, perKg = true, regular = 9.99)
        val r = repo(listOf(bag, loose, lidl))
        val offers = r.offers("cat:en:oranges", r.data.value, r.web.value, today)
        val biedronka = offers.byStore.getValue("biedronka")
        // 1,5 kg za 2,98 zł (1,99 zł/kg) z gazetki od 10.12, a nie 2,99 zł/kg z gazetki od 11.12
        assertEquals(2.98, biedronka.obs.price, 1e-9)
        assertEquals(2.98 / 1.5, biedronka.perUnit!!, 1e-6)
        assertEquals(listOf(2.99), biedronka.others.map { it.price })
    }

    @Test
    fun savedOfferThatLeftTheFeedFindsTheSameProduct() {
        val oldWater = WebOffer(
            id = WebOffer.key("kaufland", "old-1"), storeId = "kaufland", name = "Woda mineralna Muszynianka", packaging = "1,5 l",
            price = 2.49, validFrom = "2026-12-03", validTo = "2026-12-09",
        )
        val now = listOf(
            offer("kaufland", "new-1", "Woda mineralna Muszynianka", 2.29, "1,5 l", category = null),
            offer("biedronka", "new-1", "Woda mineralna Muszynianka", 2.19, "1,5 l", category = null),
        )
        val r = repo(now)
        // koszyk zapisany przed nową gazetką – oferty „old-1” już nie ma
        r.addToCompare(oldWater.toProduct())
        assertTrue(r.data.value.compare.any { it == CompareItem(oldWater.toProduct()) })
        val offers = r.offers(oldWater.id, r.data.value, r.web.value, today)
        assertEquals(setOf("kaufland", "biedronka"), offers.byStore.keys)
        assertEquals(2.29, offers.byStore.getValue("kaufland").obs.price, 1e-9)
        assertNull(r.web.value.sameAs(now[0].toProduct())) // oferta jest – nic nie zamieniamy
    }

    @Test
    fun basketShowsRealPacksConditionsAndTies() {
        val water = offer("biedronka", "w", "Woda mineralna Muszynianka", 1.99, "1,75 l", category = null)
        val water5 = offer("kaufland", "w", "Woda mineralna Muszynianka", 5.79, "5 l", category = null)
        val avocadoAldi = offer("aldi", "a", "Awokado", 3.49, promo = Promo(PromoType.MULTI_BUY, qty = 2), regular = 4.99)
        val avocadoLidl = offer("lidl", "a", "Awokado", 3.49, "1 szt.", Promo(PromoType.MULTI_BUY, qty = 2))
        val mandarinsLidl = offer("lidl", "m", "Mandarynki", 4.99, perKg = true)
        val mandarinsKaufland = offer("kaufland", "m", "Mandarynki", 4.99, perKg = true)
        val r = repo(listOf(water, water5, avocadoAldi, avocadoLidl, mandarinsLidl, mandarinsKaufland))
        val items = listOf(
            CompareItem(water.toProduct()),
            CompareItem(Produce.product("cat:en:avocados@szt")!!),
            CompareItem(Produce.product("cat:en:mandarins")!!),
        )
        val offers = items.associate { it.product.key to r.offers(it.product.key, r.data.value, r.web.value, today) }
        val basket = OfferLogic.basket(items, offers, all)

        // Kaufland ma tylko 5 l za 5,79 zł – to nie jest „1,75 l za 2,03 zł”, więc poza sumą
        val kauflandWater = basket.cells.getValue(water.id).getValue("kaufland")
        assertFalse(kauflandWater.counted)
        assertEquals(5.79, kauflandWater.total, 1e-9)
        assertEquals(5.0 to "l", kauflandWater.otherPack)
        assertEquals(4.99, basket.storeTotals.getValue("kaufland"), 1e-9) // same mandarynki
        assertEquals(1, basket.storeCovered.getValue("kaufland"))

        // 1 awokado: promocja od 2 szt. – w Aldi cena regularna 4,99 zł, w Lidlu (bez ceny regularnej) ≈ 3,49 zł
        val avocadoKey = "cat:en:avocados@szt"
        val aldi = basket.cells.getValue(avocadoKey).getValue("aldi")
        assertEquals(4.99, aldi.total, 1e-9)
        assertEquals(2, aldi.needQty)
        assertEquals(3.49, aldi.promoPrice!!, 1e-9)
        val lidl = basket.cells.getValue(avocadoKey).getValue("lidl")
        assertEquals(3.49, lidl.total, 1e-9)
        assertTrue(lidl.approximate)

        // mandarynki po 4,99 zł w Lidlu i Kauflandzie – obie zielone
        assertEquals(setOf("lidl", "kaufland"), basket.rowCheapest.getValue("cat:en:mandarins"))
        // plan: przy remisie ta sieć, w której i tak kupujemy (Lidl: awokado i mandarynki)
        assertEquals("lidl", basket.splitPlan.getValue("cat:en:mandarins"))
        assertEquals(mapOf(water.id to "biedronka", avocadoKey to "lidl", "cat:en:mandarins" to "lidl"), basket.splitPlan)
        assertEquals(2, basket.splitStores)
        // Lidl ma 2 z 3 produktów (awokado i mandarynki) – najwięcej; w rankingu przed sieciami z jednym
        assertEquals("lidl", basket.bestStoreId)
        assertEquals("lidl", basket.ranking.first())
        assertEquals(2, basket.storeCovered.getValue("lidl"))
    }

    @Test
    fun singleUnitPriceWithoutConditions() {
        // Biedronka: 1,99 zł przy zakupie 12 butelek, regularnie 3,35 zł; Kaufland: 2,01 zł bez warunków
        val biedronka = offer("biedronka", "w", "Woda mineralna Muszynianka", 1.99, "1,5 l", Promo(PromoType.MULTI_BUY, qty = 12), regular = 3.35, category = null)
        val kaufland = offer("kaufland", "w", "Woda mineralna Muszynianka", 2.01, "1,5 l", category = null)
        val dino = offer("dino", "w", "Woda mineralna Muszynianka", 1.49, "1,5 l", Promo(PromoType.MULTI_BUY, qty = 6), category = null)
        val r = repo(listOf(biedronka, kaufland, dino))
        val all = r.offers(biedronka.id, r.data.value, r.web.value, today)
        assertEquals("dino", all.cheapestStoreId)
        val one = r.offers(biedronka.id, r.data.value, r.web.value, today, OfferFilter(singleUnit = true))
        assertEquals("kaufland", one.cheapestStoreId)
        assertEquals(3.35, one.byStore.getValue("biedronka").obs.price, 1e-9)
        assertEquals(1.99, one.byStore.getValue("biedronka").obs.skippedPromo!!.price, 1e-9)
        assertNull(one.byStore["dino"]) // ceny za 1 butelkę bez promocji nie znamy
        // tylko opakowanie 1,5 l
        val pack = r.offers(biedronka.id, r.data.value, r.web.value, today, OfferFilter(pack = 1.5 to "l"))
        assertEquals(3, pack.byStore.size)
    }

    @Test
    fun russianAndUkrainianQueries() {
        assertEquals("masło", QueryTranslate.toPolish("сливочное масло"))
        assertEquals("olej", QueryTranslate.toPolish("масло подсолнечное"))
        assertEquals("kurczak", QueryTranslate.toPolish("курица"))
        assertEquals("ziemniaki", QueryTranslate.toPolish("картопля"))
        assertEquals("mleko 2%", QueryTranslate.toPolish("молоко 2%"))
        assertEquals("kawa jacobs", QueryTranslate.toPolish("кофе jacobs"))
        assertEquals("ciastka", QueryTranslate.toPolish("печенье"))
        assertEquals("ser gouda", QueryTranslate.toPolish("сыр гауда"))
        assertNull(QueryTranslate.toPolish("masło"))
        assertNull(QueryTranslate.toPolish("абвгд"))
        val r = repo(
            listOf(
                offer("lidl", "m", "Masło ekstra 83% Pilos", 4.99, "200 g", category = null),
                offer("dino", "z", "Ziemniaki kg", 1.99, perKg = true),
            ),
        )
        assertEquals(listOf("Masło ekstra 83% Pilos"), runBlocking { r.search("масло", true, 1) }.products.map { it.name })
        assertEquals(listOf("Ziemniaki"), runBlocking { r.search("картопля", true, 1) }.products.map { it.name })
        assertEquals(listOf("Ziemniaki"), runBlocking { r.search("картофель", true, 1) }.products.map { it.name })
    }

    @Test
    fun notesWithoutFlyerNames() {
        assertEquals(
            "z kuponem w aplikacji Lidl Plus · limit 6 opak.",
            noteConditions("cena za 1 szt. przy zakupie 2 szt. lub wielokrotności · z kuponem w aplikacji Lidl Plus · limit 6 opak. · Gazetka 10.12, str. 16"),
        )
        assertNull(noteConditions("Codziennie niskie ceny P - oferta od 07.12, str. 76"))
        assertNull(noteConditions("Gazetka 50 / 2026, str. 59"))
        assertEquals("1+1 za 1 gr – cena za 1 szt. przy zakupie 2", noteConditions("1+1 za 1 gr – cena za 1 szt. przy zakupie 2 · Carrefour Market: w sumie od poniedzialku, str. 27"))
        assertEquals("bez aplikacji: 5,99 zł · Limit dzienny: 2 kg/aplikacja", noteConditions("bez aplikacji: 5,99 zł · Limit dzienny: 2 kg/aplikacja · Gazetka Supermarket, str. 1"))
    }
}
