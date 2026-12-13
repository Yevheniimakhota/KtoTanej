"""Carrefour z PDF: strony gazetek odczytane przez OCR, razem z odczytami żółtych cenówek (page_extras).

W fixtures są tylko napisy, liczby i położenie – bez obrazków. Ceny sprawdzone ręcznie na stronach.
Najważniejsze: żadnej złej ceny – lepiej pominąć produkt.
"""
import json
import unittest
from datetime import date
from pathlib import Path

from ktfeed import biedronka as B
from ktfeed import carrefour as C

FIXTURE = Path(__file__).parent / "fixtures" / "carrefour_ocr.json"
DAYS = {"weekend": (date(2026, 12, 10), date(2026, 12, 13)), "week": (date(2026, 12, 7), date(2026, 12, 13)),
        "next": (date(2026, 12, 14), date(2026, 12, 16))}

# (gazetka, strona) → [(początek nazwy, cena w aplikacji, typ promocji, sztuk, cena regularna)]
EXPECTED = {
    ("weekend", 1): [("Schab wieprzowy bez kości", 9.99, "DISCOUNT", 0, 15.95),
                     ("Ćwiartka z kurczaka", 4.99, "DISCOUNT", 0, 8.99)],
    ("weekend", 4): [("Krewetki tapas Norso", 7.69, "DISCOUNT", 0, 10.99),
                     ("Bagietka z masłem czosnkowym", 2.49, "MULTI_BUY", 2, 2.99),
                     ("Szponder wołowy", 32.99, "DISCOUNT", 0, 39.00),
                     ("Kiełbasa podwawelska Morliny", 14.99, "MULTI_BUY", 2, 19.99),
                     ("Ogórek długi", 1.99, "DISCOUNT", 0, 3.99),
                     ("Schab z czarnuszką", 36.90, "DISCOUNT", 0, 54.90)],
    ("weekend", 5): [("Mleko świeże Łaciate", 2.29, "MULTI_BUY", 3, 3.49),
                     ("Margaryna Kasia", 2.49, "MULTI_BUY", 3, 3.49),
                     ("Ser żółty", 22.90, "DISCOUNT", 0, 32.80),
                     ("Frytki", 8.40, "MULTI_BUY", 2, 11.19)],
    ("weekend", 6): [("Cukier drobny Diamant", 3.49, "DISCOUNT", 0, 4.75),
                     ("Krem orzechowo-czekoladowy Nutella", 25.99, "DISCOUNT", 0, 32.49),
                     ("Kawa mielona", 26.99, "DISCOUNT", 0, 28.99)],
    ("weekend", 8): [("Płyn do mycia naczyń Fairy", 16.99, "DISCOUNT", 0, 22.89),
                     ("Papier toaletowy Velvet", 14.99, "DISCOUNT", 0, 16.99)],
    ("weekend", 10): [("Masło", 3.99, "MULTI_BUY", 3, 5.99),
                      ("Ręcznik papierowy", 10.99, None, 0, None)],
    # marka w wierszu z gramaturą („SMAKIJA 130 g”) i w dwóch wierszach („7 ZBÓŻ” + „BAKOMA”);
    # Danio: „11,98 zł za dwa 4-paki”, cena jednego 4-paku poza zestawem 8,99
    ("week", 31): [("Jogurt Skyr", 2.99, "DISCOUNT", 0, 3.49),
                   ("Jogurt 7 Zbóż Bakoma", 3.99, "DISCOUNT", 0, 5.15),
                   ("Deser Smakija", 2.49, "DISCOUNT", 0, 3.09),
                   ("Serek Danio", 5.99, "MULTI_BUY", 2, 8.99)],
    # „przy zakupie 4-paku / 6-paku”: najniższa cena z 30 dni dotyczy całego opakowania
    ("next", 9): [("Napój gazowany Pepsi", 5.99, "MULTI_BUY", 4, 8.45),
                  ("Woda źródlana Żywiec Zdrój", 1.89, "MULTI_BUY", 6, 2.58)],
}


def offers_of(page):
    start, end = DAYS[page["flyer"]]
    flyer = dict(id=page["flyer"], title="Carrefour: test", url=None, start=start, end=end,
                 vocab=B.build_vocab([]))
    out = []
    for r in C.parse_page(page["lines"], page["page"], flyer, start, page["extras"]):
        o = C.to_offer(r, flyer, f"{page['page']}-{r['idx']}", (start, end))
        if o:
            out.append(o)
    return out


class CarrefourPagesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pages = json.loads(FIXTURE.read_text(encoding="utf-8"))
        cls.got = {(p["flyer"], p["page"]): offers_of(p) for p in cls.pages}

    def offer(self, key, name):
        return next(o for o in self.got[key] if o["name"].startswith(name))

    def test_prices_and_conditions(self):
        found = missing = 0
        for key, got in self.got.items():
            want = EXPECTED[key]
            for o in got:  # każda opublikowana oferta musi być na liście sprawdzonych – z tą samą ceną
                match = [w for w in want if o["name"].startswith(w[0])]
                self.assertTrue(match, f"{key}: nieoczekiwana oferta {o['name']} {o['price']}")
                self.assertTrue(any(abs(o["price"] - w[1]) < 0.005 for w in match),
                                f"{key}: zła cena {o['name']}: {o['price']} zamiast {[w[1] for w in match]}")
            for name, price, ptype, qty, regular in want:
                o = next((o for o in got if o["name"].startswith(name) and abs(o["price"] - price) < 0.005), None)
                if o is None:
                    missing += 1
                    continue
                found += 1
                self.assertEqual(ptype, (o.get("promo") or {}).get("type"), o["name"])
                if qty:
                    self.assertEqual(qty, o["promo"].get("qty"), o["name"])
                self.assertEqual(regular, o.get("regularPrice"), o["name"])
        self.assertGreaterEqual(found / (found + missing), 0.85, f"znaleziono {found} z {found + missing}")

    def test_price_without_app(self):
        # „cena bez apki/Kart – 8,99 zł” różni się od najniższej ceny z 30 dni (10,99 zł)
        o = self.offer(("weekend", 4), "Krewetki tapas Norso")
        self.assertEqual((7.69, 10.99, 8.99), (o["price"], o["regularPrice"], o["nonLoyaltyPrice"]))
        self.assertEqual(15.95, self.offer(("weekend", 1), "Schab wieprzowy bez kości")["nonLoyaltyPrice"])
        self.assertNotIn("nonLoyaltyPrice", self.offer(("weekend", 6), "Cukier drobny Diamant"))

    def test_app_price_and_percent_rounded_down(self):
        krewetki = self.offer(("weekend", 4), "Krewetki")
        self.assertTrue(krewetki["promo"]["loyalty"])
        self.assertEqual(30, krewetki["promo"]["percent"])
        self.assertIn("bez nich 8,99 zł", krewetki["note"])
        self.assertEqual("100 g", krewetki["packaging"])
        schab = self.offer(("weekend", 4), "Schab z czarnuszką")
        self.assertEqual(32, schab["promo"]["percent"])  # 3,69 zamiast 5,49 to 32,8% – na plakietce 32%
        self.assertTrue(schab["perKg"])
        self.assertIn("cena za 100 g: 3,69 zł", schab["note"])
        self.assertNotIn("loyalty", schab["promo"])

    def test_multi_buy_notes(self):
        kielbasa = self.offer(("weekend", 4), "Kiełbasa")
        self.assertIn("drugi produkt 50% taniej", kielbasa["note"])
        self.assertEqual("520 g", kielbasa["packaging"])  # OCR: „5209”, poprawione ceną za kg
        bagietka = self.offer(("weekend", 4), "Bagietka")
        self.assertIn("cena za 1 szt. przy zakupie 2", bagietka["note"])

    def test_multipack_price_per_bottle_has_bottle_volume(self):
        # „6-pak (6 × 1,5 1)”, „1,89 szt. przy zakupie 6-paku” – cena jednej butelki 1,5 l (OCR: l → 1)
        woda = self.offer(("next", 9), "Woda źródlana Żywiec Zdrój")
        self.assertEqual("1,5 l", woda["packaging"])
        self.assertIn("cena za 1 szt. przy zakupie 6-paku (6 x 1,5 l)", woda["note"])
        pepsi = self.offer(("next", 9), "Napój gazowany Pepsi")
        self.assertEqual("1,5 l", pepsi["packaging"])
        # „11,98 zł za dwa 4-paki”: cena jednego 4-paku – gramatura całego 4-paku
        danio = self.offer(("week", 31), "Serek Danio")
        self.assertEqual("4 x 150 g", danio["packaging"])

    def test_day_header_and_footnotes(self):
        maslo = self.offer(("weekend", 10), "Masło")
        self.assertEqual(("2026-12-12", "2026-12-12"), (maslo["validFrom"], maslo["validTo"]))  # „tylko 12.12”
        papier = self.offer(("weekend", 8), "Papier")
        self.assertNotIn("loyalty", papier["promo"])  # przypis u dołu strony nie dotyczy tego kafelka

    def test_flyer_header_title_and_skip(self):
        page = next(p for p in self.pages if p["flyer"] == "weekend" and p["page"] == 1)
        self.assertEqual((date(2026, 12, 10), date(2026, 12, 13)), C.header_days(page["lines"], date(2026, 12, 12)))
        self.assertEqual("Carrefour Market: w sumie od czwartku weekend okazji",
                         C.nice_title("gazetka-carrefour-market-w-sumie-od-czwartku-weekend-okazji-PiY7qY"))
        self.assertEqual("Carrefour Market: w sumie od poniedzialku",
                         C.nice_title("gazetka-carrefour-market-w-sumie-od-poniedzialku-t65PdB"))

    def test_six_or_nine_from_holes(self):
        self.assertEqual("999", C._fix69("666", ["u", "u", "u"]))
        self.assertEqual("769", C._fix69("799", ["", "l", "u"]))
        self.assertEqual("666", C._fix69("666", ["u", "u"]))  # inna liczba znaków – nie zgadujemy

    def test_check_uses_floor_percent_and_totals(self):
        fx = C._facts("cena przed obniżką - 5,49 zł")
        self.assertEqual("ok", C._check(3.69, "100g", "", dict(pct=32), fx))
        self.assertEqual("bad", C._check(3.59, "100g", "", dict(pct=32), fx))
        fx = C._facts("4,98 zł za 2 szt. 1,61/100 g przy 2 szt. cena 1 szt. poza zestawem - 2,99")
        self.assertEqual("ok", C._check(2.49, "szt", "155 g", dict(multi=2), fx))
        self.assertEqual(2.99, fx["single"])
        fx = C._facts("cena 1 opak. poza zestawem - 10,99")
        self.assertEqual("ok", C._check(5.50, "szt", "", dict(multi=2, plus=(1, 1)), fx))
        # Danio: cena jednego 4-paku przy zakupie dwóch
        fx = C._facts("4 x 150 g 11,98 zł za dwa 4-paki 1,00/100 g przy dwóch 4-pakach "
                      "cena jednego 4-paku poza zestawem - 8,99")
        self.assertEqual([(2, 11.98)], fx["totals"])
        self.assertEqual(8.99, fx["single"])
        self.assertEqual("ok", C._check(5.99, "szt", "4 x 150 g", dict(multi=2), fx))
        self.assertEqual([(2, 12.98)], C._facts("12,98 zł za 2-pak")["totals"])


class CarrefourFlyerLinkTest(unittest.TestCase):
    """Indeks Gazetek ma dla Carrefour tylko ścieżki z dysku – wszystkie 334 oferty były bez linku do gazetki."""

    def test_offers_link_to_general_flyers_page(self):
        import types
        from ktfeed import gazetki
        seen = []

        class Repo:
            def download(self, asset_id, path):
                with open(path, "wb") as f:
                    f.write(b"%PDF")

        def offers_pdf(pdf, flyer):
            seen.append(flyer["url"])
            return [{"name": "Masło", "price": 6.99, "url": flyer["url"], "validFrom": "2026-12-10",
                     "validTo": "2026-12-16"}]

        parser = types.SimpleNamespace(TEXT=True, PARSER_VERSION=C.PARSER_VERSION, SKIP_FLYER=C.SKIP_FLYER,
                                       FLYERS_URL=C.FLYERS_URL, flyer_dates=C.flyer_dates, flyer_offers_pdf=offers_pdf)
        name = "gazetka-carrefour-market-w-sumie-od-poniedzialku-Yn7fKQ.pdf"
        release = {"assets": [{"id": 1, "name": name, "size": 10, "updated_at": "t"},
                              {"id": 2, "name": "stara.pdf", "size": 10, "updated_at": "t"}],
                   "index": {name: {"title": "Carrefour Market: w sumie od poniedziałku", "start": "2026-12-10",
                                    "end": "2026-12-16", "url": "C:\\Gazetki\\carrefour\\" + name},
                             "stara.pdf": {"title": "Stara", "start": "2026-12-10", "end": "2026-12-16"}}}
        # oferty odczytane wcześniej (cache) nie mają linku – też go dostają
        old = {"stara.pdf": {"fp": "10:t", "v": C.PARSER_VERSION, "end": "2026-12-16", "offers": [
            {"name": "Banany", "price": 3.49, "validFrom": "2026-12-10", "validTo": "2026-12-16"}]}}
        offers, _ = gazetki.collect("carrefour", parser, release, old, date(2026, 12, 12), repo=Repo(), ocr=None,
                                    deadline=0, log=lambda *_: None)
        self.assertEqual(["https://www.carrefour.pl/gazetka-handlowa"], seen)  # nie ścieżka z dysku
        self.assertEqual({"Masło": C.FLYERS_URL, "Banany": C.FLYERS_URL}, {o["name"]: o.get("url") for o in offers})
        self.assertIn("gazet", C.FLYERS_URL)  # aplikacja (FlyerLinks) traktuje jako gazetkę tylko takie adresy


if __name__ == "__main__":
    unittest.main()
