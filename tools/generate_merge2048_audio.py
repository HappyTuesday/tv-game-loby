#!/usr/bin/env python3
"""Deterministic original audio for the "2048 Planet" (2048 星球) TV game.

All material in this soundtrack is original synthesis: every effect and every
music note is generated from scratch with the Python standard library.  No
samples, downloads, third-party instruments or external assets are used.

The script is self-contained and rerunnable.  It creates
``app/src/main/res/raw`` when missing and writes:

* fourteen sound effects as 24 kHz / 16-bit / mono PCM WAV files, and
* one seamless music loop, rendered at 22050 Hz as mono Vorbis OGG via ffmpeg.

The Ogg page serial is replaced with a fixed value and every page CRC is
recalculated, because ffmpeg otherwise picks a random stream serial that would
change the encoded file hash on every run.

Design intent: a bright, warm space-toy sound world for children.  Merges are
crisp bell/pluck chimes that stay pleasant when the game raises their playback
rate; big merges and milestones are fuller; the star burst is a bright bloom
with a major chord and twinkling star points; the meteor is low and short but
never menacing.  The music is a cheerful 104 BPM major-pentatonic toy synth
loop (soft pad, toy mallet, glockenspiel, plucked strums, light percussion)
with a V -> I cadence wrapping across the loop boundary.

Run from anywhere:

    python3 tools/generate_merge2048_audio.py

Requires: Python 3.10+ and ffmpeg with libvorbis.
"""

from __future__ import annotations

import array
import hashlib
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
FIXED_OGG_SERIAL = 0x4D52474C  # "MRGL" (Merge 2048 Planet)

MUSIC_BPM = 104
MUSIC_BARS = 16
MUSIC_BEAT = int(round(MUSIC_SR * 60.0 / MUSIC_BPM))   # 12721 samples
MUSIC_BAR = MUSIC_BEAT * 4                             # 50884 samples
MUSIC_N = MUSIC_BAR * MUSIC_BARS                       # 814144 samples ~36.92 s

# Music master level.  The encoded Vorbis file is allowed to overshoot the
# input by a few tenths of a dB, so the PCM is normalised a little below the
# -3 dBFS ceiling and the decoded file is checked against the ceiling.
MUSIC_PCM_PEAK_DB = -3.6
MUSIC_DECODED_PEAK_MAX_DB = -3.0

EFFECT_PEAK_MIN_DB = -4.0
EFFECT_PEAK_MAX_DB = -1.9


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


def add_at(dst: list[float], start: int, src: list[float],
           gain: float = 1.0) -> None:
    """Add a voice into a non-wrapping effect buffer."""
    if start < 0:
        raise ValueError("negative start offset")
    m = min(len(src), len(dst) - start)
    for j in range(m):
        dst[start + j] += gain * src[j]


def remove_dc(values: list[float]) -> list[float]:
    """Subtract the mean so the buffer carries no DC bias.

    The gentle tanh limiter is an odd function, but on an asymmetric transient
    it can still leave a small constant offset.  Removing it before the fades
    keeps every effect centred without introducing an edge step.
    """
    mean = sum(values) / max(1, len(values))
    return [v - mean for v in values]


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


def probe_wav(path: Path) -> tuple[int, int, int, int, float, float, float]:
    """Read a WAV back: (rate, channels, width, frames, peak, first, last)."""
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
    first = abs(pcm[0]) / 32767.0 if pcm else 0.0
    last = abs(pcm[-1]) / 32767.0 if pcm else 0.0
    return rate, channels, width, frames, peak, first, last


def finish_effect(name: str, samples: list[float], target_db: float,
                  fade_seconds: float, min_duration: float,
                  max_duration: float) -> tuple[str, float, float, float]:
    samples = remove_dc(samples)
    fade_in(samples, SR, 0.0004)
    fade_out(samples, SR, fade_seconds)
    samples = normalise_peak(samples, target_db)
    duration = len(samples) / SR
    path = RAW_DIR / name
    write_wav(path, samples, SR)

    # Read the file back so the script itself proves the format it delivered.
    rate, channels, width, frames, peak, first, last = probe_wav(path)
    if (rate, channels, width) != (SR, 1, 2):
        raise RuntimeError(f"{name}: unexpected format "
                           f"{rate} Hz / {channels} ch / {width * 8} bit")
    if frames == 0 or peak <= 0.0:
        raise RuntimeError(f"{name}: silent file")
    peak_db = 20.0 * math.log10(peak)
    if not EFFECT_PEAK_MIN_DB <= peak_db <= EFFECT_PEAK_MAX_DB:
        raise RuntimeError(f"{name}: peak {peak_db:.2f} dBFS outside spec")
    if not min_duration <= duration <= max_duration:
        raise RuntimeError(f"{name}: duration {duration:.3f}s outside "
                           f"{min_duration:.2f}-{max_duration:.2f}s")
    # Clean edges: an audible first/last sample would click on playback.
    if first > 0.03 or last > 0.002:
        raise RuntimeError(f"{name}: edges not faded "
                           f"(first {first:.4f}, last {last:.4f})")
    return name, duration, peak_db, len(samples)


# ---------------------------------------------------------------------------
# Sound effects -- 2048 Planet
# ---------------------------------------------------------------------------

def make_slide() -> list[float]:
    """Soft, quick star-core glide: airy upward whoosh with a tiny toy zip."""
    n = int(0.140 * SR)
    rng = random.Random(0x511DE)
    out = [0.0] * n

    air = sweep_lowpass(white_noise(n, rng), SR, 1100.0, 4200.0, curve=0.85)
    air = highpass(air, 420.0, 0.7)

    phase = 0.0
    for i in range(n):
        t = i / SR
        u = i / max(1, n - 1)
        f = 380.0 * (1.9 ** u)  # 380 Hz -> 722 Hz, a gentle upward zip
        phase = (phase + TAU * f / SR) % TAU
        attack = 1.0 - math.exp(-t / 0.010)
        release = min(1.0, max(0.0, (0.140 - t) / 0.030))
        glide = math.sin(phase) + 0.20 * math.sin(2.0 * phase)
        env = attack * math.exp(-t / 0.055) * release
        out[i] = 0.42 * glide * env + 0.95 * air[i] * env

    out = highpass(out, 260.0, 0.7)
    out = lowpass(out, 6200.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_merge() -> list[float]:
    """Crisp, bright two-note merge chime (C6 -> G6) with a soft toy pop.

    Kept compact and bell-like so the game can shift its playback rate across
    roughly 0.85x-1.65x and still get a clean, pleasant pitch ladder.
    """
    n = int(0.270 * SR)
    rng = random.Random(0x4D4552)
    out = [0.0] * n

    # Soft toy "boop" under the chime.
    pop_n = min(n, int(0.10 * SR))
    phase = 0.0
    for i in range(pop_n):
        t = i / SR
        f = 480.0 + 420.0 * (1.0 - math.exp(-t / 0.018))
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.0012)) * math.exp(-t / 0.026)
        out[i] += 0.42 * env * (math.sin(phase) + 0.18 * math.sin(2.0 * phase))

    bell_p = [(1.0, 1.00, 0.115), (2.0, 0.32, 0.070),
              (3.0, 0.13, 0.048), (4.20, 0.04, 0.030)]
    for start_s, note, gain in ((0.004, 84, 0.80), (0.040, 91, 0.95)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, bell_p,
                                     attack=0.0012, pitch_drop=0.0012),
               gain * 0.46)

    # Warm C5 body so the chime has weight instead of only sparkle.
    add_at(out, 0, bell_note(midi_hz(72), min(n, int(0.22 * SR)), SR,
                             [(1.0, 1.00, 0.090), (2.0, 0.22, 0.050)],
                             attack=0.002), 0.22)

    # A few high sparkles.
    spark_n = min(n, int(0.10 * SR))
    spark = highpass(white_noise(spark_n, rng), 5200.0, 0.7)
    for i in range(spark_n):
        t = i / SR
        out[i] += 0.10 * spark[i] * (1.0 - math.exp(-t / 0.002)) \
            * math.exp(-t / 0.030)

    src = out[:]
    delay = int(0.085 * SR)
    for i in range(delay, n):
        out[i] += 0.11 * src[i - delay]

    out = highpass(out, 180.0, 0.7)
    out = lowpass(out, 8600.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_big_merge() -> list[float]:
    """Fuller multi-merge: rising C6-E6-G6-C7 bells, warm chord and a soft boom."""
    n = int(0.520 * SR)
    rng = random.Random(0xB164)
    out = [0.0] * n

    # Low warm thump.
    thump_n = min(n, int(0.20 * SR))
    phase = 0.0
    for i in range(thump_n):
        t = i / SR
        f = 70.0 + 95.0 * math.exp(-t / 0.035)
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.003)) * math.exp(-t / 0.070)
        out[i] += 0.42 * env * math.sin(phase)

    # Short rising energy sweep into the arpeggio.
    rise_n = min(n, int(0.22 * SR))
    phase = 0.0
    for i in range(rise_n):
        t = i / SR
        u = t / 0.22
        f = 330.0 * (3.0 ** u)
        phase = (phase + TAU * f / SR) % TAU
        env = math.sin(math.pi * min(1.0, u * 1.15)) * (1.0 - 0.3 * u)
        out[i] += 0.22 * env * (math.sin(phase) + 0.20 * math.sin(2.0 * phase))

    bell_p = [(1.0, 1.00, 0.240), (2.0, 0.30, 0.150),
              (3.0, 0.12, 0.095), (4.02, 0.05, 0.060)]
    for start_s, note, gain in ((0.000, 84, 0.80), (0.050, 88, 0.86),
                                (0.100, 91, 0.92), (0.150, 96, 0.86)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, bell_p,
                                     attack=0.0018, pitch_drop=0.0015),
               gain * 0.42)

    # Warm chord body under the bell run.
    for note, gain, decay in ((60, 0.26, 0.28), (67, 0.22, 0.26),
                              (72, 0.20, 0.30)):
        start = int(0.10 * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, decay),
                                      (2.0, 0.24, decay * 0.60),
                                      (3.0, 0.08, decay * 0.40)],
                                     attack=0.012, pitch_drop=0.001), gain)

    # Airy sparkle bloom.
    boom_n = min(n, int(0.30 * SR))
    air = highpass(white_noise(boom_n, rng), 4200.0, 0.7)
    for i in range(boom_n):
        t = i / SR
        env = (1.0 - math.exp(-t / 0.004)) * math.exp(-t / 0.080)
        out[i] += 0.11 * air[i] * env

    src = out[:]
    delay = int(0.105 * SR)
    for i in range(delay, n):
        out[i] += 0.12 * src[i - delay]

    out = highpass(out, 110.0, 0.7)
    out = lowpass(out, 9000.0, 0.72)
    return [soft_clip(v, 1.07) for v in out]


def make_combo() -> list[float]:
    """Combo milestone: quick playful G5-C6-E6-G6 run with sparkle swish."""
    n = int(0.380 * SR)
    rng = random.Random(0xC0B0)
    out = [0.0] * n

    sw_n = min(n, int(0.26 * SR))
    air = sweep_lowpass(white_noise(sw_n, rng), SR, 1800.0, 6200.0, curve=0.8)
    for i in range(sw_n):
        t = i / SR
        env = (1.0 - math.exp(-t / 0.010)) * math.exp(-t / 0.085)
        out[i] += 0.13 * air[i] * env

    bell_p = [(1.0, 1.00, 0.170), (2.0, 0.30, 0.100),
              (3.0, 0.12, 0.065), (4.02, 0.045, 0.040)]
    for start_s, note, gain in ((0.000, 79, 0.80), (0.062, 84, 0.86),
                                (0.124, 88, 0.92), (0.186, 91, 0.98)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, bell_p,
                                     attack=0.0016, pitch_drop=0.0015),
               gain * 0.42)

    # Quick toy pop at the front.
    pop_n = min(n, int(0.10 * SR))
    phase = 0.0
    for i in range(pop_n):
        t = i / SR
        f = 520.0 + 380.0 * (1.0 - math.exp(-t / 0.015))
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.0012)) * math.exp(-t / 0.030)
        out[i] += 0.30 * env * math.sin(phase)

    # Two high sparkle points after the run.
    for start_s, note, gain in ((0.245, 96, 0.18), (0.290, 91, 0.14)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, 0.100), (2.76, 0.20, 0.050)],
                                     attack=0.001), gain)

    src = out[:]
    delay = int(0.100 * SR)
    for i in range(delay, n):
        out[i] += 0.10 * src[i - delay]

    out = highpass(out, 160.0, 0.7)
    out = lowpass(out, 9000.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_meteor() -> list[float]:
    """Meteor spawn: low falling whoosh and a soft landing thump, never scary."""
    n = int(0.520 * SR)
    rng = random.Random(0x4D4554)
    out = [0.0] * n

    whoosh = sweep_lowpass(white_noise(n, rng), SR, 1300.0, 320.0, curve=0.9)
    whoosh = highpass(whoosh, 60.0, 0.7)
    rumble = lowpass(white_noise(n, rng), 140.0, 0.7)

    phase = 0.0
    for i in range(n):
        t = i / SR
        u = i / (n - 1)
        f = 175.0 * (0.38 ** u) + 46.0  # ~221 Hz falling to ~112 Hz
        phase = (phase + TAU * f / SR) % TAU
        tone = math.sin(phase) + 0.34 * math.sin(2.0 * phase) \
            + 0.12 * math.sin(3.0 * phase)
        env = (1.0 - math.exp(-t / 0.020)) \
            * (0.35 + 0.65 * math.exp(-t / 0.20))
        release = min(1.0, max(0.0, (0.520 - t) / 0.12))
        out[i] += 0.62 * env * release * tone
        out[i] += 0.50 * env * release * whoosh[i]
        out[i] += 0.34 * env * release * rumble[i]

    # Soft landing thump and a little pebble crackle.
    land = int(0.335 * SR)
    for i in range(land, min(n, land + int(0.16 * SR))):
        t = (i - land) / SR
        f = 52.0 + 70.0 * math.exp(-t / 0.018)
        out[i] += 0.55 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.050)
    crack_n = min(n - land, int(0.12 * SR))
    cr = lowpass(white_noise(crack_n, rng), 1900.0, 0.7)
    for i in range(crack_n):
        t = i / SR
        out[land + i] += 0.18 * cr[i] * math.exp(-t / 0.022)

    out = highpass(out, 34.0, 0.7)
    out = lowpass(out, 1700.0, 0.72)
    return [soft_clip(v, 1.10) for v in out]


def make_shatter() -> list[float]:
    """Meteor shatter: rocky crack and crumble followed by rising stardust."""
    n = int(0.470 * SR)
    rng = random.Random(0x5A47)
    out = [0.0] * n

    # Crack grains.
    for start_s, amp, decay, freq, q in (
            (0.000, 1.00, 0.026, 1250.0, 0.8),
            (0.030, 0.62, 0.020, 900.0, 0.9),
            (0.060, 0.42, 0.016, 1600.0, 0.8),
            (0.090, 0.28, 0.013, 1100.0, 1.0)):
        start = int(start_s * SR)
        length = min(n - start, int(decay * 7.5 * SR))
        grain = bandpass(white_noise(length, rng), freq, q)
        for j in range(length):
            t = j / SR
            env = (1.0 - math.exp(-t / 0.0009)) * math.exp(-t / decay)
            out[start + j] += 0.95 * amp * grain[j] * env

    # Rock thump.
    thump_n = min(n, int(0.22 * SR))
    phase = 0.0
    for i in range(thump_n):
        t = i / SR
        f = 62.0 + 120.0 * math.exp(-t / 0.028)
        phase = (phase + TAU * f / SR) % TAU
        out[i] += 0.52 * math.sin(phase) \
            * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.065)

    # Dusty crumble.
    crumble = lowpass(white_noise(n, rng), 850.0, 0.7)
    for i in range(n):
        t = i / SR
        out[i] += 0.26 * crumble[i] * (1.0 - math.exp(-t / 0.012)) \
            * math.exp(-t / 0.11)

    # Stardust pings: E6, G6, C7, E7 climbing out of the rubble.
    star_p = [(1.0, 1.00, 0.160), (2.0, 0.32, 0.095),
              (3.0, 0.12, 0.060), (4.02, 0.04, 0.040)]
    for start_s, note, gain in ((0.085, 88, 0.72), (0.140, 91, 0.78),
                                (0.200, 96, 0.82), (0.265, 100, 0.60)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, star_p,
                                     attack=0.0014, pitch_drop=0.0012),
               gain * 0.36)

    sh = highpass(white_noise(n, rng), 5200.0, 0.7)
    for i in range(n):
        t = i / SR
        out[i] += 0.08 * sh[i] * (1.0 - math.exp(-t / 0.04)) \
            * math.exp(-t / 0.20)

    out = highpass(out, 55.0, 0.7)
    out = lowpass(out, 9000.0, 0.72)
    return [soft_clip(v, 1.08) for v in out]


def make_ready() -> list[float]:
    """Star energy ready: rising two-note G5 -> C6 with a warm C-major pad.

    The interval and register are deliberately different from the single-merge
    chime (C6 -> G6) so the two cues stay distinct even when a merge fills the
    star meter and the ready cue fires on the same slide; the two pairs still
    stack into an open C-major sound.
    """
    n = int(0.520 * SR)
    rng = random.Random(0x2EAD1)
    out = [0.0] * n

    # Warm sustained C-major support under both notes.
    for note, gain in ((72, 0.24), (76, 0.18), (79, 0.20)):
        start = int(0.020 * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, 0.34), (2.0, 0.18, 0.20)],
                                     attack=0.050, pitch_drop=0.001), gain)

    bell_p = [(1.0, 1.00, 0.260), (2.0, 0.33, 0.150),
              (3.0, 0.13, 0.090), (4.02, 0.05, 0.055),
              (5.40, 0.02, 0.035)]
    for start_s, note, gain in ((0.012, 79, 0.88), (0.170, 84, 1.00)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, bell_p,
                                     attack=0.0016, pitch_drop=0.0015),
               gain * 0.46)

    # Octave-below body on each note (G4, C5) to make the pair feel warm.
    for start_s, note, gain in ((0.012, 67, 0.30), (0.170, 72, 0.34)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, 0.220),
                                      (2.0, 0.22, 0.120)],
                                     attack=0.004, pitch_drop=0.001), gain)

    # Rising sparkle shimmer after the second note.
    sh_n = int(0.34 * SR)
    sh = highpass(white_noise(sh_n, rng), 5600.0, 0.7)
    sh_start = int(0.15 * SR)
    for i in range(sh_n):
        u = i / (sh_n - 1)
        env = (u ** 0.7) * ((1.0 - u) ** 1.4) * 2.2
        out[sh_start + i] += 0.085 * sh[i] * env

    # One small star ping on top of the resolution (C7 over the C6).
    ping_start = int(0.255 * SR)
    add_at(out, ping_start, bell_note(midi_hz(96), n - ping_start, SR,
                                      [(1.0, 1.00, 0.12),
                                       (2.76, 0.20, 0.06)],
                                      attack=0.001), 0.16)

    src = out[:]
    delay = int(0.110 * SR)
    for i in range(delay, n):
        out[i] += 0.10 * src[i - delay]

    out = highpass(out, 150.0, 0.7)
    out = lowpass(out, 9200.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_nova() -> list[float]:
    """Star burst: warm boom, rising arpeggio, C-major bloom and star points."""
    n = int(0.950 * SR)
    rng = random.Random(0x40FA)
    out = [0.0] * n

    # Warm low boom.
    boom_n = min(n, int(0.36 * SR))
    phase = 0.0
    for i in range(boom_n):
        t = i / SR
        f = 56.0 + 100.0 * math.exp(-t / 0.045)
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.004)) * math.exp(-t / 0.105)
        out[i] += 0.62 * env * (math.sin(phase) + 0.25 * math.sin(2.0 * phase))

    # Airy burst bloom.
    air_n = min(n, int(0.60 * SR))
    air = sweep_lowpass(white_noise(air_n, rng), SR, 900.0, 7200.0, curve=0.7)
    air = highpass(air, 500.0, 0.7)
    for i in range(air_n):
        t = i / SR
        env = (1.0 - math.exp(-t / 0.006)) * math.exp(-t / 0.14)
        out[i] += 0.34 * air[i] * env

    # Rising C-major arpeggio.
    rise_p = [(1.0, 1.00, 0.300), (2.0, 0.30, 0.180),
              (3.0, 0.12, 0.110), (4.02, 0.05, 0.070)]
    for start_s, note, gain in (
            (0.000, 72, 0.62), (0.048, 76, 0.68), (0.096, 79, 0.74),
            (0.144, 84, 0.82), (0.192, 88, 0.88), (0.240, 91, 0.92),
            (0.288, 96, 0.86)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, rise_p,
                                     attack=0.002, pitch_drop=0.0015),
               gain * 0.30)

    # Shimmering chord at the bloom.
    chord_p = [(1.0, 1.00, 0.580), (2.0, 0.28, 0.360),
               (3.0, 0.11, 0.240)]
    for note, gain in ((48, 0.34), (55, 0.30), (60, 0.28), (64, 0.26),
                       (67, 0.24), (72, 0.22), (76, 0.20), (84, 0.18)):
        start = int(0.250 * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, chord_p,
                                     attack=0.018, pitch_drop=0.001), gain)

    # Star points twinkling over the tail.
    star_p = [(1.0, 1.00, 0.200), (2.76, 0.24, 0.100),
              (5.40, 0.06, 0.050)]
    for start_s, note, gain in ((0.360, 96, 0.20), (0.460, 91, 0.18),
                                (0.560, 100, 0.15), (0.660, 96, 0.12)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, star_p,
                                     attack=0.0012), gain)

    sh = highpass(white_noise(n, rng), 6000.0, 0.7)
    for i in range(n):
        t = i / SR
        out[i] += 0.085 * sh[i] * (1.0 - math.exp(-t / 0.015)) \
            * math.exp(-t / 0.30)

    src = out[:]
    for delay_s, gain in ((0.145, 0.12), (0.290, 0.04)):
        delay = int(delay_s * SR)
        for i in range(delay, n):
            out[i] += gain * src[i - delay]

    out = highpass(out, 42.0, 0.7)
    out = lowpass(out, 9500.0, 0.72)
    return [soft_clip(v, 1.08) for v in out]


def make_undo() -> list[float]:
    """Star-trail rewind: a small chime played backwards with a soft landing."""
    n = int(0.340 * SR)
    rng = random.Random(0x0D0)
    fwd_n = int(0.300 * SR)
    fwd = [0.0] * fwd_n

    bell_p = [(1.0, 1.00, 0.085), (2.0, 0.32, 0.055),
              (3.0, 0.13, 0.036), (4.02, 0.05, 0.025)]
    for start_s, note, gain in ((0.000, 79, 0.86), (0.052, 84, 0.92),
                                (0.104, 88, 0.96), (0.156, 91, 0.88)):
        start = int(start_s * SR)
        add_at(fwd, start, bell_note(midi_hz(note), fwd_n - start, SR,
                                     bell_p, attack=0.0015, pitch_drop=0.0015),
               gain * 0.40)

    air_fwd = sweep_lowpass(white_noise(fwd_n, rng), SR, 1200.0, 5200.0,
                            curve=0.8)
    for i in range(fwd_n):
        t = i / SR
        fwd[i] += 0.20 * air_fwd[i] * (1.0 - math.exp(-t / 0.008)) \
            * math.exp(-t / 0.075)

    # Fade the forward source's tail before reversing so the reversed swell
    # starts from silence instead of a step.
    fade_out(fwd, SR, 0.055)

    out = [0.0] * n
    for i in range(fwd_n):
        out[i] = fwd[fwd_n - 1 - i]

    # Soft landing "thup" as time snaps back.
    land = int(0.280 * SR)
    for i in range(land, min(n, land + int(0.060 * SR))):
        t = (i - land) / SR
        f = 96.0 + 70.0 * math.exp(-t / 0.014)
        out[i] += 0.20 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.024)

    out = highpass(out, 200.0, 0.7)
    out = lowpass(out, 7200.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_target() -> list[float]:
    """Goal reached: bright toy-horn + glockenspiel fanfare resolving to C major."""
    n = int(1.850 * SR)
    rng = random.Random(0x7A26)
    out = [0.0] * n

    def horn_voice(freq: float, length: int, attack: float,
                   decay: float) -> list[float]:
        voice = [0.0] * length
        phase = 0.0
        for j in range(length):
            t = j / SR
            vib = 1.0 + 0.004 * math.sin(TAU * 5.2 * t) * min(1.0, t / 0.12)
            phase = (phase + TAU * freq * vib / SR) % TAU
            wave = (math.sin(phase) + 0.52 * math.sin(2.0 * phase)
                    + 0.34 * math.sin(3.0 * phase)
                    + 0.20 * math.sin(4.0 * phase)
                    + 0.11 * math.sin(5.0 * phase)
                    + 0.06 * math.sin(6.0 * phase))
            env = min(1.0, t / attack) * math.exp(-t / decay)
            release = min(1.0, max(0.0, (length / SR - t) / 0.050))
            voice[j] = wave * env * release
        return lowpass(voice, 3200.0, 0.72)

    def horn(start_s: float, note: int, gain: float, dur_s: float,
             attack: float = 0.014, decay: float = 0.30) -> None:
        start = int(start_s * SR)
        length = min(n - start, int(dur_s * SR))
        if length <= 0:
            return
        voice = horn_voice(midi_hz(note), length, attack, decay)
        add_at(out, start, voice, gain * 0.30)

    # Fanfare motif: G5 - C6 - E6 - G6.
    bell_p = [(1.0, 1.00, 0.260), (2.0, 0.32, 0.150),
              (3.0, 0.12, 0.090), (4.02, 0.05, 0.055)]
    for start_s, note, gain in ((0.000, 79, 0.80), (0.110, 84, 0.86),
                                (0.220, 88, 0.92), (0.330, 91, 0.98)):
        horn(start_s, note, gain, 0.55, decay=0.26)
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, bell_p,
                                     attack=0.0018, pitch_drop=0.0015),
               gain * 0.36)

    # Warm C-major chord lands at 0.48 s.
    chord_at = 0.480
    for note, gain in ((60, 0.54), (67, 0.50), (72, 0.56), (76, 0.54),
                       (79, 0.60), (84, 0.62), (88, 0.56), (91, 0.50)):
        horn(chord_at, note, gain, 1.28, attack=0.020, decay=0.62)
        start = int(chord_at * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, 0.620),
                                      (2.0, 0.26, 0.380),
                                      (3.0, 0.09, 0.250)],
                                     attack=0.016, pitch_drop=0.001),
               gain * 0.26)

    # Glockenspiel run sparkling over the held chord: C6 D6 E6 G6 C7.
    glock_p = [(1.0, 1.00, 0.240), (2.76, 0.22, 0.110),
               (5.40, 0.05, 0.055)]
    for start_s, note, gain in ((0.620, 84, 0.42), (0.700, 86, 0.42),
                                (0.780, 88, 0.44), (0.860, 91, 0.46),
                                (0.940, 96, 0.40)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, glock_p,
                                     attack=0.0015, pitch_drop=0.0012), gain)

    # Soft low timpani-ish hits at the start and at the chord.
    for start_s, gain in ((0.000, 0.28), (0.480, 0.44)):
        start = int(start_s * SR)
        length = min(n - start, int(0.24 * SR))
        for j in range(length):
            t = j / SR
            f = 62.0 + 70.0 * math.exp(-t / 0.030)
            out[start + j] += gain * math.sin(TAU * f * t) \
                * (1.0 - math.exp(-t / 0.003)) * math.exp(-t / 0.075)

    # Soft shimmer under the chord.
    sh = highpass(white_noise(n, rng), 5800.0, 0.7)
    for i in range(n):
        t = i / SR
        env = (1.0 - math.exp(-max(0.0, t - 0.46) / 0.02)) \
            * math.exp(-max(0.0, t - 0.46) / 0.42) if t >= 0.46 else 0.0
        out[i] += 0.065 * sh[i] * env

    src = out[:]
    for delay_s, gain in ((0.160, 0.11), (0.320, 0.04)):
        delay = int(delay_s * SR)
        for i in range(delay, n):
            out[i] += gain * src[i - delay]

    out = highpass(out, 70.0, 0.7)
    out = lowpass(out, 9200.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_game_over() -> list[float]:
    """Gentle failure resolution: soft descending G5-E5-D5-C5 into a warm chord."""
    n = int(1.240 * SR)
    rng = random.Random(0x60E0)
    out = [0.0] * n

    mallet_p = [(1.0, 1.00, 0.340), (2.0, 0.30, 0.200),
                (3.0, 0.11, 0.130), (4.02, 0.04, 0.080)]
    for start_s, note, gain in ((0.020, 79, 0.86), (0.200, 76, 0.82),
                                (0.380, 74, 0.80), (0.570, 72, 0.88)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, mallet_p,
                                     attack=0.004, pitch_drop=0.0012),
               gain * 0.42)

    # Warm low support.
    for start_s, note, gain in ((0.020, 48, 0.34), (0.570, 48, 0.36),
                                (0.780, 48, 0.30)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, 0.240),
                                      (2.0, 0.22, 0.120)],
                                     attack=0.010, pitch_drop=0.001), gain)

    # Soft C-major closing chord at 0.78 s.
    chord_p = [(1.0, 1.00, 0.520), (2.0, 0.24, 0.300),
               (3.0, 0.08, 0.180)]
    for note, gain in ((60, 0.42), (64, 0.38), (67, 0.36), (72, 0.42),
                       (76, 0.22)):
        start = int(0.780 * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, chord_p,
                                     attack=0.020, pitch_drop=0.001), gain)

    # Soft thumps.
    for start_s, gain in ((0.020, 0.34), (0.780, 0.42)):
        start = int(start_s * SR)
        length = min(n - start, int(0.15 * SR))
        for j in range(length):
            t = j / SR
            f = 62.0 + 55.0 * math.exp(-t / 0.025)
            out[start + j] += gain * math.sin(TAU * f * t) \
                * (1.0 - math.exp(-t / 0.003)) * math.exp(-t / 0.055)

    # A small, hopeful high sparkle near the end.
    for start_s, note, gain in ((0.980, 79, 0.16), (1.060, 84, 0.14)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, 0.180),
                                      (2.76, 0.18, 0.080)],
                                     attack=0.002), gain)

    out = highpass(out, 75.0, 0.7)
    out = lowpass(out, 6500.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_start() -> list[float]:
    """Game start: toy launch bloop, rising C5-E5-G5-C6 bells and a warm chord."""
    n = int(0.720 * SR)
    rng = random.Random(0x57A27)
    out = [0.0] * n

    # Toy launch bloop.
    bloop_n = min(n, int(0.16 * SR))
    phase = 0.0
    for i in range(bloop_n):
        t = i / SR
        f = 260.0 + 520.0 * (1.0 - math.exp(-t / 0.030))
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.045)
        out[i] += 0.34 * env * (math.sin(phase) + 0.24 * math.sin(2.0 * phase)
                                + 0.08 * math.sin(3.0 * phase))

    bell_p = [(1.0, 1.00, 0.270), (2.0, 0.30, 0.160),
              (3.0, 0.12, 0.100), (4.02, 0.045, 0.060)]
    for start_s, note, gain in ((0.010, 72, 0.80), (0.075, 76, 0.86),
                                (0.140, 79, 0.92), (0.205, 84, 0.98)):
        start = int(start_s * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR, bell_p,
                                     attack=0.002, pitch_drop=0.0015),
               gain * 0.42)

    # Warm mini chord at 0.28 s.
    for note, gain in ((60, 0.34), (67, 0.30), (72, 0.30), (76, 0.26),
                       (79, 0.24)):
        start = int(0.280 * SR)
        add_at(out, start, bell_note(midi_hz(note), n - start, SR,
                                     [(1.0, 1.00, 0.300),
                                      (2.0, 0.24, 0.180),
                                      (3.0, 0.08, 0.110)],
                                     attack=0.012, pitch_drop=0.001), gain)

    # Soft launch thumps.
    for start_s, gain in ((0.010, 0.30), (0.280, 0.34)):
        start = int(start_s * SR)
        length = min(n - start, int(0.12 * SR))
        for j in range(length):
            t = j / SR
            f = 68.0 + 70.0 * math.exp(-t / 0.025)
            out[start + j] += gain * math.sin(TAU * f * t) \
                * (1.0 - math.exp(-t / 0.003)) * math.exp(-t / 0.045)

    sh = highpass(white_noise(n, rng), 5800.0, 0.7)
    for i in range(n):
        t = i / SR
        out[i] += 0.06 * sh[i] * (1.0 - math.exp(-t / 0.030)) \
            * math.exp(-t / 0.25)

    src = out[:]
    delay = int(0.12 * SR)
    for i in range(delay, n):
        out[i] += 0.09 * src[i - delay]

    out = highpass(out, 90.0, 0.7)
    out = lowpass(out, 9000.0, 0.72)
    return [soft_clip(v, 1.06) for v in out]


def make_select() -> list[float]:
    """Menu select: tiny rounded two-tone blip with a soft tick."""
    n = int(0.085 * SR)
    rng = random.Random(0x5E1EC7)
    out = [0.0] * n

    phase = 0.0
    for i in range(n):
        t = i / SR
        f = 760.0 + 620.0 * (1.0 - math.exp(-t / 0.012))
        phase = (phase + TAU * f / SR) % TAU
        env = (1.0 - math.exp(-t / 0.0012)) * math.exp(-t / 0.020)
        out[i] += 0.72 * env * (math.sin(phase) + 0.26 * math.sin(2.0 * phase)
                                + 0.08 * math.sin(3.0 * phase))

    tick_n = min(n, int(0.014 * SR))
    tick = bandpass(white_noise(tick_n, rng), 2600.0, 0.9)
    for i in range(tick_n):
        t = i / SR
        out[i] += 0.22 * tick[i] * (1.0 - math.exp(-t / 0.0006)) \
            * math.exp(-t / 0.0035)

    out = highpass(out, 300.0, 0.7)
    out = lowpass(out, 5200.0, 0.72)
    return [soft_clip(v, 1.05) for v in out]


def make_deny() -> list[float]:
    """Invalid move / not enough energy: gentle descending two-note 'bup-boop'."""
    n = int(0.180 * SR)
    out = [0.0] * n

    def blip(start_s: float, dur_s: float, f0: float, f1: float,
             gain: float) -> None:
        start = int(start_s * SR)
        length = min(n - start, int(dur_s * SR))
        phase = 0.0
        for j in range(length):
            t = j / SR
            f = f0 + (f1 - f0) * (t / dur_s)
            phase = (phase + TAU * f / SR) % TAU
            env = min(1.0, t / 0.008) \
                * min(1.0, max(0.0, (dur_s - t) / 0.030))
            wave = (math.sin(phase) + 0.28 * math.sin(2.0 * phase)
                    + 0.12 * math.sin(3.0 * phase)
                    + 0.05 * math.sin(4.0 * phase))
            out[start + j] += gain * env * wave

    blip(0.004, 0.075, 247.0, 238.0, 0.55)
    blip(0.088, 0.086, 196.0, 182.0, 0.60)

    # Tiny soft knock under the second note.
    start = int(0.090 * SR)
    for j in range(min(n - start, int(0.05 * SR))):
        t = j / SR
        f = 95.0 + 40.0 * math.exp(-t / 0.010)
        out[start + j] += 0.16 * math.sin(TAU * f * t) \
            * (1.0 - math.exp(-t / 0.002)) * math.exp(-t / 0.020)

    out = highpass(out, 90.0, 0.7)
    out = lowpass(out, 1500.0, 0.72)
    return [soft_clip(v, 1.05) for v in out]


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

def music_mallet(freq: float, n: int, velocity: float) -> list[float]:
    """Warm toy mallet lead: rounded attack and a quick wooden ping."""
    partials = [(1.0, 1.00, 0.42), (2.0, 0.30, 0.24),
                (3.0, 0.12, 0.15), (4.02, 0.05, 0.09)]
    out = bell_note(freq, n, MUSIC_SR, partials, attack=0.0028,
                    pitch_drop=0.0012)
    fade_out(out, MUSIC_SR, 0.035)
    out = lowpass(out, 6800.0, 0.70, MUSIC_SR)
    return [v * velocity for v in out]


def music_glock(freq: float, n: int, velocity: float) -> list[float]:
    """Bright music-box sparkle, gently rolled off so it never pierces."""
    partials = [(1.0, 1.00, 0.80), (2.76, 0.22, 0.32), (5.4, 0.055, 0.15)]
    out = bell_note(freq, n, MUSIC_SR, partials, attack=0.0015)
    fade_out(out, MUSIC_SR, 0.030)
    out = lowpass(out, 9000.0, 0.70, MUSIC_SR)
    return [v * velocity for v in out]


def music_toy(freq: float, n: int, velocity: float) -> list[float]:
    """Space-toy synth pluck: rounded harmonics with a soft bouncy decay."""
    out = [0.0] * n
    phase = 0.0
    for i in range(n):
        t = i / MUSIC_SR
        f = freq * (1.0 + 0.004 * math.exp(-t / 0.012))
        phase = (phase + TAU * f / MUSIC_SR) % TAU
        wave = (math.sin(phase) + 0.38 * math.sin(2.0 * phase)
                + 0.16 * math.sin(3.0 * phase)
                + 0.07 * math.sin(4.0 * phase)
                + 0.035 * math.sin(5.0 * phase))
        env = min(1.0, t / 0.003) * math.exp(-t / 0.085)
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / 0.025))
        out[i] = wave * env * release * velocity
    return lowpass(out, 4800.0, 0.72, MUSIC_SR)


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
        attack = min(1.0, t / 0.42)
        release = min(1.0, max(0.0, (n / MUSIC_SR - t) / 0.42))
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

# Key of C major.  Chords are written as (bass root, tones).  The two-bar
# blocks breathe like a toy synth tune and the final G -> G bar resolves back
# to C across the loop boundary.
C_MAJOR = (48, (60, 64, 67, 72))
A_MINOR = (45, (57, 60, 64, 69))
F_MAJOR = (41, (53, 57, 60, 65))
G_MAJOR = (43, (55, 59, 62, 67))

PROGRESSION = [
    C_MAJOR, C_MAJOR,   # 1-2   C
    A_MINOR, A_MINOR,   # 3-4   Am
    F_MAJOR, F_MAJOR,   # 5-6   F
    G_MAJOR, G_MAJOR,   # 7-8   G
    C_MAJOR, C_MAJOR,   # 9-10  C
    G_MAJOR, G_MAJOR,   # 11-12 G
    F_MAJOR, F_MAJOR,   # 13-14 F
    G_MAJOR, G_MAJOR,   # 15-16 G -> loop back to C
]

# Toy synth arpeggio chord tones for each chord, in the upper register.
ARP_TONES = {
    C_MAJOR: (72, 76, 79, 84),   # C5 E5 G5 C6
    A_MINOR: (69, 72, 76, 81),   # A4 C5 E5 A5
    F_MAJOR: (65, 69, 72, 77),   # F4 A4 C5 F5
    G_MAJOR: (67, 71, 74, 79),   # G4 B4 D5 G5
}

# One singable C-major-pentatonic line.  Each bar has eight eighth-note slots;
# a note on slot k is played at k * half a beat.  None = rest.
MELODY = [
    [76, None, 79, None, 84, None, 79, None],   # 1  E5 G5 C6 G5
    [76, None, 74, None, 76, None, 79, None],   # 2  E5 D5 E5 G5
    [81, None, 79, None, 76, None, 72, None],   # 3  A5 G5 E5 C5
    [76, None, 79, None, 81, None, 79, None],   # 4  E5 G5 A5 G5
    [84, None, 81, None, 79, None, 81, None],   # 5  C6 A5 G5 A5
    [79, None, 76, None, 74, None, 72, None],   # 6  G5 E5 D5 C5
    [74, None, 79, None, 81, None, 86, None],   # 7  D5 G5 A5 D6
    [88, None, 86, None, 81, None, 79, None],   # 8  E6 D6 A5 G5
    [84, None, 79, None, 84, None, 86, None],   # 9  C6 G5 C6 D6
    [88, None, 86, None, 84, None, 79, None],   # 10 E6 D6 C6 G5
    [81, None, 86, None, 88, None, 86, None],   # 11 A5 D6 E6 D6
    [79, None, 81, None, 79, None, 76, None],   # 12 G5 A5 G5 E5
    [76, None, 79, None, 81, None, 84, None],   # 13 E5 G5 A5 C6
    [86, None, 84, None, 81, None, 79, None],   # 14 D6 C6 A5 G5
    [81, None, 86, None, 88, None, 91, None],   # 15 A5 D6 E6 G6
    [86, None, 88, None, 81, None, 74, None],   # 16 D6 E6 A5 D5
]

# Toy arpeggio: note index into ARP_TONES[chord] and velocity per eighth slot.
ARP_INDEX = (0, 2, 1, 2, 0, 2, 1, 3)
ARP_VELOCITY = (0.72, 0.46, 0.58, 0.46, 0.64, 0.46, 0.58, 0.52)

STRUM_SLOTS = (0, 3, 4, 6)
STRUM_GAIN = {0: 1.00, 3: 0.58, 4: 0.82, 6: 0.68, 7: 0.55}

# Bars where the glockenspiel doubles the melody an octave up, and the little
# pentatonic glock answers that decorate the end of each four-bar phrase.
GLOCK_DOUBLE_FROM = 8       # zero-based: bars 9-16
GLOCK_FILLS = {
    3: (88, 91, 93),        # bar 4  (Am): E6 G6 A6
    7: (93, 91, 88),        # bar 8  (G):  A6 G6 E6
    11: (86, 88, 91),       # bar 12 (G):  D6 E6 G6
    15: (86, 88, 91),       # bar 16 (G):  D6 E6 G6 -> loop to C
}


def eighth_pos(bar: int, slot: int) -> int:
    """Sample position of eighth-note ``slot`` in ``bar`` (wrapped by wrap_add)."""
    return bar * MUSIC_BAR + int(round(slot * MUSIC_BEAT / 2.0))


def render_music() -> tuple[array.array, dict[str, float]]:
    rng = random.Random(0x4D52474C)
    n = MUSIC_N
    melody = array.array("d", [0.0]) * n
    glock = array.array("d", [0.0]) * n
    arp = array.array("d", [0.0]) * n
    pluck = array.array("d", [0.0]) * n
    bass = array.array("d", [0.0]) * n
    pad = array.array("d", [0.0]) * n
    drums = array.array("d", [0.0]) * n
    kick_positions: list[int] = []

    pad_len = MUSIC_BAR + int(0.42 * MUSIC_SR)
    melody_len = int(0.80 * MUSIC_SR)
    glock_len = int(0.90 * MUSIC_SR)
    arp_len = int(0.20 * MUSIC_SR)
    pluck_len = int(0.45 * MUSIC_SR)
    bass_len = int(0.55 * MUSIC_SR)

    for bar, (root, chord) in enumerate(PROGRESSION):
        bar_start = bar * MUSIC_BAR
        bar_melody = MELODY[bar]

        # Soft sustained pad for warmth.
        for note in chord[1:]:
            wrap_add(pad, bar_start, music_pad(midi_hz(note), pad_len), 0.55)

        # Toy mallet lead.
        for slot, note in enumerate(bar_melody):
            if note is None:
                continue
            velocity = 0.66 if slot == 0 else 0.52
            wrap_add(melody, eighth_pos(bar, slot),
                     music_mallet(midi_hz(note), melody_len, velocity))

        # Glockenspiel: doubles the melody in the second half, answers at
        # phrase ends, and adds one high sparkle to every fourth bar.
        if bar >= GLOCK_DOUBLE_FROM:
            for slot, note in enumerate(bar_melody):
                if note is None:
                    continue
                wrap_add(glock, eighth_pos(bar, slot),
                         music_glock(midi_hz(note + 12), glock_len, 0.48),
                         0.62)
        if bar in GLOCK_FILLS:
            for slot, note, gain in zip((5, 6, 7), GLOCK_FILLS[bar],
                                        (0.42, 0.46, 0.52)):
                wrap_add(glock, eighth_pos(bar, slot),
                         music_glock(midi_hz(note), glock_len, gain), 0.62)
        if bar % 4 == 0:
            top = ARP_TONES[(root, chord)][3] + 12
            wrap_add(glock, bar_start,
                     music_glock(midi_hz(top), glock_len, 0.34), 0.55)

        # Space-toy synth arpeggio on every eighth note.
        tones = ARP_TONES[(root, chord)]
        for slot in range(8):
            note = tones[ARP_INDEX[slot]]
            wrap_add(arp, eighth_pos(bar, slot),
                     music_toy(midi_hz(note), arp_len, ARP_VELOCITY[slot]))

        # Plucked chord strums.
        slots = list(STRUM_SLOTS)
        if bar in (3, 7, 11, 15):
            slots.append(7)
        for slot in slots:
            strum = eighth_pos(bar, slot)
            gain = STRUM_GAIN[slot]
            for index, note in enumerate(chord):
                offset = int(index * 0.011 * MUSIC_SR)
                wrap_add(pluck, strum + offset,
                         music_pluck(midi_hz(note), pluck_len, gain * 0.95))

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
            wrap_add(drums, eighth_pos(bar, slot), music_clap(rng), 0.64)
        for slot in range(8):
            wrap_add(drums, eighth_pos(bar, slot), music_shaker(rng),
                     0.50 if slot % 2 == 0 else 0.32)

    # A little space around the melodic voices (wrapped, so the loop stays
    # seamless across the boundary).
    add_echo_taps(melody, [(0.288, 0.10), (0.577, 0.03)])
    add_echo_taps(glock, [(0.216, 0.11)])
    add_echo_taps(arp, [(0.144, 0.08), (0.288, 0.03)])

    # Balance the instrument buses by RMS.
    scale_to_rms(drums, -20.0)
    scale_to_rms(bass, -21.5)
    scale_to_rms(pad, -28.0)
    scale_to_rms(pluck, -25.0)
    scale_to_rms(arp, -28.0)
    scale_to_rms(melody, -20.5)
    scale_to_rms(glock, -26.0)

    # Gentle kick sidechain so the low end stays bouncy, not muddy.
    duck = array.array("d", [1.0]) * n
    depth = 0.15
    duck_len = int(0.26 * MUSIC_SR)
    for pos in kick_positions:
        for j in range(duck_len):
            idx = (pos + j) % n
            g = 1.0 - depth * math.exp(-j / (0.10 * MUSIC_SR))
            if g < duck[idx]:
                duck[idx] = g

    mix = array.array("d", [0.0]) * n
    for i in range(n):
        mix[i] = drums[i] + (bass[i] + pad[i] + pluck[i] + arp[i]
                             + melody[i] + glock[i]) * duck[i]

    # Master filters with stationary (periodic) state, then gentle saturation.
    mix = periodic_biquad(mix, biquad_coeffs("highpass", 35.0, 0.70, MUSIC_SR))
    mix = periodic_biquad(mix, biquad_coeffs("lowpass", 9400.0, 0.62, MUSIC_SR))
    for i in range(n):
        mix[i] = soft_clip(mix[i] * 1.08, 1.12)

    # Remove the (constant) DC left by the odd limiter.  Subtracting a
    # constant keeps the buffer exactly periodic, so the loop stays seamless.
    mean = sum(mix) / n
    for i in range(n):
        mix[i] -= mean

    peak = max(abs(v) for v in mix)
    gain = db_to_amp(MUSIC_PCM_PEAK_DB) / peak
    for i in range(n):
        mix[i] *= gain

    # Measure the periodic boundary before encoding: a mathematically periodic
    # loop should only have a normal one-sample slope here.
    boundary_jump = abs(mix[0] - mix[-1])
    win = int(0.050 * MUSIC_SR)
    rms_end = math.sqrt(sum(v * v for v in mix[-win:]) / win)
    rms_start = math.sqrt(sum(v * v for v in mix[:win]) / win)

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
        "boundary_jump_lsb": boundary_jump * 32768.0,
        "boundary_rms_db": 20.0 * math.log10(
            max(1e-12, math.sqrt((rms_end * rms_end + rms_start * rms_start) / 2.0))),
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


def ogg_stream_serial(data: bytes) -> int:
    if data[:4] != b"OggS":
        raise ValueError("not an Ogg stream")
    return struct.unpack("<I", data[14:18])[0]


def encode_music_ogg(samples: array.array) -> tuple[Path, bytes]:
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        raise RuntimeError("ffmpeg with libvorbis is required")

    pcm = array.array("h")
    for v in samples:
        pcm.append(int(round(clamp(v, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        pcm.byteswap()

    target = RAW_DIR / "merge_music.ogg"
    fd, tmp_name = tempfile.mkstemp(prefix=".merge_music_", suffix=".ogg",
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
        fixed = fix_ogg_serial(raw, FIXED_OGG_SERIAL)
        if ogg_stream_serial(fixed) != FIXED_OGG_SERIAL:
            raise RuntimeError("fixed Ogg serial did not stick")
        target.write_bytes(fixed)

        # Confirm the finished, serial-fixed file still decodes cleanly.
        check = subprocess.run(
            [ffmpeg, "-hide_banner", "-v", "error", "-i", str(target),
             "-f", "null", "-"], capture_output=True)
        if check.returncode != 0:
            raise RuntimeError("encoded OGG failed to decode:\n"
                               + check.stderr.decode("utf-8", "replace"))
        return target, fixed
    finally:
        Path(tmp_name).unlink(missing_ok=True)


def analyze_ogg_loop(path: Path) -> dict[str, float]:
    """Decode the finished OGG and verify length, peak and loop continuity."""
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        raise RuntimeError("ffmpeg is required")
    proc = subprocess.run(
        [ffmpeg, "-hide_banner", "-v", "error", "-i", str(path),
         "-f", "s16le", "-ac", "1", "-ar", str(MUSIC_SR), "pipe:1"],
        capture_output=True)
    if proc.returncode != 0:
        raise RuntimeError("Ogg decode check failed:\n"
                           + proc.stderr.decode("utf-8", "replace"))
    pcm = array.array("h")
    pcm.frombytes(proc.stdout)
    if sys.byteorder == "big":
        pcm.byteswap()
    n = len(pcm)
    if n != MUSIC_N:
        raise RuntimeError(f"decoded OGG has {n} samples, expected {MUSIC_N}")
    if n < 2:
        raise RuntimeError("decoded OGG is empty")

    peak = max(abs(v) for v in pcm) / 32767.0
    peak_db = 20.0 * math.log10(peak)
    rms = math.sqrt(sum(v * v for v in pcm) / n) / 32767.0
    rms_db = 20.0 * math.log10(max(1e-12, rms))
    if peak_db > MUSIC_DECODED_PEAK_MAX_DB:
        raise RuntimeError(f"decoded music peak {peak_db:.2f} dBFS exceeds "
                           f"{MUSIC_DECODED_PEAK_MAX_DB:.1f} dBFS")

    # Loop seam: the last sample should flow into the first sample just like
    # any other pair of neighbouring samples, and there must be no silent gap
    # on either side of the seam.
    jump = abs(pcm[0] - pcm[-1]) / 32767.0
    win = int(0.050 * MUSIC_SR)
    rms_end = math.sqrt(sum(v * v for v in pcm[-win:]) / win) / 32767.0
    rms_start = math.sqrt(sum(v * v for v in pcm[:win]) / win) / 32767.0
    seam_rms_db = 20.0 * math.log10(
        max(1e-12, math.sqrt((rms_end ** 2 + rms_start ** 2) / 2.0)))
    # Compare the seam step with the typical step over the whole file.
    steps = 0
    step_acc = 0.0
    for i in range(1, n):
        step_acc += abs(pcm[i] - pcm[i - 1])
    mean_step = step_acc / (n - 1) / 32767.0
    if jump > 0.06:
        raise RuntimeError(f"loop seam jumps {jump:.4f} FS (click risk)")
    if seam_rms_db < -30.0:
        raise RuntimeError(f"loop seam is too quiet ({seam_rms_db:.1f} dBFS), "
                           "possible silent gap")
    if jump > max(0.02, mean_step * 12.0):
        raise RuntimeError(f"loop seam step {jump:.4f} FS is far above the "
                           f"typical step {mean_step:.4f} FS")

    return {
        "decoded_samples": n,
        "decoded_peak_db": peak_db,
        "decoded_rms_db": rms_db,
        "seam_jump": jump,
        "seam_mean_step": mean_step,
        "seam_rms_db": seam_rms_db,
    }


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def sha256_of(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main() -> int:
    RAW_DIR.mkdir(parents=True, exist_ok=True)

    # name, generator, peak dBFS, fade seconds, min duration, max duration
    effects = [
        ("merge_slide.wav", make_slide, -3.4, 0.025, 0.10, 0.18),
        ("merge_merge.wav", make_merge, -2.4, 0.045, 0.22, 0.32),
        ("merge_big.wav", make_big_merge, -2.2, 0.070, 0.45, 0.60),
        ("merge_combo.wav", make_combo, -2.4, 0.055, 0.30, 0.45),
        ("merge_meteor.wav", make_meteor, -2.6, 0.060, 0.45, 0.60),
        ("merge_shatter.wav", make_shatter, -2.4, 0.070, 0.40, 0.55),
        ("merge_ready.wav", make_ready, -2.2, 0.080, 0.45, 0.60),
        ("merge_nova.wav", make_nova, -2.05, 0.140, 0.80, 1.10),
        ("merge_undo.wav", make_undo, -3.0, 0.045, 0.30, 0.40),
        ("merge_target.wav", make_target, -2.05, 0.220, 1.60, 2.00),
        ("merge_game_over.wav", make_game_over, -2.6, 0.180, 1.00, 1.40),
        ("merge_start.wav", make_start, -2.2, 0.120, 0.60, 0.80),
        ("merge_select.wav", make_select, -3.0, 0.022, 0.07, 0.10),
        ("merge_deny.wav", make_deny, -3.2, 0.030, 0.15, 0.22),
    ]

    print("Synthesising 2048 Planet audio (all original synthesis)")
    print(f"  effects: {SR} Hz, 16-bit, mono PCM WAV")
    hashes: dict[str, str] = {}
    total_frames = 0
    for name, fn, peak_db, fade_s, min_dur, max_dur in effects:
        samples = fn()
        out_name, duration, peak, frames = finish_effect(
            name, samples, peak_db, fade_s, min_dur, max_dur)
        total_frames += frames
        path = RAW_DIR / out_name
        hashes[out_name] = sha256_of(path)
        print(f"  {out_name:22s} {duration:6.3f}s  {SR} Hz  mono  16-bit  "
              f"peak {peak:6.2f} dBFS  frames {frames}")

    print(f"  music: {MUSIC_BPM} BPM, {MUSIC_BARS} bars, "
          f"{MUSIC_N} samples @ {MUSIC_SR} Hz")
    music, stats = render_music()
    ogg_path, ogg_bytes = encode_music_ogg(music)
    loop = analyze_ogg_loop(ogg_path)
    hashes[ogg_path.name] = hashlib.sha256(ogg_bytes).hexdigest()
    print(f"  merge_music.ogg        {stats['duration']:6.3f}s  "
          f"{MUSIC_SR} Hz  mono  Vorbis  "
          f"pcm peak {stats['peak_db']:6.2f} dBFS  RMS {stats['rms_db']:6.2f}")
    print(f"  decoded OGG: {loop['decoded_samples']} samples, "
          f"peak {loop['decoded_peak_db']:6.2f} dBFS, "
          f"RMS {loop['decoded_rms_db']:6.2f} dBFS")
    print(f"  loop grid: {stats['beat_samples']} samples/beat, "
          f"{stats['bar_samples']} samples/bar, {stats['samples']} total")
    print(f"  loop seam: PCM jump {stats['boundary_jump_lsb']:.1f} LSB, "
          f"decoded jump {loop['seam_jump']:.4f} FS "
          f"(mean step {loop['seam_mean_step']:.4f} FS), "
          f"seam RMS {loop['seam_rms_db']:.1f} dBFS, "
          f"no fade at loop point")
    print(f"  Ogg serial: 0x{ogg_stream_serial(ogg_bytes):08X} (fixed)")
    print(f"  files written: {len(effects) + 1} in {RAW_DIR}")
    print("  sha256:")
    for name in sorted(hashes):
        print(f"    {name:22s} {hashes[name]}")
    print("Done.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
