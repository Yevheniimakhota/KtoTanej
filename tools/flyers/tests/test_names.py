"""Wspólne pola ofert: porządki nazw (szum OCR) – ktfeed.model.clean_name, cena bez karty – nonLoyaltyPrice."""
import unittest

from ktfeed import model
from ktfeed.model import clean_name


class CleanNameTest(unittest.TestCase):
    def test_examples_from_live_feed(self):
        cases = {
            "·Margaryna Kasia, 250 g": "Margaryna Kasia, 250 g",
            "Masło Ekstra zPolskiej. Mleczarni, 200 g": "Masło Ekstra z Polskiej Mleczarni, 200 g",
            "Pasta do zębów Odbudowa iOchrona Sensodyne": "Pasta do zębów Odbudowa i Ochrona Sensodyne",
            "Sok 100% Jabłko. Hortex, 1 l": "Sok 100% Jabłko Hortex, 1 l",
            "Schab wieprzowy bez kości. pakowany próżniowo": "Schab wieprzowy bez kości pakowany próżniowo",
            "Tuńczyk w sosie własnym|": "Tuńczyk w sosie własnym",
            "Dezodorant Nivea, 50-": "Dezodorant Nivea",
            "Worki na śmieci 35-": "Worki na śmieci",
            "Masło Ekstra z Polskiej.Mleczarni": "Masło Ekstra z Polskiej Mleczarni",
            "  Mleko   UHT  3,2%  ": "Mleko UHT 3,2%",
            "- Ser żółty Gouda –": "Ser żółty Gouda",
        }
        for raw, want in cases.items():
            with self.subTest(raw=raw):
                self.assertEqual(want, clean_name(raw))

    def test_brands_and_abbreviations_stay(self):
        for name in ("Jogurt proteinowy pitny YoPRO, 270 g", "Ciasteczka Peppa BoboVita, 150 g",
                     "Kulki waflowe KoolKiss Kopernik", "Galaretka truskawkowa Dr.Oetker 72g",
                     "Brandy Stock 84 V.s.o.p.", "Napój gaz. cola lemon zero WK Dzik 1,5l",
                     "Napój energet. Fire Up 250ml puszka", "Makaron 5 jaj. wolny wybieg nitki Lubella 400g",
                     "Serek kremowy lekki Łaciaty Protein+", "Mąka uniwersalna To Ta!",
                     "Wkłady do odświeżacza powietrza Glade®", "Kawa mielona Cafe d'Oro, 250 g",
                     "Woda w butelce 1,5 l", "Pomidory (luz)"):
            with self.subTest(name=name):
                self.assertEqual(name, clean_name(name))

    def test_non_loyalty_price_only_for_loyalty_offers(self):
        app = model.promo("DISCOUNT", loyalty=True)
        self.assertEqual(5.99, model.offer("s", "1", "Masło", 4.99, promo_=app, non_loyalty=5.99)["nonLoyaltyPrice"])
        # bez warunku karty albo nie wyższa od ceny – pole pomijamy (stare wersje aplikacji go nie znają)
        self.assertNotIn("nonLoyaltyPrice", model.offer("s", "1", "Masło", 4.99, promo_=model.promo("DISCOUNT"), non_loyalty=5.99))
        self.assertNotIn("nonLoyaltyPrice", model.offer("s", "1", "Masło", 4.99, promo_=app, non_loyalty=4.99))

    def test_offer_uses_clean_name(self):
        o = model.offer("biedronka", "1", "·Margaryna Kasia, 250 g", 4.99)
        self.assertEqual("Margaryna Kasia, 250 g", o["name"])


if __name__ == "__main__":
    unittest.main()
