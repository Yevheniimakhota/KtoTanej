package pl.ktotaniej

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ktotaniej.data.PromoType
import pl.ktotaniej.ocr.FlyerParser
import java.time.LocalDate

class FlyerParserTest {
    private val today = LocalDate.of(2026, 12, 11)
    private fun parse(s: String) = FlyerParser.parse(s, today)

    @Test
    fun multiBuyWithRegularAndUnitPrice() {
        val r = parse("Masło Extra 200 g\n4,99 zł\nprzy zakupie 2 szt.\ncena regularna 6,49 zł\n1 kg = 24,95 zł")
        assertEquals(4.99, r.price!!, 0.001)
        assertEquals(6.49, r.regularPrice!!, 0.001)
        assertEquals(PromoType.MULTI_BUY, r.promo.type)
        assertEquals(2, r.promo.qty)
        assertFalse(r.perKg)
    }

    @Test
    fun buyGetFree() {
        val r = parse("Coca-Cola 1,5 l\n2+1 GRATIS\n7,49 zł")
        assertEquals(PromoType.BUY_GET, r.promo.type)
        assertEquals(2, r.promo.qty)
        assertEquals(1, r.promo.free)
        assertEquals(7.49, r.price!!, 0.001)
    }

    @Test
    fun secondItemDiscount() {
        val r = parse("-50% na drugi produkt\nPepsi 2 l\n6,99 zł")
        assertEquals(PromoType.NTH_DISCOUNT, r.promo.type)
        assertEquals(2, r.promo.qty)
        assertEquals(50, r.promo.percent)
        assertEquals(6.99, r.price!!, 0.001)
    }

    @Test
    fun secondItemDiscountWordFirst() {
        val r = parse("Druga sztuka -70%\nKawa mielona 500 g 24,99 zł")
        assertEquals(PromoType.NTH_DISCOUNT, r.promo.type)
        assertEquals(70, r.promo.percent)
        assertEquals(24.99, r.price!!, 0.001)
    }

    @Test
    fun perKgWithLoyaltyAndDates() {
        val r = parse("Banany luz 3,99 zł/kg z Moją Biedronką\nważne od 11.12 do 14.12")
        assertTrue(r.perKg)
        assertEquals(3.99, r.price!!, 0.001)
        assertTrue(r.promo.loyalty)
        assertEquals(LocalDate.of(2026, 12, 11), r.validFrom)
        assertEquals(LocalDate.of(2026, 12, 14), r.validTo)
        assertEquals("biedronka", r.storeId)
    }

    @Test
    fun nForTotal() {
        val r = parse("Jogurt naturalny 2 za 9,99 zł")
        assertEquals(PromoType.MULTI_BUY, r.promo.type)
        assertEquals(2, r.promo.qty)
        assertEquals(4.995, r.price!!, 0.001)
    }

    @Test
    fun buyThreePayTwo() {
        val r = parse("Kup 3, zapłać za 2\nSer gouda 8,99 zł")
        assertEquals(PromoType.BUY_GET, r.promo.type)
        assertEquals(2, r.promo.qty)
        assertEquals(1, r.promo.free)
        assertEquals(8.99, r.price!!, 0.001)
    }

    @Test
    fun threeForTwoShort() {
        val r = parse("3 za 2 Piwo 0,5 l 3,49 zł")
        assertEquals(PromoType.BUY_GET, r.promo.type)
        assertEquals(2, r.promo.qty)
        assertEquals(1, r.promo.free)
        assertEquals(3.49, r.price!!, 0.001)
    }

    @Test
    fun oldAndNewPriceWithLidlPlusAndRange() {
        val r = parse("LIDL Pomidory 5,99 zł 4,49 zł z Lidl Plus 12.12-15.12")
        assertEquals(4.49, r.price!!, 0.001)
        assertEquals(5.99, r.regularPrice!!, 0.001)
        assertTrue(r.promo.loyalty)
        assertEquals("lidl", r.storeId)
        assertEquals(LocalDate.of(2026, 12, 12), r.validFrom)
        assertEquals(LocalDate.of(2026, 12, 15), r.validTo)
    }

    @Test
    fun volumeIsNotPrice() {
        val r = parse("Wino 0,75 l 19,99 zł")
        assertEquals(19.99, r.price!!, 0.001)
        assertNull(r.regularPrice)
        assertEquals(listOf(19.99), r.prices)
    }

    @Test
    fun yearBoundaryDates() {
        val r = parse("Oferta ważna 29.12 - 04.01")
        assertEquals(LocalDate.of(2026, 12, 29), r.validFrom)
        assertEquals(LocalDate.of(2027, 1, 4), r.validTo)
    }

    @Test
    fun superscriptCentsWithSpace() {
        val r = parse("Olej rzepakowy 1 l 7 99 zł")
        assertEquals(7.99, r.price!!, 0.001)
    }

    @Test
    fun percentOnlyIsDiscount() {
        val r = parse("-30% Płyn do naczyń 6,99")
        assertEquals(PromoType.DISCOUNT, r.promo.type)
    }

    @Test
    fun emptyText() {
        assertTrue(parse("Smacznego!").isEmpty)
    }
}
