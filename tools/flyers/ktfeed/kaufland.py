"""Kaufland: ceny i warunki z gazetek PDF (wydanie „kaufland” w repozytorium Gazetki).

Gazetki Kauflandu mają warstwę tekstu (obrazek strony + tekst ze składu), więc nie potrzeba OCR:
pdftotext -bbox-layout podaje każde słowo z położeniem i wysokością. Skład jest bardzo regularny:

* nazwa – marka WERSALIKAMI i nazwa jednym krojem (11,4 pt w „Gazetce tygodnia”), pod nią drobniej opis:
  „różne rodzaje”, „200 g opakowanie”, „(=100 g 2,25)”;
* cenówka obok: duże złote i małe grosze („4” „49”), nad nią „25% TANIEJ!”, „-16%”, „SUPERCENA”,
  „TYLKO Z KARTĄ”, „DRUGI PRODUKT”, przy niej „cena przed obniżką 5,99”, „przy zakupie 2 opak.”, „/kg”,
  „Cena regularna … za 1 opak. 5,49”, „Cena do 5 kg”; schodki „KUP 1 / KUP 3 / KUP 5 i WIĘCEJ”;
* kupony w aplikacji: „1 za 9,99 zł” + „Cena standardowa art. 14,99 zł”.

Nazwy łączymy z cenówkami przydziałem o najmniejszym koszcie (odległość); para jest pewna, gdy cena
przeliczona na kg/l zgadza się z ceną jednostkową z opisu. Para, której cena jednostkowa przeczy, odpada.
Strony bez warstwy tekstu (same obrazki) nic nie dają – takie gazetki pomijamy.
"""
import html
import re
import subprocess
from collections import Counter
from datetime import date, timedelta

from . import deals as D
from . import flyertext as F
from . import tiles as T
from .model import category_for, offer, promo
from .stokrotka import nice_name

STORE_ID = "kaufland"
PARSER_VERSION = 5  # 5: cena bez karty (nonLoyaltyPrice); 4: alkohol; 2: nowe kategorie (model.py), 3: promocje bez ceny
TEXT = True  # czytamy warstwę tekstu PDF, nie obrazek
SKIP_FLYER = re.compile(r"przemys|zabawk|non.?food|ogr[oó]d|dom\b|odzie|elektro", re.I)

TAG_WORDS = re.compile(
    r"^(drugi|produkt|taniej|tańsz|tansz|najtańsz|supercena|tylko|kup\b|gratis|zapłać|mniej|przy zakupie|"
    r"i więcej|z kartą|xtra|hit\b|cena|najniższa|obniżk|limit|kupon|aktywuj|w aplikacji|ważny|uwaga|"
    r"w przypadku|zdjęcia|stoisko|z obsługą|produkt polski|nowość|mieszaj|artykuł)", re.I)
VARIOUS = re.compile(r"^(różne rodzaje|różne smaki|różne warianty|różne kolory|mix)\b", re.I)
UNIT_PRICE = re.compile(r"=\s*(1\s*kg|1\s*l|100\s*g|100\s*ml|1\s*szt\.?)\s*(\d+,\d{2})(?:\s*[-–/]\s*(\d+,\d{2}))?", re.I)
DAYS = r"(?:poniedział\w*|wtor\w*|środ\w*|czwart\w*|piąt\w*|sobot\w*|niedziel\w*)"
_PAGE = re.compile(r'<page width="([\d.]+)" height="([\d.]+)">(.*?)</page>', re.S)
_LINE = re.compile(r"<line [^>]*>(.*?)</line>", re.S)
_WORD = re.compile(r'<word xMin="([\d.]+)" yMin="([\d.]+)" xMax="([\d.]+)" yMax="([\d.]+)">([^<]*)</word>')


# --------------------------------------------------------------- tekst PDF ----

def _box(x0, y0, x1, y1, text=""):
    return {"x0": x0, "y0": y0, "x1": x1, "y1": y1, "text": text}


def _h(b):
    return b["y1"] - b["y0"]


def segments(line_words):
    """Wiersz pdftotext → kawałki jednej wysokości („4” „49” to dwa kawałki: złote i grosze)."""
    out = []
    for w in line_words:
        h = w["y1"] - w["y0"]
        cur = out[-1] if out else None
        if cur and abs(h - cur["_h"]) <= 0.12 * cur["_h"] and w["x0"] - cur["x1"] <= 0.6 * cur["_h"]:
            cur["text"] += " " + w["text"]
            cur["x1"], cur["y0"], cur["y1"] = max(cur["x1"], w["x1"]), min(cur["y0"], w["y0"]), max(cur["y1"], w["y1"])
        else:
            out.append(dict(w, _h=h))
    for s in out:
        del s["_h"]
    return out


def parse_bbox(text):
    """Wynik pdftotext -bbox-layout → [{width, height, lines: [[słowa wiersza]]}]."""
    pages = []
    for pm in _PAGE.finditer(text):
        lines = []
        for lm in _LINE.finditer(pm.group(3)):
            ws = [_box(float(a), float(b), float(c), float(d), html.unescape(t)) for a, b, c, d, t in _WORD.findall(lm.group(1))]
            if ws:
                lines.append(ws)
        pages.append({"width": float(pm.group(1)), "height": float(pm.group(2)), "lines": lines})
    return pages


def pdf_text_pages(pdf, timeout=300):
    r = subprocess.run(["pdftotext", "-bbox-layout", pdf, "-"], capture_output=True, text=True, timeout=timeout)
    if r.returncode != 0:
        raise RuntimeError(f"pdftotext: {r.stderr.strip()[:200]}")
    return parse_bbox(r.stdout)


def text_sizes(pages):
    """Wysokość wiersza nazwy i opisu. Nazwa to wiersz, pod którym – wyrównany – stoi mniejszy opis
    („Karp świeży” / „patroszony”); wybieramy wysokość, przy której takich par jest najwięcej."""
    rows_ = []
    for pg in pages:
        segs = [s for ws in pg["lines"] for s in segments(ws) if len(T.letters(s["text"])) >= 2 and 7 <= _h(s) <= 16]
        rows_.append(segs)
    count = Counter(round(_h(s), 1) for segs in rows_ for s in segs)
    best = None
    for cand, _n in count.most_common(6):
        pairs, below = 0, Counter()
        for segs in rows_:
            for a in segs:
                if abs(_h(a) - cand) > 0.04 * cand:
                    continue
                for d in segs:
                    if (0.7 * cand <= _h(d) < 0.93 * cand and abs(d["x0"] - a["x0"]) <= 0.25 * cand
                            and -0.25 * cand <= d["y0"] - a["y1"] <= 0.7 * cand):
                        pairs += 1
                        below[round(_h(d), 1)] += 1
                        break
        if pairs and (best is None or pairs > best[0]):
            best = (pairs, cand, below.most_common(1)[0][0])
    if best is None:
        return None, None
    return best[1], best[2]


# ------------------------------------------------------------------- nazwy ----

def _is_name(s, name_h):
    t = s["text"].strip()
    return (abs(_h(s) - name_h) <= 0.04 * name_h and len(T.letters(t)) >= 2 and not TAG_WORDS.search(t)
            and not re.search(r"\d+,\d{2}\s*zł", t))


def _is_detail(s, name_h, detail_h):
    t = s["text"].strip()
    if not (0.66 * name_h <= _h(s) <= detail_h + 0.04 * name_h):
        return False
    return t.startswith("(") or not TAG_WORDS.search(t)


def _upper(t):
    ls = T.letters(t)
    return bool(ls) and sum(c.isupper() for c in ls) / len(ls) >= 0.8


def _join(parts):
    out = ""
    for t in parts:
        t = t.strip()
        if not out:
            out = t
        elif out.endswith("-") and not out.endswith(" -"):
            out = out[:-1] + t if t[:1].islower() else out + t
        else:
            out += " " + t
    return out


def make_name(lines, detail=""):
    """„MLEKOVITA” / „Masło Polskie” / „ekstra 82% tł.” → „Masło Polskie ekstra 82% tł. Mlekovita”.
    Krótki dopisek z opisu („patroszony”, „bez kości,”) dochodzi do nazwy – odróżnia warianty."""
    joined = _join([l["text"] for l in lines])
    words = joined.split()
    k = 0
    while k < len(words) and (_upper(words[k]) or not T.letters(words[k])):
        k += 1
    if 0 < k < len(words) and T.letters(" ".join(words[:k])):
        name = f"{' '.join(words[k:])} {re.sub(r'^DR\.', 'Dr.', nice_name(' '.join(words[:k])))}"
    else:
        name = nice_name(joined) if _upper(joined) else joined
    extra = re.match(r"([^\d(]{3,34}?)(?:,|\s+\d|$)", detail.strip())
    if extra and not VARIOUS.search(extra[1]) and not re.match(r"(luzem|sztuka|opak)", extra[1], re.I):
        name = f"{name} {extra[1].strip()}"
    return name


def name_blocks(segs, name_h, detail_h):
    """Bloki nazw: wiersze nazwy jeden pod drugim (wyrównane do lewej albo prawej), pod nimi opis."""
    order = sorted(range(len(segs)), key=lambda i: (segs[i]["y0"], segs[i]["x0"]))
    used, blocks = set(), []

    def aligned(a, b):
        return abs(a["x0"] - b["x0"]) <= 0.25 * name_h or abs(a["x1"] - b["x1"]) <= 0.25 * name_h

    for i in order:
        s = segs[i]
        if i in used or not _is_name(s, name_h):
            continue
        blk = [i]
        while True:
            last = segs[blk[-1]]
            nxt = next((j for j in order if j not in used and j not in blk and _is_name(segs[j], name_h)
                        and 0.5 * name_h <= segs[j]["y0"] - last["y0"] <= 1.5 * name_h and aligned(segs[j], segs[blk[0]])),
                       None)
            if nxt is None:
                break
            blk.append(nxt)
        details = []
        last = segs[blk[-1]]
        while True:
            nxt = next((j for j in order if j not in used and j not in blk and j not in details
                        and _is_detail(segs[j], name_h, detail_h)
                        and segs[j]["y0"] >= last["y0"] + 0.5 * _h(last) and segs[j]["y0"] - last["y1"] <= 0.7 * name_h
                        and aligned(segs[j], segs[blk[0]])), None)
            if nxt is None:
                break
            details.append(nxt)
            last = segs[nxt]
        detail = " ".join(segs[j]["text"] for j in details)
        if not details or not re.search(r"\d|luzem|sztuk|szt\.|opak", detail, re.I):
            continue  # napis bez gramatury pod spodem to nie nazwa produktu (hasło, plakietka)
        used.update(blk + details)
        blocks.append(dict(name=make_name([segs[k] for k in blk], detail), detail=detail,
                           box=F.union(*(segs[k] for k in blk + details)), parts=set(blk + details)))
    return blocks, used


# ---------------------------------------------------------------- cenówki ----

def _num(s):
    return float(s.replace(" ", "").replace(",", "."))


def price_tags(segs, name_h, used):
    """Duże ceny: złote + grosze wyrównane do góry („4” „49”); kupony „1 za 9,99 zł”."""
    tags, taken = [], set()
    for i, s in enumerate(segs):
        if i in used or i in taken:
            continue
        H = _h(s)
        if re.fullmatch(r"\d{1,3}", s["text"].strip()) and H >= 2.4 * name_h:
            if any(re.match(r"%", o["text"].strip()) and -0.1 * H <= o["x0"] - s["x1"] <= 0.5 * H
                   and o["y0"] < s["y1"] and o["y1"] > s["y0"] for o in segs):
                continue  # „47 %” – procent obniżki
            best = None
            for j, c in enumerate(segs):
                if j == i or j in taken or j in used:
                    continue
                m = re.fullmatch(r"(\d{2})\s*\**", c["text"].strip())
                if (m and 0.35 * H <= _h(c) <= 0.75 * H and -0.08 * H <= c["x0"] - s["x1"] <= 0.45 * H
                        and -0.15 * H <= c["y0"] - s["y0"] <= 0.4 * H):
                    if best is None or c["x0"] < segs[best]["x0"]:
                        best = j
            if best is None:
                continue
            taken.update((i, best))
            tags.append(dict(kind="price", price=int(s["text"]) + int(segs[best]["text"].strip()[:2]) / 100,
                             box=F.union(s, segs[best]), H=H, parts={i, best}))
    return tags, taken


def coupon_tags(lines, name_h):
    """„1 za 9,99 zł” (kupon w aplikacji) – cały wiersz, bo słowa mają różne wysokości."""
    out = []
    for ws in lines:
        text = " ".join(w["text"] for w in ws)
        m = re.fullmatch(r"1\s*za\s*(\d{1,3},\d{2})\s*zł", text.strip())
        if m and max(_h(w) for w in ws) >= 1.8 * name_h:
            b = F.union(*ws)
            out.append(dict(kind="coupon", price=_num(m[1]), box=b, H=_h(b), parts=set()))
    return out


def tag_context(tags, segs, skip):
    """Każdy pozostały napis trafia do najbliższej cenówki (jeśli leży w jej otoczeniu)."""
    for tg in tags:
        tg["ctx"] = []
    if not tags:
        return
    for i, s in enumerate(segs):
        if i in skip:
            continue
        best, bd = None, None
        for tg in tags:
            b, H = tg["box"], tg["H"]
            cx = (s["x0"] + s["x1"]) / 2
            if not (b["x0"] - 1.4 * H <= cx <= b["x1"] + 1.3 * H and s["y1"] >= b["y0"] - 2.4 * H
                    and s["y0"] <= b["y1"] + 1.3 * H):
                continue
            d = F.gap(s, b)
            if best is None or d < bd:
                best, bd = tg, d
        if best is not None:
            best["ctx"].append(s)
    for tg in tags:
        tg["ctx"] = rows(tg["ctx"])


def rows(segs):
    """Kolejność czytania: wiersze (po środku w pionie), w wierszu od lewej („KUP” „4” „-PAK”)."""
    out, cur, span = [], [], None
    for s in sorted(segs, key=lambda s: (s["y0"] + s["y1"]) / 2):
        c = (s["y0"] + s["y1"]) / 2
        if cur and span[0] <= c <= span[1]:
            cur.append(s)
            span = (min(span[0], s["y0"]), max(span[1], s["y1"]))
            continue
        out += sorted(cur, key=lambda s: s["x0"])
        cur, span = [s], (s["y0"], s["y1"])
    return out + sorted(cur, key=lambda s: s["x0"])


def read_tag(tg):
    """Warunki z napisów przy cenówce."""
    ctx = tg["ctx"]
    b = tg["box"]
    every = " ".join(s["text"] for s in ctx).lower()
    c = dict(pct=None, olds=[], unit=None, multi=None, tier=None, second=False, loyalty=False, limit=None,
             pack=None, pack_each=False, gratis=None, coupon=tg["kind"] == "coupon", old_phrase=None)
    H = tg["H"]
    # napisy pod ceną to tylko drobny druk; duże cyfry i hasła niżej należą do sąsiedniej plakietki
    # („DRUGI TAŃSZY PRODUKT 50%” przy „WSZYSTKIE KASZE”)
    top = [s for s in ctx if s["y0"] < b["y1"] - 0.3 * H]
    low = " ".join(s["text"] for s in top).lower()
    c["pcts"] = percents(top)
    c["pct"] = c["pcts"][0] if len(c["pcts"]) == 1 else None
    for s in ctx:
        t = s["text"].strip()
        if s["y0"] > b["y1"] - 0.1 * H and _h(s) > 0.45 * H:
            continue
        m = re.fullmatch(r"(\d{1,3},\d{2})\s*\**", t)
        if m and _h(s) < 0.75 * tg["H"]:
            c["olds"].append((_num(m[1]), s))
        m = re.fullmatch(r"/\s?(kg|100\s?g|opak|szt|pusz|but|l|para|zest)\.?", t, re.I)
        if m:
            c["unit"] = {"kg": "kg", "l": "l"}.get(m[1].lower(), "100g" if m[1].startswith("100") else "szt")
    m = re.search(r"przy\s+zakupie\s+(\d+)\s*[-–]\s*\d+", low) or re.search(r"przy\s+zakupie\s+(\d+)\s+\S+\s+i\s+więcej", low)
    if m:
        c["tier"] = int(m[1])
    else:
        m = re.search(r"przy\s+zakupie\s+(\d+)", low)
        if m and int(m[1]) > 1:
            c["multi"] = int(m[1])
    c["second"] = bool(re.search(r"drugi\s+(tańszy\s+)?produkt", low))
    # „TYLKO Z KARTĄ” stoi nad ceną; pod ceną bywa osobny kupon XTRA („0,01 zł”) – to nie warunek tej ceny
    c["loyalty"] = bool(re.search(r"z\s+kartą|xtra", low)) or c["coupon"]
    near = " ".join(s["text"] for s in ctx if s["y0"] <= b["y1"] + 0.5 * tg["H"]).lower()
    m = re.search(r"limit\s+(\d+)\s*(opak|szt|kg)\.?", near)
    if m:  # limit pod cenówką; niżej zwykle dotyczy sąsiedniej oferty „gratis”
        c["limit"] = f"limit {m[1]} {m[2]}" + ("." if m[2] != "kg" else "") + (" dziennie" if "dzienn" in near else "")
    m = re.search(r"(?:cena\s+)?do\s+(\d+)\s*(kg|opak\.?|szt\.?)", every)
    if m and not re.search(r"\d\s*[-–]\s*$", every[:m.start()]):
        c["limit"] = f"cena do {m[1]} {m[2]}"
    m = re.search(r"kup\s+(\d+)\s*-?\s*pak", every)
    if m:
        c["pack"] = int(m[1])
    c["pack_each"] = bool(re.search(r"\b1\s+(puszk|butel|szt|opak)\w*\.?\s+w\s+\d", every))
    m = re.search(r"(\d)\s*\+\s*(\d)\s*gratis", low)
    if m:
        c["gratis"] = (int(m[1]), int(m[2]))
    for phrase in ("cena regularna", "najniższa cena", "cena przed", "cena bez karty", "cena standardowa"):
        if phrase in every:
            c["old_phrase"] = phrase
            break
    m = re.search(r"cena\s+standardowa\s+art\.\s*(\d+,\d{2})", every)
    if m:
        c["olds"].append((_num(m[1]), None))
    return c


def percents(segs):
    """Procenty obniżki przy cenówce. Plakietka bywa złożona z pojedynczych znaków i z dwóch warstw
    różnej wielkości („-” „3” „8” „%” i pod spodem drobniej), więc zbieramy wszystkie kandydatury."""
    out = []
    for s in segs:
        t = s["text"].strip()
        m = re.fullmatch(r"(?:\d\s)?[-–]?\s?(\d{1,2})\s?%", t)
        if m:
            out.append(int(m[1]))
            continue
        m = re.fullmatch(r"(?:\d+\s)?(\d{1,2})", t)
        if m and any(o["text"].strip().startswith("%") and -0.1 * _h(s) <= o["x0"] - s["x1"] <= 0.6 * _h(s)
                     and o["y0"] < s["y1"] and o["y1"] > s["y0"] for o in segs):
            out.append(int(m[1]))
    singles = sorted((s for s in segs if re.fullmatch(r"\d", s["text"].strip())), key=lambda s: s["x0"])
    for a in singles:
        for b in singles:
            if (a is not b and abs(_h(a) - _h(b)) <= 0.05 * _h(a) and 0 <= b["x0"] - a["x1"] <= 0.4 * _h(a)
                    and abs(a["y0"] - b["y0"]) <= 0.2 * _h(a)):
                out.append(int(a["text"] + b["text"]))
    return [p for i, p in enumerate(out) if 0 < p < 100 and p not in out[:i]]


def tier_groups(tags):
    """Schodki „KUP 1 / KUP 3 / KUP 5 i WIĘCEJ” – cenówki w jednym rzędzie, każda z „PRZY ZAKUPIE N–M”."""
    tiers = [t for t in tags if t["kind"] == "price" and t["c"]["tier"] is not None]
    groups, done = [], set()
    for t in sorted(tiers, key=lambda t: t["box"]["x0"]):
        if id(t) in done:
            continue
        g = [t]
        for o in sorted(tiers, key=lambda t: t["box"]["x0"]):
            if id(o) in done or o is t or any(o is x for x in g):
                continue
            last = g[-1]
            if (abs(o["box"]["y0"] - last["box"]["y0"]) <= 0.15 * last["H"] and abs(o["H"] - last["H"]) <= 0.1 * last["H"]
                    and 0 <= o["box"]["x0"] - last["box"]["x1"] <= 1.6 * last["H"]):
                g.append(o)
        done.update(id(x) for x in g)
        groups.append(g)
    rest = [t for t in tags if t["kind"] != "price" or t["c"]["tier"] is None]
    units = [[t] for t in rest] + groups
    out = []
    for g in units:
        g.sort(key=lambda t: t["c"]["tier"] or 0)
        head = dict(g[0])
        head["box"] = F.union(*(t["box"] for t in g))
        if len(g) > 1:  # „Cena regularna … 4,19” stoi raz, pod ostatnim schodkiem
            head["c"] = dict(g[0]["c"], olds=[o for t in g for o in t["c"]["olds"]],
                             loyalty=any(t["c"]["loyalty"] for t in g))
        head["tiers"] = [(t["c"]["tier"], t["price"]) for t in g] if len(g) > 1 or g[0]["c"]["tier"] else []
        out.append(head)
    return out


# ------------------------------------------------------------------- pary ----

def pack_kg(detail):
    """Waga/objętość jednego opakowania w kg/l z opisu; kilka gramatur („350/330 g”, „42–40 g”) – lista."""
    d = re.sub(r"\(.*?\)", " ", detail)
    m = re.search(r"(\d+)\s*x\s*(\d+(?:,\d+)?(?:\s*/\s*\d+(?:,\d+)?)*)\s*(g|ml|kg|l)\b", d)
    if m:  # „6 x 0,5 l” – cena bywa za całość albo za sztukę
        n, k = int(m[1]), (1000 if m[3] in ("g", "ml") else 1)
        vals = [_num(v) / k for v in re.findall(r"\d+(?:,\d+)?", m[2])]
        return [n * v for v in vals] + vals
    m = re.search(r"(\d+(?:,\d+)?)((?:\s*[/–-]\s*\d+(?:,\d+)?)*)\s*(g|ml|kg|l)\b", d)
    if not m:
        return []
    vals = [m[1]] + re.findall(r"\d+(?:,\d+)?", m[2] or "")
    k = 1000 if m[3] in ("g", "ml") else 1
    return [_num(v) / k for v in vals]


def unit_prices(detail):
    """Ceny za kg / l / 100 g z opisu, przeliczone na kg (l): „(=100 g 2,25)” → [22.5]."""
    out = []
    for m in UNIT_PRICE.finditer(detail):
        base = m[1].replace(" ", "").lower().rstrip(".")
        k = {"100g": 10, "100ml": 10}.get(base, 1)
        for v in (m[2], m[3]):
            if v:
                out.append((_num(v) * k, base == "1szt"))
    return out


def by_weight(detail):
    """Towar na wagę: opis to sama ilość („1 kg”, „luzem 1 kg”, „filet ze skórą 100 g”), bez opakowania."""
    d = re.sub(r"\(.*?\)", " ", detail)
    if re.search(r"opak|słoik|butel|puszk|sztuk|tack|wiader|kubek|kartonik|torebk|\bx\b", d, re.I):
        return None
    m = re.search(r"(?<![\d,])(100\s*g|1\s*kg)\s*$", d.strip())
    return ("100g" if m[1].startswith("100") else "kg") if m else None


def pieces(detail):
    """Liczba sztuk w opakowaniu („20 szt.”, „9 + 3 szt.”, „70–44 szt.”) – lista możliwych."""
    d = re.sub(r"\(.*?\)", " ", detail)
    m = re.search(r"(\d+)\s*(?:\+\s*(\d+)\s*)?(?:[-–/]\s*(\d+)\s*)?szt", d)
    if not m:
        return []
    if m[2]:
        return [int(m[1]) + int(m[2])]
    return [int(m[1])] + ([int(m[3])] if m[3] else [])


def verify(blk, tg):
    """True – cena zgadza się z ceną za kg/l z opisu, False – przeczy jej, None – nie ma czym sprawdzić."""
    ups = unit_prices(blk["detail"])
    if not ups:
        return None
    prices = [tg["price"]] + [p for _n, p in tg.get("tiers") or []] + [o for o, _s in tg["c"]["olds"]]
    unit = tg["c"]["unit"] or by_weight(blk["detail"])
    packs = pack_kg(blk["detail"])
    for p in prices:
        cands = []
        if unit == "kg":
            cands.append(p)
        elif unit == "100g":
            cands.append(p * 10)
        cands += [p / k for k in packs if k]
        if tg["c"]["pack"]:
            cands += [p / tg["c"]["pack"] / k for k in packs if k]
        for u, per_piece in ups:
            got = [p / n for n in pieces(blk["detail"]) if n] + [p] if per_piece else cands
            if any(abs(c / u - 1) <= 0.015 for c in got):
                return True
    return False


def assign(blocks, tags):
    n = len(blocks) + len(tags)
    if not n:
        return {}
    cost = [[F.UNMATCHED] * n for _ in range(n)]
    for bi, blk in enumerate(blocks):
        for ti, tg in enumerate(tags):
            d = F.gap(blk["box"], tg["box"])
            ok = verify(blk, tg)
            tg.setdefault("_ok", {})[bi] = ok
            if ok:
                cost[bi][ti] = d * 0.05
            elif d > 220:
                cost[bi][ti] = F.FORBIDDEN
            else:
                cost[bi][ti] = d + (150 if ok is False else 0)
    for i in range(len(blocks), n):
        for j in range(len(tags), n):
            cost[i][j] = 0.0
    res = F.hungarian(cost)
    return {bi: res[bi] for bi in range(len(blocks)) if res[bi] < len(tags) and cost[bi][res[bi]] < F.FORBIDDEN}


# ------------------------------------------------------------------- daty ----

def page_days(segs, page_height, flyer):
    """Daty z nagłówka strony: „OD CZWARTKU 10.12”, „OD CZWARTKU 10.12 DO NIEDZIELI 13.12”,
    „SOBOTA 12.12 i NIEDZIELA 13.12”. Bez nagłówka – daty gazetki."""
    start, end = flyer["start"], flyer["end"]
    top = " ".join(s["text"] for s in sorted(segs, key=lambda s: (s["y0"], s["x0"]))
                   if s["y0"] < 0.07 * page_height and _h(s) >= 12)
    dates = [(int(d), int(m)) for d, m in re.findall(r"(\d{1,2})\.(\d{1,2})(?!\.\d{4})", top)]
    if not dates or not re.search(r"\bod\b|" + DAYS, top, re.I):
        return start, end
    try:
        first = T.closest_year(dates[0][0], dates[0][1], start)
        last = T.closest_year(dates[-1][0], dates[-1][1], start) if len(dates) > 1 else None
    except ValueError:
        return start, end
    if last is None:
        last = first if re.fullmatch(r"\s*" + DAYS + r"\s+\d{1,2}\.\d{1,2}\s*", top, re.I) else end
    if last < first:
        last = end
    return first, last


# ----------------------------------------------------------------- strona ----

def parse_page(page, sizes, page_no, flyer):
    name_h, detail_h = sizes
    segs = [s for ws in page["lines"] for s in segments(ws)]
    blocks, used = name_blocks(segs, name_h, detail_h)
    tags, taken = price_tags(segs, name_h, used)
    coupons = coupon_tags(page["lines"], name_h)
    coupon_segs = {i for i, s in enumerate(segs) for c in coupons if F.inside(s, c["box"])}
    tags += coupons
    tag_context(tags, segs, used | taken | coupon_segs)
    for tg in tags:
        tg["c"] = read_tag(tg)
    units = tier_groups(tags)
    match = assign(blocks, units)
    days = page_days(segs, page["height"], flyer)
    out = []
    for bi, ti in match.items():
        blk, tg = blocks[bi], units[ti]
        out.append(dict(page=page_no, idx=len(out), name=blk["name"], detail=blk["detail"], price=tg["price"],
                        kind=tg["kind"], c=tg["c"], tiers=tg.get("tiers") or [], ok=tg["_ok"].get(bi),
                        days=days, nbox=blk["box"], tbox=tg["box"]))
    return out


def _fmt(v):
    return f"{v:.2f}".replace(".", ",")


def _pick_old(c, price):
    """Cena przed obniżką: ta z napisów przy cenówce, która pasuje do procentu (jest ich czasem kilka:
    „Cena regularna 2,99” i „najniższa cena z 30 dni 1,99”)."""
    olds = [o for o, _s in c["olds"] if o > price + 0.004]
    if not olds:
        return None
    for pct in c["pcts"]:
        k = pct / (200 if (c["second"] or c["multi"] == 2) else 100)
        fit = [o for o in olds if abs(o * (1 - k) - price) <= max(0.03, 0.025 * price)]
        if fit:
            return fit[0]
    return olds[0]


def to_offer(r, flyer, local_id):
    """Odczyt ze strony → słownik WebOffer; None, gdy para niepewna albo to nie jedzenie."""
    if r["ok"] is False:
        return None  # cena jednostkowa z opisu przeczy cenie – zła para
    name = re.sub(r"\s+", " ", r["name"]).strip(" ,*")
    if len(T.letters(name)) < 3 or re.match(r"wszystki|cały asortyment|wybrane", name, re.I):
        return None
    cat, food = category_for(None, name)
    if not food or cat is None:
        return None
    c, price = r["c"], r["price"]
    if price < 0.1:
        return None  # „0,01 zł” – gratis z kuponem, to nie jest cena produktu
    detail = r["detail"]
    weight = c["unit"] if c["unit"] in ("kg", "100g") else by_weight(detail)
    notes, pr = [], None
    old = _pick_old(c, price)
    loyalty = c["loyalty"] or bool(re.search(r"\(z kartą", detail))
    if old and not (c["multi"] or c["second"]):
        calc = 100 * (1 - price / old)
        near = [p for p in c["pcts"] if abs(p - calc) <= 1.5]
        c = dict(c, pct=near[0] if near else round(calc))
    tiers = [(n, p) for n, p in r["tiers"] if n and n > 1]
    if r["kind"] == "coupon":
        pr = promo("DISCOUNT", percent=round(100 * (1 - price / old)) if old else 0, loyalty=True)
        notes.append("kupon w aplikacji Kaufland")
    elif c["pack"] and c["pack_each"]:  # „KUP 6-PAK – 1 puszka w 6-paku tylko 2,99”
        pr = promo("MULTI_BUY", qty=c["pack"], loyalty=loyalty)
        notes.append(f"cena za 1 szt. przy zakupie {c['pack']}-paku")
    elif c["multi"] and c["multi"] > 1:
        pr = promo("MULTI_BUY", qty=c["multi"], loyalty=loyalty)
        if c["second"] and c["pct"]:
            notes.append(f"drugi produkt {c['pct']}% taniej – cena za 1 szt. przy zakupie {c['multi']}")
        else:
            notes.append(f"cena za 1 szt. przy zakupie {c['multi']}")
    elif c["pct"] or old:
        pr = promo("DISCOUNT", percent=c["pct"] or 0, loyalty=loyalty)
    elif loyalty:
        pr = promo("NONE", loyalty=True)
    if tiers:
        notes.append("; ".join(f"od {n} szt.: {_fmt(p)} zł/szt." for n, p in tiers))
    if c["pack"] and not c["pack_each"]:
        notes.append(f"cena za {c['pack']}-pak")
    if loyalty and r["kind"] != "coupon":
        notes.append("z kartą Kaufland (aplikacja)")
    if c["limit"]:
        notes.append(c["limit"])
    if VARIOUS.search(detail):
        notes.append("różne rodzaje")
    notes.append(f"{flyer['title']}, str. {r['page']}")
    k = 10 if weight == "100g" else 1
    if weight == "100g":
        notes.insert(0, f"cena za 100 g: {_fmt(price)} zł")
    pack = None
    if not weight:
        m = re.search(r"(\d+\s*x\s*)?\d+(?:,\d+)?(?:\s*[/–-]\s*\d+(?:,\d+)?)*\s*(?:g|kg|ml|l|szt\.?)(?!\w)",
                      re.sub(r"\(.*?\)", " ", detail))
        pack = re.sub(r"\s+", " ", m[0]).replace("–", "-") if m else ("1 szt." if re.search(r"\bsztuka\b", detail) else None)
    days = r["days"]
    # „cena bez karty 4,99” – przekreślona cena to zarazem cena dla klientów bez Kaufland Card
    no_card = old if loyalty and old and c.get("old_phrase") == "cena bez karty" else None
    return offer(STORE_ID, local_id, name, round(price * k, 2), regular=round(old * k, 2) if old else None,
                 promo_=pr, packaging=pack, url=flyer.get("url"), category=cat, per_kg=bool(weight),
                 valid_from=days[0].isoformat(), valid_to=days[1].isoformat(), note=" · ".join(notes),
                 non_loyalty=round(no_card * k, 2) if no_card else None)


def flyer_dates(meta, slug, today):
    """Daty z indeksu Gazetek; bez nich – z nazwy pliku („2026-12-10_…”) i +6 dni."""
    start = date.fromisoformat(meta["start"]) if meta.get("start") else None
    end = date.fromisoformat(meta["end"]) if meta.get("end") else None
    if start is None:
        m = re.match(r"(\d{4})-(\d{2})-(\d{2})", slug)
        start = date(int(m[1]), int(m[2]), int(m[3])) if m else today
    return start, end or start + timedelta(days=6)


def flyer_offers_text(pages, flyer):
    """Oferty z gazetki z warstwą tekstu. [pages] – wynik pdf_text_pages, flyer = {id, title, url, start, end}."""
    sizes = text_sizes(pages)
    if sizes[0] is None:
        return []  # gazetka z samych obrazków
    found = {}
    deals = []
    for no, page in enumerate(pages, 1):
        for r in parse_page(page, sizes, no, flyer):
            o = to_offer(r, flyer, f"{flyer['id']}-{no}-{r['idx']}")
            if not o:
                continue
            key = (T.fold(o["name"]), o["price"])
            if key not in found or (r["ok"] and not found[key][0]):
                found[key] = (bool(r["ok"]), o)
        segs = [s for ws in page["lines"] for s in segments(ws)]
        days = page_days(segs, page["height"], flyer)
        deals += D.text_page(page, no, flyer, STORE_ID, lambda _box, days=days: days)
    return [o for _ok, o in found.values()] + D.dedupe(deals)


def flyer_offers_pdf(pdf, flyer):
    return flyer_offers_text(pdf_text_pages(pdf), flyer)
