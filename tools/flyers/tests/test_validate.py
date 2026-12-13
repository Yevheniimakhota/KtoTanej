"""Sprawdzenie feed.json przed publikacją (ktfeed/validate.py) – po teście na każdą regułę."""
import json
import os
import tempfile
import unittest
from datetime import date
from pathlib import Path
from unittest import mock

from ktfeed import validate as V

TODAY = date(2026, 12, 13)


def offer(i, name="Masło ekstra 200 g", price=6.99, **extra):
    o = {"id": f"web:lidl:{i}", "storeId": "lidl", "name": name, "price": price,
         "url": "https://www.lidl.pl/l/pl/gazetki/g/ar/0", "category": "sery-nabial-i-jaja",
         "validFrom": "2026-12-10", "validTo": "2026-12-16"}
    o.update(extra)
    return {k: v for k, v in o.items() if v is not None}


def check(offers, previous=None, **store):
    stores = {"lidl": {"fetchedAt": 1, "offers": offers, "flyers": [], **store}}
    report = V.check(stores, previous, TODAY)
    return stores["lidl"], report.stores["lidl"]


class DropTest(unittest.TestCase):
    def test_price_not_positive(self):
        got, r = check([offer(1, price=0), offer(2, price=-1.5), offer(3, price=None), offer(4)])
        self.assertEqual(["web:lidl:4"], [o["id"] for o in got["offers"]])
        self.assertEqual(3, r.dropped["cena ≤ 0"])

    def test_valid_from_after_valid_to(self):
        got, r = check([offer(1, validFrom="2026-12-17", validTo="2026-12-16"), offer(2)])
        self.assertEqual(["web:lidl:2"], [o["id"] for o in got["offers"]])
        self.assertEqual(1, r.dropped["validFrom > validTo"])

    def test_short_or_punctuation_only_name(self):
        got, r = check([offer(1, name="ab"), offer(2, name=" •• "), offer(3, name="- , -"), offer(4, name="Kiwi")])
        self.assertEqual(["Kiwi"], [o["name"] for o in got["offers"]])
        self.assertEqual(3, r.dropped["zła nazwa"])

    def test_deals_without_price_are_kept(self):
        deal = {"id": "deal:lidl:1", "storeId": "lidl", "name": "Wszystkie jogurty Zott", "url": "https://x/gazetka",
                "promo": {"type": "BUY_GET", "qty": 2, "free": 1}, "validFrom": "2026-12-10", "validTo": "2026-12-16"}
        bad = dict(deal, id="deal:lidl:2", name="•")
        got, r = check([offer(1)], deals=[deal, bad])
        self.assertEqual(["deal:lidl:1"], [d["id"] for d in got["deals"]])
        self.assertEqual(1, r.dropped["zła nazwa"])


class RegularPriceTest(unittest.TestCase):
    def test_regular_more_than_four_times_price_is_removed(self):
        # Aldi: „CENA REGULARNA: 12,99 zł/kg” przy opakowaniu 250 g czytana jako cena opakowania
        got, r = check([offer(1, price=9.99, regularPrice=51.96), offer(2, price=3.99, regularPrice=5.49)])
        self.assertNotIn("regularPrice", got["offers"][0])
        self.assertEqual(5.49, got["offers"][1]["regularPrice"])
        self.assertEqual(1, r.warnings["cena regularna > 4× (usunięta)"])

    def test_buy_get_and_nth_discount_use_average_price(self):
        buy_get = {"type": "BUY_GET", "qty": 1, "free": 1}  # średnio 5 zł → 25/5 = 5
        nth = {"type": "NTH_DISCOUNT", "qty": 2, "percent": 50}  # średnio 7,50 zł → 31/7,5 = 4,13
        got, r = check([offer(1, price=10, regularPrice=25, promo=buy_get),
                        offer(2, price=10, regularPrice=31, promo=nth),
                        offer(3, price=10, regularPrice=31)])  # bez promocji 3,1× – zostaje
        self.assertEqual([None, None, 31], [o.get("regularPrice") for o in got["offers"]])
        self.assertEqual(2, r.warnings["cena regularna > 4× (usunięta)"])
        self.assertAlmostEqual(7.5, V.average_price(10, nth))


class WarningTest(unittest.TestCase):
    def test_food_over_500(self):
        got, r = check([offer(1, price=899), offer(2, price=899, category="chemia-i-kosmetyki"), offer(3, price=499)])
        self.assertEqual(3, len(got["offers"]))  # tylko ostrzeżenie
        self.assertEqual(1, r.warnings["jedzenie > 500 zł"])

    def test_duplicate_ids(self):
        got, r = check([offer(1), offer(1, name="Masło 82%"), offer(2)])
        self.assertEqual(3, len(got["offers"]))
        self.assertEqual(2, r.warnings["powtórzone id"])

    def test_without_url(self):
        got, r = check([offer(1, url=None), offer(2)])
        self.assertEqual(2, len(got["offers"]))
        self.assertEqual(1, r.warnings["bez linku"])


class BrokenParserTest(unittest.TestCase):
    def previous(self, n, valid_to="2026-12-16"):
        return {"lidl": {"fetchedAt": 0, "offers": [offer(i, validTo=valid_to) for i in range(n)], "flyers": []}}

    def test_lost_more_than_half_keeps_previous(self):
        prev = self.previous(100)
        got, r = check([offer(i) for i in range(40)], prev)
        self.assertEqual(100, len(got["offers"]))
        self.assertIn("40 ofert zamiast 100", got["error"])
        self.assertIn("40 ofert zamiast 100", r.kept_previous)

    def test_half_or_more_is_published(self):
        got, r = check([offer(i) for i in range(50)], self.previous(100))
        self.assertEqual(50, len(got["offers"]))
        self.assertNotIn("error", got)
        self.assertIsNone(r.kept_previous)

    def test_expired_previous_offers_do_not_count(self):
        # nowa gazetka z mniejszą liczbą ofert nie blokuje się na zawsze starymi danymi
        got, _ = check([offer(i) for i in range(10)], self.previous(100, valid_to="2026-12-12"))
        self.assertEqual(10, len(got["offers"]))
        self.assertNotIn("error", got)

    def test_small_chain_and_failed_fetch_are_left_alone(self):
        got, _ = check([offer(1)], self.previous(10))
        self.assertEqual(1, len(got["offers"]))
        got, _ = check([offer(1)], self.previous(100), error="HTTPError: 503")
        self.assertEqual("HTTPError: 503", got["error"])  # błąd pobrania ma już swój opis
        self.assertEqual(1, len(got["offers"]))


class SummaryTest(unittest.TestCase):
    def test_markdown_lists_counts_and_first_ten_examples(self):
        stores = {"lidl": {"offers": [offer(i, price=0, name=f"Produkt {i}") for i in range(15)]}}
        md = V.check(stores, {}, TODAY).markdown()
        self.assertIn("| lidl | cena ≤ 0: 15 |", md)
        self.assertEqual(10, md.count("- cena ≤ 0: Produkt"))

    def test_feed_writes_report_to_step_summary(self):
        import feed
        with tempfile.TemporaryDirectory() as tmp:
            prev, out, summary = (os.path.join(tmp, n) for n in ("previous.json", "feed.json", "summary.md"))
            stores = {"lidl": {"fetchedAt": 1, "offers": [offer(1), offer(2, price=0)], "flyers": []}}
            Path(prev).write_text(json.dumps({"version": 1, "stores": stores}), encoding="utf-8")
            # lidl.pl „nie odpowiada” – zostają poprzednie oferty (test bez internetu)
            with mock.patch.dict(os.environ, {"GAZETKI_TOKEN": ""}), \
                    mock.patch("ktfeed.lidl_web.fetch", side_effect=PermissionError("HTTP 403")):
                feed.main(["--previous", prev, "--out", out, "--only", "lidl", "--no-photos", "--summary", summary])
            written = json.loads(Path(out).read_text(encoding="utf-8"))
            self.assertEqual(["web:lidl:1"], [o["id"] for o in written["stores"]["lidl"]["offers"]])
            self.assertIn("| lidl | cena ≤ 0: 1 |", Path(summary).read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
