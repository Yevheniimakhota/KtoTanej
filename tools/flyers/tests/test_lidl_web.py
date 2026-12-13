"""Lidl ze strony lidl.pl (przeniesione z aplikacji): prawdziwe kafelki z piątku 11.12.2026 (plik testowy aplikacji)."""
import io
import json
import os
import unittest
import urllib.error
from datetime import date

from ktfeed import lidl_web as L
from ktfeed import robots

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))
PAGE = os.path.join(ROOT, "app", "src", "test", "resources", "lidl_page.html")
APP_FIXTURE = os.path.join(ROOT, "app", "src", "test", "resources", "lidl_feed.json")


def page():
    with open(PAGE, encoding="utf-8") as f:
        return f.read()


class ParseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.offers = L.parse_page(page(), "Test")

    def offer(self, name):
        return next(o for o in self.offers if o["name"] == name)

    def test_all_priced_tiles(self):
        # drabina PARKSIDE nie ma ceny – pomijamy
        self.assertEqual(13, len(self.offers))
        for o in self.offers:
            self.assertTrue(o["id"].startswith("web:lidl:") and o["storeId"] == "lidl" and o["price"] > 0)
            self.assertTrue(o["url"].startswith("https://www.lidl.pl/p/") and o["imageUrl"])
        self.assertEqual("Test", self.offers[0]["category"])

    def test_one_day_offer(self):
        # „tylko w sklepach stacjonarnych 12.12.” – tylko sobota, choć cena na stronie jest do 13.12
        o = self.offer("Ptasie Mleczko®")
        self.assertEqual(("2026-12-12", "2026-12-12"), (o["validFrom"], o["validTo"]))
        self.assertEqual(18.89, o["price"])
        self.assertEqual("Limit: 2 opak. gratis na kupon · Lidl Plus", o["note"])

    def test_ended_promo_keeps_regular_price(self):
        # promocja w sklepach była do środy 09.12; strona wciąż pokazuje ją do 13.12
        o = self.offer("Ryneczek Lidla Buraki czerwone, luzem")
        self.assertEqual(("2026-12-03", "2026-12-09"), (o["validFrom"], o["validTo"]))
        self.assertEqual((1.99, 2.49), (o["price"], o["regularPrice"]))
        self.assertTrue(o["perKg"])

    def test_lidl_plus_discount(self):
        o = self.offer("Borówki amerykańskie")
        self.assertEqual({"type": "DISCOUNT", "loyalty": True}, o["promo"])
        self.assertEqual((19.99, 27.99), (o["price"], o["regularPrice"]))
        self.assertEqual(("2026-12-12", "2026-12-13"), (o["validFrom"], o["validTo"]))
        self.assertNotIn("perKg", o)
        self.assertEqual("400 g", o["packaging"])
        self.assertEqual("Limit: 2 opak. na kupon", o["note"])

    def test_multi_buy_conditions(self):
        # „* cena za 1 szt. przy zakupie 2 szt.” – cena z kafelka obowiązuje od 2 sztuk
        kiwi = self.offer("Kiwi")
        self.assertEqual({"type": "MULTI_BUY", "qty": 2, "loyalty": True}, kiwi["promo"])
        self.assertEqual((0.99, 2.49), (kiwi["price"], kiwi["regularPrice"]))
        # „Cena poza promocją: 4,99/szt. Cena za 1 szt. przy zakupie 2 szt.: 2,49/szt.”
        kaki = self.offer("Kaki")
        self.assertEqual(("MULTI_BUY", 2), (kaki["promo"]["type"], kaki["promo"]["qty"]))
        self.assertEqual((2.49, 4.99), (kaki["price"], kaki["regularPrice"]))
        # „przy zakupie 6 opak. lub wielokrotności 6 opak.”
        milk = self.offer("PILOS Mleko UHT 3,2%, edycja limitowana")
        self.assertEqual({"type": "MULTI_BUY", "qty": 6, "multiples": True, "loyalty": True}, milk["promo"])
        self.assertEqual((1.99, 3.29), (milk["price"], milk["regularPrice"]))

    def test_loose_priced_per_100g_uses_kilo_price(self):
        # cena na kafelku 0,79 zł jest za 100 g – porównujemy cenę za kg
        shallot = self.offer("Ryneczek Lidla Polska cebula szalotka, luzem")
        self.assertTrue(shallot["perKg"])
        self.assertEqual((7.90, 11.90), (shallot["price"], shallot["regularPrice"]))
        apples = self.offer("Ryneczek Lidla Polskie jabłka Szampion, luzem")
        self.assertEqual((2.99, 4.99), (apples["price"], apples["regularPrice"]))
        duck = self.offer("RZEŹNIK Kaczka – tuszka")
        self.assertTrue(duck["perKg"])
        self.assertEqual(16.99, duck["regularPrice"])

    def test_seasonal_and_upcoming(self):
        # produkt sezonowy bez ceny regularnej: od 30.11 do końca publikacji 23.12
        nuts = self.offer("Deluxe Migdały prażone")
        self.assertNotIn("promo", nuts)
        self.assertNotIn("regularPrice", nuts)
        self.assertEqual(("2026-11-30", "2026-12-23"), (nuts["validFrom"], nuts["validTo"]))
        self.assertEqual("2026-12-30", self.offer("DESKA SERÓW Ser gran reserva")["validFrom"])
        self.assertEqual("+ kaucja 1,00 zł", self.offer("Pepsi, Pepsi Zero, Mirinda lub 7UP")["note"])

    def test_price_without_lidl_plus(self):
        tile = {
            "productId": 1, "fullTitle": "Mandarynki", "canonicalUrl": "/p/mandarynki/p1",
            "regionsPrices": {"1": {
                "currentLidlPlusPrice": {"price": {"price": 3.99, "basePrice": {"text": "1 kg = 3,99"}}},
                "currentPrice": {"price": {"price": 5.49}},
            }},
        }
        o = L.parse_item(tile, None)
        self.assertEqual({"type": "DISCOUNT", "loyalty": True}, o["promo"])
        self.assertEqual((3.99, 5.49, 5.49), (o["price"], o["regularPrice"], o["nonLoyaltyPrice"]))

    def test_app_fixture_is_parser_output(self):
        # plik testowy aplikacji (lidl_feed.json) to wynik tego parsera – po zmianie parsera wygeneruj go od nowa:
        # python3 -m ktfeed.lidl_web ../../app/src/test/resources/lidl_page.html > ../../app/src/test/resources/lidl_feed.json
        with open(APP_FIXTURE, encoding="utf-8") as f:
            fixture = json.load(f)
        self.assertEqual(L.parse_page(page(), None), fixture["stores"]["lidl"]["offers"])

    def test_category_links_only_food(self):
        links = L.category_links(page())
        self.assertEqual(["/h/owoce-i-warzywa/h10071012", "/h/napoje/h10071022"], [p for p, _ in links])
        self.assertEqual("owoce-i-warzywa", links[0][1])

    def test_window_and_unescape(self):
        d = date.fromisoformat
        self.assertEqual((d("2026-12-10"), d("2026-12-13")), L.window(d("2026-12-10"), d("2026-12-13"), d("2026-12-08"), d("2026-12-13")))
        # tylko początek w sklepach – do końca publikacji
        self.assertEqual((d("2026-12-07"), d("2026-12-23")), L.window(d("2026-12-07"), None, d("2026-12-03"), d("2026-12-23")))
        # stary koniec w sklepach (październik) przy nowej publikacji – promocja w sklepach już była
        self.assertEqual((None, d("2026-10-21")), L.window(None, d("2026-10-21"), d("2026-12-03"), d("2026-12-13")))
        self.assertEqual("Max's \"World\" & <b>", L.unescape("Max&#39;s &quot;World&quot; &amp; &lt;b&gt;"))
        self.assertEqual("a'b", L.unescape("a&#x27;b"))


ROBOTS = """User-agent: *
Disallow: /cc.js*
Disallow: *?offset=*
Disallow: *id=*
Disallow: /h/mieso-i-drob/

Sitemap: https://www.lidl.pl/static/sitemap.xml
"""


class FakeFetcher:
    def __init__(self, pages, robots_txt=ROBOTS):
        self.pages = dict(pages)
        self.pages["/robots.txt"] = robots_txt
        self.urls = []

    def get(self, url, accept=None):
        path = url[len(L.BASE):]
        self.urls.append(path)
        body = self.pages.get(path)
        if isinstance(body, int):
            raise urllib.error.HTTPError(url, body, "error", {}, io.BytesIO())
        if body is None:
            raise urllib.error.HTTPError(url, 404, "Not Found", {}, io.BytesIO())
        return body


class FetchTest(unittest.TestCase):
    def test_robots_rules(self):
        r = robots.Rules(ROBOTS)
        self.assertTrue(r.allowed("/c/zywnosc-i-napoje/s10068374"))
        self.assertTrue(r.allowed("/h/napoje/h10071022"))
        self.assertFalse(r.allowed("/h/napoje/h10071022?offset=12"))
        self.assertFalse(r.allowed("/p/x?id=1"))
        self.assertFalse(r.allowed("/h/mieso-i-drob/h10095752"))
        own = robots.Rules("User-agent: KtoTaniej-feed\nDisallow: /\n\nUser-agent: *\nAllow: /\n")
        self.assertFalse(own.allowed("/h/napoje/h1"))  # nasza grupa ma pierwszeństwo
        self.assertTrue(robots.Rules("User-agent: *\nDisallow: /h/\nAllow: /h/napoje/\n").allowed("/h/napoje/h1"))
        self.assertFalse(robots.Rules("User-agent: *\nDisallow: /*.html$\n").allowed("/a.html"))
        self.assertTrue(robots.Rules("User-agent: *\nDisallow: /*.html$\n").allowed("/a.html?x=1"))

    def test_start_page_and_categories_with_pauses(self):
        html = page()
        fetcher = FakeFetcher({L.START_PATH: html, "/h/owoce-i-warzywa/h10071012": html})
        pauses = []
        offers = L.fetch(fetcher, pause=1.0, sleep=pauses.append)
        # robots.txt, strona startowa, kategorie z jej linków (napoje – 404 nie przerywa)
        self.assertEqual(["/robots.txt", L.START_PATH, "/h/owoce-i-warzywa/h10071012", "/h/napoje/h10071022"],
                         fetcher.urls)
        self.assertEqual([1.0, 1.0], pauses)
        self.assertEqual(13, len(offers))
        # ta sama oferta na stronie startowej i w kategorii – wersja z kategorią
        self.assertTrue(all(o["category"] == "owoce-i-warzywa" for o in offers))

    def test_disallowed_pages_are_skipped(self):
        fetcher = FakeFetcher({L.START_PATH: "<html></html>", "/h/napoje/h10071022": page()})
        offers = L.fetch(fetcher, pause=0, sleep=lambda s: None)
        # bez linków na stronie startowej – adresy zapasowe; mięso zabronione w robots.txt
        self.assertNotIn("/h/mieso-i-drob/h10095752", fetcher.urls)
        self.assertIn("/h/owoce-i-warzywa/h10071012", fetcher.urls)
        self.assertEqual({"napoje"}, {o["category"] for o in offers})

    def test_blocked_site_is_not_bypassed(self):
        # 403 – strona nie wpuszcza automatów: błąd (zostają poprzednie oferty), bez dalszych prób
        fetcher = FakeFetcher({L.START_PATH: 403})
        with self.assertRaises(PermissionError):
            L.fetch(fetcher, pause=0, sleep=lambda s: None)
        self.assertEqual(["/robots.txt", L.START_PATH], fetcher.urls)
        with self.assertRaises(PermissionError):
            L.fetch(FakeFetcher({}, robots_txt=403), pause=0, sleep=lambda s: None)

    def test_no_offers_is_an_error(self):
        with self.assertRaises(Exception):
            L.fetch(FakeFetcher({L.START_PATH: "<html></html>"}), pause=0, sleep=lambda s: None)


if __name__ == "__main__":
    unittest.main()
