#!/usr/bin/env python3
"""Buduje feed.json z promocjami sieci dla aplikacji KtoTaniej.

    python3 tools/flyers/feed.py --previous previous.json --out out/feed.json \
        --cache cache.json --cache-out out/cache.json

Każda sieć osobno: jeśli jej strona nie odpowie, zostają oferty z poprzedniego pliku i opis błędu.
Stokrotka potrzebuje programów pdftotext i pdftoppm (pakiet poppler-utils).

Biedronka, Kaufland, Lidl i Aldi: gazetki w PDF z prywatnego repozytorium Gazetki (zmienna GAZETKI_TOKEN – token
tylko do odczytu). Kaufland, Lidl i Aldi – z warstwy tekstu PDF (pdftotext), Biedronka – OCR stron (pakiety rapidocr
i onnxruntime). Aldi i Lidl: oferty ze stron aldi.pl i lidl.pl (ze zdjęciami) i z gazetek, bez powtórzeń. Bez tokenu
ta część jest pomijana.
"""
import argparse
import json
import os
import sys
import time
from datetime import datetime
from zoneinfo import ZoneInfo

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from ktfeed import aldi, aldi_pdf, auchan, biedronka, carrefour, deals, dino, gazetki, kaufland, lidl_pdf  # noqa: E402
from ktfeed import lidl_web  # noqa: E402
from ktfeed import model, offphoto, stokrotka  # noqa: E402
from ktfeed import textflyer, validate  # noqa: E402
from ktfeed.http import Fetcher  # noqa: E402

VERSION = 1
# sieci czytane z gazetek w PDF (repozytorium Gazetki) i ich parsery; najpierw szybkie (tekst), potem OCR
GAZETKI_PARSERS = {"kaufland": kaufland, "lidl": lidl_pdf, "aldi": aldi_pdf, "biedronka": biedronka,
                   "auchan": auchan, "carrefour": carrefour}
WEB_AND_FLYERS = ("aldi", "lidl")  # oferty ze strony sieci uzupełniane ofertami z gazetek
TEXT_STORES = ("dino", "aldi", "stokrotka")  # nazwy z tekstu – słownik do poprawiania nazw z OCR
ZONE = ZoneInfo("Europe/Warsaw")


def load(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--previous", default="")
    ap.add_argument("--out", required=True)
    ap.add_argument("--cache-out", default="", help="dane do ponownego użycia w następnym przebiegu (cache.json)")
    ap.add_argument("--cache", default="")
    ap.add_argument("--no-photos", action="store_true", help="bez szukania zdjęć w Open Food Facts")
    ap.add_argument("--only", default="", help="np. dino,aldi,stokrotka,biedronka")
    ap.add_argument("--gazetki-repo", default=os.environ.get("GAZETKI_REPO") or "Yevheniimakhota/Gazetki")
    ap.add_argument("--ocr-minutes", type=float, default=45, help="ile najwyżej czytać nowe gazetki (OCR)")
    ap.add_argument("--photo-minutes", type=float, default=15, help="ile najwyżej szukać zdjęć w Open Food Facts")
    ap.add_argument("--total-minutes", type=float, default=75, help="po tylu minutach od startu – bez nowych zdjęć")
    ap.add_argument("--summary", default=os.environ.get("GITHUB_STEP_SUMMARY", ""),
                    help="plik, do którego dopisać raport sprawdzenia (w GitHub Actions: $GITHUB_STEP_SUMMARY)")
    args = ap.parse_args(argv)
    started_at = time.time()

    previous = load(args.previous) if args.previous else {}
    cache = load(args.cache) if args.cache else {}
    today = datetime.now(ZONE).date()
    fetcher = Fetcher()
    stores = {}
    new_cache = {}
    only = set(filter(None, args.only.split(",")))
    photos = None if args.no_photos else offphoto.PhotoFinder(cache.get("photos"), budget=1500)

    def run(store_id, fn):
        if only and store_id not in only:
            if store_id in (previous.get("stores") or {}):
                stores[store_id] = previous["stores"][store_id]
            return
        started = time.time()
        try:
            offers, flyers = fn()
            # promocje bez ceny („3+3 na wszystkie jogurty”) osobno – stare wersje aplikacji ich nie znają
            offers, found = deals.split(offers)
            stores[store_id] = {"fetchedAt": int(time.time() * 1000), "offers": offers, "flyers": flyers}
            if found:
                stores[store_id]["deals"] = deals.dedupe(found)
            print(f"{store_id}: OK w {time.time() - started:.0f} s ({len(offers)} ofert, {len(found)} promocji bez ceny)")
        except Exception as e:  # sieć nie odpowiedziała – zostaje poprzednie pobranie
            old = (previous.get("stores") or {}).get(store_id) or {"fetchedAt": 0, "offers": [], "flyers": []}
            stores[store_id] = {**old, "error": f"{type(e).__name__}: {e}"[:300]}
            print(f"{store_id}: BŁĄD {e}", file=sys.stderr)

    def run_dino():
        offers, flyers, details = dino.fetch(fetcher, today, cache.get("dino"))
        new_cache["dino"] = details
        return offers, flyers

    def run_stokrotka():
        if photos:  # wyszukiwarka zdjęć jest wolna – po tym czasie reszta zdjęć przy następnym uruchomieniu
            photos.deadline = time.time() + args.photo_minutes * 60
        offers, flyers, parsed = stokrotka.fetch(fetcher, today, cache.get("stokrotka"), photos=photos)
        new_cache["stokrotka"] = parsed
        return offers, flyers

    run("dino", run_dino)
    run("aldi", lambda: (aldi.fetch(fetcher), []))
    # lidl.pl: wcześniej czytał ją każdy telefon, teraz raz w zadaniu (robots.txt, przerwy; 403 – bez obchodzenia)
    run("lidl", lambda: (lidl_web.fetch(fetcher), []))
    run("stokrotka", run_stokrotka)

    # gazetki w PDF z repozytorium Gazetki (tylko z tokenem – bez niego zostają poprzednie oferty)
    token = os.environ.get("GAZETKI_TOKEN", "").strip()
    gz_cache = dict(cache.get("gazetki") or {})
    if token:
        repo = gazetki.Repo(args.gazetki_repo, token)
        releases = {}
        try:
            releases = repo.releases()
        except Exception as e:  # nie podajemy szczegółów zapytania (token)
            print(f"gazetki: nie udało się pobrać listy wydań ({type(e).__name__})", file=sys.stderr)
        engine = gazetki.O.Ocr()
        deadline = time.time() + args.ocr_minutes * 60
        names = [o["name"] for k in TEXT_STORES for o in (stores.get(k) or {}).get("offers") or []]
        # marki do nazw promocji bez ceny: także z nazw wszystkich sieci z poprzedniego pliku
        names += [o["name"] for s in (previous.get("stores") or {}).values() for o in s.get("offers") or []]
        vocab = biedronka.build_vocab(names)
        for shop, parser in GAZETKI_PARSERS.items():
            web = stores.get(shop) if shop in WEB_AND_FLYERS else None
            if shop not in releases:
                if web is None and shop in (previous.get("stores") or {}) and (not only or shop in only):
                    stores[shop] = previous["stores"][shop]
                continue

            def run_shop(shop=shop, parser=parser, web=web):
                try:
                    offers, shop_cache = gazetki.collect(
                        shop, parser, releases[shop], gz_cache.get(shop), today,
                        repo=repo, ocr=engine, deadline=deadline, vocab=vocab)
                except Exception as e:
                    if web is None:
                        raise
                    print(f"{shop}: gazetki – błąd {type(e).__name__}, zostają oferty ze strony", file=sys.stderr)
                    return web.get("offers") or [], web.get("flyers") or []
                gz_cache[shop] = shop_cache
                if web is None:
                    return offers, []
                # po błędzie strony web ma poprzednie oferty (razem z gazetkowymi) – powtórki odpadają w merge
                priced, found = deals.split(offers)
                return textflyer.merge_with_web(web.get("offers") or [], priced) + found, web.get("flyers") or []

            run(shop, run_shop)
            if web is not None and web.get("error") and shop in stores:
                stores[shop]["error"] = web["error"]
    else:
        print("gazetki: brak GAZETKI_TOKEN – pomijam gazetki z PDF")
        for shop in GAZETKI_PARSERS:
            if shop not in WEB_AND_FLYERS and shop in (previous.get("stores") or {}):
                stores[shop] = previous["stores"][shop]
    if gz_cache:
        new_cache["gazetki"] = gz_cache

    if photos:
        # gazetki w PDF nie mają zdjęć – szukamy ich po nazwie (Dino ma zdjęcia ze strony, Stokrotka – wyżej)
        started = time.time()
        photos.deadline = min(started + args.photo_minutes * 60, started_at + args.total_minutes * 60)
        added = offphoto.add_missing(
            [o for k, s in stores.items() if k not in ("dino", "stokrotka") for o in s.get("offers") or []], photos)
        print(f"zdjęcia: {added} nowych z Open Food Facts w {time.time() - started:.0f} s ({photos.requests} zapytań)")

    for key in ("dino", "stokrotka"):
        if key not in new_cache and cache.get(key):
            new_cache[key] = cache[key]
    if photos:
        new_cache["photos"] = photos.cache
    elif cache.get("photos"):
        new_cache["photos"] = cache["photos"]
    model.fill_categories(item for s in stores.values() for key in ("offers", "deals") for item in s.get(key) or [])
    # oferty bez sensu odpadają, a sieć, która nagle straciła ponad połowę ofert, zostaje z poprzednimi danymi
    report = validate.check(stores, previous.get("stores"), today)
    print(f"sprawdzenie: {report.summary()}")
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as f:
            f.write(report.markdown())
    feed = {"version": VERSION, "generatedAt": int(time.time() * 1000), "stores": stores}
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(feed, f, ensure_ascii=False, separators=(",", ":"))
    if args.cache_out:
        with open(args.cache_out, "w", encoding="utf-8") as f:
            json.dump(new_cache, f, ensure_ascii=False, separators=(",", ":"))
    total = sum(len(s.get("offers") or []) for s in stores.values())
    total_deals = sum(len(s.get("deals") or []) for s in stores.values())
    print(f"feed: {total} ofert, {total_deals} promocji bez ceny, {fetcher.requests} zapytań, "
          f"plik {os.path.getsize(args.out) // 1024} KB")
    # błąd wszystkich sieci = coś poważnego (np. brak sieci) – nie publikujemy
    return 1 if stores and all(s.get("error") for s in stores.values()) else 0


if __name__ == "__main__":
    sys.exit(main())
