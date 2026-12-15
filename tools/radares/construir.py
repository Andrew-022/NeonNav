"""Construye radars.json con los radares fijos y de tramo de toda España.

Uso: python -I construir.py <dir de trabajo> <radars.json actual> <salida>

Fuentes (en <dir de trabajo>): dgt-informe.json (el informe de cinemómetros de la DGT, cruzado con
el DATEX II), dgt-xml.json (cabinas y tramos de la DGT con coordenadas), descargas/osm-camaras.json
(cámaras y relaciones enforcement de OSM), descargas/vias/*.json (carreteras junto a cada punto) y
cache/cartociudad.json (puntos kilométricos).

Gran Canaria se queda como estaba (sus 17 radares se revisaron a mano); los que salen aquí para
Gran Canaria solo se comparan con ellos, para ver si el método acierta.
"""
import collections
import glob
import heapq
import json
import math
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from carto import Carto  # noqa: E402
import comun  # noqa: E402
from comun import angle, bearing, dist  # noqa: E402

GC_BOX = (27.70, 28.25, -15.90, -15.30)
CARDINAL_ES = ["norte", "noreste", "este", "sureste", "sur", "suroeste", "oeste", "noroeste"]
log = collections.Counter()


def in_gc(p):
    return GC_BOX[0] <= p[0] <= GC_BOX[1] and GC_BOX[2] <= p[1] <= GC_BOX[3]


def cardinal(b):
    return CARDINAL_ES[int(((b % 360) + 22.5) // 45) % 8]


def fmt_pk(pk):
    return f"{pk:.1f}".replace(".", ",")


class Roads:
    def __init__(self, files):
        self.ways = {}
        for f in files:
            for e in json.load(open(f, encoding="utf-8"))["elements"]:
                if e["type"] == "way" and "geometry" in e:
                    self.ways[e["id"]] = e
        self.node_ways = collections.defaultdict(set)
        self.grid = collections.defaultdict(set)
        for wid, w in self.ways.items():
            for n in w.get("nodes", []):
                self.node_ways[n].add(wid)
            g = w["geometry"]
            for i in range(len(g) - 1):
                a, b = g[i], g[i + 1]
                for ci in range(math.floor(min(a["lat"], b["lat"]) / 0.005), math.floor(max(a["lat"], b["lat"]) / 0.005) + 1):
                    for cj in range(math.floor(min(a["lon"], b["lon"]) / 0.005), math.floor(max(a["lon"], b["lon"]) / 0.005) + 1):
                        self.grid[(ci, cj)].add((wid, i))

    def tags(self, wid):
        return self.ways[wid].get("tags", {})

    def near(self, p, radius):
        """[(d, wid, i, proj, side)]: el segmento más cercano de cada vía a menos de [radius] m."""
        best = {}
        ci, cj = math.floor(p[0] / 0.005), math.floor(p[1] / 0.005)
        r = 1 if radius <= 300 else 2
        for i in range(ci - r, ci + r + 1):
            for j in range(cj - r, cj + r + 1):
                for wid, k in self.grid.get((i, j), ()):
                    g = self.ways[wid]["geometry"]
                    d, proj, t, side = comun.seg_near(p, (g[k]["lat"], g[k]["lon"]), (g[k + 1]["lat"], g[k + 1]["lon"]))
                    if d <= radius and (wid not in best or d < best[wid][0]):
                        best[wid] = (d, wid, k, proj, side)
        return sorted(best.values(), key=lambda c: c[0])

    def seg_bearing(self, wid, k):
        g = self.ways[wid]["geometry"]
        return bearing((g[k]["lat"], g[k]["lon"]), (g[k + 1]["lat"], g[k + 1]["lon"]))

    def orientations(self, wid, k):
        b = self.seg_bearing(wid, k)
        ow = comun.oneway(self.tags(wid))
        if ow == 1:
            return [b]
        if ow == -1:
            return [(b + 180) % 360]
        return [b, (b + 180) % 360]

    def limit(self, wid, k, travel):
        t = self.tags(wid)
        if travel is not None and ("maxspeed:forward" in t or "maxspeed:backward" in t):
            fwd = angle(travel, self.seg_bearing(wid, k)) < 90
            v = comun.speed_value(t.get("maxspeed:forward" if fwd else "maxspeed:backward"))
            if v:
                return v
        return comun.speed_value(t.get("maxspeed"))

    def approach(self, wid, k, proj, forward, back=150.0):
        """Rumbo con el que se llega a [proj] por la vía [wid] (desde [back] m antes), o None."""
        g = [(n["lat"], n["lon"]) for n in self.ways[wid]["geometry"]]
        behind = [g[i] for i in range(k, -1, -1)] if forward else [g[i] for i in range(k + 1, len(g))]
        acc, prev, start = 0.0, proj, None
        for q in behind:
            d = dist(prev, q)
            if d == 0:
                continue
            if acc + d >= back:
                f = (back - acc) / d
                start = (prev[0] + f * (q[0] - prev[0]), prev[1] + f * (q[1] - prev[1]))
                acc = back
                break
            acc += d
            prev = start = q
        if start is None or acc < 25:
            return None
        return bearing(start, proj)

    def name(self, wid):
        t = self.tags(wid)
        rs = [r.strip() for r in re.split(r"[;,]", t.get("ref", "")) if r.strip() and not r.strip().upper().startswith("E-")]
        return rs[0] if rs else (t.get("name") or t.get("name:es") or None)


def main(work, current_path, out_path):
    nodes, cams, rels = comun.load_osm(os.path.join(work, "descargas", "osm-camaras.json"))
    xml = comun.load_json(os.path.join(work, "dgt-xml.json"))
    rep = comun.load_json(os.path.join(work, "dgt-informe.json"))
    carto = Carto(os.path.join(work, "cache", "cartociudad.json"))
    roads = Roads(glob.glob(os.path.join(work, "descargas", "vias", "*.json")))
    print(f"vías: {len(roads.ways)}, cámaras OSM: {len(cams)}, relaciones: {len(rels)}")
    kinds = comun.camera_kinds(rels)
    xml_by_id = {x["id"]: x for x in xml}

    # ------------------------------------------------------------------ Cámaras de OSM
    pos = {i: (nodes[i][0], nodes[i][1]) for i in nodes}
    ok_cams, sec_cams = [], set()
    for i in cams:
        t = nodes[i][2]
        if not comun.camera_ok(t, kinds.get(i, set())):
            log["cámara OSM descartada (semáforo, pedagógica, remolque...)"] += 1
            continue
        if comun.is_section_camera(t, kinds.get(i, set())):
            sec_cams.add(i)
            continue
        ok_cams.append(i)
    cam_rels = collections.defaultdict(list)
    for r in rels:
        if r.get("tags", {}).get("enforcement") not in ("maxspeed", "average_speed"):
            continue
        for m in r["members"]:
            if m["type"] == "node" and m["role"] in ("device", "force", ""):
                cam_rels[m["ref"]].append(r)

    def member(r, role):
        for m in r["members"]:
            if m["role"] == role and m["type"] == "node" and m["ref"] in pos:
                return pos[m["ref"]]
        return None

    def cam_hint(i):
        """([rumbos de la marcha que vigila], de dónde salen) para una cámara de OSM."""
        p = pos[i]
        found = []
        for r in cam_rels.get(i, []):
            a, b = member(r, "from"), member(r, "to")
            h = None
            if a and b and dist(a, b) > 8:
                h = bearing(a, b)
            elif a and dist(a, p) > 8:
                h = bearing(a, p)
            elif b and dist(p, b) > 8:
                h = bearing(p, b)
            if h is not None and all(angle(h, x) > 60 for x in found):
                found.append(h)
        if found:
            return found, "rel"
        t = nodes[i][2].get("direction", "").strip().upper()
        if re.fullmatch(r"\d+(\.\d+)?", t):
            return [float(t) % 360], "tag"
        if t in comun.CARDINAL:
            return [float(comun.CARDINAL[t])], "tag"
        if t in ("FORWARD", "BACKWARD"):
            for wid in roads.node_ways.get(i, ()):
                ids = roads.ways[wid]["nodes"]
                k = min(ids.index(i), len(ids) - 2)
                b = roads.seg_bearing(wid, k)
                return [b if t == "FORWARD" else (b + 180) % 360], "tag"
        return [], None

    def oriented(c):
        """[(rumbo de la marcha en el segmento, va en el sentido de la vía)] por la vía de [c]."""
        wid, k = c[1], c[2]
        b = roads.seg_bearing(wid, k)
        ow = comun.oneway(roads.tags(wid))
        opts = []
        if ow >= 0:
            opts.append((b, True))
        if ow <= 0:
            opts.append(((b + 180) % 360, False))
        return opts

    def approach(c, forward):
        a = roads.approach(c[1], c[2], c[3], forward)
        if a is None:
            b = roads.seg_bearing(c[1], c[2])
            a = b if forward else (b + 180) % 360
        return a

    def resolve(p, road=None, hints=(), on_node=None, radius=45):
        """(rumbos, vía, segmento, cómo) de un radar en [p]: el rumbo con el que se llega a él por su vía."""
        cands = roads.near(p, radius) or roads.near(p, radius * 2)
        if road:
            same = [c for c in cands if road in comun.refs(roads.tags(c[1]))]
            if same:
                cands = same
        on = roads.node_ways.get(on_node, set()) if on_node is not None else set()
        if not cands:
            return [h % 360 for h in hints], None, None, "sin vía"
        if hints:
            dirs, first = [], None
            for h in hints:
                best = None
                for c in cands[:6]:
                    link = roads.tags(c[1]).get("highway", "").endswith("_link")
                    for b, fwd in oriented(c):
                        a = angle(b, h)
                        if a > 75:
                            continue
                        score = a + 0.6 * c[0] + (15 if link else 0) - (30 if c[1] in on else 0)
                        if best is None or score < best[0]:
                            best = (score, c, fwd)
                if best:
                    dirs.append(approach(best[1], best[2]))
                    first = first or best[1]
                else:
                    log["la pista no casa con ninguna vía"] += 1
                    dirs.append(h % 360)
            out = []
            for d in dirs:
                if all(angle(d, o) > 30 for o in out):
                    out.append(d)
            if first:
                return out, first[1], first[2], "pista"
            return out, cands[0][1], cands[0][2], "pista sin vía"
        if on:
            cands = sorted(cands, key=lambda c: (c[1] not in on, c[0]))
        c = cands[0]
        ors = oriented(c)
        if len(ors) == 1:
            b, fwd = ors[0]
            right = c[4] if fwd else -c[4]
            opposite = [(c2, o2) for c2 in cands[1:5] for o2 in oriented(c2)
                        if len(oriented(c2)) == 1 and angle(o2[0], b) > 120 and c2[0] < 45]
            if opposite and c[1] not in on and not (right > 0 and c[0] >= 3):
                c2, (b2, fwd2) = opposite[0]
                return [approach(c, fwd), approach(c2, fwd2)], c[1], c[2], "dos calzadas"
            return [approach(c, fwd)], c[1], c[2], "sentido único"
        return [approach(c, fwd) for b, fwd in ors], c[1], c[2], "doble sentido"

    def limits(cam_id, wid, k, dirs):
        cl = comun.speed_value(nodes[cam_id][2].get("maxspeed")) if cam_id is not None else None
        rl = roads.limit(wid, k, dirs[0] if len(dirs) == 1 else None) if wid is not None else None
        vals = [v for v in (cl, rl) if v]
        return min(vals) if vals else None

    # ------------------------------------------------------------------ Radares fijos de la DGT
    entries = []
    used_xml = {e["xml"] for e in rep if e["xml"]}
    for e in rep:
        if e["type"] != "Fijo":
            continue
        x = xml_by_id.get(e["xml"]) if e["xml"] else None
        entries.append({"road": e["road"], "pk": e["pk"], "dir": e["dir"], "prov": e["prov"],
                        "pos": (x["lat"], x["lon"]) if x else None, "xml": x["id"] if x else None})
    for x in xml:
        if x["kind"] == "fixed" and x["id"] not in used_xml:
            entries.append({"road": x["road"], "pk": x["pk"], "dir": {"positive": "Creciente", "negative": "Decreciente"}.get(x["dir"]),
                            "prov": int(x["prov"]) if x["prov"] else None, "pos": (x["lat"], x["lon"]), "xml": x["id"]})
    for en in entries:
        if en["pos"] is None:
            est = comun.pk_position(carto, en["road"], en["pk"], en["prov"])
            if est:
                en["est"] = est
        p = en["pos"] or en.get("est")
        up = comun.pk_up_bearing(carto, en["road"], en["pk"], en["prov"], p) if p else None
        en["hint"] = None if up is None or en["dir"] not in ("Creciente", "Decreciente") else (up if en["dir"] == "Creciente" else (up + 180) % 360)
        if up is None:
            log["DGT fijo: sin sentido del pk (CartoCiudad)"] += 1

    # Emparejar cada uno con su cámara de OSM, de la más cercana a la más lejana.
    cam_grid = collections.defaultdict(list)
    for i in ok_cams:
        cam_grid[(math.floor(pos[i][0] * 100), math.floor(pos[i][1] * 100))].append(i)

    def cams_near(p, r):
        out = []
        ci, cj = math.floor(p[0] * 100), math.floor(p[1] * 100)
        span = 1 if r <= 900 else 2
        for a in range(ci - span, ci + span + 1):
            for b in range(cj - span, cj + span + 1):
                for i in cam_grid.get((a, b), ()):
                    d = dist(p, pos[i])
                    if d <= r:
                        out.append((d, i))
        return sorted(out)

    cam_hints = {i: cam_hint(i) for i in ok_cams}
    agree = collections.Counter()
    pairs = []
    for n, en in enumerate(entries):
        p, radius = (en["pos"], 60) if en["pos"] else (en.get("est"), 450)
        if p is None:
            continue
        road = comun.norm_ref(en["road"])
        for d, i in cams_near(p, radius):
            if not en["pos"]:
                # Sin coordenadas de la DGT: solo una cámara en esa carretera.
                if not any(road in comun.refs(roads.tags(c[1])) for c in roads.near(pos[i], 45)):
                    continue
            hs, src = cam_hints[i]
            if en["hint"] is not None and hs:
                ok = any(angle(h, en["hint"]) <= 90 for h in hs)
                if en["pos"] and d <= 40:
                    agree[(src, ok)] += 1
                if not ok:
                    continue
            pairs.append((0 if en["pos"] else 1, d, n, i))
    taken_cam, cam_of = set(), {}
    for _, d, n, i in sorted(pairs):
        if n in cam_of or i in taken_cam:
            continue
        cam_of[n] = i
        taken_cam.add(i)
    print("sentido de OSM frente al del pk de la DGT (cámaras a menos de 40 m):", dict(agree))

    out = []
    for n, en in enumerate(entries):
        cam = cam_of.get(n)
        road = comun.norm_ref(en["road"])
        if cam is not None:
            p = pos[cam]
        elif en["pos"]:
            p = en["pos"]
        elif en.get("est"):
            snap = [c for c in roads.near(en["est"], 160) if road in comun.refs(roads.tags(c[1]))]
            if not snap:
                log["DGT fijo sin coordenadas: no se pudo situar"] += 1
                continue
            p = snap[0][3]
            log["DGT fijo situado con CartoCiudad (sin cámara en OSM)"] += 1
        else:
            log["DGT fijo sin coordenadas: CartoCiudad no tiene su km"] += 1
            continue
        hints = [en["hint"]] if en["hint"] is not None else (cam_hints[cam][0] if cam is not None else [])
        dirs, wid, k, how = resolve(p, road=road, hints=hints, on_node=cam)
        if en["dir"] == "Ambos" and len(dirs) == 1:
            dirs = [dirs[0], (dirs[0] + 180) % 360]
        log[f"DGT fijo: sentido por {how}"] += 1
        # (Los id del DATEX II se repiten, así que el de la DGT sale de carretera, pk y sentido.)
        side = {"Creciente": "c", "Decreciente": "d", "Ambos": "a"}.get(en["dir"], "x")
        rid = f"osm-{cam}" if cam is not None else f"dgt-{road.lower()}-{en['pk']}-{side}"
        out.append({"id": rid, "lat": round(p[0], 7), "lon": round(p[1], 7), "kind": "fixed",
                    "limit": limits(cam, wid, k, dirs) if dirs else None, "dirs": [round(d) % 360 for d in dirs],
                    "label": f"{en['road']} · km {fmt_pk(en['pk'])}", "by": "DGT"})

    # ------------------------------------------------------------------ Tramos
    avg_rels = [r for r in rels if r.get("tags", {}).get("enforcement") == "average_speed"]

    def rel_ends(r):
        a = member(r, "from")
        b = member(r, "to")
        devs = [pos[m["ref"]] for m in r["members"] if m["role"] == "device" and m["type"] == "node" and m["ref"] in pos]
        if a is None and devs:
            a = devs[0]
        if b is None and len(devs) > 1:
            b = devs[-1]
        return a, b

    used_rels = set()
    sections = []

    def add_section(sid, start, end, road, labels, length, limit_hint, by, ids):
        b = bearing(start, end)
        sdirs, swid, sk, how_s = resolve(start, road=road, hints=[b])
        edirs, ewid, ek, how_e = resolve(end, road=road, hints=[b])
        # El sentido de un tramo es el de su inicio a su fin: si la vía no casa, ese rumbo.
        if how_s != "pista":
            sdirs = [b]
        if how_e != "pista":
            edirs = [b]
        lim = limit_hint or (roads.limit(swid, sk, sdirs[0] if sdirs else None) if swid is not None else None)
        sections.append(({"id": ids[0], "lat": round(start[0], 7), "lon": round(start[1], 7), "kind": "section_start", "limit": lim,
                          "dirs": [round(d) % 360 for d in sdirs[:1]], "label": labels[0], "by": by, "section": sid,
                          "length": int(round(length))},
                         {"id": ids[1], "lat": round(end[0], 7), "lon": round(end[1], 7), "kind": "section_end", "limit": lim,
                          "dirs": [round(d) % 360 for d in edirs[:1]], "label": labels[1], "by": by, "section": sid}))

    def match_rel(start, end, r_max=350):
        best = None
        for r in avg_rels:
            if r["id"] in used_rels:
                continue
            a, b = rel_ends(r)
            if a and b:
                s = dist(a, start) + dist(b, end)
                if dist(a, start) <= r_max and dist(b, end) <= r_max and (best is None or s < best[0]):
                    best = (s, r)
        return best[1] if best else None

    def rel_limit(r):
        t = r.get("tags", {})
        return comun.speed_value(t.get("maxspeed")) or comun.speed_value(t.get("average_speed"))

    rep_secs = [e for e in rep if e["type"] == "Tramo"]
    used_xml_secs = {e["xml"] for e in rep_secs if e["xml"]}
    for x in xml:
        if x["kind"] != "section":
            continue
        e = next((e for e in rep_secs if e["xml"] == x["id"]), None)
        start, end = tuple(x["from"]), tuple(x["to"])
        road = comun.norm_ref(x["road"])
        xprov = int(x["prov"]) if x["prov"] else None
        pi = comun.pk_position(carto, x["road"], x["pk_ini"], xprov)
        if pi and dist(pi, end) + 50 < dist(pi, start):
            start, end = end, start
            log["tramo DGT con from/to al revés (arreglado con el pk)"] += 1
        length = e["length"] if e and e["length"] else abs(x["pk_fin"] - x["pk_ini"]) * 1000
        r = match_rel(start, end)
        if r:
            used_rels.add(r["id"])
        num = re.sub(r"\D", "", x["id"])
        add_section(f"cvm{num}", start, end, road, (f"{x['road']} · km {fmt_pk(x['pk_ini'])}", f"{x['road']} · km {fmt_pk(x['pk_fin'])}"),
                    length, rel_limit(r) if r else None, "DGT", (f"dgt-cvm{num}-ini", f"dgt-cvm{num}-fin"))
        log["tramo DGT con coordenadas"] += 1
    for e in rep_secs:
        if e["xml"]:
            continue
        ps, pe = comun.section_ends_pk(e)
        road = comun.norm_ref(e["road"])
        es, ee = comun.pk_position(carto, e["road"], ps, e["prov"]), comun.pk_position(carto, e["road"], pe, e["prov"])
        r = match_rel(es, ee, 600) if es and ee else None
        if r is None and (es or ee):
            # Uno de los extremos basta si el otro casa con una relación en esa carretera.
            for rr in avg_rels:
                if rr["id"] in used_rels:
                    continue
                a, b = rel_ends(rr)
                if a and b and ((es and dist(a, es) <= 450) or (ee and dist(b, ee) <= 450)):
                    if abs(dist(a, b) - e["length"]) <= 0.45 * e["length"] + 300 and \
                            any(road in comun.refs(roads.tags(c[1])) for c in roads.near(a, 45)):
                        r = rr
                        break
        if r:
            used_rels.add(r["id"])
            start, end = rel_ends(r)
            log["tramo DGT situado con OSM"] += 1
        else:
            if not (es and ee):
                log["tramo DGT sin situar (CartoCiudad no tiene sus km)"] += 1
                print(f"   sin situar: {e['prov_name']} {e['road']} {e['pk']} {e['dir']} ({e['length']} m)")
                continue
            snaps = []
            for q in (es, ee):
                c = [c for c in roads.near(q, 160) if road in comun.refs(roads.tags(c[1]))]
                snaps.append(c[0][3] if c else None)
            if None in snaps:
                log["tramo DGT sin situar (lejos de la carretera)"] += 1
                print(f"   sin situar (lejos de la vía): {e['prov_name']} {e['road']} {e['pk']} {e['dir']}")
                continue
            start, end = snaps
            log["tramo DGT situado con CartoCiudad"] += 1
        sid = f"{road.lower()}-{e['pk']}-{e['dir'][0].lower()}"
        length = e["length"]
        if r:
            # Situado con los radares de OSM: si no casan con el largo del informe, mandan sus km.
            ks, ke = comun.pk_at(carto, e["road"], start, e["prov"], ps), comun.pk_at(carto, e["road"], end, e["prov"], pe)
            if ks is not None and ke is not None and abs(ke - ks) * 1000 >= 150 and \
                    abs(abs(ke - ks) * 1000 - e["length"]) > 0.2 * e["length"]:
                print(f"   tramo {e['road']} {e['pk']} {e['dir']}: el informe dice {e['length']} m; "
                      f"entre sus radares en OSM hay {abs(ke - ks) * 1000:.0f} m")
                ps, pe, length = ks, ke, abs(ke - ks) * 1000
        add_section(sid, start, end, road, (f"{e['road']} · km {fmt_pk(ps)}", f"{e['road']} · km {fmt_pk(pe)}"),
                    length, rel_limit(r) if r else None, "DGT", (f"dgt-{sid}-ini", f"dgt-{sid}-fin"))
    seen_pairs = set()
    for r in avg_rels:
        if r["id"] in used_rels:
            continue
        a, b = member(r, "from"), member(r, "to")
        if not (a and b) or dist(a, b) < 200:
            log["tramo OSM sin principio o fin (from/to)"] += 1
            continue
        key = (round(a[0], 4), round(a[1], 4), round(b[0], 4), round(b[1], 4))
        if key in seen_pairs:
            continue
        seen_pairs.add(key)
        near_a = roads.near(a, 45)
        name = roads.name(near_a[0][1]) if near_a else None
        head = name or "Tramo"
        add_section(f"r{r['id']}", a, b, None, (f"{head} · hacia el {cardinal(bearing(a, b))}", f"{head} · fin del tramo"),
                    dist(a, b) * 1.12, rel_limit(r), "OSM", (f"osm-r{r['id']}-ini", f"osm-r{r['id']}-fin"))
        log["tramo OSM"] += 1

    # ------------------------------------------------------------------ LZ-67 (Timanfaya), revisada a mano
    # En OSM hay cuatro cámaras de tramo: A (km 20,2), B (16,2), C (13,5) y D (8,0), por los km de
    # CartoCiudad. La DGT da dos tramos de unos 5,5 km que acaban en el km 16,22 (hacia Tinajo) y en el
    # 20,16 (hacia Yaiza), justo en B y en A, pero ningún par de cámaras que acabe ahí está a 5,5 km. Como
    # no se sabe entre cuáles mide, se lleva la media entre cada dos seguidas y en los dos sentidos: si vas
    # bien en cada trozo, vas bien en cualquier tramo que se mida entre ellas.
    lz67 = [("a", 11653919933, 20.2), ("b", 13582729176, 16.2), ("c", 2524498593, 13.5), ("d", 1116205336, 8.0)]
    lz_pts = [pos[n] for _, n, _ in lz67]
    before = len(sections)
    sections[:] = [pair for pair in sections
                   if not all(any(dist((s["lat"], s["lon"]), q) < 150 for q in lz_pts) for s in pair)]
    print(f"\nLZ-67: quitados {before - len(sections)} tramos sueltos; se ponen los de cada dos cámaras seguidas")
    # Largos por la carretera (las vías del tramo entero, relación 20241541), no en línea recta.
    raw_ways = {e["id"]: e for e in json.load(open(os.path.join(work, "descargas", "osm-camaras.json"), encoding="utf-8"))["elements"]
                if e["type"] == "way"}
    whole = next(r for r in rels if r["id"] == 20241541)
    adj = collections.defaultdict(list)
    for m in whole["members"]:
        w = raw_ways.get(m["ref"]) if m["type"] == "way" else None
        if w:
            g = [(round(q["lat"], 7), round(q["lon"], 7)) for q in w["geometry"]]
            for u, v in zip(g, g[1:]):
                adj[u].append((v, dist(u, v)))
                adj[v].append((u, dist(u, v)))

    def by_road(p, q):
        s, t = min(adj, key=lambda v: dist(v, p)), min(adj, key=lambda v: dist(v, q))
        assert dist(s, p) < 30 and dist(t, q) < 30, "cámara de la LZ-67 lejos de sus vías"
        best, heap = {s: 0.0}, [(0.0, s)]
        while heap:
            d, u = heapq.heappop(heap)
            if u == t:
                return d
            if d <= best.get(u, 1e18):
                for v, w in adj[u]:
                    if d + w < best.get(v, 1e18):
                        best[v] = d + w
                        heapq.heappush(heap, (d + w, v))
        raise AssertionError("la LZ-67 no llega de una cámara a otra")

    lz_len = {(a[0], b[0]): by_road(pos[a[1]], pos[b[1]]) for a, b in zip(lz67, lz67[1:])}
    # Km: los de CartoCiudad en B, C y D; A queda pasado su último km (el 20), así que va desde B.
    lz_pk = {}
    for name, n, guess in lz67:
        k = comun.pk_at(carto, "LZ-67", pos[n], 35, guess)
        lz_pk[name] = k if k is not None else guess
    lz_pk["a"] = lz_pk["b"] + lz_len[("a", "b")] / 1000
    for (n1, i1, _), (n2, i2, _) in zip(lz67, lz67[1:]):
        for (sa, ia), (sb, ib) in (((n1, i1), (n2, i2)), ((n2, i2), (n1, i1))):
            length = lz_len[(n1, n2)]
            add_section(f"lz67-{sa}{sb}", pos[ia], pos[ib], "LZ-67",
                        (f"LZ-67 · km {fmt_pk(lz_pk[sa])}", f"LZ-67 · km {fmt_pk(lz_pk[sb])}"),
                        length, 60, "OSM", (f"osm-lz67-{sa}{sb}-ini", f"osm-lz67-{sa}{sb}-fin"))
            s, e = sections[-1]
            print(f"   {s['label']} -> {e['label']}: {s['length']} m, dirs {s['dirs']} / {e['dirs']}")
    sec_points = [(s["lat"], s["lon"]) for pair in sections for s in pair]

    # ------------------------------------------------------------------ Fijos de OSM que no son de la DGT
    for i in ok_cams:
        if i in taken_cam:
            continue
        p = pos[i]
        if any(dist(p, q) < 70 for q in sec_points if abs(q[0] - p[0]) < 0.001):
            log["cámara OSM junto a un tramo (no se pone como fija)"] += 1
            continue
        hints, src = cam_hints[i]
        dirs, wid, k, how = resolve(p, hints=hints, on_node=i)
        log[f"OSM fijo: sentido por {how}"] += 1
        name = roads.name(wid) if wid is not None else None
        if len(dirs) == 1:
            label = " · ".join(x for x in (name, f"hacia el {cardinal(dirs[0])}") if x)
        else:
            label = " · ".join(x for x in (name, "los dos sentidos") if x)
        out.append({"id": f"osm-{i}", "lat": round(p[0], 7), "lon": round(p[1], 7), "kind": "fixed",
                    "limit": limits(i, wid, k, dirs) if dirs else comun.speed_value(nodes[i][2].get("maxspeed")),
                    "dirs": [round(d) % 360 for d in dirs], "label": label, "by": "OSM"})

    # ------------------------------------------------------------------ Repetidos
    out.sort(key=lambda r: (r["by"] != "DGT", r["id"]))
    kept = []
    kgrid = collections.defaultdict(list)
    for r in out:
        p = (r["lat"], r["lon"])
        ci, cj = math.floor(p[0] * 200), math.floor(p[1] * 200)
        dup = False
        for a in (ci - 1, ci, ci + 1):
            for b in (cj - 1, cj, cj + 1):
                for o in kgrid[(a, b)]:
                    if dist(p, (o["lat"], o["lon"])) < 30 and (not r["dirs"] or not o["dirs"] or
                                                                any(angle(x, y) <= 50 for x in r["dirs"] for y in o["dirs"])):
                        dup = True
        if dup:
            log["fijo repetido (se queda el primero)"] += 1
            continue
        kept.append(r)
        kgrid[(ci, cj)].append(r)
    flat_sections = [s for pair in sections for s in pair]

    # ------------------------------------------------------------------ Gran Canaria: la de siempre
    current = json.load(open(current_path, encoding="utf-8"))
    gc_old = [r for r in current["radars"] if in_gc((r["lat"], r["lon"]))]
    gc_new = [r for r in kept + flat_sections if in_gc((r["lat"], r["lon"]))]
    print(f"\nGran Canaria: {len(gc_old)} revisados a mano; el método saca {len(gc_new)}")
    for o in gc_old:
        near = sorted(((dist((o["lat"], o["lon"]), (n["lat"], n["lon"])), n) for n in gc_new), key=lambda t: t[0])
        if near and near[0][0] < 60:
            d, n = near[0]
            same_dir = all(any(angle(a, b) <= 20 for b in n["dirs"]) for a in o["dirs"]) and len(o["dirs"]) == len(n["dirs"])
            print(f"   {o['label']:<38} dirs {o['dirs']} lím {o['limit']} | método: {d:4.0f} m, dirs {n['dirs']} lím {n['limit']}"
                  f" {'OK' if same_dir and o['limit'] == n['limit'] else '<-- distinto'}")
        else:
            print(f"   {o['label']:<38} | el método no lo tiene")
    for n in gc_new:
        if not any(dist((o["lat"], o["lon"]), (n["lat"], n["lon"])) < 60 for o in gc_old):
            print(f"   + solo en el método: {n['id']} {n['label']} {n['dirs']} {n['limit']} {n['kind']}")
    final = [r for r in kept + flat_sections if not in_gc((r["lat"], r["lon"]))] + gc_old

    # ------------------------------------------------------------------ Resumen y fichero
    print()
    for k, v in sorted(log.items()):
        print(f"  {k}: {v}")
    c = collections.Counter((r["kind"], r["by"]) for r in final)
    print("total:", len(final), dict(c))
    print("sin límite:", sum(1 for r in final if r["limit"] is None), "| sin sentido:", sum(1 for r in final if not r["dirs"]),
          "| dos sentidos:", sum(1 for r in final if len(r["dirs"]) == 2))
    final.sort(key=lambda r: r["id"])
    seen = collections.Counter()
    for r in final:
        seen[r["id"]] += 1
        if seen[r["id"]] > 1:
            r["id"] = f"{r['id']}-{seen[r['id']]}"
    print("id repetidos renombrados:", sum(n - 1 for n in seen.values() if n > 1))
    header = {
        "comment": current["comment"],
        "updated": current["updated"],
        "sources": current["sources"],
    }
    json.dump({"header": header, "radars": final}, open(out_path, "w", encoding="utf-8"), ensure_ascii=False)
    carto.save()
    print("guardado:", out_path)


if __name__ == "__main__":
    main(*sys.argv[1:4])
