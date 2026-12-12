"""Zdjęcia produktów z Open Food Facts dla ofert z gazetek (bez kodu EAN).

Gazetka podaje tylko nazwę („Twaróg sernikowy Président, 1 kg”), więc szukamy produktu po nazwie
w wyszukiwarce Open Food Facts (search.openfoodfacts.org) – najpierw wśród produktów sprzedawanych
w Polsce, potem wszędzie. Zdjęcie bierzemy tylko wtedy, gdy zgadza się marka (albo wszystkie słowa
nazwy), żeby przy maśle jednej firmy nie pokazać masła innej. Wyniki (także „nie znaleziono”)
zapamiętujemy w cache.json, więc każdą nazwę sprawdzamy raz na kilka tygodni.
"""
import json
import re
import time
import unicodedata
import urllib.parse
import urllib.request

SEARCH = "https://search.openfoodfacts.org/search"
UA = "KtoTaniej-feed/1.0 (github.com/Yevheniimakhota/KtoTanej)"
RETRY_MISS_DAYS = 7
MATCH_VERSION = 3  # zmiana zasad dopasowania = nowe wyszukiwanie dla zapamiętanych nazw
STOP = {"z", "ze", "w", "we", "i", "na", "do", "od", "dla", "bez", "o", "lub", "a", "la", "x", "g", "kg", "ml", "l",
        "szt", "op", "opak", "oraz", "po", "mix", "różne", "rodzaje", "wybrane"}


def fold(s):
    s = unicodedata.normalize("NFKD", s.lower().replace("ł", "l"))
    return "".join(c for c in s if not unicodedata.combining(c))


def words(name):
    """Słowa nazwy do wyszukiwania (z polskimi znakami – wyszukiwarka ich nie zamienia)."""
    out = []
    for t in re.findall(r"[^\W_]+", name.lower()):
        if t.isdigit() or fold(t) in STOP or len(t) < 2:
            continue
        out.append(t)
    return out


def key(name):
    return " ".join(fold(w) for w in words(name))


def pick(name, hits):
    """Najlepsze zdjęcie z wyników albo None. Marka musi się zgadzać albo wszystkie słowa nazwy."""
    want = {fold(w) for w in words(name)}
    if not want:
        return None
    best = None
    for h in hits:
        img = h.get("image_front_url") or h.get("image_front_small_url")
        if not img:
            continue
        title = h.get("product_name_pl") or h.get("product_name") or ""
        brands = {fold(w) for b in (h.get("brands") or []) for w in re.findall(r"[^\W_]+", str(b).split(":")[-1])}
        named = {fold(w) for w in words(title)}
        have = named | brands
        score = len(want & have) / len(want)
        brand_ok = bool(brands & want)
        # pewne dopasowanie: wszystkie słowa nazwy albo marka i co najmniej połowa słów, w tym choć jedno słowo
        # spoza marki („Ogórki Well Done” to nie łosoś tej samej marki); jedno słowo („Kasia”) to za mało
        product_ok = bool((want - brands) & named)
        if len(want) < 2 or not (score == 1.0 or (brand_ok and product_ok and score >= 0.5)):
            continue
        rank = (score, brand_ok)
        if best is None or rank > best[0]:
            best = (rank, img)
    return best[1] if best else None


def plan(ws):
    """Zapytania od najdokładniejszego: wyszukiwarka wymaga wszystkich słów, a w bazie nazwy bywają krótsze
    („Actimel” zamiast „Napój Actimel”), więc próbujemy też samą markę (ostatnie słowa) z pierwszym słowem."""
    out = [(" ".join(ws), True), (" ".join(ws), False)]
    if len(ws) >= 3:
        out += [(f"{ws[0]} {ws[-1]}", True), (" ".join(ws[-2:]), False)]
    if len(ws) >= 2:
        out += [(ws[-1], True)]
    seen, res = set(), []
    for q in out:
        if q not in seen:
            seen.add(q)
            res.append(q)
    return res


class PhotoFinder:
    """Szuka zdjęć z limitem zapytań na jedno uruchomienie; [cache] – {klucz: {url, at}}."""

    def __init__(self, cache=None, budget=400, pause=0.4, search=None, now=None):
        self.cache = dict(cache or {})
        self.budget = budget
        self.pause = pause
        self.requests = 0
        self._search = search or self._http_search
        self.now = now or time.time

    def _http_search(self, q, poland):
        params = {"q": f'{q} countries:"en:poland"' if poland else q, "page_size": 10,
                  "fields": "code,product_name,product_name_pl,brands,image_front_url,image_front_small_url"}
        req = urllib.request.Request(SEARCH + "?" + urllib.parse.urlencode(params), headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=20) as r:
            return json.load(r).get("hits") or []

    def _query(self, q, poland):
        if self.requests >= self.budget:
            raise TimeoutError("limit zapytań")
        if self.requests and self.pause:
            time.sleep(self.pause)
        self.requests += 1
        return self._search(q, poland)

    def find(self, name):
        """Adres zdjęcia albo None (także gdy skończył się limit zapytań – spróbujemy następnym razem)."""
        k = key(name)
        if not k:
            return None
        hit = self.cache.get(k)
        if hit is not None and hit.get("v") == MATCH_VERSION:
            if hit.get("url") or self.now() - hit.get("at", 0) < RETRY_MISS_DAYS * 86400:
                return hit.get("url") or None
        queries = plan(words(name))
        try:
            url = None
            for q, poland in queries:
                url = pick(name, self._query(q, poland))
                if url:
                    break
        except TimeoutError:
            return None
        except Exception:  # wyszukiwarka nie odpowiedziała – spróbujemy przy następnym uruchomieniu
            return None
        self.cache[k] = {"url": url or "", "at": int(self.now()), "v": MATCH_VERSION}
        return url
