#!/usr/bin/env python3
"""Buduje feed.json z promocjami sieci dla aplikacji KtoTaniej.

    python3 tools/flyers/feed.py --previous previous.json --out out/feed.json

Każda sieć osobno: jeśli jej strona nie odpowie, zostają oferty z poprzedniego pliku i opis błędu.
"""
import argparse
import json
import os
import sys
import time
from datetime import datetime
from zoneinfo import ZoneInfo

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from ktfeed import aldi, dino  # noqa: E402
from ktfeed.http import Fetcher  # noqa: E402

VERSION = 1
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
    ap.add_argument("--cache-out", default="", help="dane produktów do ponownego użycia (np. dino-cache.json)")
    ap.add_argument("--cache", default="")
    ap.add_argument("--only", default="", help="np. dino,aldi")
    args = ap.parse_args(argv)

    previous = load(args.previous) if args.previous else {}
    cache = load(args.cache) if args.cache else {}
    today = datetime.now(ZONE).date()
    fetcher = Fetcher()
    stores = {}
    new_cache = {}
    only = set(filter(None, args.only.split(",")))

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

    run("dino", run_dino)
    run("aldi", lambda: (aldi.fetch(fetcher), []))

    if "dino" not in new_cache and cache.get("dino"):
        new_cache["dino"] = cache["dino"]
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
