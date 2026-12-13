"""Gazetki w PDF z prywatnego repozytorium (wydania GitHub, jedno na sieć) → oferty dla aplikacji.

Repozytorium zbiera osobny program właściciela aplikacji. Każde wydanie ma tag sieci („biedronka”, „auchan” …),
pliki PDF aktualnych gazetek i w opisie ukryty indeks:

    <!-- gazetki-index
    {"plik.pdf": {"title": …, "start": "2026-12-10" | null, "end": … | null, "fingerprint": …, "url": …}, …}
    -->

Dostęp tylko z tokenem (sekret GAZETKI_TOKEN w zadaniu GitHub Actions; token tylko do odczytu). Pliki PDF
nigdzie nie trafiają – w feedzie są tylko odczytane ceny. Gazetka przeczytana raz zostaje w cache.json
(po odcisku pliku i wersji parsera), więc OCR działa tylko dla nowych gazetek.
"""
import json
import os
import re
import tempfile
import time
import urllib.error
import urllib.request

from . import ocr as O

API = "https://api.github.com"
INDEX_RE = re.compile(r"<!-- gazetki-index\n(.*?)\n-->", re.S)
USER_AGENT = "KtoTaniej-feed/1.0"


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None  # przekierowanie obsługujemy sami – bez tokenu w zapytaniu do innego serwera


class Repo:
    def __init__(self, repo, token, timeout=60):
        self.repo = repo
        self.token = token
        self.timeout = timeout
        self.requests = 0

    def _req(self, url, accept, auth=True):
        headers = {"User-Agent": USER_AGENT, "Accept": accept, "X-GitHub-Api-Version": "2022-11-28"}
        if auth:
            headers["Authorization"] = f"Bearer {self.token}"
        return urllib.request.Request(url, headers=headers)

    def releases(self):
        """{tag: {"assets": [{id, name, size, updated_at}], "index": {nazwa pliku: dane}}}"""
        out = {}
        page = 1
        while True:
            url = f"{API}/repos/{self.repo}/releases?per_page=100&page={page}"
            with urllib.request.urlopen(self._req(url, "application/vnd.github+json"), timeout=self.timeout) as r:
                items = json.load(r)
            self.requests += 1
            for rel in items:
                m = INDEX_RE.search(rel.get("body") or "")
                try:
                    index = json.loads(m[1]) if m else {}
                except ValueError:
                    index = {}
                out[rel["tag_name"]] = {
                    "assets": [{k: a.get(k) for k in ("id", "name", "size", "updated_at")} for a in rel.get("assets") or []],
                    "index": index,
                }
            if len(items) < 100:
                return out
            page += 1

    def download(self, asset_id, path, max_bytes=1536 * 1024 * 1024):
        """Plik wydania na dysk. GitHub odsyła pod podpisany adres – tam już bez tokenu."""
        url = f"{API}/repos/{self.repo}/releases/assets/{asset_id}"
        opener = urllib.request.build_opener(_NoRedirect)
        try:
            with opener.open(self._req(url, "application/octet-stream"), timeout=self.timeout) as r:
                src = r  # mały plik bywa oddany od razu
                self._save(src, path, max_bytes)
                return
        except urllib.error.HTTPError as e:
            if e.code not in (301, 302, 303, 307, 308):
                raise RuntimeError(f"pobieranie pliku {asset_id}: HTTP {e.code}") from None
            location = e.headers.get("Location")
        finally:
            self.requests += 1
        with urllib.request.urlopen(self._req(location, "application/octet-stream", auth=False),
                                    timeout=self.timeout) as r:
            self._save(r, path, max_bytes)

    @staticmethod
    def _save(r, path, max_bytes):
        total = 0
        with open(path, "wb") as f:
            while True:
                chunk = r.read(1024 * 1024)
                if not chunk:
                    break
                total += len(chunk)
                if total > max_bytes:
                    raise ValueError("plik za duży")
                f.write(chunk)


def pdf_pages(pdf, ocr, deadline):
    """Kolejne strony PDF: {page, lines, reread}. Obrazek strony żyje tylko w czasie jej czytania."""
    for no, (w, _h) in enumerate(O.page_sizes(pdf), 1):
        if time.time() > deadline:
            raise TimeoutError("koniec czasu na OCR")
        image, _dpi = O.render(pdf, no, w)
        lines = ocr.image_lines(image)
        # obrazek strony tylko na czas jej czytania (Carrefour czyta z niego jeszcze żółte cenówki)
        yield {"page": no, "lines": lines, "reread": (lambda box, _img=image: ocr.tag_reads(_img, box)),
               "image": image, "ocr": ocr}


def collect(shop, parser, release, cache, today, *, repo, ocr, deadline, vocab=None, log=print, workdir=None):
    """Oferty sieci [shop] ze wszystkich jej aktualnych gazetek.

    [parser] – moduł z SKIP_FLYER, PARSER_VERSION, flyer_dates(meta, nazwa, dziś) i flyer_offers(strony, gazetka)
    (strony z OCR) albo – gdy TEXT = True – flyer_offers_pdf(plik, gazetka) (warstwa tekstu PDF, bez OCR).
    Zwraca (oferty, nowy cache sieci). Gazetki bez zmian biorą oferty z cache; nowe czytamy od najnowszej,
    dopóki starczy czasu na OCR (reszta w następnym przebiegu)."""
    text = getattr(parser, "TEXT", False)
    index = release.get("index") or {}
    todo = []
    for a in release.get("assets") or []:
        name = a.get("name") or ""
        if not name.lower().endswith(".pdf"):
            continue
        meta = index.get(name) or {}
        title = meta.get("title") or re.sub(r"[-_]+", " ", name[:-4])
        if parser.SKIP_FLYER.search(f"{title} {name}"):
            continue  # alkohol, przemysłowe
        start, end = parser.flyer_dates(meta, name, today)
        if end < today:
            continue
        fp = f"{meta.get('fingerprint') or a.get('size')}:{a.get('updated_at')}"
        todo.append(dict(asset=a, name=name, meta=meta, title=title, start=start, end=end, fp=fp))
    # najpierw gazetki ważne dziś (najnowsze), potem przyszłe – gdy zabraknie czasu na OCR, czekają przyszłe
    todo.sort(key=lambda t: (t["start"] > today, -t["start"].toordinal()))
    new_cache, offers = {}, []
    for t in todo:
        old = (cache or {}).get(t["name"])
        if old and old.get("fp") == t["fp"] and old.get("v") == parser.PARSER_VERSION:
            got = old.get("offers") or []
        elif time.time() > deadline and not text:
            log(f"{shop}: brak czasu na „{t['title']}” – następnym razem")
            if old:  # do tego czasu zostają oferty odczytane poprzednią wersją parsera
                new_cache[t["name"]] = old
                offers += old.get("offers") or []
            continue
        else:
            url = t["meta"].get("url")
            url = url if isinstance(url, str) and re.match(r"https?://", url) else None  # nie ścieżki z dysku
            url = url or getattr(parser, "FLYERS_URL", None)
            flyer = dict(id=str(t["asset"]["id"]), title=t["title"], url=url, start=t["start"],
                         end=t["end"], vocab=vocab)
            started = time.time()
            fd, pdf = tempfile.mkstemp(suffix=".pdf", dir=workdir)
            os.close(fd)
            try:
                repo.download(t["asset"]["id"], pdf)
                if text:
                    got = parser.flyer_offers_pdf(pdf, flyer)
                else:
                    got = parser.flyer_offers(pdf_pages(pdf, ocr, deadline), flyer)
            except TimeoutError:
                log(f"{shop}: „{t['title']}” nie zdążyła – następnym razem")
                if old:
                    new_cache[t["name"]] = old
                    offers += old.get("offers") or []
                continue
            except Exception as e:  # jedna zła gazetka nie psuje pozostałych
                log(f"{shop}: „{t['title']}” – błąd {type(e).__name__}: {str(e)[:200]}")
                if not old:
                    continue
                got = old.get("offers") or []
            finally:
                os.remove(pdf)
            log(f"{shop}: „{t['title']}” – {len(got)} ofert w {time.time() - started:.0f} s")
        new_cache[t["name"]] = {"fp": t["fp"], "v": parser.PARSER_VERSION, "end": t["end"].isoformat(), "offers": got}
        offers += got
    # sieć bez adresów gazetek w indeksie (Carrefour) – link do ogólnej strony gazetek, także dla ofert z cache
    fallback = getattr(parser, "FLYERS_URL", None)
    # ta sama oferta w dwóch gazetkach (np. „Codziennie niskie ceny” i „Tani weekend”) – raz
    seen, out = set(), []
    for o in offers:
        if fallback and not o.get("url"):
            o["url"] = fallback
        if (o.get("validTo") or "9999") < today.isoformat():
            continue
        key = (str(o.get("id", "")).startswith("deal:"), o["name"].lower(), o.get("price"), o.get("validFrom"), o.get("validTo"))
        if key not in seen:
            seen.add(key)
            out.append(o)
    return out, new_cache
