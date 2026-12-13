"""Lidl: promocje z publicznych stron kategorii lidl.pl (przeniesione z aplikacji – wcześniej czytał je telefon).

Każdy kafelek produktu ma w atrybucie `data-grid-data` JSON z ceną, warunkami („cena za 1 szt. przy zakupie
2 szt.”) i datami, w których oferta obowiązuje w sklepach stacjonarnych. Pobieramy stronę „Żywność i napoje”
i pierwsze strony kategorii spożywczych (ok. 10 zapytań, po kolei, z przerwami), zgodnie z robots.txt – bez
kolejnych stron (`?offset=`). Jeśli lidl.pl nie wpuszcza automatów (403), nie obchodzimy tego: zostają poprzednie
oferty, a gazetki Lidla w PDF działają dalej.
"""
import json
import re
import sys
import time
import urllib.error
from datetime import date, datetime, timezone
from zoneinfo import ZoneInfo

from . import robots
from .model import fold, offer, promo

STORE_ID = "lidl"
BASE = "https://www.lidl.pl"
START_PATH = "/c/zywnosc-i-napoje/s10068374"  # „Żywność i napoje” – własne promocje i linki do kategorii
PAUSE = 1.0  # s między stronami
ZONE = ZoneInfo("Europe/Warsaw")

# kategorie spożywcze (slug z adresu lidl.pl – nazwy w języku aplikacji są w jej zasobach)
FOOD_CATEGORIES = [
    "owoce-i-warzywa",
    "mieso-i-drob",
    "ryby-i-owoce-morza",
    "sery-nabial-i-jaja",
    "piekarnia",
    "spizarnia",
    "slodycze-i-przekaski",
    "napoje",
    "mrozonki-mrozona-zywnosc",
]

# na wypadek, gdyby strona startowa nie miała linków (adresy z grudnia 2026)
DEFAULT_CATEGORY_PATHS = [(p, p.split("/")[2]) for p in (
    "/h/owoce-i-warzywa/h10071012",
    "/h/mieso-i-drob/h10095752",
    "/h/sery-nabial-i-jaja/h10095761",
    "/h/piekarnia/h10096086",
    "/h/spizarnia/h10096095",
    "/h/slodycze-i-przekaski/h10096205",
    "/h/napoje/h10071022",
    "/h/mrozonki-mrozona-zywnosc/h10071049",
)]

_GRID = re.compile(r'data-grid-data="([^"]*)"')
_CATEGORY_LINK = re.compile(r'href="(/h/([a-z0-9-]+)/h\d+)"')
_ENTITY = re.compile(r"&(#x[0-9a-fA-F]+|#\d+|quot|amp|lt|gt|apos|nbsp);")

_MARKER = re.compile(r"przed obniżką|poza promocją", re.I)
_REGULAR = re.compile(
    r"(?:przed obniżką|poza promocją)(?:\s*/\s*cena poza promocją)?\s*:\s*(?:1 kg = )?(\d+,\d{2})", re.I)
_PER_KG = re.compile(r"1 kg = (\d+,\d{2})")
_MULTI_WITH_PRICE = re.compile(
    r"przy zakupie (\d+) (?:szt|opak)\.?(?: lub wielokrotności \d+ (?:szt|opak)\.?)?\s*:\s*(\d+,\d{2})", re.I)
_MULTI = re.compile(r"cena za 1 (?:szt|opak)\.? przy zakupie (\d+)", re.I)
_MULTIPLES = re.compile(r"wielokrotno", re.I)
_LIMIT = re.compile(r"Limit:\s*(.+?)\.?\s*(?:Szczegóły|$)", re.I)
_DEPOSIT = re.compile(r"kaucja\s*(\d+,\d{2})\s*zł", re.I)


def unescape(s):
    def one(m):
        e = m.group(1)
        named = {"quot": '"', "amp": "&", "lt": "<", "gt": ">", "apos": "'", "nbsp": " "}
        if e in named:
            return named[e]
        try:
            return chr(int(e[2:], 16) if e.startswith("#x") else int(e[1:]))
        except ValueError:
            return m.group(0)
    return _ENTITY.sub(one, s)


def category_links(html):
    """Linki (adres, slug) do kategorii spożywczych ze strony startowej, w kolejności FOOD_CATEGORIES."""
    found = {}
    for m in _CATEGORY_LINK.finditer(html):
        found[m.group(2)] = m.group(1)
    return [(found[slug], slug) for slug in FOOD_CATEGORIES if slug in found]


def window(store_start, store_end, price_start, price_end):
    """Okres ważności w sklepach stacjonarnych. Daty storeStart/EndDate to dni, w których produkt jest w sklepach
    (np. tylko sobota 12.12); daty ceny to okres publikacji na stronie (zwykle dłuższy)."""
    if store_start and store_end and store_end >= store_start:
        return store_start, store_end
    if store_start:
        return store_start, price_end
    if store_end and price_start and store_end < price_start:
        return None, store_end  # promocja w sklepach skończyła się przed nowym okresem publikacji
    if store_end:
        return price_start, store_end
    return price_start, price_end


def _num(s):
    return float(s.replace(",", "."))


def _obj(o, key):
    v = (o or {}).get(key)
    return v if isinstance(v, dict) else None


def _str(o, key):
    v = (o or {}).get(key)
    return v if isinstance(v, str) else None


def _long(o, key):
    v = (o or {}).get(key)
    if isinstance(v, bool):
        return None
    if isinstance(v, (int, float)) and float(v).is_integer():
        return int(v)
    if isinstance(v, str) and re.fullmatch(r"-?\d+", v.strip()):
        return int(v)
    return None


def _double(o, key):
    v = (o or {}).get(key)
    if isinstance(v, bool):
        return None
    if isinstance(v, (int, float)):
        return float(v)
    if isinstance(v, str):
        try:
            return float(v)
        except ValueError:
            return None
    return None


def _epoch_date(seconds, zone):
    return datetime.fromtimestamp(seconds, tz=timezone.utc).astimezone(zone).date()


def _iso_date(text, zone):
    try:
        return datetime.fromisoformat(text.replace("Z", "+00:00")).astimezone(zone).date()
    except ValueError:
        try:
            return date.fromisoformat(text[:10])
        except ValueError:
            return None


def parse_item(obj, category):
    product_id = _long(obj, "productId")
    if product_id is None:
        product_id = _long(obj, "itemId")
    title = (_str(obj, "fullTitle") or _str(obj, "title") or "").strip()
    if product_id is None or not title:
        return None
    rp = _obj(obj, "regionsPrices")
    prices = None
    if rp:
        prices = _obj(rp, "1") or next((v for v in rp.values() if isinstance(v, dict)), None)
    plus = _obj(_obj(prices, "currentLidlPlusPrice"), "price")
    current = _obj(prices, "currentPrice")
    standard = (_obj(current, "price") or current) if current else None
    p = plus or standard
    if not p:
        return None
    shown = _double(p, "price")
    if not shown or shown <= 0:
        return None
    old = _double(p, "oldPrice")
    if old is None:
        old = _double(_obj(p, "discount"), "deletedPrice")
    packaging = (_str(_obj(p, "packaging"), "text") or "").strip() or None
    text = re.sub(r"\s+", " ", _str(_obj(p, "basePrice"), "text") or "").strip()

    zone = ZONE
    if _str(obj, "timezoneId"):
        try:
            zone = ZoneInfo(_str(obj, "timezoneId"))
        except (KeyError, ValueError):
            pass
    start = _long(obj, "storeStartDate")
    end = _long(obj, "storeEndDate")
    valid_from, valid_to = window(
        _epoch_date(start, zone) if start is not None else None,
        _epoch_date(end, zone) if end is not None else None,
        _iso_date(_str(p, "startDate"), zone) if _str(p, "startDate") else None,
        _iso_date(_str(p, "endDate"), zone) if _str(p, "endDate") else None,
    )

    pack_is_kg = packaging is not None and fold(packaging).replace(" ", "") == "1kg"
    loose = "luzem" in fold(title) or (pack_is_kg and "opak" not in text)
    marker = _MARKER.search(text)
    before = text[:marker.start()] if marker else text
    after = text[marker.start():] if marker else ""

    price = shown
    if loose:
        # na wagę: cena może być podana za 100 g, dlatego bierzemy „1 kg = …”
        m = _PER_KG.search(before)
        if m:
            price = _num(m.group(1))
        m = _PER_KG.search(after)
        regular = _num(m.group(1)) if m else (old if pack_is_kg else None)
    else:
        m = _REGULAR.search(text)
        regular = _num(m.group(1)) if m else old
    standard_price = _double(standard, "price") if standard else None
    if regular is None and plus and standard:
        regular = standard_price

    multi_price = _MULTI_WITH_PRICE.search(text)
    m = _MULTI.search(text)
    multi_qty = int(m.group(1)) if m else None
    multiples = bool(_MULTIPLES.search(text))
    if multi_price and int(multi_price.group(1)) > 1:
        # „Cena poza promocją: 4,99/szt. Cena za 1 szt. przy zakupie 2 szt.: 2,49/szt.”
        regular = regular if regular is not None else price
        price = _num(multi_price.group(2))
        p_ = promo("MULTI_BUY", qty=int(multi_price.group(1)), multiples=multiples)
    elif multi_qty and multi_qty > 1:
        p_ = promo("MULTI_BUY", qty=multi_qty, multiples=multiples)
    elif regular is not None and regular > price + 0.004:
        p_ = promo("DISCOUNT")
    else:
        p_ = promo()
    if p_["type"] != "NONE" and plus:
        p_["loyalty"] = True
    if regular is not None and regular < price - 0.004:
        regular = None

    notes = []
    m = _LIMIT.search(text)
    if m and m.group(1).strip():
        notes.append("Limit: " + m.group(1).strip())
    m = _DEPOSIT.search(text)
    if m:
        notes.append(f"+ kaucja {m.group(1)} zł")
    if plus and p_["type"] == "NONE":
        notes.append("Lidl Plus")

    url = _str(obj, "canonicalUrl")
    return offer(
        STORE_ID, str(product_id), title, round(price, 2),
        regular=round(regular, 2) if regular is not None else None,
        promo_=p_,
        packaging=packaging,
        image=_str(obj, "image"),
        url=(url if url.startswith("http") else BASE + url) if url else None,
        category=category,
        per_kg=loose,
        valid_from=valid_from.isoformat() if valid_from else None,
        valid_to=valid_to.isoformat() if valid_to else None,
        note=" · ".join(notes) or None,
        # cena bez aplikacji Lidl Plus – dla tych, którzy jej nie mają
        non_loyalty=standard_price if plus and standard_price else None,
    )


def parse_page(html, category):
    out = {}
    for m in _GRID.finditer(html):
        try:
            obj = json.loads(unescape(m.group(1)))
        except ValueError:
            continue
        if not isinstance(obj, dict):
            continue
        try:
            o = parse_item(obj, category)
        except (TypeError, ValueError, KeyError, AttributeError):
            continue
        if o and o["id"] not in out:
            out[o["id"]] = o
    return list(out.values())


def fetch(fetcher, pause=PAUSE, sleep=time.sleep):
    """Strona „Żywność i napoje” i pierwsze strony kategorii spożywczych, po kolei, z przerwami."""
    rules = robots.load(fetcher, BASE)

    def get(path):
        if not rules.allowed(path):
            print(f"lidl: robots.txt nie pozwala na {path} – pomijam", file=sys.stderr)
            return None
        try:
            return fetcher.get(BASE + path)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return None
            if e.code in (401, 403, 429):
                # strona nie chce automatów – nie obchodzimy tego, zostają poprzednie oferty
                raise PermissionError(f"lidl.pl: HTTP {e.code} – strona nie wpuszcza automatów") from e
            raise

    offers = {}
    start = get(START_PATH)
    for o in parse_page(start, None) if start else []:
        offers.setdefault(o["id"], o)
    categories = (category_links(start) if start else []) or DEFAULT_CATEGORY_PATHS
    failed = None
    for path, slug in categories:
        sleep(pause)
        try:
            page = get(path)
        except PermissionError:
            raise
        except Exception as e:  # jedna kategoria nie odpowiedziała – reszta się liczy
            failed = e
            continue
        # ta sama oferta bywa na stronie startowej i w kategorii – zostawiamy wersję z kategorią
        for o in parse_page(page, slug) if page else []:
            offers[o["id"]] = o
    if not offers:
        raise failed or ValueError("brak ofert na stronach lidl.pl")
    return list(offers.values())


def main(argv=None):
    """Oferty z zapisanej strony (plik testowy aplikacji): python3 -m ktfeed.lidl_web strona.html."""
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument("page")
    ap.add_argument("--category", default=None)
    args = ap.parse_args(argv)
    with open(args.page, encoding="utf-8") as f:
        offers = parse_page(f.read(), args.category)
    feed = {"version": 1, "generatedAt": 0, "stores": {STORE_ID: {"fetchedAt": 0, "offers": offers, "flyers": []}}}
    json.dump(feed, sys.stdout, ensure_ascii=False, indent=1)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main()
