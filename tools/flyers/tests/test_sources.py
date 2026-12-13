"""Testy parserów na fragmentach prawdziwych stron (12.2026). Uruchomienie:

    python3 -m unittest discover -s tools/flyers/tests -t tools/flyers
"""
import json
import os
import sys
import unittest
from datetime import date

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

from ktfeed import aldi, dino, nuxt  # noqa: E402
from ktfeed.model import category_for, packaging_from_name  # noqa: E402


def fixture(name):
    with open(os.path.join(HERE, "fixtures", name), encoding="utf-8") as f:
        return f.read()


class NuxtTest(unittest.TestCase):
    def test_references_and_specials(self):
        arr = [{"a": 1, "b": 2, "c": -1}, ["Reactive", 3], "tekst", [4, 5], 7, {"x": 6}, True]
        self.assertEqual(nuxt.resolve(arr), {"a": [7, {"x": True}], "b": "tekst", "c": None})


class DinoTest(unittest.TestCase):
    TODAY = date(2026, 12, 11)

    def details(self):
        out = {}
        for kind, slug in [("multibuy", "woda-niegaz-witamin-witmin-20-soku-oshee-0555l"),
                           ("xy", "ser-mascarpone-250g"), ("discount", "serek-waniliowy-1kg-president")]:
            out[slug] = dino.details_from_payload(fixture(f"dino_product_{kind}.json"))
        return out

    def test_leaflets_include_alcohol_catalog(self):
        lfs = dino.leaflets(fixture("dino_gazetki.html"))  # aplikacja pokaże go po potwierdzeniu wieku
        self.assertEqual([lf["name"] for lf in lfs], ["Weekendowe okazje", "Katalog alkoholowy", "Gazetka 50 / 2026"])

    def test_payload_details(self):
        d = dino.details_from_payload(fixture("dino_product_multibuy.json"))
        self.assertEqual(d["price"]["price"], "2.89")
        self.assertEqual(d["price"]["oldPrice"], "3.79")
        self.assertEqual(d["price"]["specialPriceConditions"], "PRZY ZAKUPIE 3 SZTUK")
        self.assertEqual(d["categoryPath"], ["Wody, Napoje, Soki", "NAPOJE IZOTONICZNE"])
        self.assertTrue(d["photos"][0]["file"]["url"].startswith("https://api.marketdino.pl/"))

    def test_offers(self):
        offers, flyers = dino.build(dino.leaflets(fixture("dino_gazetki.html")), self.details(), self.TODAY)
        by = {o["url"].rsplit("/", 1)[1]: o for o in offers}

        oshee = by["woda-niegaz-witamin-witmin-20-soku-oshee-0555l"]
        self.assertEqual(oshee["price"], 2.89)
        self.assertEqual(oshee["regularPrice"], 3.79)
        self.assertEqual(oshee["promo"], {"type": "MULTI_BUY", "qty": 3})
        self.assertEqual(oshee["ean"], "5901783950320")
        self.assertEqual((oshee["validFrom"], oshee["validTo"]), ("2026-12-09", "2026-12-15"))
        self.assertEqual(oshee["category"], "napoje")
        self.assertEqual(oshee["packaging"], "0,555 l")
        self.assertEqual(oshee["note"], "Gazetka 50 / 2026, str. 4")

        # „2+1”: w gazetce 4,66 za sztukę; w aplikacji cena regularna i warunek
        masc = by["ser-mascarpone-250g"]
        self.assertEqual(masc["price"], 6.99)
        self.assertEqual(masc["promo"], {"type": "BUY_GET", "qty": 2, "free": 1})
        self.assertEqual(masc["category"], "sery-nabial-i-jaja")

        serek = by["serek-waniliowy-1kg-president"]
        self.assertEqual((serek["price"], serek["regularPrice"]), (8.49, 17.79))
        self.assertEqual(serek["promo"], {"type": "DISCOUNT"})

        # bez danych produktu zostaje cena z gazetki jako promocja bez znanych warunków
        grizzly = by["napoj-energet-grizzly-black-zero-05l-puszka"]
        self.assertEqual(grizzly["price"], 4.89)
        self.assertNotIn("regularPrice", grizzly)
        self.assertEqual(grizzly["validTo"], "2026-12-15")

        weekend = by["maslo-ekstra-polskie-200g"]
        self.assertEqual((weekend["validFrom"], weekend["validTo"]), ("2026-12-11", "2026-12-13"))
        self.assertTrue(weekend["id"].startswith("web:dino:382-"))

        self.assertEqual([f["title"] for f in flyers], ["Weekendowe okazje", "Katalog alkoholowy", "Gazetka 50 / 2026"])
        self.assertTrue(flyers[0]["coverUrl"].endswith(".webp"))

    def test_ended_leaflets_skipped(self):
        offers, flyers = dino.build(dino.leaflets(fixture("dino_gazetki.html")), {}, date(2026, 12, 14))
        self.assertEqual([f["title"] for f in flyers], ["Katalog alkoholowy", "Gazetka 50 / 2026"])
        self.assertTrue(all(o["id"].startswith("web:dino:380-") for o in offers))

    def test_midnight_end_is_previous_day(self):
        self.assertEqual(dino._day("2026-12-16 00:00:00", end=True), "2026-12-15")

    def test_sold_by_kg_name(self):
        self.assertTrue(dino.sold_by_kg("Pomarańcza kg"))
        self.assertTrue(dino.sold_by_kg("Ser Włoszczowski OSM Włoszczowa kg"))
        self.assertFalse(dino.sold_by_kg("Jabłko 1 kg"))
        self.assertFalse(dino.sold_by_kg("Cebula 1kg szt"))
        self.assertFalse(dino.sold_by_kg("Ziemniaki jadalne 4kg"))
        self.assertEqual(dino._day("2026-12-15 22:30:00", end=True), "2026-12-15")


class AldiTest(unittest.TestCase):
    def offers(self):
        return {o["name"]: o for o in aldi.build(aldi.page_data(fixture("aldi_oferty.html")))}

    def test_promo_types(self):
        by = self.offers()
        chips = by["LAY'S Chipsy zielona cebulka"]
        self.assertEqual((chips["price"], chips["promo"]), (7.99, {"type": "BUY_GET", "qty": 2, "free": 2}))
        self.assertEqual((chips["validFrom"], chips["validTo"]), ("2026-12-12", "2026-12-13"))
        self.assertEqual(chips["note"], "Limit: 8 szt. na klienta")
        self.assertEqual(chips["packaging"], "130 g")

        eggs = by["WESOŁY KURNIK Jaja ściółkowe L"]
        self.assertEqual((eggs["price"], eggs["promo"]), (11.49, {"type": "NTH_DISCOUNT", "qty": 2, "percent": 50}))

        kaki = by["Kaki"]
        self.assertEqual((kaki["price"], kaki["regularPrice"]), (1.99, 4.99))
        self.assertEqual(kaki["promo"], {"type": "MULTI_BUY", "qty": 2})
        self.assertEqual(kaki["category"], "owoce-i-warzywa")

        mushrooms = by["All Seasons Grzyby marynowane"]
        self.assertEqual((mushrooms["price"], mushrooms["regularPrice"]), (8.49, 9.99))
        self.assertEqual(mushrooms["category"], "spizarnia")

        butter = by["MILSANI Masło osełka"]
        self.assertEqual((butter["price"], butter["promo"]["percent"]), (8.99, 60))

        schab = by["Schab ze śliwką do zapieczenia"]
        self.assertTrue(schab["perKg"])
        self.assertNotIn("packaging", schab)

        focaccia = by["PROSTO Z PIECA Focaccia z rozmarynem"]
        self.assertNotIn("promo", focaccia)  # nowość w zwykłej cenie
        self.assertEqual(focaccia["regularPrice"], 2.69)

    def test_regular_price_per_kg_is_not_pack_price(self):
        """„Cena regularna: 324,75 zł/kg.” (borowiki 40 g, 12,99 zł) to cena za kg – nie −96%."""
        borowiki = {"objectID": "80170570000", "name": "Borowiki suszone", "brandName": "ALL SEASONS",
                    "salesUnit": "opak. 40 g", "productSlug": "borowiki-suszone-80170570000",
                    "hierarchicalCategories": {"lvl0": ["Artykuły spożywcze"]},
                    "promotionPrices": [{"priceValue": 12.99, "priceTagLabels": {"promoText1": "2+1 GRATIS"},
                                         "basePrice": [{"basePriceValue": 324.75, "basePriceScale": "1 kg",
                                                        "basePriceAdditionalInformation": "Cena regularna: 324,75 zł/kg."}],
                                         "validFromLocalDate": "2026-12-14", "validUntilLocalDate": "2026-12-20"}]}
        o = aldi.build({"algoliaDataMap": {"80170570000": borowiki}})[0]
        self.assertEqual((o["price"], o["regularPrice"]), (12.99, 12.99))
        self.assertEqual(o["promo"], {"type": "BUY_GET", "qty": 2, "free": 1})

        def regular(info, pack, per_kg=False):
            p = {"priceValue": 1.0, "priceTagLabels": {"promoText1": "AKCJA"},
                 "basePrice": [{"basePriceAdditionalInformation": info}]}
            return aldi.price_terms(p, pack, per_kg)[1]
        self.assertEqual(regular("CENA REGULARNA: 7,99 zł/szt. ( 61,46 zł/kg) ", "130 g"), 7.99)
        self.assertEqual(regular("CENA REGULARNA: 2,99 zł/opak. (kg =49,83 zł)", "60 g"), 2.99)
        self.assertEqual(regular("Cena regularna: 6,66 zł/l", "1,5 l"), 9.99)
        self.assertEqual(regular("Cena regularna: 1,20 zł/100 g", "250 g"), 3.0)
        # bez gramatury ceny za kg nie da się przeliczyć – lepiej nie podawać
        self.assertIsNone(regular("Cena regularna: 324,75 zł/kg.", None))
        # produkt na wagę: cena za kg to jego cena
        self.assertEqual(regular("Cena regularna: 39,99 zł/kg", None, per_kg=True), 39.99)

    def test_non_food_skipped(self):
        names = " ".join(self.offers())
        self.assertNotIn("Skarpety", names)
        self.assertNotIn("Gaśnica", names)


class ModelTest(unittest.TestCase):
    def test_categories(self):
        self.assertEqual(category_for([], "Grzyby marynowane")[0], "spizarnia")  # nie „ryby”
        self.assertEqual(category_for(["Artykuły spożywcze", "WAFLE"], "Chipsy kukurydz. Sonk")[0], "slodycze-i-przekaski")
        self.assertEqual(category_for(["Zakątek piwosza"], "Piwo jasne"), ("alkohol", True))
        self.assertEqual(category_for([], "Wódka Wyborowa 0,5 l")[0], "alkohol")
        self.assertEqual(category_for([], "Piwo bezalkoholowe Lech Free 0,0%")[0], "napoje")
        self.assertEqual(category_for([], "Jogurt naturalny 0% tłuszczu")[0], "sery-nabial-i-jaja")
        self.assertEqual(category_for([], "Herbata rumiankowa")[0], "napoje")  # nie „rum”
        self.assertEqual(category_for([], "Winogrona białe")[0], "owoce-i-warzywa")  # nie „wino”
        self.assertEqual(category_for(["Artykuły przemysłowe"], "Bukiet")[1], False)

    def test_packaging(self):
        self.assertEqual(packaging_from_name("Deser Gratka 4x115g"), "4 x 115 g")
        self.assertIsNone(packaging_from_name("Jaja świeże M 30szt"))


if __name__ == "__main__":
    unittest.main()
