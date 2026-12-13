package pl.ktotaniej.ui

import pl.ktotaniej.update.LocalUpdates
import android.net.Uri
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pl.ktotaniej.R
import pl.ktotaniej.data.Repository
import pl.ktotaniej.ui.components.LocalUserImages
import pl.ktotaniej.ui.components.UserImages
import pl.ktotaniej.ui.screens.AddPriceScreen
import pl.ktotaniej.ui.screens.CompareScreen
import pl.ktotaniej.ui.screens.FlyerViewerScreen
import pl.ktotaniej.ui.screens.FlyersScreen
import pl.ktotaniej.ui.screens.ProductScreen
import pl.ktotaniej.ui.screens.ScanScreen
import pl.ktotaniej.ui.screens.SearchScreen
import pl.ktotaniej.ui.screens.StoresScreen
import java.time.Duration
import pl.ktotaniej.util.AppClock

val LocalRepo = staticCompositionLocalOf<Repository> { error("Repository not provided") }
val LocalSnackbar = staticCompositionLocalOf<SnackbarHostState> { error("Snackbar not provided") }

/** Zakres korutyn żyjący dłużej niż pojedynczy ekran (zapis po zamknięciu formularza, komunikaty). */
val LocalAppScope = staticCompositionLocalOf<CoroutineScope> { error("Scope not provided") }

/** Dzisiejsza data – zmienia się o północy i przy powrocie do aplikacji, a z nią to, które promocje obowiązują. */
val LocalToday = compositionLocalOf { AppClock.today() }

const val SCANNED_CODE = "scanned_code"

private data class Tab(val route: String, val label: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab("search", R.string.nav_search, Icons.Outlined.Search),
    Tab("scan", R.string.nav_scan, Icons.Outlined.QrCodeScanner),
    Tab("compare", R.string.nav_compare, Icons.Outlined.ShoppingCart),
    Tab("flyers", R.string.nav_flyers, Icons.Outlined.LocalOffer),
    Tab("stores", R.string.nav_stores, Icons.Outlined.Storefront),
)

object Routes {
    fun product(key: String) = "product/" + Uri.encode(key)
    fun addPrice(key: String? = null, id: String? = null, store: String? = null, image: String? = null, from: String? = null): String {
        val params = listOfNotNull(
            key?.let { "key=" + Uri.encode(it) },
            id?.let { "id=" + Uri.encode(it) },
            store?.let { "store=" + Uri.encode(it) },
            image?.let { "image=" + Uri.encode(it) },
            from?.let { "from=" + Uri.encode(it) },
        )
        return "addprice" + if (params.isEmpty()) "" else "?" + params.joinToString("&")
    }

    fun flyer(url: String, title: String, store: String?, from: String?): String =
        "flyer?url=" + Uri.encode(url) + "&title=" + Uri.encode(title) +
            (store?.let { "&store=" + Uri.encode(it) } ?: "") + (from?.let { "&from=" + Uri.encode(it) } ?: "")
    const val SCAN_PICK = "scan?pick=true"
}

fun NavHostController.openTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun AppRoot() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route?.substringBefore('?')
    val isPick = backStack?.arguments?.getBoolean("pick") == true
    val showBar = tabs.any { it.route == route } && !isPick
    val snackbar = remember { SnackbarHostState() }
    val repo = LocalRepo.current
    val data by repo.data.collectAsStateWithLifecycle()

    val userImages = remember(data.productImages) { UserImages(data.productImages, repo.images.dir) }
    val appScope = rememberCoroutineScope()
    val updates = LocalUpdates.current

    var today by remember { mutableStateOf(AppClock.today()) }
    LifecycleResumeEffect(Unit) {
        today = AppClock.today()
        // promocje ze stron sklepów: pobieramy, jeśli są z poprzedniego dnia lub sprzed kilku godzin
        appScope.launch { runCatching { repo.refreshWebOffers() } }
        // nowa wersja aplikacji: po ~3 s, nie częściej niż co 6 godzin
        updates?.checkInBackground()
        onPauseOrDispose { }
    }
    // uszkodzony plik danych: jeden komunikat (kopia w data.json.broken); snackbar w appScope, bo zmiana flagi
    // restartuje ten efekt
    val dataLoadFailed by repo.dataLoadFailed.collectAsStateWithLifecycle()
    val brokenDataMessage = stringResource(R.string.data_broken)
    LaunchedEffect(dataLoadFailed) {
        if (dataLoadFailed) {
            repo.dataLoadFailureShown()
            appScope.launch {
                snackbar.showSnackbar(brokenDataMessage, withDismissAction = true, duration = SnackbarDuration.Long)
            }
        }
    }
    LaunchedEffect(today) {
        val untilMidnight = Duration.between(AppClock.now(), today.plusDays(1).atStartOfDay()).toMillis()
        delay(untilMidnight.coerceAtLeast(1_000) + 1_000)
        today = AppClock.today()
        runCatching { repo.refreshWebOffers() }
    }

    CompositionLocalProvider(
        LocalSnackbar provides snackbar,
        LocalUserImages provides userImages,
        LocalAppScope provides appScope,
        LocalToday provides today,
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (showBar) {
                    NavigationBar {
                        tabs.forEach { tab ->
                            NavigationBarItem(
                                selected = route == tab.route,
                                onClick = { nav.openTab(tab.route) },
                                icon = {
                                    val count = if (tab.route == "compare") data.compare.size else 0
                                    if (count > 0) {
                                        BadgedBox(badge = { Badge { Text("$count") } }) { Icon(tab.icon, null) }
                                    } else {
                                        Icon(tab.icon, null)
                                    }
                                },
                                label = { Text(stringResource(tab.label), maxLines = 1, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
            NavHost(
                navController = nav,
                startDestination = "search",
                modifier = Modifier.padding(bottom).consumeWindowInsets(bottom),
            ) {
                composable("search") {
                    SearchScreen(
                        onOpen = { nav.navigate(Routes.product(it.key)) },
                        onOpenFlyer = { url, title, store -> nav.navigate(Routes.flyer(url, title, store, null)) },
                    )
                }
                composable(
                    "scan?pick={pick}",
                    arguments = listOf(navArgument("pick") { type = NavType.BoolType; defaultValue = false }),
                ) { entry ->
                    val pick = entry.arguments?.getBoolean("pick") == true
                    ScanScreen(
                        pickMode = pick,
                        onCode = { code ->
                            if (pick) {
                                nav.previousBackStackEntry?.savedStateHandle?.set(SCANNED_CODE, code)
                                nav.popBackStack()
                            } else {
                                nav.navigate(Routes.product(code))
                            }
                        },
                        onBack = { nav.popBackStack() },
                    )
                }
                composable("compare") {
                    CompareScreen(onOpen = { nav.navigate(Routes.product(it)) }, onSearch = { nav.openTab("search") })
                }
                composable("flyers") {
                    FlyersScreen(
                        onAdd = { nav.navigate(Routes.addPrice()) },
                        onEdit = { nav.navigate(Routes.addPrice(id = it)) },
                        onOpen = { nav.navigate(Routes.product(it)) },
                        onOpenFlyer = { url, title, store, from -> nav.navigate(Routes.flyer(url, title, store, from)) },
                    )
                }
                composable("stores") { StoresScreen() }
                composable(
                    "product/{key}",
                    arguments = listOf(navArgument("key") { type = NavType.StringType }),
                ) { entry ->
                    val key = entry.arguments?.getString("key").orEmpty()
                    ProductScreen(
                        productKey = key,
                        onBack = { nav.popBackStack() },
                        onAddPrice = { store -> nav.navigate(Routes.addPrice(key = key, store = store)) },
                        onEditPrice = { id -> nav.navigate(Routes.addPrice(id = id)) },
                        onOpenFlyer = { url, title, store -> nav.navigate(Routes.flyer(url, title, store, null)) },
                    )
                }
                composable(
                    "flyer?url={url}&title={title}&store={store}&from={from}",
                    arguments = listOf(
                        navArgument("url") { type = NavType.StringType; defaultValue = "" },
                        navArgument("title") { type = NavType.StringType; defaultValue = "" },
                        navArgument("store") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("from") { type = NavType.StringType; nullable = true; defaultValue = null },
                    ),
                ) { entry ->
                    val args = entry.arguments
                    FlyerViewerScreen(
                        url = args?.getString("url").orEmpty(),
                        title = args?.getString("title").orEmpty(),
                        onBack = { nav.popBackStack() },
                        onCaptured = { image ->
                            nav.navigate(Routes.addPrice(store = args?.getString("store"), image = image, from = args?.getString("from")))
                        },
                    )
                }
                composable(
                    "addprice?key={key}&id={id}&store={store}&image={image}&from={from}",
                    arguments = listOf(
                        navArgument("key") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("store") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("image") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("from") { type = NavType.StringType; nullable = true; defaultValue = null },
                    ),
                ) { entry ->
                    val scanned by entry.savedStateHandle.getStateFlow<String?>(SCANNED_CODE, null).collectAsStateWithLifecycle()
                    AddPriceScreen(
                        productKey = entry.arguments?.getString("key"),
                        editId = entry.arguments?.getString("id"),
                        presetStore = entry.arguments?.getString("store"),
                        imageUri = entry.arguments?.getString("image"),
                        flyerFrom = entry.arguments?.getString("from"),
                        scannedCode = scanned,
                        onScannedConsumed = { entry.savedStateHandle[SCANNED_CODE] = null },
                        onScan = { nav.navigate(Routes.SCAN_PICK) },
                        onDone = { nav.popBackStack() },
                    )
                }
            }
        }
    }
}
