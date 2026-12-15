"""Lee el DATEX II de radares de la DGT (nap.dgt.es) y lo guarda como lista JSON simple.

Uso: python -I dgt_xml.py <content.xml> <salida.json>

Fijos (CabinasCinemometro): id, lat, lon, road, pk (km), dir (positive|negative), prov (INE),
road_type (CARRETERA | AUTOPISTA / AUTOVÍA...), towards (directionNamed).
Tramos (CinemometrosVelocidadMedia): id, road, pk_ini, pk_fin, dir, prov, road_type, y las
coordenadas de "from" y "to".
"""
import collections
import json
import re
import sys
import xml.etree.ElementTree as ET

D = "{http://datex2.eu/schema/1_0/1_0}"


def first(el, *path):
    """Text of the first descendant following tag names in [path] (any depth before it)."""
    found = el.find(".//" + "/".join(D + p for p in path))
    return found.text.strip() if found is not None and found.text else None


def ref_point(ref):
    dist = first(ref, "referencePointDistance")
    return {
        "road": first(ref, "roadNumber"),
        "pk": round(float(dist) / 1000.0, 3) if dist else None,
        "dir": first(ref, "directionRelative"),
        "prov": first(ref, "provinceINEIdentifier"),
        "road_type": first(ref, "singularity"),
        "towards": first(ref, "directionNamed"),
    }


def coords(el):
    return float(first(el, "pointCoordinates", "latitude")), float(first(el, "pointCoordinates", "longitude"))


def main(src, dst):
    root = ET.parse(src).getroot()
    published = first(root, "publicationTime") or ""
    if re.match(r"\d{4}-\d{2}-\d{2}", published):
        y, m, d = published[:10].split("-")
        print(f"publicado el {d}/{m}/{y} (para formato.py --nap)")
    out = []
    for loc_set in root.iter(D + "predefinedLocationSet"):
        for loc in loc_set.findall(D + "predefinedLocation"):
            name = first(loc, "predefinedLocationName", "value")
            inner = loc.find(D + "predefinedLocation")
            linear = inner.find(D + "tpeglinearLocation")
            if linear is not None:
                ini = inner.find(".//" + D + "referencePointPrimaryLocation/" + D + "referencePoint")
                fin = inner.find(".//" + D + "referencePointSecondaryLocation/" + D + "referencePoint")
                a, b = ref_point(ini), ref_point(fin)
                frm, to = coords(linear.find(D + "from")), coords(linear.find(D + "to"))
                entry = {"id": name, "kind": "section", **a, "pk_ini": a["pk"], "pk_fin": b["pk"],
                         "dir_fin": b["dir"], "from": frm, "to": to}
                del entry["pk"]
                out.append(entry)
            else:
                lat, lon = coords(inner)
                out.append({"id": name, "kind": "fixed", "lat": lat, "lon": lon, **ref_point(inner.find(D + "referencePoint"))})
    json.dump(out, open(dst, "w", encoding="utf-8"), ensure_ascii=False, indent=0)
    print("entradas:", collections.Counter(e["kind"] for e in out))
    print("tipo de vía:", collections.Counter((e["kind"], e["road_type"]) for e in out))
    print("sentido:", collections.Counter((e["kind"], e["dir"]) for e in out))
    secs = [e for e in out if e["kind"] == "section"]
    print("tramos con dir distinto en ini/fin:", sum(1 for e in secs if e["dir"] != e["dir_fin"]))
    print("tramos: pk_fin > pk_ini con positive:", sum(1 for e in secs if e["dir"] == "positive" and e["pk_fin"] > e["pk_ini"]),
          "| positive total:", sum(1 for e in secs if e["dir"] == "positive"),
          "| pk_fin < pk_ini con negative:", sum(1 for e in secs if e["dir"] == "negative" and e["pk_fin"] < e["pk_ini"]),
          "| negative total:", sum(1 for e in secs if e["dir"] == "negative"))
    for e in secs:
        print(f"  {e['id']} {e['road']} {e['pk_ini']}->{e['pk_fin']} {e['dir']} prov {e['prov']} from {e['from']} to {e['to']}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
