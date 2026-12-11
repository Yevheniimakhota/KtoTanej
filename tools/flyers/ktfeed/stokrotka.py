"""Stokrotka – oferty z gazetki w PDF (stokrotka.pl/oferta/gazetki-promocyjne/).

Strona z listą gazetek podaje okres ważności, okładkę i link „Pobierz” do pliku PDF. Gazetka z drukarni
ma warstwę tekstową, więc nazwy, ceny i warunki czytamy z położenia słów (flyertext), a zdjęcie produktu
wycinamy z tej samej strony PDF (pdftoppm). Ta sama gazetka nie jest pobierana drugi raz – oferty
i wycinki bierzemy z poprzedniego przebiegu (pamięć podręczna po numerze gazetki).

Daty w gazetce: nagłówek strony „Od czwartku do niedzieli • 10-13.12”, pas w środku strony
„Tylko w sobotę • 12.12” (dotyczy produktów pod nim) i plakietka „TYLKO W DNIACH 11-12.12” przy produkcie.
"""
import html
import os
import re
import shutil
import subprocess
import tempfile
from datetime import date

from . import flyertext as ft
from .model import category_for, offer, promo

STORE_ID = "stokrotka"
BASE = "https://stokrotka.pl"
LIST_URL = BASE + "/oferta/gazetki-promocyjne/"
# zmiana sposobu odczytu = ponowne przetworzenie gazetek z pamięci podręcznej
PARSER_VERSION = 1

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


# ---------------------------------------------------------- wycinki zdjęć ----

def _overlap(a0, a1, b0, b1):
    return min(a1, b1) - max(a0, b0)


def crop_cells(offers, width, height, obstacles=()):
    """Prostokąt wokół każdej oferty (nazwa + cenówka) rozszerzony do połowy drogi do sąsiadów.

    Na stronach z siatką to cały kafelek produktu: zdjęcie, nazwa i cena. Najpierw poszerzamy w bok
    (sąsiedzi w tym samym rzędzie), potem w górę i w dół (sąsiedzi w tej samej kolumnie i pasy z datami)."""
    anchors = [_anchor(o) for o in offers]
    if not anchors:
        return []
    m = 14
    content = dict(x0=max(0.0, min(a["x0"] for a in anchors) - m), x1=min(width, max(a["x1"] for a in anchors) + m),
                   y0=max(0.0, min(a["y0"] for a in anchors) - m), y1=min(height, max(a["y1"] for a in anchors) + m))
    out = []
    for i, a in enumerate(anchors):
        others = [b for j, b in enumerate(anchors) if j != i]
        ah = a["y1"] - a["y0"]
        row = [b for b in others if _overlap(a["y0"], a["y1"], b["y0"], b["y1"]) >= 0.5 * min(ah, b["y1"] - b["y0"])]
        x0 = max([(b["x1"] + a["x0"]) / 2 for b in row if b["x1"] <= a["x0"] + 10] + [content["x0"]])
        x1 = min([(b["x0"] + a["x1"]) / 2 for b in row if b["x0"] >= a["x1"] - 10] + [content["x1"]])
        w = x1 - x0
        col = [b for b in others if _overlap(x0, x1, b["x0"], b["x1"]) >= 0.3 * min(w, b["x1"] - b["x0"])]
        walls = [b for b in obstacles if _overlap(x0, x1, b["x0"], b["x1"]) > 0]
        y0 = max([(b["y1"] + a["y0"]) / 2 for b in col if b["y1"] <= a["y0"] + 10]
                 + [b["y1"] for b in walls if b["y1"] <= a["y0"] + 6] + [content["y0"]])
        y1 = min([(b["y0"] + a["y1"]) / 2 for b in col if b["y0"] >= a["y1"] - 10]
                 + [b["y0"] for b in walls if b["y0"] >= a["y1"] - 6] + [content["y1"]])
        cell = _narrow(dict(x0=min(x0, a["x0"]), x1=max(x1, a["x1"]), y0=min(y0, a["y0"]), y1=max(y1, a["y1"])), a)
        out.append(cell if _good_cell(cell, i, offers) else None)
    return out


def _narrow(cell, a):
    """Długi pas (cały rząd strony na jeden produkt) zawężamy do okolicy nazwy i cenówki."""
    w, h = cell["x1"] - cell["x0"], cell["y1"] - cell["y0"]
    if w > 2 * h:
        k0, k1, size, c = "x0", "x1", max(a["x1"] - a["x0"] + 20, 1.5 * h), (a["x0"] + a["x1"]) / 2
    elif h > 2 * w:
        k0, k1, size, c = "y0", "y1", max(a["y1"] - a["y0"] + 20, 1.5 * w), (a["y0"] + a["y1"]) / 2
    else:
        return cell
    if size >= cell[k1] - cell[k0]:
        return cell
    lo = min(max(cell[k0], c - size / 2), cell[k1] - size)
    return {**cell, k0: lo, k1: lo + size}


def _good_cell(cell, i, offers):
    """Odrzuca wycinki, które nie pokażą jednego produktu: wąski pasek, okruch albo kolaż z kilku produktów."""
    w, h = cell["x1"] - cell["x0"], cell["y1"] - cell["y0"]
    if min(w, h) < 70 or max(w, h) > 2.0 * min(w, h):
        return False
    for j, o in enumerate(offers):
        b = o.get("nbox")
        if j != i and b and ft.inside(b, cell):
            return False  # w kadrze jest nazwa innego produktu
    return True


def render_crop(pdf_path, page_no, box, out_path, long_side=400):
    """Wycinek strony PDF do pliku JPEG (dłuższy bok ok. [long_side] px)."""
    w, h = box["x1"] - box["x0"], box["y1"] - box["y0"]
    dpi = max(60, min(220, round(long_side * 72 / max(w, h, 1))))
    k = dpi / 72
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    prefix = out_path[:-4] if out_path.endswith(".jpg") else out_path
    subprocess.run(["pdftoppm", "-f", str(page_no), "-l", str(page_no), "-r", str(dpi),
                    "-x", str(int(box["x0"] * k)), "-y", str(int(box["y0"] * k)),
                    "-W", str(max(1, int(w * k))), "-H", str(max(1, int(h * k))),
                    "-jpeg", "-jpegopt", "quality=72,optimize=y", "-singlefile", pdf_path, prefix],
                   check=True, capture_output=True, timeout=60)
    return prefix + ".jpg"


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
    if price is None or not o["name"] or o["alcohol"]:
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
        note=" · ".join(notes),
    )


def flyer_offers(pages, flyer, crop=None):
    """Oferty z całej gazetki. [crop](page_no, box, local_id) → adres zdjęcia albo None."""
    around = date.fromisoformat(flyer["validFrom"]) if flyer.get("validFrom") else date.today()
    out = []
    seen = set()
    for page_no, pg in enumerate(pages, 1):
        lines = ft.words_to_lines(pg["words"])
        found = ft.extract(lines)
        banners, badges = date_marks(lines, pg["width"], pg["height"], around)
        cells = crop_cells(found, pg["width"], pg["height"], [b["box"] for b in banners])
        for idx, (o, cell) in enumerate(zip(found, cells)):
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
            if crop and cell:
                image = crop(page_no, cell, local_id)
                if image:
                    res["imageUrl"] = image
            out.append(res)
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


def fetch(fetcher, today, cache=None, img_prev=None, img_out=None, img_base=None, log=print):
    """Oferty i gazetki Stokrotki. Zwraca (oferty, gazetki, pamięć podręczna na następny przebieg).

    Wycinki zdjęć: [img_out]/stokrotka/<gazetka>/<oferta>.jpg, adres [img_base] + ta sama ścieżka;
    z poprzedniego przebiegu przenosimy je z [img_prev]. Bez [img_out] – oferty bez zdjęć."""
    flyers = [f for f in parse_list(fetcher.get(LIST_URL))
              if not f["validTo"] or f["validTo"] >= today.isoformat()]
    if not flyers:
        raise RuntimeError("brak gazetek na stronie (zmienił się wygląd strony?)")
    offers, new_cache = [], {}
    for f in filter(is_main, flyers):
        rel = f"{STORE_ID}/{f['id']}"
        cached = (cache or {}).get(f["id"])
        if (cached and cached.get("v") == PARSER_VERSION
                and (not img_out or _copy_images(cached.get("images") or [], img_prev, img_out))):
            offers += cached["offers"]
            new_cache[f["id"]] = cached
            log(f"stokrotka: gazetka {f['id']} bez zmian – {len(cached['offers'])} ofert z poprzedniego przebiegu")
            continue
        data = fetcher.get_bytes(f["pdf"], accept="application/pdf")
        if not data.startswith(b"%PDF"):
            raise RuntimeError(f"{f['pdf']}: to nie jest PDF")
        images = []
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "gazetka.pdf")
            with open(path, "wb") as fh:
                fh.write(data)
            pages = ft.pdf_pages(path)

            def crop(page_no, box, local_id):
                if not img_out:
                    return None
                name = f"{rel}/{local_id.split('-', 1)[1]}.jpg"
                try:
                    render_crop(path, page_no, box, os.path.join(img_out, name))
                except (subprocess.SubprocessError, OSError) as e:
                    log(f"stokrotka: wycinek {name}: {e}")
                    return None
                images.append(name)
                return (img_base or "") + name

            fo = flyer_offers(pages, f, crop)
        log(f"stokrotka: gazetka {f['id']} ({len(pages)} stron, {len(data) // 1024 // 1024} MB) – {len(fo)} ofert")
        offers += fo
        new_cache[f["id"]] = {"v": PARSER_VERSION, "offers": fo, "images": images}
    return offers, [feed_flyer(f) for f in flyers], new_cache


def _copy_images(names, src, dst):
    """Przenosi wycinki z poprzedniego przebiegu; False, gdy któregoś brakuje (trzeba wyciąć od nowa)."""
    if not src:
        return False
    for n in names:
        if not os.path.isfile(os.path.join(src, n)):
            return False
    for n in names:
        target = os.path.join(dst, n)
        os.makedirs(os.path.dirname(target), exist_ok=True)
        shutil.copyfile(os.path.join(src, n), target)
    return True
