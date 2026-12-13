"""Aldi: oferty tygodnia ze strony aldi.pl/oferty.html (dane strony w __NEXT_DATA__, jedno zapytanie).

Każdy produkt ma okres promocji (validFromLocalDate–validUntilLocalDate), cenę i etykietę („2+2 GRATIS”,
„-33% PRZY ZAKUPIE 2 SZT.”, „-50% CO DRUGA SZT.”, „21% TANIEJ”, „AKCJA”) oraz opis ceny regularnej.
"""
import json
import re

from .flyertext import pack_kg
from .model import category_for, fold, offer, parse_amount, promo

STORE_ID = "aldi"
BASE = "https://www.aldi.pl"
OFFERS_URL = BASE + "/oferty.html"

# działy z towarami przemysłowymi (odzież, zabawki, dom…) – nie porównujemy ich cen
_NON_FOOD_SECTION = re.compile(
    r"odziez|zabawk|akcesori|dom\b|domu|poscie|prezent|dekorac|ogrod|warsztat|narzedz|sport|elektron|"
    r"hit oferta|special|swiateczne ozdoby|obuwi|bielizn|tekstyl|rower|auto", re.I)
_NON_FOOD_UNIT = re.compile(r"^(para|komplet|zestaw)\b", re.I)


def page_data(html):
    m = re.search(r'<script id="__NEXT_DATA__"[^>]*>(.*?)</script>', html, re.S)
    if not m:
        raise ValueError("brak __NEXT_DATA__ na stronie ofert")
    data = json.loads(m.group(1))
    api = json.loads(data["props"]["pageProps"]["apiData"])
    for key, entry in api:
        if key == "OFFER_GET":
            return entry["res"]
    raise ValueError("brak danych ofert (OFFER_GET)")


def sections(res):
    """objectID → nazwy działów („Od soboty 12.12 / Odzież w super cenach”)."""
    out = {}
    for cat in res.get("categories") or []:
        for block in cat.get("content") or []:
            for pid in block.get("productIds") or []:
                out.setdefault(pid, []).append(f"{cat.get('title', '')} / {block.get('title') or ''}")
    return out


# „Cena regularna: 7,99 zł/szt.” albo „… zł/opak.” – za opakowanie; „Cena regularna: 324,75 zł/kg.” – za kg
# (także „zł/l”, „zł/100 g”): taką cenę przeliczamy z gramatury, bez gramatury jej nie podajemy
_REGULAR = re.compile(
    r"CENA\s+REGULARNA:\s*(\d+[.,]\d{2})\s*z[łl]?\s*[./]?\s*(?:(?:1\s*)?(kg|l)\b|100\s*(g|ml)\b)?", re.I)
_GRATIS = re.compile(r"(\d+)\s*\+\s*(\d+)\s*GRATIS", re.I)
_PERCENT = re.compile(r"(\d+)\s*%")
_QTY = re.compile(r"PRZY\s+ZAKUPIE\s+(\d+)", re.I)


def regular_price(info, pack=None, per_kg=False):
    """Cena regularna opakowania z opisu ceny; za kg / l / 100 g przeliczona przez gramaturę [pack]."""
    m = _REGULAR.search(info or "")
    if not m:
        return None
    value = parse_amount(m.group(1))
    per_100 = m.group(3) is not None
    if m.group(2) is None and not per_100:
        return value  # za sztukę / opakowanie
    if per_kg:
        return round(value * 10, 2) if per_100 else value
    kg = pack_kg(pack) if pack else None
    if not kg:
        return None
    return round(value * kg * (10 if per_100 else 1), 2)


def price_terms(p, pack=None, per_kg=False):
    """(cena, cena regularna, promocja) z jednego wpisu promotionPrices; [pack] – gramatura („40 g”)."""
    label = ((p.get("priceTagLabels") or {}).get("promoText1") or "").strip()
    value = float(p["priceValue"])
    info = " ".join(b.get("basePriceAdditionalInformation") or "" for b in p.get("basePrice") or [])
    regular = regular_price(info, pack, per_kg)
    strike = ((p.get("strikePrice") or {}).get("strikePriceValue"))
    if not label:
        return value, value, promo("NONE")
    g = _GRATIS.search(label)
    if g:
        # „2+2 GRATIS”: cena za sztukę bez rabatu, część sztuk gratis
        return value, regular or value, promo("BUY_GET", qty=int(g.group(1)), free=int(g.group(2)))
    pct = _PERCENT.search(label)
    if "CO DRUG" in label.upper() and pct:
        percent = int(pct.group(1))
        base = regular or (round(value / (1 - percent / 100), 2) if percent < 100 else value)
        return base, base, promo("NTH_DISCOUNT", qty=2, percent=percent)
    q = _QTY.search(label)
    if q:
        return value, regular, promo("MULTI_BUY", qty=int(q.group(1)))
    return value, strike or regular, promo("DISCOUNT")


_CONTAINER = re.compile(r"^(opak|opakowanie|sztuka|szt|butelka|słoik|puszka|kubek|tacka|karton|torebka|paczka|"
                        r"woreczek|pudełko|wiaderko|tubka|zgrzewka|baton|kostka|siatka)\.?\s+", re.I)


def packaging(unit):
    """„opak. 800 g - 800 g” → „800 g”, „słoik 280 g” → „280 g”, „sztuka” → None."""
    text = re.sub(r"\s+", " ", (unit or "").split(";")[0]).strip()
    text = _CONTAINER.sub("", text)
    parts = [x.strip() for x in text.split(" - ")]
    if len(parts) == 2 and parts[0].lower() == parts[1].lower():
        text = parts[0]
    if not re.search(r"\d", text):
        return None
    return text


def _note(product):
    parts = []
    for line in re.split(r"[;\n]+", product.get("shortDescription") or ""):
        line = line.strip()
        if line.lower().startswith("limit"):
            parts.append(line.rstrip("."))
    if product.get("isDepositProduct"):
        parts.append("+ kaucja za opakowanie")
    return "; ".join(parts) or None


def _name(product):
    name = re.sub(r"\s+", " ", product.get("name") or "").strip()
    brand = re.sub(r"\s+", " ", (product.get("brandName") or "").replace("`", "'")).strip(" _")
    if brand and fold(brand) not in fold(name):
        name = f"{brand} {name}"
    return name


def build(res):
    offers = []
    sec = sections(res)
    for pid, product in (res.get("algoliaDataMap") or {}).items():
        section_text = fold(" ".join(sec.get(pid, [])))
        unit = (product.get("salesUnit") or "").strip()
        if _NON_FOOD_SECTION.search(section_text) or _NON_FOOD_UNIT.match(unit) \
                or any(c.endswith("-bn") for c in product.get("categoryIDs") or []):
            continue
        lvl0 = ((product.get("hierarchicalCategories") or {}).get("lvl0") or [])
        cat, food = category_for(lvl0, product.get("name") or "")
        if not food or (cat is None and not lvl0 and not re.search(r"\d\s*(g|kg|ml|l)\b|cena za kg", unit, re.I)):
            continue
        per_kg = "cena za kg" in unit.lower()
        image = next((a.get("url") for a in product.get("assets") or [] if a.get("type") == "primary"), None)
        slug = product.get("productSlug")
        for p in product.get("promotionPrices") or []:
            if p.get("priceValue") is None:
                continue
            price, regular, pr = price_terms(p, None if per_kg else packaging(unit), per_kg)
            offers.append(offer(
                STORE_ID, f"{pid}-{p.get('validFromLocalDate', '')}", _name(product), price,
                regular=regular, promo_=pr, packaging=None if per_kg else packaging(unit),
                image=image, url=f"{BASE}/produkt-szczegoly/{slug}.html" if slug else OFFERS_URL,
                category=cat, per_kg=per_kg,
                valid_from=p.get("validFromLocalDate"), valid_to=p.get("validUntilLocalDate"),
                note=_note(product),
            ))
    return offers


def fetch(fetcher, log=print):
    res = page_data(fetcher.get(OFFERS_URL))
    offers = build(res)
    log(f"aldi: {len(res.get('algoliaDataMap') or {})} produktów, {len(offers)} ofert spożywczych")
    return offers
