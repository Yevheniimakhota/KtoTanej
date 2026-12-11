package pl.ktotaniej

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import pl.ktotaniej.ui.AppRoot
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.theme.KtoTaniejTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as App).repo
        setContent {
            KtoTaniejTheme {
                CompositionLocalProvider(LocalRepo provides repo) {
                    AppRoot()
                }
            }
        }
    }
}
