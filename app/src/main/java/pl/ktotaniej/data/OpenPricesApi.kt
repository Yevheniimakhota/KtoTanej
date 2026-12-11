package pl.ktotaniej.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Baza produktów Open Food Facts (przez API Open Prices i bezpośrednio) – tylko nazwa, marka,
 * gramatura i zdjęcie po kodzie kreskowym. Ceny bierzemy wyłącznie z gazetek sklepów.
 */
class OpenPricesApi(private val client: OkHttpClient) {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    /** Nie obciążamy serwera społeczności – maks. 4 zapytania naraz. */
    private val limiter = Semaphore(4)

    private suspend fun get(url: HttpUrl): String? = limiter.withPermit {
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Accept", "application/json").build()
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> null
                    !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                    else -> response.body?.string()
                }
            }
        }
    }

    suspend fun product(code: String): Product? {
        val url = BASE.toHttpUrl().newBuilder().addPathSegments("products/code").addPathSegment(code).build()
        val text = get(url) ?: return null
        return parseProduct(text)
    }

    /** Zapasowo – bezpośrednio z Open Food Facts. */
    suspend fun offProduct(code: String): Product? {
        val url = "https://world.openfoodfacts.org/api/v2/product/$code.json".toHttpUrl().newBuilder()
            .addQueryParameter(
                "fields",
                "code,product_name,product_name_pl,brands,quantity,product_quantity,product_quantity_unit,image_front_url,image_front_small_url",
            )
            .build()
        val text = get(url) ?: return null
        return parseOffProduct(code, text)
    }

    suspend fun searchProducts(query: String, field: String, onlyWithPrices: Boolean, page: Int, size: Int): ProductPage {
        val b = BASE.toHttpUrl().newBuilder().addPathSegment("products")
            .addQueryParameter("${field}__like", query)
            .addQueryParameter("order_by", "-price_count")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("size", size.toString())
        if (onlyWithPrices) b.addQueryParameter("price_count__gte", "1")
        val text = get(b.build()) ?: return ProductPage(emptyList(), 0, page, 0)
        return parseProductPage(text)
    }

    // ---- parsowanie (publiczne dla testów) ----

    fun parseProduct(text: String): Product? = json.decodeFromString<ProductDto>(text).toProduct()

    fun parseProductPage(text: String): ProductPage {
        val dto = json.decodeFromString<PageDto<ProductDto>>(text)
        return ProductPage(dto.items.mapNotNull { it.toProduct() }, dto.total, dto.page, dto.pages)
    }

    fun parseOffProduct(code: String, text: String): Product? {
        val r = json.decodeFromString<OffResponse>(text)
        val p = r.product ?: return null
        if (r.status != 1) return null
        return ProductDto(
            code = code,
            productName = p.productNamePl?.takeIf { it.isNotBlank() } ?: p.productName,
            brands = p.brands,
            imageUrl = p.imageFrontUrl ?: p.imageFrontSmallUrl,
            quantity = p.quantity,
            productQuantity = p.productQuantity,
            productQuantityUnit = p.productQuantityUnit,
        ).toProduct()
    }

    companion object {
        const val BASE = "https://prices.openfoodfacts.org/api/v1"
    }
}

data class ProductPage(val products: List<Product>, val total: Int, val page: Int, val pages: Int)

@Serializable
data class PageDto<T>(
    val items: List<T> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val pages: Int = 0,
)

@Serializable
data class ProductDto(
    val code: String? = null,
    @SerialName("product_name") val productName: String? = null,
    val brands: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    val quantity: String? = null,
    @SerialName("product_quantity") val productQuantity: JsonElement? = null,
    @SerialName("product_quantity_unit") val productQuantityUnit: String? = null,
    @SerialName("price_count") val priceCount: Int = 0,
) {
    fun toProduct(): Product? {
        val c = code?.takeIf { it.isNotBlank() } ?: return null
        val q = (productQuantity as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.replace(',', '.')?.toDoubleOrNull() }
        return Product(
            key = c,
            name = productName?.trim().orEmpty(),
            brand = brands?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(2)?.joinToString(", ")?.ifBlank { null },
            quantity = quantity?.trim()?.ifBlank { null },
            quantityValue = q,
            quantityUnit = productQuantityUnit,
            imageUrl = imageUrl,
            priceCount = priceCount,
        )
    }
}

@Serializable
data class OffResponse(val status: Int = 0, val product: OffProduct? = null)

@Serializable
data class OffProduct(
    @SerialName("product_name") val productName: String? = null,
    @SerialName("product_name_pl") val productNamePl: String? = null,
    val brands: String? = null,
    val quantity: String? = null,
    @SerialName("product_quantity") val productQuantity: JsonElement? = null,
    @SerialName("product_quantity_unit") val productQuantityUnit: String? = null,
    @SerialName("image_front_url") val imageFrontUrl: String? = null,
    @SerialName("image_front_small_url") val imageFrontSmallUrl: String? = null,
)
