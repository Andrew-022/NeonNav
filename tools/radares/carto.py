"""Puntos kilométricos de carretera con el geocodificador público de CartoCiudad (IGN), con caché.

Carto(cache).km(road, k, prov) -> (lat, lon) del "ROAD km k" (el centro de sus candidatos), o None.
"""
import json
import math
import os
import re
import threading
import time
import urllib.parse
import urllib.request

URL = "https://www.cartociudad.es/geocoder/api/geocoder/candidates"


def dist(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * 6371000.0 * math.asin(math.sqrt(h))


class Carto:
    def __init__(self, cache_path):
        self.path = cache_path
        self.cache = json.load(open(cache_path, encoding="utf-8")) if os.path.exists(cache_path) else {}
        self.calls = 0
        self.lock = threading.Lock()

    def save(self):
        with self.lock:
            snapshot = dict(self.cache)
        tmp = self.path + ".tmp"
        json.dump(snapshot, open(tmp, "w", encoding="utf-8"), ensure_ascii=False)
        os.replace(tmp, self.path)

    def raw(self, q):
        if q in self.cache:
            return self.cache[q]
        url = URL + "?" + urllib.parse.urlencode({"q": q, "limit": 8})
        req = urllib.request.Request(url, headers={"User-Agent": "NeonNav-radar-data/1.0"})
        data = None
        for attempt in range(3):
            try:
                with urllib.request.urlopen(req, timeout=30) as r:
                    data = json.loads(r.read().decode("utf-8"))
                break
            except Exception:
                time.sleep(2 + 4 * attempt)
        if data is None:
            return None  # sin guardar: se vuelve a probar la próxima vez
        keep = [{"a": c.get("address"), "n": c.get("portalNumber"), "lat": c.get("lat"), "lon": c.get("lng"),
                 "t": c.get("type"), "p": c.get("provinceCode")} for c in data]
        with self.lock:
            self.cache[q] = keep
            self.calls += 1
        time.sleep(0.2)
        return keep

    def km(self, road, k, prov=None):
        """El punto del km [k] de [road] (en la provincia [prov], código INE, si se da)."""
        if k < 0:
            return None
        road_u = road.upper()
        cands = self.raw(f"{road_u} {k}")
        if not cands:
            return None
        pat = re.compile(r"^" + re.escape(road_u) + r" km " + str(k) + r"(\D|$)", re.I)
        pts = [c for c in cands if c["t"] == "portal" and c["n"] == k and c["a"] and pat.match(c["a"]) and c["lat"]]
        if prov is not None:
            same = [c for c in pts if c["p"] and int(c["p"]) == int(prov)]
            if same:
                pts = same
        if not pts:
            return None
        # Los de un mismo km suelen ser las dos calzadas, a unos metros: su centro. Si hay alguno
        # lejos (la misma carretera en otro sitio), se quedan los del primero.
        first = (pts[0]["lat"], pts[0]["lon"])
        near = [(c["lat"], c["lon"]) for c in pts if dist(first, (c["lat"], c["lon"])) < 250]
        return (sum(p[0] for p in near) / len(near), sum(p[1] for p in near) / len(near))
