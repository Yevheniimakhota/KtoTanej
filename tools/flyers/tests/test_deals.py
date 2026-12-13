"""Promocje bez ceny jednego produktu („2+1 gratis na wszystkie kabanosy marki X”, „drugi tańszy -50%”).

Strony z fixtures innych testów (tekst PDF i OCR). Sprawdzone ręcznie na stronach gazetek.
"""
import json
import unittest
from datetime import date, timedelta
from pathlib import Path

from ktfeed import biedronka as B
from ktfeed import deals as D
from ktfeed import kaufland as K
from ktfeed import tiles as T

FX = Path(__file__).parent / "fixtures"


def text_page(fx, key, no):
    pg = json.loads((FX / fx).read_text(encoding="utf-8"))[key]["pages"][str(no)]
    return {"width": pg["width"], "height": pg["height"],
            "lines": [[{"x0": a, "y0": b, "x1": c, "y1": d, "text": t} for a, b, c, d, t in ws] for ws in pg["lines"]]}


def ocr_page(fx, flyer, no):
    for pg in json.loads((FX / fx).read_text(encoding="utf-8")):
        if pg["flyer"] == flyer and pg["page"] == no:
            return pg
    raise KeyError((flyer, no))


def summary(found):
    out = []
    for d in found:
        pr = d["promo"]
        cond = pr["type"] + (f" {pr['qty']}+{pr['free']}" if pr["type"] == "BUY_GET" else "") \
            + (f" {pr['percent']}%" if pr.get("percent") else "") + (" ♥" if pr.get("loyalty") or d.get("loyalty") else "")
        out.append((d["name"], cond))
    return out


# vocab: marki z nazw innych sieci (tu pusty zbiór – marki tylko po „marki/marek”)
FLYER = dict(id="1", title="Gazetka tygodnia", url="https://example.invalid/gazetka", start=date(2026, 12, 10),
             end=date(2026, 12, 16), vocab={"brands": set()})


class TextFlyerDealsTest(unittest.TestCase):
    def test_kaufland_second_item_half_price(self):
        found = D.text_page(text_page("kaufland_text.json", "tygodnia", 7), 7, FLYER, "kaufland")
        self.assertEqual(summary(found), [
            ("Wszystkie konserwy rybne niechłodzone", "NTH_DISCOUNT 50% ♥"),
            ("Wszystkie groszki i kukurydze konserwowe", "NTH_DISCOUNT 50%"),
            ("Wszystkie kasze i ryże marki Cenos", "NTH_DISCOUNT 50%"),
        ])
        d = found[0]
        self.assertEqual(d["id"], "deal:kaufland:1-7-d0")
        self.assertEqual((d["validFrom"], d["validTo"]), ("2026-12-10", "2026-12-16"))
        self.assertTrue(d["note"].endswith("Gazetka tygodnia, str. 7"))
        self.assertEqual(d["promo"]["qty"], 2)
        self.assertNotIn("price", d)

    def test_kaufland_buy_two_get_one(self):
        found = D.text_page(text_page("kaufland_text.json", "tygodnia", 3), 3, FLYER, "kaufland")
        self.assertEqual(summary(found), [("Wszystkie kabanosy pakowane marki Tarczyński", "BUY_GET 2+1")])
        self.assertEqual(found[0]["category"], "mieso-i-drob")
        found = D.text_page(text_page("kaufland_text.json", "tygodnia", 10), 10, FLYER, "kaufland")
        self.assertIn(("Wszystkie słodycze marki K-Winter Edition", "BUY_GET 2+1"), summary(found))

    def test_aldi_second_cheaper(self):
        found = D.text_page(text_page("lidl_aldi_text.json", "aldi_th", 12), 12, FLYER, "aldi")
        self.assertEqual(summary(found), [("Wszystkie produkty marki Rio Mare", "NTH_DISCOUNT 40%")])

    def test_ordinary_offers_and_fine_print_are_not_deals(self):
        # strona z samymi cenami i regulaminem „rabat … na wszystkie produkty objęte promocją”
        found = D.text_page(text_page("kaufland_text.json", "tygodnia", 29), 29, FLYER, "kaufland")
        self.assertEqual(found, [])


class OcrDealsTest(unittest.TestCase):
    def test_carrefour_whole_brand(self):
        pg = ocr_page("carrefour_ocr.json", "weekend", 1)
        found = D.ocr_page(pg["lines"], 1, FLYER, "carrefour", (FLYER["start"], FLYER["end"]))
        self.assertEqual(summary(found), [("Wszystkie kawy marki Tchibo", "NTH_DISCOUNT 60%")])

    def test_toys_are_skipped(self):
        pg = ocr_page("auchan_ocr.json", "hiper", 2)
        found = D.ocr_page(pg["lines"], 2, FLYER, "auchan", (FLYER["start"], FLYER["end"]))
        self.assertFalse([d for d in found if "puzzl" in T.fold(d["name"])])


class BiedronkaDealsTest(unittest.TestCase):
    START = {"cnc": date(2026, 12, 10), "tw": date(2026, 12, 11)}

    def deals(self, flyer, no):
        pg = ocr_page("biedronka_ocr.json", flyer, no)
        start = self.START[flyer]
        fl = dict(id=flyer, title=pg["title"], url=None, start=start, end=start + timedelta(days=6))
        return list(filter(None, (B.to_deal(r, fl, f"{flyer}-{no}-{r['idx']}", (start, fl["end"]))
                                  for r in B.parse_page(pg["lines"], no, fl, start)
                                  if not B.to_offer(r, fl, "x", (start, fl["end"])))))

    def test_gratis_tiles_without_price(self):
        found = {d["name"]: d for d in self.deals("tw", 2)}
        self.assertEqual(found["Wszystkie desery i składniki do ciast Bakello"]["promo"],
                         {"type": "BUY_GET", "qty": 2, "free": 2, "loyalty": True})
        self.assertEqual(found["Wszystkie chrupki i prażynki"]["promo"]["qty"], 2)
        self.assertEqual(found["Wszystkie chrupki i prażynki"]["promo"]["free"], 1)
        self.assertIn("Wszystkie napoje energetyczne Red Bull", found)
        self.assertIn("Ciastka i wafle paczkowane, Bonitki", found)
        # drugi za 1 zł bez ceny regularnej
        karmy = next(d for n, d in found.items() if n.startswith("Wszystkie karmy"))
        self.assertEqual(karmy["secondFor"], 1.0)
        self.assertEqual(karmy["promo"]["type"], "MULTI_BUY")
        # znicze i piwo – nie
        self.assertFalse([n for n in found if "znicz" in T.fold(n) or "piwo" in T.fold(n)])

    def test_glued_words_and_brand(self):
        found = {d["name"]: d for d in self.deals("cnc", 4)}
        self.assertIn("Wszystkie produkty Bonduelle", found)
        d = found["Wszystkie produkty Bonduelle"]
        self.assertEqual(d["promo"], {"type": "BUY_GET", "qty": 5, "free": 5, "loyalty": True})
        self.assertIn("limit 5 szt. dziennie", d["note"])
        # „gratis: opakowanie o mniejszej wadze” to nie promocja z nazwą
        self.assertFalse([n for n in found if "mniejsz" in T.fold(n)])

    def test_second_for_one_zloty(self):
        found = {d["name"]: d for d in self.deals("tw", 1)}
        fairy = found["Wszystkie produkty Fairy"]
        self.assertEqual(fairy["secondFor"], 1.0)
        self.assertEqual((fairy["validFrom"], fairy["validTo"]), ("2026-12-11", "2026-12-13"))


class NamesTest(unittest.TestCase):
    def test_unglue(self):
        self.assertEqual(D.unglue("WSZYSTKIEKARMY MAXI", set()), "WSZYSTKIE KARMY MAXI")
        self.assertEqual(D.unglue("CIASTKAIWAFLE", set()), "CIASTKA I WAFLE")
        self.assertEqual(D.unglue("PRODUKTYBONDUELLE,", set()), "PRODUKTY BONDUELLE,")
        self.assertEqual(D.unglue("Wszystkie produktyeden", set()), "Wszystkie produkty eden")  # nie „produkt yeden”

    def test_nice_with_brands(self):
        self.assertEqual(D.nice("WSZYSTKIE HERBATY LIPTON", {"lipton"}), "Wszystkie herbaty Lipton")
        self.assertEqual(D.nice("WSZYSTKIE ZUPY W PROSZKU MAREK WINIARY I KNORR", {"knorr"}),
                         "Wszystkie zupy w proszku marek Winiary i Knorr")
        self.assertEqual(D.nice("Wszystkie kawy marki Tchibo", None), "Wszystkie kawy marki Tchibo")

    def test_vocab_brands_from_sentence_case_names(self):
        v = B.build_vocab(["Herbata czarna Lipton Yellow Label", "Ser Żółty Gouda Plastry", "Owoce leśne mrożone"])
        self.assertIn("lipton", v["brands"])
        self.assertNotIn("owoce", v["brands"])
        self.assertNotIn("plastry", v["brands"])

    def test_vocab_brands_by_majority_not_category_rules(self):
        names = ["Kapsułki do prania kolorów Persil", "Żel lub proszek do prania, XL Persil",
                 "proszek do prania persil",  # Dino: same małe litery – nic nie mówią o markach
                 "Babka cytrynowa", "Babka piaskowa", "Ciasto drożdżowe Babka"]
        v = B.build_vocab(names)
        self.assertIn("persil", v["brands"])  # reguła kategorii „chemia” zna „persil”, ale to marka
        self.assertNotIn("babka", v["brands"])  # rodzaj ciasta zwykle zaczyna nazwę
        v = B.build_vocab(["Chusteczki Nawilżane dla Dzieci", "Pieluchy dla Dzieci"])  # „Każde Słowo Wielką”
        self.assertNotIn("dzieci", v["brands"])

    def test_ocr_tidy(self):
        vocab = {"folded": {"nivea": "nivea", "top": "top"}}
        self.assertEqual(D.ocr_tidy("Wszystkie przekąski dla kota màrki Vitakraft"),
                         "Wszystkie przekąski dla kota marki Vitakraft")
        self.assertEqual(D.ocr_tidy("Wszystkie kawy marki MK Café"), "Wszystkie kawy marki MK Café")
        self.assertEqual(D.ocr_tidy("Wszystkie produkty dozmywarki"), "Wszystkie produkty do zmywarki")
        self.assertEqual(D.ocr_tidy("Wszystkie jogurty naturalne iśmietany"), "Wszystkie jogurty naturalne i śmietany")
        self.assertEqual(D.ocr_tidy("Wszystkie kosmetykinivea", vocab), "Wszystkie kosmetyki nivea")
        self.assertEqual(D.ocr_tidy("Wszystkie chipsy, chrupki iprażynkitop", vocab),
                         "Wszystkie chipsy, chrupki i prażynki top")
        self.assertEqual(D.ocr_tidy("Wszystkie szamponetki, tonery"), "Wszystkie szamponetki, tonery")
        self.assertEqual(D.unglue("Wszystkie mięsa mielone wieprzowe iwieprzowo-wołowe", set()),
                         "Wszystkie mięsa mielone wieprzowe i wieprzowo-wołowe")

    def test_unreadable_names_are_dropped(self):
        known = B._known_words(B.build_vocab(["Barszcz czerwony Krakus", "Passata pomidorowa Mutti"]))
        self.assertTrue(B._readable("Krakus barszcz czerwony familijny", known))
        self.assertTrue(B._readable("Wszystkie oliwy", known))
        self.assertFalse(B._readable("Emiua tchup lassic", known))
        self.assertFalse(B._readable("Sok", known))  # jedno słowo bez „Wszystkie” – nie wiadomo co
        self.assertFalse(B._readable("Kitty bogata Kitty kurczak i cielęcina com figado de aves", known))
        self.assertEqual(B._trim_tail("Wszystkie wafle grześki, 48 g różne rodzaje megngrzeski megagrzeski", known),
                         "Wszystkie wafle grześki")
        self.assertEqual(B._trim_tail("Ciastka i wafle paczkowane, Bonitki", known),
                         "Ciastka i wafle paczkowane, Bonitki")


class CategoryTest(unittest.TestCase):
    def test_household_and_pet_deals_get_a_category(self):
        from ktfeed.model import category_for, fill_categories
        for name in ("Wszystkie produkty Fairy", "Wszystkie płyny do płukania tkanin marki Coccolino",
                     "Wszystkie kosmetyki do włosów marki Fructis", "Wszystkie produkty do higieny jamy ustnej",
                     "Woda lub balsam po goleniu Nivea", "Wszystkie papiery do pieczenia i folie aluminiowe"):
            self.assertEqual(category_for(None, name)[0], "chemia-i-kosmetyki", name)
        self.assertEqual(category_for(None, "Wszystkie produkty Pedigree")[0], "dla-zwierzat")
        self.assertEqual(category_for(None, "Wszystkie herbaty Lipton")[0], "napoje")
        self.assertEqual(D.tidy_words("WSZYSTKIE PRODUKTY FAIRY"), "Wszystkie produkty Fairy")  # marka, nie rodzaj
        items = [{"name": "Mleczko Cif"}, {"name": "Masło", "category": "sery-nabial-i-jaja"}, {"name": "Piwo jasne"}]
        self.assertEqual(fill_categories(items), 2)
        self.assertEqual([i.get("category") for i in items], ["chemia-i-kosmetyki", "sery-nabial-i-jaja", "alkohol"])


class FeedSplitTest(unittest.TestCase):
    def test_split_and_dedupe(self):
        deal = {"id": "deal:x:1", "name": "Wszystkie jogurty", "promo": {"type": "BUY_GET", "qty": 3, "free": 3},
                "validFrom": "2026-12-10", "validTo": "2026-12-16"}
        offer = {"id": "web:x:1", "name": "Jogurt", "price": 1.99}
        offers, deals = D.split([offer, deal, dict(deal, id="deal:x:2")])
        self.assertEqual(offers, [offer])
        self.assertEqual(len(D.dedupe(deals)), 1)

    def test_dedupe_keeps_the_longer_period(self):
        a = {"id": "deal:b:1", "name": "Cukier biały, 1kg", "promo": {"type": "BUY_GET", "qty": 6, "free": 4},
             "validFrom": "2026-12-11", "validTo": "2026-12-13"}
        b = dict(a, id="deal:b:2", name="Cukier biały, 1 kg", validFrom="2026-12-10")
        c = dict(a, id="deal:b:3", validFrom="2026-12-15", validTo="2026-12-20")  # inny termin – osobno
        self.assertEqual([d["id"] for d in D.dedupe([a, b, c])], ["deal:b:2", "deal:b:3"])

    def test_non_food_deals_are_skipped(self):
        d = {"name": "Wszystkie walizki", "promo": {"type": "DISCOUNT", "percent": 40}}
        days = (date(2026, 12, 10), date(2026, 12, 13))
        self.assertIsNone(D.to_deal("carrefour", "1", d, flyer=FLYER, page_no=1, days=days))
        self.assertIsNone(D.to_deal("auchan", "1", dict(d, name="Wszystkie żelazka i generatory"),
                                    flyer=FLYER, page_no=1, days=days))


if __name__ == "__main__":
    unittest.main()
