"""Wspólne narzędzia do gazetek odczytanych przez OCR (strony-obrazki): wiersze tekstu, duże ceny,
pasy z datami i sprawdzanie ceny (cena za kg, procent obniżki, druga próba odczytu).

Zasada: cenę publikujemy tylko wtedy, gdy coś ją potwierdza albo OCR jest jej pewien i drugi odczyt
powiększonej cenówki daje to samo. Lepiej pominąć produkt niż pokazać złą cenę.
"""
import re
import unicodedata
from datetime import date, timedelta

from . import flyertext as ft

WEEKDAYS = r"poniedzia|wtor|srod|czwart|piat|sobot|niedziel"


def fold(text):
    t = unicodedata.normalize("NFKD", text.lower().replace("ł", "l").replace("Ł", "l"))
    return "".join(c for c in t if not unicodedata.combining(c))


class Line:
    __slots__ = ("text", "f", "x0", "y0", "x1", "y1", "score")

    def __init__(self, d):
        self.text = d["text"].strip()
        self.f = fold(self.text)
        self.x0, self.y0, self.x1, self.y1 = d["x0"], d["y0"], d["x1"], d["y1"]
        self.score = d.get("score", 1.0)

    @property
    def h(self):
        return self.y1 - self.y0

    @property
    def w(self):
        return self.x1 - self.x0

    @property
    def cx(self):
        return (self.x0 + self.x1) / 2

    @property
    def cy(self):
        return (self.y0 + self.y1) / 2

    def box(self):
        return dict(x0=self.x0, y0=self.y0, x1=self.x1, y1=self.y1)

    def __repr__(self):
        return f"Line({self.text!r} @{self.x0:.0f},{self.y0:.0f} h{self.h:.0f})"


def lines_of(raw):
    return [Line(d) for d in raw if d.get("text", "").strip()]


def unit_height(lines):
    """Wysokość drobnego druku: dolna ćwiartka wysokości wierszy z literami."""
    hs = sorted(ln.h for ln in lines if sum(c.isalpha() for c in ln.text) >= 3)
    if not hs:
        return 20.0
    return max(8.0, hs[len(hs) // 4])


def letters(text):
    return [c for c in text if c.isalpha()]


def upper_ratio(text):
    ls = letters(text)
    return sum(c.isupper() for c in ls) / len(ls) if ls else 0.0


def num(text):
    return float(text.replace(" ", "").replace(",", "."))


def digits_value(text):
    """„1299” → 12.99, „2 49” → 2.49, „4,99” → 4.99; None, gdy to nie cena."""
    t = re.sub(r"[°*'’`\s]", "", text)
    m = re.fullmatch(r"(\d{1,3})[,.]?(\d{2})", t)
    if not m:
        return None
    return int(m[1]) + int(m[2]) / 100


def pack_kg(text):
    """Waga/objętość opakowania z nazwy („Masło ekstra, 200 g”, „Napój, 2 l”, „4x28 g”)."""
    return ft.pack_kg(text.replace("ml", " ml").replace("  ", " "))


_UP = re.compile(r"(\d+[,.]\d{2})\s*z[lłt]?\.?\s*/\s*(kg|l|i|100\s*g|100\s*ml)\b", re.I)


def unit_prices(text):
    """Ceny jednostkowe z drobnego druku: [(cena za kg lub l, 'kg'|'100g')]."""
    out = []
    for m in _UP.finditer(text):
        v = num(m[1])
        u = m[2].lower().replace(" ", "")
        out.append((v * 10, "100g") if u.startswith("100") else (v, "kg"))
    return out


def expected_prices(unit, packaging_text, ups):
    """Jakie ceny na cenówce zgadzają się z cenami jednostkowymi z opisu."""
    exp = set()
    pk = pack_kg(packaging_text) if unit not in ("kg", "100g") else None
    for v, _ in ups:
        if unit == "kg":
            exp.add(round(v, 2))
        elif unit == "100g":
            exp.add(round(v / 10, 2))
        elif pk:
            exp.add(round(v * pk, 2))
    return exp


_HOLES = {"0": "c", "1": "", "2": "", "3": "", "5": "", "6": "l", "7": "", "8": "ul", "9": "u"}


def shape_ok(digits, shapes):
    """Czy cyfry odczytu pasują do dziurek w znakach na obrazku: True / False / None (nie da się sprawdzić)."""
    best = None
    for holes in shapes or []:
        if len(holes) != len(digits):
            continue
        ok = True
        for d, got in zip(digits, holes):
            want = _HOLES.get(d)
            if want is None:  # „4” bywa otwarta albo zamknięta
                continue
            if want == "c" and len(got) == 1 or want == got:
                continue
            ok = False
            break
        if ok:
            return True
        best = False
    return best


def confirm(first, text, box, check, reread):
    """Cena dużej cenówki i jej stan.

    [first] – pierwszy odczyt (None, gdy OCR zgubił cyfrę), [text] – jego napis, [box] – ramka cenówki,
    [check](cena) → (stan, ceny oczekiwane z ceny jednostkowej), [reread](box) → {reads, shapes} (ocr.Ocr.tag_reads).

    'ok'       – zgadza się z ceną za kg / l albo z procentem obniżki i ceną regularną,
    'checked'  – nie ma czym jej sprawdzić, ale wszystkie odczyty OCR, które pasują do kształtu cyfr, są zgodne,
    'repaired' – jedna cyfra poprawiona tak, że zgadza się z ceną za kg,
    'bad' / 'unchecked' – nie publikujemy."""
    if first is not None:
        status, exp = check(first)
        if status == "ok":
            return first, "ok"
    else:
        _status, exp = check(0.0)
        status = "unchecked"
    more = reread(box) if reread else None
    texts = [re.sub(r"[\s°*]", "", text)] + list((more or {}).get("reads", []))
    shapes = (more or {}).get("shapes", [])
    reads = []
    for t in texts:
        v = digits_value(t)
        if v is None:
            continue
        fit = shape_ok(cents(v), shapes)
        if fit is False:
            continue  # odczyt sprzeczny z kształtem cyfr (np. 6 zamiast 9)
        reads.append((v, fit))
    values = {v for v, _ in reads}
    if len(values) == 1:
        v = values.pop()
        if any(fit for _, fit in reads) or len(reads) >= 3:
            st2, _ = check(v)
            if st2 == "ok":
                return v, "ok"
            if st2 == "unchecked":
                return v, "checked"
    for v, _ in reads:
        st2, _ = check(v)
        if st2 == "ok":
            return v, "ok"
    if exp:
        for v in [x for x in [first] + [v for v, _ in reads] if x is not None]:
            fixed = [e for e in exp if lev(cents(v), cents(e)) <= 1]
            if len(fixed) == 1:
                return fixed[0], "repaired"
    return first, "bad" if status == "bad" else "unchecked"


def close(a, b, tol=0.015):
    return b > 0 and abs(a / b - 1) <= tol


def lev(a, b):
    return ft.lev(a, b)


def cents(v):
    return f"{round(v * 100):d}"


# ------------------------------------------------------------------ daty ----

def closest_year(day, month, around):
    best = None
    for y in (around.year - 1, around.year, around.year + 1):
        try:
            d = date(y, month, day)
        except ValueError:
            continue
        if best is None or abs((d - around).days) < abs((best - around).days):
            best = d
    return best


def parse_range(text, around):
    """„11.12-13.12”, „11-13.12”, „10.12”, „OD 10.12 DO 13.12”, „10-16.12.2026” → (od, do) albo None."""
    f = fold(text)
    m = re.search(r"od\s*(\d{1,2})\.(\d{1,2})(?:\.\d{2,4})?\s*(?:r\.?)?\s*do\s*(\d{1,2})\.(\d{1,2})", f)
    if m:
        a = closest_year(int(m[1]), int(m[2]), around)
        b = closest_year(int(m[3]), int(m[4]), around)
        return (a, b) if a and b and a <= b else None
    m = re.search(r"(?<![\d.])(\d{1,2})(?:\.(\d{1,2}))?\.?\s*[-–]\s*(\d{1,2})\.(\d{1,2})(?:\.(\d{4}))?(?![\d,])", f)
    if m:
        m2 = int(m[4])
        a = closest_year(int(m[1]), int(m[2] or m2), around)
        b = closest_year(int(m[3]), m2, around)
        return (a, b) if a and b and a <= b and (b - a).days <= 31 else None
    m = re.search(r"(?<![\d.,])(\d{1,2})\.(\d{1,2})(?![\d,])", f)
    if m and 1 <= int(m[2]) <= 12:
        d = closest_year(int(m[1]), int(m[2]), around)
        return (d, d) if d else None
    return None


def banners(lines, unit, width, around, min_h=1.6):
    """Pasy z dniami tygodnia i datami („PIĄTEK - NIEDZIELA 11.12-13.12”). Zwraca [{box, days}]."""
    out = []
    used = set()
    for i, ln in enumerate(lines):
        if i in used or ln.h < min_h * unit or not re.search(WEEKDAYS, ln.f):
            continue
        if re.search(r"otwar|czynn|zamkni|handlow", ln.f) or re.match(r"w\s+niedziel", ln.f):
            continue  # „Jesteśmy otwarci w niedzielę 13.12” – informacja, nie okres promocji
        text, box = ln.text, ln.box()
        # data w osobnym wierszu obok albo pod spodem („CZWARTEK-” / „-PIĄTEK” / „10-11.12”)
        for j, o in enumerate(lines):
            if j == i or j in used:
                continue
            same_row = min(o.y1, ln.y1) - max(o.y0, ln.y0) > 0.3 * min(o.h, ln.h) and 0 <= o.x0 - ln.x1 < 6 * ln.h
            below = 0 <= o.y0 - ln.y1 < 1.2 * ln.h and abs(o.x0 - ln.x0) < 2 * ln.h and o.h >= 0.7 * ln.h
            if (same_row or below) and (re.search(r"\d{1,2}\.\d{1,2}", o.f) or re.search(WEEKDAYS, o.f)):
                text += " " + o.text
                box = ft.union(box, o.box())
                used.add(j)
        days = parse_range(text, around)
        if days:
            used.add(i)
            out.append(dict(box=box, days=days, text=text))
    return out


def banner_for(point_x, point_y, marks, width, shelf=0, page_top=0):
    """Pas z datami nad punktem: najpierw najbliższy w tej samej kolumnie (z zapasem ćwierci strony), a gdy go
    nie ma – najbliższy nad punktem w ogóle (w gazetkach Biedronki pas stoi nad jednym produktem, a dotyczy
    całego rzędu albo całej strony)."""
    column, anywhere = None, None
    for b in marks:
        bx = b["box"]
        if bx["y1"] > point_y + 2:
            continue
        dy = point_y - bx["y1"]
        pad = 0.25 * width
        if bx["x0"] - pad <= point_x <= bx["x1"] + pad:
            inside = bx["x0"] - 10 <= point_x <= bx["x1"] + 10
            key = (not inside, dy)
            if column is None or key < column[0]:
                column = (key, b)
        if anywhere is None or dy < anywhere[0]:
            anywhere = (dy, b)
    best = column or anywhere
    return best[1]["days"] if best else None


def default_days(start, end, today):
    """Okres gazetki: z indeksu albo od daty z tytułu przez 7 dni."""
    s = start or today
    e = end or (s + timedelta(days=6))
    return s, e
