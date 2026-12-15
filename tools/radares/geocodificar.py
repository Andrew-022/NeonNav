"""Pide a CartoCiudad los puntos kilométricos que hacen falta para los radares de la DGT.

Uso: python -I geocodificar.py <dir de trabajo>
Lee dgt-xml.json y dgt-informe.json; guarda las respuestas en cache/cartociudad.json.
Para cada radar fijo: los km a ambos lados de su pk (para saber hacia dónde crece el pk ahí y, si no
tiene coordenadas, dónde está). Para los tramos sin coordenadas: los de su inicio y su fin.
"""
import json
import math
import os
import sys
import threading
from concurrent.futures import ThreadPoolExecutor

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from carto import Carto  # noqa: E402


def main(work):
    xml = json.load(open(os.path.join(work, "dgt-xml.json"), encoding="utf-8"))
    rep = json.load(open(os.path.join(work, "dgt-informe.json"), encoding="utf-8"))
    os.makedirs(os.path.join(work, "cache"), exist_ok=True)
    carto = Carto(os.path.join(work, "cache", "cartociudad.json"))
    want = set()

    def around(road, pk):
        k = int(math.floor(pk))
        for kk in (k - 1, k, k + 1, k + 2):
            if kk >= 0:
                want.add((road, kk))

    for e in rep:
        if e["type"] == "Fijo":
            around(e["road"], e["pk"])
        else:
            end = e["pk"]
            length = (e["length"] or 0) / 1000.0
            start = end - length if e["dir"] == "Creciente" else end + length
            around(e["road"], end)
            around(e["road"], start)
    for x in xml:
        if x["kind"] == "fixed":
            around(x["road"], x["pk"])
        else:
            around(x["road"], x["pk_ini"])
            around(x["road"], x["pk_fin"])
    todo = sorted(q for q in want if f"{q[0].upper()} {q[1]}" not in carto.cache)
    print(f"km que hacen falta: {len(want)}, sin pedir aún: {len(todo)}", flush=True)
    lock = threading.Lock()
    done = [0]

    def fetch(q):
        road, k = q
        res = carto.raw(f"{road.upper()} {k}")
        with lock:
            done[0] += 1
            if done[0] % 100 == 0:
                print(f"  {done[0]}/{len(todo)}", flush=True)
                carto.save()
        return res is not None

    with ThreadPoolExecutor(max_workers=3) as pool:
        ok = sum(pool.map(fetch, todo))
    carto.save()
    found = sum(1 for (road, k) in want if carto.km(road, k) is not None)
    print(f"pedidos: {len(todo)} (con respuesta: {ok}); km encontrados: {found} de {len(want)}")


if __name__ == "__main__":
    main(sys.argv[1])
