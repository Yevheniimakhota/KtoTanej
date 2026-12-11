package pl.ktotaniej.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import pl.ktotaniej.R
import pl.ktotaniej.ui.LocalSnackbar
import java.io.File
import kotlin.coroutines.resume

/**
 * Gazetka sklepu otwarta w aplikacji – dokładnie tak, jak na stronie sklepu w przeglądarce.
 * „Odczytaj ceny” robi zdjęcie widocznej strony i przekazuje je do rozpoznawania tekstu,
 * gdzie użytkownik zaznacza cenę produktu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlyerViewerScreen(
    url: String,
    title: String,
    onBack: () -> Unit,
    onCaptured: (imageUri: String) -> Unit,
) {
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val failedText = stringResource(R.string.ocr_failed)
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    // po powrocie z dodawania ceny gazetka otwiera się na tej samej stronie (np. …#page=5)
    var lastUrl by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler {
        val w = webView
        if (w != null && w.canGoBack()) w.goBack() else onBack()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = {
                    IconButton(onClick = {
                        val current = webView?.url ?: url
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(current))) }
                    }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.open_in_browser)) }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    val w = webView ?: return@ExtendedFloatingActionButton
                    if (busy) return@ExtendedFloatingActionButton
                    busy = true
                    scope.launch {
                        val uri = runCatching { captureToFile(context, w) }.getOrNull()
                        busy = false
                        if (uri != null) onCaptured(uri) else snackbar.showSnackbar(failedText)
                    }
                },
                icon = { Icon(Icons.Outlined.DocumentScanner, null) },
                text = { Text(stringResource(R.string.flyer_read_prices)) },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Text(
                stringResource(R.string.flyer_viewer_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        createWebView(ctx, onProgress = { progress = it }, onUrl = { lastUrl = it })
                            .also { it.loadUrl(lastUrl ?: url); webView = it }
                    },
                    onRelease = { it.destroy() },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createWebView(context: Context, onProgress: (Int) -> Unit, onUrl: (String) -> Unit): WebView = WebView(context).apply {
    settings.javaScriptEnabled = true // przeglądarka gazetek na stronach sklepów działa w JavaScripcie
    settings.domStorageEnabled = true
    settings.loadWithOverviewMode = true
    settings.useWideViewPort = true
    // powiększenie palcami – większy tekst lepiej się rozpoznaje
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") return false
            // tel:, intent:, market: itp. – nie otwieramy z gazetki
            return true
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            val scheme = url?.substringBefore(':')?.lowercase()
            if (scheme == "http" || scheme == "https") onUrl(url)
        }
    }
    webChromeClient = object : android.webkit.WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
    }
}

/** Zdjęcie widocznej części strony (jak zrzut ekranu) zapisane do pliku tymczasowego. */
private suspend fun captureToFile(context: Context, view: WebView): String? {
    if (view.width <= 0 || view.height <= 0) return null
    val bitmap = captureView(view) ?: return null
    return withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "ocr/flyer.jpg").also { it.parentFile?.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        Uri.fromFile(file).toString()
    }
}

private suspend fun captureView(view: View): Bitmap? {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    val activity = view.context.findActivity()
    if (activity != null) {
        // PixelCopy kopiuje to, co widać na ekranie (także obrazy rysowane sprzętowo)
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val rect = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
        val ok = suspendCancellableCoroutine { cont ->
            runCatching {
                PixelCopy.request(activity.window, rect, bitmap, { result -> cont.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
            }.onFailure { cont.resume(false) }
        }
        if (ok) return bitmap
    }
    return runCatching {
        view.draw(Canvas(bitmap))
        bitmap
    }.getOrNull()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
