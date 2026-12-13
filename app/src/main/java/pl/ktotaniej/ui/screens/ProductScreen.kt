package pl.ktotaniej.ui.screens

import androidx.compose.ui.platform.LocalContext
import android.content.Context
import pl.ktotaniej.data.FlyerLinks
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import android.graphics.Bitmap
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import pl.ktotaniej.ui.components.CropDialog
import pl.ktotaniej.ui.components.ProductPhotoDialog
import pl.ktotaniej.ui.components.rememberPhotoSource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.AddShoppingCart
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import pl.ktotaniej.data.OfferFilter
import pl.ktotaniej.data.OfferLogic
import pl.ktotaniej.data.PromoMath
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.R
import pl.ktotaniej.ui.components.DealsCard
import pl.ktotaniej.ui.components.validityText
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalUriHandler
import pl.ktotaniej.data.OfferSource
import pl.ktotaniej.data.PriceObservation
import pl.ktotaniej.data.Product
import pl.ktotaniej.data.Repository
import pl.ktotaniej.data.Stores
import pl.ktotaniej.ui.LocalAppScope
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalToday
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.ui.components.InfoCard
import pl.ktotaniej.ui.components.ProductImage
import pl.ktotaniej.ui.components.SectionTitle
import pl.ktotaniej.ui.components.StoreBadge
import pl.ktotaniej.ui.components.StoreOfferCard
import pl.ktotaniej.ui.components.promoText
import pl.ktotaniej.ui.components.sourceText
import pl.ktotaniej.ui.theme.LocalPriceColors
import pl.ktotaniej.util.Fmt
import java.time.LocalDate

data class ProductState(
    val product: Product? = null,
    val loading: Boolean = true,
    val error: Boolean = false,
)

class ProductViewModel(private val repo: Repository, private val key: String) : ViewModel() {
    private val _state = MutableStateFlow(ProductState(product = repo.cachedProduct(key)))
    val state = _state.asStateFlow()

    init {
        load(false)
    }

    fun load(force: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = false) }
            if (force) launch { runCatching { repo.refreshWebOffers(force = true) } }
            val product = try {
                repo.product(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = true) }
                null
            }
            val shown = product ?: _state.value.product ?: Product(key = key, name = "")
            _state.update { it.copy(product = shown, loading = false) }
            if (product != null) repo.addRecent(product)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductScreen(
    productKey: String,
    onBack: () -> Unit,
    onAddPrice: (storeId: String?) -> Unit,
    onEditPrice: (id: String) -> Unit,
    /** Gazetka w przeglądarce w aplikacji: adres (z numerem strony, gdy sieć go obsługuje), tytuł, sieć. */
    onOpenFlyer: (url: String, title: String, storeId: String?) -> Unit = { _, _, _ -> },
) {
    val repo = LocalRepo.current
    val vm: ProductViewModel = viewModel(key = "product-$productKey") { ProductViewModel(repo, productKey) }
    val state by vm.state.collectAsStateWithLifecycle()
    val data by repo.data.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val addedText = stringResource(R.string.added_to_compare)
    val web by repo.web.collectAsStateWithLifecycle()
    val today = LocalToday.current
    // zawężenie porównania: za 1 szt. bez warunków, jedno opakowanie, bez innych wariantów
    var singleUnit by rememberSaveable { mutableStateOf(false) }
    var packIndex by rememberSaveable { mutableStateOf(-1) }
    var sameVariant by rememberSaveable { mutableStateOf(false) }
    val current = remember(data, web, today) {
        OfferLogic.current(repo.observations(productKey, data, web), today).filter { it.storeId in data.settings.selectedStores }
    }
    val packs = remember(current) { current.mapNotNull { o -> o.amount?.takeIf { !o.perKg } }.distinct().sortedBy { it.first } }
    val hasConditions = current.any { PromoMath.requiredQty(it.promo) > 1 && it.promo.type != PromoType.NONE }
    val hasVariants = current.any { it.variant != null }
    val filter = OfferFilter(
        singleUnit = singleUnit && hasConditions,
        pack = packs.getOrNull(packIndex)?.takeIf { packs.size > 1 },
        sameVariant = sameVariant && hasVariants,
    )
    val offers = remember(data, web, today, filter) { repo.offers(productKey, data, web, today, filter) }
    val stores = data.settings.selectedStores.mapNotNull(Stores::byId)
    val inCompare = data.compare.any { it.product.key == productKey }
    val product = state.product
    val productDeals = remember(product, data.settings.selectedStores, web, today) {
        product?.let { repo.productDeals(it, data, web, today) }.orEmpty()
    }

    // ---- zdjęcie produktu ----
    var showPhoto by remember { mutableStateOf(false) }
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    val appScope = LocalAppScope.current
    val photoFailed = stringResource(R.string.photo_failed)
    val photoSaved = stringResource(R.string.photo_saved)
    val photos = rememberPhotoSource(
        onImage = { showPhoto = false; cropSource = it },
        onError = { scope.launch { snackbar.showSnackbar(photoFailed) } },
    )
    val hasUserImage = data.productImages.containsKey(productKey)
    if (showPhoto && product != null) {
        ProductPhotoDialog(
            product = product,
            hasUserImage = hasUserImage,
            onDismiss = { showPhoto = false },
            onCamera = photos.camera,
            onGallery = photos.gallery,
            onRemove = { repo.removeProductImage(productKey) },
        )
    }
    cropSource?.let { source ->
        CropDialog(
            bitmap = source,
            allowWhole = true,
            onDismiss = { cropSource = null },
            onDone = { cropped ->
                cropSource = null
                appScope.launch {
                    val ok = runCatching { repo.setProductImage(productKey, cropped) }.isSuccess
                    snackbar.showSnackbar(if (ok) photoSaved else photoFailed)
                }
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.product_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = {
                    IconButton(onClick = { vm.load(true) }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.refresh)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.loading) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            if (product != null) {
                item { ProductHeader(product, onPhoto = { showPhoto = true }) }
            } else if (state.loading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
            if (product != null && product.name.isBlank() && !state.loading) {
                item { InfoCard(stringResource(R.string.unknown_product_hint)) }
            }
            if (state.error) {
                item { Message(stringResource(R.string.error_network), stringResource(R.string.retry)) { vm.load(true) } }
            }

            // oszczędność
            val cheapest = offers.cheapest
            val saving = offers.saving
            if (cheapest != null && saving != null && saving > 0.009) {
                item {
                    val colors = LocalPriceColors.current
                    Text(
                        stringResource(
                            when (offers.basis) {
                                "l" -> R.string.savings_per_l
                                "kg" -> R.string.savings_per_kg
                                else -> R.string.savings
                            },
                            cheapest.store.name,
                            Fmt.price(saving),
                        ),
                        color = colors.cheapFg,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.cheapBg).padding(10.dp),
                    )
                }
            }

            item { SectionTitle(stringResource(R.string.prices_in_stores)) }
            offers.unit?.let { unit ->
                item {
                    Text(
                        stringResource(
                            when (unit) {
                                "l" -> R.string.compare_per_l
                                "szt" -> R.string.compare_per_szt
                                else -> R.string.compare_per_kg
                            },
                        ),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (hasConditions || packs.size > 1 || hasVariants) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasConditions) {
                            FilterChip(selected = singleUnit, onClick = { singleUnit = !singleUnit }, label = { Text(stringResource(R.string.filter_single_unit)) })
                        }
                        if (hasVariants) {
                            FilterChip(selected = sameVariant, onClick = { sameVariant = !sameVariant }, label = { Text(stringResource(R.string.filter_same_variant)) })
                        }
                        if (packs.size > 1) {
                            FilterChip(selected = packIndex !in packs.indices, onClick = { packIndex = -1 }, label = { Text(stringResource(R.string.filter_all_packs)) })
                            packs.forEachIndexed { i, pack ->
                                FilterChip(selected = packIndex == i, onClick = { packIndex = if (packIndex == i) -1 else i }, label = { Text(Fmt.pack(pack)) })
                            }
                        }
                    }
                }
            }
            // sklepy z ceną – od najtańszego, potem stare ceny i ceny tylko z cudzą kartą; sieci bez ceny – w jednej linii
            val sorted = stores.filter { offers.byStore[it.id] != null }.sortedWith(
                compareBy(
                    { s -> offers.byStore[s.id]?.let { if (it.comparable) 0 else 1 } ?: 2 },
                    { s -> offers.byStore[s.id]?.let { offers.value(it) } ?: Double.MAX_VALUE },
                ),
            )
            val noPrice = stores.filter { offers.byStore[it.id] == null }
            items(sorted.chunked(2)) { pair ->
                val context = LocalContext.current
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { store ->
                        StoreOfferCard(
                            store = store,
                            offer = offers.byStore[store.id],
                            cheapest = offers.cheapestStoreId == store.id,
                            product = product,
                            onAdd = { onAddPrice(store.id) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onOpenFlyer = { link -> onOpenFlyer(link.url, flyerTitle(context, store.name, link), store.id) },
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            if (noPrice.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.no_price_stores, noPrice.joinToString(", ") { it.name }),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onAddPrice(null) }) { Text(stringResource(R.string.add_price)) }
                    }
                }
            }
            // „3+3 na wszystkie jogurty Danone” – promocje bez ceny, które obejmują ten produkt
            if (productDeals.isNotEmpty()) {
                item(key = "deals") {
                    val context = LocalContext.current
                    DealsCard(
                        title = stringResource(R.string.deals_product_title),
                        deals = productDeals,
                        today = today,
                        onOpenFlyer = { d, link ->
                            onOpenFlyer(link.url, flyerTitle(context, Stores.byId(d.storeId)?.name ?: d.storeId, link), d.storeId)
                        },
                        key = productKey,
                        shown = 3,
                    )
                }
            }
            item {
                Text(stringResource(R.string.price_disclaimer), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (offers.upcoming.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.upcoming_title), Modifier.padding(top = 4.dp)) }
                items(offers.upcoming.take(10)) { obs -> UpcomingRow(obs, today) }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onAddPrice(null) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.LocalOffer, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.add_price), maxLines = 1)
                    }
                    Button(
                        onClick = {
                            product?.takeIf { it.name.isNotBlank() }?.let {
                                repo.addToCompare(it)
                                scope.launch { snackbar.showSnackbar(addedText) }
                            }
                        },
                        enabled = !inCompare && product != null && product.name.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(if (inCompare) Icons.Filled.Check else Icons.Outlined.AddShoppingCart, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(if (inCompare) R.string.in_compare else R.string.add_to_compare), maxLines = 1)
                    }
                }
            }

            val own = web.offer(productKey)
            val siteUrl = own?.url
            val flyer = own?.let { FlyerLinks.of(it.storeId, it.url, it.note) }
            if (flyer != null) {
                item {
                    val title = flyerTitle(LocalContext.current, Stores.byId(own.storeId)?.name ?: own.storeId, flyer)
                    TextButton(onClick = { onOpenFlyer(flyer.url, title, own.storeId) }) {
                        Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(flyer.page?.let { stringResource(R.string.open_flyer_page, it) } ?: stringResource(R.string.open_flyer))
                    }
                }
            } else if (siteUrl != null) {
                item {
                    val uri = LocalUriHandler.current
                    TextButton(onClick = { runCatching { uri.openUri(siteUrl) } }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.open_store_site))
                    }
                }
            }

            item { SectionTitle(stringResource(R.string.price_history), Modifier.padding(top = 6.dp)) }
            if (offers.history.isEmpty() && !state.loading) {
                item { InfoCard(stringResource(R.string.no_history)) }
            }
            items(offers.history.take(60)) { obs ->
                HistoryRow(obs, today, onEdit = obs.userPriceId?.let { id -> { onEditPrice(id) } })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
            item {
                Text(
                    stringResource(R.string.data_attribution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun ProductHeader(product: Product, onPhoto: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val photoLabel = stringResource(R.string.photo_edit)
        Box(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = photoLabel, onClick = onPhoto).semantics { contentDescription = photoLabel }) {
            ProductImage(product, 84.dp)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                product.name.ifBlank { stringResource(R.string.unknown_product) },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            val sub = listOfNotNull(product.brand, product.quantity).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                product.isCategory -> Text(stringResource(R.string.produce_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                product.ean != null -> Text(stringResource(R.string.ean_label, product.ean!!), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Promocja, która się dopiero zacznie: „Lidl · tylko 12.12 · z kartą/aplikacją   19,99 zł”. */
@Composable
private fun UpcomingRow(obs: PriceObservation, today: LocalDate) {
    val store = Stores.byId(obs.storeId)
    val colors = LocalPriceColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (store != null) StoreBadge(store, small = true)
        Spacer(Modifier.width(8.dp))
        Text(
            listOfNotNull(validityText(obs.validFrom, obs.validTo, today), promoText(obs.promo)).joinToString(" · "),
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(Fmt.price(obs.price) + if (obs.perKg) "/kg" else "", fontWeight = FontWeight.Bold, color = colors.promoFg)
            obs.regularPrice?.let { Text(Fmt.price(it), fontSize = 11.sp, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun HistoryRow(obs: PriceObservation, today: LocalDate, onEdit: (() -> Unit)?) {
    val store = Stores.byId(obs.storeId)
    Row(
        Modifier.fillMaxWidth().then(if (onEdit != null) Modifier.clickable(onClick = onEdit) else Modifier).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (store != null) StoreBadge(store, small = true) else Text(obs.storeName, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                obs.city?.let { Text("  $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            val meta = listOfNotNull(
                sourceText(obs.source),
                validityText(obs.validFrom, obs.validTo, today) ?: obs.date?.let { Fmt.date(it) },
                promoText(obs.promo),
            ).joinToString(" · ")
            Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                Fmt.price(obs.price) + if (obs.perKg) "/kg" else "",
                fontWeight = FontWeight.Bold,
                color = if (obs.promo.isPromo) LocalPriceColors.current.promoFg else MaterialTheme.colorScheme.onSurface,
            )
            obs.regularPrice?.let { Text(Fmt.price(it), fontSize = 11.sp, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (onEdit != null && obs.source != OfferSource.OPEN_PRICES && obs.source != OfferSource.STORE_SITE) {
            Icon(Icons.Outlined.Edit, null, Modifier.padding(start = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** „Biedronka: Codziennie niskie ceny P - oferta od 07.12, str. 76” – tytuł gazetki otwartej na stronie. */
fun flyerTitle(context: Context, storeName: String, link: FlyerLinks.Link): String {
    val title = link.title?.let { if (it.contains(storeName, ignoreCase = true)) it else "$storeName: $it" } ?: storeName
    return link.page?.let { "$title, " + context.getString(R.string.flyer_page, it) } ?: title
}
