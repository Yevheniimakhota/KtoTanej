#!/usr/bin/env python3
"""Buduje feed.json z promocjami sieci dla aplikacji KtoTaniej.

    python3 tools/flyers/feed.py --previous previous.json --out out/feed.json \
        --cache cache.json --cache-out out/cache.json --img-prev prev/img --img-out out/img

Każda sieć osobno: jeśli jej strona nie odpowie, zostają oferty z poprzedniego pliku i opis błędu.
Stokrotka potrzebuje programów pdftotext i pdftoppm (pakiet poppler-utils).
"""
import argparse
import json
import os
import sys
import time
import shutil
from datetime import datetime
from zoneinfo import ZoneInfo

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from ktfeed import aldi, dino, stokrotka  # noqa: E402
from ktfeed.http import Fetcher  # noqa: E402

VERSION = 1
ZONE = ZoneInfo("Europe/Warsaw")
# wycinki zdjęć leżą na gałęzi „data” obok feed.json
IMG_BASE = "https://raw.githubusercontent.com/{repo}/data/img/"


def load(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def keep_images(stores, base, src, dst):
    """Oferty zostawione z poprzedniego przebiegu (błąd albo --only) potrzebują swoich wycinków zdjęć."""
    for store in stores.values():
        for o in store.get("offers") or []:
            url = o.get("imageUrl") or ""
            if not base or not url.startswith(base):
                continue
            rel = url[len(base):]
            target = os.path.join(dst, rel)
            if not os.path.exists(target) and os.path.isfile(os.path.join(src, rel)):
                os.makedirs(os.path.dirname(target), exist_ok=True)
                shutil.copyfile(os.path.join(src, rel), target)


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--previous", default="")
    ap.add_argument("--out", required=True)
    ap.add_argument("--cache-out", default="", help="dane do ponownego użycia w następnym przebiegu (cache.json)")
    ap.add_argument("--cache", default="")
    ap.add_argument("--img-prev", default="", help="wycinki zdjęć z poprzedniego przebiegu")
    ap.add_argument("--img-out", default="", help="katalog na wycinki zdjęć (bez niego oferty bez zdjęć)")
    ap.add_argument("--img-base", default="", help="adres katalogu ze zdjęciami (domyślnie gałąź data)")
    ap.add_argument("--only", default="", help="np. dino,aldi,stokrotka")
    args = ap.parse_args(argv)

    previous = load(args.previous) if args.previous else {}
    cache = load(args.cache) if args.cache else {}
    today = datetime.now(ZONE).date()
    fetcher = Fetcher()
    stores = {}
    new_cache = {}
    only = set(filter(None, args.only.split(",")))
    img_base = args.img_base or IMG_BASE.format(repo=os.environ.get("GITHUB_REPOSITORY") or "Yevheniimakhota/KtoTanej")

    def run(store_id, fn):
        if only and store_id not in only:
            if store_id in (previous.get("stores") or {}):
                stores[store_id] = previous["stores"][store_id]
            return
        started = time.time()
        try:
            offers, flyers = fn()
            stores[store_id] = {"fetchedAt": int(time.time() * 1000), "offers": offers, "flyers": flyers}
            print(f"{store_id}: OK w {time.time() - started:.0f} s")
        except Exception as e:  # sieć nie odpowiedziała – zostaje poprzednie pobranie
            old = (previous.get("stores") or {}).get(store_id) or {"fetchedAt": 0, "offers": [], "flyers": []}
            stores[store_id] = {**old, "error": f"{type(e).__name__}: {e}"[:300]}
            print(f"{store_id}: BŁĄD {e}", file=sys.stderr)

    def run_dino():
        offers, flyers, details = dino.fetch(fetcher, today, cache.get("dino"))
        new_cache["dino"] = details
        return offers, flyers

    def run_stokrotka():
        offers, flyers, parsed = stokrotka.fetch(
            fetcher, today, cache.get("stokrotka"),
            img_prev=os.path.join(args.img_prev, "") if args.img_prev else None,
            img_out=args.img_out or None,
            img_base=img_base,
        )
        new_cache["stokrotka"] = parsed
        return offers, flyers

    run("dino", run_dino)
    run("aldi", lambda: (aldi.fetch(fetcher), []))
    run("stokrotka", run_stokrotka)

    for key in ("dino", "stokrotka"):
        if key not in new_cache and cache.get(key):
            new_cache[key] = cache[key]
    if args.img_out and args.img_prev:
        keep_images(stores, img_base, args.img_prev, args.img_out)
    feed = {"version": VERSION, "generatedAt": int(time.time() * 1000), "stores": stores}
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(feed, f, ensure_ascii=False, separators=(",", ":"))
    if args.cache_out:
        with open(args.cache_out, "w", encoding="utf-8") as f:
            json.dump(new_cache, f, ensure_ascii=False, separators=(",", ":"))
    total = sum(len(s.get("offers") or []) for s in stores.values())
    print(f"feed: {total} ofert, {fetcher.requests} zapytań, plik {os.path.getsize(args.out) // 1024} KB")
    # błąd wszystkich sieci = coś poważnego (np. brak sieci) – nie publikujemy
    return 1 if stores and all(s.get("error") for s in stores.values()) else 0


if __name__ == "__main__":
    sys.exit(main())
