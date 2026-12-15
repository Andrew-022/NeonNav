"""Lo que comparten vias.py y construir.py: geometría, carreteras, cámaras de OSM y puntos kilométricos."""
import collections
import json
import math
import os
import re

R = 6371000.0


def dist(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * R * math.asin(math.sqrt(min(1.0, h)))


def bearing(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    y = math.sin(lo2 - lo1) * math.cos(la2)
    x = math.cos(la1) * math.sin(la2) - math.sin(la1) * math.cos(la2) * math.cos(lo2 - lo1)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def angle(a, b):
    d = abs((a - b) % 360.0)
    return 360.0 - d if d > 180.0 else d


def to_xy(origin, p):
    """Metros (este, norte) de p respecto a origin, en plano (vale para unos cientos de metros)."""
    k = math.cos(math.radians(origin[0]))
    return ((p[1] - origin[1]) * 111320.0 * k, (p[0] - origin[0]) * 110540.0)


def from_xy(origin, xy):
    k = math.cos(math.radians(origin[0]))
    return (origin[0] + xy[1] / 110540.0, origin[1] + xy[0] / (111320.0 * k))


def seg_near(p, a, b):
    """(distancia en m, punto más cercano, fracción, lado) de p al segmento a-b. lado > 0: p a la derecha de a->b."""
    ax, ay = to_xy(p, a)
    bx, by = to_xy(p, b)
    dx, dy = bx - ax, by - ay
    L2 = dx * dx + dy * dy
    t = 0.0 if L2 == 0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / L2))
    cx, cy = ax + t * dx, ay + t * dy
    side = dx * (-ay) - dy * (-ax)  # cruz de (b-a) con (p-a): < 0 si p está a la derecha
    return math.hypot(cx, cy), from_xy(p, (cx, cy)), t, -side


def norm_ref(r):
    return re.sub(r"\s+", "", r.strip().upper()).replace("–", "-").replace("—", "-")


def refs(tags):
    out = []
    for key in ("ref", "official_ref", "nat_ref", "reg_ref"):
        for r in re.split(r"[;,/]", tags.get(key, "")):
            if r.strip():
                out.append(norm_ref(r))
    return out


def speed_value(v):
    """km/h de una etiqueta maxspeed de OSM ("80", "ES:urban"...), o None."""
    if not v:
        return None
    v = v.strip()
    if re.fullmatch(r"\d{1,3}", v):
        n = int(v)
        return n if 5 <= n <= 130 else None
    return {"ES:urban": 50, "ES:rural": 90, "ES:motorway": 120, "ES:trunk": 120, "ES:zone30": 30, "ES:zone20": 20,
            "ES:living_street": 20, "ES:bicycle_road": 30, "walk": None}.get(v)


def oneway(tags):
    o = tags.get("oneway")
    if o in ("yes", "true", "1"):
        return 1
    if o in ("-1", "reverse"):
        return -1
    if o == "no":
        return 0
    if tags.get("highway") in ("motorway", "motorway_link") or tags.get("junction") in ("roundabout", "circular"):
        return 1
    return 0


CARDINAL = {"N": 0, "NNE": 22.5, "NE": 45, "ENE": 67.5, "E": 90, "ESE": 112.5, "SE": 135, "SSE": 157.5, "S": 180,
            "SSW": 202.5, "SW": 225, "WSW": 247.5, "W": 270, "WNW": 292.5, "NW": 315, "NNW": 337.5}

BAD_WORDS = ("pedag", "no multa", "semáforo", "semaforo", "semàfor", "semafor", "paso en rojo", "pas en vermell",
             "remolque", "itinerante", "red light", "traffic light", "traffic_signals", "informativo", "no sanciona")
SECTION_WORDS = ("tramo", "tram radar", "radar tram", "radar de tram", "average", "velocidad media", "velocitat mitjana")


def load_osm(path):
    """nodos {id: (lat, lon, tags)}, cámaras [ids], relaciones enforcement [dict]."""
    el = json.load(open(path, encoding="utf-8"))["elements"]
    nodes = {e["id"]: (e["lat"], e["lon"], e.get("tags", {})) for e in el if e["type"] == "node"}
    rels = [e for e in el if e["type"] == "relation"]
    cams = [i for i, n in nodes.items() if n[2].get("highway") == "speed_camera"]
    return nodes, cams, rels


def camera_kinds(rels):
    """{nodo: set(enforcement de las relaciones donde es device o force)}."""
    out = collections.defaultdict(set)
    for r in rels:
        kind = r.get("tags", {}).get("enforcement") or "?"
        for m in r["members"]:
            if m["type"] == "node" and m["role"] in ("device", "force", ""):
                out[m["ref"]].add(kind)
    return out


def camera_text(tags):
    return " ".join(v.lower() for k, v in tags.items() if k.split(":")[0] in ("note", "description", "name", "fixme", "note_1", "note_2"))


def camera_ok(tags, kinds):
    """Es un radar de velocidad fijo (no uno de semáforo, pedagógico, de remolque...)."""
    if tags.get("temporary") == "yes" or tags.get("disused") == "yes":
        return False
    if tags.get("speed_camera") in ("traffic_signals", "red_light") or tags.get("enforcement") in ("traffic_signals", "red_light"):
        return False
    if any(w in camera_text(tags) for w in BAD_WORDS):
        return False
    if kinds and not (kinds & {"maxspeed", "average_speed", "?"}):
        return False
    return True


def is_section_camera(tags, kinds):
    return "average_speed" in kinds or tags.get("enforcement") == "average_speed" or any(w in camera_text(tags) for w in SECTION_WORDS)


# ------------------------------------------------------------------ Puntos kilométricos

def km_pair(carto, road, pk, prov):
    """Dos km seguidos (o casi) alrededor de pk: (pa, pb, ka, kb), o None."""
    k = int(math.floor(pk))
    for ka, kb in ((k, k + 1), (k - 1, k), (k + 1, k + 2), (k - 1, k + 1), (k, k + 2)):
        if ka < 0:
            continue
        pa, pb = carto.km(road, ka, prov), carto.km(road, kb, prov)
        if pa and pb and 150 <= dist(pa, pb) <= 1500 * (kb - ka):
            return pa, pb, ka, kb
    return None


def pk_position(carto, road, pk, prov):
    """Dónde está el pk [pk] de [road], entre los dos km de CartoCiudad que lo rodean (aproximado)."""
    pr = km_pair(carto, road, pk, prov)
    if not pr:
        return None
    pa, pb, ka, kb = pr
    f = max(-0.6, min(1.6, (pk - ka) / (kb - ka)))
    return (pa[0] + f * (pb[0] - pa[0]), pa[1] + f * (pb[1] - pa[1]))


def pk_up_bearing(carto, road, pk, prov, pos=None):
    """Rumbo hacia el que crece el pk de [road] cerca de [pk] (de un km al siguiente), o None."""
    pr = km_pair(carto, road, pk, prov)
    if not pr:
        return None
    pa, pb, ka, kb = pr
    if pos is not None and min(dist(pos, pa), dist(pos, pb)) > 2500:
        return None
    return bearing(pa, pb)


def pk_at(carto, road, p, prov, guess, span=4):
    """El pk de [road] en el punto [p], entre los km de CartoCiudad cerca de [guess], o None."""
    k0 = int(math.floor(guess))
    pts = {}
    for k in range(max(0, k0 - span), k0 + span + 2):
        q = carto.km(road, k, prov)
        if q:
            pts[k] = q
    best = None
    for k in sorted(pts):
        if k + 1 in pts and dist(pts[k], pts[k + 1]) <= 1500:
            d, proj, t, side = seg_near(p, pts[k], pts[k + 1])
            if best is None or d < best[0]:
                best = (d, k + t)
    return best[1] if best and best[0] <= 400 else None


def section_ends_pk(e):
    """(pk de inicio, pk de fin) de un tramo del informe: su pk es el del final, en su sentido."""
    end = e["pk"]
    length = (e["length"] or 0) / 1000.0
    return (end - length if e["dir"] == "Creciente" else end + length), end


def load_json(path, default=None):
    return json.load(open(path, encoding="utf-8")) if os.path.exists(path) else default
