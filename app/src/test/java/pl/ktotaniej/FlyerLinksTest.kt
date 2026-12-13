package pl.ktotaniej

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.ktotaniej.data.FlyerLinks

/** Naciśnięcie promocji otwiera gazetkę na stronie z produktem (adresy jak w pliku ofert z 12.12.2026). */
class FlyerLinksTest {
    @Test
    fun pageAndTitleFromNote() {
        val note = "drugi 34% taniej – cena za 1 szt. przy zakupie 2 · Codziennie niskie ceny P - oferta od 07.12, str. 76"
        assertEquals(76, FlyerLinks.page(note))
        assertEquals("Codziennie niskie ceny P - oferta od 07.12", FlyerLinks.flyerTitle(note))
        assertNull(FlyerLinks.page("+ kaucja za opakowanie"))
        assertNull(FlyerLinks.page(null))
    }

    @Test
    fun biedronkaViewerOpensPage() {
        val url = "https://www.biedronka.pl/pl/press,id,abc123,title,codziennie-niskie-ceny-p-oferta-od-07-12#page=1"
        assertEquals(
            "https://www.biedronka.pl/pl/press,id,abc123,title,codziennie-niskie-ceny-p-oferta-od-07-12#page=76",
            FlyerLinks.pageUrl("biedronka", url, 76),
        )
    }

    @Test
    fun lidlAndKauflandLeafletsOpenPage() {
        assertEquals(
            "https://www.lidl.pl/l/pl/gazetki/gazetka-10-12/view/flyer/page/73/ar/0",
            FlyerLinks.pageUrl("lidl", "https://www.lidl.pl/l/pl/gazetki/gazetka-10-12/ar/0", 73),
        )
        assertEquals(
            "https://leaflets.kaufland.com/pl-PL/PL_pl_KDZ_1060_PL50-LFT/view/flyer/page/55/ar/1060",
            FlyerLinks.pageUrl("kaufland", "https://leaflets.kaufland.com/pl-PL/PL_pl_KDZ_1060_PL50-LFT/ar/1060", 55),
        )
        // już otwarta na innej stronie
        assertEquals(
            "https://www.lidl.pl/l/pl/gazetki/g/view/flyer/page/5/ar/0",
            FlyerLinks.pageUrl("lidl", "https://www.lidl.pl/l/pl/gazetki/g/view/flyer/page/2/ar/0", 5),
        )
    }

    @Test
    fun otherFlyersOpenFromStartAndProductPagesAreNotFlyers() {
        val auchan = "https://www.auchan.pl/pl/gazetka/swieta-hipermarket"
        assertEquals(auchan, FlyerLinks.pageUrl("auchan", auchan, 12))
        // Dino podaje stronę produktu – to nie gazetka
        assertNull(FlyerLinks.of("dino", "https://marketdino.pl/produkt/woda-zywiec-1-5l", "Gazetka 50 / 2026, str. 3"))
        assertNull(FlyerLinks.of("carrefour", null, "Carrefour Market: w sumie od poniedziałku, str. 9"))
        // Carrefour: ogólna strona gazetek sieci (bez przejścia do strony)
        val carrefour = FlyerLinks.of("carrefour", "https://www.carrefour.pl/gazetka-handlowa", "Carrefour Market: w sumie od poniedziałku, str. 9")!!
        assertEquals("https://www.carrefour.pl/gazetka-handlowa", carrefour.url)
        assertEquals(9, carrefour.page)
        val link = FlyerLinks.of("stokrotka", "https://www.stokrotka.pl/oferta/gazetki-promocyjne/supermarket-1498.html", "Gazetka Supermarket, str. 54")!!
        assertEquals(54, link.page)
        assertEquals("Gazetka Supermarket", link.title)
    }
}
