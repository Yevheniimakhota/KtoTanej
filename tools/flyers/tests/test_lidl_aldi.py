"""Lidl i Aldi: oferty z warstwy tekstu gazetek PDF (zapisane słowa z położeniem z kilku stron, bez obrazków).

Oczekiwane wyniki sprawdzone ręcznie ze stronami gazetek (Lidl „Gazetka 10.12” i „Rewolucja cenowa”, Aldi
„Pełna oferta od poniedziałku 7.12” i „Oferta weekendowa od czwartku 10.12”).
"""
import json
import os
import sys
import unittest
from datetime import date

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from ktfeed import aldi_pdf, lidl_pdf  # noqa: E402
from ktfeed import textflyer as X  # noqa: E402

FIXTURE = os.path.join(os.path.dirname(__file__), "fixtures", "lidl_aldi_text.json")

FLYERS = {
    "lidl": (lidl_pdf, date(2026, 12, 10), date(2026, 12, 13)),
    "lidl_rewolucja": (lidl_pdf, date(2026, 12, 12), date(2026, 12, 18)),
    "aldi": (aldi_pdf, date(2026, 12, 7), date(2026, 12, 13)),
    "aldi_th": (aldi_pdf, date(2026, 12, 10), date(2026, 12, 13)),
}

# (nazwa, cena, cena regularna, warunek, dni) – warunek: typ promocji, liczba sztuk, /procent, +L = z aplikacją
EXPECTED = {
    ("lidl", 3): [  # kupony Lidl Plus, „Od piątku, 11.12 do 13.12”
        ("Polski kurczak – filety z piersi, XXL Rzeźnik", 12.99, 24.8, "DISCOUNT/47%+L", "12-11..12-13"),
        ("Masło ekstra 83% Pilos", 1.99, 4.99, "MULTI_BUY3+L", "12-11..12-13"),  # cena daleko pod długim opisem
    ],
    ("lidl", 13): [  # „Tylko w sobotę, 12.12”, „Tylko w niedzielę, 13.12”; krótkofalówki pomijamy
        ("Ptasie Mleczko® E.wedel", 18.89, None, "BUY_GET1+L", "12-12..12-12"),
        ("Cytryny, luzem", 4.99, 11.99, "DISCOUNT/58%+L", "12-13..12-13"),
    ],
    ("lidl", 28): [  # procent jak na cenówce – zaokrąglony w dół
        ("Pieguski z czekoladą Milka", 5.99, 6.99, "DISCOUNT/14%", "12-10..12-13"),
        ("Delicje Szampańskie o smaku pomarańczowym", 4.99, 5.99, "DISCOUNT/16%", "12-10..12-13"),
        ("Kruche ciastka z kawałkami czekolady Sondey", 5.79, 6.89, "DISCOUNT/15%", "12-10..12-13"),
        ("Marmoladki kruche z nadzieniem wiśniowym Sondey", 4.69, 5.19, "DISCOUNT/9%", "12-10..12-13"),
        ("Maltanki, herbatniki w polewie kakaowej Krakuski", 2.79, 3.29, "DISCOUNT/15%", "12-10..12-13"),
        ("Markizy o smaku czekoladowym HIT", 4.99, 5.59, "DISCOUNT/10%", "12-10..12-13"),
        ("Herbatniki z czekoladą mleczną Sondey", 5.99, 7.95, "DISCOUNT/24%", "12-10..12-13"),
    ],
    ("lidl", 48): [  # „cena za 1 szt. przy zakupie N”, pas „Od pon., 7.12 do ndz., 13.12”
        ("Bułka fitness", 0.89, 0.99, "MULTI_BUY4", "12-07..12-13"),
        ("Bułka paryska", 2.59, 2.99, "MULTI_BUY2", "12-07..12-13"),
        ("Chleb typu włoskiego", 3.95, 4.49, "MULTI_BUY2", "12-07..12-13"),
        ("Pasztecik z pieczarkami", 1.79, 1.99, "MULTI_BUY3", "12-07..12-13"),
        ("Bułka ze skyrem", 1.25, 1.45, "MULTI_BUY4", "12-07..12-13"),
        ("Bułka orkiszowa", 1.25, 1.39, "MULTI_BUY2", "12-07..12-13"),
    ],
    ("lidl_rewolucja", 23): [  # stałe ceny, bez warunków
        ("Margaryna Joasia Vita D'or", 1.99, None, "", "12-12..12-18"),
        ("Margaryna Kasia", 3.49, None, "", "12-12..12-18"),
        ("Margaryna Classic Rama", 7.49, None, "", "12-12..12-18"),
        ("Margaryna Maślany Smak Smakowita", 4.99, None, "", "12-12..12-18"),
        ("Margaryna Original Flora", 8.49, None, "", "12-12..12-18"),
        ("Margaryna de Luxe Smakowita", 5.49, None, "", "12-12..12-18"),
        ("Margaryna Wyśmienita Vita D'or", 3.49, None, "", "12-12..12-18"),
        ("Margaryna Delma", 4.79, None, "", "12-12..12-18"),
    ],
    ("aldi", 1): [
        ("Masło polskie extra Mlekovita", 3.99, 5.99, "MULTI_BUY2", "12-07..12-13"),
        ("Kaki", 1.99, 4.99, "MULTI_BUY2", "12-07..12-13"),  # mała „Cena regularna” nad ceną
        ("Szynka konserwowa Krakus", 9.99, 15.59, "MULTI_BUY2", "12-07..12-13"),
        # „-50% NA CO DRUGI PRODUKT” 5,69 przy cenie regularnej 11,49 – średnio 8,59 przy zakupie 2
        ("Jaja ściółkowe L Wesoły Kurnik", 8.59, 11.49, "MULTI_BUY2", "12-07..12-13"),
        ("Polędwiczki z piersi kurczaka Mięsne Specjały", 8.99, 11.99, "MULTI_BUY2", "12-07..12-13"),
        ("Miód wielokwiatowy nektarowy Grandessa", 13.99, 19.99, "DISCOUNT/30%", "12-07..12-13"),
        ("Kawa mielona Premium MK Cafe", 26.49, 37.99, "MULTI_BUY2", "12-07..12-13"),
        ("Awokado", 3.49, 6.99, "MULTI_BUY2", "12-10..12-13"),  # sekcja „czw. 10.12 – niedz. 13.12” po prawej
    ],
    ("aldi", 13): [
        ("Boczek rolowany pieczony Wędliniarnia Premium", 29.9, 39.9, "DISCOUNT/25%", "12-07..12-13"),
        ("Boczek wędzony parzony Wędliniarnia", 19.9, 28.2, "DISCOUNT/29%", "12-07..12-13"),
        ("Filet z piersi kurczaka Wędliniarnia", 6.39, 7.99, "MULTI_BUY2", "12-07..12-13"),
        ("Szynka wieprzowa Wędliniarnia", 4.31, 5.83, "MULTI_BUY2", "12-07..12-13"),
        ("Kiełbasa wiejska Wędliniarnia Premium", 24.9, 35.9, "DISCOUNT/30%", "12-07..12-13"),
        ("Kiełbasa śląska z szynki Wędliniarnia Premium", 10.94, 14.59, "MULTI_BUY2", "12-07..12-13"),
        ("Filet wędzony z piersi kurczaka Wędliniarnia", 29.9, 39.9, "DISCOUNT/25%", "12-07..12-13"),
        ("Szynka marynowana/ Schab marynowany po staropolsku Wędliniarnia Premium", 4.99, 6.95, "MULTI_BUY4",
         "12-07..12-13"),
        ("Kaszanka z wątróbką Wędliniarnia Czysta Etykieta", 6.99, 8.99, "DISCOUNT/22%", "12-07..12-13"),
        ("Szynka z wędzarni Wędliniarnia Premium", 29.9, 36.9, "DISCOUNT/18%", "12-07..12-13"),
    ],
    ("aldi_th", 12): [  # „3+3 GRATIS” z samą ceną regularną i „WSZYSTKIE PRODUKTY” pomijamy
        ("Ser koryciński", 46.9, 59.9, "DISCOUNT/21%", "12-10..12-13"),
        ("Sałatka mięsna delikatesowa Daylicious", 4.99, 6.49, "DISCOUNT/23%", "12-10..12-13"),
        ("Boczek Lardons Wędliniarnia Premium", 2.74, 3.49, "MULTI_BUY2", "12-10..12-13"),
        ("Konserwa turystyczna/ Luncheon Krakus", 5.99, 7.85, "MULTI_BUY2", "12-10..12-13"),
        ("Filety z makreli w sosie pomidorowym Golden Seafood", 4.99, 7.99, "MULTI_BUY2", "12-10..12-13"),
        ("Air fryer pizza mix", 6.99, 9.99, "MULTI_BUY2", "12-10..12-13"),
        ("Minipizze Pizza'ah", 10.39, 12.99, "MULTI_BUY2", "12-10..12-13"),
        ("Złote paluszki rybne Frosta", 13.99, 18.99, "MULTI_BUY2", "12-10..12-13"),
    ],
}


def page_of(pg):
    return {"width": pg["width"], "height": pg["height"],
            "lines": [[{"x0": a, "y0": b, "x1": c, "y1": d, "text": t} for a, b, c, d, t in ws] for ws in pg["lines"]]}


def cond(o):
    pr = o.get("promo") or {}
    return (pr.get("type", "") + (str(pr["qty"]) if pr.get("qty") else "")
            + (f"/{pr['percent']}%" if pr.get("percent") else "") + ("+L" if pr.get("loyalty") else ""))


def offers_of(fx, key, no):
    mod, start, end = FLYERS[key]
    flyer = dict(id="1", title="Gazetka", url=None, start=start, end=end)
    out = []
    for r in mod.parse_page(page_of(fx[key]["pages"][str(no)]), no, flyer):
        o = mod.to_offer(r, flyer, f"1-{no}-{r['idx']}")
        if o:
            out.append(o)
    return out


class LidlAldiPagesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(FIXTURE, encoding="utf-8") as f:
            cls.fx = json.load(f)
        cls.by = {o["name"]: o for key, no in EXPECTED for o in offers_of(cls.fx, key, no)}

    def test_prices_conditions_and_days(self):
        for (key, no), want in EXPECTED.items():
            got = [(o["name"], o["price"], o.get("regularPrice"), cond(o), f"{o['validFrom'][5:]}..{o['validTo'][5:]}")
                   for o in offers_of(self.fx, key, no)]
            self.assertEqual(sorted(want), sorted(got), f"{key} str. {no}")

    def test_notes_units_and_packaging(self):
        by = self.by
        self.assertIn("z kuponem w aplikacji Lidl Plus", by["Masło ekstra 83% Pilos"]["note"])
        self.assertIn("limit 3 opak.", by["Masło ekstra 83% Pilos"]["note"])
        self.assertIn("cena za 1 szt. przy zakupie 3 szt. lub wielokrotności", by["Masło ekstra 83% Pilos"]["note"])
        self.assertIn("1+1 gratis", by["Ptasie Mleczko® E.wedel"]["note"])
        self.assertTrue(by["Cytryny, luzem"]["perKg"])
        self.assertEqual("200 g", by["Masło ekstra 83% Pilos"]["packaging"])
        self.assertIn("Gazetka, str. 28", by["Pieguski z czekoladą Milka"]["note"])
        jaja = by["Jaja ściółkowe L Wesoły Kurnik"]
        self.assertIn("drugi produkt 5,69 zł (-50%)", jaja["note"])
        self.assertEqual("10 szt.", jaja["packaging"])
        ser = by["Ser koryciński"]  # 4,69 zł za 100 g → za kg
        self.assertTrue(ser["perKg"])
        self.assertIn("cena za 100 g: 4,69 zł", ser["note"])
        self.assertEqual("lidl", by["Bułka fitness"]["storeId"])
        self.assertEqual("aldi", ser["storeId"])


class TextFlyerHelpersTest(unittest.TestCase):
    def test_check_uses_pack_and_unit_price(self):
        self.assertEqual((True, None), X.check(1.99, "200 g 100 g = 1,00 Cena przed obniżką: 4,99/opak., 100 g = 2,50"))
        # cena za kg przy gramaturze nie potwierdza „19,99” ani „1,99” jako ceny za 100 g
        self.assertEqual((False, None), X.check(19.99, "opak. 200 g (1 kg = 19,95)"))
        self.assertEqual((False, None), X.check(1.99, "opak. 200 g (1 kg = 19,95)"))
        self.assertEqual((True, "kg"), X.check(4.99, "luzem; 100 g = 0,50"))
        self.assertEqual((True, None), X.check(11.49, "opak. 10 szt. (1 szt. = 1,15)"))
        self.assertEqual((False, None), X.check(1.99, "opak. 10 szt. (1 szt. = 1,15)"))

    def test_discount_rounds_down_like_the_flyer(self):
        self.assertEqual(47, X.discount(12.99, 24.80)["percent"])
        self.assertIsNone(X.discount(5.0, 5.0))

    def test_everyday_flyer_lasts_a_week(self):
        meta = {"start": "2026-12-12", "end": "2026-12-12", "title": "Rewolucja cenowa! Każdego dnia tanio!"}
        self.assertEqual((date(2026, 12, 12), date(2026, 12, 18)), X.flyer_dates(meta, "x.pdf", date(2026, 12, 12)))
        one_day = {"start": "2026-12-13", "end": "2026-12-13", "title": "Tylko w niedzielę"}
        self.assertEqual((date(2026, 12, 13), date(2026, 12, 13)), X.flyer_dates(one_day, "x.pdf", date(2026, 12, 12)))

    def test_merge_with_web_offers(self):
        web = [
            {"name": "LAY'S Chipsy zielona cebulka", "price": 7.99, "validFrom": "2026-12-12", "validTo": "2026-12-13"},
            {"name": "KINDER Jajko niespodzianka", "price": 5.99, "regularPrice": 5.99},
            {"name": "MIĘSNE SPECJAŁY Polędwiczki z piersi kurczaka", "price": 8.99},
        ]
        flyer = [
            {"name": "Chipsy zielona cebulka Lay's", "price": 7.99, "validFrom": "2026-12-07", "validTo": "2026-12-13"},
            {"name": "Jajko Niespodzianka Kinder", "price": 4.49, "regularPrice": 5.99},  # średnia z „drugi -50%”
            {"name": "Tuszka z kurczaka Mięsne Specjały", "price": 11.99},  # inny produkt tej marki
            {"name": "Chipsy zielona cebulka Lay's", "price": 7.99, "validFrom": "2026-12-14", "validTo": "2026-12-20"},
        ]
        merged = X.merge_with_web(web, flyer)
        self.assertEqual(web, merged[:3])
        self.assertEqual(["Tuszka z kurczaka Mięsne Specjały", "Chipsy zielona cebulka Lay's"],
                         [o["name"] for o in merged[3:]])  # druga paczka chipsów – inny tydzień


if __name__ == "__main__":
    unittest.main()
