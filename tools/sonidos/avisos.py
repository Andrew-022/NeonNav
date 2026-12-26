"""Los avisos sonoros de los radares, hechos desde cero (sin muestras ni sonidos de nadie).

    python tools/sonidos/avisos.py

Escribe en app/src/main/res/raw:
  radar_ahead.wav  Un radar delante: dos notas que suben (detrás va la frase de la voz).
  radar_near.wav   A punto de pasarlo: cuatro pitidos rápidos.

Para cambiarlos, toca las notas de abajo y vuelve a ejecutarlo. Solo usa Python, sin instalar nada.
"""

import array
import math
import os
import sys
import wave

RATE = 22050
# Un instante de silencio delante: los cascos y manos libres por Bluetooth se comen el principio de
# un sonido cuando no estaba sonando nada.
LEAD = 0.15

# El volumen de cada uno (el pico, de 0 a 1). Medido como lo percibe el oído, quedan 2 o 3 dB por encima
# de la voz de Android en español: se notan sin dar un susto a quien los lleva en el casco. Un pitido
# seguido suena mucho más fuerte que una voz con el mismo pico; por eso el suyo es más bajo.
AHEAD_PEAK = 0.45
NEAR_PEAK = 0.29


def note(freq, seconds, decay=None, partials=((1, 1.0), (2, 0.25), (3, 0.08))):
    """Una nota: [decay] segundos en caer (como una campana), o igual de fuerte hasta el final."""
    n = int(seconds * RATE)
    attack, release = int(0.004 * RATE), int(0.012 * RATE)
    out = []
    for i in range(n):
        t = i / RATE
        level = math.exp(-t / decay) if decay else 1.0
        # Sin chasquidos al empezar ni al acabar.
        level *= min(1.0, i / attack) * min(1.0, (n - 1 - i) / release)
        out.append(level * sum(a * math.sin(2 * math.pi * freq * k * t) for k, a in partials))
    return out


def silence(seconds):
    return [0.0] * int(seconds * RATE)


def mix(*tracks):
    """Suma varias pistas: (segundo en que entra, muestras)."""
    total = [0.0] * max(int(at * RATE) + len(s) for at, s in tracks)
    for at, samples in tracks:
        start = int(at * RATE)
        for i, v in enumerate(samples):
            total[start + i] += v
    return total


def write(path, samples, peak):
    top = max(abs(v) for v in samples)
    data = array.array("h", (int(round(v / top * peak * 32767)) for v in samples))
    if sys.byteorder == "big":
        data.byteswap()
    with wave.open(path, "wb") as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(RATE)
        f.writeframes(data.tobytes())
    print(f"{os.path.basename(path)}: {len(samples) / RATE:.2f} s, {os.path.getsize(path) // 1024} KB")


def main():
    raw = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "app", "src", "main", "res", "raw")
    # Do y sol agudos: la segunda entra mientras se apaga la primera.
    ahead = mix((LEAD, note(1046.5, 0.30, decay=0.10)), (LEAD + 0.15, note(1568.0, 0.55, decay=0.16)))
    # Un timbre más seco, para que no se confunda con el otro.
    beep = note(1760.0, 0.085, partials=((1, 1.0), (3, 0.22), (5, 0.07)))
    near = silence(LEAD) + sum((beep + silence(0.075) for _ in range(4)), [])
    write(os.path.join(raw, "radar_ahead.wav"), ahead, AHEAD_PEAK)
    write(os.path.join(raw, "radar_near.wav"), near, NEAR_PEAK)


if __name__ == "__main__":
    main()
