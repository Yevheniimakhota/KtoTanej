"""Zdjęcia produktów z Open Food Facts dla ofert z gazetek (bez kodu EAN).

Gazetka podaje tylko nazwę („Twaróg sernikowy Président, 1 kg”), więc szukamy produktu po nazwie
w bazie produktów Open Prices (kopia Open Food Facts, z tego samego korzysta aplikacja): rodzaj produktu
w nazwie i marka („majonez” + „Winiary”). Wyszukiwarka search.openfoodfacts.org prawie nic nie znajdowała.
Zdjęcie bierzemy tylko wtedy, gdy zgadza się marka (albo wszystkie słowa nazwy), żeby przy maśle jednej
firmy nie pokazać masła innej. Wyniki (także „nie znaleziono”) zapamiętujemy w cache.json, więc każdą
nazwę sprawdzamy raz na kilka tygodni.
"""
import json
import re
import time
import unicodedata
import urllib.parse
import urllib.request

PRODUCTS = "https://prices.openfoodfacts.org/api/v1/products"
UA = "KtoTaniej-feed/1.0 (github.com/Yevheniimakhota/KtoTanej)"
RETRY_MISS_DAYS = 7
MATCH_VERSION = 4  # zmiana zasad dopasowania = nowe wyszukiwanie dla zapamiętanych nazw
# słowa po fold() (bez polskich znaków)
STOP = {"z", "ze", "w", "we", "i", "na", "do", "od", "dla", "bez", "o", "lub", "a", "la", "x", "g", "kg", "ml", "l",
        "szt", "op", "opak", "oraz", "po", "mix", "rozne", "rodzaje", "rodzaj", "rodz", "wybrane", "xxl", "xl", "pak"}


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
        # pewne dopasowanie: marka i co najmniej połowa słów, w tym choć jedno słowo spoza marki („Ogórki Well
        # Done” to nie łosoś tej samej marki); jedno słowo („Kasia”) to za mało. Bez marki („Ciasto francuskie”)
        # zdjęcie pokazywałoby produkt jakiejś innej firmy – nie bierzemy.
        product_ok = bool((want - brands) & named)
        if len(want) < 2 or not (brand_ok and product_ok and score >= 0.5):
            continue
        rank = (score, brand_ok)
        if best is None or rank > best[0]:
            best = (rank, img)
    return best[1] if best else None


def brands_in(name):
    """Słowa, które mogą być marką: pisane wielką literą (nie pierwsze), albo pierwsze wersalikami („LAY'S”)."""
    tokens = [t for t in re.findall(r"[^\W_]+", name or "") if not t.isdigit() and len(t) >= 2 and fold(t) not in STOP]
    out = []
    for i, t in enumerate(tokens):
        if (i > 0 and t[0].isupper()) or (i == 0 and len(t) >= 3 and t.isupper() and len(tokens) > 1):
            out.append(i)
    return tokens, out


def plan(name):
    """Zapytania (rodzaj produktu, marka): „Majonez dekoracyjny Winiary” → („majonez”, „winiary”). Marka jest
    zwykle na końcu nazwy, więc zaczynamy od ostatniego słowa pisanego wielką literą; gdy marka jest pierwsza
    („LAY'S Chipsy solone”), rodzaj to drugie słowo. Bez słowa, które może być marką – nie szukamy."""
    tokens, brands = brands_in(name)
    out = []
    for i in reversed(brands):
        kind = tokens[1] if i == 0 else tokens[0]
        q = (kind.lower(), tokens[i].lower())
        if q not in out and q[0] != q[1]:
            out.append(q)
    return out[:2]


class PhotoFinder:
    """Szuka zdjęć z limitem zapytań na jedno uruchomienie; [cache] – {klucz: {url, at}}."""

    def __init__(self, cache=None, budget=400, pause=0.4, search=None, now=None, deadline=None):
        # wpisy z dawnych zasad dopasowania i tak szukamy od nowa – nie trzymamy ich w cache.json
        self.cache = {k: v for k, v in (cache or {}).items() if isinstance(v, dict) and v.get("v") == MATCH_VERSION}
        self.budget = budget
        self.pause = pause
        self.requests = 0
        self._search = search or self._http_search
        self.now = now or time.time
        self.deadline = deadline  # time.time(), po którym nie pytamy już wyszukiwarki (reszta – następnym razem)

    def _http_search(self, name_like, brand_like):
        params = {"product_name__like": name_like, "size": 30, "order_by": "-unique_scans_n"}
        if brand_like:
            params["brands__like"] = brand_like
        req = urllib.request.Request(PRODUCTS + "?" + urllib.parse.urlencode(params), headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=20) as r:
            items = json.load(r).get("items") or []
        # w formacie, którego oczekuje pick(): marki jako lista, zdjęcie przodu opakowania
        return [{"product_name": i.get("product_name") or "", "brands": (i.get("brands") or "").split(","),
                 "image_front_url": i.get("image_url")} for i in items]

    def _query(self, q, poland):
        if self.requests >= self.budget or (self.deadline and time.time() > self.deadline):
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
        queries = plan(name)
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


def add_missing(offers, photos):
    """Zdjęcia z Open Food Facts dla ofert bez zdjęcia (gazetki w PDF ich nie mają) – we wszystkich sieciach.

    To samo zdjęcie dla produktów o różnych słowach nazwy to niepewne dopasowanie – wtedy go nie dajemy.
    Ten sam produkt w kilku sieciach („Margaryna Kasia” i „Margaryna Kasia, 250 g”) ma te same słowa.
    Zwraca liczbę ofert, którym dodaliśmy zdjęcie.
    """
    if not photos:
        return 0
    found = {}
    for o in offers:
        if o.get("imageUrl"):
            continue
        url = photos.find(o["name"])
        if url:
            found[id(o)] = url
    owners = {}
    for o in offers:
        url = found.get(id(o))
        if url:
            owners.setdefault(url, set()).add(frozenset(fold(w) for w in words(o["name"])))
    added = 0
    for o in offers:
        url = found.get(id(o))
        if url and len(owners[url]) == 1:
            o["imageUrl"] = url
            added += 1
    return added
