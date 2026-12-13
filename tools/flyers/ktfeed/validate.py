"""Sprawdzenie feed.json przed publikacją: odrzuca oferty bez sensu, ostrzega o podejrzanych, chroni przed
zepsutym parserem (sieć nagle traci ponad połowę ofert – zostają poprzednie dane).

    report = validate.check(stores, previous_stores, today)
    report.markdown()  # podsumowanie do $GITHUB_STEP_SUMMARY
"""
import re
from collections import Counter, defaultdict

from . import model

# kategorie jedzenia i napojów – cena ponad 500 zł za sztukę/kg to raczej błąd odczytu
FOOD = {model.FRUIT_VEG, model.MEAT, model.FISH, model.DAIRY, model.BAKERY, model.PANTRY, model.SWEETS,
        model.DRINKS, model.FROZEN, model.READY}
MAX_FOOD_PRICE = 500
MAX_REGULAR_RATIO = 4  # cena regularna ponad 4 razy wyższa od promocyjnej – raczej cena za kg albo za zgrzewkę
MIN_LEFT = 0.5  # sieć ma mniej niż połowę ofert z poprzedniego pliku – parser się zepsuł
MIN_PREVIOUS = 20  # przy kilku ofertach (np. tylko alkohol) spadek o połowę bywa naturalny
EXAMPLES = 10


def average_price(price, promo):
    """Cena za sztukę przy spełnieniu warunku (jak PromoMath.bestUnitPrice w aplikacji)."""
    promo = promo or {}
    qty, free, percent = promo.get("qty") or 0, promo.get("free") or 0, promo.get("percent") or 0
    if promo.get("type") == "BUY_GET" and qty > 0 and free > 0:
        return price * qty / (qty + free)
    if promo.get("type") == "NTH_DISCOUNT" and qty > 0:
        return price * (1 - percent / 100 / qty)
    return price


def _bad_name(name):
    text = (name or "").strip()
    return len(text) < 3 or not re.search(r"[^\W_]", text)  # same znaki, bez liter i cyfr


def _label(o):
    price = o.get("price")
    return f"{o.get('name', '')[:60]}" + (f" ({price:.2f} zł)" if isinstance(price, (int, float)) else "")


class StoreReport:
    def __init__(self):
        self.dropped = Counter()
        self.warnings = Counter()
        self.examples = []  # (rodzaj, opis) – pierwsze EXAMPLES
        self.kept_previous = None  # opis, gdy zostały poprzednie dane

    def _add(self, counter, kind, o):
        counter[kind] += 1
        if len(self.examples) < EXAMPLES:
            self.examples.append((kind, _label(o)))

    def drop(self, kind, o):
        self._add(self.dropped, kind, o)

    def warn(self, kind, o):
        self._add(self.warnings, kind, o)


class Report:
    def __init__(self):
        self.stores = defaultdict(StoreReport)

    def markdown(self):
        lines = ["### Sprawdzenie feed.json", "",
                 "| Sieć | Odrzucone | Ostrzeżenia | Uwagi |", "|---|---|---|---|"]
        for store, r in sorted(self.stores.items()):
            dropped = ", ".join(f"{k}: {n}" for k, n in r.dropped.most_common()) or "–"
            warnings = ", ".join(f"{k}: {n}" for k, n in r.warnings.most_common()) or "–"
            lines.append(f"| {store} | {dropped} | {warnings} | {r.kept_previous or ''} |")
        for store, r in sorted(self.stores.items()):
            if r.examples:
                lines += ["", f"**{store}** – przykłady:"]
                lines += [f"- {kind}: {text}" for kind, text in r.examples]
        return "\n".join(lines) + "\n"

    def summary(self):
        return "; ".join(
            f"{s}: odrzucone {sum(r.dropped.values())}, ostrzeżenia {sum(r.warnings.values())}"
            + (f", {r.kept_previous}" if r.kept_previous else "")
            for s, r in sorted(self.stores.items()))


def _check_items(items, report, *, priced):
    out = []
    for o in items:
        price = o.get("price")
        if priced and (not isinstance(price, (int, float)) or price <= 0):
            report.drop("cena ≤ 0", o)
            continue
        if o.get("validFrom") and o.get("validTo") and o["validFrom"] > o["validTo"]:
            report.drop("validFrom > validTo", o)
            continue
        if _bad_name(o.get("name")):
            report.drop("zła nazwa", o)
            continue
        regular = o.get("regularPrice")
        if priced and regular and regular / average_price(price, o.get("promo")) > MAX_REGULAR_RATIO:
            o = {k: v for k, v in o.items() if k != "regularPrice"}
            report.warn("cena regularna > 4× (usunięta)", o)
        if priced and o.get("category") in FOOD and price > MAX_FOOD_PRICE:
            report.warn("jedzenie > 500 zł", o)
        if not o.get("url"):
            report.warn("bez linku", o)
        out.append(o)
    return out


def _valid_count(store, today):
    """Oferty z ceną ważne dziś lub później (oferty po terminie i tak znikają z aplikacji)."""
    day = today.isoformat()
    return sum(1 for o in (store or {}).get("offers") or [] if (o.get("validTo") or "9999") >= day)


def check(stores, previous, today, report=None):
    """Sprawdza i poprawia [stores] (słownik sieci z feed.json) na miejscu. [previous] – sieci z poprzedniego pliku.
    Zwraca raport."""
    report = report or Report()
    previous = previous or {}
    for store_id, store in list(stores.items()):
        r = report.stores[store_id]
        store["offers"] = _check_items(store.get("offers") or [], r, priced=True)
        if store.get("deals"):
            store["deals"] = _check_items(store["deals"], r, priced=False)
        ids = Counter(o.get("id") for key in ("offers", "deals") for o in store.get(key) or [])
        for o in (o for key in ("offers", "deals") for o in store.get(key) or []):
            if ids[o.get("id")] > 1:
                r.warn("powtórzone id", o)
        # zepsuty parser: zamiast ofert zostają poprzednie dane i opis błędu (nie dotyczy sieci, które już
        # mają błąd – wtedy i tak są tam poprzednie dane)
        old = previous.get(store_id)
        before, now = _valid_count(old, today), _valid_count(store, today)
        if old and not store.get("error") and before >= MIN_PREVIOUS and now < before * MIN_LEFT:
            note = f"{now} ofert zamiast {before} – zostają poprzednie dane"
            r.kept_previous = note
            stores[store_id] = {**old, "error": f"Sprawdzenie: {note}"}
    return report
