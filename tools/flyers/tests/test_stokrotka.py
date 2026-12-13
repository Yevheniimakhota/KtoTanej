"""Stokrotka: lista gazetek, odczyt ofert z warstwy tekstowej PDF (zapisane słowa 4 stron), daty i zdjęcia z OFF."""
import json
import os
import shutil
import sys
import unittest
from datetime import date

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

from ktfeed import flyertext as ft  # noqa: E402
from ktfeed import offphoto  # noqa: E402
from ktfeed import stokrotka as st  # noqa: E402


def fixture(name):
    with open(os.path.join(HERE, "fixtures", name), encoding="utf-8") as f:
        return f.read()


def pages():
    """Strony 3, 8, 39 i 47 gazetki Supermarket 10–16.12.2026 (w tej kolejności: str. 1–4 w testach)."""
    data = json.loads(fixture("stokrotka_strony.json"))
    return [{"width": data[n]["width"], "height": data[n]["height"],
             "words": [dict(text=t, x0=a, y0=b, x1=c, y1=d) for t, a, b, c, d in data[n]["words"]]}
            for n in sorted(data, key=int)]


FLYER = {"id": "1498", "title": "Supermarket", "url": "https://stokrotka.pl/oferta/gazetki-promocyjne/supermarket-1498.html",
         "validFrom": "2026-12-10", "validTo": "2026-12-16"}


class ListTest(unittest.TestCase):
    def test_flyers(self):
        fl = st.parse_list(fixture("stokrotka_gazetki.html"))
        self.assertEqual(["1498", "1497", "1496", "1069", "1034"], [f["id"] for f in fl])
        sm = fl[0]
        self.assertEqual("Supermarket", sm["title"])
        self.assertEqual("2026-12-10", sm["validFrom"])
        self.assertEqual("2026-12-16", sm["validTo"])
        self.assertEqual("https://stokrotka.pl/oferta/gazetki-promocyjne/download-file,supermarket-1498.html", sm["pdf"])
        self.assertTrue(sm["cover"].startswith("https://stokrotka.pl/data/"))
        self.assertEqual("Katalog Boże Narodzenie!", fl[3]["title"])
        self.assertEqual("2026-12-28", fl[3]["validTo"])
        # oferty tylko z gazetki „Supermarket”
        self.assertEqual(["1498"], [f["id"] for f in fl if st.is_main(f)])
        feed = st.feed_flyer(sm)
        self.assertEqual("stokrotka:1498", feed["id"])
        self.assertEqual("Gazetka Supermarket", feed["title"])


class TextLayerTest(unittest.TestCase):
    def test_bbox_html(self):
        text = ('<doc><page width="498.9" height="779.5"><flow><block><line>'
                '<word xMin="10.0" yMin="20.0" xMax="30.5" yMax="40.0">MAS&#321;O</word>'
                '<word xMin="32.0" yMin="20.0" xMax="50.0" yMax="40.0">EKSTRA</word>'
                '</line></block></flow></page></doc>')
        pg = ft.parse_bbox_html(text)
        self.assertEqual(1, len(pg))
        self.assertEqual(498.9, pg[0]["width"])
        self.assertEqual(["MASŁO", "EKSTRA"], [w["text"] for w in pg[0]["words"]])
        self.assertEqual(["MASŁO EKSTRA"], [ln["text"] for ln in ft.words_to_lines(pg[0]["words"])])

    def test_two_tags_side_by_side(self):
        # „8” z 8,99 i „9” z 9,99 stoją obok siebie – to dwie cenówki, nie liczba „8 9”
        words = [dict(text="8", x0=185, y0=444, x1=210, y1=490), dict(text="9", x0=257, y0=455, x1=282, y1=488)]
        self.assertEqual(2, len(ft.words_to_lines(words)))


class OffersTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.offers = st.flyer_offers(pages(), FLYER)
        cls.by_name = {o["name"]: o for o in cls.offers}

    def test_count_and_ids(self):
        self.assertGreaterEqual(len(self.offers), 30)
        self.assertEqual(len(self.offers), len({o["id"] for o in self.offers}))
        self.assertTrue(all(o["id"].startswith("web:stokrotka:1498-") for o in self.offers))
        self.assertFalse(any(o.get("imageUrl") for o in self.offers))  # bez wycinków z gazetki

    def test_per_100g_with_app(self):
        o = self.by_name["Schab Hetmański"]
        self.assertEqual(19.9, o["price"])  # 1,99 zł/100 g → za kg
        self.assertTrue(o["perKg"])
        self.assertEqual({"type": "DISCOUNT", "loyalty": True}, o["promo"])
        self.assertEqual(36.9, o["regularPrice"])
        self.assertIn("cena za 100 g: 1,99 zł", o["note"])
        self.assertIn("bez aplikacji: 29,90 zł/kg", o["note"])
        self.assertEqual(29.9, o["nonLoyaltyPrice"])  # cena dla klientów bez aplikacji (za kg)
        self.assertEqual("mieso-i-drob", o["category"])

    def test_multi_buy(self):
        o = self.by_name["Mascarpone Galbani"]
        self.assertEqual(7.99, o["price"])
        self.assertEqual(9.99, o["regularPrice"])  # „Przy zakupie 1 szt.: 9,99 zł”
        self.assertEqual({"type": "MULTI_BUY", "qty": 2}, o["promo"])
        self.assertEqual("250 g", o["packaging"])
        self.assertEqual("Gazetka Supermarket, str. 3", o["note"])
        o = self.by_name["Mleko UHT 3,2% Farm Milk"]
        self.assertEqual({"type": "MULTI_BUY", "qty": 6, "loyalty": True}, o["promo"])
        self.assertEqual(2.59, o["regularPrice"])
        self.assertIn("Limit: 12 szt./aplikacja", o["note"])

    def test_app_multi_with_price_without_app(self):
        o = self.by_name["Ogórki Konserwowe, Kiszone, Korniszony Krakus"]
        self.assertEqual(6.99, o["price"])
        self.assertEqual(9.39, o["regularPrice"])
        self.assertEqual({"type": "MULTI_BUY", "qty": 2, "loyalty": True}, o["promo"])
        self.assertIn("bez aplikacji: 7,99 zł", o["note"])
        self.assertEqual(7.99, o["nonLoyaltyPrice"])
        self.assertNotIn("nonLoyaltyPrice", self.by_name["Mascarpone Galbani"])  # bez aplikacji – brak pola

    def test_days_from_banners(self):
        # „Tylko w sobotę • 12.12” nad bananami i masłem
        self.assertEqual(("2026-12-12", "2026-12-12"),
                         (self.by_name["Banany"]["validFrom"], self.by_name["Banany"]["validTo"]))
        self.assertEqual("2026-12-12", self.by_name["Masło Ekstra Łaciate"]["validTo"])
        # prawa kolumna „Od niedzieli do środy • 13-16.12”
        jaja = self.by_name["Jaja z Wolnego Wybiegu O!jajo"]
        self.assertEqual(("2026-12-13", "2026-12-16"), (jaja["validFrom"], jaja["validTo"]))
        self.assertEqual(8.99, jaja["price"])
        self.assertEqual({"type": "MULTI_BUY", "qty": 3}, jaja["promo"])
        # nagłówek strony „Od czwartku do środy • 10-16.12” = cała gazetka
        self.assertEqual(("2026-12-10", "2026-12-16"),
                         (self.by_name["Cytryny"]["validFrom"], self.by_name["Cytryny"]["validTo"]))

    def test_alcohol_category_and_no_promo_only_tags(self):
        beer = [o for n, o in self.by_name.items() if n.lower().startswith("piwo")]
        self.assertTrue(beer)
        self.assertEqual({"alkohol"}, {o["category"] for o in beer})  # „Corona Extra, Cero 0%” – też alkohol
        self.assertNotIn("Woda Rodowita", self.by_name)  # „4+2 GRATIS” bez ceny
        self.assertNotIn("Alpejskie Mleczko, Czekolada Milka", self.by_name)  # „drugie tańsze -80%” bez ceny


def tiny_pdf():
    """Najprostszy PDF: jedna strona 200×300 pt z napisem „MLEKO 2,99” – do sprawdzenia narzędzi poppler."""
    stream = b"BT /F1 24 Tf 20 250 Td (MLEKO 2,99) Tj ET"
    objs = [b"<< /Type /Catalog /Pages 2 0 R >>",
            b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 300] /Contents 4 0 R "
            b"/Resources << /Font << /F1 5 0 R >> >> >>",
            b"<< /Length %d >>\nstream\n" % len(stream) + stream + b"\nendstream",
            b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"]
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, o in enumerate(objs, 1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % i + o + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1)
    out += b"".join(b"%010d 00000 n \n" % off for off in offsets)
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, xref)
    return bytes(out)


@unittest.skipUnless(shutil.which("pdftotext") and shutil.which("pdftoppm"), "brak programów poppler-utils")
class PopplerTest(unittest.TestCase):
    def test_words(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "g.pdf")
            with open(path, "wb") as f:
                f.write(tiny_pdf())
            pg = ft.pdf_pages(path)
            self.assertEqual(1, len(pg))
            self.assertEqual(["MLEKO", "2,99"], [w["text"] for w in pg[0]["words"]])
            self.assertAlmostEqual(200, pg[0]["width"], delta=1)


class HelpersTest(unittest.TestCase):
    def test_days(self):
        d = date(2026, 12, 10)
        self.assertEqual((date(2026, 12, 10), date(2026, 12, 13)), st.parse_days(" 10-13.12", d))
        self.assertEqual((date(2026, 12, 12), date(2026, 12, 12)), st.parse_days("12.12", d))
        self.assertEqual((date(2026, 12, 10), date(2026, 12, 16)), st.parse_days("10.12-16.12", d))
        # gazetka z przełomu roku
        self.assertEqual((date(2026, 12, 30), date(2027, 1, 3)), st.parse_days("30.12-3.01", date(2026, 12, 29)))
        self.assertIsNone(st.parse_days("bez daty", d))

    def test_names(self):
        self.assertEqual("Masło Ekstra Farm Milk", st.nice_name("MASŁO EKSTRA FARM MILK"))
        self.assertEqual("Mleko UHT 3,2% Farm Milk", st.nice_name("MLEKO UHT 3,2% FARM MILK"))
        self.assertEqual("Napój Coca-Cola, Fanta, Sprite", st.nice_name("NAPÓJ COCA-COLA, FANTA, SPRITE"))
        self.assertEqual("Szynka Wieprzowa O!mięso", st.nice_name("SZYNKA WIEPRZOWA O!MIĘSO*"))
        self.assertEqual("Świeży Płat z Karpia", st.nice_name("ŚWIEŻY PŁAT Z KARPIA"))

    def test_packaging(self):
        self.assertEqual("200 g", st.packaging("200 g; przy zakupie 3 szt.: 14,95 zł/kg"))
        self.assertEqual("4 x 100 g", st.packaging("4 x 100 g; Danone"))
        self.assertEqual("250-350 g", st.packaging("250-350 g; różne rodzaje"))
        self.assertEqual("1,5 l", st.packaging("1,5 l; różne rodzaje"))
        self.assertEqual("10 szt.", st.packaging("10 szt.; klasa wagowa L"))
        self.assertIsNone(st.packaging("Mirko, Sona; 29,90 zł/kg"))

    def test_single_price(self):
        self.assertEqual(4.99, st.single_price("200 g; Przy zakupie 1 szt.: 4,99 zł (24,95 zł/kg)"))
        # tylko cena za kg – przeliczamy na sztukę z gramatury
        self.assertEqual(21.98, st.single_price("250 g; torba; Przy zakupie 1 szt.: 87,92 zł/kg Limit"))
        self.assertIsNone(st.single_price("1 kg"))


class PhotosTest(unittest.TestCase):
    def test_photos_from_off_by_name(self):
        hits = {
            "Masło Ekstra Mlekovita": [{"product_name": "Masło ekstra", "brands": ["Mleczna Dolina"],
                                        "image_front_url": "https://img/zle.jpg"},
                                       {"product_name": "Masło Ekstra", "brands": ["Mlekovita"],
                                        "image_front_url": "https://img/maslo.jpg"}],
            "Kasia": [{"product_name": "Kasia", "brands": ["Kasia"], "image_front_url": "https://img/kasia.jpg"}],
        }
        finder = offphoto.PhotoFinder(search=lambda q, poland: next(
            (v for k, v in hits.items() if offphoto.fold(k).startswith(offphoto.fold(q).split()[0])), []), pause=0)
        offers = [{"id": "1", "name": "Masło Ekstra Mlekovita", "imageUrl": "https://stare/wycinek.jpg"},
                  {"id": "2", "name": "Kasia"}]
        st.add_photos(offers, finder)
        self.assertEqual("https://img/maslo.jpg", offers[0].get("imageUrl"))  # marka musi się zgadzać
        self.assertNotIn("imageUrl", offers[1])  # jedno słowo – za mało, żeby mieć pewność
        # drugi raz – z pamięci, bez zapytań
        n = finder.requests
        st.add_photos(offers, finder)
        self.assertEqual(n, finder.requests)

    def test_brand_alone_is_not_enough(self):
        finder = offphoto.PhotoFinder(search=lambda q, poland: [
            {"product_name": "Pjaustyta šaltai rūkyta lašišų filė", "brands": ["Well Done"],
             "image_front_url": "https://img/losos.jpg"}], pause=0)
        self.assertIsNone(finder.find("Ogórki Korniszony Well Done"))

    def test_same_photo_for_different_products_is_dropped(self):
        finder = offphoto.PhotoFinder(search=lambda q, poland: [
            {"product_name": "Pomidory suszone Powidła śliwkowe", "brands": ["Home Garden"],
             "image_front_url": "https://img/hg.jpg"}], pause=0)
        offers = [{"id": "1", "name": "Pomidory Suszone Home Garden"}, {"id": "2", "name": "Powidła Śliwkowe Home Garden"}]
        st.add_photos(offers, finder)
        self.assertFalse(any(o.get("imageUrl") for o in offers))

    def test_missing_photos_in_all_chains(self):
        hits = [{"product_name": "Margaryna Kasia", "brands": ["Kasia"], "image_front_url": "https://img/kasia.jpg"}]
        finder = offphoto.PhotoFinder(search=lambda q, poland: hits, pause=0)
        offers = [{"id": "a", "name": "Margaryna Kasia"}, {"id": "b", "name": "·Margaryna Kasia, 250 g"},
                  {"id": "c", "name": "Margaryna Kasia", "imageUrl": "https://lidl/kasia.jpg"}]
        self.assertEqual(2, offphoto.add_missing(offers, finder))
        self.assertEqual(["https://img/kasia.jpg"] * 2 + ["https://lidl/kasia.jpg"], [o["imageUrl"] for o in offers])
        # to samo zdjęcie dla różnych produktów – żadnej nie dajemy
        other = [{"id": "d", "name": "Margaryna Kasia Klasyczna"}, {"id": "e", "name": "Margaryna Kasia"}]
        offphoto.add_missing(other, finder)
        self.assertFalse(any(o.get("imageUrl") for o in other))

    def test_photo_search_stops_at_deadline(self):
        finder = offphoto.PhotoFinder(search=lambda q, poland: [], pause=0, deadline=1)
        self.assertIsNone(finder.find("Margaryna Kasia Klasyczna"))
        self.assertEqual(0, finder.requests)
        self.assertEqual({}, finder.cache)  # spróbujemy następnym razem


if __name__ == "__main__":
    unittest.main()
