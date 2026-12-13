"""Auchan – oferty z gazetek w PDF (strony to obrazki, tekst odczytuje OCR).

Pliki PDF zbiera osobny program do wydania „auchan” w repozytorium Gazetki (gazetki.py je pobiera).
Cenówka Auchan ma stałą budowę, więc zaczynamy od dużej ceny i czytamy jej otoczenie:

    [44% TANIEJ] [Z KARTĄ SKARBONKA 57% TANIEJ] [50% TANIEJ! DRUGI PRODUKT] [34% TANIEJ PRZY ZAKUPIE 2] [SUPERCENA]
                  6,98*                 cena sprzed obniżki (albo najniższa z 30 dni) w prawym górnym rogu
    [ 4⁹⁹ ] opak.                       duża cena, jednostka pod groszami
    cena za 1 szt. przy zakupie 2 szt.
    * Najniższa cena z 30 dni przed obniżką.
    Nazwa produktu (1–3 wiersze)        pod cenówką albo na lewo od niej (wtedy wyrównana do prawej)
    250 g, kraj pochodzenia: Polska (19,96 zł/kg)          cena jednostkowa – sprawdzamy nią dużą cenę
    cena przy zakupie 1 szt. – 19,97 zł / cena bez karty – 3,99 zł

Pasy „CZWARTEK-PIĄTEK 10-11.12” zawężają daty ofert pod nimi. Cenówki bez ceny („2+1 ZA 1 ZŁ”, „2+1 GRATIS”,
„trzeci najtańszy za 1 grosz”) pomijamy – nie wiadomo, ile kosztuje jedna sztuka.
"""
import re
from datetime import date, timedelta

from . import deals as D
from . import tiles as T
from .biedronka import _clean_name
from .model import category_for, offer, promo

STORE_ID = "auchan"
PARSER_VERSION = 5  # 5: cena bez karty (nonLoyaltyPrice); 4: wypunktowania i strony z AGD; 3: alkohol; 2: promocje bez ceny
SKIP_FLYER = re.compile(r"^(?!.*alkohol).*katalog|zabawk|przemys|non.?food|ogr[oó]d|elektro|"
                        r"zabawki|prezenty", re.I)

TAG_MIN = 2.8   # duża cena: co najmniej tyle wysokości drobnego druku
# przypisy pod cenówką (OCR myli litery: „Ceno sprzed”, „zostosowonia”)
# znacznik listy („• Pojemność 20 l”, „● Obudowa ze stali”, „- Lekki”) – opis techniczny, nigdy nazwa produktu
BULLET = re.compile(r"^\s*(?:[•●·▪◦‣∙]|[-–—](?=\s))")
# strona z AGD/RTV („Moc 1400 W”, „Odkurzacz bezworkowy”, „Obudowa ze stali nierdzewnej”) – nie ma na niej jedzenia
TECH = re.compile(r"\b\d+\s*w\b|\bmoc\b|akumulator|odkurzacz|mikrofal|ekspres|blender|zelazk|golark|suszark|maszynk|"
                  r"wyciskark|frytkownic|lokowk|\bagd\b|funkcj|obudow|stali nierdzewnej|\bled\b|\bbpa\b|ladowan")
FOOT = re.compile(r"cen[aoey] sprzed|sprzed pierwsz|z[ao]st[ao]sow|najni[zs]|z 30 dni|30 dni przed|przed obni|"
                  r"^obnizk|regulamin|szczegoly limitu|zdjecie|sztucznej inteligencji")
MULTI_BELOW = re.compile(r"przy\s*zakupie\s*(\d+)")
UNIT = re.compile(r"^(kg|100\s*g|100\s*ml|szt\.?|opak\.?|op\.?|peczek|pecz\.?|l|kpl\.?|komplet|para|zestaw|"
                  r"1\s*kg|1\s*l|tacka|siatka|doniczka|bukiet)$")
# wiersz opisu (nie nazwy): waga, pochodzenie, cena jednostkowa, ceny przy zakupie …
DETAIL = re.compile(r"^(\(|\d|ok\.?\s*\d|kraj|dzia[lt]|rozne|wybran|luzem|odmian|w zalezn|danej|cena|klasa|kalib|"
                    r"w siatce|na wage|limit|\*|[-–−]\s*\d|sr\.|wym|pojemn|smaki|smak\b|rodzaj|wariant|"
                    r"produkt dost|oferta|w plastrach|w kawalku|krojon|mrozon\w* \d)|z[lt]\s*/\s*(kg|l|100|szt)|"
                    r"\d\s*(g|kg|ml|l)\b.*\(")
BADGE = re.compile(r"taniej|supercena|produkt\s*polski|^polski$|^produkt$|z\s*karta|skarbonk|drugi|zakup[il]e|miksuj|"
                   r"dowolnie|gratis|nowosc|duze\s*owoce|^hit$|super\s*cen|za\s*grosz|za\s*1\s*z")
WEIGHT = re.compile(r"(?:ok\.\s*)?(\d+\s*[x×]\s*)?\d+(?:,\d+)?(?:\s*[-–]\s*\d+(?:,\d+)?)?\s*(?:g|kg|ml|l|szt\.?)(?![\w/])")
VARIOUS = re.compile(r"r[oó][zż]ne\s+(rodzaje|smaki|warianty|gatunki)|wybrane\s+rodzaje", re.I)


# ------------------------------------------------------------- cenówki ----

def _beside(big, lines, pattern):
    """Mały napis tuż na prawo od górnej części dużych cyfr („99” groszy, „zł”)."""
    H = big.h
    for c in lines:
        if c is big or not (0.2 * H <= c.h <= 0.85 * H):
            continue
        if -0.5 * H <= c.x0 - big.x1 <= 0.5 * H and -0.35 * H <= c.y0 - big.y0 <= 0.45 * H \
                and re.fullmatch(pattern, c.f.replace(" ", "")):
            return c
    return None


def _is_percent(ln, lines):
    """Liczba z plakietki „44% TANIEJ”, z której OCR zgubił znak %."""
    H = ln.h
    for c in lines:
        if c is ln or not re.search(r"taniej|^%", c.f):
            continue
        right = -0.2 * H <= c.x0 - ln.x1 <= 0.6 * H and min(c.y1, ln.y1) - max(c.y0, ln.y0) > 0.2 * min(c.h, H)
        under = -0.1 * H <= c.y0 - ln.y1 <= 0.6 * H and min(c.x1, ln.x1) - max(c.x0, ln.x0) > 0
        if right or under:
            return True
    return False


def _tags(lines, u):
    """Duże ceny: „499”, „14 98”, „10” + małe „99”, „6” + „zł/szt.”; „69” (zgubiona cyfra) – cena do ustalenia."""
    tags, taken = [], set()
    for i, ln in enumerate(lines):
        if id(ln) in taken or ln.h < TAG_MIN * u or "+" in ln.text:
            continue
        t = re.sub(r"[\s°*'’`]", "", ln.text)
        if "%" in t:
            # „1395%”, „499%” – OCR dokleja znak do ceny; prawdziwy procent ma najwyżej 2 cyfry
            if not re.fullmatch(r"\d{3,5}%", t):
                continue
            t = t[:-1]
        if not re.fullmatch(r"\d{1,5}", t) or _is_percent(ln, lines):
            continue
        line, price, whole = ln, None, False
        if len(t) <= 2:
            c = _beside(ln, lines, r"\d{2,3}[*°]?")
            cents = re.sub(r"\D", "", c.text) if c else ""
            if len(cents) == 3:  # „39” + „999” – OCR wziął ostatnią cyfrę złotówek do groszy
                c, cents = (c, cents[1:]) if c.x0 < ln.x1 - 0.15 * ln.h else (None, "")
            z = None if c else _beside(ln, lines, r"z[lł]\.?(/.*)?")
            if c:
                line = T.Line(dict(text=t + cents, x0=min(ln.x0, c.x0), y0=min(ln.y0, c.y0),
                                   x1=max(ln.x1, c.x1), y1=max(ln.y1, c.y1), score=min(ln.score, c.score)))
                price = T.digits_value(line.text)
                taken.add(id(c))
            elif z:
                price, whole = float(t), True
                taken.add(id(z))
            elif len(t) != 2:
                continue
        else:
            price = T.digits_value(t)
            if price is None:
                continue
        taken.add(id(ln))
        price = round(price, 2) if price is not None else None
        tags.append(dict(line=line, price=price, whole=whole, score=ln.score))
    return tags


def _old_price(tag, lines):
    """„6,98*” – cena sprzed obniżki w prawym górnym rogu cenówki."""
    tl = tag["line"]
    H = tl.h
    best = None
    for ln in lines:
        m = re.fullmatch(r"(\d{1,3}[,.]\d{2})\s*[*°]?", ln.f.replace(" ", ""))
        if not m or ln.h > 0.45 * H:
            continue
        if tl.y0 - 0.5 * H <= ln.cy <= tl.y0 + 0.4 * H and tl.x1 - 0.8 * H <= ln.x1 <= tl.x1 + 1.1 * H \
                and ln.x0 >= tl.x0 + 0.2 * tl.w:
            d = abs(ln.x1 - tl.x1) + abs(ln.cy - tl.y0)
            if best is None or d < best[0]:
                best = (d, ln)
    return (T.num(re.sub(r"[*°]", "", best[1].f.replace(".", ","))), best[1]) if best else (None, None)


def _unit(tag, lines):
    tl = tag["line"]
    H = tl.h
    for ln in lines:
        f = ln.f.replace(" ", "")
        if tag["whole"]:
            f = re.sub(r"^z[lł]\.?/", "", f)
        if ln.h > 0.55 * H or not UNIT.match(f):
            continue
        if tl.cx - 0.15 * H <= ln.cx <= tl.x1 + 0.9 * H and tl.y0 + 0.3 * H <= ln.cy <= tl.y1 + 0.45 * H:
            if f.startswith("100"):
                return "100ml" if f.endswith("ml") else "100g", ln
            if f in ("kg", "1kg"):
                return "kg", ln
            if f in ("l", "1l"):
                return "l", ln
            return "szt", ln
    return None, None


def _above(tag, tags, lines, skip):
    """Plakietki nad cenówką (procent, karta, „drugi produkt”, „przy zakupie N”)."""
    tl = tag["line"]
    H = tl.h
    top = tl.y0 - 1.9 * H
    for o in tags:
        ol = o["line"]
        if o is not tag and ol.y1 <= tl.y0 and min(ol.x1, tl.x1) - max(ol.x0, tl.x0) > 0:
            top = max(top, ol.y1 + 0.2 * ol.h)
    return [ln for ln in lines if ln not in skip and ln is not tl and ln.y0 >= top - 1 and ln.y1 <= tl.y0 + 0.35 * H
            and tl.x0 - 0.6 * H <= ln.cx <= tl.x1 + 1.0 * H]


def _conds(above, near_below, H):
    c = dict(pct=None, loyalty=False, second=False, multi=None, supercena=False)
    pcts = []
    for ln in above:
        f = ln.f
        upper = T.upper_ratio(ln.text) >= 0.6
        for m in re.finditer(r"(\d{1,2})\s*%", f):
            if ln.h >= 0.2 * H and not re.search(r"t[lł]\.|tluszcz|kakao|miesa|soku", f):
                pcts.append((ln.y1, int(m[1])))
        if re.fullmatch(r"\d{2}", f.strip()) and ln.h >= 0.5 * H:  # „44” + „TANIEJ” pod spodem
            pcts.append((ln.y1, int(f.strip())))
        if upper and re.search(r"z\s*kart", f) or "skarbonk" in f:
            c["loyalty"] = True
        if upper and re.search(r"drugi", f):
            c["second"] = True
        m = re.search(r"przy\s*zakupie\s*(\d+)", f)
        if m and upper:
            c["multi"] = int(m[1])
        if "supercena" in f.replace(" ", ""):
            c["supercena"] = True
    if pcts:
        c["pct"] = max(pcts)[1]  # najbliżej cenówki
    for ln in near_below:
        m = MULTI_BELOW.search(ln.f)
        if m and re.search(r"cena\s*za\s*1|^przy", ln.f):
            c["multi"] = c["multi"] or int(m[1])
    if c["second"]:
        c["multi"] = c["multi"] or 2
    return c


# --------------------------------------------------------------- nazwa ----

def _name_start(ln, H, u):
    if ln.h > 1.7 * u or len(T.letters(ln.text)) < 3:
        return False
    if BULLET.match(ln.text):
        return False
    if FOOT.search(ln.f) or BADGE.search(ln.f) or DETAIL.search(ln.f) or UNIT.match(ln.f.replace(" ", "")):
        return False
    if T.upper_ratio(ln.text) >= 0.75 and len(T.letters(ln.text)) >= 4:
        return False  # napis z opakowania albo plakietka – nazwy Auchan pisze zwykłymi literami
    if re.search(T.WEEKDAYS, ln.f) and re.search(r"\d{1,2}\.\d{1,2}", ln.f):
        return False
    return True


def _block(start, pool, align):
    """Nazwa od wiersza [start] i opis pod nią: kolejne wiersze wyrównane do lewej (albo do prawej)."""
    name, details = [start], []
    last = start
    for ln in sorted(pool, key=lambda ln: (ln.y0, ln.x0)):
        if ln.y0 <= last.y0 + 0.3 * last.h or ln is start:
            continue
        gap = ln.y0 - last.y1
        if gap > 0.9 * last.h:
            break
        if align == "left":
            ok = abs(ln.x0 - start.x0) <= 1.2 * start.h or start.x0 - 0.5 * start.h <= ln.x0 <= start.x1
        elif align == "right":
            ok = abs(ln.x1 - start.x1) <= 2.2 * start.h
        else:  # na lewo od cenówki: wiersze wyrównane do prawej albo do lewej
            ok = abs(ln.x1 - start.x1) <= 2.2 * start.h or abs(ln.x0 - start.x0) <= 0.8 * start.h
        if not ok:
            continue
        if ln.h > 1.6 * start.h:
            break
        if not details and not DETAIL.search(ln.f) and not FOOT.search(ln.f) and not BADGE.search(ln.f) \
                and not BULLET.match(ln.text) and len(T.letters(ln.text)) >= 2:
            name.append(ln)
        else:
            if BADGE.search(ln.f) and T.upper_ratio(ln.text) >= 0.6:
                break  # plakietka następnego produktu
            details.append(ln)
        last = ln
    return name, details


def _find_name(tag, lines, tags, u, used):
    """Nazwa pod cenówką (wyrównana do jej lewego albo prawego brzegu), na lewo od niej (wyrównana do prawej
    albo do lewej) albo na prawo od niej."""
    tl = tag["line"]
    H = tl.h
    bottom = tl.y1 + 2.0 * H
    for o in tags:
        ol = o["line"]
        if o is not tag and ol.y0 > tl.y1 and min(ol.x1, tl.x1 + 2 * H) - max(ol.x0, tl.x0 - 2 * H) > 0:
            bottom = min(bottom, ol.y0 - 0.9 * ol.h)
    free = [ln for ln in lines if id(ln) not in used and ln is not tl]
    below = sorted((ln for ln in free if tl.y1 - 0.4 * H <= ln.y0 <= bottom), key=lambda ln: (ln.y0, ln.x0))
    for ln in below:
        if tl.x0 - 0.8 * H <= ln.x0 <= tl.x0 + 0.6 * H:
            align = "left"
        elif tl.x1 - 0.4 * H <= ln.x1 <= tl.x1 + 0.7 * H and ln.x0 < tl.x0:
            align = "right"
        else:
            continue
        if _name_start(ln, H, u):
            pool = [o for o in free if o.y0 > ln.y0 and o.y0 <= ln.y1 + 4 * H]
            name, details = _block(ln, pool, align)
            return name, details, "below"
    left = sorted((ln for ln in free if tl.x0 - 2.2 * H <= ln.x1 <= tl.x0 + 0.15 * H
                   and tl.y0 - 0.35 * H <= ln.y0 <= tl.y1 - 0.15 * H and ln.x0 > tl.x0 - 5 * H),
                  key=lambda ln: (ln.y0, -ln.x1))
    for ln in left:
        if _name_start(ln, H, u):
            pool = [o for o in free if o.y0 > ln.y0 and o.y0 <= ln.y1 + 4 * H and o.x1 <= tl.x0 + 0.3 * H]
            name, details = _block(ln, pool, "side")
            return name, details, "left"
    right = sorted((ln for ln in free if tl.x1 - 0.2 * H <= ln.x0 <= tl.x1 + 1.6 * H
                    and tl.y0 - 0.3 * H <= ln.y0 <= tl.y1 - 0.1 * H), key=lambda ln: (ln.y0, ln.x0))
    for ln in right:
        if _name_start(ln, H, u):
            pool = [o for o in free if o.y0 > ln.y0 and o.y0 <= ln.y1 + 4 * H and o.x0 >= tl.x1 - 0.3 * H]
            name, details = _block(ln, pool, "left")
            return name, details, "right"
    return None, None, None


# ------------------------------------------------------- sprawdzanie ----

def _each_price(text):
    """„cena za 2 szt. – 29,96 zł” → [(2, 29.96)]."""
    out = []
    for m in re.finditer(r"cena\s*za\s*(\d+)\s*(?:szt|opak|op|kg|l)\.?\s*[-–−]?\s*(\d+[,.]\d{2})\s*z", text):
        if int(m[1]) > 1:
            out.append((int(m[1]), T.num(m[2].replace(".", ","))))
    return out


def _single_price(text):
    """„cena przy zakupie 1 szt. – 19,97 zł” → 19.97."""
    m = re.search(r"przy\s*zakupie\s*1\s*(?:szt|opak|op|kg|l)\.?\s*[-–−]?\s*(\d+[,.]\d{2})\s*z", text)
    # „cena za 1 szt. – 11,95 zł (68,29 zł/kg)” – bez „przy zakupie”
    m = m or re.search(r"cena\s*za\s*1\s*(?:szt|opak|op)\.?\s*[-–−]\s*(\d+[,.]\d{2})\s*z", text)
    return T.num(m[1].replace(".", ",")) if m else None


def _no_card_price(text):
    m = re.search(r"cena\s*bez\s*karty\s*[-–−]?\s*(\d+[,.]\d{2})\s*z", text)
    return T.num(m[1].replace(".", ",")) if m else None


def _check(price, unit, name, text, c, old):
    """'ok' – cenę potwierdza cena jednostkowa, „cena za 2 szt.” albo procent; 'bad' – coś jej przeczy."""
    f = T.fold(text)
    ups = T.unit_prices(f.replace("zt", "zl"))
    ups += [(v * 10, "100g") for v in _range_low(f)]
    k_unit = "100g" if unit == "100ml" else ("kg" if unit == "l" else unit)
    exp = T.expected_prices(k_unit, name + " " + text, ups)
    extra = _extra_expected(f, T.fold(name) + " " + f) if k_unit not in ("kg", "100g") else set()
    exp = set(exp) | extra
    checks = []
    if exp:
        checks.append(any(T.close(price, e) for e in exp))
    for n, total in _each_price(f):
        checks.append(abs(price * n - total) <= 0.011 * n)
    if old and c.get("pct"):
        pct = c["pct"] / 100
        if c.get("second"):
            checks.append(abs(price - old * (1 - pct / 2)) <= 0.02 * old)
        else:
            checks.append(-0.006 <= (1 - price / old) - pct <= 0.015)
    if old and price > old * 1.001:
        return "bad", exp
    if not checks:
        return "unchecked", exp
    return ("ok" if any(checks) else "bad"), exp


def _repair(reads, shapes, c, old):
    """Cena, z której OCR zgubił albo dodał cyfrę („69” zamiast „6,99”, „4949” zamiast „4,94”): Auchan zaokrągla
    procent obniżki w dół, więc cena sprzed obniżki i procent wyznaczają wąski przedział. Bierzemy cenę z tego
    przedziału, która różni się od odczytu jedną cyfrą i pasuje do kształtu cyfr; przy kilku – tę z 9 na końcu."""
    if not old or not c.get("pct"):
        return None
    pct = c["pct"] / 100
    if c.get("second"):
        lo, hi = old * (1 - pct / 2) - 0.015, old * (1 - pct / 2) + 0.01
    else:
        lo, hi = old * (1 - pct - 0.01), old * (1 - pct) + 0.005
    digits = {re.sub(r"\D", "", t) for t in reads}
    digits.discard("")
    ok = []
    for n in range(max(1, int(lo * 100)), int(hi * 100) + 2):
        p = n / 100
        if not lo <= p <= hi:
            continue
        cs = T.cents(p)
        if any(T.lev(d, cs) <= 1 for d in digits) and T.shape_ok(cs, shapes) is not False:
            ok.append(p)
    if len(ok) > 1:
        ok = [p for p in ok if T.cents(p).endswith("9")]
    return ok[0] if len(ok) == 1 else None


def _extra_expected(f, pack_text):
    """Ceny z „cena za 1 kg przy zakupie 2 szt. – 34,17 zł” (przy 175 g: 5,98) i z zakresów gramatur
    „360-420 g … (2,64-2,26 zł/100 g)” (9,50 albo 9,49)."""
    exp = set()
    pk = T.pack_kg(pack_text)
    for m in re.finditer(r"cena za 1 (?:kg|l) przy zakupie \d+ \S+\s*[-–−]\s*(\d+,\d{2})", f):
        if pk:
            exp.add(round(T.num(m[1]) * pk, 2))
    r = re.search(r"(\d+)\s*[-–]\s*(\d+)\s*(?:g|ml)\b", f)
    u = re.search(r"(\d+,\d{2})\s*[-–]\s*(\d+,\d{2})\s*z[lt]\s*/\s*100", f)
    if r and u:
        exp.add(round(int(r[1]) * T.num(u[1]) / 100, 2))
        exp.add(round(int(r[2]) * T.num(u[2]) / 100, 2))
    return exp


def _range_low(f):
    """„(5,99-4,99 zł/100 g)” – pierwsza z dwóch cen jednostkowych (dla mniejszego opakowania)."""
    return [T.num(m[1]) for m in re.finditer(r"(\d+,\d{2})\s*[-–]\s*\d+,\d{2}\s*z[lt]\s*/\s*100", f)]


# ---------------------------------------------------------------- strona ----

def _legend_page(lines, u):
    """Strona z numerowanymi produktami („Na wagę”: ①–⑥ na zdjęciach, nazwy w legendzie na dole) – nazwy nie stoją
    przy cenach, więc nie da się ich bezpiecznie połączyć; pomijamy taką stronę."""
    found = set()
    for m in lines:
        t = m.text.strip()
        if not re.fullmatch(r"[1-9]", t) or not 0.7 * u <= m.h <= 2.5 * u:
            continue
        for n in lines:
            if n is not m and m.x1 <= n.x0 <= m.x1 + 3 * m.h and abs(n.cy - m.cy) <= 0.5 * m.h \
                    and re.match(r"[A-ZĄĆĘŁŃÓŚŹŻ][a-ząćęłńóśźż]", n.text.strip()):
                found.add(t)
                break
    return len(found) >= 3


def _appliance_page(lines):
    """Strona z AGD/RTV: wiele wypunktowanych cech i słów technicznych (moc w W, odkurzacz, obudowa…)."""
    bullets = sum(1 for ln in lines if BULLET.match(ln.text) and len(T.letters(ln.text)) >= 4)
    tech = sum(1 for ln in lines if TECH.search(ln.f))
    return bullets >= 4 and tech >= 5


def parse_page(raw_lines, page_no, flyer, around, reread=None):
    """Odczyty cenówek z jednej strony. [reread](box) → {reads, shapes} drugiego odczytu cenówki."""
    lines = T.lines_of(raw_lines)
    if not lines:
        return []
    u = T.unit_height(lines)
    if _legend_page(lines, u) or _appliance_page(lines):
        return []
    width = max(ln.x1 for ln in lines)
    marks = T.banners(lines, u, width, around)
    tags = sorted(_tags(lines, u), key=lambda t: (t["line"].y0, t["line"].x0))
    out, used = [], set()
    infos = []
    for tag in tags:
        old, old_ln = _old_price(tag, lines)
        unit, unit_ln = _unit(tag, lines)
        tag.update(old=old, unit=unit, skip=[x for x in (old_ln, unit_ln) if x])
        for x in tag["skip"]:
            used.add(id(x))
    for idx, tag in enumerate(tags):
        tl = tag["line"]
        H = tl.h
        name, details, where = _find_name(tag, lines, tags, u, used)
        if not name:
            continue
        for ln in name + details:
            used.add(id(ln))
        near_below = [ln for ln in lines if tl.y1 - 0.4 * H <= ln.y0 <= tl.y1 + 1.0 * H
                      and tl.x0 - 0.8 * H <= ln.cx <= tl.x1 + 0.8 * H]
        c = _conds(_above(tag, tags, lines, tag["skip"]), near_below, H)
        raw_name = re.sub(r"(\w)-\s+-?(?=\w)", r"\1-", " ".join(ln.text for ln in name)).strip(" ,.*")
        text = " ".join(ln.text for ln in sorted({id(x): x for x in near_below + details if x not in name}.values(),
                                                  key=lambda x: (x.y0, x.x0)))
        detail = " ".join(ln.text for ln in details)
        days = T.banner_for(tl.cx, tl.y0, marks, width) if marks else None
        res = dict(page=page_no, idx=idx, name=raw_name, where=where, price=tag["price"], unit=tag["unit"],
                   old=tag["old"], conds=c, days=days, detail=detail, text=text, box=tl.box(), status="")
        seen = []

        def again(box, _r=reread):
            more = _r(box) if _r else None
            seen.append(more or {})
            return more

        res["price"], res["status"] = T.confirm(
            tag["price"], tl.text, tl.box(),
            lambda v, _u=tag["unit"], _n=raw_name, _t=text, _c=c, _o=tag["old"]: _check(v, _u, _n, _t, _c, _o),
            None if tag["whole"] else again)
        if res["status"] not in ("ok", "checked", "repaired"):
            reads = [tl.text] + [t for m in seen for t in m.get("reads", [])]
            fixed = _repair(reads, [h for m in seen for h in m.get("shapes", [])], c, tag["old"])
            if fixed:
                res["price"], res["status"] = fixed, "repaired"
        if tag["whole"] and res["status"] == "unchecked" and tag["price"]:
            res["status"] = "checked"  # „6 zł” – cyfra jest jedna, OCR jej nie pomyli z inną ceną
        infos.append(res)
    return infos


# ---------------------------------------------------------------- oferta ----

def _fmt(v):
    return f"{v:.2f}".replace(".", ",")


def _split_name(raw):
    """„Brzuszki łososia wędzone, 150 g” → nazwa bez wagi (waga trafia do opisu)."""
    m = re.search(r",?\s*(?:ok\.\s*)?\d+(?:,\d+)?\s*(?:x\s*\d+\s*)?(?:g|kg|ml|l)\b.*$", raw)
    if m and m.start() > 3:
        return raw[:m.start()], raw[m.start():].strip(" ,")
    return raw, ""


def to_offer(r, flyer, local_id, default_days):
    """Odczyt ze strony → słownik WebOffer; None, gdy cena niepewna albo to nie jedzenie."""
    if r["status"] not in ("ok", "checked", "repaired") or not r["price"] or r["price"] < 0.1:
        return None
    if BULLET.match(r["name"]) or re.search(r"[•●▪◦]", r["name"]):
        return None  # wypunktowane cechy sprzętu, a nie nazwa
    raw, extra = _split_name(r["name"])
    name = _clean_name(raw, flyer.get("vocab"))
    if len(T.letters(name)) < 4:
        return None
    if re.match(r"wszystki|caly asortyment|wybrane", T.fold(name)):
        return None
    cat, food = category_for(None, name)
    if not food or cat is None:
        return None
    c, price, unit = r["conds"], r["price"], r["unit"]
    text = r["text"]
    detail = (extra + " " + r["detail"]).strip()
    old = r["old"] if r["old"] and r["old"] > price + 0.004 else None
    per100 = unit in ("100g", "100ml")
    k = 10 if per100 else 1
    notes = []
    if per100:
        notes.append(f"cena za 100 {'ml' if unit == '100ml' else 'g'}: {_fmt(price)} zł")
    loyalty = c["loyalty"]
    multi = c["multi"] if c["multi"] and c["multi"] > 1 else None
    if multi:
        single = _single_price(T.fold(text))
        regular = single if single and single > price else old
        pr = promo("MULTI_BUY", qty=multi, loyalty=loyalty)
        if c["second"] and c["pct"]:
            notes.append(f"drugi produkt {c['pct']}% taniej – cena za 1 szt. przy zakupie {multi}")
        else:
            notes.append(f"cena za 1 szt. przy zakupie {multi}")
    else:
        regular = old
        pct = c["pct"]
        if old:
            calc = 100 * (1 - price / old)
            if pct is None or abs(pct - calc) > 1.5:
                pct = int(calc + 0.5)
        pr = promo("DISCOUNT", percent=pct or 0, loyalty=loyalty) if (old or pct) else (
            promo("NONE", loyalty=True) if loyalty else None)
    nc = _no_card_price(T.fold(text)) if loyalty else None
    if loyalty:
        notes.append("z kartą Skarbonka" + (f"; bez karty {_fmt(nc)} zł" if nc else "")
                     + (f" za 100 {'ml' if unit == '100ml' else 'g'}" if nc and per100 else ""))
    lim = re.search(r"limit\D{0,30}?(\d+)\s*(szt|opak|kg|op)", T.fold(text))
    if lim:
        notes.append(f"limit {lim[1]} {'kg' if lim[2] == 'kg' else 'opak.' if lim[2].startswith('op') else 'szt.'}")
    if VARIOUS.search(detail):
        notes.append("różne rodzaje")
    notes.append(f"{flyer['title']}, str. {r['page']}")
    per_kg = unit in ("kg", "l") or per100
    pack = None
    if not per_kg:
        m = WEIGHT.search(re.sub(r"\(.*?\)", " ", detail))
        pack = re.sub(r"(\d)\s*(g|kg|ml|l|szt\.?)$", r"\1 \2", re.sub(r"\s+", " ", m[0])).replace("–", "-").replace("×", "x") \
            if m else None
    days = r["days"] or default_days
    return offer(STORE_ID, local_id, name, round(price * k, 2), regular=round(regular * k, 2) if regular else None,
                 promo_=pr, packaging=pack, url=flyer.get("url"), category=cat, per_kg=per_kg,
                 valid_from=days[0].isoformat(), valid_to=days[1].isoformat(), note=" · ".join(notes),
                 non_loyalty=round(nc * k, 2) if nc else None)


def flyer_dates(meta, slug, today):
    """Daty z indeksu Gazetek; bez nich – z nazwy pliku („2026-12-10_…”) i +6 dni."""
    start = date.fromisoformat(meta["start"]) if meta.get("start") else None
    end = date.fromisoformat(meta["end"]) if meta.get("end") else None
    if start is None:
        m = re.match(r"(\d{4})-(\d{2})-(\d{2})", slug)
        start = date(int(m[1]), int(m[2]), int(m[3])) if m else today
    return start, end or start + timedelta(days=6)


def flyer_offers(pages, flyer):
    """Oferty z całej gazetki. [pages] – kolejne strony {page, lines, reread} (gazetki.pdf_pages),
    flyer = {id, title, url, start, end, vocab}."""
    default_days = (flyer["start"], flyer["end"])
    found = {}
    deals = []
    for pg in pages:
        no = pg["page"]
        deals += D.ocr_page(pg["lines"], no, flyer, STORE_ID, default_days)
        for r in parse_page(pg["lines"], no, flyer, flyer["start"], pg.get("reread")):
            o = to_offer(r, flyer, f"{flyer['id']}-{no}-{r['idx']}", default_days)
            if not o:
                continue
            key = (T.fold(o["name"]), o["price"])
            if key not in found or (r["status"] == "ok" and found[key][0] != "ok"):
                found[key] = (r["status"], o)
    return [o for _s, o in found.values()] + D.dedupe(deals)
