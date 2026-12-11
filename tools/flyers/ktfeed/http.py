"""Uprzejme pobieranie stron: jedno zapytanie naraz, przerwy, ponowienie po błędzie sieci."""
import gzip
import json
import time
import urllib.error
import urllib.request

USER_AGENT = "KtoTaniej-feed/1.0"


class Fetcher:
    def __init__(self, pause=0.4, timeout=40, retries=2):
        self.pause = pause
        self.timeout = timeout
        self.retries = retries
        self._last = 0.0
        self.requests = 0

    def get(self, url, accept="text/html,application/json;q=0.9,*/*;q=0.5"):
        return self.get_bytes(url, accept).decode("utf-8", errors="replace")

    def get_bytes(self, url, accept="*/*", max_bytes=100 * 1024 * 1024):
        for attempt in range(self.retries + 1):
            wait = self._last + self.pause - time.monotonic()
            if wait > 0:
                time.sleep(wait)
            req = urllib.request.Request(url, headers={
                "User-Agent": USER_AGENT,
                "Accept": accept,
                "Accept-Encoding": "gzip",
                "Accept-Language": "pl-PL,pl;q=0.9",
            })
            try:
                with urllib.request.urlopen(req, timeout=self.timeout) as r:
                    data = r.read(max_bytes + 1)
                    if len(data) > max_bytes:
                        raise ValueError(f"plik większy niż {max_bytes // 1024 // 1024} MB: {url}")
                    if r.headers.get("Content-Encoding") == "gzip":
                        data = gzip.decompress(data)
                    self.requests += 1
                    return data
            except urllib.error.HTTPError as e:
                # 4xx (np. 403 – strona nie chce automatów) nie ponawiamy
                if e.code < 500 or attempt == self.retries:
                    raise
            except (urllib.error.URLError, TimeoutError, ConnectionError):
                if attempt == self.retries:
                    raise
            finally:
                self._last = time.monotonic()
            time.sleep(2 * (attempt + 1))
        raise RuntimeError("unreachable")

    def get_json(self, url):
        return json.loads(self.get(url, accept="application/json"))
