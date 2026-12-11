"""Odczyt ofert z warstwy tekstowej gazetki w PDF (nazwa produktu + cena z cenówki + warunki).

Gazetka z drukarni ma tekst z położeniem każdego słowa (pdftotext -bbox-layout z pakietu poppler).
Na stronie szukamy nazw produktów (wersaliki z opisem pod spodem: „200 g; … 24,95 zł/kg”)
i dużych cen („2” + „99” albo „299”), a potem łączymy je w pary:
- najpierw pary pewne – cena za kg z opisu zgadza się z ceną z cenówki i gramaturą,
- resztę dobieramy przydziałem o najmniejszym koszcie (odległość, ta sama kolumna, „przy zakupie N”).

Współrzędne w punktach PDF, oś y w dół. Tylko biblioteka standardowa (+ program pdftotext).
"""
import html
import re
import subprocess

BIG = 18.0          # od tej wysokości (pt) liczba jest ceną z cenówki
NAME_H = (6.5, 26.0)
SEP_MIN = 28.0      # „2,99” zapisane z przecinkiem jest dużą ceną dopiero od tej wysokości

BADGES = {"PRODUKT", "POLSKI", "SUPERCENA", "GRATIS", "TYLKO", "W", "DNIACH", "HITY", "CENOWE",
          "U", "NAS", "NOWOŚĆ", "MROŻONY", "OKAZJA", "TUTAJ", "JEST", "TANIO", "WYBÓR", "PRODUKT MROŻONY"}
WARNING = re.compile(r"ALKOHOL|PRZESTĘPSTW|ZAWIERA\s+\d+\s+GRAM|PROMOCJE CENOWE", re.I)
ALCOHOL = re.compile(r"\b(PIWO|WINO|WÓDKA|WODKA|WHISKY|LIKIER|BRANDY|GIN|RUM|PROSECCO|SZAMPAN|NALEWKA|CYDR)\b")
PRICE_RE = re.compile(r"^(\d{1,3})\s?([.,]?)\s?(\d{2})$")
# znaki, których nie ma w polskim tekście – czcionki bez mapy Unicode dają „krzaki”
GARBAGE = re.compile(r"[^\w\s.,;:%()/+\-–'’!*&\"„”]|[\^\]\[_]")

_PAGE = re.compile(r'<page width="([\d.]+)" height="([\d.]+)">(.*?)</page>', re.S)
_WORD = re.compile(r'<word xMin="([\d.]+)" yMin="([\d.]+)" xMax="([\d.]+)" yMax="([\d.]+)">(.*?)</word>')


# ------------------------------------------------------------- PDF → słowa ----

def parse_bbox_html(text):
    """Wynik pdftotext -bbox-layout → [{width, height, words: [{text, x0, y0, x1, y1}]}] dla każdej strony."""
    pages = []
    for m in _PAGE.finditer(text):
        words = [dict(text=html.unescape(w[4]), x0=float(w[0]), y0=float(w[1]), x1=float(w[2]), y1=float(w[3]))
                 for w in _WORD.findall(m[3])]
        pages.append(dict(width=float(m[1]), height=float(m[2]), words=words))
    return pages


def pdf_pages(pdf_path, timeout=300):
    out = subprocess.run(["pdftotext", "-bbox-layout", pdf_path, "-"],
                         capture_output=True, text=True, check=True, timeout=timeout).stdout
    return parse_bbox_html(out)


# ------------------------------------------------------------- geometria ----

def h(b):
    return b["y1"] - b["y0"]


def union(*bs):
    return dict(x0=min(b["x0"] for b in bs), y0=min(b["y0"] for b in bs),
                x1=max(b["x1"] for b in bs), y1=max(b["y1"] for b in bs))


def gap(a, b):
    dx = max(0.0, a["x0"] - b["x1"], b["x0"] - a["x1"])
    dy = max(0.0, a["y0"] - b["y1"], b["y0"] - a["y1"])
    return (dx * dx + dy * dy) ** 0.5


def inside(b, r):
    cx, cy = (b["x0"] + b["x1"]) / 2, (b["y0"] + b["y1"]) / 2
    return r["x0"] <= cx <= r["x1"] and r["y0"] <= cy <= r["y1"]


def words_to_lines(words):
    """Słowa → wiersze: nachodzą na siebie w pionie, podobna wysokość, mały odstęp w poziomie."""
    # niektóre PDF-y drukują słowo dwa razy (nadruk): pomijamy słowo leżące w innym, które zawiera jego tekst
    words = [w for w in words if not any(
        o is not w and w["text"] in o["text"] and len(o["text"]) > len(w["text"])
        and o["x0"] - 1 <= w["x0"] and w["x1"] <= o["x1"] + 1 and abs(o["y0"] - w["y0"]) < 1 for o in words)]
    lines = []
    for w in sorted(words, key=lambda w: w["x0"]):
        hw = h(w)
        best = None
        for ln in lines:
            last = ln["words"][-1]
            hl = h(last)
            if hl <= 0 or hw <= 0:
                continue
            if hw >= BIG and hl >= BIG and last["text"].isdigit() and w["text"].isdigit():
                continue  # dwie cenówki obok siebie („8” i „9” z „8,99” i „9,99”), nie jedna liczba
            ov = min(last["y1"], w["y1"]) - max(last["y0"], w["y0"])
            if (ov >= 0.6 * min(hw, hl) and 0.75 < hw / hl < 1.33
                    and -1 <= w["x0"] - last["x1"] <= 0.9 * hl):
                best = ln
                break
        if best:
            best["words"].append(w)
        else:
            lines.append({"words": [w]})
    out = []
    for ln in lines:
        b = union(*ln["words"])
        b["text"] = " ".join(w["text"] for w in ln["words"])
        out.append(b)
    return out


def _letters(s):
    return [c for c in s if c.isalpha()]


def is_name_line(ln):
    t = ln["text"].strip()
    ls = _letters(t)
    if len(ls) < 3 or not (NAME_H[0] <= h(ln) <= NAME_H[1]):
        return False
    if sum(c.isupper() for c in ls) / len(ls) < 0.85:
        return False
    if WARNING.search(t) or GARBAGE.search(t):
        return False
    words = re.findall(r"[^\W\d_]+", t)
    return not all(w.upper() in BADGES for w in words)


def to_num(s):
    return float(s.replace(" ", "").replace(",", "."))


# ----------------------------------------------------------------- nazwy ----

def name_blocks(lines):
    used = set()
    blocks = []
    order = sorted(range(len(lines)), key=lambda i: (lines[i]["y0"], lines[i]["x0"]))
    for i in order:
        if i in used or not is_name_line(lines[i]):
            continue
        blk = [i]
        used.add(i)
        while True:  # kolejne wiersze nazwy
            last = lines[blk[-1]]
            nxt = None
            for j in order:
                if j in used or not is_name_line(lines[j]):
                    continue
                lj = lines[j]
                if (0 <= lj["y0"] - last["y0"] <= 1.5 * h(last) and 0.8 < h(lj) / h(last) < 1.25
                        and (abs(lj["x0"] - last["x0"]) < 4 or abs(lj["x1"] - last["x1"]) < 4)):
                    nxt = j
                    break
            if nxt is None:
                break
            blk.append(nxt)
            used.add(nxt)
        name_h = h(lines[blk[0]])
        details = []
        last = lines[blk[-1]]
        while True:  # opis pod nazwą (mniejszy, wyrównany, tuż pod spodem)
            nxt = None
            for j in order:
                if j in used:
                    continue
                lj = lines[j]
                if is_name_line(lj) or WARNING.search(lj["text"]):
                    continue
                if (lj["y0"] > last["y0"] + 0.4 * h(last) and lj["y0"] - last["y1"] <= 0.6 * name_h
                        and h(lj) <= 1.3 * name_h
                        and (abs(lj["x0"] - last["x0"]) < 5 or abs(lj["x1"] - last["x1"]) < 5)):
                    nxt = j
                    break
            if nxt is None:
                break
            details.append(nxt)
            used.add(nxt)
            last = lines[nxt]
        name = ""
        for k in blk:
            t = lines[k]["text"].strip()
            if not name:
                name = t
            elif name.endswith("-") and t.startswith("-"):
                name = name + t[1:]
            elif name.endswith("-"):
                name = name + t
            else:
                name = name + " " + t
        detail = " ".join(lines[k]["text"] for k in details)
        if not (re.search(r"\d", detail) or GARBAGE.search(detail)):
            # każdy produkt ma pod nazwą gramaturę („1 kg”, „500 g; …”); same wersaliki bez cyfr
            # to marka nadrukowana na opakowaniu albo plakietka
            for k in blk + details:
                used.discard(k)
            continue
        blocks.append(dict(name=name, detail=detail,
                           box=union(*(lines[k] for k in blk + details)), lines=blk + details))
    return blocks, used


def pack_kg(detail):
    """Waga/objętość opakowania w kg/l z opisu („4 x 100 g”, „500 ml”); zakres („250-350 g”) – None."""
    d = detail.replace(" ", " ")
    m = re.search(r"(\d+)\s*x\s*(\d+(?:,\d+)?)\s*(g|ml|kg|l|I)\b", d)
    if m:
        n, v, u = int(m[1]), to_num(m[2]), m[3]
        return n * v / (1000 if u in ("g", "ml") else 1)
    m = re.search(r"(?<![-\d])(\d+(?:,\d+)?)\s*(g|ml|kg|l|I)\b(?!\s*mię)", d)
    if m and not re.search(r"\d\s*-\s*" + re.escape(m[1]), d):
        v, u = to_num(m[1]), m[2]
        return v / (1000 if u in ("g", "ml") else 1)
    return None


def unit_prices(detail):
    """[(cena za kg lub l, N)] – N to liczba sztuk z „przy zakupie N szt.”, dla której podano cenę (albo None).
    Zakresów („4,99-16,64 zł/l” dla kilku gramatur) nie da się sprawdzić – pomijamy je."""
    out = []
    detail = re.sub(r"\d+,\d{2}\s*[-–]\s*\d+,\d{2}\s*z[łlt]/\s*(?:kg|l|I)\b", " ", detail)
    # cena bez aplikacji należy do małej ceny „bez aplikacji”, nie do dużej cenówki
    detail = re.sub(r"\d+,\d{2}\s*z[łlt]/\s*(?:kg|l|I)\s*\(\s*bez\s*aplikacji\s*\)", " ", detail, flags=re.I)
    d = re.sub(r"przy\s*zakupie\s*(?:1\s*\S+|jednego\s*\S+)\s*:?[^;]*?\)", " ", detail, flags=re.I)
    for m in re.finditer(r"przy\s*zakupie\s*(\d+)\s*\S+\s*:\s*(\d+,\d{2})\s*z[łlt]/\s*(?:kg|l|I)\b", d, re.I):
        out.append((to_num(m[2]), int(m[1])))
    d = re.sub(r"przy\s*zakupie\s*(\d+)\s*\S+\s*:\s*(\d+,\d{2})\s*z[łlt]/\s*(?:kg|l|I)\b", " ", d, flags=re.I)
    out += [(to_num(m), None) for m in re.findall(r"(\d+,\d{2})\s*z[łlt]/\s*(?:kg|l|I)\b", d)]
    return out


# ---------------------------------------------------------------- cenówki ----

def price_tags(lines, used):
    """Duże ceny („2” + „99” albo „299”) i cenówki bez ceny („1+1 GRATIS”, „-50%”)."""
    tags = []
    taken = set()
    idx = [i for i in range(len(lines)) if i not in used]
    for i in idx:
        ln = lines[i]
        t = ln["text"].strip()
        if h(ln) < BIG or i in taken:
            continue
        m = re.fullmatch(r"(\d{1,2})", t)
        if m:  # grosze obok: mniejsze i wyrównane do góry
            best = None
            for j in idx:
                if j == i or j in taken:
                    continue
                c = lines[j]
                if (re.fullmatch(r"\d{2}", c["text"].strip()) and 0.3 * h(ln) <= h(c) <= 0.85 * h(ln)
                        and -0.3 * h(ln) <= c["x0"] - ln["x1"] <= 0.3 * h(ln)
                        and -0.25 * h(ln) <= c["y0"] - ln["y0"] <= 0.4 * h(ln)):
                    best = j
                    break
            if best is not None:
                taken.update((i, best))
                tags.append(dict(kind="price", price=int(m[1]) + int(lines[best]["text"]) / 100,
                                 box=union(ln, lines[best]), H=h(ln), parts={i, best}))
                continue
        m = PRICE_RE.fullmatch(t)
        if m and len(m[1] + m[3]) in (3, 4) and (not m[2] or h(ln) >= SEP_MIN):
            taken.add(i)
            tags.append(dict(kind="price", price=int(m[1]) + int(m[3]) / 100, box=dict(ln), H=h(ln), parts={i}))
            continue
        digits = re.sub(r"[.,\s]", "", t)
        if re.fullmatch(r"[\d.,\s]{3,7}", t) and re.fullmatch(r"\d{3,4}", digits) and h(ln) >= SEP_MIN:
            taken.add(i)  # OCR potrafi postawić przecinek w złym miejscu: „74.9” zamiast 7,49
            tags.append(dict(kind="price", price=int(digits) / 100, box=dict(ln), H=h(ln), parts={i}))
            continue
        m = re.fullmatch(r"(\d)\s?\+\s?(\d)", t)
        if m:
            taken.add(i)
            tags.append(dict(kind="gratis", cond=f"gratis:{m[1]}+{m[2]}", price=None, box=dict(ln), H=h(ln), parts={i}))
            continue
        m = re.fullmatch(r"-\s?(\d{2})\s?%?", t)
        if m:
            taken.add(i)
            tags.append(dict(kind="pct", cond=f"nth:-{m[1]}%", price=None, box=dict(ln), H=h(ln), parts={i}))
    for tg in tags:
        tg["taken"] = taken
    return tags


def tag_context(tag, lines, used):
    """Drobny druk przy cenówce: jednostka, cena przekreślona, cena bez aplikacji, „przy zakupie N”."""
    b, H = tag["box"], tag["H"]
    below = dict(x0=b["x0"] - 0.5 * H, x1=b["x1"] + 0.6 * H, y0=b["y0"] + 0.3 * H, y1=b["y1"] + 1.1 * H)
    above = dict(x0=b["x0"] - 0.6 * H, x1=b["x1"] + 0.6 * H, y0=b["y0"] - 1.0 * H, y1=b["y0"] + 0.2 * H)
    ctx_below, ctx_above = [], []
    for i, ln in enumerate(lines):
        if i in used or i in tag["taken"]:
            continue
        if inside(ln, below):
            ctx_below.append(ln)
        elif inside(ln, above):
            ctx_above.append(ln)
    ctx_below.sort(key=lambda l: (l["y0"], l["x0"]))
    ctx_above.sort(key=lambda l: (l["y0"], l["x0"]))
    text_below = " ".join(l["text"] for l in ctx_below)
    text_above = " ".join(l["text"] for l in ctx_above)
    res = dict(unit=None, old=None, alt=None, conds=[])
    m = re.search(r"/\s?(kg|100\s?g|szt|opak|puszka|l)\b", text_below)
    if m:
        res["unit"] = {"kg": "kg", "szt": "szt", "opak": "opak", "puszka": "szt", "l": "l"}.get(m[1], "100g")
    if re.search(r"z\s*aplikacj", text_above + " " + text_below, re.I) or re.search(r"bez\s*aplikacji", text_below, re.I):
        res["conds"].append("app")
    narrow = " ".join(l["text"] for l in ctx_below
                      if b["x0"] - 0.3 * H <= (l["x0"] + l["x1"]) / 2 <= b["x1"] + 0.3 * H)
    m = re.search(r"przy\s*zakupie\s*(\d+)", narrow, re.I)
    if m and int(m[1]) > 1:
        res["conds"].append(f"multi:{m[1]}")
    commas = [l for l in ctx_below if re.fullmatch(r"\d{1,3},\d{2}", l["text"].strip())]
    if "app" in res["conds"]:
        bez = [l for l in ctx_below if re.search(r"bez\s*aplikacji", l["text"], re.I)]
        if bez:
            after = [l for l in commas if l["y0"] >= bez[0]["y0"] - 2]
            if after:
                alt = max(after, key=h)
                res["alt"] = to_num(alt["text"])
                rest = [l for l in after if l is not alt]
                if rest:
                    res["old"] = to_num(rest[0]["text"])
            commas = []
    if commas and res["old"] is None:
        res["old"] = to_num(min(commas, key=lambda l: gap(l, b))["text"])
    return res


# ------------------------------------------------------------------ pary ----

def strong(blk, tag, ctx):
    """Para pewna: cena z cenówki przeliczona na kg zgadza się z ceną za kg z opisu (±1,5%)."""
    if tag["price"] is None:
        return False
    for c in ctx["conds"]:
        if c.startswith("multi:") and not re.search(r"zakupie\s*" + c[6:], blk["detail"], re.I):
            return False
    ups = unit_prices(blk["detail"])
    if not ups:
        return False
    p = tag["price"]
    if ctx["unit"] == "100g":
        cand = p * 10
    elif ctx["unit"] == "kg":
        cand = p
    else:
        pk = pack_kg(blk["detail"])
        if not pk:
            return False
        cand = p / pk
    multi = next((int(c[6:]) for c in ctx["conds"] if c.startswith("multi:")), None)
    return any(abs(cand / u - 1) <= 0.015 for u, n in ups if u and (n is None or n == multi))


def lev(a, b):
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def check_price(blk, tg, trust_digits=False):
    """Sprawdza cenę z cenówki ceną za kg z opisu. Zwraca (cena, status): „ok”, „repaired” (jedna
    źle odczytana cyfra – tylko OCR), „unchecked” (nie zgadza się, ale cyfry z PDF są dokładne) albo
    (None, „rejected”) dla OCR."""
    ups = unit_prices(blk["detail"])
    p = tg["price"]
    if not ups or strong(blk, tg, tg["ctx"]):
        return p, "ok"
    pk = pack_kg(blk["detail"])
    expected = set()
    for u, _ in ups:
        if tg["ctx"]["unit"] == "100g" or (tg["ctx"]["unit"] is None and pk is None):
            expected.add(round(u / 10, 2))
        if tg["ctx"]["unit"] == "kg":
            expected.add(round(u, 2))
        if pk and tg["ctx"]["unit"] not in ("100g", "kg"):
            expected.add(round(u * pk, 2))
    got = f"{round(p * 100):d}"
    near = [e for e in expected if lev(got, f"{round(e * 100):d}") <= 1]
    if len(near) == 1 and not trust_digits:
        return near[0], "repaired"
    # na słoikach cena za kg bywa liczona od masy netto po odsączeniu, więc różnica nie dowodzi błędu
    return (p, "unchecked") if trust_digits else (None, "rejected")


def hungarian(cost):
    """Przydział o najmniejszym koszcie dla macierzy kwadratowej. Zwraca numer kolumny dla każdego wiersza."""
    n = len(cost)
    inf = float("inf")
    u, v, p, way = [0.0] * (n + 1), [0.0] * (n + 1), [0] * (n + 1), [0] * (n + 1)
    for i in range(1, n + 1):
        p[0], j0 = i, 0
        minv, used = [inf] * (n + 1), [False] * (n + 1)
        while True:
            used[j0] = True
            i0, delta, j1 = p[j0], inf, 0
            for j in range(1, n + 1):
                if not used[j]:
                    cur = cost[i0 - 1][j - 1] - u[i0] - v[j]
                    if cur < minv[j]:
                        minv[j], way[j] = cur, j0
                    if minv[j] < delta:
                        delta, j1 = minv[j], j
            for j in range(n + 1):
                if used[j]:
                    u[p[j]] += delta
                    v[j] -= delta
                else:
                    minv[j] -= delta
            j0 = j1
            if p[j0] == 0:
                break
        while True:
            j1 = way[j0]
            p[j0] = p[j1]
            j0 = j1
            if j0 == 0:
                break
    res = [0] * n
    for j in range(1, n + 1):
        if p[j]:
            res[p[j] - 1] = j - 1
    return res


UNMATCHED = 250.0   # koszt pozostawienia nazwy albo cenówki bez pary
FORBIDDEN = 1e6


def between(blk, tg, blocks):
    """Między tą nazwą a tą cenówką, w tej samej kolumnie, jest nazwa innego produktu."""
    b, t = blk["box"], tg["box"]
    lo, hi = (b["y1"], t["y0"]) if t["y0"] >= b["y1"] - 2 else (t["y1"], b["y0"])
    for o in blocks:
        if o is blk:
            continue
        ob = o["box"]
        same_col = min(ob["x1"], t["x1"]) - max(ob["x0"], t["x0"]) > 0.3 * (t["x1"] - t["x0"])
        if same_col and lo - 1 <= ob["y0"] and ob["y1"] <= hi + 1:
            return True
    return False


def pair_cost(blk, tg, blocks):
    d = gap(blk["box"], tg["box"])
    if strong(blk, tg, tg["ctx"]):
        return d * 0.05
    if d > 260 or between(blk, tg, blocks):
        return FORBIDDEN
    multi_tag = next((c for c in tg["ctx"]["conds"] if c.startswith("multi:")), None)
    # „Przy zakupie 1 szt.: 2,59 zł” drukują tylko wtedy, gdy duża cena wymaga zakupu kilku sztuk
    multi_name = re.search(r"przy\s*zakupie\s*(?:[2-9]|1\s*(?:szt|opak))", blk["detail"], re.I)
    if (multi_tag is None) != (multi_name is None):
        d += 80  # jedno mówi „kup N”, drugie nie
    return d


def assign(blocks, tags):
    nb, nt = len(blocks), len(tags)
    n = nb + nt
    if not n:
        return {}
    cost = [[UNMATCHED] * n for _ in range(n)]
    for bi, blk in enumerate(blocks):
        for ti, tg in enumerate(tags):
            cost[bi][ti] = pair_cost(blk, tg, blocks)
    for i in range(nb, n):          # wiersze-atrapy łączą się z kolumnami-atrapami za darmo
        for j in range(nt, n):
            cost[i][j] = 0.0
    res = hungarian(cost)
    return {bi: res[bi] for bi in range(nb) if res[bi] < nt and cost[bi][res[bi]] < FORBIDDEN}


def extract(lines, trust_digits=True):
    """Oferty ze strony: [{name, detail, price, status, unit, old, alt, cond, alcohol, nbox, tbox}].
    cond: „none” albo warunki połączone „+”: „app”, „multi:N”, „gratis:N+M”, „nth:-P%”.
    Cenówki bez nazwy dostają name=None."""
    blocks, used = name_blocks(lines)
    tags = price_tags(lines, used)
    for tg in tags:
        tg["ctx"] = tag_context(tg, lines, used)
    match = assign(blocks, tags)
    offers = []
    for bi, blk in enumerate(blocks):
        tg = tags[match[bi]] if bi in match else None
        checked, status = None, ""
        if tg and tg["price"] is not None:
            checked, status = check_price(blk, tg, trust_digits)
        conds = []
        price = unit = old = alt = None
        if tg:
            price = checked if tg["price"] is not None else None
            unit, old, alt = tg["ctx"]["unit"], tg["ctx"]["old"], tg["ctx"]["alt"]
            conds = list(tg["ctx"]["conds"])
            if tg["kind"] in ("gratis", "pct"):
                conds.append(tg["cond"])
        if not any(c.startswith("multi") for c in conds):
            m = re.search(r"przy\s*zakupie\s*(\d+)\s*(?:szt|opak)\w*\.?:", blk["detail"], re.I)
            if m and int(m[1]) > 1 and price is not None:
                conds.append(f"multi:{m[1]}")
        offers.append(dict(nbox=blk["box"], tbox=tg["box"] if tg else None,
                           name=blk["name"], detail=blk["detail"], price=price, status=status, unit=unit,
                           old=old, alt=alt,
                           cond="+".join(sorted(conds, key=lambda c: (c != "app", c))) or "none",
                           alcohol=bool(ALCOHOL.search(blk["name"]))))
    matched = set(match.values())
    for ti, tg in enumerate(tags):
        if ti not in matched:
            offers.append(dict(nbox=None, tbox=tg["box"], name=None, detail="", price=tg["price"], status="",
                               unit=tg["ctx"]["unit"], old=tg["ctx"]["old"], alt=None,
                               cond=tg.get("cond", "none"), alcohol=False))
    return offers
