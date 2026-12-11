package pl.ktotaniej

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import pl.ktotaniej.data.BiedronkaFlyerProvider
import pl.ktotaniej.data.LidlProvider
import pl.ktotaniej.data.LocalStore
import pl.ktotaniej.data.OpenPricesApi
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.WebOffersStore
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application() {
    lateinit var repo: Repository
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
        val web = WebOffersStore(
            File(filesDir, "offers.json"),
            providers = listOf(LidlProvider(client)),
            flyerProviders = listOf(BiedronkaFlyerProvider(client)),
        )
        repo = Repository(OpenPricesApi(client), LocalStore(File(filesDir, "data.json"), scope), web)
        scope.launch(Dispatchers.IO) { runCatching { repo.cleanupImages() } }
        // promocje odświeżamy też przy każdym powrocie do aplikacji (AppRoot)
        scope.launch { runCatching { repo.refreshWebOffers() } }
    }
}
