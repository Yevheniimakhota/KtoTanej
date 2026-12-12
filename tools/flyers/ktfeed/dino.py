"""Dino: gazetki z marketdino.pl.

Strona /gazetki/lista/standard zawiera dane gazetek (daty, strony) i „hotspoty” – zaznaczone na stronach produkty
z kodem EAN, nazwą i ceną z gazetki. Warunki promocji (np. „PRZY ZAKUPIE 3 SZTUK”, „2+1”, cena regularna)
są w danych strony produktu (/produkt/<slug>/_payload.json – ten sam plik, który pobiera przeglądarka).
robots.txt marketdino.pl zabrania tylko /wyszukiwarka/, /listy-zakupowe i /trigger-error.
"""
import json
import re
from datetime import date, datetime, timedelta

from . import nuxt
from .model import category_for, is_ean, offer, packaging_from_name, promo

STORE_ID = "dino"
BASE = "https://marketdino.pl"
LIST_URL = BASE + "/gazetki/lista/standard"


def leaflets(html):
    """Gazetki ze strony listy (bez katalogów alkoholowych)."""
    data = nuxt.from_html(html)
    found = nuxt.find_key(data, "leaflets") or []
    return [lf for lf in found if isinstance(lf, dict) and "alcohol" not in (lf.get("promoNewsType") or "")]


def _day(text, end=False):
    """„2026-12-15 22:30:00” → 2026-12-15; koniec o północy („2026-12-16 00:00:00”) to jeszcze poprzedni dzień."""
    if not text:
        return None
    try:
        dt = datetime.strptime(text[:19], "%Y-%m-%d %H:%M:%S")
    except ValueError:
        return text[:10]
    d = dt.date()
    if end and dt.hour == 0 and dt.minute == 0:
        d -= timedelta(days=1)
    return d.isoformat()


def hotspots(leaflet):
    """(strona, hotspot) dla zaznaczonych produktów (bez alkoholu)."""
    for page in leaflet.get("pages") or []:
        for h in page.get("hotspots") or []:
            p = h.get("product") or {}
            if h.get("isActive") is False or h.get("isAlcohol") or not p.get("slug") or not p.get("price"):
                continue
            yield page, h


def details_from_payload(text):
    """Produkt ze strony /produkt/<slug>/_payload.json."""
    data = nuxt.resolve(json.loads(text))
    d = data.get("data") if isinstance(data, dict) else None
    if not isinstance(d, dict):
        return None
    for v in d.values():
        if isinstance(v, dict) and isinstance(v.get("price"), dict):
            return trim(v)
    return None


_PRICE_FIELDS = ("price", "oldPrice", "specialPriceConditions", "multibuy", "isXyPromo", "xyPromo", "dinoUnit")


def trim(product):
    """Tylko pola potrzebne do oferty."""
    photos = [ph for ph in product.get("photos") or [] if (ph.get("file") or {}).get("url") and not ph.get("backgroundImage")]
    main = next((ph for ph in photos if ph.get("main")), photos[0] if photos else None)
    return {
        "price": {k: (product.get("price") or {}).get(k) for k in _PRICE_FIELDS},
        "details": {"name": (product.get("details") or {}).get("name")},
        "photos": [{"file": {"url": main["file"]["url"]}, "main": True}] if main else [],
        "categoryPath": product.get("categoryPath") or [],
    }


_QTY = re.compile(r"PRZY\s+ZAKUPIE\s+(\d+)", re.I)
_XY = re.compile(r"^\s*(\d+)\s*\+\s*(\d+)\s*$")


def price_terms(hotspot_price, product):
    """(cena, cena regularna, promocja, za kg) z hotspotu i danych produktu."""
    price = float(hotspot_price)
    pr = (product or {}).get("price") or {}
    # dane produktu dotyczą bieżącej ceny; gdy różnią się od gazetki, zostaje sama cena z gazetki
    if not pr or _f(pr.get("price")) != price:
        return price, None, promo("DISCOUNT"), False
    old = _f(pr.get("oldPrice"))
    per_kg = (pr.get("dinoUnit") or "").strip(". ").lower() == "kg"
    xy = _XY.match(pr.get("xyPromo") or "") if pr.get("isXyPromo") else None
    if xy and old:
        # „2+1”: w gazetce cena za sztukę po rabacie, w aplikacji – cena regularna i warunek
        return old, old, promo("BUY_GET", qty=int(xy.group(1)), free=int(xy.group(2))), per_kg
    qty = _QTY.search(pr.get("specialPriceConditions") or "")
    if pr.get("multibuy") and qty:
        return price, old if old and old > price else None, promo("MULTI_BUY", qty=int(qty.group(1))), per_kg
    if old and old > price:
        return price, old, promo("DISCOUNT"), per_kg
    # cena bez obniżki (produkt tylko pokazany w gazetce) – to zwykła cena
    return price, price, promo("NONE"), per_kg


_BY_KG = re.compile(r"(?:^|[^\d\s.,])\s+kg\.?\s*$", re.I)


def sold_by_kg(name):
    """„Pomarańcza kg”, „Jabłko kg” – cena za kilogram (gdy dane produktu nie podają jednostki)."""
    return bool(_BY_KG.search(name or "")) and packaging_from_name(name) is None


def _f(v):
    try:
        return float(v) if v not in (None, "") else None
    except (TypeError, ValueError):
        return None


def _where(name, page_no):
    """„Gazetka 50 / 2026, str. 3”, „Gazetka Weekendowe okazje, str. 1”."""
    if not page_no:
        return None
    name = (name or "").strip()
    title = name if name.lower().startswith("gazetka") else f"Gazetka {name}".strip()
    return f"{title}, str. {page_no}"


def build(leaflet_list, details, today):
    """Oferty i gazetki. [details] – slug → dane produktu (albo None)."""
    offers, flyers = [], []
    for lf in leaflet_list:
        valid_from = _day(lf.get("activeFrom"))
        valid_to = _day(lf.get("activeTo"), end=True)
        if valid_to and valid_to < today.isoformat():
            continue
        pages = lf.get("pages") or []
        cover = ((pages[0].get("file") or {}).get("url")) if pages else None
        flyers.append({
            "id": f"{STORE_ID}:{lf['id']}",
            "storeId": STORE_ID,
            "title": lf.get("name") or "Gazetka Dino",
            "url": LIST_URL,
            "coverUrl": cover,
            "validFrom": valid_from,
            "validTo": valid_to,
        })
        seen = set()
        for page, h in hotspots(lf):
            p = h["product"]
            if p["id"] in seen:
                continue
            seen.add(p["id"])
            prod = details.get(p["slug"])
            path = (prod or {}).get("categoryPath") or []
            cat, food = category_for(path, p["name"])
            if not food:
                continue
            price, regular, pr, per_kg = price_terms(p["price"], prod)
            name = ((prod or {}).get("details") or {}).get("name") or p["name"]
            per_kg = per_kg or sold_by_kg(name)
            image = None
            for ph in (prod or {}).get("photos") or []:
                url = (ph.get("file") or {}).get("url")
                if url and (ph.get("main") or image is None) and not ph.get("backgroundImage"):
                    image = url
            ean = h.get("ean") if is_ean(h.get("ean")) else None
            offers.append(offer(
                STORE_ID, f"{lf['id']}-{p['id']}", name, price,
                regular=regular, promo_=pr, packaging=None if per_kg else packaging_from_name(name),
                image=image, url=f"{BASE}/produkt/{p['slug']}", category=cat, per_kg=per_kg,
                valid_from=valid_from, valid_to=valid_to, ean=ean,
                note=_where(lf.get("name"), page.get("no")),
            ))
    return offers, flyers


def fetch(fetcher, today, previous_details=None, log=print):
    """Pobiera gazetki i dane produktów. [previous_details] – slug → dane z poprzedniego przebiegu."""
    html = fetcher.get(LIST_URL)
    lfs = [lf for lf in leaflets(html)
           if not _day(lf.get("activeTo"), end=True) or _day(lf.get("activeTo"), end=True) >= today.isoformat()]
    details = dict(previous_details or {})
    slugs = []
    for lf in lfs:
        for _, h in hotspots(lf):
            s = h["product"]["slug"]
            if s not in slugs:
                slugs.append(s)
    errors = 0
    for s in slugs:
        cached = details.get(s)
        hp = next(h["product"]["price"] for lf in lfs for _, h in hotspots(lf) if h["product"]["slug"] == s)
        if cached and _f((cached.get("price") or {}).get("price")) == _f(hp):
            continue
        try:
            details[s] = details_from_payload(fetcher.get(f"{BASE}/produkt/{s}/_payload.json", accept="application/json"))
        except Exception as e:  # pojedynczy produkt – zostaje sama cena z gazetki
            errors += 1
            details[s] = None
            if errors <= 3:
                log(f"dino: {s}: {e}")
    offers, flyers = build(lfs, details, today)
    log(f"dino: {len(lfs)} gazetek, {len(slugs)} produktów, {len(offers)} ofert, błędów produktów: {errors}")
    return offers, flyers, {s: details[s] for s in slugs if details.get(s)}
