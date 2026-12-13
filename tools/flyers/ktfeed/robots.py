"""robots.txt: czy wolno pobrać adres (grupa „*” albo nasza, Allow/Disallow ze znakami * i $).

Moduł urllib.robotparser nie rozumie symboli wieloznacznych („Disallow: *?offset=*”), dlatego własne dopasowanie:
najdłuższa pasująca reguła wygrywa, przy remisie – Allow (jak w RFC 9309).
"""
import re
import urllib.error


class Rules:
    def __init__(self, text, agent="KtoTaniej-feed"):
        self.rules = []  # (allow, wzorzec, długość)
        groups, current, in_rules = {}, [], False
        for raw in (text or "").splitlines():
            line = raw.split("#", 1)[0].strip()
            if ":" not in line:
                continue
            key, value = (p.strip() for p in line.split(":", 1))
            key = key.lower()
            if key == "user-agent":
                if in_rules:  # nowa grupa
                    current, in_rules = [], False
                current.append(value.lower())
                groups.setdefault(value.lower(), [])
            elif key in ("allow", "disallow") and current:
                in_rules = True
                if value:
                    for name in current:
                        groups[name].append((key == "allow", value))
        own = agent.lower()
        chosen = next((rules for name, rules in groups.items() if name != "*" and name in own), None)
        for allow, path in chosen if chosen is not None else groups.get("*", []):
            self.rules.append((allow, _pattern(path), len(path)))

    def allowed(self, path):
        """[path] – ścieżka z zapytaniem („/h/napoje/h10071022?offset=12”)."""
        best = None
        for allow, rx, length in self.rules:
            if rx.match(path) and (best is None or length > best[1] or (length == best[1] and allow)):
                best = (allow, length)
        return best is None or best[0]


def _pattern(path):
    anchored = path.endswith("$")
    body = re.escape(path[:-1] if anchored else path).replace(r"\*", ".*")
    return re.compile(body + ("$" if anchored else ""))


def load(fetcher, base):
    """Reguły strony. 401/403 przy robots.txt – strona nie chce automatów (wyjątek); 404 – wszystko wolno."""
    try:
        return Rules(fetcher.get(base + "/robots.txt", accept="text/plain"))
    except urllib.error.HTTPError as e:
        if e.code in (401, 403):
            raise PermissionError(f"robots.txt: HTTP {e.code} – strona nie pozwala na automaty") from e
        if 400 <= e.code < 500:
            return Rules("")
        raise
