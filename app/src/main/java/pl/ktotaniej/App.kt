package pl.ktotaniej

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.OkHttpClient
import pl.ktotaniej.data.BiedronkaFlyerProvider
import pl.ktotaniej.data.FeedFlyerProvider
import pl.ktotaniej.data.FeedOfferProvider
import pl.ktotaniej.data.OfferFeedClient
import pl.ktotaniej.data.LidlProvider
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.MergedOfferProvider
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.WebOffersStore
import pl.ktotaniej.update.UpdateController
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application() {
    lateinit var repo: Repository
        private set

    /** Aktualizacje z GitHub Releases; null w wersji debug (BuildConfig.SELF_UPDATE). */
    var updates: UpdateController? = null
        private set

    override fun onCreate() {
        super.onCreate()
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("User-Agent", "KtoTaniej-Android/${BuildConfig.VERSION_NAME}")
                        .build(),
                )
            }
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Dino, Aldi, Stokrotka, Biedronka i Kaufland – z pliku ofert zbieranego z gazetek (jedno pobranie);
        // Lidl – ze strony lidl.pl (zdjęcia) i z gazetek w pliku ofert, bez powtórzeń
        // pamięć HTTP: ponowne sprawdzenie pliku bez zmian to odpowiedź 304 bez treści
        val feed = OfferFeedClient(client.newBuilder().cache(Cache(File(cacheDir, "offer-feed"), 10L * 1024 * 1024)).build())
        val web = WebOffersStore(
            File(filesDir, "offers.json"),
            providers = listOf(
                FeedOfferProvider("dino", feed),
                FeedOfferProvider("aldi", feed),
                FeedOfferProvider("stokrotka", feed),
                FeedOfferProvider("biedronka", feed),
                FeedOfferProvider("kaufland", feed),
                FeedOfferProvider("auchan", feed),
                FeedOfferProvider("carrefour", feed),
                MergedOfferProvider(LidlProvider(client), FeedOfferProvider("lidl", feed)),
            ),
            flyerProviders = listOf(
                BiedronkaFlyerProvider(client),
                FeedFlyerProvider("dino", feed),
                FeedFlyerProvider("stokrotka", feed),
            ),
        )
        repo = Repository(OpenPricesApi(client), LocalStore(File(filesDir, "data.json"), scope), web)
        if (BuildConfig.SELF_UPDATE) {
            updates = UpdateController(this, client, repo).also { it.schedule(repo.data.value.settings.autoUpdateCheck) }
        }
        scope.launch(Dispatchers.IO) { runCatching { repo.cleanupImages() } }
        // promocje odświeżamy też przy każdym powrocie do aplikacji (AppRoot)
        scope.launch { runCatching { repo.refreshWebOffers() } }
    }
}
