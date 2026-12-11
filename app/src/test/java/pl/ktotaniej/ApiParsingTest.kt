package pl.ktotaniej

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ktotaniej.data.OpenPricesApi

/** Parsowanie prawdziwych odpowiedzi API zapisanych w src/test/resources. */
class ApiParsingTest {
    private val api = OpenPricesApi(OkHttpClient())
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test
    fun productsPage() {
        val page = api.parseProductPage(res("products_maslo.json"))
        assertTrue(page.products.isNotEmpty())
        assertTrue(page.products.all { it.name.isNotBlank() })
        assertTrue(page.products.first().priceCount >= 1)
    }

    @Test
    fun productByCode() {
        val p = api.parseProduct(res("product_code.json"))
        assertNotNull(p)
        assertEquals("5905784329192", p!!.key)
        assertEquals(1.0 to "l", p.baseAmount)
    }

    @Test
    fun offProduct() {
        val p = api.parseOffProduct("5900512300108", res("off_product.json"))
        assertEquals("Masło extra", p!!.name)
        assertEquals("Mlekovita", p.brand)
        assertEquals(0.2 to "kg", p.baseAmount)
    }
}
