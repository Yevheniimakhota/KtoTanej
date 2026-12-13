package pl.ktotaniej

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import pl.ktotaniej.ui.AppRoot
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.update.LocalUpdates
import pl.ktotaniej.ui.theme.KtoTaniejTheme
import pl.ktotaniej.util.AppLanguage

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        val repo = app.repo
        setContent {
            KtoTaniejTheme {
                CompositionLocalProvider(LocalRepo provides repo, LocalUpdates provides app.updates) {
                    AppRoot()
                }
            }
        }
    }
}
