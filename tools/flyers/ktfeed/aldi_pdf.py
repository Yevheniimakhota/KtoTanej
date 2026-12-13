"""Aldi – oferty z gazetek w PDF (warstwa tekstu, bez OCR).

Pliki PDF zbiera osobny program do wydania „aldi” w repozytorium Gazetki (gazetki.py je pobiera); oferty
uzupełniają te ze strony aldi.pl (aldi.py). Cenówka Aldi:

    MARKA                      [7,99 /szt. Cena regularna/najniższa cena sprzed pierwszej obniżki]
    Nazwa produktu             [-40% NA CO DRUGI PRODUKT] [-28% PRZY ZAKUPIE 4 SZT.] [-29%]
    opak. 200 g (1 kg = 39,95) [ 4,79 ]  duża cena: złote i grosze to osobne napisy („4” „,79”)
                               [2,82*] cena sprzed obniżki / „Cena za co drugą szt.”
"""
import re

from . import deals as D
from . import kaufland as K
from . import textflyer as X
from .model import promo

STORE_ID = "aldi"
PARSER_VERSION = 3  # 3: alkohol; 2: promocje bez ceny
TEXT = True
SKIP_FLYER = re.compile(r"^(?!.*alkohol).*katalog|non.?food|przemys|ogr[oó]d|odzie|elektro|zabawk", re.I)
TAG_MIN = 24.0
REGULAR_MIN = 20.0  # „Cena regularna” na małych kafelkach bywa mniejsza niż cena promocyjna


def price_tags(segs):
    tags = []
    used = set()
    for s in segs:
        if X.h(s) < REGULAR_MIN or not re.fullmatch(r"\d{1,3}", s["text"].strip()):
            continue
        H = X.h(s)
        for c in segs:
            if id(c) in used or not re.fullmatch(r",\d{2}", c["text"].strip()):
                continue
            if -0.15 * H <= c["x0"] - s["x1"] <= 0.25 * H and abs(c["y0"] - s["y0"]) <= 0.3 * H and X.h(c) < H:
                used.add(id(c))
                box = X.F.union(s, c)
                tags.append(dict(price=round(int(s["text"]) + int(c["text"].strip()[1:]) / 100, 2), box=box, H=H))
                break
    for t in tags:
        b, H = t["box"], t["H"]
        near = lambda s, lo, hi: (b["y1"] + lo * H <= s["y0"] <= b["y1"] + hi * H
                                  and s["x1"] >= b["x0"] - 0.5 * H and s["x0"] <= b["x1"] + 0.8 * H)
        below = " ".join(s["text"] for s in sorted(segs, key=lambda s: s["y0"]) if near(s, -0.45, 0.9))
        # „Cena regularna” stoi tuż przy cenie (obok „/szt.”); niżej to już podpis następnej cenówki
        label = " ".join(s["text"] for s in segs if near(s, -0.45, 0.35))
        t["kind"] = "regular" if re.search(r"cena regularna", label, re.I) else \
            "second" if re.search(r"co drug", below, re.I) else "promo"
        # plakietki nad ceną w jej kolumnie (bez nazwy produktu obok: „PRZY ZAKUPIE” | „Polędwiczki z” | „2 SZT.”)
        above = sorted((s for s in segs if b["y0"] - 2.4 * H <= s["y0"] and s["y1"] <= b["y0"] + 0.3 * H
                        and s["x0"] >= b["x0"] - 0.8 * H and s["x1"] <= b["x1"] + 0.8 * H), key=lambda s: s["y0"])
        t["badges"] = " ".join(s["text"] for s in above)
        old = None
        for s in segs:
            mo = re.fullmatch(r"(\d{1,3},\d{2})\s*\*?", s["text"].strip())
            if mo and X.h(s) < 0.6 * H and b["y1"] - 0.5 * H <= s["y0"] <= b["y1"] + 0.5 * H \
                    and b["x0"] <= s["x0"] <= b["x1"] + 0.8 * H:
                old = K._num(mo[1])
                break
        t["old"] = old
    # cena regularna nad cenówką „na co drugi” / „przy zakupie N”
    for t in tags:
        if t["kind"] == "regular":
            continue
        b = t["box"]
        regs = [r for r in tags if r["kind"] == "regular" and r["box"]["y1"] <= b["y0"] + 2
                and b["y0"] - r["box"]["y1"] <= 3.2 * t["H"]
                and min(r["box"]["x1"], b["x1"]) - max(r["box"]["x0"], b["x0"]) > -0.5 * t["H"]]
        t["regular"] = max(regs, key=lambda r: r["box"]["y1"])["price"] if regs else None
        if t["kind"] == "second" and t["regular"]:
            t["check"] = t["regular"]  # cena za kg w opisie dotyczy ceny regularnej
    return [t for t in tags if t["kind"] != "regular" and t["H"] >= TAG_MIN]


def parse_page(page, page_no, flyer):
    segs = X.page_segs(page)
    tags = price_tags(segs)
    if not tags:
        return []
    blocks = X.blocks_of(segs)
    marks = X.banners(segs, flyer["start"], flyer["end"])
    out = []
    for bi, ti in X.assign(blocks, tags).items():
        b, t = blocks[bi], tags[ti]
        ok, unit = X.check(t.get("check") or t["price"], b["detail"], t["old"])
        d = X.F.gap(b["name_box"], t["box"])
        if ok is False or (ok is None and d > 90):
            continue
        out.append(dict(page=page_no, idx=ti, block=b, tag=t, ok=ok, unit=unit,
                        days=X.days_for(t["box"], marks, (flyer["start"], flyer["end"]))))
    return out


def to_offer(r, flyer, local_id):
    b, t = r["block"], r["tag"]
    name = X.nice_brand_name(b["brand"], b["name"])
    detail, badges = b["detail"], t["badges"]
    f = detail.lower()
    unit = r["unit"]
    if t["kind"] == "second":
        unit = None
    elif unit is None and re.search(r"cena za (1 )?kg", f):
        unit = "kg"
    elif re.search(r"cena za 100 g", f):
        unit = "100g"
    notes = []
    multi = re.search(r"przy\s+zakupie\s+(\d+)", badges, re.I)
    pct = re.search(r"-\s*(\d{1,2})\s*%", badges)
    if t["kind"] == "second":
        reg = t["regular"]
        if not reg or reg <= t["price"]:
            return None
        price = round((reg + t["price"]) / 2 + 1e-9, 2)
        regular = reg
        pr = promo("MULTI_BUY", qty=2)
        notes.append(f"drugi produkt {X._fmt(t['price'])} zł" + (f" (-{pct[1]}%)" if pct else "")
                     + " – cena za 1 szt. przy zakupie 2")
    elif multi and int(multi[1]) > 1:
        price, regular = t["price"], t["regular"] or t["old"]
        pr = promo("MULTI_BUY", qty=int(multi[1]))
        notes.append(f"cena za 1 szt. przy zakupie {multi[1]} szt.")
    else:
        price, regular = t["price"], t["old"] or t["regular"]
        pr = X.discount(price, regular)
    if regular and regular <= price:
        regular = None
    lim = re.search(r"limit:?\s*(\d+(?:,\d+)?)\s*(kg|szt|opak)\w*\.?", detail, re.I)
    if lim:
        notes.append(f"limit {lim[1]} {lim[2].lower()}" + ("" if lim[2].lower() == "kg" else "."))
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
