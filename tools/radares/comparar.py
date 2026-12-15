"""Compara dos radars.json: qué radares entran, salen o cambian. Sirve para revisar una actualización.

Uso: python -I comparar.py <antes> <ahora>

Cada uno es un fichero o una versión de git (HEAD, main, un commit...) de la lista de la app. Por
ejemplo, la del último commit contra la que acabas de escribir:
    python -I -X utf8 tools/radares/comparar.py HEAD app/src/main/assets/radars.json
Los de Canarias salen uno a uno; del resto de España, solo cuántos hay.
"""
import collections
import json
import math
import os
import subprocess
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
LIST = "app/src/main/assets/radars.json"

ISLANDS = [  # (nombre, lat mín, lat máx, lon mín, lon máx)
    ("Lanzarote", 28.80, 29.45, -13.95, -13.30),
    ("Fuerteventura", 28.00, 28.80, -14.55, -13.80),
    ("Gran Canaria", 27.70, 28.25, -15.90, -15.30),
    ("Tenerife", 27.95, 28.65, -16.95, -16.10),
    ("La Gomera", 27.95, 28.25, -17.40, -17.05),
    ("La Palma", 28.40, 28.90, -18.05, -17.70),
    ("El Hierro", 27.60, 27.90, -18.20, -17.85),
]
KIND = {"fixed": "fijo", "section_start": "inicio de tramo", "section_end": "fin de tramo"}


def island(r):
    for name, la0, la1, lo0, lo1 in ISLANDS:
        if la0 <= r["lat"] <= la1 and lo0 <= r["lon"] <= lo1:
            return name
    return None


def dist(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (a["lat"], a["lon"], b["lat"], b["lon"]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * 6371000.0 * math.asin(math.sqrt(min(1.0, h)))


def angle(a, b):
    d = abs((a - b) % 360.0)
    return 360.0 - d if d > 180.0 else d


def describe(r):
    limit = r.get("limit")
    dirs = "/".join(f"{d:.0f}°" for d in r.get("dirs", [])) or "sin sentido"
    extra = f", {r['length']} m" if r.get("length") else ""
    return (f"{r.get('label', '?')} · {KIND.get(r['kind'], r['kind'])}, {limit or 'sin límite'}, {dirs}{extra} "
            f"[{r['id']}, {r['lat']:.5f},{r['lon']:.5f}]")


def changes(a, b):
    out = []
    if a["kind"] != b["kind"]:
        out.append(f"tipo {a['kind']} -> {b['kind']}")
    moved = dist(a, b)
    if moved > 25:
        out.append(f"se mueve {moved:.0f} m")
    if a.get("limit") != b.get("limit"):
        out.append(f"límite {a.get('limit')} -> {b.get('limit')}")
    da, db = a.get("dirs", []), b.get("dirs", [])
    if len(da) != len(db) or any(min((angle(x, y) for y in db), default=180) > 20 for x in da):
        out.append(f"sentido {da} -> {db}")
    if abs((a.get("length") or 0) - (b.get("length") or 0)) > 50:
        out.append(f"largo {a.get('length')} -> {b.get('length')} m")
    return out


def counts(radars):
    c = collections.Counter(r["kind"] for r in radars)
    return f"{len(radars)} ({c['fixed']} fijos, {c['section_start']} tramos)"


def load(arg):
    if os.path.isfile(arg):
        return json.load(open(arg, encoding="utf-8-sig"))
    out = subprocess.run(["git", "show", f"{arg}:{LIST}"], cwd=REPO, capture_output=True)
    if out.returncode != 0:
        sys.exit(f"{arg}: no es un fichero ni una versión de git ({out.stderr.decode('utf-8', 'replace').strip()})")
    return json.loads(out.stdout.decode("utf-8"))


def main(old_arg, new_arg):
    old, new = load(old_arg), load(new_arg)
    a = {r["id"]: r for r in old["radars"]}
    b = {r["id"]: r for r in new["radars"]}
    print(f"antes: {counts(old['radars'])}, lista del {old.get('updated')}")
    print(f"ahora: {counts(new['radars'])}, lista del {new.get('updated')}")
    for s in new.get("sources", []):
        if s not in old.get("sources", []):
            print(f"fuente nueva: {s}")
    added = [b[i] for i in sorted(b.keys() - a.keys())]
    gone = [a[i] for i in sorted(a.keys() - b.keys())]
    changed = [(a[i], b[i], c) for i in sorted(a.keys() & b.keys()) if (c := changes(a[i], b[i]))]
    print(f"entran {len(added)}, salen {len(gone)}, cambian {len(changed)}")

    by_island = collections.defaultdict(list)
    rest = collections.Counter()
    for r in added:
        (by_island[island(r)].append(f"  + {describe(r)}") if island(r) else rest.update(["entran"]))
    for r in gone:
        (by_island[island(r)].append(f"  - {describe(r)}") if island(r) else rest.update(["salen"]))
    for r0, r1, c in changed:
        where = island(r1) or island(r0)
        (by_island[where].append(f"  ~ {describe(r1)}: {'; '.join(c)}") if where else rest.update(["cambian"]))
    print("\nCanarias:" if by_island else "\nCanarias: sin cambios")
    for name, *_ in ISLANDS:
        if by_island.get(name):
            print(f" {name}")
            print("\n".join(by_island[name]))
    print(f"\nResto de España: entran {rest['entran']}, salen {rest['salen']}, cambian {rest['cambian']}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
