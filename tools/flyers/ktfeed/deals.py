"""Promocje bez ceny jednego produktu: „3+3 gratis na wszystkie jogurty”, „drugi tańszy -50% na wszystkie kawy
marki X”, „-30% na cały asortyment”, „drugi za 1 zł”.

Ceny nie da się porównać (każdy produkt kosztuje inaczej), ale warto wiedzieć, że w sieci jest taka promocja –
aplikacja pokazuje ją przy wyszukiwaniu („jogurt”) i na liście promocji. Wspólne dla wszystkich sieci:
wiersze strony (tekst PDF albo OCR) jako tiles.Line, a tu – nagłówek „WSZYSTKIE …” i najbliższa plakietka z warunkiem.

Promocja w feed.json (stores.<sieć>.deals):
    {id, storeId, name, promo: {type, qty, free, percent, loyalty}, upTo?, secondFor?, price?, category?, url?,
     validFrom, validTo, note}
  - BUY_GET qty+free („3+3 gratis”), NTH_DISCOUNT qty=2 percent („drugi tańszy -50%”), DISCOUNT percent,
  - upTo: „do -50%” / „nawet -50%” (procent najwyżej), atLeast: „minimum -40%”,
  - secondFor: „drugi za 1 zł” (cena drugiej sztuki),
  - price: „każdy za 4,99” – ta sama cena wszystkich produktów promocji (rzadko).
"""
import re
import unicodedata

from . import tiles as T
from .model import HOUSEHOLD, PETS, category_for

START = re.compile(r"^(wszystkie|wszystkich|caly asortyment|cala oferta|caly dzial|wybrane\s+(produkty|artykuly|rodzaje|"
                   r"kawy|herbaty|napoje|soki|jogurty|sery|slodycze|czekolady|ciastka|produkty|mrozonki|lody|"
                   r"wedliny|kielbasy|konserwy|przyprawy|makarony|ryby|piwa|wina)\b)")
# drobny druk regulaminu, nie nagłówek
NOT_TITLE = re.compile(r"ceny|objet|podane|kupowane|proporcj|naliczan|rabat|dostepn|opakowania|paragon|uwaga|"
                       r"sklepach|promocj[aie]\b|zdjeci|regulamin")
STOP = re.compile(r"\d+[,.]\d{2}|uwaga|zdjeci|limit|rabat|cena\b|najnizsza|przy zakupie|z kart|aplikac|^kup\b|"
                  r"gratis|taniej|^(drugi|trzeci|czwart)|najtansz|tansz[ya]\b|dotyczy|za grosz|^\d+\s*%|^-|oferta|"
                  r"obowiazuj|kupon")
# warunek doklejony do nazwy w tym samym wierszu („… Pikok od Krajana Trzecia, najtańsza za grosz”)
CUT = re.compile(r"\s+(trzeci|trzecia|trzecie|drugi|druga|drugie|dotyczy|najtańsz|tańsz|szczeg[oó][lł])\w*\b.*$", re.I)
NON_FOOD = re.compile(r"gry\b|puzzl|zabawk|klock|robot|telewiz|smartfon|telefon|laptop|odziez|ubran|buty\b|obuwi|"
                      r"pizam|skarpet|bielizn|znicz|wklad|swiec|ksiazk|zeszyt|narzedz|ogrod|rower|mebl|posciel|"
                      r"recznik(?!.*papier)|garnk|patelni|naczyni|lamp|dekorac|choink|kwiat|rosli|torb[ya]|"
                      r"do pakowania|ozdob|walizk|zelazk|generator|plecak|odkurzacz|czajnik|suszark|prostownic|"
                      r"lokowk")
ALCOHOL = re.compile(r"\b(piwo|piwa|wino|wina|wodk|whisk|likier|brandy|gin|rum|prosecco|szampan|nalewk|cydr|alkohol)")
GRATIS = re.compile(r"^(?:kup\s*)?(\d{1,2})\s*\+\s*(\d{1,2})(?:\s*gratis)?\b")
PERCENT = re.compile(r"^(?:-|–|az\s*|do\s*|nawet\s*|minimum\s*|min\.?\s*)?\s*(\d{1,2})\s*%")
SECOND_WORDS = re.compile(r"drugi|tanszy|najtanszy|2\.\s*(szt|produkt)|przy zakupie\s*2\b|co drugi")
UP_TO = re.compile(r"(^|\s)(do|az|nawet)(\s|$|-|\d)")
AT_LEAST = re.compile(r"minimum|min\.")
LOYALTY = re.compile(r"z\s*kart|aplikac|\bapk|lidl\s*plus|kupon|moja\s*biedronk|mój carrefour|moj carrefour")
SECOND_FOR = re.compile(r"(drugi|2\.)\D{0,20}za\s*(\d{1,2})\s*(z[lł]|gr)\b|za\s*(\d{1,2})\s*(z[lł]|gr)\D{0,6}drugi")


def _letters(text):
    return sum(c.isalpha() for c in text)


def _row(ln, lines, used):
    """Wiersz razem z kawałkami tego samego wiersza po prawej („WSZYSTKIE” + „KAWY” innej wysokości)."""
    parts = [ln]
    while True:
        last = parts[-1]
        nxt = [o for o in lines if o not in parts and o not in used and o.x0 >= last.x1 - 2
               and o.x0 - last.x1 <= 0.8 * max(o.h, last.h) and abs(o.cy - ln.cy) <= 0.35 * max(o.h, ln.h)
               and 0.5 * ln.h <= o.h <= 2.0 * ln.h and not STOP.search(o.f) and _letters(o.text) >= 2]
        if not nxt:
            break
        parts.append(min(nxt, key=lambda o: o.x0))
    if len(parts) == 1:
        return ln, parts
    merged = T.Line(dict(text=" ".join(o.text for o in parts), x0=min(o.x0 for o in parts),
                         y0=min(o.y0 for o in parts), x1=max(o.x1 for o in parts), y1=max(o.y1 for o in parts)))
    return merged, parts


def _title_blocks(lines, small):
    """Nagłówki „WSZYSTKIE …” z ciągiem dalszych wierszy pod spodem (równo do lewej albo prawej)."""
    out = []
    for first in lines:
        if not START.search(first.f) or NOT_TITLE.search(first.f) or first.h < 1.25 * small:
            continue
        if first.w < 1.5 * first.h:  # tekst pionowy („w s z y s t k i e” w bocznym pasku)
            continue
        used = set()
        ln, parts = _row(first, lines, used)
        used.update(parts)
        block = [ln]
        while len(block) < 6:
            last = block[-1]
            nxt = [o for o in lines if o not in used and 0 <= o.y0 - last.y0 <= 1.9 * last.h
                   and o.y0 > last.y0 + 0.4 * min(last.h, o.h)
                   and (abs(o.x0 - block[0].x0) <= 0.6 * first.h or abs(o.x1 - block[0].x1) <= 0.6 * first.h)
                   and 0.6 * first.h <= o.h <= 1.6 * first.h]
            if not nxt:
                break
            top = min(nxt, key=lambda o: o.y0)
            same_row = [o for o in nxt if abs(o.cy - top.cy) <= 0.35 * max(o.h, top.h)]
            o, parts = _row(min(same_row, key=lambda o: o.x0), lines, used)
            if STOP.search(o.f) or _letters(o.text) < 2:
                break
            used.update(parts)
            block.append(o)
        out.append((block, used))
    return out


def _joined(lines):
    """Duża liczba i „%” obok („50” „%” – dwa kawałki różnej wysokości) jako jeden wiersz „50%”."""
    out = list(lines)
    for ln in lines:
        if not re.fullmatch(r"-?\s*\d{1,2}", ln.f):
            continue
        pct = [o for o in lines if o.f.strip() == "%" and -0.2 * ln.h <= o.x0 - ln.x1 <= 0.6 * ln.h
               and o.y0 >= ln.y0 - 0.3 * ln.h and o.y1 <= ln.y1 + 0.3 * ln.h]
        if pct:
            o = pct[0]
            out.append(T.Line(dict(text=ln.text + "%", x0=ln.x0, y0=min(ln.y0, o.y0), x1=o.x1, y1=max(ln.y1, o.y1))))
    return out


def _badges(lines, title_h):
    """Duże plakietki z warunkiem: „3+3”, „-50%”, „DRUGI ZA 1 zł”."""
    out = []
    for ln in lines:
        t = ln.f.replace(" ", "") if re.fullmatch(r"[\dkup\s+gratis]+", ln.f) else ln.f
        m = GRATIS.search(t)
        if m and ln.h >= 1.4 * title_h and 0 < int(m[1]) <= 20 and 0 < int(m[2]) <= 20:
            out.append(dict(kind="gratis", qty=int(m[1]), free=int(m[2]), line=ln))
            continue
        m = PERCENT.search(ln.f)
        if m and ln.h >= 1.4 * title_h and 5 <= int(m[1]) <= 90:
            out.append(dict(kind="percent", percent=int(m[1]), line=ln))
            continue
        m = SECOND_FOR.search(ln.f)
        if m and ln.h >= 1.0 * title_h:
            value = int(m[2] or m[4])
            unit = m[3] or m[5]
            out.append(dict(kind="second_for", value=value / 100 if unit == "gr" else float(value), line=ln))
    return out


def _gap(a, b):
    """Odległość dwóch prostokątów (0, gdy nachodzą na siebie)."""
    dx = max(a[0] - b[2], b[0] - a[2], 0)
    dy = max(a[1] - b[3], b[1] - a[3], 0)
    return (dx * dx + dy * dy) ** 0.5


def _box(lines):
    return (min(ln.x0 for ln in lines), min(ln.y0 for ln in lines), max(ln.x1 for ln in lines), max(ln.y1 for ln in lines))


def _near(lines, box, pad):
    x0, y0, x1, y1 = box
    return [ln for ln in lines if ln.x1 >= x0 - pad and ln.x0 <= x1 + pad and ln.y1 >= y0 - pad and ln.y0 <= y1 + pad]


GENERIC = set("""wszystkie wszystkich produkty produktow artykuly wybrane rodzaje marki marek linii i oraz do z ze w na dla
paczkowane pakowane suszone energetyczne roslinne niechlodzone konserwowe swiateczne swiatecznej skladniki ciast
mrozone mrozonki chlodzone biale bialy""".split())


# rodzaje produktów z nagłówków promocji – do rozdzielania sklejonych słów
WORDS = set("""wszystkie produkty artykuly desery skladniki chrupki prazynki karmy karma wafle ciastka ciasteczka
napoje soki jogurty jogurt sery serki kawy kawa herbaty herbata slodycze czekolady cukierki batony mrozonki lody
wedliny kielbasy kabanosy parowki konserwy rybne pomidory suszone przyprawy makarony makaron ryby kasze ryze
platki musli chipsy paluszki orzeszki bakalie dzemy miody oleje sosy pierogi uszka pizze zupy dania gotowe
polski polskie cukier maka sol mleko mleczne maslo smietany kefiry twarogi pieczywo chleby bulki natural
naturalne energetyczne gazowane niegazowane woda wody paczkowane pakowane kosmetyki kosmetyk platki patyczki
plyny musy sloiczkach wieprzowe wieprzowo wolowe smoothie smoothies lososiem groszki kukurydze skyry chusteczki
nektary oliwy smietany zmywarki owoce owocowe warzywa grzyby orzechy przekaski mieso miesa miesne rybne kabanos""".split())


def tidy_words(name):
    """Nazwa promocji z wersalików: słowa ogólne i rodzaje produktów małymi literami, marki z wielkiej
    („WSZYSTKIE NAPOJE ENERGETYCZNE RED BULL” → „Wszystkie napoje energetyczne Red Bull”)."""
    from .model import _NAME_RULES, BRAND_WORD
    out = []
    for i, word in enumerate(name.split()):
        f = T.fold(word).strip(",.:;")
        generic = f in GENERIC or (any(rx.search(f) for _cat, rx in _NAME_RULES) and not BRAND_WORD.match(f))
        if word.isupper() or word.istitle():
            w = word.lower() if generic else word[:1].upper() + word[1:].lower()
            if "-" in w and not generic:
                w = "-".join(p[:1].upper() + p[1:] for p in w.split("-"))
            word = w
        out.append(word)
    text = " ".join(out)
    text = re.sub(r"(\d)\s*(G|KG|ML|L)\b", lambda m: m[1] + " " + m[2].lower(), text)
    return text[:1].upper() + text[1:]


def unglue(name, words):
    """Słowa sklejone przez OCR („PRODUKTYBONDUELLE”, „CIASTKAIWAFLE”) → rozdzielone, gdy części są w słowniku
    [words] (słowa bez polskich znaków)."""
    words = set(words) | WORDS

    def split(token):
        f = T.fold(token)
        if len(f) < 7 or not f.isalpha() or f in words:
            return None
        # znane słowo na początku albo na końcu, reszta – marka („produktybonduelle”, „wszystkiekarmy”)
        for w in sorted(words, key=len, reverse=True):
            if len(w) >= 5 and f.startswith(w) and len(f) - len(w) >= 3:
                rest = token[len(w):]
                if T.fold(rest).startswith("i") and T.fold(rest)[1:] in words:
                    return token[:len(w)] + " " + rest[:1] + " " + rest[1:]
                more = split(rest)
                # po rodzaju produktu („produkty”, „kosmetyki”) może stać nieznana marka; po innym słowie –
                # tylko znane słowo („szamponetki” to nie „szampon etki”)
                if more or T.fold(rest) in words or w in HEADS:
                    return token[:len(w)] + " " + (more or rest)
                if len(w) >= 7:
                    return None  # krótszy początek („produkt” + „yeden”) byłby gorszy
        if f[:1] in ("i", "z", "w") and (f[1:] in words or (len(f) > 8 and split(token[1:]))):
            return token[:1] + " " + (split(token[1:]) or token[1:])  # „igroszki”, „złososiem”, „iprażynkitop”
        if f[:2] in ("do", "na", "ze") and f[2:] in words:
            return token[:2] + " " + token[2:]  # „dozmywarki”
        best = {0: []}
        for i in range(len(f)):
            if i not in best:
                continue
            for j in range(i + 1, len(f) + 1):
                part = f[i:j]
                if (part in words and len(part) >= 3) or (part in ("i", "z", "w") and 0 < i and j < len(f)):
                    if j not in best or len(best[j]) > len(best[i]) + 1:
                        best[j] = best[i] + [(i, j)]
        parts = best.get(len(f))
        if not parts or len(parts) < 2:
            return None
        return " ".join(token[i:j] for i, j in parts)

    def token(t):
        m = re.fullmatch(r"(.*?)([,.;:]*)", t)
        if "-" in m[1]:  # „iwieprzowo-wołowe”
            head, rest = m[1].split("-", 1)
            return (split(head) or head) + "-" + rest + m[2]
        return (split(m[1]) or m[1]) + m[2]

    return " ".join(token(t) for t in name.split())


SMALL = {"i", "w", "z", "ze", "do", "na", "dla", "od", "oraz", "lub", "o"}
HEADS = WORDS | GENERIC


def _cap(word):
    return "-".join(p[:1].upper() + p[1:] for p in word.split("-"))


def nice(text, brands=None):
    """Nazwa promocji z wersalików → zdanie: małe litery, a marki z wielkiej – słowa ze zbioru [brands]
    (marki z nazw produktów innych sieci) i słowa po „marki/marek” („WSZYSTKIE HERBATY LIPTON” →
    „Wszystkie herbaty Lipton”). Bez zbioru marek – tidy_words (rodzaje produktów małymi, reszta wielkimi)."""
    text = re.sub(r"\s+", " ", text).strip(" ,.;:*")
    if T.upper_ratio(text) < 0.7:
        # w nazwie pisanej zdaniem wersaliki tylko w kawałku („WODA NAŁĘCZOWIANKA 1,5L: lekko gazowana”)
        text = re.sub(r"\b[A-ZĄĆĘŁŃÓŚŹŻ]{2,}(?:[\s,.]+[A-ZĄĆĘŁŃÓŚŹŻ0-9]{2,})+\b",
                      lambda m: nice(m[0], brands) if T.upper_ratio(m[0]) >= 0.7 else m[0], text)
        if brands:  # marka z logo odczytana małymi literami („wszystkie produkty persil”)
            head, _, rest = text.partition(" ")
            text = head + " " + re.sub(r"[a-ząćęłńóśźż][a-ząćęłńóśźż-]+", lambda m: _cap(m[0]) if (
                T.fold(m[0]) in brands and T.fold(m[0]) not in SMALL) else m[0], rest) if rest else head
        return re.sub(r"(\d)\s*(G|KG|ML|L)\b", lambda m: m[1] + " " + m[2].lower(), text)
    if brands is None:
        out = tidy_words(text)
    else:
        words = []
        for word in text.lower().split():
            f = T.fold(word).strip(",.:;()")
            if f in brands and f not in SMALL:
                word = "-".join(p[:1].upper() + p[1:] for p in word.split("-"))
            words.append(word)
        out = " ".join(words)
    # po „marki/marek” same marki (bez spójników i jednostek)
    out = re.sub(r"\b(marki|marek)\s+(.+)$", lambda m: m[1] + " " + " ".join(
        w if T.fold(w).strip(",.:;()") in SMALL or re.match(r"\d", w) else "-".join(p[:1].upper() + p[1:] for p in w.split("-"))
        for w in m[2].split()), out, flags=re.I)
    out = re.sub(r"(\d)\s*(G|KG|ML|L)\b", lambda m: m[1] + " " + m[2].lower(), out)
    return out[:1].upper() + out[1:]


def _name(block, brands=None):
    text = " ".join(ln.text for ln in block)
    text = re.sub(r"\s+", " ", text).strip(" ,.;:*")
    text = re.sub(r"\*+", "", text).strip(" ,.;:")
    text = CUT.sub("", text).strip(" ,.;:")
    return nice(text, brands)


def page_deals(lines, small=None, max_gap=None, brands=None):
    """Promocje z jednej strony: [{name, promo, upTo, atLeast, secondFor, box, context}]."""
    if not lines:
        return []
    small = small or T.unit_height(lines)
    found = []
    joined = _joined(lines)
    for block, used in _title_blocks(lines, small):
        th = min(ln.h for ln in block)
        box = _box(block)
        badges = [b for b in _badges(joined, th) if b["line"] not in used]
        limit = max_gap or 7 * th
        cands = [(b, _gap(box, _box([b["line"]]))) for b in badges]
        cands = [(b, g) for b, g in cands if g <= limit]
        if not cands:
            continue
        badge, _g = min(cands, key=lambda bg: bg[1])
        region = _box(block + [badge["line"]])
        context = " ".join(ln.f for ln in sorted(_near(lines, region, 0.3 * th), key=lambda ln: (ln.y0, ln.x0)))
        deal = dict(name=_name(block, brands), box=dict(zip(("x0", "y0", "x1", "y1"), region)), context=context,
                    loyalty=bool(LOYALTY.search(context)))
        if badge["kind"] == "gratis":
            deal["promo"] = dict(type="BUY_GET", qty=badge["qty"], free=badge["free"])
        elif badge["kind"] == "second_for":
            deal["promo"] = dict(type="MULTI_BUY", qty=2)
            deal["secondFor"] = badge["value"]
        else:
            around = [ln for ln in _near(lines, _box([badge["line"]]), 1.2 * badge["line"].h) if ln not in used]
            near_badge = " ".join(ln.f for ln in around)
            if SECOND_WORDS.search(near_badge):
                deal["promo"] = dict(type="NTH_DISCOUNT", qty=2, percent=badge["percent"])
            else:
                deal["promo"] = dict(type="DISCOUNT", percent=badge["percent"])
            # „do -50%”, „AŻ DO”, „NAWET” – krótkie słowo przy samej plakietce, nie „do” z nazwy albo opisu
            short = " ".join(ln.f for ln in around if len(ln.f) <= 10)
            if UP_TO.search(badge["line"].f) or UP_TO.search(" " + short + " "):
                deal["upTo"] = True
            elif AT_LEAST.search(badge["line"].f + " " + short):
                deal["atLeast"] = True
        found.append(deal)
    return found


def to_deal(store_id, local_id, d, *, flyer, page_no, days, note_extra=()):
    """Promocja z odczytu → słownik feedu; None, gdy to alkohol, towar przemysłowy albo nazwa bez treści."""
    name = d["name"]
    f = T.fold(name)
    words = [w for w in re.findall(r"[a-z]{3,}", f) if w not in ("wszystkie", "wszystkich", "produkty", "marki", "marek",
                                                                  "wybrane", "rodzaje", "artykuly")]
    if not words or ALCOHOL.search(f) or NON_FOOD.search(f):
        return None
    if re.search(r"mniejszej|opakowanie\s*o|produkt\s*za|za\s*1\s*z|szukaj|standzie", f):
        return None  # „gratis: opakowanie o mniejszej wadze” – to nie nazwa promocji
    cat, _food = category_for(None, name)
    pr = dict(d["promo"])
    if d.get("loyalty"):
        pr["loyalty"] = True
    notes = list(note_extra)
    notes.append(f"{flyer['title']}, str. {page_no}")
    out = {
        "id": f"deal:{store_id}:{local_id}",
        "storeId": store_id,
        "name": name[:1].upper() + name[1:],
        "promo": pr,
        "validFrom": days[0].isoformat(),
        "validTo": days[1].isoformat(),
        "note": " · ".join(notes),
    }
    for key in ("upTo", "atLeast", "secondFor", "price"):
        if d.get(key):
            out[key] = d[key]
    if cat:
        out["category"] = cat
    if flyer.get("url"):
        out["url"] = flyer["url"]
    return out


def dedupe(deals):
    """Ta sama promocja z dwóch gazetek albo stron (rozkładówka) – raz; gdy terminy zawierają się jeden
    w drugim („Cukier biały, 1kg” 11–13.12 i „Cukier biały, 1 kg” 10–13.12), zostaje dłuższy."""
    def key(d):
        p = d["promo"]
        return (re.sub(r"[^a-z0-9]", "", T.fold(d["name"])), p.get("type"), p.get("qty"), p.get("free"),
                p.get("percent"), d.get("secondFor"), d.get("price"))

    out = []
    for d in deals:
        k = key(d)
        for i, o in enumerate(out):
            if key(o) != k:
                continue
            if o["validFrom"] <= d["validFrom"] and d["validTo"] <= o["validTo"]:
                break  # mieści się w już zapisanej
            if d["validFrom"] <= o["validFrom"] and o["validTo"] <= d["validTo"]:
                out[i] = d
                break
        else:
            out.append(d)
    return out


def text_lines(page):
    """Strona z warstwą tekstu (kaufland.pdf_text_pages) → wiersze jak z OCR (kawałki jednej wysokości)."""
    from .kaufland import segments
    return [T.Line(dict(text=sg["text"], x0=sg["x0"], y0=sg["y0"], x1=sg["x1"], y1=sg["y1"]))
            for ws in page["lines"] for sg in segments(ws) if sg["text"].strip()]


def text_page(page, page_no, flyer, store_id, days_fn=None):
    """Promocje ze strony z warstwą tekstu. [days_fn](box) → (od, do) okresu, w którym stoi promocja."""
    lines = text_lines(page)
    out = []
    for i, d in enumerate(page_deals(lines, brands=(flyer.get("vocab") or {}).get("brands"))):
        days = (days_fn(d["box"]) if days_fn else None) or (flyer["start"], flyer["end"])
        deal = to_deal(store_id, f"{flyer['id']}-{page_no}-d{i}", d, flyer=flyer, page_no=page_no, days=days)
        if deal:
            out.append(deal)
    return out


def ocr_page(raw_lines, page_no, flyer, store_id, default_days):
    """Promocje ze strony odczytanej przez OCR; okres z pasa z datami nad promocją albo okres gazetki."""
    lines = T.lines_of(raw_lines)
    if not lines:
        return []
    u = T.unit_height(lines)
    width = max(ln.x1 for ln in lines)
    marks = T.banners(lines, u, width, flyer["start"])
    page_top = 0.08 * max(ln.y1 for ln in lines)
    out = []
    for i, d in enumerate(page_deals(lines, u, brands=(flyer.get("vocab") or {}).get("brands"))):
        b = d["box"]
        found = T.parse_range(d["context"], flyer["start"]) if re.search(r"\bod\b.*\bdo\b", d["context"]) else None
        days = found or T.banner_for((b["x0"] + b["x1"]) / 2, b["y0"], marks, width, shelf=3 * u,
                                     page_top=page_top) or default_days
        d["name"] = ocr_tidy(d["name"], flyer.get("vocab"))
        deal = to_deal(store_id, f"{flyer['id']}-{page_no}-d{i}", d, flyer=flyer, page_no=page_no, days=days)
        if deal:
            out.append(deal)
    return out


POLISH = set("ąćęłńóśźżĄĆĘŁŃÓŚŹŻ")


def ocr_tidy(name, vocab=None):
    """Błędy OCR w nazwie: obce kreski („màrki” → „marki”) i sklejone słowa („dozmywarki”, „iśmietany”)."""
    # tylko kreski, których nie ma w nazwach marek („à”, „â”); „Café”, „Müller” zostają
    name = unicodedata.normalize("NFC", "".join(
        ch if ord(ch) < 128 or ch in POLISH else
        "".join(c for c in unicodedata.normalize("NFKD", ch) if c not in "\u0300\u0302") for ch in name))
    words = {w for w in ((vocab or {}).get("folded") or {}) if len(w) >= 3}
    return unglue(name, words)


def split(items):
    """Lista z parsera gazetki → (oferty z ceną, promocje bez ceny)."""
    offers = [o for o in items if not o["id"].startswith("deal:")]
    deals = [o for o in items if o["id"].startswith("deal:")]
    return offers, deals
