"""Lidl – oferty z gazetek w PDF (warstwa tekstu, bez OCR).

Pliki PDF zbiera osobny program do wydania „lidl” w repozytorium Gazetki (gazetki.py je pobiera).
Cenówka Lidla:

    [Taniej przy zakupie 4] [Aktywuj kupon i zeskanuj aplikację] [1 + 1 gratis] [Cena poza promocją]
    [-16%] [5,99*]                       procent i cena sprzed obniżki
    [ 4,99 ]  MARKA                      duża cena; obok (albo pod nią) blok z nazwą
              Nazwa produktu
              147 g / 100 g = 3,39        gramatura i cena za 100 g / kg / l – sprawdzamy nią cenę
              * najniższa cena z 30 dni przed obniżką/cena poza promocją: 5,99/opak.
              * cena za 1 szt. przy zakupie 4 szt. lub wielokrotności 4 szt.
              Limit: 3 kg na kupon. Szczegóły promocji dostępne w aplikacji Lidl Plus.

Pasy „Od czwartku, 10.12 do 13.12”, „Tylko w piątek, 11.12” ustalają daty ofert pod nimi.
"""
import re

from . import deals as D
from . import textflyer as X
from . import kaufland as K
from .model import promo

STORE_ID = "lidl"
PARSER_VERSION = 3  # 3: alkohol; 2: promocje bez ceny
TEXT = True
SKIP_FLYER = re.compile(r"^(?!.*alkohol).*katalog|non.?food|przemys|ogr[oó]d|odzie|elektro|zabawk", re.I)
TAG = re.compile(r"(\d{1,3},\d{2})\s*\*?")
TAG_MIN = 25.0     # wysokość dużej ceny (pt); cena sprzed obniżki ma ok. 17 pt


def price_tags(segs):
    tags = []
    for s in segs:
        m = TAG.fullmatch(s["text"].strip())
        if m and X.h(s) >= TAG_MIN:
            tags.append(dict(price=K._num(m[1]), box=dict(x0=s["x0"], y0=s["y0"], x1=s["x1"], y1=s["y1"]), seg=s))
    for t in tags:
        b, H = t["box"], t["box"]["y1"] - t["box"]["y0"]
        above = [s for s in segs if s is not t["seg"] and s["y1"] <= b["y0"] + 0.35 * H and s["y0"] >= b["y0"] - 2.8 * H
                 and s["x1"] >= b["x0"] - 10 and s["x0"] <= b["x1"] + 0.8 * H and X.h(s) >= 10]
        above.sort(key=lambda s: (s["y0"], s["x0"]))
        text = " ".join(s["text"] for s in above)
        t["badges"] = text
        old = None
        for s in segs:
            mo = re.fullmatch(r"(\d{1,3},\d{2})\s*\*?", s["text"].strip())
            if not mo or s is t["seg"] or not 8.5 <= X.h(s) <= 22:
                continue
            cy = (s["y0"] + s["y1"]) / 2
            if b["x1"] - 0.3 * H <= s["x0"] <= b["x1"] + 1.6 * H and b["y0"] - 0.7 * H <= cy <= b["y1"] - 0.3 * H:
                old = K._num(mo[1])
                break
        t["old"] = old
    return tags


def parse_page(page, page_no, flyer):
    segs = X.page_segs(page)
    tags = price_tags(segs)
    if not tags:
        return []
    blocks = X.blocks_of(segs)
    marks = X.banners(segs, flyer["start"], flyer["end"])
    pairs = X.assign(blocks, tags)
    out = []
    for bi, ti in pairs.items():
        b, t = blocks[bi], tags[ti]
        ok, unit = X.check(t["price"], b["detail"], t["old"])
        d = X.F.gap(b["name_box"], t["box"])
        if ok is False or (ok is None and d > 130):
            continue
        out.append(dict(page=page_no, idx=ti, block=b, tag=t, ok=ok, unit=unit,
                        days=X.days_for(t["box"], marks, (flyer["start"], flyer["end"]))))
    return out


def to_offer(r, flyer, local_id):
    b, t = r["block"], r["tag"]
    if re.search(r"dostępne na str\.?\s*\d", b["detail"]):
        return None  # zapowiedź z okładki – pełna oferta jest na stronie, którą podaje
    name = X.nice_brand_name(b["brand"], b["name"])
    detail, badges = b["detail"], t["badges"]
    price = t["price"]
    f = detail.lower()
    regular, reg_unit = X.regular_price(detail)
    unit = r["unit"]
    if reg_unit == "100g" or re.search(r"cena za 100 g", f):
        unit = "100g"
    elif unit is None and (re.search(r"cena za (1 )?kg", f) or K.by_weight(X.current_part(detail)) == "kg"
                           or re.search(r"luzem", b["name"] + " " + f) and re.search(r"(?<![\d,])1 kg", f)):
        unit = "kg"
    if regular is None:
        regular = t["old"]
    notes = []
    loyalty = bool(re.search(r"aktywuj kupon|lidl plus|na kupon", badges + " " + detail, re.I))
    gratis = re.search(r"(\d+)\s*\+\s*(\d+)\s*gratis", badges, re.I)
    multi = re.search(r"cena za 1 (?:szt|opak)\w*\.? przy zakupie (\d+)", detail, re.I) or \
        re.search(r"przy zakupie (\d+)", badges, re.I)
    if gratis:
        q, fr = int(gratis[1]), int(gratis[2])
        pr = promo("BUY_GET", qty=q, free=fr, loyalty=loyalty)
        notes.append(f"{q}+{fr} gratis")
        regular = None
    elif multi and int(multi[1]) > 1:
        n = int(multi[1])
        pr = promo("MULTI_BUY", qty=n, loyalty=loyalty)
        notes.append(f"cena za 1 szt. przy zakupie {n} szt. lub wielokrotności")
    else:
        pr = X.discount(price, regular, loyalty)
    if regular and regular <= price:
        regular = None
    if loyalty:
        notes.append("z kuponem w aplikacji Lidl Plus")
    lim = re.search(r"limit:?\s*(\d+(?:,\d+)?)\s*(kg|szt|opak)\w*\.?", detail, re.I)
    if lim:
        notes.append(f"limit {lim[1]} {lim[2].lower()}" + ("" if lim[2].lower() == "kg" else "."))
    if re.search(r"nowa cena\s*regularna", badges + " " + detail, re.I):
        notes.append("nowa niższa cena regularna")
    return X.build_offer(STORE_ID, flyer, local_id, name, price, detail, r["days"], regular=regular, unit=unit,
                         pr=pr, notes=notes, page=r["page"])


flyer_dates = X.flyer_dates


def flyer_offers_text(pages, flyer):
    out = []
    deals = []
    for no, page in enumerate(pages, 1):
        for r in parse_page(page, no, flyer):
            o = to_offer(r, flyer, f"{flyer['id']}-{no}-{r['idx']}")
            if o:
                out.append(o)
        marks = X.banners(X.page_segs(page), flyer["start"], flyer["end"])
        deals += D.text_page(page, no, flyer, STORE_ID,
                             lambda box, marks=marks: X.days_for(box, marks, (flyer["start"], flyer["end"])))
    return X.dedupe(out) + D.dedupe(deals)


def flyer_offers_pdf(pdf, flyer):
    return flyer_offers_text(K.pdf_text_pages(pdf), flyer)
