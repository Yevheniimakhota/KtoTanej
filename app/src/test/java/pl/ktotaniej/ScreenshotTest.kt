package pl.ktotaniej

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.ktotaniej.data.AppData
import pl.ktotaniej.data.Settings
import pl.ktotaniej.data.CompareItem
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.StoreFlyer
import pl.ktotaniej.data.FlyerProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import pl.ktotaniej.data.OfferFeedClient
import pl.ktotaniej.data.FeedOfferProvider
import pl.ktotaniej.data.FeedFlyerProvider
import pl.ktotaniej.data.BiedronkaFlyers
import pl.ktotaniej.data.WebOffersStore
import pl.ktotaniej.data.WebOffer
import pl.ktotaniej.data.OfferProvider
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Promo
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.UserPrice
import pl.ktotaniej.ui.AppRoot
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.theme.KtoTaniejTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import java.io.File
import java.time.LocalDate

/**
 * Zrzuty ekranów aplikacji (bez emulatora). Ceny z Open Prices pochodzą z prawdziwych
 * odpowiedzi API zapisanych w resources; „gazetkowe” ceny to przykładowe wpisy użytkownika.
 * Wzorce: app/src/test/screenshots/…png (porównanie domyślnie, zapis: `-Proborazzi.record=true`).
 * Zegar aplikacji stoi na 11.12.2026 – dniu, z którego pochodzą dane testowe.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w400dp-h860dp-xxhdpi")
@Category(ScreenshotTests::class)
class ScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val json = Json { ignoreUnknownKeys = true }
    private val today = SCREENSHOT_DAY

    @Before
    fun fixClock() = fixScreenshotClock()

    @After
    fun resetClock() = resetScreenshotClock()
    private val emptyPage = """{"items":[],"total":0,"page":1,"pages":0}"""

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    /** Serwer udający bazę produktów – odpowiada zapisanymi plikami JSON. */
    private fun fakeClient(): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val path = url.encodedPath
        val body: String? = when {
            path.endsWith("/products") && url.queryParameter("product_name__like") == "mleko" && url.queryParameter("page") == "1" -> res("search_mleko.json")
            path.endsWith("/products") -> emptyPage
            path.endsWith("/products/code/5900512320335") -> res("product_mleko2.json")
            path.endsWith("/products/code/5905784329192") -> res("product_code.json")
            else -> null
        }
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(if (body == null) 404 else 200)
            .message("OK")
            .body((body ?: "").toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private fun demoData(): AppData {
        val mleko = Product("5900512320335", "Mleko 2%", "Mlekovita", "1l", 1000.0, "ml")
        val maslo = Product(Product.customKey("Masło Extra Łaciate 200 g"), "Masło Extra Łaciate 200 g")
        val banany = Product("cat:en:bananas", "Banany", quantity = "1 kg", quantityValue = 1.0, quantityUnit = "kg")
        val uht = Product("5905784329192", "Mleko UHT 0.5%", "Carrefour", "1 l", 1000.0, "ml")
        fun up(id: String, p: Product, store: String, price: Double, promo: Promo = Promo(), regular: Double? = null, days: Long? = 3, src: OfferSource = OfferSource.FLYER, perKg: Boolean = false) =
            UserPrice(
                id = id, productKey = p.key, productName = p.name, productQuantity = p.quantity, storeId = store,
                price = price, regularPrice = regular, promo = promo, perKg = perKg,
                validFrom = days?.let { today.minusDays(1).toString() }, validTo = days?.let { today.plusDays(it).toString() },
                source = src, createdAt = today.minusDays(1).toString(),
            )
        return AppData(
            userPrices = listOf(
                up("1", mleko, "kaufland", 2.99, Promo(PromoType.MULTI_BUY, qty = 2), regular = 3.99),
                up("2", mleko, "dino", 3.79, days = null, src = OfferSource.PRICE_TAG),
                up("3", maslo, "biedronka", 7.99, Promo(PromoType.NTH_DISCOUNT, qty = 2, percent = 50, loyalty = true)),
                up("4", maslo, "lidl", 6.99, Promo(PromoType.MULTI_BUY, qty = 3), regular = 8.49),
                up("5", maslo, "kaufland", 7.49),
                up("6", maslo, "auchan", 8.29, days = null, src = OfferSource.RECEIPT),
                up("7", banany, "lidl", 4.49, Promo(PromoType.DISCOUNT, loyalty = true), perKg = true),
                up("8", uht, "biedronka", 2.69, Promo(PromoType.BUY_GET, qty = 2, free = 1)),
                up("9", uht, "lidl", 3.19, days = null, src = OfferSource.PRICE_TAG),
            ),
            compare = listOf(CompareItem(mleko, 2), CompareItem(maslo, 1), CompareItem(banany, 1), CompareItem(uht, 3)),
            recent = listOf(mleko, uht, banany),
            productImages = mapOf(maslo.key to "p_maslo.jpg"),
            // pytanie o karty sieci ma osobny test (loyaltyPrograms) – tu już było
            settings = Settings(loyaltyAsked = true),
        )
    }

    /**
     * Promocje Lidla z prawdziwych kafelków lidl.pl (piątek 11.12.2026) w postaci z pliku ofert (lidl_feed.json –
     * wynik tools/flyers/ktfeed/lidl_web.py). Bez zdjęć – testy nie łączą się z internetem.
     */
    private fun fixtureOffers() = object : OfferProvider {
        override val storeId = "lidl"
        private val lidl = FeedOfferProvider("lidl", feedWithoutImages("lidl_feed.json"))
        override suspend fun fetch(): List<WebOffer> {
            fun category(name: String) = when {
                listOf("Kiwi", "Kaki", "Borówki", "Buraki", "szalotka", "jabłka").any { it in name } -> "owoce-i-warzywa"
                listOf("Mleko", "Masło", "SERÓW").any { it in name } -> "sery-nabial-i-jaja"
                "Kaczka" in name -> "mieso-i-drob"
                "Pepsi" in name -> "napoje"
                else -> "slodycze-i-przekaski"
            }
            return lidl.fetch().map { it.copy(category = category(it.name)) }
        }
    }

    /** Lista gazetek Biedronki z prawdziwej strony (11.12.2026), bez okładek (bez internetu). */
    private fun fixtureFlyers() = object : FlyerProvider {
        override val storeId = "biedronka"
        override suspend fun fetchFlyers(previous: List<StoreFlyer>): List<StoreFlyer> {
            val titles = mapOf(
                "biedronka:j3y7aw8iu" to "Tani weekend od 11.12",
                "biedronka:j3yld2hsa" to "Codziennie niskie ceny P - oferta od 10.12",
                "biedronka:j3vsmq7wz" to "Festiwal wędlin - od 8.12",
                "biedronka:1wsdocgzt" to "Festiwal nabiału - od 8.12",
            )
            return BiedronkaFlyers.parseList(res("biedronka_gazetki.html"), today).map {
                it.copy(title = titles[it.id] ?: it.title, coverUrl = null)
            }
        }
    }

    /** Plik ofert z 11.12.2026 bez zdjęć (testy nie łączą się z internetem). */
    private fun feedWithoutImages(name: String): OfferFeedClient {
        val text = res(name).replace(Regex(""""(imageUrl|coverUrl)":\s*"[^"]*""""), "\"$1\": null")
        return OfferFeedClient(load = { text })
    }

    /** Plik ofert Dino i Aldi (fragment prawdziwego z 11.12.2026). */
    private val fixtureFeed by lazy { feedWithoutImages("offer_feed.json") }

    /** Przykładowe „zdjęcie” zrobione przez użytkownika: kostka masła. */
    private fun butterPhoto(): Bitmap {
        val bmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(236, 239, 241))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(255, 214, 79)
        c.drawRoundRect(70f, 170f, 530f, 450f, 24f, 24f, p)
        p.color = Color.rgb(21, 101, 192)
        c.drawRect(70f, 250f, 530f, 370f, p)
        p.color = Color.WHITE
        p.textSize = 64f
        p.isFakeBoldText = true
        p.textAlign = Paint.Align.CENTER
        c.drawText("MASŁO", 300f, 330f, p)
        return bmp
    }

    /** Woda Żywiec Zdrój w trzech sieciach w różnych butelkach (gazetki z 7–13.12.2026). */
    private fun waterOffers(): List<OfferProvider> {
        fun water(
            store: String, id: String, name: String, price: Double, pack: String, regular: Double?, qty: Int,
            note: String, url: String?,
        ) = WebOffer(
            id = WebOffer.key(store, id), storeId = store, name = name, packaging = pack, price = price,
            regularPrice = regular, promo = if (qty > 1) Promo(PromoType.MULTI_BUY, qty = qty) else Promo(PromoType.DISCOUNT, percent = 34),
            validFrom = today.minusDays(2).toString(), validTo = today.plusDays(2).toString(),
            note = note, url = url, category = "napoje",
        )
        val offers = listOf(
            water(
                "biedronka", "76-2", "Woda źródlana Żywiec Zdrój, 1,75 l", 1.99, "1,75 l", 3.35, 12,
                "Codziennie niskie ceny P - oferta od 07.12, str. 76",
                "https://www.biedronka.pl/pl/press,id,demo,title,codziennie-niskie-ceny-p-oferta-od-07-12",
            ),
            water(
                "dino", "1", "Woda niegaz. źródlana Żywiec Zdrój 1,5l", 1.89, "1,5 l", 2.89, 12,
                "Gazetka 50 / 2026, str. 3", "https://marketdino.pl/produkt/woda-niegaz-zrodlana-zywiec-zdroj-1-5l",
            ),
            water(
                "kaufland", "55-3", "Woda źródlana Żywiec Zdrój niegazowana", 5.79, "5 l", 8.85, 1,
                "Gazetka tygodnia 10.12.2026 - 16.12.2026, str. 55",
                "https://leaflets.kaufland.com/pl-PL/PL_pl_KDZ_1060_PL50-LFT/ar/1060",
            ),
            water(
                "carrefour", "9-4", "Woda źródlana Żywiec Zdrój", 1.89, "1,5 l", 2.58, 6,
                "cena za 1 szt. przy zakupie 6-paku (6 x 1,5 l) · różne rodzaje · Carrefour Market: w sumie od poniedziałku, str. 9",
                null,
            ),
        )
        return offers.groupBy { it.storeId }.map { (store, list) ->
            object : OfferProvider {
                override val storeId = store
                override suspend fun fetch() = list
            }
        }
    }

    /** Awokado na sztuki w sześciu sieciach i pomarańcze na kg (z siatką z Dino) – gazetki z 7–13.12.2026. */
    private fun produceOffers(): List<OfferProvider> {
        fun o(
            store: String, id: String, name: String, price: Double, pack: String? = null, promo: Promo = Promo(), perKg: Boolean = false,
            regular: Double? = null, category: String? = WebOffer.PRODUCE_CATEGORY,
        ) =
            FeedOfferProvider.withProduce(
                WebOffer(
                    id = WebOffer.key(store, id), storeId = store, name = name, packaging = pack, price = price,
                    regularPrice = regular, promo = promo, perKg = perKg, category = category,
                    validFrom = today.minusDays(1).toString(), validTo = today.plusDays(1).toString(),
                ),
            )
        val offers = listOf(
            o("aldi", "a1", "Awokado", 3.49, promo = Promo(PromoType.MULTI_BUY, qty = 2), regular = 6.99),
            o("kaufland", "a1", "Awokado zielone", 3.99, "1 szt.", Promo(PromoType.DISCOUNT, percent = 33), regular = 5.99),
            o("lidl", "a1", "Awokado zielone", 6.99, "1 szt.", Promo(PromoType.BUY_GET, qty = 1, free = 1, loyalty = true)),
            o("biedronka", "a1", "Awokado, szt", 3.49, promo = Promo(PromoType.MULTI_BUY, qty = 2), regular = 6.99),
            o("auchan", "a1", "Awokado RTE", 4.99, "2 szt.", Promo(PromoType.MULTI_BUY, qty = 2), regular = 5.99),
            o("carrefour", "a1", "Awokado zielone", 3.99, promo = Promo(PromoType.DISCOUNT, percent = 33), regular = 5.99),
            o("dino", "p1", "Pomarańcza kg", 4.99, regular = 5.99),
            o("dino", "p2", "Pomarańcza siatka 1kg szt", 1.99, "1 kg", regular = 4.99),
            o("dino", "p3", "Pomarańcza siatka 1kg szt", 1.99, "1 kg", regular = 4.99),
            o("aldi", "p1", "Pomarańcze", 4.99, perKg = true, regular = 6.99),
            o("lidl", "p1", "Pomarańcze, XXL, luzem", 6.99, perKg = true, regular = 9.99),
            o("biedronka", "p1", "Pomarańcze deserowe na wagę", 2.99, perKg = true, regular = 6.99),
            o("carrefour", "p1", "Pomarańcze Carrefour", 3.49, perKg = true, regular = 6.99),
            // kaki: w Dino na wagę, w Aldi, Lidlu i Carrefourze na sztuki
            o("dino", "k1", "Kaki kg", 9.99, perKg = true, regular = 14.99),
            o("aldi", "k1", "Kaki", 1.99, promo = Promo(PromoType.MULTI_BUY, qty = 2), regular = 4.99),
            o("lidl", "k1", "Kaki", 4.99, "1 szt.", Promo(PromoType.BUY_GET, qty = 1, free = 1, loyalty = true)),
            o("carrefour", "k1", "Kaki", 2.5, promo = Promo(PromoType.MULTI_BUY, qty = 2), regular = 4.99),
            // ten sam ser w Lidlu: 500 g i 1 kg
            o("lidl", "s1", "Ser gouda w plastrach, XXL Pilos", 11.99, "500 g", Promo(PromoType.DISCOUNT, percent = 14), regular = 13.99, category = null),
            o("lidl", "s2", "Ser gouda w plastrach, XXL Pilos", 22.99, "1 kg", Promo(PromoType.DISCOUNT, percent = 23), regular = 29.89, category = null),
            o("aldi", "s1", "Ser w plastrach Gouda Polmlek", 29.99, "1 kg", category = null),
        )
        return offers.groupBy { it.storeId }.map { (store, list) ->
            object : OfferProvider {
                override val storeId = store
                override suspend fun fetch() = list
            }
        }
    }

    private fun start(providers: List<OfferProvider>? = null, data: AppData = demoData(), rawData: String? = null): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "ktotaniej-" + System.nanoTime()).apply { mkdirs() }
        val file = File(dir, "data.json")
        file.writeText(rawData ?: Json { encodeDefaults = true }.encodeToString(AppData.serializer(), data))
        File(dir, "images").apply { mkdirs() }.resolve("p_maslo.jpg").outputStream().use {
            butterPhoto().compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        val web = WebOffersStore(
            File(dir, "offers.json"),
            providers ?: listOf(FeedOfferProvider("dino", fixtureFeed), FeedOfferProvider("aldi", fixtureFeed), fixtureOffers()),
            flyerProviders = if (providers != null) emptyList() else listOf(fixtureFlyers(), FeedFlyerProvider("dino", fixtureFeed)),
        )
        val repo = Repository(OpenPricesApi(fakeClient()), LocalStore(file, CoroutineScope(Dispatchers.IO)), web)
        compose.setContent {
            KtoTaniejTheme {
                CompositionLocalProvider(LocalRepo provides repo) { AppRoot() }
            }
        }
        return dir
    }

    private fun waitText(text: String, substring: Boolean = false) =
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun waitNoText(text: String) =
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onRoot().screenshot(name)
    }

    @Test
    fun waterComparedPerLitre() {
        start(waterOffers())
        compose.onNodeWithText("Szukaj").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("woda żywiec")
        waitText("Woda źródlana Żywiec Zdrój, 1,75 l")
        waitText("1,14 zł/l", substring = true)
        shot("23_water_search_pl")
        compose.onNodeWithText("Woda źródlana Żywiec Zdrój, 1,75 l", useUnmergedTree = true).performClick()
        waitText("Ceny w sklepach")
        waitText("porównujemy cenę za litr", substring = true)
        waitText("Inny wariant: niegazowana · inne opakowanie: 5 l")
        waitText("Gazetka, str. 76")
        shot("24_water_product_pl")
        compose.onNodeWithContentDescription("Wstecz").performClick()
        compose.onNodeWithText("Gazetki").performClick()
        waitText("Porównaj ceny")
        shot("25_flyers_offer_page_pl")
    }

    @Test
    fun produceGroupedAcrossStores() {
        start(produceOffers())
        compose.onNodeWithText("Szukaj").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("awokado")
        waitText("Awokado", substring = true)
        waitText("3,49 zł", substring = true)
        // jedna karta z cenami wszystkich sieci, nie osobna karta w każdej sieci
        assertEquals(1, compose.onAllNodesWithText("Awokado", substring = true).fetchSemanticsNodes().size)
        shot("26_avocado_search_pl")
        compose.onAllNodesWithText("Awokado", substring = true).onFirst().performClick()
        waitText("Ceny w sklepach")
        waitText("na sztuce", substring = true)
        shot("27_avocado_product_pl")
        compose.onNodeWithContentDescription("Wstecz").performClick()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("pomarańcza")
        waitText("Pomarańcze")
        assertEquals(0, compose.onAllNodesWithText("Pomarańcza siatka", substring = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("Pomarańcze", useUnmergedTree = true).performClick()
        waitText("Ceny w sklepach")
        waitText("na kilogramie", substring = true)
        shot("28_oranges_product_pl")

        // kaki na kg (Dino) i na sztuki (Aldi, Lidl, Carrefour) – dwie karty
        compose.onNodeWithContentDescription("Wstecz").performClick()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("kaki")
        waitText("1 szt.")
        assertEquals(2, compose.onAllNodesWithText("Kaki").fetchSemanticsNodes().size)
        shot("29_kaki_search_pl")

        // ser 500 g i 1 kg w Lidlu: cena za kg z opakowania 1 kg, a 500 g pod spodem
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("ser gouda")
        waitText("Ser gouda w plastrach, XXL Pilos")
        compose.onNodeWithText("Ser gouda w plastrach, XXL Pilos", useUnmergedTree = true).performClick()
        waitText("W tej sieci także", substring = true)
        assertEquals(0, compose.onAllNodesWithText("45,98", substring = true).fetchSemanticsNodes().size)
        shot("30_cheese_product_pl")
    }

    @Test
    fun polishScreens() {
        start()
        waitText("Ostatnio oglądane")
        waitNoText("…")
        shot("00_start_pl")

        compose.onNode(hasSetTextAction()).performTextInput("mleko")
        waitText("PILOS Mleko UHT 3,2%, edycja limitowana")
        waitNoText("…")
        shot("01_search_pl")

        compose.onNodeWithText("Mleko 2%", useUnmergedTree = true).performClick()
        waitText("Ceny w sklepach")
        waitText("NAJTANIEJ")
        shot("02_product_pl")

        compose.onNodeWithContentDescription("Wstecz").performClick()
        compose.onNodeWithText("Koszyk").performClick()
        waitText("Razem", substring = true)
        shot("03_compare_pl")

        // promocje pobrane automatycznie – tylko te, które obowiązują dziś
        compose.onNodeWithText("Gazetki").performClick()
        waitText("Owoce i warzywa")
        waitText("Kiwi")
        shot("04_flyers_pl")

        compose.onNodeWithText("Kiwi").performClick()
        waitText("Ceny w sklepach")
        waitText("Limit: 6 szt. na kupon")
        shot("09_offer_product_pl")
        compose.onNodeWithContentDescription("Wstecz").performClick()

        compose.onNodeWithText("Wkrótce", substring = true).performClick()
        waitText("DESKA SERÓW Ser gran reserva")
        shot("10_offers_soon_pl")

        // promocje Dino z gazetki (z kodem EAN) – filtr sieci i karta produktu
        compose.onNodeWithText("Dziś", substring = true).performClick()
        compose.onNodeWithTag("store-chip-dino").performClick()
        waitText("Woda niegaz. witamin wit+min 20% soku Oshee 0,555l")
        shot("20_offers_dino_pl")
        compose.onNodeWithText("Woda niegaz. witamin wit+min 20% soku Oshee 0,555l").performClick()
        waitText("Ceny w sklepach")
        waitText("przy zakupie 3", substring = true)
        shot("21_dino_product_pl")
        compose.onNodeWithContentDescription("Wstecz").performClick()
        compose.onNodeWithTag("store-chip-dino").performClick()

        compose.onAllNodesWithText("Gazetki (", substring = true).onFirst().performClick()
        waitText("Tani weekend od 11.12")
        shot("19_flyers_list_pl")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Weekendowe okazje"))
        waitText("Gazetka 50 / 2026")
        shot("22_flyers_dino_pl")
        compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0)

        compose.onAllNodesWithText("Moje ceny", substring = true).onFirst().performClick()
        waitText("Aktualne")
        shot("16_my_prices_pl")

        compose.onNodeWithText("Dodaj cenę", useUnmergedTree = true).performClick()
        waitText("Rozpoznaj z gazetki")
        shot("05_addprice_pl")

        compose.onNodeWithContentDescription("Wstecz").performClick()
        compose.onNodeWithText("Sklepy").performClick()
        waitText("Porównywane sklepy (kolejność kolumn)")
        shot("06_stores_pl")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Jak to działa", substring = true))
        compose.waitForIdle()
        compose.onNodeWithText("Język aplikacji").assertExists()
        compose.onNodeWithText("Русский").assertExists()
        shot("34_language_about_pl")
        compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0)

        // promocja na buraki była do środy – dziś (piątek) liczy się cena regularna
        compose.onNodeWithText("Szukaj").performClick()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("buraki")
        // oferta Lidla jest na karcie „Buraki” (ten sam towar na kg) – bez osobnej karty w wynikach
        waitText("Buraki")
        compose.onNodeWithText("Buraki", useUnmergedTree = true).performClick()
        waitText("Ceny w sklepach")
        waitText("cena regularna", substring = true)
        shot("17_regular_after_promo_pl")
        compose.onNodeWithContentDescription("Wstecz").performClick()

        // zdjęcie produktu dodane przez użytkownika
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("masło")
        waitText("Masło Extra Łaciate 200 g")
        waitNoText("…")
        compose.onAllNodesWithText("Masło Extra Łaciate 200 g", useUnmergedTree = true)[0].performClick()
        waitText("Ceny w sklepach")
        shot("07_product_photo_pl")
        compose.onNodeWithContentDescription("Zdjęcie produktu").performClick()
        waitText("Twoje zdjęcie")
        compose.waitForIdle()
        compose.onNode(isDialog()).screenshot("08_photo_dialog_pl")
    }

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-xxhdpi")
    fun russianScreens() {
        start()
        compose.onNode(hasSetTextAction()).performTextInput("mleko")
        waitText("PILOS Mleko UHT 3,2%, edycja limitowana")
        waitNoText("…")
        shot("11_search_ru")

        compose.onNodeWithText("Mleko 2%", useUnmergedTree = true).performClick()
        waitText("Цены в магазинах")
        waitText("ДЕШЕВЛЕ ВСЕГО")
        shot("12_product_ru")

        compose.onNodeWithContentDescription("Назад").performClick()
        compose.onNodeWithText("Корзина").performClick()
        waitText("Итого", substring = true)
        shot("13_compare_ru")

        compose.onNodeWithText("Газетки").performClick()
        waitText("Овощи и фрукты")
        shot("18_offers_ru")
        compose.onAllNodesWithText("Мои цены", substring = true).onFirst().performClick()
        compose.onNodeWithText("Добавить цену", useUnmergedTree = true).performClick()
        waitText("Распознать из газетки")
        shot("14_addprice_ru")
    }

    /** Promocje bez ceny („3+3 na wszystkie jogurty”): w wyszukiwarce, gdy cen nie ma, i na liście promocji. */
    @Test
    fun dealsWithoutPrices() {
        start()
        compose.onNodeWithText("Szukaj").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("jogurt")
        waitText("Wszystkie jogurty pitne marki Zott")
        waitText("Cen nie znaleźliśmy, ale są promocje")
        waitText("3+3 gratis", substring = true)
        shot("31_deals_search_pl")

        compose.onNodeWithText("Gazetki").performClick()
        waitText("Bez ceny", substring = true)
        compose.onNodeWithText("Bez ceny", substring = true).performClick()
        waitText("Wszystkie herbaty Lipton")
        waitText("2. szt. −60%", substring = true)
        shot("32_deals_flyers_pl")
    }

    @Test
    @Config(qualifiers = "ru-w400dp-h860dp-xxhdpi")
    fun dealsWithoutPricesRussian() {
        start()
        compose.onNode(hasSetTextAction()).performTextInput("йогурт")
        waitText("Wszystkie jogurty pitne marki Zott")
        waitText("Цен не нашли, но есть акции")
        waitText("3+3 бесплатно", substring = true)
        shot("33_deals_search_ru")
    }

    /** Alkohol: ukryty w wyszukiwarce do potwierdzenia „mam 18 lat”, potem z cenami i przełącznikiem w Sklepach. */
    @Test
    fun alcoholAfterAdultConfirmation() {
        fun drink(store: String, id: String, name: String, price: Double, pack: String, qty: Int, category: String) = WebOffer(
            id = WebOffer.key(store, id), storeId = store, name = name, packaging = pack, price = price,
            regularPrice = price * 1.4, promo = if (qty > 1) Promo(PromoType.MULTI_BUY, qty = qty) else Promo(PromoType.DISCOUNT, percent = 28),
            validFrom = today.minusDays(1).toString(), validTo = today.plusDays(5).toString(), category = category,
        )
        val offers = listOf(
            drink("kaufland", "22-1", "Piwo 5,2% alk. Warka", 2.99, "0,5 l", 6, "alkohol"),
            drink("biedronka", "40-2", "Piwo jasne pełne Warka, 0,5 l", 3.29, "0,5 l", 4, "alkohol"),
            drink("dino", "7", "Piwo Warka jasne pełne puszka 500ml", 3.19, "0,5 l", 1, "alkohol"),
            drink("lidl", "5-1", "Piwo Warka Radler 0,0%", 2.79, "0,5 l", 1, "napoje"),
        )
        start(
            offers.groupBy { it.storeId }.map { (store, list) ->
                object : OfferProvider {
                    override val storeId = store
                    override suspend fun fetch() = list
                }
            },
        )
        compose.onNodeWithText("Szukaj").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("piwo warka")
        waitText("pokazujemy je tylko osobom pełnoletnim", substring = true)
        waitText("Piwo Warka Radler 0,0%")
        shot("35_alcohol_hidden_pl")

        compose.onNodeWithText("Mam 18 lat – pokaż").performClick()
        waitText("Masz ukończone 18 lat?")
        compose.onNode(isDialog()).screenshot("36_alcohol_dialog_pl")
        compose.onNodeWithText("Tak, mam 18 lat").performClick()
        waitText("Piwo 5,2% alk. Warka", substring = true)
        waitNoText("Mam 18 lat – pokaż")
        shot("37_alcohol_search_pl")

        compose.onNodeWithText("Sklepy").performClick()
        waitText("Porównywane sklepy (kolejność kolumn)")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Pokazuj oferty z alkoholem"))
        compose.waitForIdle()
        compose.onNode(isToggleable() and hasText("Pokazuj oferty z alkoholem")).assertIsOn()
        shot("38_alcohol_switch_pl")
    }

    /**
     * Karty i aplikacje: jednorazowe pytanie na ekranie głównym; bez Moja Biedronka i Lidl Plus ceny „z kartą”
     * tych sieci (bez ceny bez karty) są pokazywane z dopiskiem i nie wygrywają porównania; zmiana w „Sklepy”.
     */
    /** Uszkodzony plik danych: komunikat, kopia w data.json.broken, aplikacja działa dalej od zera (jednorazowość: StorageTest). */
    @Test
    fun brokenDataMessage() {
        val dir = start(rawData = """{"prices": [{"id": "1", "productKey": "59005""")
        val message = "Nie udało się odczytać danych, kopia zapisana jako data.json.broken"
        waitText(message)
        shot("43_data_broken_pl")
        assertEquals("""{"prices": [{"id": "1", "productKey": "59005""", File(dir, "data.json.broken").readText())
    }

    @Test
    fun loyaltyPrograms() {
        start(data = demoData().copy(settings = Settings()))
        waitText("Które karty lub aplikacje masz?")
        waitText("Moja Biedronka")
        compose.waitForIdle()
        compose.onNode(isDialog()).screenshot("40_loyalty_question_pl")
        compose.onNodeWithText("Zapisz").performClick()
        waitNoText("Które karty lub aplikacje masz?")

        compose.onNode(hasSetTextAction()).performTextInput("masło")
        waitText("Masło Extra Łaciate 200 g")
        waitNoText("…")
        compose.onAllNodesWithText("Masło Extra Łaciate 200 g", useUnmergedTree = true)[0].performClick()
        waitText("Ceny w sklepach")
        waitText("tylko z kartą/aplikacją")
        shot("41_loyalty_product_pl")
        compose.onNodeWithContentDescription("Wstecz").performClick()

        compose.onNodeWithText("Sklepy").performClick()
        waitText("Porównywane sklepy (kolejność kolumn)")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Karty i aplikacje"))
        compose.waitForIdle()
        compose.onNode(hasText("Lidl Plus") and isToggleable()).assertIsOff()
        shot("42_loyalty_stores_pl")
    }

    /** Baner aktualizacji nad wyszukiwarką: nowa wersja z listą zmian i pobieranie z paskiem postępu. */
    @Test
    fun updateBanner() {
        val info = pl.ktotaniej.update.UpdateInfo(
            versionCode = 124, versionName = "1.0.123",
            apkUrl = "https://github.com/Yevheniimakhota/KtoTanej/releases/download/v1.0.123/KtoTaniej.apk",
            sha256 = "0".repeat(64), size = 12_000_000,
            notes = "- Alkohol z powrotem: kategoria „alkohol” i potwierdzenie 18+\n- Aldi: cena za kg nie udaje już starej ceny\n- Szybsze odświeżanie ofert",
        )
        compose.setContent {
            KtoTaniejTheme {
                androidx.compose.foundation.layout.Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    pl.ktotaniej.ui.components.UpdateBanner(
                        info, pl.ktotaniej.update.DownloadState.Idle, false, {}, {}, {}, {}, {}, {}, {},
                    )
                    pl.ktotaniej.ui.components.UpdateBanner(
                        info, pl.ktotaniej.update.DownloadState.Running(info, 0.42f), false, {}, {}, {}, {}, {}, {}, {},
                    )
                    pl.ktotaniej.ui.components.UpdateBanner(
                        info, pl.ktotaniej.update.DownloadState.Failed(info, pl.ktotaniej.update.UpdateProblem.WRONG_SIGNATURE),
                        false, {}, {}, {}, {}, {}, {}, {},
                    )
                }
            }
        }
        waitText("Dostępna nowa wersja 1.0.123")
        waitText("Pobieranie… 42%")
        shot("39_update_banner_pl")
    }
}
