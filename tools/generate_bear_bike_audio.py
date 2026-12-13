#!/usr/bin/env python3
"""Deterministic original audio for the "Bear Bike" (小熊骑车) TV game.

Every effect and every music note is synthesised from scratch with the Python
standard library; no samples or third-party instruments are used.  The script
writes eleven 24 kHz / 16-bit / mono PCM WAV effects and one seamless 32-second
Vorbis music loop to ``app/src/main/res/raw``.

Design intent: a warm, acoustic road-trip soundtrack with a soft felt kick,
strummed plucks, a round bass, a whistled lead and a gentle shaker.  Effects are
bright but rolled off so bicycle bells and honey pickups never pierce on small
TV speakers.

Run from anywhere:

    python3 tools/generate_bear_bike_audio.py

Requires Python 3.10+ and ffmpeg with libvorbis.
"""

from __future__ import annotations

import array
import math
import os
import random
import shutil
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RAW_DIR = ROOT / "app" / "src" / "main" / "res" / "raw"

SR = 24000
MUSIC_SR = 22050
TAU = 2.0 * math.pi
FIXED_OGG_SERIAL = 0x42425244  # "BBRD"

MUSIC_BPM = 120
MUSIC_BARS = 16
MUSIC_BEAT = int(round(MUSIC_SR * 60.0 / MUSIC_BPM))
MUSIC_BAR = MUSIC_BEAT * 4
MUSIC_N = MUSIC_BAR * MUSIC_BARS


def db_to_amp(db: float) -> float:
    return 10.0 ** (db / 20.0)


def midi_hz(note: float) -> float:
    return 440.0 * (2.0 ** ((note - 69.0) / 12.0))


def clamp(x: float, lo: float, hi: float) -> float:
    return lo if x < lo else hi if x > hi else x


def soft_clip(x: float, drive: float = 1.0) -> float:
    return math.tanh(drive * x) / math.tanh(drive)


def white_noise(n: int, rng: random.Random) -> list[float]:
    return [rng.uniform(-1.0, 1.0) for _ in range(n)]


def fade_in(x: list[float], sr: int, seconds: float) -> None:
    m = min(len(x), max(1, int(round(seconds * sr))))
    for i in range(m):
        x[i] *= (i + 1) / m


def fade_out(x: list[float], sr: int, seconds: float) -> None:
    m = min(len(x), max(1, int(round(seconds * sr))))
    for i in range(m):
        g = 0.5 + 0.5 * math.cos(math.pi * (i + 1) / m)
        x[len(x) - m + i] *= g


def remove_dc(values: list[float]) -> list[float]:
    mean = sum(values) / max(1, len(values))
    return [v - mean for v in values]


def normalise_peak(values: list[float], target_db: float) -> list[float]:
    peak = max((abs(v) for v in values), default=0.0)
    if peak <= 1.0e-12:
        raise ValueError("cannot normalise silence")
    gain = db_to_amp(target_db) / peak
    return [v * gain for v in values]


def biquad_coeffs(kind: str, fc: float, q: float, sr: int):
    fc = min(fc, sr * 0.49)
    w0 = TAU * fc / sr
    cw = math.cos(w0)
    sw = math.sin(w0)
    alpha = sw / (2.0 * q)
    if kind == "lowpass":
        b0 = (1.0 - cw) * 0.5
        b1 = 1.0 - cw
        b2 = b0
    elif kind == "highpass":
        b0 = (1.0 + cw) * 0.5
        b1 = -(1.0 + cw)
        b2 = b0
    elif kind == "bandpass":
        b0 = alpha
        b1 = 0.0
        b2 = -alpha
    else:
        raise ValueError(kind)
    a0 = 1.0 + alpha
    a1 = -2.0 * cw
    a2 = 1.0 - alpha
    return (b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)


def biquad(x: list[float], coeffs, sr: int = SR) -> list[float]:
    b0, b1, b2, a1, a2 = coeffs
    y = [0.0] * len(x)
    x1 = x2 = y1 = y2 = 0.0
    for i, xi in enumerate(x):
        yi = b0 * xi + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        y[i] = yi
        x2, x1 = x1, xi
        y2, y1 = y1, yi
    return y


def lowpass(x: list[float], fc: float, q: float = .70710678,
            sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("lowpass", fc, q, sr), sr)


def highpass(x: list[float], fc: float, q: float = .70710678,
             sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("highpass", fc, q, sr), sr)


def bandpass(x: list[float], fc: float, q: float = .9,
             sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("bandpass", fc, q, sr), sr)


def periodic_biquad(x: array.array, coeffs) -> array.array:
    """Filter two loops and keep the second, so the loop seam stays smooth."""
    b0, b1, b2, a1, a2 = coeffs
    n = len(x)
    y = array.array("d", [0.0]) * n
    x1 = x2 = y1 = y2 = 0.0
    for p in range(2):
        for i in range(n):
            xi = x[i]
            yi = b0 * xi + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            if p == 1:
                y[i] = yi
            x2, x1 = x1, xi
            y2, y1 = y1, yi
    return y


def bell_note(freq: float, n: int, sr: int,
              partials: list[tuple[float, float, float]],
              attack: float = .002, pitch_drop: float = 0.0) -> list[float]:
    out = [0.0] * n
    for i in range(n):
        t = i / sr
        drift = 1.0 + pitch_drop * math.exp(-t / .012) if pitch_drop else 1.0
        env = min(1.0, t / attack)
        v = 0.0
        for ratio, amp, decay in partials:
            v += amp * math.sin(TAU * freq * ratio * drift * t) \
                * math.exp(-t / decay)
        out[i] = v * env
    return out


# ---------------------------------------------------------------------------
# Effects
# ---------------------------------------------------------------------------

def make_bell() -> list[float]:
    """Two bright bicycle-bell dings with a short metallic tail."""
    n = int(.78 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, .30), (2.02, .34, .20), (2.76, .16, .14),
                (5.40, .07, .08)]
    for start_s, note, gain in ((.015, 96, .90), (.190, 96, 1.0)):
        start = int(start_s * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=.0015, pitch_drop=.002)
        for j, v in enumerate(voice):
            out[start + j] += gain * .30 * v
    strike = lowpass(highpass(white_noise(int(.02 * SR), random.Random(11)),
                              2800.0), 7000.0)
    for i, v in enumerate(strike):
        out[i] += .055 * v * math.exp(-i / (.005 * SR))
    return lowpass(out, 10000.0, .7)


def make_move() -> list[float]:
    n = int(.10 * SR)
    out = [0.0] * n
    for i in range(n):
        t = i / SR
        out[i] = .22 * math.sin(TAU * 1250.0 * t) \
            * (1.0 - math.exp(-t / .001)) * math.exp(-t / .018)
    return lowpass(out, 5000.0, .7)


def make_select() -> list[float]:
    n = int(.24 * SR)
    out = [0.0] * n
    for start_s, note, gain in ((0.0, 84, .8), (.070, 91, 1.0)):
        start = int(start_s * SR)
        voice = bell_note(midi_hz(note), n - start, SR,
                          [(1.0, 1.0, .12), (2.0, .24, .08)], attack=.0015)
        for j, v in enumerate(voice):
            out[start + j] += .22 * gain * v
    return lowpass(out, 9000.0, .7)


def make_honey() -> list[float]:
    """Warm rising sparkle: C6 - E6 - G6 with a glassy tail."""
    n = int(.52 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, .22), (2.01, .30, .13), (3.03, .10, .08)]
    for k, note in enumerate((84, 88, 91)):
        start = int((.006 + .060 * k) * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=.0015)
        for j, v in enumerate(voice):
            out[start + j] += .25 * v
    return lowpass(highpass(out, 250.0), 9500.0, .7)


def make_combo() -> list[float]:
    """Four-note upward flourish for an extended honey combo."""
    n = int(.66 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, .20), (2.0, .32, .11), (4.01, .06, .05)]
    for k, note in enumerate((79, 84, 88, 91)):
        start = int((.004 + .055 * k) * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=.0015)
        for j, v in enumerate(voice):
            out[start + j] += .22 * v
    return lowpass(highpass(out, 300.0), 9800.0, .7)


def make_checkpoint() -> list[float]:
    """Friendly two-chord checkpoint chime."""
    n = int(.95 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, .38), (2.0, .28, .22), (3.0, .10, .14)]
    for start_s, notes, gain in ((.010, (72, 76), .8), (.190, (79, 84), 1.0)):
        start = int(start_s * SR)
        for note in notes:
            voice = bell_note(midi_hz(note), n - start, SR, partials,
                              attack=.004, pitch_drop=.001)
            for j, v in enumerate(voice):
                out[start + j] += .16 * gain * v
    shimmer = highpass(white_noise(n, random.Random(21)), 5200.0)
    for i in range(n):
        t = i / SR
        out[i] += .028 * shimmer[i] * (1.0 - math.exp(-t / .03)) \
            * math.exp(-t / .36)
    return lowpass(out, 9200.0, .7)


def make_crash() -> list[float]:
    """Wooden crate / metal clank with a low thud and short debris tail."""
    n = int(.82 * SR)
    rng = random.Random(0xC2A5)
    out = [0.0] * n
    noise = white_noise(n, rng)
    body = lowpass(noise, 1500.0, .8)
    for i in range(n):
        t = i / SR
        env = (1.0 - math.exp(-t / .0015)) * math.exp(-t / .11)
        out[i] += .42 * body[i] * env
    for i in range(n):
        t = i / SR
        f = 78.0 + 82.0 * math.exp(-t / .045)
        out[i] += .55 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / .003)) * math.exp(-t / .12)
    # Metallic clank around 700 Hz with inharmonic partials.
    clank = bell_note(690.0, int(.42 * SR), SR,
                      [(1.0, 1.0, .10), (1.73, .55, .08),
                       (2.41, .30, .06)], attack=.001)
    for j, v in enumerate(clank):
        out[j] += .16 * v
    for i in range(n):
        t = i / SR
        out[i] += .10 * white_noise(1, rng)[0] * math.exp(-t / .02)
    return lowpass(out, 6500.0, .7)


def make_boost() -> list[float]:
    """Airy rising whoosh with a soft low-end push."""
    n = int(1.05 * SR)
    rng = random.Random(0xB0057)
    out = [0.0] * n
    air = white_noise(n, rng)
    # One-pole sweep from 500 Hz to 7 kHz.
    state = 0.0
    for i in range(n):
        u = i / max(1, n - 1)
        fc = 500.0 * ((7000.0 / 500.0) ** u)
        a = 1.0 - math.exp(-TAU * fc / SR)
        state += a * (air[i] - state)
        out[i] += .36 * state * math.sin(math.pi * u) ** 1.2
    phase = 0.0
    for i in range(n):
        t = i / SR
        u = i / max(1, n - 1)
        f = 110.0 + 260.0 * u
        phase = (phase + TAU * f / SR) % TAU
        out[i] += .13 * math.sin(phase) * math.sin(math.pi * u)
    return lowpass(highpass(out, 90.0), 9000.0, .7)


def make_tunnel() -> list[float]:
    """Muffled low rumble when entering a tunnel."""
    n = int(.95 * SR)
    rng = random.Random(0x7A11)
    out = [0.0] * n
    noise = lowpass(white_noise(n, rng), 260.0, .7)
    for i in range(n):
        t = i / SR
        env = (1.0 - math.exp(-t / .05)) * (1.0 - math.exp(-(n / SR - t) / .12))
        out[i] += .48 * noise[i] * env
    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 62.0 + 9.0 * math.sin(TAU * .8 * t)
        phase = (phase + TAU * f / SR) % TAU
        out[i] += .13 * math.sin(phase) \
            * (1.0 - math.exp(-t / .10)) * (1.0 - math.exp(-(n / SR - t) / .15))
    return lowpass(out, 900.0, .7)


def make_clear() -> list[float]:
    """Short warm fanfare for reaching a finish line."""
    n = int(1.65 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, .42), (2.0, .26, .25), (3.0, .10, .16)]
    for start_s, note, gain in ((.010, 72, .8), (.150, 76, .85),
                                (.290, 79, .9), (.470, 84, 1.0)):
        start = int(start_s * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=.004, pitch_drop=.001)
        for j, v in enumerate(voice):
            out[start + j] += .19 * gain * v
    chord_start = int(.470 * SR)
    for note, gain in ((48, .20), (60, .12), (64, .10), (67, .09), (72, .08)):
        voice = bell_note(midi_hz(note), n - chord_start, SR,
                          [(1.0, 1.0, .75), (2.0, .20, .45)],
                          attack=.020, pitch_drop=.001)
        for j, v in enumerate(voice):
            out[chord_start + j] += gain * v
    shimmer = highpass(white_noise(n, random.Random(31)), 6500.0)
    for i in range(n):
        t = i / SR
        out[i] += .036 * shimmer[i] * (1.0 - math.exp(-t / .04)) \
            * math.exp(-t / .30)
    return lowpass(highpass(out, 100.0), 9200.0, .7)


def make_fail() -> list[float]:
    """Gentle descending 'aww' with a soft final thud."""
    n = int(1.35 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, .32), (2.0, .24, .18), (3.0, .08, .12)]
    for start_s, note, gain in ((.02, 76, .9), (.20, 72, .9),
                                (.40, 69, .95), (.62, 64, 1.0)):
        start = int(start_s * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=.01, pitch_drop=.002)
        for j, v in enumerate(voice):
            out[start + j] += .18 * gain * v
    for i in range(n):
        t = i / SR
        f = 86.0 + 40.0 * math.exp(-t / .06)
        out[i] += .17 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / .004)) * math.exp(-t / .18)
    return lowpass(highpass(out, 80.0), 6000.0, .7)


EFFECTS = [
    ("bear_bike_move.wav", make_move, -2.0, .012),
    ("bear_bike_select.wav", make_select, -2.0, .030),
    ("bear_bike_bell.wav", make_bell, -2.0, .060),
    ("bear_bike_honey.wav", make_honey, -2.2, .050),
    ("bear_bike_combo.wav", make_combo, -2.0, .060),
    ("bear_bike_checkpoint.wav", make_checkpoint, -2.0, .080),
    ("bear_bike_crash.wav", make_crash, -2.2, .080),
    ("bear_bike_boost.wav", make_boost, -2.0, .100),
    ("bear_bike_tunnel.wav", make_tunnel, -3.0, .120),
    ("bear_bike_clear.wav", make_clear, -2.0, .140),
    ("bear_bike_fail.wav", make_fail, -2.4, .150),
]


# ---------------------------------------------------------------------------
# Music
# ---------------------------------------------------------------------------

def wrap_add(dst: array.array, start: int, src: list[float],
             gain: float = 1.0) -> None:
    n = len(dst)
    m = len(src)
    pos = start % n
    i = 0
    while i < m:
        take = min(m - i, n - pos)
        for j in range(take):
            dst[pos + j] += gain * src[i + j]
        i += take
        pos = (pos + take) % n


def add_echo(buf: array.array, delay_s: float, gain: float) -> None:
    src = list(buf)
    n = len(buf)
    d = int(round(delay_s * MUSIC_SR)) % n
    for i in range(n):
        buf[i] += gain * src[(i - d) % n]


def scale_rms(buf: array.array, target_db: float) -> None:
    total = sum(v * v for v in buf)
    rms = math.sqrt(total / max(1, len(buf)))
    if rms <= 1.0e-12:
        return
    gain = db_to_amp(target_db) / rms
    for i in range(len(buf)):
        buf[i] *= gain


def pluck(freq: float, n: int, velocity: float) -> list[float]:
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        drift = 1.0 + .002 * math.exp(-t / .012)
        phase = (phase + TAU * freq * drift / MUSIC_SR) % TAU
        wave = (math.sin(phase) + .38 * math.sin(2.0 * phase)
                + .16 * math.sin(3.0 * phase) + .06 * math.sin(4.0 * phase))
        env = min(1.0, t / .003) * math.exp(-t / .22)
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / .04))
        out[i] = wave * env * release * velocity
    return lowpass(out, 6000.0, .72, MUSIC_SR)


def bass(freq: float, n: int, velocity: float) -> list[float]:
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        f = freq * (1.0 + .002 * math.exp(-t / .01))
        phase = (phase + TAU * f / MUSIC_SR) % TAU
        wave = math.sin(phase) + .32 * math.sin(2.0 * phase) \
            + .10 * math.sin(3.0 * phase)
        env = min(1.0, t / .006) * (.25 + .75 * math.exp(-t / .24))
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / .04))
        out[i] = wave * env * release * velocity
    return lowpass(out, 800.0, .72, MUSIC_SR)


def pad(freq: float, n: int, velocity: float) -> list[float]:
    out = [0.0] * n
    pa = 0.0
    pb = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        pa = (pa + TAU * freq * 1.004 / MUSIC_SR) % TAU
        pb = (pb + TAU * freq * .996 / MUSIC_SR) % TAU
        wave = math.sin(pa) + .18 * math.sin(2.0 * pa) \
            + .80 * math.sin(pb) + .15 * math.sin(2.0 * pb)
        attack = min(1.0, t / .55)
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / .55))
        out[i] = wave * attack * release * velocity
    return lowpass(out, 2200.0, .7, MUSIC_SR)


def whistle(freq: float, n: int, velocity: float) -> list[float]:
    """Breathy sine whistle with delayed vibrato and a soft attack."""
    rng = random.Random(int(freq * 100))
    out = [0.0] * n
    phase = 0.0
    breath = bandpass(white_noise(n, rng), 1800.0, 1.3, MUSIC_SR)
    for i in range(n):
        t = i / MUSIC_SR
        vib = 1.0 + .009 * math.sin(TAU * 5.2 * t) * min(1.0, t / .25)
        phase = (phase + TAU * freq * vib / MUSIC_SR) % TAU
        env = min(1.0, t / .035) * min(1.0, max(0.0, (n / MUSIC_SR - t) / .08))
        out[i] = (math.sin(phase) + .05 * math.sin(2.0 * phase)) * env * velocity
        out[i] += breath[i] * env * velocity * .008
    return lowpass(out, 7000.0, .7, MUSIC_SR)


def kick() -> list[float]:
    n = int(.30 * MUSIC_SR)
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        f = 54.0 + 72.0 * math.exp(-t / .042)
        phase = (phase + TAU * f / MUSIC_SR) % TAU
        env = (1.0 - math.exp(-t / .0015)) * math.exp(-t / .13)
        out[i] = math.sin(phase) * env
    return lowpass(out, 1400.0, .7, MUSIC_SR)


def shaker(rng: random.Random) -> list[float]:
    n = int(.055 * MUSIC_SR)
    band = highpass(white_noise(n, rng), 4500.0, .7, MUSIC_SR)
    band = lowpass(band, 8500.0, .6, MUSIC_SR)
    out = [0.0] * n
    for i in range(n):
        t = i / MUSIC_SR
        out[i] = band[i] * min(1.0, t / .0012) * math.exp(-t / .017)
    return out


# 16 bars of C - G - Am - F, then C - G - F - G, repeated twice.
PROGRESSION = [
    (48, (60, 64, 67, 72)), (43, (55, 59, 62, 67)),
    (45, (57, 60, 64, 69)), (41, (53, 57, 60, 65)),
    (48, (60, 64, 67, 72)), (43, (55, 59, 62, 67)),
    (41, (53, 57, 60, 65)), (43, (55, 59, 62, 67)),
    (48, (60, 64, 67, 72)), (43, (55, 59, 62, 67)),
    (45, (57, 60, 64, 69)), (41, (53, 57, 60, 65)),
    (48, (60, 64, 67, 72)), (43, (55, 59, 62, 67)),
    (41, (53, 57, 60, 65)), (43, (55, 59, 62, 67)),
]

# One note per eighth-note slot; None is a rest. The tune is deliberately
# stepwise and repeats every four bars so it is easy to hum.
MELODY = [
    [76, None, 79, None, 84, None, 79, None],
    [74, None, 79, None, 83, None, 79, None],
    [76, None, 81, None, 84, None, 81, None],
    [77, None, 81, None, 84, None, 81, None],
    [79, None, 76, None, 72, None, 76, None],
    [79, None, 83, None, 86, None, 83, None],
    [81, None, 84, None, 81, None, 77, None],
    [79, None, 74, None, 79, None, 83, None],
    [84, None, 79, None, 76, None, 79, None],
    [83, None, 79, None, 74, None, 79, None],
    [81, None, 76, None, 72, None, 76, None],
    [77, None, 81, None, 84, None, 86, None],
    [84, None, 81, None, 79, None, 76, None],
    [79, None, 83, None, 86, None, 83, None],
    [81, None, 77, None, 74, None, 79, None],
    [83, None, 79, None, 74, None, 71, None],
]

STRUM_SLOTS = (0, 2, 3, 5, 6)


def eighth_pos(bar: int, slot: int) -> int:
    return (bar * MUSIC_BAR + slot * MUSIC_BEAT // 2) % MUSIC_N


def render_music() -> tuple[array.array, dict[str, float]]:
    rng = random.Random(0xBEA12)
    n = MUSIC_N
    lead = array.array("d", [0.0]) * n
    plucks = array.array("d", [0.0]) * n
    bass_bus = array.array("d", [0.0]) * n
    pad_bus = array.array("d", [0.0]) * n
    drums = array.array("d", [0.0]) * n
    kick_positions: list[int] = []

    for bar, (root, chord) in enumerate(PROGRESSION):
        bar_start = bar * MUSIC_BAR
        for note in chord[1:]:
            wrap_add(pad_bus, bar_start, pad(midi_hz(note), int(.9 * MUSIC_SR), .18))
        for slot in STRUM_SLOTS:
            pos = eighth_pos(bar, slot)
            gain = .38 if slot == 0 else .26
            for index, note in enumerate(chord):
                wrap_add(plucks, pos + index * int(.010 * MUSIC_SR),
                         pluck(midi_hz(note), int(.42 * MUSIC_SR), gain))
        if bar % 4 == 0:
            wrap_add(plucks, eighth_pos(bar, 6),
                     pluck(midi_hz(chord[1] + 12), int(.50 * MUSIC_SR), .22))
        for slot in (0, 4):
            wrap_add(bass_bus, eighth_pos(bar, slot),
                     bass(midi_hz(root), int(.52 * MUSIC_SR), .85))
        melody = MELODY[bar]
        for slot, note in enumerate(melody):
            if note is None:
                continue
            length = int((.48 if slot == 0 else .38) * MUSIC_SR)
            wrap_add(lead, eighth_pos(bar, slot),
                     whistle(midi_hz(note), length, .50))
        for slot in (0, 4):
            pos = eighth_pos(bar, slot)
            wrap_add(drums, pos, kick(), .80 if slot == 0 else .62)
            kick_positions.append(pos)
        if bar in (3, 7, 11, 15):
            pos = eighth_pos(bar, 7)
            wrap_add(drums, pos, kick(), .38)
            kick_positions.append(pos)
        for slot in range(8):
            wrap_add(drums, eighth_pos(bar, slot), shaker(rng),
                     .30 if slot % 2 == 0 else .20)

    add_echo(lead, .243, .11)
    add_echo(lead, .486, .04)
    scale_rms(drums, -20.5)
    scale_rms(bass_bus, -22.0)
    scale_rms(pad_bus, -29.0)
    scale_rms(plucks, -24.0)
    scale_rms(lead, -19.5)

    duck = array.array("d", [1.0]) * n
    for pos in kick_positions:
        for j in range(int(.24 * MUSIC_SR)):
            idx = (pos + j) % n
            g = 1.0 - .14 * math.exp(-j / (.10 * MUSIC_SR))
            if g < duck[idx]:
                duck[idx] = g

    mix = array.array("d", [0.0]) * n
    for i in range(n):
        mix[i] = drums[i] + (bass_bus[i] + pad_bus[i] + plucks[i]
                             + lead[i]) * duck[i]
    mix = periodic_biquad(mix, biquad_coeffs("highpass", 35.0, .7, MUSIC_SR))
    mix = periodic_biquad(mix, biquad_coeffs("lowpass", 9200.0, .62, MUSIC_SR))
    for i in range(n):
        mix[i] = soft_clip(mix[i] * 1.06, 1.10)
    mean = sum(mix) / n
    for i in range(n):
        mix[i] -= mean
    peak = max(abs(v) for v in mix)
    gain = db_to_amp(-3.0) / peak
    for i in range(n):
        mix[i] *= gain

    stats = {
        "duration": n / MUSIC_SR,
        "samples": n,
        "bpm": MUSIC_BPM,
        "bars": MUSIC_BARS,
        "beat_samples": MUSIC_BEAT,
        "bar_samples": MUSIC_BAR,
        "peak_db": 20.0 * math.log10(max(abs(v) for v in mix)),
        "rms_db": 20.0 * math.log10(
            math.sqrt(sum(v * v for v in mix) / n)),
        "boundary_jump_lsb": abs(mix[0] - mix[-1]) * 32768.0,
    }
    return mix, stats


# ---------------------------------------------------------------------------
# Output
# ---------------------------------------------------------------------------

def write_wav(path: Path, samples: list[float], sr: int) -> None:
    ints = array.array("h")
    for v in samples:
        ints.append(int(round(clamp(v, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        ints.byteswap()
    with wave.open(str(path), "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(sr)
        wav.writeframes(ints.tobytes())


def finish_effect(name: str, samples: list[float], target_db: float,
                  fade_seconds: float) -> tuple[str, float, float]:
    samples = remove_dc(samples)
    fade_in(samples, SR, .0004)
    fade_out(samples, SR, fade_seconds)
    samples = normalise_peak(samples, target_db)
    path = RAW_DIR / name
    write_wav(path, samples, SR)
    with wave.open(str(path), "rb") as wav:
        frames = wav.getnframes()
        rate = wav.getframerate()
        channels = wav.getnchannels()
        width = wav.getsampwidth()
        raw = wav.readframes(frames)
    pcm = array.array("h")
    pcm.frombytes(raw)
    if sys.byteorder == "big":
        pcm.byteswap()
    peak = max((abs(v) for v in pcm), default=0) / 32767.0
    if (rate, channels, width) != (SR, 1, 2) or frames <= 0 or peak <= 0:
        raise RuntimeError(f"{name}: invalid output")
    return name, frames / SR, 20.0 * math.log10(peak)


def _ogg_crc_table() -> list[int]:
    table = []
    for i in range(256):
        r = i << 24
        for _ in range(8):
            if r & 0x80000000:
                r = ((r << 1) ^ 0x04C11DB7) & 0xFFFFFFFF
            else:
                r = (r << 1) & 0xFFFFFFFF
        table.append(r)
    return table


_OGG_CRC_TABLE = _ogg_crc_table()


def _ogg_crc(data: bytes | bytearray) -> int:
    crc = 0
    for b in data:
        crc = ((crc << 8) & 0xFFFFFFFF) ^ _OGG_CRC_TABLE[((crc >> 24) & 0xFF) ^ b]
    return crc


def fix_ogg_serial(data: bytes, serial: int = FIXED_OGG_SERIAL) -> bytes:
    out = bytearray(data)
    pos = 0
    pages = 0
    while pos < len(out):
        if out[pos:pos + 4] != b"OggS":
            raise ValueError(f"invalid Ogg page at {pos}")
        segments = out[pos + 26]
        header = 27 + segments
        page_len = header + sum(out[pos + 27:pos + 27 + segments])
        if page_len < header or pos + page_len > len(out):
            raise ValueError("truncated Ogg page")
        out[pos + 14:pos + 18] = struct.pack("<I", serial)
        out[pos + 22:pos + 26] = b"\x00\x00\x00\x00"
        out[pos + 22:pos + 26] = struct.pack("<I", _ogg_crc(out[pos:pos + page_len]))
        pos += page_len
        pages += 1
    if pages == 0:
        raise ValueError("empty Ogg stream")
    return bytes(out)


def encode_music(samples: array.array) -> None:
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        raise RuntimeError("ffmpeg with libvorbis is required")
    pcm = array.array("h")
    for v in samples:
        pcm.append(int(round(clamp(v, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        pcm.byteswap()
    target = RAW_DIR / "bear_bike_music.ogg"
    fd, tmp_name = tempfile.mkstemp(prefix=".bear_music_", suffix=".ogg",
                                    dir=RAW_DIR)
    try:
        os.close(fd)
        Path(tmp_name).unlink(missing_ok=True)
        cmd = [
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "s16le", "-ar", str(MUSIC_SR), "-ac", "1", "-i", "pipe:0",
            "-c:a", "libvorbis", "-q:a", "8", "-ar", str(MUSIC_SR),
            "-ac", "1", "-map_metadata", "-1", "-fflags", "+bitexact",
            "-flags:a", "+bitexact", "-threads", "1", "-f", "ogg", tmp_name,
        ]
        proc = subprocess.run(cmd, input=pcm.tobytes(), capture_output=True)
        if proc.returncode != 0:
            raise RuntimeError("ffmpeg failed:\n"
                               + proc.stderr.decode("utf-8", "replace"))
        target.write_bytes(fix_ogg_serial(Path(tmp_name).read_bytes()))
        check = subprocess.run(
            [ffmpeg, "-hide_banner", "-v", "error", "-i", str(target),
             "-f", "null", "-"], capture_output=True)
        if check.returncode != 0:
            raise RuntimeError("encoded OGG failed to decode")
    finally:
        Path(tmp_name).unlink(missing_ok=True)


def main() -> int:
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    print("Synthesising Bear Bike audio (all original synthesis)")
    for name, fn, peak, fade in EFFECTS:
        out, duration, peak_db = finish_effect(name, fn(), peak, fade)
        print(f"  {out:26s} {duration:6.3f}s  {SR} Hz  mono 16-bit  "
              f"peak {peak_db:6.2f} dBFS")
    music, stats = render_music()
    encode_music(music)
    print(f"  bear_bike_music.ogg        {stats['duration']:6.3f}s  "
          f"{MUSIC_SR} Hz  mono Vorbis  peak {stats['peak_db']:6.2f} dBFS  "
          f"RMS {stats['rms_db']:6.2f} dBFS")
    print(f"  loop {stats['bpm']} BPM, {stats['bars']} bars, "
          f"{stats['samples']} samples; boundary jump "
          f"{stats['boundary_jump_lsb']:.1f} LSB")
    print("Done.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
