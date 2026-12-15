"""Pasa a texto el PDF del informe de cinemómetros de la DGT, como lo lee dgt_pdf.py.

Uso: python -I pdf_a_texto.py <informe.pdf> <dgt.txt>

Necesita pypdf (python -m pip install pypdf). Cada página empieza con una línea "=== PAGINA n".
"""
import sys

import pypdf


def main(src, dst):
    reader = pypdf.PdfReader(src)
    with open(dst, "w", encoding="utf-8") as out:
        for i, page in enumerate(reader.pages, 1):
            out.write(f"\n=== PAGINA {i}\n")
            out.write(page.extract_text() or "")
    print(f"{len(reader.pages)} páginas -> {dst}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
