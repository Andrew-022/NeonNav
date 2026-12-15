"""Escribe assets/radars.json con lo que saca construir.py: la cabecera y un radar por línea.

Uso: python -I formato.py <salida de construir.py> <radars.json de la app> --informe DD/MM/AAAA --nap DD/MM/AAAA
     [--fecha AAAA-MM-DD]

--informe: fecha del informe de cinemómetros de la DGT (la escribe dgt_pdf.py).
--nap: fecha de publicación del DATEX II de la DGT (la escribe dgt_xml.py).
--fecha: el "updated" de la cabecera; si no se da, la de hoy.
"""
import argparse
import datetime
import json
import re

COMMENT = (
    "Radares fijos y de tramo de toda España. \"dirs\": rumbo (grados) de la marcha que vigila cada uno; "
    "dos rumbos = los dos sentidos. \"by\": DGT = de las listas oficiales de la DGT; OSM = no está en ellas "
    "(de ayuntamientos, Cataluña, el País Vasco...), sacado de OpenStreetMap. Posición: la de OpenStreetMap si "
    "tiene el radar; si no, la de la DGT. Sentido: el del punto kilométrico de la DGT (con los km de CartoCiudad) "
    "o, si no, el de OpenStreetMap. Límite: el del radar en OpenStreetMap; si no coincide con el de la carretera, "
    "el menor; sin \"limit\" = no se sabe. Tramos: \"length\" en metros. Revisadas a mano: Gran Canaria y la LZ-67 "
    "de Lanzarote (Timanfaya: un tramo entre cada dos cámaras seguidas, en los dos sentidos)."
)
SOURCES = [
    "DGT, informe de cinemómetros (actualizado el {informe})",
    "DGT, Punto de Acceso Nacional (nap.dgt.es): radares fijos y tramos, DATEX II (publicado el {nap})",
    "CartoCiudad, CC BY 4.0 ign.es: puntos kilométricos",
    "© colaboradores de OpenStreetMap (ODbL)",
]
DATE = r"\d{2}/\d{2}/\d{4}"
KEYS = ["id", "lat", "lon", "kind", "limit", "dirs", "label", "by", "section", "length"]


def main(src, dst, informe, nap, fecha):
    radars = json.load(open(src, encoding="utf-8"))["radars"]
    sources = [s.format(informe=informe, nap=nap) for s in SOURCES]
    lines = []
    for r in radars:
        o = {k: r[k] for k in KEYS if k in r and r[k] is not None}
        lines.append("  " + json.dumps(o, ensure_ascii=False, separators=(",", ":")))
    head = json.dumps({"comment": COMMENT, "updated": fecha, "sources": sources}, ensure_ascii=False, indent=1)
    text = head[:-2] + ',\n "radars": [\n' + ",\n".join(lines) + "\n ]\n}\n"
    json.loads(text)  # que sea JSON válido
    open(dst, "w", encoding="utf-8", newline="\n").write(text)
    print(f"{len(radars)} radares, {len(text.encode('utf-8'))} bytes")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description="Escribe el radars.json de la app.")
    ap.add_argument("src", help="la salida de construir.py")
    ap.add_argument("dst", help="app/src/main/assets/radars.json")
    ap.add_argument("--informe", required=True, help="fecha del informe de la DGT, DD/MM/AAAA")
    ap.add_argument("--nap", required=True, help="fecha de publicación del DATEX II, DD/MM/AAAA")
    ap.add_argument("--fecha", default=datetime.date.today().isoformat(), help="fecha de la lista, AAAA-MM-DD (hoy)")
    a = ap.parse_args()
    for name, v in (("--informe", a.informe), ("--nap", a.nap)):
        if not re.fullmatch(DATE, v):
            ap.error(f"{name} tiene que ser DD/MM/AAAA")
    datetime.date.fromisoformat(a.fecha)
    main(a.src, a.dst, a.informe, a.nap, a.fecha)
