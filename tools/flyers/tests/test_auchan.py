"""Auchan z PDF: strony gazetek odczytane przez OCR (w fixtures tylko napisy i ich położenie, bez obrazków).

Ceny sprawdzone ręcznie na stronach. Najważniejsze: żadnej złej ceny – lepiej pominąć produkt.
"""
import json
import unittest
from datetime import date
from pathlib import Path

from ktfeed import auchan as A
from ktfeed import biedronka as B

FIXTURE = Path(__file__).parent / "fixtures" / "auchan_ocr.json"
DAYS = {"hiper": (date(2026, 12, 10), date(2026, 12, 16)), "mark": (date(2026, 12, 3), date(2026, 12, 13))}

# (gazetka, strona) → [(początek nazwy, cena w aplikacji, typ promocji, sztuk, cena regularna)]
EXPECTED = {
    ("hiper", 1): [("Kawa ziarnista Davidoff", 49.99, "DISCOUNT", 0, 124.98),
                   ("Łosoś norweski", 49.40, "DISCOUNT", 0, 79.90),
                   ("Kaczka", 13.95, "DISCOUNT", 0, 20.98),
                   ("Majonez dekoracyjny Winiary", 8.98, "MULTI_BUY", 2, 14.97)],
    ("hiper", 2): [("Susz wigilijny", 4.99, "DISCOUNT", 0, 6.98),
                   ("Szynka od szwagra", 24.90, "DISCOUNT", 0, 44.90)],
    ("hiper", 6): [("Jabłka kulinarne", 5.99, "DISCOUNT", 0, 7.99),
                   ("Cytryny", 2.99, "MULTI_BUY", 2, 3.98),
                   ("Banany", 2.95, "DISCOUNT", 0, 6.98),
                   ("Włoszczyzna", 6.99, "DISCOUNT", 0, None),
                   ("Awokado", 4.99, "MULTI_BUY", 2, 5.99),
                   ("Pomidory truskawkowe", 9.99, "DISCOUNT", 0, 16.99)],
    ("hiper", 11): [("Praliny Ferrero", 29.99, "DISCOUNT", 0, None),
                    ("Figurka Teddy", 34.99, None, 0, None),
                    ("Praliny Lindor", 18.99, "DISCOUNT", 0, 26.99),
                    ("Śliwka Nałęczowska", 17.99, None, 0, None),
                    ("Śliwki w czekoladzie", 19.99, "DISCOUNT", 0, 24.58),
                    ("Pierniki", 3.49, "DISCOUNT", 0, 4.29),
                    ("Bezy", 3.99, "DISCOUNT", 0, 4.79)],
    ("hiper", 27): [("Masa makowa", 7.85, "DISCOUNT", 0, 10.28),
                    ("Delicje", 7.50, "MULTI_BUY", 2, 8.48),
                    ("Krem czekoladowo-orzechowy Nutella", 14.45, None, 0, None),
                    ("Dżem Łowicz", 7.54, "DISCOUNT", 0, 8.38),
                    ("Herbata czarna", 11.99, "DISCOUNT", 0, 17.98)],
    ("hiper", 28): [],  # „Na wagę”: ponumerowane zdjęcia, nazwy w legendzie – stronę pomijamy
    ("mark", 6): [("Sok Andros z pomarańczy", 21.59, None, 0, None),
                  ("Sok Andros", 19.79, None, 0, None),
                  ("Sok BIO", 7.49, None, 0, None),
                  ("Rukola", 5.39, None, 0, None),
                  ("Zupa krem", 7.19, None, 0, None),
                  ("Zupa krem z kapusty", 5.99, None, 0, None),
                  ("Mix sałat Party", 7.99, None, 0, None),
                  ("Mix sałat Active", 4.29, None, 0, None),
                  ("Szpinak", 7.19, None, 0, None),
                  ("Kapusta kiszona", 7.99, None, 0, None),
                  ("Kapusta kiszona", 4.69, None, 0, None),
                  ("Ogórki kiszone", 9.99, None, 0, None),
                  ("Surówka", 2.99, None, 0, None),
                  ("Surówka BIO", 8.99, None, 0, None),
                  ("Shot Andros", 3.89, None, 0, None)],
}


def offers_of(page):
    start, end = DAYS[page["flyer"]]
    flyer = dict(id=page["flyer"], title=page["title"], url=None, start=start, end=end, vocab=B.build_vocab([]))
    rereads = page["rereads"]

    def reread(box):
        return rereads.get(f"{round(box['x0'])}:{round(box['y0'])}")

    out = []
    for r in A.parse_page(page["lines"], page["page"], flyer, start, reread):
        o = A.to_offer(r, flyer, f"{page['page']}-{r['idx']}", (start, end))
        if o:
            out.append(o)
    return out


class AuchanPagesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pages = json.loads(FIXTURE.read_text(encoding="utf-8"))
        cls.got = {(p["flyer"], p["page"]): offers_of(p) for p in cls.pages}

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
        self.assertGreaterEqual(found / (found + missing), 0.75, f"znaleziono {found} z {found + missing}")

    def test_loyalty_card_and_per_100g(self):
        losos = next(o for o in self.got[("hiper", 1)] if o["name"].startswith("Łosoś"))
        self.assertTrue(losos["perKg"])
        self.assertTrue(losos["promo"]["loyalty"])
        self.assertIn("cena za 100 g: 4,94 zł", losos["note"])
        self.assertIn("bez karty 5,49 zł za 100 g", losos["note"])
        kawa = next(o for o in self.got[("hiper", 1)] if o["name"].startswith("Kawa"))
        self.assertIn("limit 5 szt.", kawa["note"])

    def test_dates_from_day_banner(self):
        szynka = next(o for o in self.got[("hiper", 2)] if o["name"].startswith("Szynka"))
        self.assertEqual(("2026-12-10", "2026-12-11"), (szynka["validFrom"], szynka["validTo"]))

    def test_legend_page_is_skipped(self):
        self.assertEqual([], self.got[("hiper", 28)])

    def test_flyer_dates_and_skipped_flyers(self):
        self.assertEqual((date(2026, 12, 10), date(2026, 12, 16)),
                         A.flyer_dates({"start": "2026-12-10"}, "x.pdf", date(2026, 12, 12)))
        self.assertTrue(A.SKIP_FLYER.search("Katalog zabawek"))
        self.assertFalse(A.SKIP_FLYER.search("Gazetka Hipermarket"))

    def test_split_name(self):
        self.assertEqual(("Brzuszki łososia wędzone", "150 g"), A._split_name("Brzuszki łososia wędzone, 150 g"))


if __name__ == "__main__":
    unittest.main()


class AuchanApplianceTest(unittest.TestCase):
    """„Markowe Święta”, str. 37: AGD. Wypunktowane cechy sprzętu („● Możliwość dostosowania wielkości kawy”,
    „• Lekki, kompaktowy, z uchwytem”) trafiały do ofert jako napoje i mrożonki."""

    @classmethod
    def setUpClass(cls):
        cls.page = json.loads((Path(__file__).parent / "fixtures" / "auchan_agd.json").read_text(encoding="utf-8"))[0]

    def test_appliance_page_is_skipped(self):
        self.assertEqual([], offers_of(self.page))

    def test_bullet_lines_are_never_names(self):
        # nawet gdyby strona nie została rozpoznana jako AGD – wypunktowania nie są nazwami
        from unittest import mock
        with mock.patch.object(A, "_appliance_page", return_value=False):
            got = offers_of(self.page)
        names = " | ".join(o["name"] for o in got)
        self.assertNotRegex(names, r"(^|\| )[•●·▪◦-]")
        self.assertNotIn("Możliwość", names)
        self.assertNotIn("Zblenduje", names)

    def test_bullet_name_is_rejected(self):
        r = dict(status="ok", price=4.99, name="● Możliwość dostosowania wielkości kawy • Obudowa ze stali nierdzewnej")
        flyer = dict(id="mark", title="Markowe Święta", url=None, vocab=B.build_vocab([]))
        self.assertIsNone(A.to_offer(r, flyer, "37-1", DAYS["mark"]))
        self.assertTrue(A.BULLET.match("• Pojemność 20l"))
        self.assertTrue(A.BULLET.match("- Lekki, kompaktowy"))
        self.assertFalse(A.BULLET.match("-30% taniej"))
        self.assertFalse(A.BULLET.match("Masło ekstra"))
