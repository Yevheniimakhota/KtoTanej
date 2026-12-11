"""Odczyt danych strony Nuxt (__NUXT_DATA__ i _payload.json): płaska tablica z odwołaniami po indeksach."""
import json
import re

_WRAPPERS = {"Ref", "Reactive", "ShallowRef", "ShallowReactive"}
_EMPTY = {"EmptyRef", "EmptyShallowRef"}


def resolve(arr):
    memo = {}

    def res(i):
        if i < 0:  # -1 undefined, -2 dziura, -3 NaN itd.
            return None
        if i in memo:
            return memo[i]
        v = arr[i]
        if isinstance(v, list):
            if v and isinstance(v[0], str):
                tag = v[0]
                if tag in _WRAPPERS:
                    out = res(v[1])
                    memo[i] = out
                    return out
                if tag in _EMPTY:
                    return None
                if tag in ("Date", "RegExp", "BigInt"):
                    return v[1]
                if tag == "Set":
                    return [res(x) for x in v[1:]]
                if tag == "null":
                    return None
                if tag == "Map":
                    return {str(res(v[k])): res(v[k + 1]) for k in range(1, len(v) - 1, 2)}
            out = []
            memo[i] = out
            out.extend(res(x) for x in v)
            return out
        if isinstance(v, dict):
            out = {}
            memo[i] = out
            for k, x in v.items():
                out[k] = res(x) if isinstance(x, int) and not isinstance(x, bool) else x
            return out
        return v

    return res(0)


def from_html(html):
    m = re.search(r'<script[^>]*id="__NUXT_DATA__"[^>]*>(.*?)</script>', html, re.S)
    if not m:
        raise ValueError("brak __NUXT_DATA__ na stronie")
    return resolve(json.loads(m.group(1)))


def find_key(obj, key):
    """Pierwsza wartość klucza [key] w zagnieżdżonych słownikach i listach."""
    stack = [obj]
    while stack:
        o = stack.pop()
        if isinstance(o, dict):
            if key in o:
                return o[key]
            stack.extend(reversed(list(o.values())))
        elif isinstance(o, list):
            stack.extend(reversed(o))
    return None
