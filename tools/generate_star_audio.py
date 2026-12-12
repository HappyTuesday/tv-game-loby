#!/usr/bin/env python3
"""Deterministic original audio generator for the "Star Fighter" TV game.

Everything is synthesized from scratch with the Python standard library.
Effects are written as 24 kHz / 16-bit / mono PCM WAV files.  The loopable
background track is synthesized at 22050 Hz and encoded to mono Vorbis with
ffmpeg.

The script is intentionally self-contained and rerunnable: no samples,
downloads, random sources, or external assets are used.  Ogg page serial
numbers are replaced with a fixed value (and all CRCs recalculated) because
ffmpeg otherwise picks a random stream serial, which would make the encoded
file hash change from run to run.

Run from anywhere:

    python3 tools/generate_star_audio.py

Requires: Python 3.10+ and ffmpeg with libvorbis.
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

SR = 24000                 # effect sample rate
MUSIC_SR = 22050           # music sample rate (Vorbis source)
TAU = 2.0 * math.pi
FIXED_OGG_SERIAL = 0x53544152  # "STAR"
MUSIC_BPM = 108
MUSIC_BARS = 16
MUSIC_BEAT = int(round(MUSIC_SR * 60.0 / MUSIC_BPM))  # 12250 samples
MUSIC_BAR = MUSIC_BEAT * 4                            # 49000 samples
MUSIC_HALF_BEAT = MUSIC_BEAT // 2                     # 6125 samples
MUSIC_N = MUSIC_BAR * MUSIC_BARS                      # 784000 samples


# ---------------------------------------------------------------------------
# Basic signal helpers
# ---------------------------------------------------------------------------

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


def normalise_peak(x: list[float], target_db: float) -> list[float]:
    peak = max((abs(v) for v in x), default=0.0)
    if peak <= 1.0e-12:
        raise ValueError("cannot normalise a silent buffer")
    gain = db_to_amp(target_db) / peak
    return [v * gain for v in x]


def fade_out(x: list[float], sr: int, seconds: float) -> None:
    m = min(len(x), max(1, int(round(seconds * sr))))
    for i in range(m):
        g = 0.5 + 0.5 * math.cos(math.pi * (i + 1) / m)
        x[len(x) - m + i] *= g


def fade_in(x: list[float], sr: int, seconds: float) -> None:
    m = min(len(x), max(1, int(round(seconds * sr))))
    for i in range(m):
        x[i] *= (i + 1) / m


def add_layers(layers: list[list[float]]) -> list[float]:
    n = len(layers[0])
    out = [0.0] * n
    for layer in layers:
        for i, v in enumerate(layer):
            out[i] += v
    return out


# ---------------------------------------------------------------------------
# Filters
# ---------------------------------------------------------------------------

def biquad_coeffs(kind: str, fc: float, q: float = 0.70710678, sr: int = SR):
    """RBJ biquad coefficients, normalised so a0 == 1."""
    fc = min(fc, sr * 0.49)
    w0 = TAU * fc / sr
    cw = math.cos(w0)
    sw = math.sin(w0)
    alpha = sw / (2.0 * q)

    if kind == "lowpass":
        b0 = (1.0 - cw) * 0.5
        b1 = 1.0 - cw
        b2 = b0
        a0 = 1.0 + alpha
        a1 = -2.0 * cw
        a2 = 1.0 - alpha
    elif kind == "highpass":
        b0 = (1.0 + cw) * 0.5
        b1 = -(1.0 + cw)
        b2 = b0
        a0 = 1.0 + alpha
        a1 = -2.0 * cw
        a2 = 1.0 - alpha
    elif kind == "bandpass":
        b0 = alpha
        b1 = 0.0
        b2 = -alpha
        a0 = 1.0 + alpha
        a1 = -2.0 * cw
        a2 = 1.0 - alpha
    else:
        raise ValueError(kind)

    return (b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)


def biquad(x: list[float], coeffs) -> list[float]:
    b0, b1, b2, a1, a2 = coeffs
    y = [0.0] * len(x)
    x1 = x2 = y1 = y2 = 0.0
    for i, xi in enumerate(x):
        yi = b0 * xi + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        y[i] = yi
        x2, x1 = x1, xi
        y2, y1 = y1, yi
    return y


def lowpass(x: list[float], fc: float, q: float = 0.70710678, sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("lowpass", fc, q, sr))


def highpass(x: list[float], fc: float, q: float = 0.70710678, sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("highpass", fc, q, sr))


def bandpass(x: list[float], fc: float, q: float = 0.8, sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("bandpass", fc, q, sr))


def periodic_biquad(x: array.array, coeffs) -> array.array:
    """Filter two consecutive loops, return the second one.

    The input is mathematically periodic, so discarding the first pass leaves
    a filtered buffer whose state is stationary at the loop boundary.  This
    keeps the rendered loop continuous through the master filters.
    """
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


def sweep_lowpass(x: list[float], sr: int, f0: float, f1: float,
                  curve: float = 1.0) -> list[float]:
    """One-pole low-pass with an exponentially interpolated cutoff."""
    n = len(x)
    y = [0.0] * n
    state = 0.0
    if n <= 1:
        return x[:]
    for i, xi in enumerate(x):
        u = (i / (n - 1)) ** curve
        fc = f0 * ((f1 / f0) ** u)
        a = 1.0 - math.exp(-TAU * fc / sr)
        state += a * (xi - state)
        y[i] = state
    return y


# ---------------------------------------------------------------------------
# Oscillator / note helpers
# ---------------------------------------------------------------------------

def sine_sweep(n: int, f0: float, f1: float, sr: int,
               tau: float | None = None, curve: float = 1.0,
               phase0: float = 0.0) -> list[float]:
    """Sine with either exponential (tau) or power-curve frequency glide."""
    out = [0.0] * n
    phase = phase0
    for i in range(n):
        t = i / sr
        if tau is not None:
            f = f0 + (f1 - f0) * math.exp(-t / tau)
        else:
            u = (i / (n - 1)) ** curve if n > 1 else 1.0
            f = f0 * ((f1 / f0) ** u)
        out[i] = math.sin(phase)
        phase = (phase + TAU * f / sr) % TAU
    return out


def additive_sweep(n: int, f0: float, f1: float, harmonics: list[tuple[float, float]],
                   sr: int, tau: float, attack: float, decay: float,
                   phase0: float = 0.0) -> list[float]:
    out = [0.0] * n
    phase = phase0
    for i in range(n):
        t = i / sr
        f = f0 + (f1 - f0) * math.exp(-t / tau)
        phase = (phase + TAU * f / sr) % TAU
        env = min(1.0, t / attack) * math.exp(-t / decay)
        v = 0.0
        for mult, amp in harmonics:
            v += amp * math.sin(phase * mult)
        out[i] = v * env
    return out


def bell_note(freq: float, n: int, sr: int,
              partials: list[tuple[float, float, float]],
              attack: float = 0.002, pitch_drop: float = 0.0,
              phase0: float = 0.0) -> list[float]:
    """Additive bell/pluck.  partials = (ratio, amplitude, decay_seconds)."""
    out = [0.0] * n
    for i in range(n):
        t = i / sr
        drift = 1.0 + pitch_drop * math.exp(-t / 0.012) if pitch_drop else 1.0
        env = min(1.0, t / attack) if attack > 0 else 1.0
        v = 0.0
        for ratio, amp, decay in partials:
            v += amp * math.sin(TAU * freq * ratio * drift * t + phase0 * ratio) \
                * math.exp(-t / decay)
        out[i] = v * env
    return out


# ---------------------------------------------------------------------------
# WAV output
# ---------------------------------------------------------------------------

def write_wav(path: Path, samples: list[float], sr: int) -> None:
    ints = array.array("h")
    for v in samples:
        iv = int(round(clamp(v, -1.0, 1.0) * 32767.0))
        ints.append(iv)
    if sys.byteorder == "big":
        ints.byteswap()
    with wave.open(str(path), "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(sr)
        wav.writeframes(ints.tobytes())


def finish_effect(name: str, samples: list[float], target_db: float,
                  fade_seconds: float = 0.008) -> tuple[str, float, float]:
    fade_in(samples, SR, 0.0004)
    fade_out(samples, SR, fade_seconds)
    samples = normalise_peak(samples, target_db)
    duration = len(samples) / SR
    write_wav(RAW_DIR / name, samples, SR)
    peak = max(abs(v) for v in samples)
    return name, duration, 20.0 * math.log10(peak)


# ---------------------------------------------------------------------------
# Sound effects
# ---------------------------------------------------------------------------

def make_shot() -> list[float]:
    """Warm, tight laser: fast downward glide with a soft low thump."""
    n = int(0.085 * SR)
    rng = random.Random(0x51A7)
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 360.0 + 1150.0 * math.exp(-t / 0.018)
        phase = (phase + TAU * f / SR) % TAU
        attack = min(1.0, t / 0.0015)
        env = attack * math.exp(-t / 0.026)
        laser = math.sin(phase) + 0.30 * math.sin(2.0 * phase) + 0.08 * math.sin(3.0 * phase)
        thump = 0.20 * math.sin(TAU * 116.0 * t) * math.exp(-t / 0.040)
        air = 0.07 * rng.uniform(-1.0, 1.0) * math.exp(-t / 0.008)
        out[i] = laser * env + thump * attack + air
    out = lowpass(out, 5200.0, 0.75)
    out = highpass(out, 90.0)
    out = [soft_clip(v, 1.15) for v in out]
    return out


def make_enemy_shot() -> list[float]:
    """Softer, lower plasma bolt with a little vibrato."""
    n = int(0.130 * SR)
    rng = random.Random(0xE11E)
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 178.0 + 430.0 * math.exp(-t / 0.034)
        phase = (phase + TAU * f / SR) % TAU
        attack = min(1.0, t / 0.0035)
        env = attack * math.exp(-t / 0.058)
        vib = 0.008 * math.sin(TAU * 27.0 * t) * min(1.0, t / 0.025)
        v = (1.0 + vib) * (math.sin(phase) + 0.34 * math.sin(2.0 * phase)
                           + 0.09 * math.sin(3.0 * phase))
        sub = 0.20 * math.sin(TAU * 92.0 * t) * math.exp(-t / 0.048)
        air = 0.05 * rng.uniform(-1.0, 1.0) * math.exp(-t / 0.012)
        out[i] = v * env + sub * attack + air
    out = lowpass(out, 2400.0, 0.75)
    out = highpass(out, 60.0)
    out = [soft_clip(v, 1.05) for v in out]
    return out


def make_hit() -> list[float]:
    """Very short inharmonic metallic tick."""
    n = int(0.065 * SR)
    rng = random.Random(0x4171)
    out = [0.0] * n
    partials = [
        (1.00, 1.00, 0.017),
        (1.42, 0.62, 0.014),
        (1.93, 0.44, 0.011),
        (2.71, 0.26, 0.008),
        (3.44, 0.16, 0.006),
    ]
    for i in range(n):
        t = i / SR
        base = 1900.0 * (1.0 + 0.018 * math.exp(-t / 0.008))
        attack = min(1.0, t / 0.0007)
        v = 0.0
        for ratio, amp, decay in partials:
            v += amp * math.sin(TAU * base * ratio * t) * math.exp(-t / decay)
        tick = 0.35 * rng.uniform(-1.0, 1.0) * math.exp(-t / 0.0045)
        body = 0.10 * math.sin(TAU * 220.0 * t) * math.exp(-t / 0.020)
        out[i] = (v + tick + body) * attack
    out = highpass(out, 420.0)
    out = lowpass(out, 8800.0, 0.72)
    return out


def make_explode() -> list[float]:
    """Small crunchy explosion with a rounded body and controlled sub."""
    n = int(0.400 * SR)
    rng = random.Random(0xB00A)
    noise_a = white_noise(n, rng)
    noise_b = white_noise(n, rng)

    crack = highpass(noise_a, 900.0)
    crack = [v * math.exp(-(i / SR) / 0.042) for i, v in enumerate(crack)]

    body_noise = sweep_lowpass(noise_b, SR, 5200.0, 210.0, curve=0.75)
    body_env = []
    for i in range(n):
        t = i / SR
        attack = min(1.0, t / 0.004)
        body_env.append(attack * (0.25 + 0.75 * math.exp(-t / 0.20)))
    body = [v * e for v, e in zip(body_noise, body_env)]

    rumble = lowpass(noise_a, 360.0, 0.65)
    rumble = [v * math.exp(-(i / SR) / 0.31) for i, v in enumerate(rumble)]

    out = []
    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 46.0 + 96.0 * math.exp(-t / 0.13)
        phase = (phase + TAU * f / SR) % TAU
        sub = 0.52 * math.sin(phase) * min(1.0, t / 0.003) * math.exp(-t / 0.235)
        crunch = 0.68 + 0.32 * math.sin(TAU * 57.0 * t + 0.7 * math.sin(TAU * 19.0 * t))
        out.append(0.72 * crack[i] + 0.95 * body[i] * crunch
                   + 0.40 * rumble[i] + sub)
    out = highpass(out, 40.0)
    out = [soft_clip(v, 1.45) for v in out]
    out = lowpass(out, 7200.0, 0.7)
    return out


def make_big_explode() -> list[float]:
    """Larger boom with rumble tail and scattered debris sparkle."""
    n = int(1.080 * SR)
    rng = random.Random(0xB166)
    noise_a = white_noise(n, rng)
    noise_b = white_noise(n, rng)
    noise_c = white_noise(n, rng)

    crack = highpass(noise_a, 750.0)
    crack = [v * math.exp(-(i / SR) / 0.075) for i, v in enumerate(crack)]

    rumble = sweep_lowpass(noise_b, SR, 1900.0, 72.0, curve=0.8)
    rumble = [v * min(1.0, (i / SR) / 0.004) * math.exp(-(i / SR) / 0.42)
              for i, v in enumerate(rumble)]

    mid = lowpass(noise_c, 520.0, 0.6)
    mid = [v * math.exp(-(i / SR) / 0.26) for i, v in enumerate(mid)]

    out = [0.0] * n
    phase_low = 0.0
    phase_mid = 0.0
    for i in range(n):
        t = i / SR
        fl = 38.0 + 58.0 * math.exp(-t / 0.22)
        phase_low = (phase_low + TAU * fl / SR) % TAU
        fm = 72.0 + 125.0 * math.exp(-t / 0.11)
        phase_mid = (phase_mid + TAU * fm / SR) % TAU
        env = min(1.0, t / 0.003) * math.exp(-t / 0.30)
        out[i] = (0.78 * math.sin(phase_low) + 0.32 * math.sin(phase_mid)) * env
    for i in range(n):
        out[i] = (0.70 * crack[i] + 0.92 * rumble[i] + 0.52 * mid[i]
                  + out[i])

    # Debris sparkle: short inharmonic pings scattered through the tail.
    ping_partials = [(1.0, 1.0, 0.020), (1.63, 0.45, 0.013), (2.41, 0.25, 0.009)]
    for k in range(22):
        start = int(rng.uniform(0.13, 0.92) * n)
        freq = rng.uniform(1450.0, 5200.0)
        dur = int(rng.uniform(0.018, 0.060) * SR)
        amp = rng.uniform(0.045, 0.14)
        pings = bell_note(freq, dur, SR, ping_partials, attack=0.0006)
        stop = min(n, start + dur)
        for j in range(stop - start):
            out[start + j] += pings[j] * amp

    # A handful of tiny filtered noise crackles.
    for k in range(14):
        start = int(rng.uniform(0.25, 0.98) * n)
        dur = int(rng.uniform(0.004, 0.016) * SR)
        amp = rng.uniform(0.03, 0.09)
        for j in range(dur):
            if start + j < n:
                out[start + j] += amp * rng.uniform(-1.0, 1.0) \
                    * math.exp(-j / max(1.0, dur * 0.35))

    out = highpass(out, 34.0)
    out = [soft_clip(v, 1.30) for v in out]
    out = lowpass(out, 6800.0, 0.70)
    return out


def make_pickup() -> list[float]:
    """Bright three-note G-major arpeggio, bell-like and rewarding."""
    n = int(0.300 * SR)
    out = [0.0] * n
    notes = [
        (0.000, 783.99, 0.95),
        (0.078, 987.77, 1.00),
        (0.156, 1174.66, 1.05),
    ]
    partials = [(1.0, 1.0, 0.105), (2.0, 0.26, 0.060),
                (3.0, 0.13, 0.043), (4.01, 0.06, 0.030)]
    for start_s, freq, gain in notes:
        start = int(start_s * SR)
        length = min(n - start, int(0.150 * SR))
        note = bell_note(freq, length, SR, partials, attack=0.0025,
                         pitch_drop=0.0018)
        for j, v in enumerate(note):
            out[start + j] += v * gain * 0.55
    # Very quiet rising air underneath the arpeggio.
    shimmer = sine_sweep(n, 760.0, 2050.0, SR, curve=0.85)
    for i in range(n):
        out[i] += 0.035 * shimmer[i] * min(1.0, i / (0.03 * SR))
    out = highpass(out, 280.0)
    out = lowpass(out, 8800.0, 0.72)
    out = [soft_clip(v, 1.10) for v in out]
    return out


def make_shield() -> list[float]:
    """Glassy shimmer/impact for shield pickup or shield hit."""
    n = int(0.220 * SR)
    rng = random.Random(0x5A1E)
    out = [0.0] * n
    partials = [(1.0, 1.00, 0.100), (1.51, 0.55, 0.080),
                (2.03, 0.40, 0.060), (2.98, 0.22, 0.045),
                (4.04, 0.12, 0.030)]
    for i in range(n):
        t = i / SR
        base = 1244.5 * (1.0 + 0.012 * min(1.0, t / 0.05))
        trem = 0.86 + 0.14 * math.sin(TAU * 36.0 * t)
        attack = min(1.0, t / 0.0015)
        v = 0.0
        for ratio, amp, decay in partials:
            v += amp * math.sin(TAU * base * ratio * t) * math.exp(-t / decay)
        tick = 0.30 * rng.uniform(-1.0, 1.0) * math.exp(-t / 0.010)
        thud = 0.16 * math.sin(TAU * 155.0 * t) * math.exp(-t / 0.040)
        out[i] = (v * trem + tick + thud) * attack
    out = highpass(out, 240.0)
    out = lowpass(out, 9200.0, 0.70)
    return out


def make_bomb() -> list[float]:
    """Dramatic riser/whoosh then a deep controlled boom and rumble."""
    n = int(1.280 * SR)
    rng = random.Random(0xB0AB)
    out = [0.0] * n

    # Rising reverse-cymbal-style whoosh before the blast.
    whoosh_n = int(0.300 * SR)
    noise = white_noise(whoosh_n, rng)
    whoosh = highpass(noise, 300.0)
    whoosh = sweep_lowpass(whoosh, SR, 500.0, 3600.0, curve=0.85)
    for i in range(whoosh_n):
        t = i / SR
        u = i / max(1, whoosh_n - 1)
        env = (u ** 2.0) * (1.0 - math.exp(-t / 0.010))
        out[i] += 0.60 * whoosh[i] * env
    riser = sine_sweep(whoosh_n, 62.0, 620.0, SR, curve=1.7)
    for i in range(whoosh_n):
        u = i / max(1, whoosh_n - 1)
        out[i] += 0.13 * riser[i] * (u ** 1.4)

    # The main blast starts at 0.30 s.
    blast = int(0.30 * SR)
    tail_n = n - blast
    noise2 = white_noise(tail_n, rng)
    blast_noise = sweep_lowpass(noise2, SR, 4200.0, 180.0, curve=0.8)
    blast_noise = [v * (1.0 - math.exp(-(i / SR) / 0.004))
                   * math.exp(-(i / SR) / 0.34) for i, v in enumerate(blast_noise)]

    rumble_n = tail_n
    rumble = lowpass(white_noise(rumble_n, rng), 300.0, 0.65)
    rumble = [v * math.exp(-(i / SR) / 0.55) for i, v in enumerate(rumble)]

    phase = 0.0
    phase_sub = 0.0
    for i in range(tail_n):
        t = i / SR
        f = 40.0 + 85.0 * math.exp(-t / 0.18)
        phase = (phase + TAU * f / SR) % TAU
        f2 = 24.0 + 28.0 * math.exp(-t / 0.32)
        phase_sub = (phase_sub + TAU * f2 / SR) % TAU
        env = min(1.0, t / 0.003) * math.exp(-t / 0.30)
        body = (0.62 * math.sin(phase) + 0.22 * math.sin(phase_sub)) * env
        # Descending warp tail gives the bomb its own character.
        warp_env = max(0.0, t - 0.18) * math.exp(-max(0.0, t - 0.18) / 0.42)
        warp_f = 260.0 * math.exp(-max(0.0, t - 0.18) / 0.30) + 42.0
        warp = 0.10 * math.sin(TAU * warp_f * t) * warp_env
        out[blast + i] += 0.85 * blast_noise[i] + 0.34 * rumble[i] + body + warp

    out = highpass(out, 34.0)
    out = [soft_clip(v, 1.35) for v in out]
    out = lowpass(out, 7000.0, 0.70)
    return out


def make_game_over() -> list[float]:
    """Gentle descending A-minor motif; sad but not scary."""
    n = int(1.850 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, 0.42), (2.0, 0.22, 0.26),
                (3.0, 0.09, 0.18), (4.0, 0.035, 0.13)]
    motif = [
        (0.045, 440.00, 0.70),
        (0.405, 349.23, 0.70),
        (0.765, 293.66, 0.78),
        (1.125, 220.00, 1.00),
    ]
    for start_s, freq, gain in motif:
        start = int(start_s * SR)
        length = n - start
        note = bell_note(freq, length, SR, partials, attack=0.020,
                         pitch_drop=0.0015)
        for j, v in enumerate(note):
            out[start + j] += 0.24 * gain * v
    # Warm sustained A-minor pad under the final note.
    start = int(1.125 * SR)
    length = n - start
    for freq, gain in ((110.0, 0.12), (164.81, 0.075), (261.63, 0.060), (329.63, 0.045)):
        phase = 0.0
        for j in range(length):
            t = j / SR
            phase = (phase + TAU * freq / SR) % TAU
            env = min(1.0, t / 0.16) * math.exp(-t / 0.55)
            out[start + j] += gain * math.sin(phase) * env
    # Soft echo gives a little space without becoming washy.
    src = out[:]
    for delay_s, gain in ((0.190, 0.18), (0.380, 0.055)):
        d = int(delay_s * SR)
        for i in range(d, n):
            out[i] += gain * src[i - d]
    out = highpass(out, 65.0)
    out = lowpass(out, 3600.0, 0.70)
    return out


def make_start() -> list[float]:
    """Engine ignition into a bright, short A-major power chord."""
    n = int(0.720 * SR)
    rng = random.Random(0x57A2)
    out = [0.0] * n

    # Ignition noise rises in level and brightness.
    ign_n = int(0.300 * SR)
    noise = white_noise(ign_n, rng)
    ign = sweep_lowpass(noise, SR, 180.0, 2600.0, curve=0.9)
    for i in range(ign_n):
        u = i / max(1, ign_n - 1)
        env = (u ** 1.5) * (1.0 - math.exp(-(i / SR) / 0.02))
        out[i] += 0.32 * ign[i] * env
    engine = sine_sweep(ign_n, 48.0, 205.0, SR, curve=1.8)
    for i in range(ign_n):
        u = i / max(1, ign_n - 1)
        out[i] += 0.24 * engine[i] * (u ** 1.2)

    # Chord enters as the engine catches.
    chord_start = int(0.265 * SR)
    chord_n = n - chord_start
    chord_notes = [(110.0, 0.36), (164.81, 0.26), (220.0, 0.30),
                   (277.18, 0.18), (329.63, 0.15)]
    for freq, amp in chord_notes:
        phase = 0.0
        phase2 = 0.0
        for j in range(chord_n):
            t = j / SR
            phase = (phase + TAU * freq / SR) % TAU
            phase2 = (phase2 + TAU * freq * 1.004 / SR) % TAU
            attack = min(1.0, t / 0.006)
            body = 0.45 + 0.55 * math.exp(-t / 0.12)
            release = min(1.0, (chord_n / SR - t) / 0.16)
            env = attack * body * max(0.0, release)
            wave = math.sin(phase) + 0.36 * math.sin(2.0 * phase) \
                + 0.16 * math.sin(3.0 * phase) + 0.35 * math.sin(phase2)
            out[chord_start + j] += amp * wave * env
    # Tiny ignition sparkle.
    sparkle = bell_note(1760.0, int(0.16 * SR), SR,
                        [(1.0, 1.0, 0.045), (2.01, 0.3, 0.025)], attack=0.001)
    spark_start = chord_start
    for j, v in enumerate(sparkle):
        if spark_start + j < n:
            out[spark_start + j] += 0.06 * v
    out = highpass(out, 50.0)
    out = lowpass(out, 7000.0, 0.72)
    out = [soft_clip(v, 1.12) for v in out]
    return out


def make_wave() -> list[float]:
    """Two-note alert chime: E5 then B5, with a soft tail."""
    n = int(0.620 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.0, 0.26), (2.0, 0.30, 0.16),
                (3.0, 0.12, 0.11), (4.02, 0.05, 0.08)]
    for start_s, freq, gain in ((0.020, 659.25, 0.90), (0.265, 987.77, 1.0)):
        start = int(start_s * SR)
        length = n - start
        note = bell_note(freq, length, SR, partials, attack=0.004,
                         pitch_drop=0.0012)
        for j, v in enumerate(note):
            out[start + j] += 0.28 * gain * v
    # Quiet low support under the second note.
    start = int(0.265 * SR)
    phase = 0.0
    for j in range(n - start):
        t = j / SR
        phase = (phase + TAU * 329.63 / SR) % TAU
        out[start + j] += 0.055 * math.sin(phase) \
            * min(1.0, t / 0.03) * math.exp(-t / 0.25)
    src = out[:]
    d = int(0.145 * SR)
    for i in range(d, n):
        out[i] += 0.11 * src[i - d]
    out = highpass(out, 220.0)
    out = lowpass(out, 8000.0, 0.70)
    return out


def make_boss() -> list[float]:
    """Low pulsing two-note alarm.  Tense, dark and intentionally quiet."""
    n = int(1.200 * SR)
    rng = random.Random(0xB055)
    out = [0.0] * n
    events = [
        (0.000, 110.00, 0.95),
        (0.300, 130.81, 0.90),
        (0.600, 110.00, 0.95),
        (0.900, 130.81, 0.90),
    ]
    for start_s, freq, gain in events:
        start = int(start_s * SR)
        length = min(n - start, int(0.290 * SR))
        phase = 0.0
        phase_b = 0.0
        for j in range(length):
            t = j / SR
            phase = (phase + TAU * freq / SR) % TAU
            phase_b = (phase_b + TAU * freq * 1.006 / SR) % TAU
            attack = min(1.0, t / 0.018)
            env = attack * math.exp(-t / 0.140)
            wave = (math.sin(phase) + 0.30 * math.sin(2.0 * phase)
                    + 0.12 * math.sin(3.0 * phase)
                    + 0.45 * math.sin(phase_b))
            out[start + j] += gain * wave * env
    # Slow pulse and low rumble.
    for i in range(n):
        t = i / SR
        pulse = 0.72 + 0.28 * (0.5 + 0.5 * math.sin(TAU * 3.1 * t - math.pi / 2.0))
        out[i] *= pulse
    rumble = lowpass(white_noise(n, rng), 180.0, 0.62)
    for i in range(n):
        t = i / SR
        out[i] += 0.05 * rumble[i] * min(1.0, t / 0.08) * math.exp(-t / 0.65)
    out = highpass(out, 38.0)
    out = lowpass(out, 1300.0, 0.68)
    out = [soft_clip(v, 1.05) for v in out]
    return out


# ---------------------------------------------------------------------------
# Music helpers
# ---------------------------------------------------------------------------

def wrap_add(dst: array.array, start: int, src: list[float], gain: float = 1.0) -> None:
    """Add a finite event into a circular buffer.

    Wrapping every event makes the resulting buffer mathematically periodic,
    including release tails that cross the loop point.
    """
    n = len(dst)
    m = len(src)
    pos = start % n
    i = 0
    while i < m:
        take = min(m - i, n - pos)
        if gain == 1.0:
            for j in range(take):
                dst[pos + j] += src[i + j]
        else:
            for j in range(take):
                dst[pos + j] += gain * src[i + j]
        i += take
        pos = (pos + take) % n


def shift_wrap(src: list[float] | array.array, delay: int) -> list[float]:
    n = len(src)
    d = delay % n
    return [src[(i - d) % n] for i in range(n)]


def add_echo_taps(buf: array.array, taps: list[tuple[float, float]]) -> None:
    """Add wrapped delay taps (delay_seconds, gain) without feedback."""
    src = list(buf)
    n = len(buf)
    for delay_s, gain in taps:
        d = int(round(delay_s * MUSIC_SR)) % n
        for i in range(n):
            buf[i] += gain * src[(i - d) % n]


def scale_to_rms(buf: array.array, target_db: float) -> None:
    total = 0.0
    for v in buf:
        total += v * v
    rms = math.sqrt(total / max(1, len(buf)))
    if rms <= 1.0e-12:
        return
    gain = db_to_amp(target_db) / rms
    for i in range(len(buf)):
        buf[i] *= gain


def music_pad(freq: float, n: int) -> list[float]:
    out = [0.0] * n
    pa = 0.0
    pb = 0.0
    fa = freq * 1.0035
    fb = freq * 0.9965
    bar_seconds = MUSIC_BAR / MUSIC_SR
    for i in range(n):
        t = i / MUSIC_SR
        pa = (pa + TAU * fa / MUSIC_SR) % TAU
        pb = (pb + TAU * fb / MUSIC_SR) % TAU
        wave = (math.sin(pa) + 0.20 * math.sin(2.0 * pa) + 0.085 * math.sin(3.0 * pa)
                + 0.86 * math.sin(pb) + 0.17 * math.sin(2.0 * pb)
                + 0.070 * math.sin(3.0 * pb))
        attack = min(1.0, t / 0.43)
        release = 1.0 if t < bar_seconds else math.exp(-(t - bar_seconds) / 0.36)
        trem = 1.0 + 0.07 * math.sin(TAU * 0.14 * t + 0.003 * freq)
        out[i] = wave * attack * release * trem * 0.018
    return out


def music_bass(freq: float, n: int, velocity: float) -> list[float]:
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        f = freq * (1.0 + 0.0025 * math.exp(-t / 0.010))
        phase = (phase + TAU * f / MUSIC_SR) % TAU
        wave = (math.sin(phase) + 0.42 * math.sin(2.0 * phase)
                + 0.19 * math.sin(3.0 * phase) + 0.08 * math.sin(4.0 * phase)
                + 0.035 * math.sin(5.0 * phase))
        attack = min(1.0, t / 0.005)
        env = attack * (0.28 + 0.72 * math.exp(-t / 0.150))
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / 0.035))
        out[i] = wave * env * release * velocity
    out = lowpass(out, 780.0, 0.72, MUSIC_SR)
    out = [soft_clip(v, 1.05) for v in out]
    return out


def music_arp(freq: float, n: int, velocity: float) -> list[float]:
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        drift = 1.0 + 0.0015 * math.exp(-t / 0.010)
        phase = (phase + TAU * freq * drift / MUSIC_SR) % TAU
        wave = (math.sin(phase) + 0.18 * math.sin(2.0 * phase)
                + 0.12 * math.sin(3.0 * phase) + 0.045 * math.sin(4.0 * phase))
        env = min(1.0, t / 0.0025) * math.exp(-t / 0.155)
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / 0.020))
        out[i] = wave * env * release * velocity
    out = lowpass(out, 5200.0, 0.70, MUSIC_SR)
    return out


def music_kick(rng: random.Random) -> list[float]:
    n = int(0.55 * MUSIC_SR)
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        f = 45.0 + 87.0 * math.exp(-t / 0.050)
        phase = (phase + TAU * f / MUSIC_SR) % TAU
        body = math.sin(phase)
        env = (1.0 - math.exp(-t / 0.0015)) * math.exp(-t / 0.165)
        click = rng.uniform(-1.0, 1.0) * math.exp(-t / 0.006) * 0.10
        out[i] = body * env + click
    out = lowpass(out, 2400.0, 0.70, MUSIC_SR)
    return out


def music_snare(rng: random.Random) -> list[float]:
    n = int(0.34 * MUSIC_SR)
    raw = white_noise(n, rng)
    noise = highpass(raw, 520.0, 0.7, MUSIC_SR)
    noise = lowpass(noise, 6800.0, 0.7, MUSIC_SR)
    out = [0.0] * n
    for i in range(n):
        t = i / MUSIC_SR
        # Clap-style triple transient plus the snare body.
        clap = (math.exp(-t / 0.011)
                + 0.72 * math.exp(-max(0.0, t - 0.010) / 0.010)
                + 0.42 * math.exp(-max(0.0, t - 0.021) / 0.012))
        body_env = math.exp(-t / 0.095)
        body = 0.30 * math.sin(TAU * 178.0 * t) * math.exp(-t / 0.055)
        out[i] = noise[i] * (0.50 * clap + 0.35 * body_env) + body
    out = [soft_clip(v, 1.15) for v in out]
    return out


def music_hat(rng: random.Random, open_hat: bool = False) -> list[float]:
    dur = 0.17 if open_hat else 0.055
    n = int(dur * MUSIC_SR)
    noise = white_noise(n, rng)
    noise = highpass(noise, 5800.0, 0.72, MUSIC_SR)
    noise = lowpass(noise, 10200.0, 0.65, MUSIC_SR)
    decay = 0.075 if open_hat else 0.018
    out = [v * math.exp(-(i / MUSIC_SR) / decay) for i, v in enumerate(noise)]
    return out


def music_crash(rng: random.Random) -> list[float]:
    n = int(1.6 * MUSIC_SR)
    raw = white_noise(n, rng)
    noise = highpass(raw, 2500.0, 0.65, MUSIC_SR)
    noise = lowpass(noise, 10200.0, 0.62, MUSIC_SR)
    out = [0.0] * n
    for i in range(n):
        t = i / MUSIC_SR
        env = (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.52)
        out[i] = noise[i] * env
    return out


# Bars: i - VI - III - VII, with a diatonic variation and a lift back home.
PROGRESSION = [
    (45, (57, 60, 64, 67)),   # Am7
    (41, (53, 57, 60, 64)),   # Fmaj7
    (48, (60, 64, 67, 71)),   # Cmaj7
    (43, (55, 59, 62, 64)),   # G6
    (45, (57, 60, 64, 67)),   # Am7
    (41, (53, 57, 60, 64)),   # Fmaj7
    (50, (62, 65, 69, 72)),   # Dm7
    (40, (52, 55, 59, 62)),   # Em7
    (45, (57, 60, 64, 67)),   # Am7
    (41, (53, 57, 60, 64)),   # Fmaj7
    (48, (60, 64, 67, 71)),   # Cmaj7
    (43, (55, 59, 62, 64)),   # G6
    (50, (62, 65, 69, 72)),   # Dm7
    (40, (52, 55, 59, 62)),   # Em7
    (41, (53, 57, 60, 64)),   # Fmaj7
    (43, (55, 59, 62, 64)),   # G6
    # 16 bars * 2.2222 s = 35.5556 s at 108 BPM
]

BASS_PATTERN = [0, 0, 12, 0, 7, 0, 12, 7]
ARP_PATTERNS = [
    [0, 1, 2, 3, 2, 1, 2, 3],
    [0, 2, 1, 3, 1, 2, 3, 2],
    [0, 1, 3, 2, 3, 1, 2, 3],
    [0, 2, 3, 1, 2, 3, 1, 2],
]


def _choose_loop_start(x: array.array) -> int:
    """Rotate the periodic loop so end -> start is maximally continuous.

    The buffer is already periodic, so any rotation is musically valid.  A
    tiny rotation (well under one beat) lets the loop boundary fall on a
    naturally smooth point instead of an arbitrary sample, which also keeps
    Vorbis frame-edge effects inaudible.  Prefer low-jump points that also
    start near zero amplitude.
    """
    limit = min(len(x), int(0.25 * MUSIC_SR))
    best_score = float("inf")
    best_offset = 0
    for off in range(limit):
        jump = abs(x[off] - x[off - 1])
        score = jump + 0.125 * abs(x[off])
        if score < best_score:
            best_score = score
            best_offset = off
    return best_offset



def render_music() -> tuple[array.array, dict[str, float]]:
    rng = random.Random(0x5EED_108)
    n = MUSIC_N
    drums = array.array("d", [0.0]) * n
    bass = array.array("d", [0.0]) * n
    pad = array.array("d", [0.0]) * n
    arp = array.array("d", [0.0]) * n
    crash_bus = array.array("d", [0.0]) * n
    kick_positions: list[int] = []

    pad_len = int((MUSIC_BAR / MUSIC_SR + 0.85) * MUSIC_SR)
    bass_len = int(0.34 * MUSIC_SR)
    arp_len = int(0.36 * MUSIC_SR)

    for bar, (root, chord_notes) in enumerate(PROGRESSION):
        bar_start = bar * MUSIC_BAR
        breakdown = bar in (8, 9)
        build = bar in (10, 11)

        # Airy pad chord, one swelling voice per chord tone.
        for note in chord_notes:
            wrap_add(pad, bar_start, music_pad(midi_hz(note), pad_len), 1.0)

        # Pulsing eighth-note bass.  The breakdown opens up to half notes.
        if breakdown:
            for e in (0, 4):
                start = bar_start + e * MUSIC_HALF_BEAT
                note = root + BASS_PATTERN[e]
                ev = music_bass(midi_hz(note), int(0.85 * MUSIC_SR), 0.80)
                wrap_add(bass, start, ev, 0.82)
        else:
            for e in range(8):
                start = bar_start + e * MUSIC_HALF_BEAT
                note = root + BASS_PATTERN[e]
                velocity = (0.95 if e in (0, 2, 6) else 0.72) * (0.90 if build else 1.0)
                if bar == 15 and e == 7:
                    velocity *= 0.6
                ev = music_bass(midi_hz(note), bass_len, velocity)
                wrap_add(bass, start, ev, 0.90)

        # Simple original arpeggio built only from the current chord tones.
        pattern = ARP_PATTERNS[bar % len(ARP_PATTERNS)]
        arp_notes = [m + 12 for m in chord_notes]
        for e in range(8):
            start = bar_start + e * MUSIC_HALF_BEAT
            note = arp_notes[pattern[e]]
            velocity = (1.0, 0.70, 0.86, 0.64, 0.92, 0.68, 0.82, 0.74)[e]
            if breakdown:
                velocity *= 0.72
            if e == 0:
                velocity *= 1.08
            ev = music_arp(midi_hz(note), arp_len, velocity)
            wrap_add(arp, start, ev, 0.42)

        # Drums: soft kick on 1 and 3, snare/clap on 2 and 4, eighth hats.
        kick_eighths = (0, 4) if not breakdown else (0,)
        for e in kick_eighths:
            start = bar_start + e * MUSIC_HALF_BEAT
            wrap_add(drums, start, music_kick(rng), 0.85 if e == 0 else 0.72)
            kick_positions.append(start)
        if bar in (4, 8, 12, 15):
            # A little pickup kick before the next downbeat.
            start = bar_start + 7 * MUSIC_HALF_BEAT
            wrap_add(drums, start, music_kick(rng), 0.46)
            kick_positions.append(start)
        if bar == 15:
            start = bar_start + 6 * MUSIC_HALF_BEAT
            wrap_add(drums, start, music_kick(rng), 0.38)
            kick_positions.append(start)

        snare_eighths = (6,) if breakdown else (2, 6)
        for e in snare_eighths:
            start = bar_start + e * MUSIC_HALF_BEAT
            wrap_add(drums, start, music_snare(rng), 0.72 if breakdown else 0.90)
        if bar in (4, 8, 12, 15):
            start = bar_start + 7 * MUSIC_HALF_BEAT
            wrap_add(drums, start, music_snare(rng), 0.52 + 0.10 * (bar // 4))
        if bar == 15:
            start = bar_start + 6 * MUSIC_HALF_BEAT
            wrap_add(drums, start, music_snare(rng), 0.78)

        for e in range(8):
            if breakdown and e % 2 == 1:
                continue
            start = bar_start + e * MUSIC_HALF_BEAT
            if e == 3 and not breakdown and bar % 2 == 1:
                ev = music_hat(rng, open_hat=True)
                gain = 0.34
            else:
                ev = music_hat(rng, open_hat=False)
                gain = 0.50 if e % 2 == 0 else 0.34
            wrap_add(drums, start, ev, gain)

        # Crashes mark the top of each 8-bar phrase.
        if bar == 0:
            wrap_add(crash_bus, bar_start, music_crash(rng), 0.55)
        elif bar == 8:
            wrap_add(crash_bus, bar_start, music_crash(rng), 0.42)
        elif bar == 12:
            wrap_add(crash_bus, bar_start, music_crash(rng), 0.30)

    # A little dotted-eighth space around the arpeggio.
    add_echo_taps(arp, [(0.4167, 0.16), (0.8333, 0.045)])
    # Short, dark ambience on the pad.
    add_echo_taps(pad, [(0.309, 0.13), (0.557, 0.055)])

    # Balance the buses by RMS, then apply a subtle kick sidechain.
    scale_to_rms(drums, -18.0)
    scale_to_rms(bass, -20.5)
    scale_to_rms(pad, -23.0)
    scale_to_rms(arp, -24.5)
    scale_to_rms(crash_bus, -26.0)

    duck = array.array("d", [1.0]) * n
    depth = 0.17
    duck_len = int(0.32 * MUSIC_SR)
    for pos in kick_positions:
        for j in range(duck_len):
            idx = (pos + j) % n
            g = 1.0 - depth * math.exp(-j / (0.105 * MUSIC_SR))
            if g < duck[idx]:
                duck[idx] = g

    mix = array.array("d", [0.0]) * n
    for i in range(n):
        d = duck[i]
        mix[i] = (drums[i] + crash_bus[i]
                  + (bass[i] + pad[i] + arp[i]) * d)

    # Master high/low shelves with periodic state, then gentle saturation.
    mix = periodic_biquad(mix, biquad_coeffs("highpass", 36.0, 0.70, MUSIC_SR))
    mix = periodic_biquad(mix, biquad_coeffs("lowpass", 9600.0, 0.62, MUSIC_SR))
    for i in range(n):
        mix[i] = soft_clip(mix[i] * 1.10, 1.15)

    peak = max(abs(v) for v in mix)
    gain = db_to_amp(-3.0) / peak
    for i in range(n):
        mix[i] *= gain

    loop_start = _choose_loop_start(mix)
    mix = mix[loop_start:] + mix[:loop_start]

    stats = {
        "peak_db": 20.0 * math.log10(max(abs(v) for v in mix)),
        "rms_db": 20.0 * math.log10(
            math.sqrt(sum(v * v for v in mix) / n)),
        "duration": n / MUSIC_SR,
        "samples": n,
        "bpm": MUSIC_BPM,
        "bars": MUSIC_BARS,
        "beat_samples": MUSIC_BEAT,
        "bar_samples": MUSIC_BAR,
        "loop_start": loop_start,
        "boundary_jump_lsb": abs(mix[0] - mix[-1]) * 32768.0,
    }
    return mix, stats


# ---------------------------------------------------------------------------
# Deterministic Ogg serial / CRC handling
# ---------------------------------------------------------------------------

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
    table = _OGG_CRC_TABLE
    for b in data:
        crc = ((crc << 8) & 0xFFFFFFFF) ^ table[((crc >> 24) & 0xFF) ^ b]
    return crc


def fix_ogg_serial(data: bytes, serial: int = FIXED_OGG_SERIAL) -> bytes:
    """Replace the random Ogg stream serial and recompute every page CRC.

    This makes ffmpeg/libvorbis output byte-for-byte reproducible.
    """
    out = bytearray(data)
    pos = 0
    pages = 0
    while pos < len(out):
        if out[pos:pos + 4] != b"OggS":
            raise ValueError(f"invalid Ogg page at byte {pos}")
        n_segments = out[pos + 26]
        header_len = 27 + n_segments
        page_len = header_len + sum(out[pos + 27:pos + 27 + n_segments])
        if page_len < header_len or pos + page_len > len(out):
            raise ValueError("truncated Ogg page")
        out[pos + 14:pos + 18] = struct.pack("<I", serial)
        out[pos + 22:pos + 26] = b"\x00\x00\x00\x00"
        crc = _ogg_crc(out[pos:pos + page_len])
        out[pos + 22:pos + 26] = struct.pack("<I", crc)
        pos += page_len
        pages += 1
    if pages == 0:
        raise ValueError("empty Ogg stream")
    return bytes(out)


def encode_music_ogg(samples: array.array) -> None:
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        raise RuntimeError("ffmpeg is required to encode star_music.ogg")

    pcm = array.array("h")
    for v in samples:
        pcm.append(int(round(clamp(v, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        pcm.byteswap()
    pcm_bytes = pcm.tobytes()

    target = RAW_DIR / "star_music.ogg"
    fd, tmp_name = tempfile.mkstemp(prefix=".star_music_", suffix=".ogg", dir=RAW_DIR)
    try:
        os.close(fd)
        Path(tmp_name).unlink(missing_ok=True)
        cmd = [
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "s16le", "-ar", str(MUSIC_SR), "-ac", "1", "-i", "pipe:0",
            "-c:a", "libvorbis", "-q:a", "10",
            "-ar", str(MUSIC_SR), "-ac", "1",
            "-map_metadata", "-1", "-fflags", "+bitexact",
            "-flags:a", "+bitexact", "-threads", "1",
            "-f", "ogg", tmp_name,
        ]
        proc = subprocess.run(cmd, input=pcm_bytes, capture_output=True)
        if proc.returncode != 0:
            raise RuntimeError("ffmpeg failed:\n" + proc.stderr.decode("utf-8", "replace"))
        raw = Path(tmp_name).read_bytes()
        fixed = fix_ogg_serial(raw, FIXED_OGG_SERIAL)
        target.write_bytes(fixed)
    finally:
        Path(tmp_name).unlink(missing_ok=True)


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def main() -> int:
    RAW_DIR.mkdir(parents=True, exist_ok=True)

    effects = [
        ("star_shot.wav", make_shot, -1.5, 0.008),
        ("star_enemy_shot.wav", make_enemy_shot, -3.0, 0.012),
        ("star_hit.wav", make_hit, -2.0, 0.006),
        ("star_explode.wav", make_explode, -2.4, 0.040),
        ("star_big_explode.wav", make_big_explode, -2.4, 0.090),
        ("star_pickup.wav", make_pickup, -2.0, 0.030),
        ("star_shield.wav", make_shield, -2.2, 0.025),
        ("star_bomb.wav", make_bomb, -2.5, 0.100),
        ("star_game_over.wav", make_game_over, -2.5, 0.110),
        ("star_start.wav", make_start, -2.0, 0.080),
        ("star_wave.wav", make_wave, -2.0, 0.060),
        ("star_boss.wav", make_boss, -3.0, 0.070),
    ]

    print("Synthesising Star Fighter audio")
    print(f"  effects: {SR} Hz, 16-bit, mono PCM WAV")
    for name, fn, peak_db, fade_s in effects:
        samples = fn()
        out_name, duration, peak = finish_effect(name, samples, peak_db, fade_s)
        print(f"  {out_name:24s} {duration:6.3f}s  peak {peak:6.2f} dBFS")

    print(f"  music: {MUSIC_BPM} BPM, {MUSIC_BARS} bars, "
          f"{MUSIC_N} samples @ {MUSIC_SR} Hz")
    music, stats = render_music()
    encode_music_ogg(music)
    print(f"  star_music.ogg          {stats['duration']:6.3f}s  "
          f"peak {stats['peak_db']:6.2f} dBFS  RMS {stats['rms_db']:6.2f} dBFS")
    print(f"  loop grid: {stats['beat_samples']} samples/beat, "
          f"{stats['bar_samples']} samples/bar, {stats['samples']} total")
    print(f"  loop start rotation: {stats['loop_start']} samples, "
          f"source boundary jump {stats['boundary_jump_lsb']:.0f} LSB")
    print("Done.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
