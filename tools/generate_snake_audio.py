#!/usr/bin/env python3
"""Deterministic original audio for the "Snake Garden" (贪吃蛇乐园) TV game.

All material in this soundtrack is original synthesis: every effect and every
music note is generated from scratch with the Python standard library.  No
samples, downloads, third-party instruments or external assets are used.

The script is self-contained and rerunnable.  It creates
``app/src/main/res/raw`` when missing and writes:

* thirteen sound effects as 24 kHz / 16-bit / mono PCM WAV files, and
* one seamless music loop, rendered at 22050 Hz as mono Vorbis OGG via ffmpeg.

The Ogg page serial is replaced with a fixed value and every page CRC is
recalculated, because ffmpeg otherwise picks a random stream serial that would
change the encoded file hash on every run.

Design intent: cute, sunny, playful and child-friendly.  Bright material is
soft-limited and low-passed so it never turns harsh or piercing, and the music
sits at a moderate level so it does not mask the effects.

Run from anywhere:

    python3 tools/generate_snake_audio.py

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
FIXED_OGG_SERIAL = 0x534E4B45  # "SNKE"

MUSIC_BPM = 104
MUSIC_BARS = 16
MUSIC_BEAT = int(round(MUSIC_SR * 60.0 / MUSIC_BPM))   # 12721 samples
MUSIC_BAR = MUSIC_BEAT * 4                             # 50884 samples
MUSIC_N = MUSIC_BAR * MUSIC_BARS                       # 814144 samples ~36.9 s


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


def apply_release(x: list[float], sr: int, seconds: float = 0.02) -> list[float]:
    """Return ``x`` with a short raised-cosine release at the tail.

    Music voices are added into a circular buffer; without a release ramp the
    hard cut at the end of a voice would add a click at a random sample.
    """
    fade_out(x, sr, seconds)
    return x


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


def lowpass(x: list[float], fc: float, q: float = 0.70710678,
            sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("lowpass", fc, q, sr))


def highpass(x: list[float], fc: float, q: float = 0.70710678,
             sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("highpass", fc, q, sr))


def bandpass(x: list[float], fc: float, q: float = 0.8,
             sr: int = SR) -> list[float]:
    return biquad(x, biquad_coeffs("bandpass", fc, q, sr))


def periodic_biquad(x: array.array, coeffs) -> array.array:
    """Filter two consecutive loops and keep the second pass.

    The input is mathematically periodic, so discarding the first pass leaves
    a filtered buffer whose state is stationary at the loop boundary.  This
    keeps the seamless loop continuous through the master filters.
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
        ints.append(int(round(clamp(v, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        ints.byteswap()
    with wave.open(str(path), "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(sr)
        wav.writeframes(ints.tobytes())


def remove_dc(values: list[float]) -> list[float]:
    """Subtract the mean so the buffer carries no DC bias.

    The gentle tanh limiter is an odd function, but on an asymmetric transient
    it can still leave a small constant offset.  Removing it before the fades
    keeps every effect centred without introducing an edge step.
    """
    mean = sum(values) / max(1, len(values))
    return [v - mean for v in values]


def probe_wav(path: Path) -> tuple[int, int, int, int, float]:
    """Read a written WAV back and return (rate, channels, width, frames, peak)."""
    with wave.open(str(path), "rb") as wav:
        rate = wav.getframerate()
        channels = wav.getnchannels()
        width = wav.getsampwidth()
        frames = wav.getnframes()
        raw = wav.readframes(frames)
    pcm = array.array("h")
    pcm.frombytes(raw)
    if sys.byteorder == "big":
        pcm.byteswap()
    peak = max((abs(v) for v in pcm), default=0) / 32767.0
    return rate, channels, width, frames, peak


def finish_effect(name: str, samples: list[float], target_db: float,
                  fade_seconds: float = 0.008) -> tuple[str, float, float]:
    samples = remove_dc(samples)
    fade_in(samples, SR, 0.0004)
    fade_out(samples, SR, fade_seconds)
    samples = normalise_peak(samples, target_db)
    duration = len(samples) / SR
    path = RAW_DIR / name
    write_wav(path, samples, SR)

    # Read the file back so the script itself proves the format it delivered.
    rate, channels, width, frames, peak = probe_wav(path)
    if (rate, channels, width) != (SR, 1, 2):
        raise RuntimeError(f"{name}: unexpected format "
                           f"{rate} Hz / {channels} ch / {width * 8} bit")
    if frames == 0 or peak <= 0.0:
        raise RuntimeError(f"{name}: silent file")
    peak_db = 20.0 * math.log10(peak)
    if not -3.2 <= peak_db <= -0.8:
        raise RuntimeError(f"{name}: peak {peak_db:.2f} dBFS outside spec")
    return name, duration, peak_db


# ---------------------------------------------------------------------------
# Sound effects -- snake-garden
# ---------------------------------------------------------------------------

def make_eat_carrot() -> list[float]:
    """Crunchy short carrot bite: dry vegetable crackle plus a soft snap."""
    n = int(0.190 * SR)
    rng = random.Random(0xCA22)
    out = [0.0] * n
    grains = (
        (0.000, 1.00, 0.030),
        (0.042, 0.72, 0.022),
        (0.076, 0.50, 0.017),
        (0.108, 0.30, 0.012),
    )
    for start_s, amp, decay in grains:
        start = int(start_s * SR)
        length = min(n - start, int(decay * 7.0 * SR))
        raw = white_noise(length, rng)
        crisp = bandpass(raw, 2100.0, 0.9)
        body = lowpass(raw, 620.0, 0.6)
        for j in range(length):
            t = j / SR
            env = (1.0 - math.exp(-t / 0.0010)) * math.exp(-t / decay)
            out[start + j] += amp * env * (1.5 * crisp[j] + 0.9 * body[j])
    # Soft low snap under the first bite.
    snap = min(n, int(0.055 * SR))
    for i in range(snap):
        t = i / SR
        f = 120.0 + 60.0 * math.exp(-t / 0.010)
        out[i] += 0.34 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / 0.0008)) * math.exp(-t / 0.018)
    out = highpass(out, 170.0, 0.7)
    out = lowpass(out, 7000.0, 0.72)
    return [soft_clip(v, 1.10) for v in out]


def make_eat_berry() -> list[float]:
    """Juicy fruity pop: wet burst, rising pitch blip and a squelchy tail."""
    n = int(0.220 * SR)
    rng = random.Random(0xBE22)
    out = [0.0] * n

    pop_n = min(n, int(0.060 * SR))
    raw = white_noise(pop_n, rng)
    pop = highpass(raw, 900.0, 0.7)
    pop = lowpass(pop, 5200.0, 0.7)
    for i in range(pop_n):
        t = i / SR
        out[i] += 0.55 * pop[i] * (1.0 - math.exp(-t / 0.0008)) \
            * math.exp(-t / 0.016)

    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 300.0 + 420.0 * (1.0 - math.exp(-t / 0.030))
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.075)
        wave = math.sin(phase) + 0.28 * math.sin(2.0 * phase) \
            + 0.10 * math.sin(3.0 * phase)
        out[i] += 0.60 * env * wave

    sq_n = min(n, int(0.150 * SR))
    sq_raw = white_noise(sq_n, rng)
    sq = bandpass(sq_raw, 1500.0, 1.4)
    for i in range(sq_n):
        t = i / SR
        trem = 0.60 + 0.40 * math.sin(TAU * 38.0 * t)
        env = (1.0 - math.exp(-t / 0.004)) * math.exp(-t / 0.055)
        out[i] += 0.30 * sq[i] * trem * env

    out = highpass(out, 160.0, 0.7)
    out = lowpass(out, 7400.0, 0.72)
    return [soft_clip(v, 1.08) for v in out]


def make_eat_cake() -> list[float]:
    """Sparkly sweet bite: fluffy chomp and a rising C-major chime."""
    n = int(0.380 * SR)
    rng = random.Random(0xCA4E)
    out = [0.0] * n

    bite_n = min(n, int(0.090 * SR))
    bite = lowpass(white_noise(bite_n, rng), 1800.0, 0.6)
    for i in range(bite_n):
        t = i / SR
        out[i] += 0.30 * bite[i] * (1.0 - math.exp(-t / 0.004)) \
            * math.exp(-t / 0.035)

    partials = [(1.0, 1.00, 0.20), (2.0, 0.30, 0.13),
                (3.0, 0.14, 0.09), (4.02, 0.06, 0.06)]
    for start_s, note, gain in ((0.010, 84, 0.80), (0.085, 88, 0.85),
                                (0.160, 91, 1.00)):
        start = int(start_s * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=0.002, pitch_drop=0.0015)
        for j, v in enumerate(voice):
            out[start + j] += 0.32 * gain * v

    shimmer = highpass(white_noise(n, rng), 7000.0, 0.7)
    for i in range(n):
        t = i / SR
        out[i] += 0.05 * shimmer[i] * (1.0 - math.exp(-t / 0.01)) \
            * math.exp(-t / 0.16)

    out = highpass(out, 200.0, 0.7)
    out = lowpass(out, 9200.0, 0.70)
    return [soft_clip(v, 1.05) for v in out]


def make_eat_rabbit() -> list[float]:
    """Playful springy boing: wobbly rising glide with bouncy tremolo."""
    n = int(0.380 * SR)
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 190.0 + 540.0 * math.exp(-t / 0.075)
        f *= 1.0 + 0.06 * math.sin(TAU * 13.0 * t) * math.exp(-t / 0.22) \
            * min(1.0, t / 0.02)
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.0025)) * math.exp(-t / 0.16)
        bouncy = 0.75 + 0.25 * math.cos(TAU * 6.0 * t)
        wave = math.sin(phase) + 0.34 * math.sin(2.0 * phase) \
            + 0.10 * math.sin(3.0 * phase)
        out[i] = 0.62 * env * bouncy * wave
    # Tiny landing "hop" thump at the end of the first bounce.
    hop = int(0.155 * SR)
    for i in range(hop, min(n, hop + int(0.045 * SR))):
        t = (i - hop) / SR
        out[i] += 0.18 * math.sin(TAU * 150.0 * t) \
            * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.020)
    out = highpass(out, 120.0, 0.7)
    out = lowpass(out, 6500.0, 0.72)
    return [soft_clip(v, 1.08) for v in out]


def make_eat_butterfly() -> list[float]:
    """Airy rising glitter: soft rising wind plus twinkling bell pings."""
    n = int(0.440 * SR)
    rng = random.Random(0xB077)
    out = [0.0] * n

    air = sweep_lowpass(white_noise(n, rng), SR, 1100.0, 5200.0, curve=0.8)
    for i in range(n):
        u = i / max(1, n - 1)
        env = (u ** 1.4) * (1.0 - math.exp(-(i / SR) / 0.010)) \
            * (1.0 - 0.75 * u)
        out[i] += 0.20 * air[i] * env

    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 700.0 + 1100.0 * (1.0 - math.exp(-t / 0.30))
        phase = (phase + TAU * f / SR) % TAU
        env = min(1.0, t / 0.050) * min(1.0, (n / SR - t) / 0.12)
        wave = math.sin(phase) + 0.22 * math.sin(2.0 * phase) \
            + 0.07 * math.sin(3.0 * phase)
        out[i] += 0.16 * env * wave

    glitter = [(1.0, 1.0, 0.10), (2.76, 0.25, 0.06)]
    for k, note in enumerate((84, 88, 91, 96)):
        start = int((0.060 + 0.075 * k) * SR)
        voice = bell_note(midi_hz(note), n - start, SR, glitter, attack=0.001)
        for j, v in enumerate(voice):
            out[start + j] += 0.10 * v

    out = highpass(out, 220.0, 0.7)
    out = lowpass(out, 9800.0, 0.70)
    return [soft_clip(v, 1.05) for v in out]


def make_speed() -> list[float]:
    """Cheerful rising "speed up!" zip: fast upward glissando plus one ping.

    Kept distinct from the other happy cues: this is a continuous upward
    glissando with a single short sparkle at the top, not the separated
    "ding-ding" of ``snake_correct`` or the long arpeggio of ``snake_revive``.
    """
    n = int(0.380 * SR)
    rng = random.Random(0x5EED)
    out = [0.0] * n

    # Fast rising glissando, the main "zip" of the sound.
    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 420.0 * math.exp(math.log(4.2) * min(1.0, t / 0.300))
        phase = (phase + TAU * f / SR) % TAU
        attack = min(1.0, t / 0.004)
        env = attack * min(1.0, max(0.0, (0.360 - t) / 0.080))
        wave = math.sin(phase) + 0.26 * math.sin(2.0 * phase) \
            + 0.10 * math.sin(3.0 * phase)
        out[i] += 0.48 * env * wave

    # Soft launch thump under the first instant.
    launch = min(n, int(0.060 * SR))
    for i in range(launch):
        t = i / SR
        f = 130.0 + 60.0 * math.exp(-t / 0.010)
        out[i] += 0.20 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / 0.001)) * math.exp(-t / 0.020)

    # Airy rising whoosh underneath, very quiet.
    air = sweep_lowpass(white_noise(n, rng), SR, 1200.0, 6000.0, curve=0.9)
    for i in range(n):
        u = i / max(1, n - 1)
        out[i] += 0.10 * air[i] * (u ** 1.2) \
            * (1.0 - min(1.0, max(0.0, (u - 0.85) / 0.15)))

    # One short, bright ping at the top of the glide (G6).
    ping_start = int(0.255 * SR)
    ping = bell_note(midi_hz(91), n - ping_start, SR,
                     [(1.0, 1.0, 0.150), (2.0, 0.28, 0.090),
                      (3.0, 0.10, 0.055)], attack=0.0015)
    for j, v in enumerate(ping):
        out[ping_start + j] += 0.26 * v

    out = highpass(out, 220.0, 0.7)
    out = lowpass(out, 9500.0, 0.70)
    return [soft_clip(v, 1.06) for v in out]


def make_die() -> list[float]:
    """Comedic sad descending slide whistle with a breathy "aww" body."""
    n = int(0.880 * SR)
    rng = random.Random(0xD1E0)
    out = [0.0] * n

    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 880.0 * math.exp(-t / 0.55) + 150.0
        f *= 1.0 + 0.025 * math.sin(TAU * 6.5 * t) * min(1.0, t / 0.06)
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.012)) * min(1.0, (n / SR - t) / 0.18)
        wave = math.sin(phase) + 0.22 * math.sin(2.0 * phase) \
            + 0.08 * math.sin(3.0 * phase)
        out[i] = 0.55 * env * wave

    raw = white_noise(n, rng)
    aww_a = bandpass(raw, 800.0, 1.3)
    aww_b = bandpass(raw, 1150.0, 1.6)
    for i in range(n):
        t = i / SR
        env = (1.0 - math.exp(-t / 0.030)) * min(1.0, (n / SR - t) / 0.20)
        out[i] += 0.18 * env * (aww_a[i] + 0.60 * aww_b[i])

    # Gentle final "plop" as the snake slides away.
    plop = int(0.700 * SR)
    for i in range(plop, min(n, plop + int(0.120 * SR))):
        t = (i - plop) / SR
        f = 120.0 + 70.0 * math.exp(-t / 0.020)
        out[i] += 0.22 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.055)

    out = highpass(out, 90.0, 0.7)
    out = lowpass(out, 5200.0, 0.72)
    return [soft_clip(v, 1.05) for v in out]


def make_revive() -> list[float]:
    """Happy rising sparkle arpeggio in C major with a shimmering tail."""
    n = int(0.850 * SR)
    rng = random.Random(0x2E71)
    out = [0.0] * n

    partials = [(1.0, 1.00, 0.30), (2.0, 0.28, 0.18),
                (3.0, 0.12, 0.12), (4.01, 0.05, 0.08)]
    for k, note in enumerate((72, 76, 79, 84, 88)):
        start = int((0.020 + 0.100 * k) * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=0.004, pitch_drop=0.001)
        for j, v in enumerate(voice):
            out[start + j] += 0.26 * v

    shimmer = highpass(white_noise(n, rng), 6000.0, 0.7)
    for i in range(n):
        u = i / max(1, n - 1)
        out[i] += 0.06 * shimmer[i] * (u ** 0.8) \
            * (1.0 - min(1.0, max(0.0, (u - 0.85) / 0.15)))

    out = highpass(out, 200.0, 0.7)
    out = lowpass(out, 9800.0, 0.70)
    return [soft_clip(v, 1.06) for v in out]


def make_correct() -> list[float]:
    """Bright two-note "ding-ding!" success with a rounded bell strike."""
    n = int(0.680 * SR)
    out = [0.0] * n
    partials = [(1.0, 1.00, 0.26), (2.0, 0.34, 0.17), (3.0, 0.16, 0.11),
                (4.02, 0.07, 0.08), (5.40, 0.03, 0.05)]
    for start_s, note, gain in ((0.010, 84, 0.95), (0.165, 91, 1.00)):
        start = int(start_s * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=0.0015, pitch_drop=0.0012)
        for j, v in enumerate(voice):
            out[start + j] += 0.30 * gain * v
    # Small metallic strike edge, kept below the harsh range.
    strike = int(0.004 * SR)
    strike_noise = lowpass(highpass(white_noise(strike, random.Random(0xC0DE)),
                                    2500.0, 0.7), 6000.0, 0.7)
    for i in range(strike):
        t = i / SR
        out[i] += 0.12 * strike_noise[i] * math.exp(-t / 0.006)
    # Soft echo for sparkle.
    src = out[:]
    delay = int(0.120 * SR)
    for i in range(delay, n):
        out[i] += 0.10 * src[i - delay]
    out = highpass(out, 300.0, 0.7)
    out = lowpass(out, 9500.0, 0.70)
    return [soft_clip(v, 1.06) for v in out]


def make_wrong() -> list[float]:
    """Gentle low "uh-oh": two soft buzzy descending notes, never harsh."""
    n = int(0.580 * SR)
    out = [0.0] * n

    def buzz(start_s: float, dur_s: float, f0: float, f1: float,
             gain: float) -> None:
        start = int(start_s * SR)
        length = min(n - start, int(dur_s * SR))
        phase = 0.0
        for j in range(length):
            t = j / SR
            f = f0 + (f1 - f0) * (t / dur_s)
            f *= 1.0 + 0.012 * math.sin(TAU * 5.5 * t)
            phase = (phase + TAU * f / SR) % TAU
            env = min(1.0, t / 0.020) * min(1.0, max(0.0, (dur_s - t) / 0.060))
            wave = math.sin(phase) + 0.25 * math.sin(2.0 * phase) \
                + 0.10 * math.sin(3.0 * phase)
            out[start + j] += gain * env * wave

    buzz(0.005, 0.220, 196.0, 185.0, 0.42)
    buzz(0.245, 0.300, 164.8, 155.6, 0.46)

    out = highpass(out, 70.0, 0.7)
    out = lowpass(out, 1500.0, 0.70)
    return [soft_clip(v, 1.05) for v in out]


def make_predator() -> list[float]:
    """Cute short danger alert: two rising blips over a soft warning pulse."""
    n = int(0.460 * SR)
    rng = random.Random(0xD4E0)
    out = [0.0] * n

    partials = [(1.0, 1.00, 0.11), (2.0, 0.30, 0.07), (3.0, 0.10, 0.05)]
    for start_s, note, gain in ((0.015, 79, 0.80), (0.160, 84, 1.00)):
        start = int(start_s * SR)
        length = min(n - start, int(0.200 * SR))
        voice = bell_note(midi_hz(note), length, SR, partials, attack=0.002)
        for j, v in enumerate(voice):
            out[start + j] += 0.34 * gain * v

    for pulse_s in (0.020, 0.170):
        start = int(pulse_s * SR)
        length = min(n - start, int(0.100 * SR))
        for j in range(length):
            t = j / SR
            out[start + j] += 0.16 * math.sin(TAU * 110.0 * t) \
                * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.050)

    air = highpass(white_noise(n, rng), 3000.0, 0.7)
    for i in range(n):
        t = i / SR
        out[i] += 0.035 * air[i] * (1.0 - math.exp(-t / 0.02)) \
            * math.exp(-t / 0.12)

    out = highpass(out, 150.0, 0.7)
    out = lowpass(out, 8200.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_start() -> list[float]:
    """Cheerful little fanfare: rising arpeggio into a warm C-major chord."""
    n = int(1.150 * SR)
    rng = random.Random(0x57A9)
    out = [0.0] * n

    partials = [(1.0, 1.00, 0.30), (2.0, 0.30, 0.18),
                (3.0, 0.12, 0.12), (4.01, 0.05, 0.08)]
    for k, note in enumerate((72, 76, 79, 84)):
        start = int((0.030 + 0.105 * k) * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=0.003, pitch_drop=0.0015)
        for j, v in enumerate(voice):
            out[start + j] += 0.28 * v

    chord_start = int(0.520 * SR)
    chord_partials = [(1.0, 1.00, 0.50), (2.0, 0.26, 0.30),
                      (3.0, 0.10, 0.20)]
    for note, gain in ((60, 0.20), (64, 0.18), (67, 0.16),
                       (72, 0.15), (84, 0.10)):
        voice = bell_note(midi_hz(note), n - chord_start, SR,
                          chord_partials, attack=0.010, pitch_drop=0.001)
        for j, v in enumerate(voice):
            out[chord_start + j] += gain * v

    shimmer = highpass(white_noise(n, rng), 6500.0, 0.7)
    for i in range(n):
        t = i / SR
        out[i] += 0.045 * shimmer[i] * (1.0 - math.exp(-t / 0.03)) \
            * math.exp(-t / 0.30)
    out = highpass(out, 120.0, 0.7)
    out = lowpass(out, 9200.0, 0.70)
    return [soft_clip(v, 1.08) for v in out]


def make_game_over() -> list[float]:
    """Soft playful game-over jingle: bouncy 'ta-da-da-daa' over C major."""
    n = int(1.550 * SR)
    out = [0.0] * n

    partials = [(1.0, 1.00, 0.38), (2.0, 0.26, 0.22),
                (3.0, 0.10, 0.15), (4.01, 0.04, 0.10)]
    # Playful descending-then-resolving phrase.
    for start_s, note, gain, decay in (
            (0.020, 79, 0.90, 0.34),   # G5
            (0.200, 76, 0.82, 0.34),   # E5
            (0.380, 72, 0.78, 0.36),   # C5
            (0.620, 69, 0.74, 0.36),   # A4
            (0.800, 65, 0.72, 0.38),   # F4
            (0.980, 67, 0.78, 0.42),   # G4
            (1.170, 72, 1.00, 0.60)):  # C5, resolution
        start = int(start_s * SR)
        voice = bell_note(midi_hz(note), n - start, SR, partials,
                          attack=0.006, pitch_drop=0.0012)
        for j, v in enumerate(voice):
            out[start + j] += gain * 0.30 * v

    # Warm final chord under the resolution.
    chord_start = int(1.170 * SR)
    for note, gain in ((48, 0.22), (60, 0.12), (64, 0.10), (67, 0.09)):
        voice = bell_note(midi_hz(note), n - chord_start, SR,
                          [(1.0, 1.00, 0.70), (2.0, 0.20, 0.45)],
                          attack=0.020, pitch_drop=0.001)
        for j, v in enumerate(voice):
            out[chord_start + j] += gain * v

    # Soft bouncy "bomp" pulses so the jingle still feels playful.
    for pulse_s in (0.020, 0.620, 1.170):
        start = int(pulse_s * SR)
        length = min(n - start, int(0.130 * SR))
        for j in range(length):
            t = j / SR
            f = 90.0 + 50.0 * math.exp(-t / 0.020)
            out[start + j] += 0.18 * math.sin(TAU * f * t) \
                * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.060)

    out = highpass(out, 80.0, 0.7)
    out = lowpass(out, 7800.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


# ---------------------------------------------------------------------------
# Music helpers
# ---------------------------------------------------------------------------

def wrap_add(dst: array.array, start: int, src: list[float],
             gain: float = 1.0) -> None:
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


# --- instruments -----------------------------------------------------------

def music_marimba(freq: float, n: int, velocity: float) -> list[float]:
    """Warm wooden mallet: strong 4th partial, quick woody decay."""
    partials = [(1.0, 1.00, 0.55), (3.9, 0.24, 0.16), (9.2, 0.05, 0.055)]
    out = bell_note(freq, n, MUSIC_SR, partials, attack=0.0025)
    apply_release(out, MUSIC_SR, 0.030)
    out = lowpass(out, 6200.0, 0.70, MUSIC_SR)
    return [v * velocity for v in out]


def music_glock(freq: float, n: int, velocity: float) -> list[float]:
    """Bright music-box sparkle, gently rolled off so it never pierces."""
    partials = [(1.0, 1.00, 0.90), (2.76, 0.22, 0.35), (5.4, 0.06, 0.16)]
    out = bell_note(freq, n, MUSIC_SR, partials, attack=0.0015)
    apply_release(out, MUSIC_SR, 0.030)
    out = lowpass(out, 9000.0, 0.70, MUSIC_SR)
    return [v * velocity for v in out]


def music_pluck(freq: float, n: int, velocity: float) -> list[float]:
    """Ukulele-ish plucked string with a soft, rounded body."""
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        drift = 1.0 + 0.002 * math.exp(-t / 0.012)
        phase = (phase + TAU * freq * drift / MUSIC_SR) % TAU
        wave = (math.sin(phase) + 0.42 * math.sin(2.0 * phase)
                + 0.20 * math.sin(3.0 * phase) + 0.08 * math.sin(4.0 * phase))
        env = min(1.0, t / 0.0025) * math.exp(-t / 0.20)
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / 0.030))
        out[i] = wave * env * release * velocity
    return lowpass(out, 6400.0, 0.72, MUSIC_SR)


def music_bass(freq: float, n: int, velocity: float) -> list[float]:
    """Warm round bass with just enough harmonics to read on TV speakers."""
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        f = freq * (1.0 + 0.0025 * math.exp(-t / 0.010))
        phase = (phase + TAU * f / MUSIC_SR) % TAU
        wave = (math.sin(phase) + 0.35 * math.sin(2.0 * phase)
                + 0.12 * math.sin(3.0 * phase))
        env = min(1.0, t / 0.005) * (0.30 + 0.70 * math.exp(-t / 0.22))
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / 0.030))
        out[i] = wave * env * release * velocity
    out = lowpass(out, 900.0, 0.72, MUSIC_SR)
    return [soft_clip(v, 1.05) for v in out]


def music_pad(freq: float, n: int) -> list[float]:
    """Very quiet detuned triangle pad that glues the harmony together."""
    out = [0.0] * n
    pa = 0.0
    pb = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        pa = (pa + TAU * freq * 1.0035 / MUSIC_SR) % TAU
        pb = (pb + TAU * freq * 0.9965 / MUSIC_SR) % TAU
        wave = (math.sin(pa) + 0.18 * math.sin(2.0 * pa)
                + 0.06 * math.sin(3.0 * pa)
                + 0.80 * math.sin(pb) + 0.15 * math.sin(2.0 * pb))
        attack = min(1.0, t / 0.45)
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / 0.45))
        out[i] = wave * attack * release * 0.02
    return lowpass(out, 2300.0, 0.70, MUSIC_SR)


def music_kick(rng: random.Random) -> list[float]:
    """Soft felt kick: low sine thump, no click, no sub rumble."""
    n = int(0.35 * MUSIC_SR)
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        f = 52.0 + 78.0 * math.exp(-t / 0.045)
        phase = (phase + TAU * f / MUSIC_SR) % TAU
        env = (1.0 - math.exp(-t / 0.0015)) * math.exp(-t / 0.140)
        out[i] = math.sin(phase) * env
    return lowpass(out, 1800.0, 0.70, MUSIC_SR)


def music_clap(rng: random.Random) -> list[float]:
    """Soft hand clap with a triple transient, filtered for a cozy tone."""
    n = int(0.20 * MUSIC_SR)
    band = bandpass(white_noise(n, rng), 1500.0, 0.9, MUSIC_SR)
    out = [0.0] * n
    for i in range(n):
        t = i / MUSIC_SR
        clap = (math.exp(-t / 0.009)
                + 0.70 * math.exp(-max(0.0, t - 0.009) / 0.009)
                + 0.40 * math.exp(-max(0.0, t - 0.019) / 0.011))
        out[i] = band[i] * clap * 0.60
    return lowpass(out, 6000.0, 0.70, MUSIC_SR)


def music_shaker(rng: random.Random) -> list[float]:
    """Soft shaker instead of a hat, to keep the high end gentle."""
    n = int(0.060 * MUSIC_SR)
    band = highpass(white_noise(n, rng), 4800.0, 0.70, MUSIC_SR)
    band = lowpass(band, 9000.0, 0.60, MUSIC_SR)
    out = [0.0] * n
    for i in range(n):
        t = i / MUSIC_SR
        out[i] = band[i] * min(1.0, t / 0.0015) * math.exp(-t / 0.018)
    return out


# --- arrangement -----------------------------------------------------------

# Key of C major, I - V - vi - IV family with two bars per chord and a
# V -> I cadence at the loop point.  Chords are written as (bass root, tones).
PROGRESSION = [
    (48, (60, 64, 67, 72)),   # 1  C
    (48, (60, 64, 67, 72)),   # 2  C
    (43, (55, 59, 62, 67)),   # 3  G
    (43, (55, 59, 62, 67)),   # 4  G
    (45, (57, 60, 64, 69)),   # 5  Am
    (45, (57, 60, 64, 69)),   # 6  Am
    (41, (53, 57, 60, 65)),   # 7  F
    (41, (53, 57, 60, 65)),   # 8  F
    (48, (60, 64, 67, 72)),   # 9  C
    (48, (60, 64, 67, 72)),   # 10 C
    (43, (55, 59, 62, 67)),   # 11 G
    (43, (55, 59, 62, 67)),   # 12 G
    (41, (53, 57, 60, 65)),   # 13 F
    (41, (53, 57, 60, 65)),   # 14 F
    (43, (55, 59, 62, 67)),   # 15 G
    (43, (55, 59, 62, 67)),   # 16 G
]

# One simple, singable line.  Each bar has eight eighth-note slots; a note on
# slot k is played at k * half a beat.  None = rest.  The line is deliberately
# stepwise so children can hum it after one loop.
MELODY = [
    [76, None, 79, None, 84, None, 79, None],   # E5 G5 C6 G5
    [76, None, 72, None, 74, None, 76, None],   # E5 C5 D5 E5
    [74, None, 79, None, 83, None, 79, None],   # D5 G5 B5 G5
    [74, None, 71, None, 74, None, 79, None],   # D5 B4 D5 G5
    [81, None, 79, None, 76, None, 72, None],   # A5 G5 E5 C5
    [74, None, 76, None, 79, None, 81, None],   # D5 E5 G5 A5
    [77, None, 81, None, 84, None, 81, None],   # F5 A5 C6 A5
    [79, None, 77, None, 76, None, 74, None],   # G5 F5 E5 D5
    [72, None, 76, None, 79, None, 84, None],   # C5 E5 G5 C6
    [83, None, 79, None, 76, None, 72, None],   # B5 G5 E5 C5
    [74, None, 79, None, 83, None, 86, None],   # D5 G5 B5 D6
    [83, None, 79, None, 74, None, 71, None],   # B5 G5 D5 B4
    [77, None, 81, None, 84, None, 86, None],   # F5 A5 C6 D6
    [84, None, 81, None, 79, None, 77, None],   # C6 A5 G5 F5
    [79, None, 83, None, 86, None, 83, None],   # G5 B5 D6 B5
    [74, None, 71, None, 74, None, 79, None],   # D5 B4 D5 G5
]

STRUM_SLOTS = (0, 3, 4, 6)
STRUM_GAIN = {0: 1.00, 3: 0.62, 4: 0.82, 6: 0.70, 7: 0.55}


def eighth_pos(bar: int, slot: int) -> int:
    """Sample position of eighth-note ``slot`` in ``bar`` (wrapped by wrap_add)."""
    return bar * MUSIC_BAR + int(round(slot * MUSIC_BEAT / 2.0))


def render_music() -> tuple[array.array, dict[str, float]]:
    rng = random.Random(0x5A4E4B45)
    n = MUSIC_N
    melody = array.array("d", [0.0]) * n
    glock = array.array("d", [0.0]) * n
    uke = array.array("d", [0.0]) * n
    bass = array.array("d", [0.0]) * n
    pad = array.array("d", [0.0]) * n
    drums = array.array("d", [0.0]) * n
    kick_positions: list[int] = []

    pad_len = int(MUSIC_BAR / MUSIC_SR * MUSIC_SR) + int(0.50 * MUSIC_SR)
    melody_len = int(0.85 * MUSIC_SR)
    glock_len = int(0.90 * MUSIC_SR)
    uke_len = int(0.45 * MUSIC_SR)
    bass_len = int(0.55 * MUSIC_SR)

    for bar, (root, chord) in enumerate(PROGRESSION):
        bar_start = bar * MUSIC_BAR

        # Soft sustained pad for warmth.
        for note in chord[1:]:
            wrap_add(pad, bar_start, music_pad(midi_hz(note), pad_len), 0.55)

        # Marimba melody.
        bar_melody = MELODY[bar]
        for slot, note in enumerate(bar_melody):
            if note is None:
                continue
            velocity = 0.64 if slot == 0 else 0.50
            wrap_add(melody, eighth_pos(bar, slot),
                     music_marimba(midi_hz(note), melody_len, velocity))

        # Glockenspiel sparkle on the downbeat of every second bar.
        if bar % 2 == 0 and bar_melody[0] is not None:
            wrap_add(glock, bar_start,
                     music_glock(midi_hz(bar_melody[0] + 12), glock_len, 0.55),
                     0.55)

        # Ukulele strum pattern.
        slots = list(STRUM_SLOTS)
        if bar in (3, 7, 11, 15):
            slots.append(7)
        for slot in slots:
            strum = eighth_pos(bar, slot)
            gain = STRUM_GAIN[slot]
            for index, note in enumerate(chord):
                offset = int(index * 0.011 * MUSIC_SR)
                wrap_add(uke, strum + offset,
                         music_pluck(midi_hz(note), uke_len, gain * 0.95))

        # Round bass on beats 1 and 3.
        for slot in (0, 4):
            wrap_add(bass, eighth_pos(bar, slot),
                     music_bass(midi_hz(root), bass_len, 0.95))

        # Soft kick, clap and shaker groove.
        for slot in (0, 4):
            pos = eighth_pos(bar, slot)
            wrap_add(drums, pos, music_kick(rng), 0.85 if slot == 0 else 0.68)
            kick_positions.append(pos)
        if bar in (3, 7, 11, 15):
            pos = eighth_pos(bar, 7)
            wrap_add(drums, pos, music_kick(rng), 0.42)
            kick_positions.append(pos)
        for slot in (2, 6):
            wrap_add(drums, eighth_pos(bar, slot), music_clap(rng), 0.68)
        for slot in range(8):
            wrap_add(drums, eighth_pos(bar, slot), music_shaker(rng),
                     0.52 if slot % 2 == 0 else 0.34)

    # A little space around the melody and glockenspiel.
    add_echo_taps(melody, [(0.288, 0.10), (0.577, 0.03)])
    add_echo_taps(glock, [(0.216, 0.11)])

    # Balance the instrument buses by RMS.
    scale_to_rms(drums, -19.5)
    scale_to_rms(bass, -21.0)
    scale_to_rms(pad, -28.0)
    scale_to_rms(uke, -24.5)
    scale_to_rms(melody, -19.5)
    scale_to_rms(glock, -27.5)

    # Gentle kick sidechain so the low end stays bouncy, not muddy.
    duck = array.array("d", [1.0]) * n
    depth = 0.16
    duck_len = int(0.26 * MUSIC_SR)
    for pos in kick_positions:
        for j in range(duck_len):
            idx = (pos + j) % n
            g = 1.0 - depth * math.exp(-j / (0.10 * MUSIC_SR))
            if g < duck[idx]:
                duck[idx] = g

    mix = array.array("d", [0.0]) * n
    for i in range(n):
        mix[i] = drums[i] + (bass[i] + pad[i] + uke[i] + melody[i]
                             + glock[i]) * duck[i]

    # Master filters with stationary (periodic) state, then gentle saturation.
    mix = periodic_biquad(mix, biquad_coeffs("highpass", 35.0, 0.70, MUSIC_SR))
    mix = periodic_biquad(mix, biquad_coeffs("lowpass", 9200.0, 0.62, MUSIC_SR))
    for i in range(n):
        mix[i] = soft_clip(mix[i] * 1.08, 1.12)

    # Remove the (constant) DC left by the odd limiter.  Subtracting a
    # constant keeps the buffer exactly periodic, so the loop stays seamless.
    mean = sum(mix) / n
    for i in range(n):
        mix[i] -= mean

    peak = max(abs(v) for v in mix)
    gain = db_to_amp(-3.0) / peak
    for i in range(n):
        mix[i] *= gain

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
        # A mathematically periodic loop should have only a one-sample slope
        # here; report it so a rerun can be checked for seam problems.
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

    This makes ffmpeg/libvorbis output byte-for-byte reproducible, so rerunning
    the generator produces identical files.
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
        raise RuntimeError("ffmpeg with libvorbis is required")

    pcm = array.array("h")
    for v in samples:
        pcm.append(int(round(clamp(v, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        pcm.byteswap()

    target = RAW_DIR / "snake_music.ogg"
    fd, tmp_name = tempfile.mkstemp(prefix=".snake_music_", suffix=".ogg",
                                    dir=RAW_DIR)
    try:
        os.close(fd)
        Path(tmp_name).unlink(missing_ok=True)
        cmd = [
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "s16le", "-ar", str(MUSIC_SR), "-ac", "1", "-i", "pipe:0",
            "-c:a", "libvorbis", "-q:a", "8",
            "-ar", str(MUSIC_SR), "-ac", "1",
            "-map_metadata", "-1", "-fflags", "+bitexact",
            "-flags:a", "+bitexact", "-threads", "1",
            "-f", "ogg", tmp_name,
        ]
        proc = subprocess.run(cmd, input=pcm.tobytes(), capture_output=True)
        if proc.returncode != 0:
            raise RuntimeError("ffmpeg failed:\n"
                               + proc.stderr.decode("utf-8", "replace"))
        raw = Path(tmp_name).read_bytes()
        target.write_bytes(fix_ogg_serial(raw, FIXED_OGG_SERIAL))

        # Confirm the finished, serial-fixed file still decodes cleanly.
        check = subprocess.run(
            [ffmpeg, "-hide_banner", "-v", "error", "-i", str(target),
             "-f", "null", "-"], capture_output=True)
        if check.returncode != 0:
            raise RuntimeError("encoded OGG failed to decode:\n"
                               + check.stderr.decode("utf-8", "replace"))
    finally:
        Path(tmp_name).unlink(missing_ok=True)


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def main() -> int:
    RAW_DIR.mkdir(parents=True, exist_ok=True)

    effects = [
        ("snake_eat_carrot.wav", make_eat_carrot, -2.4, 0.020),
        ("snake_eat_berry.wav", make_eat_berry, -2.2, 0.020),
        ("snake_eat_cake.wav", make_eat_cake, -2.0, 0.050),
        ("snake_eat_rabbit.wav", make_eat_rabbit, -2.2, 0.050),
        ("snake_eat_butterfly.wav", make_eat_butterfly, -2.2, 0.060),
        ("snake_speed.wav", make_speed, -2.0, 0.050),
        ("snake_die.wav", make_die, -2.4, 0.100),
        ("snake_revive.wav", make_revive, -2.0, 0.100),
        ("snake_correct.wav", make_correct, -2.0, 0.080),
        ("snake_wrong.wav", make_wrong, -3.0, 0.080),
        ("snake_predator.wav", make_predator, -2.2, 0.060),
        ("snake_start.wav", make_start, -2.0, 0.120),
        ("snake_game_over.wav", make_game_over, -2.4, 0.150),
    ]

    print("Synthesising Snake Garden audio (all original synthesis)")
    print(f"  effects: {SR} Hz, 16-bit, mono PCM WAV")
    for name, fn, peak_db, fade_s in effects:
        samples = fn()
        out_name, duration, peak = finish_effect(name, samples, peak_db, fade_s)
        print(f"  {out_name:24s} {duration:6.3f}s  {SR} Hz  mono  "
              f"16-bit  peak {peak:6.2f} dBFS")

    print(f"  music: {MUSIC_BPM} BPM, {MUSIC_BARS} bars, "
          f"{MUSIC_N} samples @ {MUSIC_SR} Hz")
    music, stats = render_music()
    encode_music_ogg(music)
    print(f"  snake_music.ogg          {stats['duration']:6.3f}s  "
          f"{MUSIC_SR} Hz  mono  Vorbis  peak {stats['peak_db']:6.2f} dBFS  "
          f"RMS {stats['rms_db']:6.2f} dBFS")
    print(f"  loop grid: {stats['beat_samples']} samples/beat, "
          f"{stats['bar_samples']} samples/bar, {stats['samples']} total")
    print(f"  loop boundary jump: {stats['boundary_jump_lsb']:.1f} LSB "
          f"(periodic wrap, no fade)")
    print("Done.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
