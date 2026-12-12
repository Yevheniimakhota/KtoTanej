"""Wspólne narzędzia do gazetek z warstwą tekstu PDF (Lidl, Aldi): bloki nazw, pasy z datami, sprawdzanie ceny
ceną za kg / l, przydział nazw do cenówek i budowa oferty.

Blok nazwy to kolumna wierszy wyrównanych do lewej: [MARKA] / nazwa (większy druk) / opis (mniejszy druk:
gramatura, cena za kg, cena sprzed obniżki, limit). Cenówki szuka moduł sieci; tu łączymy je z blokami
(najbliższy blok, a gdy cena za kg z opisu zgadza się z ceną – prawie na pewno).
"""
import re
from datetime import date, timedelta

from . import flyertext as F
from . import kaufland as K
from . import tiles as T
from .model import FRUIT_VEG, category_for, offer, promo

DATE = re.compile(r"(?<![\d,])(\d{1,2})\.(\d{1,2})(?:\.(\d{4}))?(?![\d,])")
DAY_WORD = re.compile(r"\b(od|do|tylko|pon|wt|śr|sr|czw|pt|pi[aą]t|sob|niedz|poniedzia|wtor|środ|sobot|niedziel)", re.I)
UNIT_PRICE = re.compile(r"(100\s*g|100\s*ml|1\s*kg|1\s*l)\s*=\s*(\d+,\d{2})", re.I)
REGULAR = re.compile(r"(?:poza\s+promocj\w*|przed\s+obni[zż]k\w*|cena\s+regularna)\s*:?\s*"
                     r"(?:(1\s*kg|100\s*g|1\s*l|100\s*ml)\s*=\s*)?(\d+,\d{2})\s*(?:zł\s*)?"
                     r"(?:/\s*(100\s*g|kg|szt|opak|l|op|pusz|but)\w*\.?)?", re.I)
OLD_PART = re.compile(r"\*?\s*(najni[zż]sza\s+cena|cena\s+przed\s+obni|cena\s+poza\s+promocj|cena\s+regularna)", re.I)
FOOTNOTE = re.compile(r"^\*|najni[zż]sza cena|cena regularna|sprzed pierwszej|przed obni[zż]k|nowa cena|^regularna$|"
                      r"twoje|^nisk|^ceny$|^ie$|^ce$|^ny$|lista produkt|nutri|wi[eę]cej na|produkty prezentowane|"
                      r"^taniej|przy zakupie|aktywuj|kupon|miksuj|dowolnie|gratis|kup wi[eę]cej|zapłać|^mniej$|"
                      r"na co drugi|^produkt$|cena za co drug|wygenerowano|tylko w aldi|wybieram|uwielbiam|"
                      r"cena poza promocj|szczeg[oó][lł]y promocji|jeste[sś]my otwarci|godziny otwarcia|^supercena|"
                      r"^a[zż]\s+\d|^nowo[sś][cć]|^\d+\s+pralin|sprawdzili[sś]my|w lidlu koszyk|to wychodzi|"
                      r"artyku[lł] jest dost[eę]pny|chroni[cć] przed|^\+\s*kaucja", re.I)
VARIOUS = re.compile(r"r[oó][zż]ne\s+(rodzaje|smaki|warianty|gatunki)|wybrane\s+rodzaje", re.I)


def page_segs(page):
    return [s for ws in page["lines"] for s in K.segments(ws)]


def h(s):
    return s["y1"] - s["y0"]


# ------------------------------------------------------------- bloki ----

def text_blocks(segs, min_h=6.5, max_h=19.5):
    """Kolumny wierszy z literami wyrównane do lewej, jeden pod drugim."""
    cand = sorted((s for s in segs if min_h <= h(s) <= max_h and len(T.letters(s["text"])) >= 1),
                  key=lambda s: (s["y0"], s["x0"]))
    blocks = []
    for s in cand:
        best = None
        for b in blocks:
            last = b[-1]
            if abs(s["x0"] - b[0]["x0"]) > 1.6:
                continue
            gap = s["y0"] - last["y1"]
            if -0.45 * h(last) <= gap <= 0.75 * min(h(last), h(s)) + 0.5 and s["y0"] > last["y0"] + 0.4 * h(last):
                if best is None or gap < best[0]:
                    best = (gap, b)
        if best:
            best[1].append(s)
        else:
            blocks.append([s])
    return blocks


def split_block(lines):
    """[MARKA] + nazwa (najwyższe wiersze od góry) + opis. None, gdy to nie produkt (przypis, plakietka)."""
    named = [ln for ln in lines if len(T.letters(ln["text"])) >= 2]
    if not named:
        return None
    top_h = max(h(ln) for ln in named)
    brand, name, detail = [], [], []
    for ln in lines:
        if not name and not detail and h(ln) < top_h - 0.7 and K._upper(ln["text"]) and len(T.letters(ln["text"])) >= 2:
            brand.append(ln)
        elif not detail and h(ln) >= top_h - 0.7:
            name.append(ln)
        else:
            detail.append(ln)
    if not name:
        return None
    lead = 0
    while lead < len(name) - 1 and K._upper(name[lead]["text"]):
        lead += 1
    if lead and not brand:  # Lidl: marka wersalikami tej samej wielkości co nazwa; dwa wiersze – plakietka
        brand, name = (name[:1] if lead == 1 else []), name[lead:]
    text = " ".join(ln["text"] for ln in name)
    if not any(re.search(r"\d|\bkg\b|luzem|\bszt", ln["text"], re.I) for ln in detail):
        return None  # plakietka („Supercena”, „Gotowe do pieczenia”) – produkt ma zawsze gramaturę albo cenę za kg
    if FOOTNOTE.search(text) or len(T.letters(text)) < 3 or (DATE.search(text) and DAY_WORD.search(text)):
        return None
    return dict(brand=" ".join(ln["text"] for ln in brand), name=text,
                detail=" ".join(ln["text"] for ln in detail), lines=lines,
                box=F.union(*lines), name_box=F.union(*name))


def blocks_of(segs, **kw):
    out = []
    for lines in text_blocks(segs, **kw):
        b = split_block(lines)
        if b:
            out.append(b)
    return out


# ------------------------------------------------------------- daty ----

def banners(segs, around, end, min_h=13):
    """Pasy z datami („Od czwartku, 10.12 do 13.12”, „Tylko w piątek, 11.12”, „pon. 7.12 – niedz. 13.12”)."""
    out = []
    for s in segs:
        if h(s) < min_h:
            continue
        t = s["text"]
        ds = DATE.findall(t)
        if not ds or not (DAY_WORD.search(t) or re.search(r"\d\s*[–-]\s*\d", t)):
            continue
        try:
            days = [T.closest_year(int(d), int(m), around) for d, m, _y in ds]
        except ValueError:
            continue
        if None in days:
            continue
        if len(days) >= 2:
            a, b = days[0], days[-1]
        elif re.search(r"\bod\b", t, re.I):
            a, b = days[0], max(days[0], end)
        else:
            a = b = days[0]
        if re.match(r"\s*do\b", t, re.I) and len(days) == 1:
            prev = [o for o in out if abs(o["x0"] - s["x0"]) < 6 and 0 <= s["y0"] - o["y"] + 0.5 * h(s) <= 1.2 * h(s)]
            if prev and prev[-1]["days"][0] <= days[0]:
                prev[-1]["days"] = (prev[-1]["days"][0], days[0])
                prev[-1]["y"] = s["y1"]
            continue
        if a <= b and (b - a).days <= 31:
            out.append(dict(y=s["y1"], x0=s["x0"], x1=s["x1"], days=(a, b)))
    return out


def days_for(box, marks, default):
    """Najbliższy pas z datą nad cenówką: najpierw tuż nad nią w jej kolumnie (plakietka „Od czw., 10.12 do ndz.,
    13.12” nad ceną), potem najbliższy, a pasy z innej kolumny liczą się jak dalsze."""
    above = [m for m in marks if m["y"] <= box["y0"] + 2]
    if not above:
        return default
    over = lambda m: m["x0"] <= box["x1"] + 20 and m["x1"] >= box["x0"] - 20
    col = [m for m in above if over(m) and box["y0"] - m["y"] < 120]
    if col:
        return max(col, key=lambda m: m["y"])["days"]
    # pas sekcji bywa z prawej („NIE PRZEGAP … czw. 10.12 – niedz. 13.12”) – inna kolumna kosztuje 100 pt;
    # plakietki kolumny po lewej („od śr. 9.12” nad piżamą) nie dotyczą cenówek obok
    cand = [m for m in above if over(m) or m["x0"] >= box["x1"] - 20] or above
    return min(cand, key=lambda m: box["y0"] - m["y"] + (0 if over(m) else 100))["days"]


# ------------------------------------------------------- sprawdzanie ----

def current_part(detail):
    """Opis bez części o cenie sprzed obniżki („* cena przed obniżką: 1 kg = 4,99”)."""
    m = OLD_PART.search(detail)
    return detail[:m.start()] if m else detail


def unit_prices(detail):
    """„100 g = 3,39”, „(1 kg = 19,90)”, „1 L = 16,41” → ceny za kg / l (tylko obecne, nie sprzed obniżki)."""
    out = []
    for m in UNIT_PRICE.finditer(current_part(detail)):
        k = 10 if m[1].replace(" ", "").startswith("100") else 1
        out.append(K._num(m[2]) * k)
    return out


PIECE = re.compile(r"\b1\s*szt\.?\s*=\s*(\d+,\d{2})")
COUNT = re.compile(r"\b(\d+)\s*szt\b")
BY_WEIGHT = re.compile(r"luzem|na wag[ęe]|cena za (1 )?kg|cena za 100 ?g|za kg\b|ok\.\s*\d", re.I)


def check(price, detail, old=None):
    """(zgodność, jednostka): True/False/None i 'kg' (cena za kg/l), '100g' albo None (za sztukę).
    [old] – cena sprzed obniżki z cenówki: zgodna z ceną sprzed obniżki z opisu też potwierdza parę."""
    ups = unit_prices(detail)
    reg, _u = regular_price(detail)
    if old and reg and abs(old - reg) < 0.005 and price < old:
        same = True
    else:
        same = None
    if not ups:
        # „opak. 10 szt. (1 szt. = 1,15)”
        cur = current_part(detail)
        piece = PIECE.search(cur)
        counts = [int(n) for n in COUNT.findall(cur) if int(n) > 1]
        if piece and counts:
            u = K._num(piece[1])
            if any(abs(price / n - u) <= 0.006 + 0.01 * u for n in counts):
                return True, None
            return (True if same else False), None
        return same, None
    packs = [p for p in K.pack_kg(detail) if p]
    # cena za kg / 100 g tylko bez gramatury albo na wagę – inaczej „1 kg = 19,95” przy 200 g potwierdzałoby
    # cenówkę „19,99” (albo „1,99” jako cenę za 100 g)
    by_weight = not packs or BY_WEIGHT.search(detail)
    for u in ups:
        if any(abs(price / p / u - 1) <= 0.015 for p in packs):
            return True, None
        if not by_weight:
            continue
        if abs(price / u - 1) <= 0.015:
            return True, "kg"
        if abs(price * 10 / u - 1) <= 0.015:
            return True, "100g"
    return (True if same else False), None


def assign(blocks, tags, limit=150):
    """Nazwa ↔ cenówka: najmniejsza suma odległości; para potwierdzona ceną za kg prawie nic nie kosztuje."""
    n = len(blocks) + len(tags)
    if not n:
        return {}
    cost = [[F.UNMATCHED] * n for _ in range(n)]
    for bi, b in enumerate(blocks):
        for ti, t in enumerate(tags):
            d = F.gap(b["name_box"], t["box"])
            ok, _u = check(t.get("check") or t["price"], b["detail"], t.get("old"))
            if d > (1.6 * limit if ok else limit):  # długi opis (Lidl Plus) – cena daleko pod nazwą
                cost[bi][ti] = F.FORBIDDEN
                continue
            cost[bi][ti] = d * 0.05 if ok else d + (120 if ok is False else 0)
    for i in range(len(blocks), n):
        for j in range(len(tags), n):
            cost[i][j] = 0.0
    res = F.hungarian(cost)
    return {bi: res[bi] for bi in range(len(blocks)) if res[bi] < len(tags) and cost[bi][res[bi]] < F.FORBIDDEN}


def regular_price(detail):
    """Cena sprzed obniżki / poza promocją z opisu: (cena, jednostka) – jednostka '100g', 'kg' albo None."""
    m = REGULAR.search(detail)
    if not m:
        return None, None
    unit = (m[1] or m[3] or "").replace(" ", "").lower()
    return K._num(m[2]), ("100g" if unit in ("100g", "100ml") else "kg" if unit in ("kg", "l", "1kg", "1l") else None)


# ------------------------------------------------------------- oferta ----

def _fmt(v):
    return f"{v:.2f}".replace(".", ",")


def nice_brand_name(brand, name):
    """„SONDEY” + „Marmoladki kruche …” → „Marmoladki kruche … Sondey”."""
    name = re.sub(r"\s+", " ", name).strip(" ,*")
    name = name[:1].upper() + name[1:]
    if not brand:
        return name
    b = re.sub(r"\s+", " ", brand).strip(" ,*")
    if b.isupper():
        b = " ".join(w.capitalize() if len(w) > 3 or not w.isalpha() else w.upper() if len(w) <= 3 else w
                     for w in b.split())
        b = re.sub(r"(?<=/)(\w)", lambda m: m[1].upper(), b)
    if T.fold(b) in T.fold(name):
        return name
    return f"{name} {b}"


def build_offer(store, flyer, local_id, name, price, detail, days, *, regular=None, unit=None, pr=None, notes=(),
                page=None):
    """Słownik WebOffer albo None (nie jedzenie, brak gramatury – raczej towar przemysłowy)."""
    cat, food = category_for(None, name)
    if not food or cat is None:
        return None
    if not (unit or K.pack_kg(detail) or unit_prices(detail) or re.search(r"\b\d+\s*szt", detail)
            or (cat == FRUIT_VEG and re.search(r"\bsztuka\b", detail))):
        return None  # jedzenie ma gramaturę albo cenę za kg; bez nich to zwykle towar przemysłowy (owoce – na sztuki)
    notes = list(notes)
    per100 = unit == "100g"
    k = 10 if per100 else 1
    if per100:
        notes.insert(0, f"cena za 100 g: {_fmt(price)} zł")
    if VARIOUS.search(detail) and "różne rodzaje" not in notes:
        notes.append("różne rodzaje")
    if page:
        notes.append(f"{flyer['title']}, str. {page}")
    pack = None
    if not unit:
        d = re.sub(r"\(.*?\)|\d+\s*(g|ml|kg|l)\s*=\s*\d+,\d{2}", " ", detail, flags=re.I)
        m = re.search(r"(\d+\s*x\s*)?\d+(?:,\d+)?(?:\s*[-–/]\s*\d+(?:,\d+)?)*\s*(?:g|kg|ml|l|L|szt\.?)(?![\w=])", d)
        pack = re.sub(r"\s+", " ", m[0]).replace("–", "-").replace(" L", " l") if m else None
    return offer(store, local_id, name, round(price * k, 2), regular=round(regular * k, 2) if regular else None,
                 promo_=pr, packaging=pack, url=flyer.get("url"), category=cat, per_kg=bool(unit),
                 valid_from=days[0].isoformat(), valid_to=days[1].isoformat(), note=" · ".join(notes))


def discount(price, regular, loyalty=False):
    if regular and regular > price + 0.004:
        # Lidl i Aldi zaokrąglają procent w dół (12,99 zamiast 24,80 → „-47%”)
        return promo("DISCOUNT", percent=int(100 * (1 - price / regular) + 1e-6), loyalty=loyalty)
    return promo("NONE", loyalty=True) if loyalty else None


EVERYDAY = re.compile(r"ka[zż]dego[ _-]+dnia|codzienn", re.I)  # stałe ceny, gazetka bez daty końca


def flyer_dates(meta, slug, today):
    """Daty z indeksu Gazetek; bez nich – z nazwy pliku („2026-12-10_…”) i +6 dni. Gazetka ze stałymi cenami
    („Każdego dnia tanio”) nie ma daty końca, a indeks podaje wtedy koniec = początek – też +6 dni."""
    start = date.fromisoformat(meta["start"]) if meta.get("start") else None
    end = date.fromisoformat(meta["end"]) if meta.get("end") else None
    if start is None:
        m = re.match(r"(\d{4})-(\d{2})-(\d{2})", slug)
        start = date(int(m[1]), int(m[2]), int(m[3])) if m else today
    if end is not None and end <= start and EVERYDAY.search(f"{meta.get('title') or ''} {slug}"):
        end = None
    return start, end or start + timedelta(days=6)


def dedupe(offers):
    found = {}
    for o in offers:
        key = (T.fold(o["name"]), o["price"], o.get("validFrom"))
        found.setdefault(key, o)
    return list(found.values())


def _words(name):
    return {w for w in re.findall(r"[a-z0-9]+", T.fold(name)) if len(w) >= 3 or w.isdigit()}


def same_offer(a, b):
    """Ta sama promocja ze strony sieci i z gazetki (strona: „LAY'S Chipsy zielona cebulka”, gazetka: „Chipsy
    zielona cebulka Lay's”), w tych samych dniach: ta sama cena i co najmniej połowa wspólnych słów nazwy albo
    prawie ta sama nazwa i wspólna cena (strona podaje „drugi -50%” przy cenie regularnej, gazetka – średnią)."""
    if (a.get("validFrom") or "") > (b.get("validTo") or "9999") or (b.get("validFrom") or "") > (a.get("validTo") or "9999"):
        return False
    wa, wb = _words(a["name"]), _words(b["name"])
    if not wa or not wb:
        return False
    common = len(wa & wb) / min(len(wa), len(wb))
    if abs(a["price"] - b["price"]) < 0.005:
        return common >= 0.5
    prices = lambda o: {round(p, 2) for p in (o["price"], o.get("regularPrice")) if p}
    return len(wa & wb) / max(len(wa), len(wb)) >= 0.75 and bool(prices(a) & prices(b))


def merge_with_web(web, flyer):
    """Oferty ze strony sieci (mają zdjęcia i linki) i z gazetki – oferty z gazetki tylko te, których nie ma na stronie."""
    return list(web) + [o for o in flyer if not any(same_offer(o, w) for w in web)]
