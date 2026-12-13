"""Biedronka z PDF: strony z próbnych gazetek odczytane przez OCR (zapisane w fixtures, bez obrazków).

Ceny sprawdzone ręcznie na stronach. Najważniejsze: żadnej złej ceny – lepiej pominąć produkt.
"""
import json
import unittest
from datetime import date
from pathlib import Path

from ktfeed import biedronka as B
from ktfeed import tiles as T

FIXTURE = Path(__file__).parent / "fixtures" / "biedronka_ocr.json"
START = {"cnc": date(2026, 12, 10), "tw": date(2026, 12, 11), "fn": date(2026, 12, 8)}

# (gazetka, strona) → [(początek nazwy, cena w aplikacji, typ promocji, sztuk, cena regularna)]
EXPECTED = {
    ("cnc", 1): [("Masło Ekstra z Polskiej Mleczarni", 1.99, "MULTI_BUY", 3, 5.99),
                 ("Twaróg sernikowy Delikate", 4.99, "DISCOUNT", 0, None),
                 ("Banany na wagę", 2.99, "DISCOUNT", 0, None),
                 ("Majonez dekoracyjny Winiary", 9.89, "MULTI_BUY", 2, None),
                 ("Pieczarka", 4.99, "DISCOUNT", 0, None),
                 ("Napój gazowany Coca-Cola Zero", 6.49, "MULTI_BUY", 2, None),
                 ("Schab wieprzowy bez kości", 9.99, "DISCOUNT", 0, None)],
    ("cnc", 4): [("Kawa Ziarnista", 79.99, "BUY_GET", 1, None),
                 ("Krewetki białe blanszowane", 9.99, "MULTI_BUY", 2, 19.99)],
    ("cnc", 8): [("Karp", 24.90, "MULTI_BUY", 3, 64.90),
                 ("Karp filet Marinero", 69.90, None, 0, None)],
    ("cnc", 9): [("Filet z łososia", 49.90, "DISCOUNT", 0, 69.90),
                 ("Świeży filet z pstrąga", 39.90, "DISCOUNT", 0, 59.90)],
    ("cnc", 10): [("Świeży filet z pstrąga", 39.90, "DISCOUNT", 0, 59.90)],
    ("tw", 1): [("Płat ze skórą z karpia", 24.90, "MULTI_BUY", 3, 64.90),
                ("Pomarańcze deserowe", 2.99, "DISCOUNT", 0, 6.99),
                ("Świeży filet z piersi kurczaka", 12.99, "DISCOUNT", 0, 24.90),
                ("Banany na wagę", 2.99, "DISCOUNT", 0, 6.99),
                ("Schab wieprzowy bez kości", 12.99, "DISCOUNT", 0, 21.99),
                ("Szynka klasyczna", 19.90, "DISCOUNT", 0, 34.90),
                ("Masło Ekstra z Polskiej Mleczarni", 1.99, "MULTI_BUY", 3, 5.99),
                ("Napój niegazowany Tymbark", 4.09, "BUY_GET", 3, None)],
    ("tw", 2): [("Dorsz czarny", 17.50, "MULTI_BUY", 2, 29.99),
                ("Kiełbasa Morlińska", 9.99, "MULTI_BUY", 2, 14.69),
                ("Masa krówkowa", 5.00, "MULTI_BUY", 2, 8.99),
                ("Kawa mielona", 14.89, "MULTI_BUY", 2, 19.99)],
    ("tw", 5): [("Awokado", 3.49, "MULTI_BUY", 2, 6.99),
                ("Pomarańcze XL", 4.99, "DISCOUNT", 0, 9.99),
                ("Mandarynka XL", 5.99, "DISCOUNT", 0, 12.99),
                ("Winogrono jasne", 5.99, "MULTI_BUY", 2, 11.99),
                ("Mango", 5.99, "DISCOUNT", 0, None),
                ("Maliny", 9.99, "DISCOUNT", 0, 16.99),
                ("Arbuz mini", 5.99, "DISCOUNT", 0, 9.99)],
    ("fn", 2): [("Mleczna Kanapka Miami", 5.59, "BUY_GET", 2, None),
                ("Maślanka Naturalna", 3.55, "BUY_GET", 2, None),
                ("Kozi serek twarogowy", 4.99, "MULTI_BUY", 2, 6.29),
                ("Margaryna Delma", 3.50, "MULTI_BUY", 2, 5.99)],
    ("fn", 4): [("Ser żółty Gouda", 16.99, "MULTI_BUY", 2, 22.99),
                ("Ser żółty w plastrach Włoszczowa", 8.99, "MULTI_BUY", 2, 14.99),
                ("Ser żółty Edamski", 4.49, "MULTI_BUY", 2, 6.99)],
}


def offers_of(page):
    flyer = dict(id=page["flyer"], title=page["title"], url=None, start=START[page["flyer"]],
                 end=START[page["flyer"]] + B.timedelta(days=6), vocab=B.build_vocab([]))
    rereads = page["rereads"]

    def reread(box):
        return rereads.get(f"{round(box['x0'])}:{round(box['y0'])}")

    out = []
    for r in B.parse_page(page["lines"], page["page"], flyer, flyer["start"], reread):
        o = B.to_offer(r, flyer, f"{page['page']}-{r['idx']}", (flyer["start"], flyer["end"]))
        if o:
            out.append(o)
    return out


class BiedronkaPagesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pages = json.loads(FIXTURE.read_text(encoding="utf-8"))

    def test_prices_and_conditions(self):
        found = missing = 0
        for page in self.pages:
            key = (page["flyer"], page["page"])
            want = EXPECTED[key]
            got = offers_of(page)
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
        self.assertGreaterEqual(found / (found + missing), 0.9, f"znaleziono {found} z {found + missing}")

    def test_dates_from_badges_and_banners(self):
        page = next(p for p in self.pages if (p["flyer"], p["page"]) == ("fn", 4))
        days = {o["name"]: (o["validFrom"], o["validTo"]) for o in offers_of(page)}
        self.assertEqual(("2026-12-08", "2026-12-09"), next(v for k, v in days.items() if "Gouda" in k))
        self.assertEqual(("2026-12-08", "2026-12-13"), next(v for k, v in days.items() if "Edamski" in k))
        page = next(p for p in self.pages if (p["flyer"], p["page"]) == ("cnc", 1))
        self.assertTrue(all(o["validFrom"] == "2026-12-10" and o["validTo"] == "2026-12-13" for o in offers_of(page)))

    def test_per_100g_and_notes(self):
        page = next(p for p in self.pages if (p["flyer"], p["page"]) == ("tw", 1))
        szynka = next(o for o in offers_of(page) if o["name"].startswith("Szynka"))
        self.assertTrue(szynka["perKg"])
        self.assertIn("cena za 100 g: 1,99 zł", szynka["note"])
        self.assertIn("z kartą lub aplikacją Moja Biedronka", szynka["note"])
        self.assertTrue(szynka["promo"]["loyalty"])


class BiedronkaHelpersTest(unittest.TestCase):
    def test_glyph_holes_decide_six_or_nine(self):
        self.assertTrue(T.shape_ok("989", [["u", "ul", "u"], []]))
        self.assertFalse(T.shape_ok("686", [["u", "ul", "u"], []]))
        self.assertIsNone(T.shape_ok("989", [["u", "ul"], []]))

    def test_confirm_drops_contradicting_reads(self):
        line = T.Line(dict(text="686", x0=0, y0=0, x1=100, y1=100, score=0.996))
        tag = dict(kind="price", price=6.86, line=line, score=0.996)
        reads = dict(reads=["989", "989"], shapes=[["u", "ul", "u"], []])
        self.assertEqual((9.89, "checked"), B._confirm(tag, None, "Majonez", [], {}, None, lambda box: reads))
        # bez drugiego odczytu i bez ceny za kg – nie publikujemy
        self.assertEqual("unchecked", B._confirm(tag, None, "Majonez", [], {}, None, None)[1])

    def test_volume_lost_by_ocr_comes_back_from_price_per_litre(self):
        lines = lambda *ts: [T.Line(dict(text=t, x0=0, y0=i * 10, x1=50, y1=i * 10 + 8)) for i, t in enumerate(ts)]
        details = lines("1,75 Í:", "gazowana, niegazowana,", "1,14 zt/l")
        self.assertEqual("Woda źródlana Żywiec Zdrój, 1,75 l",
                         B._with_amount("Woda źródlana Żywiec Zdrój**,", details, 1.99))
        self.assertEqual("Woda", B._with_amount("Woda", details, 3.99))  # cena za litr się nie zgadza
        self.assertEqual("Ser, 500 g", B._with_amount("Ser", lines("500 9", "19,98 zł/kg"), 9.99))

    def test_clean_name(self):
        vocab = B.build_vocab(["Jabłko Gala luz", "Woda niegazowana"])
        self.assertEqual("Napój niegazowany Tymbark, 1,75 l",
                         B._clean_name('Napój niegażowany Tymbark, 1,75I": jabłko-wiśnia', vocab))
        self.assertEqual("Olej Rzepakowy Kujawski, 2 l", B._clean_name("OLEJ RZEPAKOWY KUJAWSKI,2L"))
        self.assertEqual("Pieczarka, opak. 500 g", B._clean_name("Pieçzarka, òpak. 500 g"))
        self.assertEqual("Napój gazowany Coca-Cola Zero Cukru, 2 l", B._clean_name("Napój gazowany Coca-Cola Zero Cukru, 21"))
        self.assertEqual("Ser Gouda Światowid", B._clean_name("Ser Gouda Šwiatowid"))

    def test_second_for_and_gratis_mapping(self):
        flyer = dict(id="t", title="T", url=None, start=date(2026, 12, 11), end=date(2026, 12, 17))
        base = dict(page=1, idx=0, where="below", unit=None, basis="szt", days=None, status="", detail="", box={},
                    score=1.0, qty=None, free=None, second=None)
        r = dict(base, name="Dorsz czarny filet, 475 g", kind="second", second=5, price=None, old=29.99,
                 conds={"second_for": 1.0})
        o = B.to_offer(r, flyer, "1", (flyer["start"], flyer["end"]))
        self.assertEqual((17.5, 29.99, "MULTI_BUY", 2), (o["price"], o["regularPrice"], o["promo"]["type"], o["promo"]["qty"]))
        self.assertIn("drugi za 5 zł", o["note"])
        r = dict(base, name="OLEJ RZEPAKOWY KUJAWSKI, 2 L", kind="gratis", qty=2, free=2, price=None, old=12.99,
                 conds={"loyalty": True})
        o = B.to_offer(r, flyer, "2", (flyer["start"], flyer["end"]))
        self.assertEqual((12.99, "BUY_GET", 2, 2), (o["price"], o["promo"]["type"], o["promo"]["qty"], o["promo"]["free"]))
        # alkohol – oferta z kategorią „alkohol” (aplikacja pokaże ją po potwierdzeniu wieku)
        r = dict(base, name="PIWO ŻYWIEC, 500 ML", kind="gratis", qty=1, free=1, price=None, old=4.0, conds={}, detail="")
        self.assertEqual("alkohol", B.to_offer(r, flyer, "3", (flyer["start"], flyer["end"]))["category"])
        # „WSZYSTKIE …” bez ceny i gratis w mniejszym opakowaniu – pomijamy
        for name, old, detail in (("WSZYSTKIE PRODUKTY BONDUELLE", 4.0, ""),
                                  ("KARP PŁAT ZE SKÓRĄ", 6.49, "Limit dzienny 2 opak. o mniejszej wadze")):
            r = dict(base, name=name, kind="gratis", qty=1, free=1, price=None, old=old, conds={}, detail=detail)
            self.assertIsNone(B.to_offer(r, flyer, "3", (flyer["start"], flyer["end"])), name)

    def test_flyer_dates_from_title(self):
        meta = {"title": "Codziennie niskie ceny – oferta od 10.12", "start": None, "end": None}
        self.assertEqual((date(2026, 12, 10), date(2026, 12, 16)),
                         B.flyer_dates(meta, "codziennie-niskie-ceny-p-oferta-od-10-12.pdf", date(2026, 12, 12)))
        meta = {"title": "X", "start": "2026-12-08", "end": "2026-12-13"}
        self.assertEqual((date(2026, 12, 8), date(2026, 12, 13)), B.flyer_dates(meta, "x.pdf", date(2026, 12, 12)))


if __name__ == "__main__":
    unittest.main()
