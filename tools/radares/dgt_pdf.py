"""Lee el texto del informe de cinemómetros de la DGT (PDF pasado a texto) y lo cruza con el DATEX II.

Uso: python -I dgt_pdf.py <dgt.txt> <dgt-xml.json> <salida.json>

Del informe salen los fijos y los tramos (los móviles no): provincia, carretera, pk, sentido
(Creciente/Decreciente/Ambos) y, en los tramos, su largo. Se guarda cada uno con la entrada del
DATEX II que le corresponde (misma carretera, pk a menos de 150 m y mismo sentido), si la hay.
"""
import collections
import json
import re
import sys

LINE = re.compile(r"^(?P<prov>.+?) (?P<road>\S+) Radar (?P<type>Fijo|Móvil|Tramo) (?P<pk>[0-9.]+)(?: - (?P<pk2>[0-9.]+))?(?: (?P<dir>Creciente|Decreciente|Ambos))?")

# Nombres de provincia del informe -> código INE (el del DATEX II, sin cero delante).
INE = {
    "Araba/Álava": 1, "Álava": 1, "Albacete": 2, "Alicante/Alacant": 3, "Alicante": 3, "Almería": 4, "Ávila": 5, "Badajoz": 6,
    "Balears, Illes": 7, "Baleares": 7, "Barcelona": 8, "Burgos": 9, "Cáceres": 10, "Cádiz": 11, "Castellón/Castelló": 12, "Castellón": 12,
    "Ciudad Real": 13, "Córdoba": 14, "Coruña, A": 15, "Cuenca": 16, "Girona": 17, "Granada": 18, "Guadalajara": 19,
    "Gipuzkoa": 20, "Huelva": 21, "Huesca": 22, "Jaén": 23, "León": 24, "Lleida": 25, "Rioja, La": 26, "Lugo": 27,
    "Madrid": 28, "Málaga": 29, "Murcia": 30, "Navarra": 31, "Ourense": 32, "Asturias": 33, "Palencia": 34,
    "Palmas, Las": 35, "Pontevedra": 36, "Salamanca": 37, "Santa Cruz de Tenerife": 38, "Cantabria": 39, "Segovia": 40,
    "Sevilla": 41, "Soria": 42, "Tarragona": 43, "Teruel": 44, "Toledo": 45, "Valencia/València": 46, "Valencia": 46,
    "Valladolid": 47, "Bizkaia": 48, "Zamora": 49, "Zaragoza": 50, "Ceuta": 51, "Melilla": 52,
}


def report_dates(path):
    """Las fechas de la columna FECHA_ACTUALIZACION_INFORME, con cuántas filas tiene cada una."""
    return collections.Counter(m.group(1) for l in open(path, encoding="utf-8")
                               if LINE.match(l) and (m := re.search(r"(\d{2}/\d{2}/\d{4})\s*$", l)))


def parse_report(path):
    lines = [l.rstrip("\n") for l in open(path, encoding="utf-8")]
    out, unknown_prov = [], collections.Counter()
    i = 0
    while i < len(lines):
        m = LINE.match(lines[i])
        if not m:
            i += 1
            continue
        e = m.groupdict()
        if e["type"] == "Tramo":
            # "(2.591 m)" y el sentido vienen en las líneas siguientes.
            rest = " ".join(lines[i + 1:i + 4])
            lm = re.search(r"\(([0-9.]+) m\)", rest)
            dm = re.search(r"(Creciente|Decreciente|Ambos)", rest)
            e["length"] = int(lm.group(1).replace(".", "")) if lm else None
            e["dir"] = dm.group(1) if dm else None
        i += 1
        if e["type"] == "Móvil":
            continue
        prov = INE.get(e["prov"])
        if prov is None:
            unknown_prov[e["prov"]] += 1
        out.append({"prov": prov, "prov_name": e["prov"], "road": e["road"], "type": e["type"], "pk": float(e["pk"]),
                    "dir": e["dir"], "length": e.get("length")})
    return out, unknown_prov


def main(txt, xml_json, dst):
    report, unknown = parse_report(txt)
    dates = report_dates(txt)
    if dates:
        print(f"informe del {dates.most_common(1)[0][0]} (para formato.py --informe); fechas de las filas: {dict(dates)}")
    xml = json.load(open(xml_json, encoding="utf-8"))
    print("informe:", collections.Counter(e["type"] for e in report), "| provincias sin código:", dict(unknown))
    print("sentidos:", collections.Counter((e["type"], e["dir"]) for e in report))
    fixed_xml = [x for x in xml if x["kind"] == "fixed"]
    secs_xml = [x for x in xml if x["kind"] == "section"]
    used = set()
    for e in report:
        e["xml"] = None
        if e["type"] == "Fijo":
            want = {"Creciente": "positive", "Decreciente": "negative"}.get(e["dir"])
            cands = [x for x in fixed_xml if x["road"] == e["road"] and abs(x["pk"] - e["pk"]) <= 0.15 and x["id"] not in used
                     and (want is None or x["dir"] == want)]
            if not cands:  # el mismo con el sentido cambiado o sin él
                cands = [x for x in fixed_xml if x["road"] == e["road"] and abs(x["pk"] - e["pk"]) <= 0.15 and x["id"] not in used]
        else:
            # El pk del informe es el del final del tramo, en su sentido de la marcha.
            cands = [x for x in secs_xml if x["road"] == e["road"] and abs(x["pk_fin"] - e["pk"]) <= 0.15 and x["id"] not in used]
        if cands:
            best = min(cands, key=lambda x: abs((x["pk"] if e["type"] == "Fijo" else x["pk_fin"]) - e["pk"]))
            e["xml"] = best["id"]
            used.add(best["id"])
    json.dump(report, open(dst, "w", encoding="utf-8"), ensure_ascii=False, indent=0)
    for t in ("Fijo", "Tramo"):
        items = [e for e in report if e["type"] == t]
        print(f"{t}: {len(items)} en el informe, {sum(1 for e in items if e['xml'])} con su entrada en el DATEX II")
    not_in_report = [x for x in xml if x["id"] not in used]
    print("del DATEX II que no están en el informe:", collections.Counter(x["kind"] for x in not_in_report))
    for x in not_in_report[:40]:
        print("   ", x["id"], x["road"], x.get("pk", x.get("pk_fin")), x["dir"], "prov", x["prov"])
    print("del informe sin DATEX II, por provincia:", sorted(collections.Counter(e["prov_name"] for e in report if not e["xml"]).items(), key=lambda kv: -kv[1]))


if __name__ == "__main__":
    main(*sys.argv[1:4])
