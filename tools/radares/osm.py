"""Baja de Overpass las cámaras de tráfico de OpenStreetMap en España, con sus relaciones enforcement.

Uso: python -I osm.py <dir de trabajo>

Guarda descargas/osm-camaras.json: las cámaras (highway=speed_camera) y las relaciones type=enforcement,
con sus nodos y sus vías (con geometría). Suele tardar un par de minutos. Los servidores públicos de
Overpass fallan a menudo (502, 504): prueba uno y otro, hasta cinco veces, con un minuto entre vueltas.
"""
import json
import os
import sys
import time
import urllib.parse
import urllib.request

SERVERS = ["https://maps.mail.ru/osm/tools/overpass/api/interpreter", "https://overpass-api.de/api/interpreter"]
QUERY = """[out:json][timeout:600];
area["ISO3166-1"="ES"]["admin_level"="2"]->.es;
node["highway"="speed_camera"](area.es)->.cams;
relation["type"="enforcement"](area.es)->.rels;
node(r.rels)->.relnodes;
way(r.rels)->.relways;
.cams out body;
.rels out body;
.relnodes out body;
.relways out geom;"""
MIN_CAMERAS = 1000  # en 2026 había unas 2.600: menos de esto es una respuesta a medias
ROUNDS = 5


def summary(d):
    """(cámaras, relaciones, elementos). Una cámara que está en una relación sale dos veces: se cuenta una."""
    el = d["elements"]
    cams = {e["id"] for e in el if e["type"] == "node" and e.get("tags", {}).get("highway") == "speed_camera"}
    rels = {e["id"] for e in el if e["type"] == "relation"}
    return len(cams), len(rels), len(el)


def fetch():
    data = urllib.parse.urlencode({"data": QUERY}).encode()
    for attempt in range(ROUNDS):
        for url in SERVERS:
            try:
                req = urllib.request.Request(url, data=data, headers={"User-Agent": "NeonNav-radar-data/1.0"})
                with urllib.request.urlopen(req, timeout=660) as r:
                    raw = r.read()
                d = json.loads(raw.decode("utf-8"))
                remark = d.get("remark", "") or ""
                cams = summary(d)[0]
                if "error" in remark.lower() or cams < MIN_CAMERAS:
                    print(f"    {url}: respuesta a medias ({cams} cámaras) {remark[:150]}", flush=True)
                    continue
                return raw, d
            except Exception as ex:
                print(f"    {url} falló: {str(ex)[:120]}", flush=True)
        if attempt < ROUNDS - 1:
            time.sleep(60)
    return None, None


def main(work):
    out_dir = os.path.join(work, "descargas")
    os.makedirs(out_dir, exist_ok=True)
    raw, d = fetch()
    if raw is None:
        sys.exit("Overpass no responde; prueba más tarde")
    path = os.path.join(out_dir, "osm-camaras.json")
    with open(path + ".tmp", "wb") as f:
        f.write(raw)
    os.replace(path + ".tmp", path)
    cams, rels, n = summary(d)
    print(f"cámaras: {cams}, relaciones enforcement: {rels}, elementos: {n} -> {path}")


if __name__ == "__main__":
    main(sys.argv[1])
