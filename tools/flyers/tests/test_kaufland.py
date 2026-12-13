"""Kaufland: oferty z warstwy tekstu gazetek PDF (zapisane słowa z położeniem z kilku stron, bez obrazków).

Oczekiwane wyniki sprawdzone ręcznie ze stronami gazetek („Gazetka tygodnia” 10–16.12, „Ryby z naszej lady”,
„Kaufland” 10–23.12).
"""
import json
import os
import re
import sys
import types
import unittest
from datetime import date

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from ktfeed import gazetki  # noqa: E402
from ktfeed import kaufland as K  # noqa: E402

FIXTURE = os.path.join(os.path.dirname(__file__), "fixtures", "kaufland_text.json")

# (nazwa, cena, cena przed obniżką, warunek) – warunek: typ promocji, liczba sztuk, /procent, +L = z kartą
EXPECTED = {
    ("tygodnia", 1): [
        ("Karp świeży patroszony", 22.9, 34.9, "DISCOUNT/34%"),  # 2,29 zł za 100 g
        ("Banany", 3.49, 6.99, "DISCOUNT/50%+L"),
        ("Schab wieprzowy bez kości", 10.99, 21.99, "DISCOUNT/50%"),
        ("Mandarynki", 4.99, 9.99, "DISCOUNT/50%"),
        ("Twaróg sernikowy Président", 8.49, 17.79, "DISCOUNT/52%"),
        ("Majonez dekoracyjny Winiary", 8.99, 13.99, "DISCOUNT/35%"),
    ],
    ("tygodnia", 2): [
        ("Masło Polskie ekstra 82% tł. Mlekovita", 4.49, 5.99, "DISCOUNT/25%"),
        ("Karkówka wieprzowa bez kości", 11.99, 22.99, "DISCOUNT/47%"),
        ("Ser żółty w plastrach Serenada", 3.79, 5.49, "MULTI_BUY2"),
        ("Łosoś norweski filet ze skórą", 49.9, 69.9, "DISCOUNT/28%"),
    ],
    ("tygodnia", 3): [
        ("Olej Beskidzki Bielmar rzepakowy", 5.99, 8.49, "DISCOUNT/29%"),
        ("Mąka Młynpol", 1.79, 1.99, "MULTI_BUY2"),
        ("Napój gazowany Coca-Cola, Coca-Cola Zero", 31.96, None, ""),
    ],
    ("tygodnia", 7): [
        ("Makaron 4-jajeczny Polmak", 2.99, 4.85, "DISCOUNT/38%"),
        ("Majonez kielecki Społem Kielce", 8.99, None, ""),
        ("Ogórki konserwowe Dawtona", 5.99, None, ""),  # „DRUGI 50%” obok dotyczy kasz i ryżu
        ("Ocet spirytusowy Jamar", 3.99, 4.99, "DISCOUNT/20%"),
        ("Olej Beskidzki Bielmar rzepakowy", 5.99, 8.49, "DISCOUNT/29%"),
    ],
    ("tygodnia", 10): [
        ("Batoniki czekoladowe Kinder Chocolate", 7.99, None, ""),
        ("Cukierki czekoladowe Kinder Schoko Bons", 8.99, 11.99, "DISCOUNT/25%"),
        ("Czekolada E. Wedel", 13.99, None, ""),
        ("Czekolada Nussbeisser", 6.99, 7.99, "DISCOUNT/12%"),  # kupon XTRA „0,01” pod spodem to nie ta cena
    ],
    ("tygodnia", 16): [
        ("Deser mleczny Monte", 2.99, 4.19, "DISCOUNT/28%"),  # KUP 1 / KUP 3 / KUP 5 – reszta w notatce
    ],
    ("tygodnia", 19): [
        ("Śmietana 18% tł. Piątnica", 4.29, 5.19, "DISCOUNT/17%"),
        ("Ser Gouda w plastrach", 16.99, 22.99, "DISCOUNT/26%+L"),
        ("Pizza Feliciana Dr. Oetker", 7.99, 11.99, "DISCOUNT/33%"),
        ("Ser Camembert lub Brie Président", 3.99, 6.99, "MULTI_BUY2"),
        ("Napój probiotyczny Actimel", 11.99, 17.99, "DISCOUNT/33%"),
        ("Filety śledziowe Lisner w sosie", 7.49, 10.49, "DISCOUNT/28%"),
    ],
    ("tygodnia", 22): [
        ("Piwo 5,2% alk. Warka", 2.99, None, "MULTI_BUY6"),  # alkohol – w aplikacji po potwierdzeniu wieku
        ("Piwo 5,8% alk. Harnaś", 2.89, None, "MULTI_BUY6"),
        ("Napój gazowany Pepsi, Pepsi Zero", 15.96, None, ""),
        ("Napój niegazowany Hortex", 2.99, None, ""),
        ("Sok 100% pomarańczowy Tymbark", 5.99, None, ""),
        ("Napój energetyzujący Red Bull", 15.96, 25.96, "DISCOUNT/38%"),
        ("Woda źródlana Żywiec Zdrój", 2.99, 4.39, "DISCOUNT/31%+L"),
    ],
    ("tygodnia", 29): [  # kupony w aplikacji „1 za 9,99 zł”
        ("Migdały prażone solone", 9.99, 14.99, "DISCOUNT/33%+L"),
        ("Grejpfruty czerwone", 5.49, 6.99, "DISCOUNT/21%+L"),
        ("Pomelo żółte", 6.99, 9.99, "DISCOUNT/30%+L"),
        ("Truskawki", 11.99, 17.99, "DISCOUNT/33%+L"),
        ("Daktyle San Lucar", 6.99, 9.99, "DISCOUNT/30%+L"),
        ("Czosnek", 1.69, 1.99, "DISCOUNT/15%+L"),
    ],
    ("ryby", 1): [
        ("Dorsz atlantycki polędwica", 99.9, None, ""),
        ("Pstrąg łososiowy filet ze skórą", 54.9, None, ""),
        ("Halibut tusza", 54.9, None, ""),
        ("Sandacz filet ze skórą", 69.9, None, ""),
    ],
    ("leaflet", 10): [
        ("Kiełbasa Sława z gęsiną", 11.99, 14.99, "DISCOUNT/20%"),
        ("Krakowska sucha z szynki Tarczyński", 19.99, 29.99, "DISCOUNT/33%"),
        ("Polędwiczka łososiowa Sława wiśnią wędzona", 34.9, 39.9, "DISCOUNT/12%"),
        ("Szynka, Bekon Sokołów pieczone", 9.99, 12.99, "DISCOUNT/23%"),
        ("Zestaw Konesera Balcerzak miks wędlin", 6.99, 8.99, "DISCOUNT/22%"),
        ("Kabanosy Staropolskie Olewnik", 8.99, None, ""),
        ("Boczek klasyczny Krakus wędzony lub wędzony parzony", 29.9, None, ""),
        ("Szynka krucha Sława", 34.9, 39.9, "DISCOUNT/12%"),
    ],
}


def load():
    with open(FIXTURE, encoding="utf-8") as f:
        return json.load(f)


def page_of(pg):
    return {"width": pg["width"], "height": pg["height"],
            "lines": [[{"x0": a, "y0": b, "x1": c, "y1": d, "text": t} for a, b, c, d, t in ws] for ws in pg["lines"]]}


def flyer_for(key):
    end = date(2026, 12, 23) if key == "leaflet" else date(2026, 12, 16)
    return dict(id="1", title={"tygodnia": "Gazetka tygodnia"}.get(key, key), url=None, start=date(2026, 12, 10), end=end)


def cond(o):
    pr = o.get("promo") or {}
    return (pr.get("type", "") + (str(pr["qty"]) if pr.get("qty") else "")
            + (f"/{pr['percent']}%" if pr.get("percent") else "") + ("+L" if pr.get("loyalty") else ""))


def offers_of(fx, key, no):
    d = fx[key]
    flyer = flyer_for(key)
    out = []
    for r in K.parse_page(page_of(d["pages"][str(no)]), d["sizes"], no, flyer):
        o = K.to_offer(r, flyer, f"1-{no}-{r['idx']}")
        if o:
            out.append(o)
    return out


class KauflandPagesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.fx = load()

    def test_prices_and_conditions(self):
        for (key, no), want in EXPECTED.items():
            got = [(o["name"], o["price"], o.get("regularPrice"), cond(o)) for o in offers_of(self.fx, key, no)]
            self.assertEqual(sorted(want), sorted(got), f"{key} str. {no}")

    def test_units_packaging_and_notes(self):
        by = {o["name"]: o for key, no in EXPECTED for o in offers_of(self.fx, key, no)}
        karp = by["Karp świeży patroszony"]
        self.assertTrue(karp["perKg"])
        self.assertIn("cena za 100 g: 2,29 zł", karp["note"])
        self.assertTrue(by["Banany"]["perKg"])
        self.assertIn("cena do 2 kg", by["Banany"]["note"])
        self.assertIn("z kartą", by["Banany"]["note"])
        self.assertEqual("200 g", by["Masło Polskie ekstra 82% tł. Mlekovita"]["packaging"])
        self.assertEqual("4 x 2 l", by["Napój gazowany Coca-Cola, Coca-Cola Zero"]["packaging"])
        self.assertIn("cena za 4-pak", by["Napój gazowany Coca-Cola, Coca-Cola Zero"]["note"])
        serenada = by["Ser żółty w plastrach Serenada"]
        self.assertEqual(2, serenada["promo"]["qty"])
        self.assertIn("drugi produkt 60% taniej", serenada["note"])
        monte = by["Deser mleczny Monte"]
        self.assertIn("od 3 szt.: 2,69 zł/szt.; od 5 szt.: 2,39 zł/szt.", monte["note"])
        self.assertIn("kupon w aplikacji", by["Czosnek"]["note"])
        self.assertIn("Gazetka tygodnia, str. 1", karp["note"])
        self.assertIn("cena do 3 opak.", by["Twaróg sernikowy Président"]["note"])

    def test_dates_from_page_headers(self):
        fx = self.fx
        days = {(key, no): {(o["validFrom"], o["validTo"]) for o in offers_of(fx, key, no)} for key, no in EXPECTED}
        self.assertEqual({("2026-12-10", "2026-12-16")}, days[("tygodnia", 1)])  # „OD CZWARTKU 10.12 DO ŚRODY 16.12”
        self.assertEqual({("2026-12-10", "2026-12-16")}, days[("tygodnia", 2)])  # „OD CZWARTKU 10.12” + koniec gazetki
        self.assertEqual({("2026-12-10", "2026-12-23")}, days[("leaflet", 10)])

    def test_alcohol_has_its_own_category_and_whole_brands_are_not_offers(self):
        found = [o for key, no in EXPECTED for o in offers_of(self.fx, key, no)]
        beer = [o for o in found if re.search(r"piwo|alk\.", o["name"], re.I)]
        self.assertTrue(beer)
        self.assertEqual({"alkohol"}, {o["category"] for o in beer})  # aplikacja pokaże po potwierdzeniu wieku
        self.assertFalse([o for o in found if o["name"].lower().startswith("wszystkie")])

    def test_text_sizes_from_name_and_description_pairs(self):
        # w pliku z próbkami współrzędne są zaokrąglone, więc wysokości mogą się różnić o ułamek punktu
        for key in ("tygodnia", "ryby"):
            pages = [page_of(p) for p in self.fx[key]["pages"].values()]
            name_h, detail_h = K.text_sizes(pages)
            self.assertAlmostEqual(self.fx[key]["sizes"][0], name_h, delta=0.25)
            self.assertLess(detail_h, 0.93 * name_h)


class KauflandHelpersTest(unittest.TestCase):
    def w(self, x0, y0, x1, y1, t):
        return {"x0": x0, "y0": y0, "x1": x1, "y1": y1, "text": t}

    def test_segments_split_zloty_and_grosze(self):
        segs = K.segments([self.w(100, 100, 120, 147, "4"), self.w(122, 104, 145, 129, "49")])
        self.assertEqual(["4", "49"], [s["text"] for s in segs])
        segs = K.segments([self.w(10, 10, 40, 21, "Masło"), self.w(43, 10, 70, 21, "Polskie")])
        self.assertEqual(["Masło Polskie"], [s["text"] for s in segs])

    def test_percent_from_single_characters(self):
        segs = [self.w(10, 10, 20, 52, "-"), self.w(22, 10, 40, 52, "3"), self.w(41, 10, 59, 52, "8"),
                self.w(60, 15, 80, 48, "%"), self.w(22, 20, 30, 45, "3"), self.w(31, 20, 45, 46, "5%")]
        self.assertIn(38, K.percents(segs))

    def test_pack_and_pieces(self):
        self.assertEqual([0.2], K.pack_kg("200 g opakowanie (=100 g 2,25)"))
        self.assertEqual([0.35, 0.33], K.pack_kg("różne rodzaje 350/330 g opakowanie"))
        self.assertEqual([8.0, 2.0], K.pack_kg("4 x 2 l opakowanie (=1 l 4,00)"))
        self.assertEqual([20], K.pieces("kl. M 20 szt. opakowanie (=1 szt. 0,80)"))
        self.assertEqual([12], K.pieces("9 + 3 szt. opakowanie"))
        self.assertEqual("100g", K.by_weight("filet ze skórą 100 g"))
        self.assertEqual("kg", K.by_weight("luzem 1 kg"))
        self.assertIsNone(K.by_weight("różne rodzaje 1 kg opakowanie"))
        self.assertEqual([(22.5, False)], K.unit_prices("200 g opakowanie (=100 g 2,25)"))

    def test_brand_goes_after_the_name(self):
        lines = [{"text": "MLEKOVITA"}, {"text": "Masło Polskie"}, {"text": "ekstra 82% tł."}]
        self.assertEqual("Masło Polskie ekstra 82% tł. Mlekovita", K.make_name(lines, "200 g opakowanie"))
        self.assertEqual("Schab wieprzowy bez kości",
                         K.make_name([{"text": "Schab"}, {"text": "wieprzowy"}], "bez kości, najlepszy do pieczenia 1 kg"))
        self.assertEqual("Banany", K.make_name([{"text": "Banany"}], "luzem 1 kg"))

    def test_page_days(self):
        flyer = dict(start=date(2026, 12, 10), end=date(2026, 12, 16))

        def days(text):
            return K.page_days([self.w(10, 9, 300, 32, text)], 779.5, flyer)

        self.assertEqual((date(2026, 12, 10), date(2026, 12, 13)), days("OD CZWARTKU 10.12 DO NIEDZIELI 13.12"))
        self.assertEqual((date(2026, 12, 12), date(2026, 12, 13)), days("SOBOTA 12.12 i NIEDZIELA 13.12"))
        self.assertEqual((date(2026, 12, 11), date(2026, 12, 16)), days("OD PIĄTKU 11.12"))
        self.assertEqual((date(2026, 12, 10), date(2026, 12, 16)), days("NAJLEPSZE PROMOCJE"))

    def test_flyer_dates(self):
        self.assertEqual((date(2026, 12, 14), date(2026, 12, 16)),
                         K.flyer_dates({"start": "2026-12-14", "end": "2026-12-16"}, "x.pdf", date(2026, 12, 12)))
        self.assertEqual((date(2026, 12, 10), date(2026, 12, 16)),
                         K.flyer_dates({}, "2026-12-10_Gazetka.pdf", date(2026, 12, 12)))
        self.assertFalse(K.SKIP_FLYER.search("Barek Kauflandu 10.12.2026 - 23.12.2026"))  # alkohol – czytamy
        self.assertTrue(K.SKIP_FLYER.search("Artykuły przemysłowe 10.12.2026 - 16.12.2026"))
        self.assertFalse(K.SKIP_FLYER.search("Gazetka tygodnia 10.12.2026 - 16.12.2026"))


class CollectTextParserTest(unittest.TestCase):
    def test_text_parser_ignores_ocr_deadline_and_uses_cache(self):
        calls = []

        class Repo:
            def download(self, asset_id, path):
                with open(path, "wb") as f:
                    f.write(b"%PDF")

        def offers_pdf(pdf, flyer):
            calls.append(flyer["title"])
            return [{"name": f"Banany {flyer['title']}", "price": 3.49, "validFrom": "2026-12-10", "validTo": "2026-12-16"}]

        parser = types.SimpleNamespace(TEXT=True, PARSER_VERSION=1, SKIP_FLYER=K.SKIP_FLYER,
                                       flyer_dates=K.flyer_dates, flyer_offers_pdf=offers_pdf)
        release = {"assets": [{"id": 1, "name": "2026-12-10_Gazetka-tygodnia.pdf", "size": 10, "updated_at": "t"},
                              {"id": 2, "name": "2026-12-10_Barek-Kauflandu.pdf", "size": 10, "updated_at": "t"}],
                   "index": {"2026-12-10_Gazetka-tygodnia.pdf": {"title": "Gazetka tygodnia", "start": "2026-12-10",
                                                                  "end": "2026-12-16"},
                             "2026-12-10_Barek-Kauflandu.pdf": {"title": "Barek Kauflandu", "start": "2026-12-10",
                                                                 "end": "2026-12-23"}}}
        offers, cache = gazetki.collect("kaufland", parser, release, {}, date(2026, 12, 12), repo=Repo(), ocr=None,
                                        deadline=0, log=lambda *_: None)
        self.assertEqual(["Gazetka tygodnia", "Barek Kauflandu"], calls)  # bez OCR czas na OCR nie ma znaczenia
        self.assertEqual(2, len(offers))
        offers, _ = gazetki.collect("kaufland", parser, release, cache, date(2026, 12, 12), repo=Repo(), ocr=None,
                                    deadline=0, log=lambda *_: None)
        self.assertEqual(2, len(calls))  # drugi raz z cache
        self.assertEqual(2, len(offers))

    def test_new_parser_version_without_ocr_time_keeps_old_offers(self):
        class Repo:
            def download(self, asset_id, path):
                raise AssertionError("bez czasu na OCR nie pobieramy gazetki")

        parser = types.SimpleNamespace(PARSER_VERSION=2, SKIP_FLYER=K.SKIP_FLYER, flyer_dates=K.flyer_dates)
        release = {"assets": [{"id": 1, "name": "2026-12-10_Gazetka.pdf", "size": 10, "updated_at": "t"}],
                   "index": {"2026-12-10_Gazetka.pdf": {"title": "Gazetka", "start": "2026-12-10",
                                                         "end": "2026-12-16"}}}
        old = {"2026-12-10_Gazetka.pdf": {"fp": "10:t", "v": 1, "end": "2026-12-16", "offers": [
            {"name": "Banany", "price": 3.49, "validFrom": "2026-12-10", "validTo": "2026-12-16"}]}}
        offers, cache = gazetki.collect("biedronka", parser, release, old, date(2026, 12, 12), repo=Repo(),
                                        ocr=None, deadline=0, log=lambda *_: None)
        self.assertEqual(["Banany"], [o["name"] for o in offers])
        self.assertEqual(1, cache["2026-12-10_Gazetka.pdf"]["v"])  # następnym razem odczyt nową wersją


if __name__ == "__main__":
    unittest.main()
