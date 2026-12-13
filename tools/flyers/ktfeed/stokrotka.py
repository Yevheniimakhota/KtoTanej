"""Stokrotka – oferty z gazetki w PDF (stokrotka.pl/oferta/gazetki-promocyjne/).

Strona z listą gazetek podaje okres ważności, okładkę i link „Pobierz” do pliku PDF. Gazetka z drukarni
ma warstwę tekstową, więc nazwy, ceny i warunki czytamy z położenia słów (flyertext). Zdjęcia produktów
szukamy po nazwie w Open Food Facts (offphoto) – wycinki z gazetki wyglądały źle. Ta sama gazetka nie jest
pobierana drugi raz – oferty bierzemy z poprzedniego przebiegu (pamięć podręczna po numerze gazetki).

Daty w gazetce: nagłówek strony „Od czwartku do niedzieli • 10-13.12”, pas w środku strony
„Tylko w sobotę • 12.12” (dotyczy produktów pod nim) i plakietka „TYLKO W DNIACH 11-12.12” przy produkcie.
"""
import html
import os
import re
import tempfile
from datetime import date

from . import flyertext as ft
from .model import category_for, offer, promo

STORE_ID = "stokrotka"
BASE = "https://stokrotka.pl"
LIST_URL = BASE + "/oferta/gazetki-promocyjne/"
# zmiana sposobu odczytu = ponowne przetworzenie gazetek z pamięci podręcznej
PARSER_VERSION = 4  # 4: cena bez aplikacji (nonLoyaltyPrice); 3: alkohol; 2: promocje bez ceny

_LINK = re.compile(r'href="(https://stokrotka\.pl/oferta/gazetki-promocyjne/([a-z0-9-]+)-(\d+)\.html)"\s+title="([^"]*)"')
_DATES = re.compile(r"OD\s+(\d{2})-(\d{2})-(\d{4})\s+DO\s+(\d{2})-(\d{2})-(\d{4})", re.I)
_COVER = re.compile(r'class="press-img[^"]*"\s+data-src="([^"]+)"')
_DOWNLOAD = re.compile(r'href="(https://stokrotka\.pl/oferta/gazetki-promocyjne/download-file,[a-z0-9-]+\.html)"')


# ------------------------------------------------------------ lista gazetek ----

def parse_list(text):
    """Gazetki ze strony z listą: [{id, slug, title, url, cover, pdf, validFrom, validTo}]."""
    out = []
    seen = set()
    for chunk in text.split('class="CGP_IMAGE_LIST"')[1:]:
        m = _LINK.search(chunk)
        if not m or m[3] in seen:
            continue
        seen.add(m[3])
        d = _DATES.search(chunk)
        cover = _COVER.search(chunk)
        pdf = _DOWNLOAD.search(chunk)
        out.append({
            "id": m[3],
            "slug": m[2],
            "title": html.unescape(m[4]).strip(),
            "url": m[1],
            "cover": (BASE + cover[1] if cover[1].startswith("/") else cover[1]) if cover else None,
            "pdf": pdf[1] if pdf else None,
            "validFrom": f"{d[3]}-{d[2]}-{d[1]}" if d else None,
            "validTo": f"{d[6]}-{d[5]}-{d[4]}" if d else None,
        })
    return out


def is_main(flyer):
    """Oferty czytamy z gazetki „Supermarket” (pełny asortyment); Market i Express to mniejsze sklepy."""
    return flyer["slug"].startswith("supermarket") and bool(flyer["pdf"])


# ------------------------------------------------------------------- daty ----

def _closest_year(day, month, around):
    """Rok, dla którego data dzień.miesiąc jest najbliżej [around] (gazetka z przełomu roku)."""
    best = None
    for y in (around.year - 1, around.year, around.year + 1):
        try:
            d = date(y, month, day)
        except ValueError:
            continue
        if best is None or abs((d - around).days) < abs((best - around).days):
            best = d
    return best


def parse_days(text, around):
    """„10-13.12”, „12.12”, „10.12-16.12” → (od, do) jako daty; None, gdy brak daty."""
    m = re.search(r"(\d{1,2})(?:\.(\d{1,2}))?\s*[-–]\s*(\d{1,2})\.(\d{1,2})(?![.\d])", text)
    if m:
        start = _closest_year(int(m[1]), int(m[2] or m[4]), around)
        end = _closest_year(int(m[3]), int(m[4]), around)
        if start and end and start <= end:
            return start, end
        return None
    m = re.search(r"(?<![\d.])(\d{1,2})\.(\d{1,2})(?![.\d])", text)
    if m:
        d = _closest_year(int(m[1]), int(m[2]), around)
        return (d, d) if d else None
    return None


def date_marks(lines, width, height, around):
    """Pasy z datami („… • 10-13.12”) i plakietki „TYLKO W DNIACH” ze strony.

    Pas obejmuje produkty pod nim aż do następnego pasa; dwa pasy na tej samej wysokości dzielą stronę
    na kolumny. Zwraca (pasy [{box, x0, x1, days}], plakietki [{box, days}])."""
    banners = []
    for ln in lines:
        if "•" in ln["text"] and ft.h(ln) >= 15:
            days = parse_days(ln["text"].split("•", 1)[1], around)
            if days:
                banners.append({"box": ln, "days": days})
    banners.sort(key=lambda b: (b["box"]["y0"], b["box"]["x0"]))
    for b in banners:
        row = [o for o in banners if abs(o["box"]["y0"] - b["box"]["y0"]) < 10]
        row.sort(key=lambda o: o["box"]["x0"])
        i = row.index(b)
        cx = [(o["box"]["x0"] + o["box"]["x1"]) / 2 for o in row]
        b["x0"] = 0.0 if i == 0 else (cx[i - 1] + cx[i]) / 2
        b["x1"] = width if i == len(row) - 1 else (cx[i] + cx[i + 1]) / 2
    badges = []
    for ln in lines:
        if not re.search(r"TYLKO\s+W\s+DNIACH", ln["text"], re.I):
            continue
        hb = ft.h(ln)
        for other in lines:
            if other is ln:
                continue
            if (other["y1"] > ln["y1"] + 1 and -hb <= other["y0"] - ln["y1"] <= 2 * hb + 4
                    and min(other["x1"], ln["x1"]) - max(other["x0"], ln["x0"]) > 0):
                days = parse_days(other["text"], around)
                if days:
                    badges.append({"box": ft.union(ln, other), "days": days})
                    break
    return banners, badges


def _anchor(o):
    return ft.union(*[b for b in (o.get("nbox"), o.get("tbox")) if b])


def offer_days(o, banners, badges):
    """Dni z pasa nad produktem albo z plakietki przy nim (plakietka ma pierwszeństwo); None – cała gazetka."""
    a = _anchor(o)
    near = [(ft.gap(b["box"], a), b) for b in badges]
    near = [x for x in near if x[0] < 40]
    if near:
        return min(near, key=lambda x: x[0])[1]["days"]
    cx = (a["x0"] + a["x1"]) / 2
    above = [b for b in banners if b["box"]["y1"] <= a["y0"] + 6 and b["x0"] <= cx <= b["x1"]]
    if above:
        return max(above, key=lambda b: b["box"]["y1"])["days"]
    return None


# ------------------------------------------------------------- oferty ----

_SMALL = {"z", "ze", "w", "we", "i", "do", "na", "od", "dla", "bez", "o", "oraz", "lub", "po", "a", "la"}
_KEEP_UPPER = {"UHT", "BIO", "XXL", "XL", "MSC", "BBQ", "SM", "ZM", "OSM", "SPA", "LED"}
_VOWELS = set("AEIOUYĄĘÓ")


def nice_name(raw):
    """„MASŁO EKSTRA FARM MILK” → „Masło Ekstra Farm Milk”, „MLEKO UHT 3,2%” → „Mleko UHT 3,2%”."""
    out = []
    for i, word in enumerate(raw.split()):
        letters = "".join(c for c in word if c.isalpha())
        if i > 0 and word.lower() in _SMALL:
            out.append(word.lower())
            continue
        if word.upper() in _KEEP_UPPER or (letters and len(letters) <= 3 and not (set(letters.upper()) & _VOWELS)):
            out.append(word)
            continue
        parts = []
        for part in word.split("-"):
            low = part.lower()
            k = next((j for j, c in enumerate(low) if c.isalpha()), None)
            parts.append(low if k is None else low[:k] + low[k].upper() + low[k + 1:])
        out.append("-".join(parts))
    name = " ".join(out)
    return name.rstrip("*").strip()


_PACK = re.compile(r"^\s*((?:\d+\s*x\s*)?\d+(?:,\d+)?(?:\s*[-–]\s*\d+(?:,\d+)?)?\s*(?:g|kg|ml|l|szt\.?|opak\.?))(?![\w])")


def packaging(detail):
    m = _PACK.search(detail or "")
    return re.sub(r"\s+", " ", m[1]).strip() if m else None


def _num(s):
    return float(s.replace(" ", "").replace(",", "."))


def _fmt(v):
    return f"{v:.2f}".replace(".", ",")


def single_price(detail):
    """Cena przy zakupie 1 szt. z opisu („Przy zakupie 1 szt.: 4,99 zł (24,95 zł/kg)”)."""
    m = re.search(r"przy\s*zakupie\s*1\s*(?:szt|opak)\w*\.?\s*:\s*(\d+,\d{2})\s*zł(?!\s*/)", detail, re.I)
    if m:
        return _num(m[1])
    m = re.search(r"przy\s*zakupie\s*1\s*(?:szt|opak)\w*\.?\s*:\s*(\d+,\d{2})\s*zł\s*/\s*(?:kg|l)\b", detail, re.I)
    pk = ft.pack_kg(detail)
    if m and pk:
        return round(_num(m[1]) * pk, 2)
    return None


def to_offer(o, flyer, page_no, local_id, days, image=None):
    """Oferta z gazetki → słownik WebOffer; None, gdy bez ceny (np. sama plakietka „2+1”)."""
    price = o["price"]
    if price is None or not o["name"]:
        return None
    name = nice_name(o["name"])
    cat, food = category_for(None, name)
    if not food:
        return None
    conds = [c for c in o["cond"].split("+") if c != "none"]
    app = "app" in conds
    multi = next((int(c[6:]) for c in conds if c.startswith("multi:")), 0)
    if any(c.startswith(("gratis:", "nth:")) for c in conds):
        return None  # cena przy „2+1” to cena regularna, a rabat liczy się dopiero przy kasie – nie umiemy jej pewnie podać
    detail = o["detail"] or ""
    old, alt = o.get("old"), o.get("alt")
    per100 = o["unit"] == "100g"
    k = 10 if per100 else 1
    notes = []
    if per100:
        notes.append(f"cena za 100 g: {_fmt(price)} zł")
    if multi > 1:
        regular = single_price(detail) or old or alt
        pr = promo("MULTI_BUY", qty=multi, loyalty=app)
    else:
        regular = old if old and old > price else (alt if alt and alt > price else None)
        pr = promo("DISCOUNT", loyalty=app) if regular else None
    if app and alt and (regular is None or abs(alt - regular) > 0.004):
        notes.append(f"bez aplikacji: {_fmt(alt * k if per100 else alt)} zł{'/kg' if per100 else ''}")
    if app and not pr:
        notes.append("cena z aplikacją Stokrotka")
    if regular is not None and regular < price - 0.004:
        regular = None
    lim = re.search(r"Limit(?:\s+dzienny)?:\s*\d+\s*(?:szt|kg|opak|op)\.?(?:\s*gratis)?(?:\s*/\s*\w+)?", detail)
    if lim:
        notes.append(re.sub(r"\s+", " ", lim[0]))
    if re.search(r"nie\s+zawiera\s+kaucji", detail, re.I):
        notes.append("cena bez kaucji")
    notes.append(f"Gazetka {flyer['title']}, str. {page_no}")
    pack = packaging(detail)
    per_kg = o["unit"] == "kg" or per100 or (o["unit"] not in ("szt", "opak") and pack == "1 kg")
    valid_from, valid_to = flyer.get("validFrom"), flyer.get("validTo")
    if days:
        f, t = days[0].isoformat(), days[1].isoformat()
        nf = max(f, valid_from) if valid_from else f
        nt = min(t, valid_to) if valid_to else t
        if nf <= nt:
            valid_from, valid_to = nf, nt
    return offer(
        STORE_ID, local_id, name, round(price * k, 2),
        regular=round(regular * k, 2) if regular else None, promo_=pr,
        packaging=None if per_kg and pack in (None, "1 kg") else pack, image=image, url=flyer["url"],
        category=cat, per_kg=per_kg, valid_from=valid_from, valid_to=valid_to,
        note=" · ".join(notes), non_loyalty=round(alt * k, 2) if app and alt else None,
    )


def flyer_offers(pages, flyer):
    """Oferty z całej gazetki."""
    around = date.fromisoformat(flyer["validFrom"]) if flyer.get("validFrom") else date.today()
    out = []
    seen = set()
    for page_no, pg in enumerate(pages, 1):
        lines = ft.words_to_lines(pg["words"])
        found = ft.extract(lines)
        banners, badges = date_marks(lines, pg["width"], pg["height"], around)
        for idx, o in enumerate(found):
            if o["price"] is None or not o["name"]:
                continue
            key = (o["name"], round(o["price"], 2), o["cond"])
            if key in seen:  # ten sam produkt na kilku stronach (np. strona ze spisem hitów)
                continue
            local_id = f"{flyer['id']}-{page_no}-{idx}"
            res = to_offer(o, flyer, page_no, local_id, offer_days(o, banners, badges))
            if not res:
                continue
            seen.add(key)
            out.append(res)
        out += _page_deals(pg, page_no, flyer, around)
    return out


def _page_deals(pg, page_no, flyer, around):
    """Promocje bez ceny („2+1 gratis na wszystkie …”) – ze słów strony, ważne w dniach gazetki."""
    from . import deals as D
    from . import tiles as T
    words = [T.Line(dict(text=w["text"], x0=w["x0"], y0=w["y0"], x1=w["x1"], y1=w["y1"])) for w in pg["words"]
             if w["text"].strip()]
    start = date.fromisoformat(flyer["validFrom"]) if flyer.get("validFrom") else around
    end = date.fromisoformat(flyer["validTo"]) if flyer.get("validTo") else start
    meta = {"title": flyer["title"] if flyer["title"].lower().startswith("gazetka") else f"Gazetka {flyer['title']}",
            "url": flyer.get("url")}
    out = []
    for i, d in enumerate(D.page_deals(words)):
        dl = D.to_deal(STORE_ID, f"{flyer['id']}-{page_no}-d{i}", d, flyer=meta, page_no=page_no, days=(start, end))
        if dl:
            out.append(dl)
    return out


# --------------------------------------------------------------- pobieranie ----

def feed_flyer(f):
    return {
        "id": f"{STORE_ID}:{f['id']}",
        "storeId": STORE_ID,
        "title": f["title"] if f["title"].lower().startswith("gazetka") else f"Gazetka {f['title']}",
        "url": f["url"],
        "coverUrl": f["cover"],
        "validFrom": f["validFrom"],
        "validTo": f["validTo"],
    }


def fetch(fetcher, today, cache=None, photos=None, log=print):
    """Oferty i gazetki Stokrotki. Zwraca (oferty, gazetki, pamięć podręczna na następny przebieg).

    [photos] – offphoto.PhotoFinder: zdjęcie produktu z Open Food Facts po nazwie (bez niego oferty bez zdjęć)."""
    flyers = [f for f in parse_list(fetcher.get(LIST_URL))
              if not f["validTo"] or f["validTo"] >= today.isoformat()]
    if not flyers:
        raise RuntimeError("brak gazetek na stronie (zmienił się wygląd strony?)")
    offers, new_cache = [], {}
    for f in filter(is_main, flyers):
        cached = (cache or {}).get(f["id"])
        if cached and cached.get("v") == PARSER_VERSION:
            offers += cached["offers"]
            new_cache[f["id"]] = cached
            log(f"stokrotka: gazetka {f['id']} bez zmian – {len(cached['offers'])} ofert z poprzedniego przebiegu")
            continue
        data = fetcher.get_bytes(f["pdf"], accept="application/pdf")
        if not data.startswith(b"%PDF"):
            raise RuntimeError(f"{f['pdf']}: to nie jest PDF")
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "gazetka.pdf")
            with open(path, "wb") as fh:
                fh.write(data)
            pages = ft.pdf_pages(path)
            fo = flyer_offers(pages, f)
        log(f"stokrotka: gazetka {f['id']} ({len(pages)} stron, {len(data) // 1024 // 1024} MB) – {len(fo)} ofert")
        offers += fo
        new_cache[f["id"]] = {"v": PARSER_VERSION, "offers": fo}
    add_photos([o for o in offers if not o["id"].startswith("deal:")], photos)
    return offers, [feed_flyer(f) for f in flyers], new_cache


def add_photos(offers, photos):
    """Zdjęcia z Open Food Facts. To samo zdjęcie dla różnych produktów = niepewne dopasowanie – pomijamy."""
    for o in offers:
        o.pop("imageUrl", None)  # oferty z pamięci podręcznej mogły mieć dawne wycinki z gazetki
    if not photos:
        return
    found = {}
    for o in offers:
        url = photos.find(o["name"])
        if url:
            found[o["id"]] = url
    owners = {}
    for o in offers:
        url = found.get(o["id"])
        if url:
            owners.setdefault(url, set()).add(o["name"].lower())
    for o in offers:
        url = found.get(o["id"])
        if url and len(owners[url]) == 1:
            o["imageUrl"] = url
