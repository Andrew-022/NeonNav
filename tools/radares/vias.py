"""Baja de Overpass las carreteras que hay junto a cada radar (para su sentido y su límite).

Uso: python -I vias.py <dir de trabajo>
Guarda descargas/vias/<grupo>.json; un grupo ya bajado no se vuelve a pedir.
"""
import hashlib
import json
import math
import os
import sys
import time
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from carto import Carto  # noqa: E402
import comun  # noqa: E402

SERVERS = ["https://overpass-api.de/api/interpreter", "https://maps.mail.ru/osm/tools/overpass/api/interpreter"]
HIGHWAY = "^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|road|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$"
GROUP = 250


def points(work):
    nodes, cams, rels = comun.load_osm(os.path.join(work, "descargas", "osm-camaras.json"))
    xml = comun.load_json(os.path.join(work, "dgt-xml.json"))
    rep = comun.load_json(os.path.join(work, "dgt-informe.json"))
    carto = Carto(os.path.join(work, "cache", "cartociudad.json"))
    kinds = comun.camera_kinds(rels)
    pts = []
    good = [i for i in cams if comun.camera_ok(nodes[i][2], kinds.get(i, set()))]
    for i in good:
        pts.append((nodes[i][0], nodes[i][1], 45))
    for r in rels:
        if r.get("tags", {}).get("enforcement") == "average_speed":
            for m in r["members"]:
                if m["type"] == "node" and m["ref"] in nodes:
                    pts.append((nodes[m["ref"]][0], nodes[m["ref"]][1], 45))
    grid = {}
    for i in good:
        grid.setdefault((math.floor(nodes[i][0] * 100), math.floor(nodes[i][1] * 100)), []).append(i)

    def cam_within(p, r):
        ci, cj = math.floor(p[0] * 100), math.floor(p[1] * 100)
        return any(comun.dist(p, nodes[i][:2]) <= r for a in (ci - 1, ci, ci + 1) for b in (cj - 1, cj, cj + 1) for i in grid.get((a, b), ()))

    for x in xml:
        if x["kind"] == "fixed":
            if not cam_within((x["lat"], x["lon"]), 30):
                pts.append((x["lat"], x["lon"], 60))
        else:
            pts.append((x["from"][0], x["from"][1], 60))
            pts.append((x["to"][0], x["to"][1], 60))
    for e in rep:
        if e["xml"]:
            continue
        pks = [e["pk"]] if e["type"] == "Fijo" else list(comun.section_ends_pk(e))
        for pk in pks:
            p = comun.pk_position(carto, e["road"], pk, e["prov"])
            if p:
                pts.append((p[0], p[1], 160))
    seen, out = set(), []
    for la, lo, rad in pts:
        key = (round(la / 0.0003), round(lo / 0.0003), rad)
        if key not in seen:
            seen.add(key)
            out.append((round(la, 6), round(lo, 6), rad))
    return out


def query(group):
    parts = [f'way(around:{rad},{la},{lo})["highway"~"{HIGHWAY}"];' for la, lo, rad in group]
    return "[out:json][timeout:300];(" + "".join(parts) + ");out geom;"


def fetch(q):
    data = urllib.parse.urlencode({"data": q}).encode()
    for attempt in range(3):
        for url in SERVERS:
            try:
                req = urllib.request.Request(url, data=data, headers={"User-Agent": "NeonNav-radar-data/1.0"})
                with urllib.request.urlopen(req, timeout=330) as r:
                    d = json.loads(r.read().decode("utf-8"))
                remark = d.get("remark", "") or ""
                if "error" in remark.lower():
                    print("   ", url, "remark:", remark[:120], flush=True)
                    continue
                return d
            except Exception as ex:
                print("   ", url, "falló:", str(ex)[:100], flush=True)
        time.sleep(30 + 30 * attempt)
    return None


def main(work):
    pts = points(work)
    out_dir = os.path.join(work, "descargas", "vias")
    os.makedirs(out_dir, exist_ok=True)
    # Ordenados por zonas de 2 grados, para que cada grupo sea de una zona; 250 por grupo.
    ps = sorted(pts, key=lambda p: (math.floor(p[0] / 2), math.floor(p[1] / 2), p[0], p[1]))
    groups = [ps[i:i + GROUP] for i in range(0, len(ps), GROUP)]
    print(f"puntos: {len(pts)}, en {len(groups)} grupos", flush=True)
    for n, g in enumerate(groups):
        path = os.path.join(out_dir, hashlib.sha1(json.dumps(g).encode()).hexdigest()[:12] + ".json")
        if os.path.exists(path):
            continue
        t0 = time.time()
        d = fetch(query(g))
        if d is None:
            print(f"  grupo {n + 1}/{len(groups)}: sin respuesta, se deja para otra vez", flush=True)
            continue
        json.dump({"points": g, "elements": d["elements"]}, open(path, "w", encoding="utf-8"))
        print(f"  grupo {n + 1}/{len(groups)}: {len(d['elements'])} vías en {time.time() - t0:.0f} s", flush=True)
        time.sleep(5)
    have = sum(1 for g in groups if os.path.exists(os.path.join(out_dir, hashlib.sha1(json.dumps(g).encode()).hexdigest()[:12] + ".json")))
    print(f"grupos bajados: {have} de {len(groups)}")


if __name__ == "__main__":
    main(sys.argv[1])
