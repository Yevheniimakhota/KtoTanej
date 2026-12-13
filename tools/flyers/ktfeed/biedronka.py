"""Biedronka – oferty z gazetek w PDF (strony to obrazki, tekst odczytuje OCR).

Pliki PDF zbiera osobny program do wydania „biedronka” w repozytorium Gazetki (gazetki.py je pobiera).
Każdy produkt w gazetce Biedronki ma tę samą budowę, więc zaczynamy od dużej ceny i czytamy jej otoczenie:

    [Z KARTĄ LUB APKĄ  MOJA]             cena z kartą / aplikacją Moja Biedronka
    [47% TANIEJ] [PRZY ZAKUPIE 3] [KAŻDA Z 3 SZTUK] [DRUGI 50% TANIEJ] [1+1 GRATIS]
    [ 12⁹⁹ ] /kg                         duża cena (grosze małe), jednostka obok
    [OFERTA OD 10.12 DO 13.12]
    Nazwa produktu (1–3 wiersze)
    24,90 zł/kg                          cena jednostkowa – sprawdzamy nią dużą cenę
    [Cena za 1 kg przed obniżką/poza promocją: 24,90]
    Limit dzienny 3 opak. na kartę MB.

Cenówki bez ceny („2+1 GRATIS”, „DRUGI ZA 1 zł”) mają nazwę wersalikami obok i cenę regularną w ramce –
z niej liczymy cenę promocyjną. „Wszystkie produkty marki X” bez ceny pomijamy.
"""
import re
import unicodedata
from datetime import timedelta

from . import deals as D
from . import tiles as T
from .model import category_for, offer, packaging_from_name, promo
from .stokrotka import nice_name

STORE_ID = "biedronka"
PARSER_VERSION = 4  # 4: czystsze nazwy promocji bez ceny; 3: promocje bez ceny (deals)
SKIP_FLYER = re.compile(r"alkohol|toast|piwn|winn|barek|home|biek|przemys", re.I)
ALCOHOL = re.compile(r"\b(piwo|piwa|wino|wina|wodka|whisky|likier|brandy|gin|rum|prosecco|szampan|nalewka|cydr|"
                     r"radler|lager|koniak|cognac|tequila|aperitif|vermouth|wermut)\b")

TAG_MIN = 3.0          # duża cena: co najmniej tyle wysokości drobnego druku
NAME_GAP = 1.3         # nazwa zaczyna się najdalej tyle wysokości cenówki pod nią
FENCE = re.compile(r"limit|oferta\s*dost|grafika|rabat\s*zost|zdjecie|produkt\s*dost")
DETAIL = re.compile(r"z[lłt]\s*/|/\s*(kg|100|szt|l\b)|c[eo]n[aeo]\s*z[aeo]|przed\s*obni|poza\s*promoc|limit|"
                    r"oferta\s*dost|mieszaj|dowolnie|najt|tansz|grafika|rabat|^\d+[,.]\d{2}|gratis\b|na\s*karte|"
                    r"produkt\s*z[aoe]\b|najnizsz|30\s*dni")
BADGE = re.compile(r"z\s*kart|^lub$|^apk|^moja$|aplikac|tylko\s*z|taniej|zakupie|^przy$|kazda|^drugi|gratis|^oferta$|"
                   r"^od\s*\d|mega\s*paka|^\d+\s*%|^super|produkt\s*polski|^polski$|^produkt$|^mrozon|^nowosc|^hit|^biedronka$|"
                   r"supercena|mieszaj|dowolnie|^[\d\s+%-]+$")
UNIT = re.compile(r"^[/l1i|\\]?\s*(kg|100\s*g|szt|opak|l)\.?$|^(100)\s*/?\s*g?$")
OFFER_DATES = re.compile(r"od\s*\d{1,2}\.\d{1,2}\s*do\s*\d{1,2}\.\d{1,2}")
OLD_BOX = re.compile(r"c[eo]n[aeo]\s*z[aeo]\s*(1\s*)?(szt|opak|kg|100\s*g|l|1kg|1l)")


def _tags(lines, u):
    """Duże cenówki: cena („1299”, „2 49”, „9” + „99”), „N+M” (gratis) albo „N zł” (drugi za N zł).

    Cena, z której OCR zgubił cyfrę („99” zamiast „9,99”), też jest cenówką – bez ceny; ustali ją drugi odczyt."""
    tags = []
    taken = set()
    for i, ln in enumerate(lines):
        if i in taken or ln.h < 2.6 * u:
            continue
        t = re.sub(r"[\s°*]", "", ln.text)
        if re.fullmatch(r"\d", t):  # „9” + małe „99” obok
            for j, c in enumerate(lines):
                if j in taken or j == i or not re.fullmatch(r"\d{2}", c.text.strip()):
                    continue
                if (0.3 * ln.h <= c.h <= 0.95 * ln.h and -0.3 * ln.h <= c.x0 - ln.x1 <= 0.4 * ln.h
                        and -0.3 * ln.h <= c.y0 - ln.y0 <= 0.4 * ln.h):
                    box = T.Line(dict(text=t + c.text.strip(), x0=min(ln.x0, c.x0), y0=min(ln.y0, c.y0),
                                      x1=max(ln.x1, c.x1), y1=max(ln.y1, c.y1), score=min(ln.score, c.score)))
                    tags.append(dict(kind="price", price=T.digits_value(box.text), line=box, score=box.score))
                    taken.update((i, j))
                    break
            continue
        if ln.h < TAG_MIN * u:
            continue
        v = T.digits_value(t)
        if v is not None and len(re.sub(r"\D", "", t)) in (3, 4, 5):
            tags.append(dict(kind="price", price=v, line=ln, score=ln.score))
            taken.add(i)
            continue
        if re.fullmatch(r"\d{2}", t):
            tags.append(dict(kind="price", price=None, line=ln, score=ln.score))
            taken.add(i)
            continue
        m = re.fullmatch(r"(\d{1,2})\+(\d{1,2})", t)
        if m and 0 < int(m[1]) <= 20 and 0 < int(m[2]) <= 20:
            tags.append(dict(kind="gratis", qty=int(m[1]), free=int(m[2]), price=None, line=ln, score=ln.score))
            taken.add(i)
            continue
        m = re.fullmatch(r"(\d{1,2})z[lłt]?\.?", t.lower())
        if m and 1 <= int(m[1]) <= 20:
            tags.append(dict(kind="second", second=int(m[1]), price=None, line=ln, score=ln.score))
            taken.add(i)
            continue
    return tags


def _region(lines, tag, tags, u):
    """Wiersze nad cenówką (warunki), obok niej (jednostka) i pod nią (daty, nazwa, opis)."""
    tl = tag["line"]
    H = tl.h
    others = [o["line"] for o in tags if o is not tag]
    # górna granica: koniec poprzedniego produktu w tej samej kolumnie
    top = tl.y0 - 3.6 * H
    for ln in lines:
        if ln.y1 <= tl.y0 and tl.x0 - 1.2 * H <= ln.cx <= tl.x1 + 1.2 * H and FENCE.search(ln.f):
            top = max(top, ln.y1)
    for o in others:
        if o.y1 <= tl.y0 and min(o.x1, tl.x1) - max(o.x0, tl.x0) > 0:
            top = max(top, o.y1)
    above = [ln for ln in lines if top - 1 <= ln.y0 and ln.y1 <= tl.y0 + 0.45 * H
             and tl.x0 - 1.0 * H <= ln.cx <= tl.x1 + 1.0 * H and ln is not tl]
    # dolna granica: następna cenówka w tej kolumnie
    bottom = tl.y1 + 6 * H
    for o in others:
        if o.y0 >= tl.y1 and min(o.x1, tl.x1) - max(o.x0, tl.x0) > 0:
            bottom = min(bottom, o.y0 - 0.2 * H)
    below = sorted((ln for ln in lines if tl.y1 - 0.35 * H <= ln.y0 <= bottom and ln is not tl
                    and tl.x0 - 1.0 * H <= ln.x0 <= tl.x1 + 0.8 * H), key=lambda ln: (ln.y0, ln.x0))
    unit = None
    for ln in lines:
        if ln.h < 0.7 * H and UNIT.match(ln.f.replace(" ", "")) and tl.x1 - 1.0 * H <= ln.cx <= tl.x1 + 1.6 * H \
                and tl.y0 <= ln.cy <= tl.y1 + 0.6 * H:
            m = UNIT.match(ln.f.replace(" ", ""))
            unit = "100g" if m[2] else m[1].replace(" ", "")
            break
    return above, below, unit, top


def _name_block(cands, start, H):
    """Nazwa od wiersza [start]: kolejne wiersze tuż pod spodem, wyrównane do lewej, bez drobnego druku."""
    block = [start]
    for ln in cands:
        if ln.y0 <= block[-1].y0 or ln in block:
            continue
        last = block[-1]
        if ln.y0 - last.y1 > 0.8 * last.h or abs(ln.x0 - block[0].x0) > 0.6 * H:
            if ln.y0 - last.y1 > 0.8 * last.h:
                break
            continue
        if DETAIL.search(ln.f) or BADGE.search(ln.f) or FENCE.search(ln.f):
            break
        block.append(ln)
    return block


def _is_text(ln, H):
    if re.search(T.WEEKDAYS, ln.f) and re.search(r"\d{1,2}\.\d{1,2}", ln.f):
        return False  # pas z datą
    return (ln.h <= 0.8 * H and len(T.letters(ln.text)) >= 3 and not BADGE.search(ln.f) and not DETAIL.search(ln.f)
            and not FENCE.search(ln.f) and not OFFER_DATES.search(ln.f) and not UNIT.match(ln.f.replace(" ", "")))


def _name_below(tag, below):
    """Nazwa pod cenówką: pierwszy wiersz z literami tuż pod nią (po plakietce „OFERTA OD …” i jednostce)."""
    tl = tag["line"]
    H = tl.h
    start_limit = tl.y1 + NAME_GAP * H
    for ln in below:
        if ln.h > 0.75 * H:
            continue
        if BADGE.search(ln.f) or UNIT.match(ln.f.replace(" ", "")) or OFFER_DATES.search(ln.f):
            start_limit = max(start_limit, ln.y1 + 0.6 * H)
            continue
        if ln.y0 > start_limit:
            break
        if _is_text(ln, H) and abs(ln.x0 - tl.x0) <= 1.0 * H:
            return _name_block(below, ln, H)
    return None


def _name_right(tag, lines, top):
    """Nazwa obok cenówki: wiersze zaczynające się tuż na prawo od niej (także obok plakietek nad nią)."""
    tl = tag["line"]
    H = tl.h
    cands = sorted((ln for ln in lines if tl.x1 - 0.3 * H <= ln.x0 <= tl.x1 + 1.0 * H
                    and max(top, tl.y0 - 1.6 * H) - 2 <= ln.y0 <= tl.y1 + 0.3 * H), key=lambda ln: (ln.y0, ln.x0))
    for ln in cands:
        if _is_text(ln, H):
            pool = sorted((o for o in lines if o.x0 >= ln.x0 - 0.6 * H and o.y0 > ln.y0), key=lambda o: (o.y0, o.x0))
            return _name_block(pool, ln, H)
    return None


def _name_under_badge(tag, below, lines, u):
    """„2+2 GRATIS” / „DRUGI ZA 1 zł”: nazwa zaczyna się tuż pod plakietką, równo z jej lewym brzegiem."""
    tl = tag["line"]
    H = tl.h
    bottom = tl.y1
    for ln in below:  # „GRATIS” pod „2+2”
        if ln.f.strip() == "gratis" and ln.h >= 1.3 * u and ln.y0 <= bottom + 0.5 * H:
            bottom = max(bottom, ln.y1)
    for ln in below:
        if ln.y0 < bottom - 0.3 * H or ln.y0 > bottom + 1.6 * u:
            continue
        if _is_text(ln, H) and abs(ln.x0 - tl.x0) <= 1.2 * u + 0.15 * H:
            return _name_block(below, ln, H)
    return None


def _name_right_title(tag, lines, top):
    """Tytuł wersalikami na prawo od plakietki („KAWA ZIARNISTA TCHIBO EXCLUSIVE, 1 KG”)."""
    block = _name_right(tag, lines, top)
    if block and T.upper_ratio(block[0].text) >= 0.7:
        return block
    return None


def _find_name(tag, below, lines, top, u):
    """Nazwa produktu. Cenówki z ceną mają ją zwykle pod spodem, „1+1 GRATIS” i „DRUGI ZA 1 zł” – pod plakietką
    albo wersalikami obok niej."""
    if tag["kind"] == "price":
        order = ((_name_below, (tag, below), "below"), (_name_right, (tag, lines, top), "right"))
    else:
        order = ((_name_under_badge, (tag, below, lines, u), "below"), (_name_right_title, (tag, lines, top), "right"))
    for fn, args, where in order:
        block = fn(*args)
        if block:
            return block, where
    return None, None


def _details(name_block, lines, tag, where):
    """Drobny druk pod nazwą (cena jednostkowa, cena regularna w ramce, limit). Przy nazwie obok cenówki
    ramka z ceną regularną bywa pod cenówką, na wysokości nazwy."""
    H = tag["line"].h
    first = name_block[0]
    last = name_block[-1]
    x0 = min(first.x0, tag["line"].x0) - 0.3 * H
    x1 = max(max(ln.x1 for ln in name_block), tag["line"].x1) + 1.0 * H
    start = last.y1 - 0.5 * last.h
    if where == "right":
        start = min(start, max(tag["line"].y1 - 0.2 * H, first.y0))
    out = [ln for ln in lines if start <= ln.y0 <= last.y1 + 3.4 * H and x0 <= ln.cx <= x1
           and ln not in name_block and ln is not tag["line"]]
    out.sort(key=lambda ln: (ln.y0, ln.x0))
    # tylko do pierwszego „Limit …” albo następnej nazwy (duży odstęp)
    res = []
    for ln in out:
        if ln.h > 0.6 * H or OFFER_DATES.search(ln.f) or re.search(r"taniej|^oferta$|zakupie|z\s*karta|^gratis$", ln.f):
            break  # następny produkt
        res.append(ln)
        if "limit" in ln.f:
            break
    return res


def _old_price(details):
    """Cena regularna z ramki „Cena za 1 szt. przed obniżką/poza promocją: 5,99” i jej podstawa."""
    box = next((ln for ln in details if OLD_BOX.search(ln.f.replace(" ", " "))), None)
    if box is None:
        box = next((ln for ln in details if re.search(r"przed\s*obni|poza\s*promoc", ln.f)), None)
    if box is None:
        return None, None
    m = OLD_BOX.search(box.f)
    basis = m[2].replace(" ", "") if m else "szt"
    basis = {"1kg": "kg", "1l": "l"}.get(basis, basis)
    nums = [ln for ln in details if re.fullmatch(r"\d{1,3}[,.]\d{2}", ln.text.strip())
            and box.y0 - 1.5 * box.h <= ln.y0 <= box.y1 + 2.8 * box.h and ln.x0 >= box.x0 + 0.5 * box.w]
    if not nums:
        return None, basis
    main = max(nums, key=lambda ln: (ln.h, -ln.y0))
    return T.num(main.text), basis


def _conds(above, below, tag):
    text = " ".join(ln.f for ln in sorted(above, key=lambda ln: (ln.y0, ln.x0)))
    near = " ".join(ln.f for ln in below[:4])
    c = {}
    c["loyalty"] = bool(re.search(r"kart|apk|aplikac|moja", text))
    m = re.search(r"(\d{1,2})\s*%\s*tanie", text)
    if m:
        c["pct"] = int(m[1])
        c["second_pct"] = bool(re.search(r"drugi\D{0,12}" + m[1] + r"\s*%", text) or re.search(r"drugi", text))
    m = re.search(r"zakupie\s*(\d{1,2})", text) or re.search(r"kazda\s*z\s*(\d{1,2})", text + " " + near)
    if m and int(m[1]) > 1:
        c["multi"] = int(m[1])
    m = re.search(r"(\d{1,2})\s*\+\s*(\d{1,2})\s*gratis", text)
    if m:
        c["gratis"] = (int(m[1]), int(m[2]))
    if re.search(r"drugi\s*za", text):
        c["second_for"] = 1.0
    if re.search(r"minimum|nawet|do\s*-?\d+\s*%", text):
        c["vague"] = True
    return c


def _offer_days(tag, above, below, marks, width, around, page_top):
    for ln in above + below[:6]:
        if OFFER_DATES.search(ln.f):
            d = T.parse_range(ln.f, around)
            if d:
                return d
    return T.banner_for(tag["line"].cx, tag["line"].y0, marks, width, shelf=4 * tag["line"].h, page_top=page_top)


def _check(price, unit, name, details, c, old):
    """'ok' – cena potwierdzona (cena jednostkowa albo procent), 'bad' – sprzeczna, 'unchecked' – nie ma czym."""
    text = " ".join(ln.text for ln in details)
    ups = T.unit_prices(text)
    exp = T.expected_prices(unit, name + " " + text, ups)
    checks = []
    if exp:
        checks.append(any(T.close(price, e) for e in exp))
    if old and c.get("pct"):
        pct = c["pct"] / 100
        if c.get("second_pct") and not c.get("multi") or c.get("second_pct") and c.get("multi") == 2:
            checks.append(abs(price - old * (1 - pct / 2)) <= 0.025 * old)
        else:
            checks.append(abs((1 - price / old) - pct) <= 0.015)
    if old and price > old * 1.001:
        return "bad", exp
    if not checks:
        return "unchecked", exp
    return ("ok" if any(checks) else "bad"), exp


def parse_page(raw_lines, page_no, flyer, around, reread=None):
    """Odczyty cenówek z jednej strony. [reread](box) → {reads, shapes} drugiego odczytu cenówki (ocr.Ocr.tag_reads)."""
    lines = T.lines_of(raw_lines)
    if not lines:
        return []
    u = T.unit_height(lines)
    width = max(ln.x1 for ln in lines)
    marks = T.banners(lines, u, width, around)
    page_top = 0.08 * max(ln.y1 for ln in lines)  # pas na samej górze strony dotyczy całej strony
    tags = _tags(lines, u)
    out = []
    for idx, tag in enumerate(sorted(tags, key=lambda t: (t["line"].y0, t["line"].x0))):
        above, below, unit, top = _region(lines, tag, tags, u)
        c = _conds(above, below, tag)
        block, where = _find_name(tag, below, lines, top, u)
        if not block:
            continue
        raw_name = " ".join(ln.text for ln in block).strip(" ,.*")
        details = _details(block, lines, tag, where)
        if tag["kind"] == "price" and not packaging_from_name(raw_name):
            raw_name = _with_amount(raw_name, details, tag["price"])
        old, basis = _old_price(details)
        days = _offer_days(tag, above, below, marks, width, around, page_top)
        res = dict(page=page_no, idx=idx, name=raw_name, where=where, kind=tag["kind"], price=tag["price"],
                   unit=unit, old=old, basis=basis, conds=c, days=days, status="",
                   detail=" ".join(ln.text for ln in details), box=tag["line"].box(), score=tag["score"],
                   qty=tag.get("qty"), free=tag.get("free"), second=tag.get("second"))
        if tag["kind"] == "price":
            res["price"], res["status"] = _confirm(tag, unit, raw_name, details, c, _old_same_unit(old, basis, unit),
                                                   reread)
        out.append(res)
    return out


def _with_amount(name, details, price):
    """„Woda źródlana Żywiec Zdrój” + wiersz „1,75 Í:” (OCR zgubił „l”) → „…, 1,75 l”, gdy zgadza się
    cena za litr / kg z opisu („1,14 zł/l”). Bez gramatury nie da się porównać ceny za litr z innymi sklepami."""
    if not price:
        return name
    text = " ".join(ln.text for ln in details)
    per = {"l" if m[2].lower() in ("l", "i") else "kg": T.num(m[1])
           for m in T._UP.finditer(text) if not m[2].startswith("100")}
    for ln in details[:3]:
        m = re.fullmatch(r"\s*(\d+(?:,\d+)?)\s*(?:[^\w\s]|[ÍÌÎIil|1łLtg9]){0,3}\W*", ln.text)
        if not m:
            continue
        n = T.num(m[1])
        for unit, v in per.items():
            for amount, label in ((n, f"{m[1]} {unit}"), (n / 1000, f"{m[1]} {'ml' if unit == 'l' else 'g'}")):
                if v and amount > 0 and abs(price / amount - v) <= 0.02 * v + 0.01:
                    return f"{name.rstrip(' ,.*')}, {label}"
    return name


def _confirm(tag, unit, name, details, c, old, reread):
    """Cena i jej stan (patrz tiles.confirm): sprawdza ją cena za kg / l albo procent obniżki z ceną regularną."""
    return T.confirm(tag["price"], tag["line"].text, tag["line"].box(),
                     lambda v: _check(v, unit, name, details, c, old), reread)


def _old_same_unit(old, basis, unit):
    """Cena regularna w tej samej jednostce co duża cena (ramka bywa „za 1 kg” przy cenie „/100 g”)."""
    if old is None:
        return None
    if unit == "100g" and basis == "kg":
        return old / 10
    if unit == "kg" and basis == "100g":
        return old * 10
    return old


# ------------------------------------------------------------- oferta ----

def _fmt(v):
    return f"{v:.2f}".replace(".", ",")


POLISH = set("ąćęłńóśźżĄĆĘŁŃÓŚŹŻ")
LOOKALIKE = str.maketrans("šŠžŽčČňŇěĚ", "śŚżŻćĆńŃęĘ")


def _plain(text):
    """Znaki spoza polskiego alfabetu z kreskami („Pieçzarka, òpak.”, „Šwiatowid”) → polskie albo bez kresek."""
    out = []
    for ch in text.translate(LOOKALIKE):
        if ch in POLISH or ord(ch) < 128:
            out.append(ch)
        else:
            out.append("".join(c for c in unicodedata.normalize("NFKD", ch) if not unicodedata.combining(c)))
    return "".join(out)


def fix_words(name, vocab):
    """OCR dokleja polskie znaki („niegażowany”, „jąbłko”) albo je gubi („wage”): słowo, którego nie ma
    w słowniku nazw z innych sklepów, a które bez znaków pasuje do słowa ze słownika, poprawiamy."""
    if not vocab:
        return name

    def fix(m):
        w = m[0]
        low = w.lower()
        if low in vocab.get("words", ()):
            return w
        good = vocab.get("folded", {}).get(T.fold(low))
        if not good or good == low:
            return w
        if good[:-1] == low[:-1] and (low[-1], good[-1]) == ("a", "ą"):
            return w  # „Rukola” → „rukolą” to tylko inna forma słowa, nie błąd OCR
        if w.isupper() and len(w) > 1:
            return good.upper()
        return good[:1].upper() + good[1:] if w[:1].isupper() else good

    return re.sub(r"[A-Za-zĄĆĘŁŃÓŚŹŻąćęłńóśźż]{3,}", fix, name)


BASE_WORDS = """na wagę luz świeży świeża świeże wieprzowy wieprzowa wołowy wołowa drobiowy drobiowa łosoś łososia
łososiowy pstrąg pstrąga płat płaty skórą skóry kości mięs mięso wędlin wędliny szynka szynki kiełbasa żółty żółte
ser sery serek śmietana śmietanka masło maślanka jabłko jabłka jabłkowy gruszka śliwka pomarańcze mandarynki
cytryna winogrono ziemniaki cebula marchew pieczarki napój niegazowany gazowany gazowana niegazowana sok soki
woda kawa mielona ziarnista herbata czekolada czekoladki cukier mąka olej rzepakowy słonecznikowy oliwa kaczka
indyk indyka kurczak kurczaka pierś piersi udko udka filet krewetki mrożone mrożony mrożona próżniowo pakowany
pakowana pakowane paczkowane różne rodzaje smaki wybrane krówkowa śledź śledzie dorsz karp karpia ryba ryby
pierogi pączki pieczywo chleb bułki ciasto ciastka pierniki makowiec sernik jaja jajka mleko jogurt twaróg
twarogowy kozi delikatesowy dekoracyjny majonez musztarda ketchup przyprawa świąteczny świąteczna świąteczne""".split()


def build_vocab(names):
    """Słownik z nazw produktów odczytanych z tekstu (Lidl, Aldi, Dino, Stokrotka): słowa i ich formy bez znaków."""
    from collections import Counter
    count = Counter({w: 1000 for w in BASE_WORDS})
    caps, low, first = Counter(), Counter(), Counter()
    for n in names:
        found = re.findall(r"[A-Za-zĄĆĘŁŃÓŚŹŻąćęłńóśźż]{3,}", n or "")
        for w in found:
            count[w.lower()] += 1
        if found:
            first[T.fold(found[0])] += 1
        mid = found[1:]
        if mid and not any(w[:1].isupper() for w in mid):
            continue  # nazwy pisane samymi małymi literami (Dino) nic nie mówią o markach
        # nazwy pisane zdaniem („Herbata czarna Lipton”), nie „Każde Słowo Wielką” („Pieluchy dla Dzieci” – „dla”
        # się nie liczy): marka z wielkiej litery w środku
        if mid and T.upper_ratio(n or "") < 0.6 and any(w[:1].islower() and w not in D.SMALL for w in mid):
            for w in mid:
                (caps if w[:1].isupper() else low)[T.fold(w)] += 1
        else:
            for w in mid:
                if w[:1].islower():
                    low[T.fold(w)] += 1
    folded = {}
    for w, k in count.most_common():
        folded.setdefault(T.fold(w), w)
    # rodzaje produktów to nie marki; reguły kategorii mają i rodzaje („babka”, „schab”), i marki („persil”,
    # „kinder”) – rodzaj zwykle zaczyna nazwę, marka stoi w środku
    from .model import _NAME_RULES
    base = {T.fold(w) for w in BASE_WORDS} | D.WORDS | D.GENERIC
    brands = {w for w, k in caps.items() if k > low[w] and w not in base
              and (k >= 2 * first[w] + 2 or not any(rx.search(w) for _cat, rx in _NAME_RULES))}
    return {"words": set(count), "folded": folded, "brands": brands}


def _clean_name(raw, vocab=None):
    name = _plain(re.sub(r"\s+", " ", raw)).strip(" ,.;*")
    name = name.split(":")[0].strip(" ,.;*\"'")  # „…, 1 KG: POLSKI CUKIER, DIAMANT” – po dwukropku warianty
    name = re.sub(r"[\"”“*]+", "", name)
    name = re.sub(r"(\d)\s*[I|](?![A-Za-z])", r"\1 l", name)  # „1,75I” → „1,75 l”
    name = re.sub(r"(?<![\w])([a-ząćęłńóśźż]{1,2})\.(?=[a-ząćęłńóśźż]{3})", r"\1 ", name)  # „z.pstrąga”
    name = re.sub(r"\.(?=[A-Za-ząćęłńóśźż]{3})", ". ", name)
    name = re.sub(r",(?=[A-Za-ząćęłńóśźżĄĆĘŁŃÓŚŹŻ])|(?<=[A-Za-ząćęłńóśźż%]),(?=\d)", ", ", name)
    name = re.sub(r"(\d)\s*(kg|g|ml|l|KG|G|ML|L)\b", lambda m: m[1] + " " + m[2].lower(), name).rstrip(":;")
    # „Cukru, 21” – OCR czyta „l” jako „1”: liczba bez jednostki na końcu nazwy
    name = re.sub(r"(,\s*\d+(?:,\d+)?)\s?[1Il|]$", r"\1 l", name)
    name = re.sub(r"(\d)\s*z[tl]\b", r"\1 zł", name)
    if T.upper_ratio(name) >= 0.85:
        name = nice_name(name)
    name = fix_words(name, vocab)
    return name[:1].upper() + name[1:]


def to_offer(r, flyer, local_id, default_days):
    """Odczyt ze strony → słownik WebOffer; None, gdy nie ma pewnej ceny albo to nie jedzenie."""
    if r["kind"] == "price" and r["status"] not in ("ok", "checked", "repaired"):
        return None
    name = _clean_name(r["name"], flyer.get("vocab"))
    if len(T.letters(name)) < 4 or ALCOHOL.search(T.fold(name)):
        return None
    if re.match(r"wszystki|caly asortyment|cały asortyment|wybrane", T.fold(name)):
        return None  # cała marka / kategoria – nie da się podać ceny jednego produktu
    cat, food = category_for(None, name)
    if not food or cat is None:
        return None  # alkohol, towar nie spożywczy albo nazwa, której nie rozpoznajemy (lepiej pominąć)
    c = r["conds"]
    if c.get("vague"):
        return None
    unit = r["unit"]
    old = _old_same_unit(r["old"], r["basis"], unit) if r["kind"] == "price" else r["old"]
    per100 = unit == "100g"
    k = 10 if per100 else 1
    notes = []
    loyalty = c.get("loyalty", False)
    if r["kind"] == "price":
        price = r["price"]
        if per100:
            notes.append(f"cena za 100 g: {_fmt(price)} zł")
        multi = c.get("multi")
        if not multi and c.get("second_pct"):
            multi = 2
        if not multi and c.get("gratis"):
            multi = sum(c["gratis"])
        if multi and multi > 1:
            pr = promo("MULTI_BUY", qty=multi, loyalty=loyalty)
            regular = old if old and old > price else None
            if c.get("gratis"):
                notes.append(f"{c['gratis'][0]}+{c['gratis'][1]} gratis – cena za 1 szt. przy zakupie {multi}")
            elif c.get("second_pct"):
                notes.append(f"drugi {c.get('pct')}% taniej – cena za 1 szt. przy zakupie 2")
        else:
            regular = old if old and old > price + 0.004 else None
            pr = promo("DISCOUNT", percent=c.get("pct", 0), loyalty=loyalty) if regular or c.get("pct") else (
                promo("NONE", loyalty=True) if loyalty else None)
    elif r["kind"] == "gratis":
        if not old or re.search(r"mniejsz", T.fold(r["detail"] + " " + r["name"])):
            return None  # bez ceny albo gratis to mniejsze opakowanie
        price, regular = old, None
        pr = promo("BUY_GET", qty=r.get("qty") or c.get("gratis", (1, 1))[0], free=r.get("free") or 1, loyalty=loyalty)
        if r.get("qty") is None and "gratis" in c:
            pr = promo("BUY_GET", qty=c["gratis"][0], free=c["gratis"][1], loyalty=loyalty)
    elif r["kind"] == "second":
        n = r.get("second") or 1
        if not old or old <= n:
            return None
        price, regular = round((old + n) / 2 + 1e-9, 2), old
        pr = promo("MULTI_BUY", qty=2, loyalty=loyalty)
        notes.append(f"drugi za {n} zł – cena za 1 szt. przy zakupie 2")
    else:
        return None
    if loyalty:
        notes.append("z kartą lub aplikacją Moja Biedronka")
    lim = re.search(r"limit\D{0,40}?(\d+)\s*(szt|opak|kg|op)", T.fold(r["detail"]))
    if lim:
        unit_name = {"op": "opak."}.get(lim[2], lim[2] + ("." if lim[2] != "kg" else ""))
        notes.append(f"limit {lim[1]} {unit_name}" + (" dziennie" if "dzien" in lim[0] else " na promocję"))
    notes.append(f"{flyer['title']}, str. {r['page']}")
    if regular and not _regular_fits(price, regular, c, pr):
        regular = None  # cena regularna nie zgadza się z obniżką – pewnie źle odczytana
    pack = packaging_from_name(name)
    per_kg = unit == "kg" or per100
    days = r["days"] or default_days
    return offer(
        STORE_ID, local_id, name, round(price * k, 2),
        regular=round(regular * k, 2) if regular else None, promo_=pr,
        packaging=None if per_kg else pack, url=flyer.get("url"), category=cat, per_kg=per_kg,
        valid_from=days[0].isoformat(), valid_to=days[1].isoformat(), note=" · ".join(notes),
    )


RANGE = re.compile(r"^(wszystki|caly asortyment|cala oferta|wybrane)")


def _deal_words(vocab):
    words = set(D.GENERIC) | {T.fold(w) for w in BASE_WORDS}
    if vocab:
        words |= set(vocab.get("folded", {}))
    return {w for w in words if len(w) >= 3}


def _known_words(vocab):
    return _deal_words(vocab) | set(D.WORDS) | set((vocab or {}).get("brands") or ())


def _words(text):
    return [w for w in (T.fold(x) for x in re.findall(r"[A-Za-zĄĆĘŁŃÓŚŹŻąćęłńóśźż]{3,}", text)) if w not in D.SMALL]


def _readable(name, known):
    """Czy OCR dobrze odczytał nazwę promocji: ponad połowa słów znana (z nazw produktów wszystkich sieci,
    marek i rodzajów produktów), najwyżej dwa nieznane, a nazwa bez „Wszystkie …” ma co najmniej dwa słowa."""
    words = _words(name)
    if not words or (not D.START.match(T.fold(name)) and len(words) < 2):
        return False
    good = sum(w in known for w in words)
    return good * 2 > len(words) and len(words) - good <= 2


def _trim_tail(name, known):
    """Dopiski po przecinku, których OCR nie odczytał („…, 48 g różne rodzaje megngrzeski megagrzeski”), odpadają."""
    parts = re.split(r"(?<=[,:])\s+", name)
    out = [parts[0]]
    for part in parts[1:]:
        words = _words(part)
        bad = sum(w not in known for w in words)
        if bad >= 2 and bad * 2 >= len(words):  # sama nieznana marka („Bonitki”) zostaje
            break
        out.append(part)
    return " ".join(out).strip(" ,:;")


def _fix_brands(name, vocab):
    """Marka z jedną literą odczytaną źle („tarczyuski” → „Tarczyński”), gdy słowa nie ma w słowniku."""
    brands = (vocab or {}).get("brands") or set()
    known = _deal_words(vocab) | set(D.WORDS)
    folded = (vocab or {}).get("folded") or {}

    def fix(m):
        w = m[0]
        f = T.fold(w)
        if len(f) < 7 or f in known or f in brands:
            return w
        near = {b for b in brands if abs(len(b) - len(f)) <= 1 and T.lev(b, f) == 1}
        if len(near) != 1:
            return w
        good = folded.get(next(iter(near)), next(iter(near)))
        return good[:1].upper() + good[1:]

    return re.sub(r"[A-Za-zĄĆĘŁŃÓŚŹŻąćęłńóśźż]{7,}", fix, name)


def to_deal(r, flyer, local_id, default_days):
    """Promocja bez ceny jednego produktu: „5+5 GRATIS” na wszystkie produkty marki, „DRUGI ZA 1 zł” bez ceny
    regularnej, „MINIMUM 40% TANIEJ”, „WSZYSTKIE …” z jedną ceną. None, gdy to zwykła oferta z ceną."""
    c = r["conds"]
    raw = D.unglue(re.sub(r"\s+", " ", r["name"]).strip(" ,.*\"'"), _deal_words(flyer.get("vocab")))
    raw = re.sub(r"[^\x20-\x7EĄĆĘŁŃÓŚŹŻąćęłńóśźż]+|[*\"]+", " ", _plain(raw))  # serce „♥” czytane jako „大”
    raw = re.sub(r"(?i)(\w)e\.\s*wedel", r"\1 E. Wedel", raw)
    raw = re.sub(r"\s*(->|>)?\s*\bmiesza[a-z]*\b.*$", "", raw, flags=re.I)  # „→ mieszaj smaki”
    raw = re.sub(r",(?=\S)", ", ", raw)
    raw = re.sub(r"(\d), (\d+)(?=\s*(l|kg|g|ml)\b)", r"\1,\2", raw, flags=re.I)
    raw = re.sub(r"\s+([,:;])", r"\1", re.sub(r"\s+", " ", raw)).strip(" ,.;:\"'”“")
    name = D.nice(raw, (flyer.get("vocab") or {}).get("brands"))
    name = _fix_brands(fix_words(name, flyer.get("vocab")), flyer.get("vocab"))
    name = re.sub(r"(?i)\be\.\s*wedel\b", "E. Wedel", name)
    known = _known_words(flyer.get("vocab"))
    name = _trim_tail(name, known)
    if not _readable(name, known):
        return None  # nazwa źle odczytana („Emiua tchup lassic”) albo samo „Sok”
    f = T.fold(name)
    loyalty = c.get("loyalty", False)
    d = dict(name=name, loyalty=loyalty)
    if r["kind"] == "gratis":
        if r["old"] and not re.search(r"mniejsz", T.fold(r["detail"] + " " + r["name"])):
            return None  # z ceną regularną – zwykła oferta
        qty = r.get("qty") or c.get("gratis", (0, 0))[0]
        free = r.get("free") or c.get("gratis", (0, 1))[1]
        if not qty:
            return None
        d["promo"] = dict(type="BUY_GET", qty=qty, free=free)
    elif r["kind"] == "second":
        n = r.get("second") or 1
        if r["old"] and r["old"] > n:
            return None
        d["promo"] = dict(type="MULTI_BUY", qty=2)
        d["secondFor"] = float(n)
    elif r["kind"] == "price" and c.get("vague") and c.get("pct"):
        d["promo"] = dict(type="DISCOUNT", percent=c["pct"])
        d["atLeast" if re.search(r"minimum", " ".join(ln for ln in [r.get("detail", "")])) else "upTo"] = True
    elif r["kind"] == "price" and RANGE.match(f) and r["status"] in ("ok", "checked", "repaired") and r["price"]:
        d["price"] = r["price"]
        if c.get("multi"):
            d["promo"] = dict(type="MULTI_BUY", qty=c["multi"])
        elif c.get("pct"):
            d["promo"] = dict(type="DISCOUNT", percent=c["pct"])
        else:
            d["promo"] = dict(type="DISCOUNT")
    else:
        return None
    notes = []
    if loyalty:
        notes.append("z kartą lub aplikacją Moja Biedronka")
    lim = re.search(r"limit\D{0,40}?(\d+)\s*(szt|opak|kg|op)", T.fold(r["detail"]))
    if lim:
        notes.append(f"limit {lim[1]} {lim[2]}." + (" dziennie" if "dzien" in lim[0] else ""))
    return D.to_deal(STORE_ID, local_id, d, flyer=flyer, page_no=r["page"], days=r["days"] or default_days,
                     note_extra=notes)


def _regular_fits(price, regular, c, pr):
    """Czy cena regularna pasuje do ceny promocyjnej i warunku (procent, „drugi X% taniej”, „1+1”)."""
    if regular <= price:
        return False
    if pr and pr.get("type") == "MULTI_BUY" and c.get("second_pct"):
        return abs(price - regular * (1 - c["pct"] / 200)) <= 0.03 * regular
    if pr and pr.get("type") == "MULTI_BUY" and c.get("gratis"):
        q, f = c["gratis"]
        return abs(price - regular * q / (q + f)) <= 0.02 * regular
    if c.get("pct"):
        return abs((1 - price / regular) - c["pct"] / 100) <= 0.02
    return True


def flyer_dates(meta, slug, today):
    """Początek gazetki z indeksu albo z nazwy pliku („…-od-10-12.pdf”); koniec – z indeksu albo +6 dni."""
    from datetime import date
    start = date.fromisoformat(meta["start"]) if meta.get("start") else None
    end = date.fromisoformat(meta["end"]) if meta.get("end") else None
    if start is None:
        m = re.search(r"od[-\s.]*(\d{1,2})[-.](\d{1,2})", slug + " " + (meta.get("title") or ""))
        if m:
            start = T.closest_year(int(m[1]), int(m[2]), today)
    start = start or today
    return start, end or (start + timedelta(days=6))


def flyer_offers(pages, flyer):
    """Oferty z całej gazetki. [pages] – kolejne strony {page, lines, reread} (reread(box) → drugi odczyt
    cenówki z obrazka strony, patrz ocr.Ocr.tag_reads), flyer = {id, title, url, start, end, vocab}."""
    default_days = (flyer["start"], flyer["end"])
    found = {}
    deals = []
    for pg in pages:
        page_no = pg["page"]
        for r in parse_page(pg["lines"], page_no, flyer, flyer["start"], pg.get("reread")):
            o = to_offer(r, flyer, f"{flyer['id']}-{page_no}-{r['idx']}", default_days)
            if not o:
                dl = to_deal(r, flyer, f"{flyer['id']}-{page_no}-{r['idx']}", default_days)
                if dl:
                    deals.append(dl)
                continue
            # ten sam produkt na dwóch stronach (rozkładówka) – zostaje odczyt z datami z gazetki
            key = (T.fold(o["name"]), o["price"])
            if key not in found or (r["days"] and not found[key][0]):
                found[key] = (bool(r["days"]), o)
    return [o for _d, o in found.values()] + D.dedupe(deals)
