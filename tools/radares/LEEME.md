# Actualizar los radares

Estos programas montan `app/src/main/assets/radars.json`, la lista de radares fijos y de tramo de
NeonNav, con las listas de la DGT, OpenStreetMap y CartoCiudad. El 15 de diciembre de 2026 dieron
2.720 radares: 2.062 fijos y 329 tramos. Hay que volver a pasarlos cuando la DGT cambie radares.

## Cuándo toca

La lista dice de qué fecha son sus fuentes, en `sources`, al principio de `radars.json`. Compáralas
con las de la DGT:
- El **informe de cinemómetros** está en la página
  [Equipos y tramos de vigilancia](https://www.dgt.es/conoce-el-estado-del-trafico/vigilancia-y-control/equipos-y-tramos-de-vigilancia/)
  (botón «Descargar»). El PDF lleva la fecha en el nombre: en 2026 era
  `INFORME_CINEMOMETROS_WEB_OK_20260803_extra.pdf`. La DGT lo cambia cada pocos meses.
- La **lista del Punto de Acceso Nacional** (DATEX II) está en
  [nap.dgt.es](https://nap.dgt.es/dataset/radares-fijos-dgt). Cambia menos.

Si alguna es más nueva, toca actualizar. OpenStreetMap cambia a diario, pero poco.

## Qué hace falta

- Python 3.10 o más nuevo (se probó con el 3.13) e internet.
- `pypdf`, solo para pasar el PDF a texto. Va en un entorno aparte (paso 1): estos programas se
  lanzan con `python -I`, y así Python no ve lo que se instala con `pip install --user`.
- Una carpeta de trabajo **fuera del proyecto**, aquí `$w`. Si la guardas, la próxima vez no vuelve
  a pedir a CartoCiudad los km que ya tiene.

`-I` hace que Python no cargue nada de la carpeta de trabajo, donde está lo bajado de internet.
`-X utf8` hace que las tildes salgan bien.

## Pasos

En PowerShell, desde la carpeta del proyecto:

1. La carpeta de trabajo y `pypdf` (solo la primera vez):

   ```powershell
   $w = "$env:USERPROFILE\radares-trabajo"
   New-Item -ItemType Directory -Force "$w\descargas" | Out-Null
   python -m venv "$w\venv"
   & "$w\venv\Scripts\python.exe" -m pip install pypdf
   ```

2. La lista del Punto de Acceso Nacional:

   ```powershell
   curl.exe -L -A "NeonNav-radar-data/1.0" -o "$w\descargas\dgt-radares.xml" https://nap.dgt.es/datex2/dgt/PredefinedLocationsPublication/radares/content.xml
   python -I -X utf8 tools\radares\dgt_xml.py "$w\descargas\dgt-radares.xml" "$w\dgt-xml.json"
   ```

   Apunta la fecha de «publicado el …»: es la de `--nap` en el paso 7.

3. El informe: baja el PDF de la página de la DGT, guárdalo como `$w\descargas\informe.pdf` y:

   ```powershell
   & "$w\venv\Scripts\python.exe" -I -X utf8 tools\radares\pdf_a_texto.py "$w\descargas\informe.pdf" "$w\dgt.txt"
   python -I -X utf8 tools\radares\dgt_pdf.py "$w\dgt.txt" "$w\dgt-xml.json" "$w\dgt-informe.json"
   ```

   Apunta la fecha de «informe del …»: es la de `--informe`. Si escribe «provincias sin código» con
   alguna, el informe llama a esa provincia de otra forma: añádela a `INE` en `dgt_pdf.py` y repite.
   Sin código, sus radares se buscan por toda España, y una carretera con el mismo nombre en otra
   provincia (la Ma-20 de Mallorca y la MA-20 de Málaga) pone el radar donde no es.

4. Las cámaras de OpenStreetMap (un par de minutos; si los servidores fallan, lo reintenta solo):

   ```powershell
   python -I -X utf8 tools\radares\osm.py $w
   ```

5. Los puntos kilométricos de CartoCiudad. La primera vez son unos 3.000 pedidos y tarda un cuarto
   de hora; con la carpeta de la vez anterior, solo pide los km nuevos.

   ```powershell
   python -I -X utf8 tools\radares\geocodificar.py $w
   ```

6. Las carreteras de OpenStreetMap junto a cada radar, en unos 13 grupos (unos 10 minutos). Si
   alguno falla, vuelve a lanzarlo: baja solo los que faltan.

   ```powershell
   python -I -X utf8 tools\radares\vias.py $w
   ```

7. Monta la lista y escríbela en la app, con las dos fechas apuntadas:

   ```powershell
   python -I -X utf8 tools\radares\construir.py $w app\src\main\assets\radars.json "$w\radares-construidos.json"
   python -I -X utf8 tools\radares\formato.py "$w\radares-construidos.json" app\src\main\assets\radars.json --informe DD/MM/AAAA --nap DD/MM/AAAA
   ```

8. Mira qué ha cambiado respecto a la lista del último commit:

   ```powershell
   python -I -X utf8 tools\radares\comparar.py HEAD app\src\main\assets\radars.json
   ```

## Qué revisar

- **Gran Canaria no cambia sola.** `construir.py` deja sus radares como están en `radars.json`
  (se revisaron a mano) y los compara con lo que saca el método: «OK» o «<-- distinto». En diciembre
  de 2026 salían distintos el de la GC-20 y el de la GC-3 en el km 1,5, y se quedaron como estaban.
  Si sale «+ solo en el método», puede ser un radar nuevo: míralo y, si es bueno, añádelo a mano
  en `radars.json`. A partir de ahí se queda.
- **La LZ-67 (Timanfaya)** sale de sus cuatro cámaras en OpenStreetMap, en la lista `lz67` de
  `construir.py` (nodo y km aproximado), con un tramo entre cada dos seguidas, en los dos
  sentidos. Si la DGT cambia algo ahí, o `construir.py` para con «cámara de la LZ-67 lejos de sus
  vías» o «la LZ-67 no llega de una cámara a otra», revisa esa lista.
- **«sin situar»**: radares de la DGT que no se pudieron colocar, porque CartoCiudad no tiene sus
  km. Se quedan fuera. En diciembre de 2026 eran 15 fijos y 5 tramos; el único de Canarias, el
  de la LZ-67, lo cubren las cuatro cámaras de arriba.
- **`comparar.py`** saca los cambios de Canarias uno a uno, con sus coordenadas, para mirarlos en
  un mapa. Del resto de España, solo cuántos entran, salen o cambian.
- **Las pruebas** (sección 6 del LEEME principal: `.\gradlew.bat testDebugUnitTest`). Las de los
  radares miran Gran Canaria, los tramos de Timanfaya y que haya más de 2.500.
- **Lo que se edita a mano fuera de Gran Canaria se pierde** la próxima vez que se pasen estos
  programas. Para que dure, cámbialo en `construir.py`, como la LZ-67.

Después: pon los números nuevos en «Radares» (sección 3 del LEEME principal), haz el commit y sube
una versión nueva a Google Play (sección 9).

## Cómo decide

- **Posición**: la de la cámara en OpenStreetMap, si la tiene. Si no, la de la DGT. Los del informe
  que no traen coordenadas, entre los dos km de CartoCiudad que los rodean.
- **Sentido**: el del km de la DGT (creciente o decreciente, con hacia dónde crecen los km de
  CartoCiudad). Si no hay, el de OpenStreetMap (sus relaciones `enforcement` o la etiqueta
  `direction`). El rumbo que se guarda es el de la carretera unos 150 m antes del radar.
- **Límite**: el de la cámara en OpenStreetMap. Si no coincide con el de la carretera, el menor.
- **Fuera**: los móviles, los de semáforo, los pedagógicos y los de remolque (`camera_ok` en
  `comun.py`).

## Los programas

| Programa | Lee | Escribe en `$w` |
|---|---|---|
| `dgt_xml.py` | el XML del Punto de Acceso Nacional | `dgt-xml.json` |
| `pdf_a_texto.py` | el PDF del informe | `dgt.txt` |
| `dgt_pdf.py` | `dgt.txt` y `dgt-xml.json` | `dgt-informe.json` |
| `osm.py` | Overpass (OpenStreetMap) | `descargas/osm-camaras.json` |
| `geocodificar.py` | lo de la DGT y CartoCiudad | `cache/cartociudad.json` |
| `vias.py` | lo de arriba y Overpass | `descargas/vias/*.json` |
| `construir.py` | todo lo de arriba y el `radars.json` de la app | la lista nueva |
| `formato.py` | la lista nueva | el `radars.json` de la app |
| `comparar.py` | dos listas (ficheros o versiones de git) | nada |

`comun.py` y `carto.py` tienen lo que comparten los demás. Todos piden a los servidores con el
nombre «NeonNav-radar-data/1.0» y sin ningún dato tuyo.

Fuentes: DGT; CartoCiudad (CC BY 4.0, ign.es); © colaboradores de OpenStreetMap (ODbL).
