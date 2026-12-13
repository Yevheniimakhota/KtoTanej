"""Carrefour – oferty z gazetek w PDF (strony to obrazki, tekst odczytuje OCR).

Pliki PDF zbiera osobny program do wydania „carrefour” w repozytorium Gazetki (gazetki.py je pobiera).
Kafelek Carrefour ma stałą budowę:

    Krewetki tapas*                     nazwa, MARKA, gramatura, opis – wyrównane do prawej, nad plakietką
    NORSO                               albo na lewo od niej
    100 g
    cena bez apki/Kart – 8,99 zł        cena bez aplikacji Mój Carrefour / karty
    cena przed obniżką – 10,99 zł       najniższa cena z 30 dni; od niej liczony jest procent (w dół)
                      [30% TANIEJ]      plakietka: „NN% TANIEJ”, „50% DRUGI TANIEJ”, „1+1 ZA 1 GR”,
                                        „16% TANIEJ przy zakupie 2 szt.”
                      [ 7⁶⁹ opak. ]     żółta cenówka: duże złote, małe grosze, jednostka
                      z apką Mój Carrefour, Kartą Seniora lub Kartą PAYBACK

Pochyłe cyfry cenówki OCR całej strony czyta źle („7k” zamiast 7,69, „66” zamiast 99). Dlatego w zadaniu
(page_extras) wycinamy każdą żółtą cenówkę, zostawiamy sam ciemny druk, prostujemy pochylenie i czytamy cyfry
jeszcze dwa razy; liczymy też znaki (duże złote + dwa małe grosze) i dziurki w nich (6, 8, 9, 0).
Cenę publikujemy, gdy zgadza się z procentem i ceną przed obniżką, ceną za kg / 100 g albo ceną za 2 szt.
Kafelki bez ceny („2+1 ZA 1 GR”, „60% DRUGI TANIEJ” na całą markę) pomijamy.
"""
import re
from datetime import date, timedelta

from . import deals as D
from . import tiles as T
from .biedronka import _clean_name
from .model import category_for, offer, promo
from .textflyer import nice_brand_name

STORE_ID = "carrefour"
PARSER_VERSION = 6  # 6: cena bez aplikacji (nonLoyaltyPrice), link do gazetek; 5: alkohol; 4: promocje bez ceny
# indeks Gazetek nie ma adresów gazetek Carrefour (tylko ścieżki z dysku) – „Gazetka, str. N” otwiera ogólną
# stronę gazetek sieci
FLYERS_URL = "https://www.carrefour.pl/gazetka-handlowa"
SKIP_FLYER = re.compile(r"^(?!.*alkohol).*katalog|zabawk|przemys|non.?food|ogr[oó]d|elektro", re.I)

MIN_NAME_SCORE = 0.9    # pewność OCR każdego wiersza nazwy
SHEARS = (0.15, 0.25)   # pochylenie cyfr cenówki (prostujemy je przed drugim odczytem)
BADGE = re.compile(r"taniej|drugi|za\s*1\s*g|^\d\s*\+\s*\d|%|^przy\s*zakupie|^\d{1,2}$|gratis|^za\s*1|^zaig|^za1")
DETAIL = re.compile(r"^(\(|\d|ok\.?\s*\d|cena|opakowanie|w opak|zestaw|poza|przy|\*|[-–−]\s*\d|kart|obnizk|"
                    r"r[oó]zne|wybran|rodzaj|smak|wariant|mix|kraj|klasa|kaliber|luzem|na wage)|z[lt]\s*za\s*\d|"
                    r"/\s*(kg|l|100)|\d\s*(g|kg|ml|l|szt\.?)\s*$")
MULTIPACK = re.compile(r"(\d+)\s*-?\s*pak\w*\s*\(\s*(\d+)\s*[x×]\s*(\d+(?:[,.]\d+)?)\s*(ml|kg|g|l|I|1)(?![\d,.])", re.I)
UNIT_WORD = re.compile(r"^(kg|1\s*kg|100\s*g|100g|100\s*ml|l|1\s*l|szt\.?|zs|zts|opak\.?|op\.?|\d-?pak|kpl\.?|para|"
                       r"zestaw|tacka|p[eę]czek|bukiet|doniczka)$")
WEIGHT = re.compile(r"(?:ok\.\s*)?(\d+\s*[x×]\s*)?(?<![\d,])(?:0,\d+|[1-9]\d*(?:,\d+)?)(?:\s*[-–]\s*\d+(?:,\d+)?)?"
                    r"\s*(?:g|kg|ml|l|szt\.?)(?![\w/])")
NOT_BRAND = re.compile(r"(rozne|wybran|rodzaj|kaucj|cena|opakow|zestaw|klasa|kraj|kaliber|luzem|mix\b|wariant|limit|"
                       r"oferta|tylko|super|nowos|promocj)")
VARIOUS = re.compile(r"r[oó][zż]ne\s+(rodzaje|smaki|warianty|gatunki)|wybrane\s+rodzaje|mix\b", re.I)
HOLES = {"0": "c", "1": "", "2": "", "3": "", "5": "", "6": "l", "7": "", "8": "ul", "9": "u"}


# ------------------------------------------------- obrazek (tylko w zadaniu) ----

def yellow_boxes(image):
    """Żółte cenówki: [(x0, y0, x1, y1)] w pikselach strony."""
    import cv2
    import numpy as np
    H, W = image.shape[:2]
    hsv = cv2.cvtColor(np.ascontiguousarray(image), cv2.COLOR_RGB2HSV)
    m = ((hsv[..., 0] >= 20) & (hsv[..., 0] <= 35) & (hsv[..., 1] > 150) & (hsv[..., 2] > 200)).astype(np.uint8)
    n, _lab, st, _ = cv2.connectedComponentsWithStats(m, 8)
    out = []
    for i in range(1, n):
        x, y, w, h, a = (int(v) for v in st[i])
        if 0.08 * W <= w <= 0.3 * W and 0.3 * w <= h <= 1.6 * w and a >= 0.45 * w * h:
            out.append((x, y, x + w, y + h))
    return out


def _holes(mask):
    """Dziurki w znaku: „u” u góry, „l” na dole, „c” w środku (jak ocr.glyph_holes)."""
    import cv2
    cnts, hier = cv2.findContours(mask, cv2.RETR_CCOMP, cv2.CHAIN_APPROX_SIMPLE)
    h, w = mask.shape
    holes = []
    if hier is not None:
        for j, rel in enumerate(hier[0]):
            if rel[3] < 0:
                continue
            hx, hy, hw, hh = cv2.boundingRect(cnts[j])
            if hw * hh < 0.01 * w * h:
                continue
            cy = (hy + hh / 2) / h
            holes.append("u" if cy < 0.42 else "l" if cy > 0.58 else "c")
    return "".join(sorted(holes, key="ucl".index))


def read_box(image, box, ocr):
    """Cenówka: liczba znaków ceny, dziurki w nich i odczyty cyfr po wyprostowaniu (napisy z liczbami
    i bez – jednostka, „przy zakupie 2 szt.”)."""
    import cv2
    import numpy as np
    x0, y0, x1, y1 = box
    w = x1 - x0
    H, W = image.shape[:2]
    cx0, cy0, cx1, cy1 = max(0, x0 - 4), max(0, y0 - int(0.15 * w)), min(W, x1 + 4), min(H, y1)
    crop = image[cy0:cy1, cx0:cx1]
    dark = (crop.max(axis=2) < 120).astype(np.uint8)
    n, lab, st, _ = cv2.connectedComponentsWithStats(dark, 8)
    comps = [tuple(int(v) for v in st[i]) + (i,) for i in range(1, n)
             if st[i][3] >= 0.12 * w and st[i][2] <= 1.6 * st[i][3]]
    out = dict(box=list(box), n=0, shapes=[], reads=[], words=[])
    if not comps:
        return out
    maxh = max(c[3] for c in comps)
    big = sorted((c for c in comps if c[3] >= 0.75 * maxh), key=lambda c: c[0])
    top = min(c[1] for c in big)
    right = max(c[0] + c[2] for c in big)
    small = sorted((c for c in comps if 0.35 * maxh <= c[3] < 0.75 * maxh and c[0] >= right - 0.25 * maxh
                    and c[1] <= top + 0.3 * maxh), key=lambda c: c[0])
    digits = big + small
    out["n"] = len(big) + len(small) if len(small) == 2 else 0
    out["shapes"] = [_holes((lab[c[1]:c[1] + c[3], c[0]:c[0] + c[2]] == c[5]).astype(np.uint8) * 255)
                     for c in digits]
    bottom = min(cy1 - cy0, max(c[1] + c[3] for c in digits) + int(0.45 * maxh))
    ink = np.where(dark[:bottom] > 0, 0, 255).astype(np.uint8)
    for k in SHEARS:
        pad = cv2.copyMakeBorder(ink, 20, 20, 20, int(k * ink.shape[0]) + 20, cv2.BORDER_CONSTANT, value=255)
        sheared = cv2.warpAffine(pad, np.float32([[1, k, 0], [0, 1, 0]]), (pad.shape[1], pad.shape[0]),
                                 borderValue=255)
        lines = ocr.image_lines(np.ascontiguousarray(np.stack([sheared] * 3, axis=-1)))
        nums = [ln for ln in lines if re.fullmatch(r"[\d\s,.]+", ln["text"])]
        if nums:
            tall = max(ln["y1"] - ln["y0"] for ln in nums)
            big_l = sorted((ln for ln in nums if ln["y1"] - ln["y0"] >= 0.5 * tall), key=lambda ln: ln["x0"])
            out["reads"].append(re.sub(r"\D", "", "".join(ln["text"] for ln in big_l)))
        else:
            out["reads"].append("")
        out["words"] += [ln["text"] for ln in lines if not re.fullmatch(r"[\d\s,.]+", ln["text"])]
    return out


def page_extras(image, ocr):
    """To, czego parser potrzebuje z obrazka strony (same liczby i napisy – trafiają też do testów)."""
    return dict(boxes=[read_box(image, b, ocr) for b in yellow_boxes(image)])


# ---------------------------------------------------------------- strona ----

def _num(s):
    return T.num(s.replace(".", ","))


def _badge_lines(lines, box, u):
    """Plakietka tuż nad cenówką (i napisy w samej cenówce)."""
    x0, y0, x1, y1 = box
    w = x1 - x0
    col = [ln for ln in lines if x0 - 0.12 * w <= ln.cx <= x1 + 0.12 * w]
    out, top = [], y0
    for ln in sorted((ln for ln in col if ln.y1 <= y0 + 0.3 * w and ln.y0 >= y0 - 1.5 * w),
                     key=lambda ln: -ln.y1):
        if ln.y1 < top - 1.3 * u:
            break
        if BADGE.search(ln.f.strip()) or ln.h >= 2.2 * u:
            out.append(ln)
            top = min(top, ln.y0)
    inside = [ln for ln in col if y0 - 0.1 * w <= ln.cy <= y1 + 0.25 * w and ln not in out]
    return out, inside, top


def _block_lines(lines, box, badge_top, u, taken, boxes=()):
    """Opis produktu: wiersze na lewo od cenówki (wyrównane do prawej albo do lewej) albo nad plakietką."""
    x0, y0, x1, y1 = box
    w = x1 - x0
    free = [ln for ln in lines if id(ln) not in taken]
    # na lewo – aż do cenówki sąsiedniego kafelka w tym samym rzędzie
    left = max([b[2] for b in boxes if b[2] <= x0 and b[1] < y1 + w and b[3] > badge_top - w] + [0])
    seeds = [ln for ln in free if ln.x1 <= x0 - 0.01 * w and ln.x0 >= left and ln.x0 < x0 - 0.15 * w
             and badge_top - 1.5 * u <= ln.cy <= y1 + 0.5 * u and 0.75 * u <= ln.h <= 1.8 * u]
    blocks = []
    pool = [ln for ln in free if ln.h <= 1.8 * u and ln.x0 >= left and ln.x0 < x0]
    # każdy prawy brzeg wierszy z [seeds] to kandydat na blok wyrównany do prawej (zwykle tuż przy plakietce),
    # każdy lewy brzeg – na blok wyrównany do lewej; wybiera score()
    seeds = [s for s in seeds if s.x1 >= x0 - 1.7 * w]  # opis stoi blisko cenówki (dalej – inny kafelek)
    for X in sorted({round(s.x1) for s in seeds}, reverse=True):
        blk = _grow([ln for ln in pool if abs(ln.x1 - X) <= 0.14 * w],
                    [s for s in seeds if abs(s.x1 - X) <= 0.14 * w], u, badge_top - 9 * u, y1 + 3 * u)
        blocks.append((blk, "left", 0.5 if X >= x0 - 0.5 * w else 0))
    for X0 in sorted({round(s.x0) for s in seeds}):
        blk = _grow([ln for ln in pool if abs(ln.x0 - X0) <= 0.07 * w and ln.h >= 0.75 * u and ln.x1 <= x0 + 0.02 * w],
                    [s for s in seeds if abs(s.x0 - X0) <= 0.07 * w], u, badge_top - 9 * u, y1 + 3 * u)
        blocks.append((blk, "left", 0))
    above = []
    start = [ln for ln in free if abs(ln.x1 - x1) <= 0.12 * w and badge_top - 3 * u <= ln.y1 <= badge_top + 0.4 * u
             and ln.h <= 1.8 * u]
    if start:
        above = _grow([ln for ln in free if abs(ln.x1 - x1) <= 0.14 * w and ln.h <= 1.8 * u and ln.y1 <= badge_top + 0.4 * u],
                      [max(start, key=lambda ln: ln.y1)], u, badge_top - 14 * u, badge_top + u)
    def score(blk):
        if not any(_name_like(ln) for ln in blk):
            return 0
        text = T.fold(" ".join(ln.text for ln in blk))
        sure = sum(ln.score for ln in blk) / len(blk)
        return 1 + bool(re.search(r"cena|obnizk|bez apki|poza zestaw", text)) \
            + bool(re.search(r"\d\s*(g|kg|ml|l)\b", text)) + min(len(blk), 6) / 10 - (sure < 0.93)
    best = max([(score(b) + (bonus if score(b) else 0), b, where) for b, where, bonus in blocks]
               + [(score(above), above, "above")], key=lambda t: t[0])
    return (best[1], best[2]) if best[0] else ([], None)


def _grow(pool, seeds, u, top, bottom):
    """Wiersze połączone z [seeds] w pionie (odstęp najwyżej ok. 1,8 wysokości druku)."""
    got = {id(s): s for s in seeds}
    changed = True
    while changed:
        changed = False
        for ln in pool:
            if id(ln) in got or ln.y0 < top or ln.y1 > bottom:
                continue
            if any(-2.0 * u <= ln.y0 - g.y1 <= 1.9 * u or -2.0 * u <= g.y0 - ln.y1 <= 1.9 * u for g in got.values()):
                got[id(ln)] = ln
                changed = True
    return sorted(got.values(), key=lambda ln: (ln.y0, -ln.x1))


def _name_like(ln):
    f = ln.f.strip()
    return len(T.letters(ln.text)) >= 4 and not DETAIL.search(f) and not BADGE.search(f) \
        and T.upper_ratio(ln.text) < 0.75


def _brand_head(text):
    """„SMAKIJA 130 g” → („SMAKIJA”, „130 g”); „7 ZBÓŻ BAKOMA” → („7 ZBÓŻ BAKOMA”, „”); inaczej (None, None)."""
    m = re.fullmatch(r"((?:\d+\s+)?[A-ZĄĆĘŁŃÓŚŹŻ][A-ZĄĆĘŁŃÓŚŹŻ'&.\- ]*[A-ZĄĆĘŁŃÓŚŹŻ])"
                     r"(\s+\d+(?:,\d+)?\s*(?:x\s*\d+(?:,\d+)?\s*)?(?:g|kg|ml|l)\b.*)?", text.strip())
    if not m or len(T.letters(m[1])) < 4 or (not m[2] and not m[1][0].isdigit()):
        return None, None  # sam napis WIELKIMI bez cyfr łapie zwykła reguła marki
    if NOT_BRAND.match(T.fold(m[1])):
        return None, None
    return m[1].strip(), (m[2] or "").strip()


def _upper_word_line(ln):
    """Wiersz z samych słów WIELKIMI (bez cyfr), np. „BAKOMA”, „SMAKIJA” – marka, nie opis."""
    return bool(re.fullmatch(r"[A-ZĄĆĘŁŃÓŚŹŻ][A-ZĄĆĘŁŃÓŚŹŻ'&.,\- ]*", ln.text.strip())) \
        and len(T.letters(ln.text)) >= 4 and not NOT_BRAND.match(ln.f.strip())


def _split_block(block):
    """Nazwa (wiersze do marki), marka (WIELKIMI) i opis."""
    name, brand, details = [], None, []
    for ln in block:
        f = ln.f.strip()
        letters = T.letters(ln.text)
        if brand is None and not details and name:
            head, rest = _brand_head(ln.text)
            if head:  # „SMAKIJA 130 g”, „7 ZBÓŻ BAKOMA” – marka w jednym wierszu z gramaturą
                brand = T.Line(dict(text=head, x0=ln.x0, y0=ln.y0, x1=ln.x1, y1=ln.y1, score=ln.score))
                if rest:
                    details.append(T.Line(dict(text=rest, x0=ln.x0, y0=ln.y0, x1=ln.x1, y1=ln.y1, score=ln.score)))
                continue
        if brand is None and not details and len(letters) >= 3 and T.upper_ratio(ln.text) >= 0.8 \
                and (not DETAIL.search(f) or _upper_word_line(ln)) and name:
            brand = ln
        elif brand is not None and not details and _upper_word_line(ln) and len(ln.text.split()) <= 2 \
                and brand.text[:1].isdigit():
            # „7 ZBÓŻ” + „BAKOMA” – marka w dwóch wierszach
            brand = T.Line(dict(text=f"{brand.text} {ln.text}", x0=brand.x0, y0=brand.y0, x1=max(brand.x1, ln.x1),
                                y1=ln.y1, score=min(brand.score, ln.score)))
        elif brand is None and not details and _name_like(ln):
            name.append(ln)
        elif not name:
            continue  # napis nad nazwą (np. z opakowania)
        else:
            details.append(ln)
    # „Wszechstronne zastosowanie” + „Mąka” – napis z opakowania nad nazwą; nazwa zaczyna się od
    # ostatniego wiersza z wielkiej litery (chyba że poprzedni kończy się przecinkiem: „Pierś z kaczki,”)
    for i in range(len(name) - 1, 0, -1):
        if re.match(r"[A-ZĄĆĘŁŃÓŚŹŻ]", name[i].text.strip()) and not re.search(r"[,/-]\s*$", name[i - 1].text):
            name = name[i:]
            break
    return name, brand, details


def _join(lines):
    """Wiersze nazwy w jeden napis („orzechowo-” + „-czekoladowy” → „orzechowo-czekoladowy”)."""
    out = ""
    for ln in lines:
        t = ln.text.strip()
        if out.endswith("-"):
            out += t.lstrip("-")
        else:
            out = f"{out} {t}" if out else t
    return out


def _fix_weight(details, fx, price=None):
    """„5209” albo „2005g” – OCR przeczytał „520 g” / „200g” z dodatkową cyfrą; poprawiamy, gdy krótsza
    gramatura zgadza się z ceną za kg, a odczytana nie."""
    refs = [v for v in (price, fx["single"], fx["old"]) if v]
    kgs = [v for v, unit in fx["ups"] + fx["multi_ups"] if unit == "kg"]

    def fits(grams):
        return grams > 0 and any(abs(r * 1000 / grams - v) <= 0.015 * v for r in refs for v in kgs)

    def fix(m):
        return f"{m[1]} g" if fits(int(m[1])) and not fits(int(m[1] + m[2])) else m[0]

    out = []
    for t in details:
        t = re.sub(r"^\s*(\d{2,4})(9)\s*$", fix, t)
        t = re.sub(r"(?<![\d,])(\d{2,4})(\d)\s*g\b", fix, t)
        out.append(t)
    return out


def _conds(badge, inside, u):
    text = T.fold(" ".join(ln.text for ln in sorted(badge, key=lambda ln: (ln.y0, ln.x0))))
    c = dict(pct=None, pct_text=None, second=False, multi=None, plus=None, text=text)
    pcts = []
    for ln in badge:
        f = ln.f.replace(" ", "")
        m = re.fullmatch(r"-?(\d{1,2})%\*?", f)
        if m:
            pcts.append((ln.h, int(m[1]), None))
        elif re.fullmatch(r"\S{1,3}%", f) and ln.h >= 2 * u:
            pcts.append((ln.h, None, f))  # „%0%” – procent, którego cyfry OCR nie odczytał
        elif re.fullmatch(r"\d{2}", f) and ln.h >= 2.2 * u:
            pcts.append((ln.h, int(f), None))  # „37” + „TANIEJ” – znak % osobno („1%”) albo zgubiony
    if pcts:
        _h, c["pct"], c["pct_text"] = max(pcts, key=lambda p: p[0])
    if "drugi" in text:
        c["second"] = True
    m = re.search(r"(\d)\s*\+\s*(\d)", text)
    if m and re.search(r"za\s*1\s*g|zaig|za1g", text.replace(" ", "")):
        c["plus"] = (int(m[1]), int(m[2]))
    elif m and "gratis" in text:
        c["plus"] = (int(m[1]), int(m[2]), "gratis")
    every = T.fold(" ".join(ln.text for ln in badge + inside))
    m = re.search(r"przy\s*zakupie\s*(\d+)", every)
    if m:
        c["multi"] = int(m[1])
    elif re.search(r"przy\s*zakupie\s*(\d)-?pak", every):
        c["multi"] = None
    if c["second"]:
        c["multi"] = c["multi"] or 2
    if c["plus"]:
        c["multi"] = c["plus"][0] + c["plus"][1]
    return c


def _unit(rec, inside):
    for t in rec.get("words", []) + [ln.text for ln in inside]:
        f = T.fold(t).replace(" ", "").strip()
        if not UNIT_WORD.match(f):
            continue
        if f.startswith("100"):
            return "100ml" if f.endswith("ml") else "100g"
        if f in ("kg", "1kg"):
            return "kg"
        if f in ("l", "1l"):
            return "l"
        return "szt"
    return None


def _facts(text):
    f = re.sub(r"(\d)\s*zt\b", r"\1 zl", T.fold(text))
    g = lambda pat: (lambda m: _num(m[1]) if m else None)(re.search(pat, f))
    end = r"(?![\d,.]|\s*/)"  # nie cena jednostkowa („3,91/100 g”)
    out = dict(
        old=g(r"przed\s*obni\w*\s*[-–−]?\s*(\d+[,.]\d{2})" + end),
        nocard=g(r"bez\s*apki\s*/?\s*(?:kart\w*)?\s*[-–−]?\s*(\d+[,.]\d{2})" + end),
        single=g(r"cena\s*(?:1|jednego)\s*(?:\d\s*-?\s*pak\w*|szt|opak|op|kg|l)\.?\s*(?:poza\s*zestawem)?\s*[-–−]\s*"
                 r"(\d+[,.]\d{2})" + end),
        # „4,98 zł za 2 szt.”, „12,98 zł za 2-pak”, „11,98 zł za dwa 4-paki”
        totals=[(2 if m[2].startswith("dw") else int(re.match(r"\d+", m[2])[0]), _num(m[1])) for m in
                re.finditer(r"(\d+[,.]\d{2})\s*z[lł]\s*za\s*(\d+\s*-?\s*(?=szt|opak|op\b|kg|pak)|dw[aie]\s+(?=\d))", f)],
    )
    multi_ups, ups = [], []
    # „3,12/100g”, „28,83/kg przy 2 opak.”, „5,58/1” (OCR: l → 1), zakres „14,73 - 22,65/kg”
    for m in re.finditer(r"(\d+[,.]\d{2})(?:\s*[-–]\s*(\d+[,.]\d{2}))?\s*(?:z[lł])?\.?\s*/\s*"
                         r"(100\s*g|100\s*ml|kg|l|1(?![\d,]))(?![a-z])(\s*przy\s*(?:\d+|dw))?", f):
        k = 10 if m[3].startswith("100") else 1
        for v in (m[1], m[2]):
            if v:
                (multi_ups if m[4] else ups).append((round(_num(v) * k, 2), "kg"))
    out["ups"], out["multi_ups"] = ups, multi_ups
    return out


def _weights(text):
    """Wszystkie gramatury z opisu w kg („900 g/565 g” – waga i waga po odsączeniu, „4 x 150 g”)."""
    f = T.fold(text)
    out = set()
    for m in re.finditer(r"(\d+)\s*[x×]\s*(\d+(?:,\d+)?)\s*(g|ml|kg|l)\b", f):
        out.add(int(m[1]) * T.num(m[2]) / (1000 if m[3] in ("g", "ml") else 1))
    for m in re.finditer(r"(\d+(?:,\d+)?)\s*(g|ml)\s*[x×]\s*(\d+)", f):  # „3 g x 10 torebek”
        out.add(int(m[3]) * T.num(m[1]) / 1000)
    f = re.sub(r"(\d+)\s*[x×]\s*(\d+(?:,\d+)?)\s*(g|ml|kg|l)\b|(\d+(?:,\d+)?)\s*(g|ml)\s*[x×]\s*(\d+)", " ", f)
    for m in re.finditer(r"(?<![\d,])(\d+(?:,\d+)?)\s*(g|ml|kg|l)\b", f):
        if m[1] == "100" and f[:m.start()].rstrip().endswith("/"):
            continue  # „/100 g” z ceny jednostkowej
        v = T.num(m[1]) / (1000 if m[2] in ("g", "ml") else 1)
        if 0.005 <= v <= 30:
            out.add(v)
    return out


def _expected(unit, pack_text, ups):
    if unit == "kg":
        return {round(v, 2) for v, _ in ups}
    if unit == "100g":
        return {round(v / 10, 2) for v, _ in ups}
    return {round(v * w, 2) for v, _ in ups for w in _weights(pack_text)}


def _check(price, unit, pack_text, c, fx):
    """'ok' – cenę potwierdza procent i cena przed obniżką, cena za kg / 100 g albo cena za N szt.;
    'bad' – coś jej przeczy; 'unchecked' – nie ma czym sprawdzić."""
    if not price:
        return "bad"
    k_unit = "100g" if unit == "100ml" else ("kg" if unit == "l" else unit)
    multi = c.get("multi")
    base = fx["single"] or fx["old"]
    checks = []
    ups = (fx["multi_ups"] or fx["ups"]) if multi else (fx["ups"] or fx["multi_ups"])
    exp = _expected(k_unit, pack_text, ups)
    if exp:
        checks.append(any(T.close(price, e, 0.012) for e in exp))
    for n, total in fx["totals"]:
        checks.append(abs(price * n - total) <= 0.011 * n)
    if c.get("plus") and base and len(c["plus"]) == 2:
        a, b = c["plus"]
        checks.append(abs(price - (a * base + b * 0.01) / (a + b)) <= 0.006)
    elif c.get("second") and c.get("pct") and base:
        checks.append(abs(price - base * (1 - c["pct"] / 200)) <= 0.011)
    elif c.get("pct") and (fx["old"] or base):
        ref = fx["old"] if not multi else base
        checks.append(0 <= 100 * (1 - price / ref) - c["pct"] < 1.0 + 1e-6)
    elif c.get("pct_text") and fx["old"]:
        calc = str(int(100 * (1 - price / fx["old"]) + 1e-6))
        guess = re.sub(r"\D", "?", c["pct_text"][:-1])
        if len(guess) == len(calc) and all(g in ("?", d) for g, d in zip(guess, calc)) and "?" in guess \
                and guess.count("?") < len(guess):
            checks.append(True)
    ref = fx["old"] or base
    if ref and price > ref * 1.001:
        return "bad"
    if fx["nocard"] and price > fx["nocard"] * 1.001:
        return "bad"
    if not checks:
        return "unchecked"
    return "ok" if any(checks) else "bad"


def _shape_fit(digits, shapes):
    if not shapes or len(shapes) != len(digits):
        return None
    for d, got in zip(digits, shapes):
        want = HOLES.get(d)
        if want is None:
            continue
        if not (want == got or want == "c" and len(got) == 1):
            return False
    return True


def _fix69(read, shapes):
    """W pochyłej czcionce OCR myli 9 z 6 („66” zamiast 99): rozstrzyga dziurka u góry albo na dole."""
    if not shapes or len(shapes) != len(read):
        return read
    return "".join(("9" if h == "u" else "6" if h == "l" else d) if d in "69" else d for d, h in zip(read, shapes))


def _candidates(c, fx, unit, pack_text):
    """Ceny, które wynikają z opisu kafelka (procent i cena przed obniżką, cena za N szt., cena za kg)."""
    out = set()
    for n, total in fx["totals"]:
        out.add(round(total / n + 0.0049, 2))
        out.add(round(total / n, 2))
    base = fx["single"] or fx["old"]
    if c.get("plus") and base and len(c["plus"]) == 2:
        a, b = c["plus"]
        v = (a * base + b * 0.01) / (a + b)
        out |= {round(v - 0.004, 2), round(v + 0.004, 2)}
    elif c.get("second") and c.get("pct") and base:
        out.add(round(base * (1 - c["pct"] / 200), 2))
    elif c.get("pct") and (fx["old"] or base):
        ref = fx["old"] if not c.get("multi") else base
        lo, hi = ref * (1 - (c["pct"] + 1) / 100), ref * (1 - c["pct"] / 100)
        out |= {n / 100 for n in range(int(lo * 100) + 1, int(hi * 100 + 1e-6) + 1)}
    k_unit = "100g" if unit == "100ml" else ("kg" if unit == "l" else unit)
    out |= _expected(k_unit, pack_text, fx["multi_ups"] if c.get("multi") else fx["ups"])
    return {round(v, 2) for v in out if v and v > 0}


def _price(rec, page_reads, c, fx, unit, pack_text):
    """Cena z odczytów cenówki: (cena, stan)."""
    n = rec.get("n") or 0
    shapes = rec.get("shapes") or []
    reads = [_fix69(r, shapes) for r in list(rec.get("reads") or []) + page_reads if r]
    vals = []
    for r in reads:
        if n and len(r) != n or len(r) < 3:
            continue
        if _shape_fit(r, shapes) is False:
            continue
        vals.append(T.digits_value(r))
    vals = [round(v, 2) for v in vals if v]
    counts = {}
    for v in vals:
        counts[v] = counts.get(v, 0) + 1
    order = sorted(counts, key=lambda v: -counts[v])
    for v in order:
        if _check(v, unit, pack_text, c, fx) == "ok":
            return v, "ok"
    cands = _candidates(c, fx, unit, pack_text)
    # odczyt różni się od ceny wynikającej z opisu jedną cyfrą
    fixed = {e for e in cands for r in reads if T.lev(re.sub(r"\D", "", r), T.cents(e)) <= 1
             and (not n or len(T.cents(e)) == n) and _shape_fit(T.cents(e), shapes) is not False
             and _check(e, unit, pack_text, c, fx) == "ok"}
    if len(fixed) > 1:
        fixed = {e for e in fixed if T.cents(e).endswith("9")} or fixed
    if len(fixed) == 1:
        return fixed.pop(), "repaired"
    # nic nie odczytane, ale liczba znaków i dziurki w nich pasują do jednej ceny z opisu
    if n and shapes:
        fit = {e for e in cands if len(T.cents(e)) == n and _shape_fit(T.cents(e), shapes)
               and _check(e, unit, pack_text, c, fx) == "ok"}
        if len(fit) > 1:
            fit = {e for e in fit if T.cents(e).endswith("9")}
        if len(fit) == 1 and all(len(s) > 0 for s, d in zip(shapes, T.cents(next(iter(fit)))) if d in "0689"):
            return fit.pop(), "repaired"
    if order:
        v = order[0]
        st = _check(v, unit, pack_text, c, fx)
        if st == "unchecked" and counts[v] >= 2 and _shape_fit(T.cents(v), shapes) is not False:
            return v, "checked"
        return v, st
    return None, "unread"


def _page_days(lines, u, around):
    """Nagłówek strony „tylko 12.12 SOBOTA” – oferty strony tylko w te dni."""
    head = [ln for ln in lines if ln.y1 <= 0.16 * max(l.y1 for l in lines) and ln.h >= 1.3 * u]
    text = " ".join(ln.text for ln in sorted(head, key=lambda ln: (ln.y0, ln.x0)))
    f = T.fold(text)
    if not re.search(r"tylko|" + T.WEEKDAYS, f) or re.search(r"wazna\s*od", f):
        return None
    return T.parse_range(text, around)


def parse_page(raw_lines, page_no, flyer, around, extras):
    """Odczyty cenówek jednej strony. [extras] – page_extras (cenówki odczytane z obrazka)."""
    lines = T.lines_of(raw_lines)
    if not lines or not extras:
        return []
    u = T.unit_height(lines)
    width = max(ln.x1 for ln in lines)
    marks = T.banners(lines, u, width, around)
    whole = _page_days(lines, u, around)
    recs = sorted(extras.get("boxes") or [], key=lambda r: (r["box"][1], r["box"][0]))
    taken, out = set(), []
    prepared = []
    for rec in recs:
        box = rec["box"]
        badge, inside, top = _badge_lines(lines, box, u)
        for ln in badge + inside:
            taken.add(id(ln))
        prepared.append((rec, badge, inside, top))
    for idx, (rec, badge, inside, top) in enumerate(prepared):
        box = rec["box"]
        x0, y0, x1, y1 = box
        block, where = _block_lines(lines, box, top, u, taken, [r["box"] for r in recs if r is not rec])
        if not block:
            continue
        name, brand, details = _split_block(block)
        if not name:
            continue
        for ln in block:
            taken.add(id(ln))
        c = _conds(badge, inside, u)
        if re.search(r"za\s*dw[aie]\s+\d|przy\s*dw[oó]ch", T.fold(" ".join(ln.text for ln in details))):
            c["multi"] = 2  # „11,98 zł za dwa 4-paki” – cena jednego 4-paku przy zakupie dwóch
        w = x1 - x0
        near = [ln for ln in lines if x0 - 0.3 * w <= ln.cx <= x1 + 0.9 * w and y0 <= ln.cy <= y1 + 0.6 * w
                and ln.x1 - ln.x0 <= 1.6 * w]  # bez przypisów u dołu strony
        loyal_text = T.fold(" ".join(ln.text for ln in near + details))
        fx = _facts(" ".join(ln.text for ln in details + inside))
        detail = " ".join(_fix_weight([ln.text for ln in details], fx))
        loyalty = bool(re.search(r"z\s*apk\w*\s*m[oó]j|bez\s*apki", loyal_text))
        unit = _unit(rec, inside)
        pack_text = _join(name) + " " + detail
        page_reads = [re.sub(r"\D", "", ln.text) for ln in inside
                      if re.fullmatch(r"[\d\s,.]+", ln.text) and ln.h >= 2.5 * u]
        price, status = _price(rec, page_reads, c, fx, unit, pack_text)
        if price and unit == "szt":
            detail = " ".join(_fix_weight([ln.text for ln in details], fx, price))
        days = (T.banner_for((x0 + x1) / 2, y0, marks, width) if marks else None) or whole
        out.append(dict(page=page_no, idx=idx, name=_join(name), name_score=min(ln.score for ln in name),
                        brand=brand.text if brand else None, detail=detail, where=where, price=price,
                        status=status, unit=unit, conds=c, facts=fx, loyalty=loyalty, days=days, box=box,
                        reads=rec.get("reads"), n=rec.get("n")))
    return out


# ---------------------------------------------------------------- oferta ----

def _fmt(v):
    return f"{v:.2f}".replace(".", ",")


def to_offer(r, flyer, local_id, default_days):
    """Odczyt ze strony → słownik WebOffer; None, gdy cena niepewna albo to nie jedzenie."""
    if r["status"] not in ("ok", "checked", "repaired") or not r["price"] or r["price"] < 0.1:
        return None
    if r.get("name_score", 1) < MIN_NAME_SCORE:
        return None  # nazwa na kolorowym tle albo zdjęciu – OCR zgaduje litery („zmzzuk za mrożone”)
    if not re.match(r"[A-ZĄĆĘŁŃÓŚŹŻ]", r["name"]):
        return None  # nazwy zaczynają się wielką literą; „ze śliwką i kardamonem” to napis z opakowania
    if r["status"] == "checked" and not (WEIGHT.search(r["detail"]) or r["facts"]["ups"] or r["unit"] in ("kg", "100g")):
        return None  # cena niesprawdzona i bez gramatury – nie wiadomo, czy nazwa należy do tej cenówki
    name = _clean_name(re.sub(r"\*+", "", r["name"]), flyer.get("vocab"))
    if r["brand"]:
        name = nice_brand_name(_clean_name(r["brand"]), name)
    if len(T.letters(name)) < 4:
        return None
    if re.match(r"wszystki|caly asortyment|wybrane", T.fold(name)):
        return None
    cat, food = category_for(None, name)
    if not food or cat is None:
        return None
    c, fx, price, unit = r["conds"], r["facts"], r["price"], r["unit"]
    per100 = unit in ("100g", "100ml")
    k = 10 if per100 else 1
    notes = []
    if per100:
        notes.append(f"cena za 100 {'ml' if unit == '100ml' else 'g'}: {_fmt(price)} zł")
    loyalty = r["loyalty"]
    multi = c["multi"] if c["multi"] and c["multi"] > 1 else None
    old = fx["old"] if fx["old"] and fx["old"] > price + 0.004 else None
    # „6-pak (6 × 1,5 1)” (OCR: l → 1): cena „szt.” to cena jednej butelki, a za paczkę – całej paczki
    pk = MULTIPACK.search(r["detail"])
    pk_item = f"{pk[3]} {'l' if pk[4].lower() in ('l', 'i', '1') else pk[4].lower()}" \
        if pk and int(pk[1]) > 1 and pk[1] == pk[2] else None
    if multi:
        single = fx["single"] or old
        if not fx["single"] and old and re.search(rf"\b{multi}\s*-?\s*pak", T.fold(r["detail"] + " " + c["text"])):
            single = round(old / multi, 2)  # „najniższa cena … – 14,34 zł” dotyczy całego 6-paku
        regular = single if single and single > price + 0.004 else None
        pr = promo("MULTI_BUY", qty=multi, loyalty=loyalty)
        if c["plus"]:
            a, b = c["plus"][:2]
            notes.append(f"{a}+{b} {'gratis' if len(c['plus']) > 2 else 'za 1 gr'} – cena za 1 szt. przy zakupie {multi}")
        elif c["second"] and c["pct"]:
            notes.append(f"drugi produkt {c['pct']}% taniej – cena za 1 szt. przy zakupie {multi}")
        elif pk_item and int(pk[1]) == multi:
            notes.append(f"cena za 1 szt. przy zakupie {multi}-paku ({multi} x {pk_item})")
        else:
            notes.append(f"cena za 1 szt. przy zakupie {multi}")
    else:
        regular = old
        pct = int(100 * (1 - price / old) + 1e-6) if old else c["pct"]
        pr = promo("DISCOUNT", percent=pct or 0, loyalty=loyalty) if (old or pct) else (
            promo("NONE", loyalty=True) if loyalty else None)
    nc = fx["nocard"] if loyalty and fx["nocard"] and fx["nocard"] > price + 0.004 else None
    if loyalty:
        notes.append("z aplikacją Mój Carrefour, Kartą Seniora lub PAYBACK"
                     + (f"; bez nich {_fmt(nc)} zł" if nc else ""))
    lim = re.search(r"limit\D{0,30}?(\d+)\s*(szt|opak|kg|op)", T.fold(r["detail"]))
    if lim:
        notes.append(f"limit {lim[1]} {'kg' if lim[2] == 'kg' else 'opak.' if lim[2].startswith('op') else 'szt.'}")
    if VARIOUS.search(r["detail"]):
        notes.append("różne rodzaje")
    notes.append(f"{flyer['title']}, str. {r['page']}")
    per_kg = unit in ("kg", "l") or per100
    pack = None
    if not per_kg and pk_item:
        pack = pk_item if unit == "szt" else f"{pk[1]} x {pk_item}"
    elif not per_kg:
        d = re.sub(r"\(.*?\)|\d+[,.]\d{2}\s*z[lł].*", " ", r["detail"])
        d = re.sub(r"(\d+(?:,\d+)?\s*(?:g|ml))\s*[x×]\s*(\d+)", r"\2 x \1", d)  # „2 g x 100 torebek”
        m = WEIGHT.search(d)
        pack = re.sub(r"(\d)\s*(g|kg|ml|l|szt\.?)$", r"\1 \2", re.sub(r"\s+", " ", m[0])).replace("–", "-") \
            .replace("×", "x") if m else None
    days = r["days"] or default_days
    return offer(STORE_ID, local_id, name, round(price * k, 2), regular=round(regular * k, 2) if regular else None,
                 promo_=pr, packaging=pack, url=flyer.get("url"), category=cat, per_kg=per_kg,
                 valid_from=days[0].isoformat(), valid_to=days[1].isoformat(), note=" · ".join(notes),
                 non_loyalty=round(nc * k, 2) if nc else None)


# ---------------------------------------------------------------- gazetka ----

def header_days(raw_lines, around):
    """„oferta handlowa ważna od 10.12 do 13.12.2026” z pierwszej strony."""
    text = T.fold(" ".join(ln["text"] for ln in raw_lines))
    m = re.search(r"wazna\s*od\s*(\d{1,2})\.(\d{1,2})(?:\.\d{2,4})?\s*(?:r\.?)?\s*do\s*(\d{1,2})\.(\d{1,2})", text)
    if not m:
        return None
    a = T.closest_year(int(m[1]), int(m[2]), around)
    b = T.closest_year(int(m[3]), int(m[4]), around)
    return (a, b) if a and b and a <= b and (b - a).days <= 31 else None


def nice_title(title):
    """„gazetka carrefour market w sumie od czwartku weekend okazji PiY7qY” → „Carrefour Market: w sumie …”."""
    t = re.sub(r"[-_]+", " ", title).strip()
    t = re.sub(r"^gazetka\s+", "", t, flags=re.I)
    t = re.sub(r"\s+(?=[A-Za-z0-9]{6}$)(?=\S*[A-Z])(?=\S*[a-z0-9])\S+$", "", t)
    m = re.match(r"(carrefour(?:\s+market|\s+express)?)\s+(.*)", t, re.I)
    if m:
        return f"{m[1].title()}: {m[2]}"
    return t[:1].upper() + t[1:]


def flyer_dates(meta, slug, today):
    """Daty z indeksu Gazetek (prawdziwe czyta flyer_offers z pierwszej strony); bez nich – dziś i +6 dni."""
    start = date.fromisoformat(meta["start"]) if meta.get("start") else today
    end = date.fromisoformat(meta["end"]) if meta.get("end") else None
    return start, end or start + timedelta(days=6)


def flyer_offers(pages, flyer):
    """Oferty z całej gazetki. [pages] – kolejne strony {page, lines, image, ocr} albo {page, lines, extras}
    (gazetki.pdf_pages), flyer = {id, title, url, start, end, vocab}."""
    flyer = dict(flyer, title=nice_title(flyer["title"]))
    default_days = (flyer["start"], flyer["end"])
    found = {}
    deals = []
    for pg in pages:
        no = pg["page"]
        if no == 1:
            hd = header_days(pg["lines"], flyer["start"])
            if hd:
                default_days = hd
        deals += D.ocr_page(pg["lines"], no, flyer, STORE_ID, default_days)
        extras = pg.get("extras")
        if extras is None and pg.get("image") is not None:
            extras = page_extras(pg["image"], pg["ocr"])
        for r in parse_page(pg["lines"], no, flyer, default_days[0], extras):
            o = to_offer(r, flyer, f"{flyer['id']}-{no}-{r['idx']}", default_days)
            if not o:
                continue
            key = (T.fold(o["name"]), o["price"])
            if key not in found or (r["status"] == "ok" and found[key][0] != "ok"):
                found[key] = (r["status"], o)
    return [o for _s, o in found.values()] + D.dedupe(deals)
