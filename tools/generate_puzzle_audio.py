#!/usr/bin/env python3
"""Deterministic original soundtrack and effects for the TV jigsaw game.

Everything is synthesized from scratch with the Python standard library.
Effects are 24 kHz / 16-bit / mono WAV. The loopable music bed is rendered at
22050 Hz and encoded to Vorbis with ffmpeg.

    python3 tools/generate_puzzle_audio.py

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
FIXED_OGG_SERIAL = 0x50555A5A  # "PUZZ"
BPM = 96
BARS = 16
BEAT = int(round(MUSIC_SR * 60.0 / BPM))
BAR = BEAT * 4
EIGHTH = BEAT // 2
SIXTEENTH = BEAT // 4
MUSIC_N = BAR * BARS

# C major / G major / A minor / F major, two bars each, then a variation.
PROGRESSION = [
    (48, (60, 64, 67, 72)), (48, (60, 64, 67, 72)),
    (43, (59, 62, 67, 71)), (43, (59, 62, 67, 71)),
    (45, (57, 60, 64, 69)), (45, (57, 60, 64, 69)),
    (41, (57, 60, 65, 69)), (41, (57, 60, 65, 69)),
    (48, (60, 64, 67, 72)), (48, (60, 64, 67, 72)),
    (43, (59, 62, 67, 71)), (43, (59, 62, 67, 71)),
    (45, (57, 60, 64, 69)), (45, (57, 60, 64, 69)),
    (41, (57, 60, 65, 69)), (43, (59, 62, 67, 71)),
]

MELODY = [
    72, 74, 76, 79, 76, 74, 72, 67,
    71, 74, 79, 76, 74, 71, 67, 62,
    69, 72, 76, 81, 79, 76, 72, 69,
    69, 72, 77, 81, 79, 77, 74, 69,
    72, 76, 79, 84, 81, 79, 76, 72,
    74, 79, 83, 86, 83, 79, 74, 71,
    69, 72, 76, 81, 79, 76, 72, 69,
    77, 74, 72, 69, 71, 74, 77, 79,
]


def clamp(value: float, low: float, high: float) -> float:
    return low if value < low else high if value > high else value


def midi_hz(note: float) -> float:
    return 440.0 * (2.0 ** ((note - 69.0) / 12.0))


def db_amp(db: float) -> float:
    return 10.0 ** (db / 20.0)


def normalise(values: list[float], peak_db: float) -> list[float]:
    peak = max((abs(v) for v in values), default=0.0)
    if peak <= 1.0e-12:
        raise ValueError("silent buffer")
    gain = db_amp(peak_db) / peak
    return [v * gain for v in values]


def fade_in(values: list[float], seconds: float, sr: int = SR) -> None:
    count = min(len(values), max(1, int(seconds * sr)))
    for i in range(count):
        values[i] *= (i + 1) / count


def fade_out(values: list[float], seconds: float, sr: int = SR) -> None:
    count = min(len(values), max(1, int(seconds * sr)))
    for i in range(count):
        values[len(values) - count + i] *= 0.5 + 0.5 * math.cos(
            math.pi * (i + 1) / count)


def write_wav(path: Path, values: list[float], sr: int = SR) -> None:
    pcm = array.array("h")
    for value in values:
        pcm.append(int(round(clamp(value, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        pcm.byteswap()
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(sr)
        out.writeframes(pcm.tobytes())


def lowpass(values, cutoff: float, sr: int = SR):
    out = [0.0] * len(values)
    state = 0.0
    alpha = 1.0 - math.exp(-TAU * cutoff / sr)
    for i, value in enumerate(values):
        state += alpha * (value - state)
        out[i] = state
    return out


def highpass(values, cutoff: float, sr: int = SR):
    low = lowpass(values, cutoff, sr)
    return [value - base for value, base in zip(values, low)]


def periodic_lowpass(values: array.array, cutoff: float) -> array.array:
    out = array.array("d", [0.0]) * len(values)
    alpha = 1.0 - math.exp(-TAU * cutoff / MUSIC_SR)
    state = 0.0
    for _ in range(2):
        for i, value in enumerate(values):
            state += alpha * (value - state)
            out[i] = state
    return out


def wrap_add(target: array.array, start: int, event: list[float], gain: float = 1.0) -> None:
    n = len(target)
    for i, value in enumerate(event):
        target[(start + i) % n] += value * gain


def noise(count: int, rng: random.Random) -> list[float]:
    return [rng.uniform(-1.0, 1.0) for _ in range(count)]


def sine_sweep(count: int, f0: float, f1: float, tau: float, decay: float,
               harmonics=(1.0,)) -> list[float]:
    out = [0.0] * count
    phase = 0.0
    for i in range(count):
        t = i / SR
        frequency = f0 + (f1 - f0) * math.exp(-t / tau)
        phase = (phase + TAU * frequency / SR) % TAU
        env = math.exp(-t / decay) * min(1.0, t / 0.0015)
        value = 0.0
        for index, amplitude in enumerate(harmonics):
            value += amplitude * math.sin(phase * (index + 1))
        out[i] = value * env
    return out


def bell(note: float, count: int, decay: float, velocity: float,
         sr: int = SR) -> list[float]:
    out = [0.0] * count
    frequency = midi_hz(note)
    for i in range(count):
        t = i / sr
        env = math.exp(-t / decay) * min(1.0, t / 0.002)
        out[i] = velocity * env * (
            math.sin(TAU * frequency * t)
            + .34 * math.sin(TAU * frequency * 2.01 * t)
            + .12 * math.sin(TAU * frequency * 3.02 * t))
    return lowpass(out, 10500.0, sr)


def finish(name: str, values: list[float], peak_db: float,
           fade: float = .012) -> tuple[str, float]:
    fade_in(values, .0005)
    fade_out(values, fade)
    values = normalise(values, peak_db)
    write_wav(RAW_DIR / name, values)
    return name, len(values) / SR


# ---------------------------------------------------------------------------
# Effects
# ---------------------------------------------------------------------------

def make_move() -> list[float]:
    """A soft wooden tick for moving the piece cursor."""
    count = int(.040 * SR)
    body = sine_sweep(count, 1320.0, 820.0, .008, .014, (1.0, .22))
    click = noise(count, random.Random(0x701))
    out = [body[i] + .05 * click[i] * math.exp(-(i / SR) / .003) for i in range(count)]
    return lowpass(out, 7000.0)


def make_select() -> list[float]:
    """A friendly two-note chime when a piece is picked up."""
    count = int(.22 * SR)
    out = [0.0] * count
    for index, note in enumerate((76, 83)):
        start = int(index * .065 * SR)
        voice = bell(note, count - start, .15, .55)
        for i, value in enumerate(voice):
            out[start + i] += value
    return lowpass(out, 11000.0)


def make_swap() -> list[float]:
    """A quick airy whoosh with two wooden snaps."""
    count = int(.24 * SR)
    out = [0.0] * count
    air = noise(count, random.Random(0x703))
    air = lowpass(highpass(air, 700.0), 5600.0)
    for i in range(count):
        t = i / SR
        env = min(1.0, t / .010) * (1.0 - min(1.0, t / .15))
        out[i] += .16 * air[i] * env
    for start_t, note in ((.015, 72), (.110, 79)):
        start = int(start_t * SR)
        voice = bell(note, count - start, .075, .42)
        for i, value in enumerate(voice):
            out[start + i] += value
    return lowpass(out, 9500.0)


def make_place() -> list[float]:
    """A satisfying pop plus a small bell when a piece lands correctly."""
    count = int(.30 * SR)
    out = [0.0] * count
    phase = 0.0
    for i in range(count):
        t = i / SR
        frequency = 210.0 + 140.0 * math.exp(-t / .026)
        phase = (phase + TAU * frequency / SR) % TAU
        out[i] += .50 * math.sin(phase) * math.exp(-t / .080)
    voice = bell(84, count, .16, .42)
    for i, value in enumerate(voice):
        out[i] += value
    return lowpass(out, 10000.0)


def make_complete() -> list[float]:
    """A warm rising fanfare with a shimmering tail."""
    count = int(1.25 * SR)
    out = [0.0] * count
    for index, note in enumerate((72, 76, 79, 84, 88)):
        start = int(index * .085 * SR)
        voice = bell(note, count - start, .42, .42 if index < 4 else .55)
        for i, value in enumerate(voice):
            out[start + i] += value
    shimmer = highpass(noise(count, random.Random(0x705)), 7200.0)
    for i in range(count):
        out[i] += .035 * shimmer[i] * math.exp(-(i / SR) / .5)
    return lowpass(out, 12000.0)


def make_unlock() -> list[float]:
    """A magical four-note rise for unlocking the next level."""
    count = int(.55 * SR)
    out = [0.0] * count
    for index, note in enumerate((72, 76, 79, 84)):
        start = int(index * .075 * SR)
        voice = bell(note, count - start, .24, .40)
        for i, value in enumerate(voice):
            out[start + i] += value
    return lowpass(out, 11500.0)


def make_start() -> list[float]:
    """A gentle chord and sparkle when a puzzle begins."""
    count = int(.68 * SR)
    out = [0.0] * count
    for note in (60, 64, 67, 72):
        voice = bell(note, count, .36, .24)
        for i, value in enumerate(voice):
            out[i] += value
    sparkle = highpass(noise(count, random.Random(0x707)), 8000.0)
    for i in range(count):
        out[i] += .035 * sparkle[i] * math.exp(-(i / SR) / .32)
    return lowpass(out, 11500.0)


# ---------------------------------------------------------------------------
# Music
# ---------------------------------------------------------------------------

def pad_voice(frequency: float, length: int) -> list[float]:
    out = [0.0] * length
    for i in range(length):
        t = i / MUSIC_SR
        env = min(1.0, t / .25) * (1.0 - min(1.0, max(0.0, (t - (length / MUSIC_SR - .5)) / .5)))
        out[i] = env * (math.sin(TAU * frequency * t)
                        + .22 * math.sin(TAU * frequency * 2.0 * t)
                        + .08 * math.sin(TAU * frequency * 3.0 * t))
    return lowpass(out, 2400.0, MUSIC_SR)


def bass_voice(frequency: float, length: int, velocity: float) -> list[float]:
    out = [0.0] * length
    for i in range(length):
        t = i / MUSIC_SR
        env = min(1.0, t / .006) * math.exp(-t / .34)
        out[i] = velocity * env * (math.sin(TAU * frequency * t)
                                   + .25 * math.sin(TAU * frequency * 2.0 * t))
    return lowpass(out, 1200.0, MUSIC_SR)


def pluck_voice(frequency: float, length: int, velocity: float) -> list[float]:
    out = [0.0] * length
    for i in range(length):
        t = i / MUSIC_SR
        env = min(1.0, t / .003) * math.exp(-t / .27)
        out[i] = velocity * env * (math.sin(TAU * frequency * t)
                                   + .28 * math.sin(TAU * frequency * 2.0 * t)
                                   + .09 * math.sin(TAU * frequency * 3.0 * t))
    return lowpass(out, 7200.0, MUSIC_SR)


def shaker_voice(rng: random.Random) -> list[float]:
    length = int(.06 * MUSIC_SR)
    raw = highpass(noise(length, rng), 6500.0, MUSIC_SR)
    out = [0.0] * length
    for i in range(length):
        t = i / MUSIC_SR
        out[i] = raw[i] * math.exp(-t / .017) * .20
    return out


def soft_kick(rng: random.Random) -> list[float]:
    length = int(.30 * MUSIC_SR)
    out = [0.0] * length
    phase = 0.0
    for i in range(length):
        t = i / MUSIC_SR
        frequency = 52.0 + 68.0 * math.exp(-t / .040)
        phase = (phase + TAU * frequency / MUSIC_SR) % TAU
        out[i] = math.sin(phase) * math.exp(-t / .13) * min(1.0, t / .002)
    out[0] += rng.uniform(-1, 1) * .03
    return lowpass(out, 1900.0, MUSIC_SR)


def render_music() -> array.array:
    rng = random.Random(0x50555A5A)
    pad = array.array("d", [0.0]) * MUSIC_N
    bass = array.array("d", [0.0]) * MUSIC_N
    melody = array.array("d", [0.0]) * MUSIC_N
    sparkle = array.array("d", [0.0]) * MUSIC_N
    drums = array.array("d", [0.0]) * MUSIC_N

    for bar, (root, chord) in enumerate(PROGRESSION):
        start_bar = bar * BAR
        for note in chord:
            wrap_add(pad, start_bar, pad_voice(midi_hz(note), BAR + int(.8 * MUSIC_SR)), .10)
        for beat in (0, 2):
            start = start_bar + beat * BEAT
            wrap_add(bass, start, bass_voice(midi_hz(root), int(.55 * MUSIC_SR), .34))
        for eighth in range(8):
            start = start_bar + eighth * EIGHTH
            note = MELODY[(bar * 8 + eighth) % len(MELODY)]
            if eighth in (2, 5, 7) and bar % 4 == 3:
                continue
            velocity = .27 if eighth % 2 else .34
            wrap_add(melody, start, pluck_voice(midi_hz(note), int(.55 * MUSIC_SR), velocity))
        # A tiny glockenspiel answer at the end of every second bar.
        if bar % 2 == 1:
            wrap_add(sparkle, start_bar + 6 * EIGHTH,
                     pluck_voice(midi_hz(chord[3] + 12), int(.45 * MUSIC_SR), .16))
        for beat in (0, 2):
            wrap_add(drums, start_bar + beat * BEAT, soft_kick(rng), .40)
        for eighth in range(8):
            if eighth % 2 == 0:
                wrap_add(drums, start_bar + eighth * EIGHTH, shaker_voice(rng), .55)

    mix = array.array("d", [0.0]) * MUSIC_N
    for i in range(MUSIC_N):
        mix[i] = pad[i] + bass[i] + melody[i] + sparkle[i] + drums[i]
    mix = periodic_lowpass(mix, 9800.0)
    peak = max(abs(v) for v in mix)
    gain = db_amp(-2.0) / peak
    for i in range(MUSIC_N):
        mix[i] = math.tanh(mix[i] * gain * 1.08) * .76
    return mix


# ---------------------------------------------------------------------------
# Deterministic Ogg serial / CRC handling
# ---------------------------------------------------------------------------

def _crc_table() -> list[int]:
    table = []
    for i in range(256):
        value = i << 24
        for _ in range(8):
            value = ((value << 1) ^ 0x04C11DB7) & 0xFFFFFFFF if value & 0x80000000 \
                else (value << 1) & 0xFFFFFFFF
        table.append(value)
    return table


_CRC_TABLE = _crc_table()


def _crc(data: bytes) -> int:
    result = 0
    for byte in data:
        result = ((result << 8) & 0xFFFFFFFF) ^ _CRC_TABLE[((result >> 24) & 0xFF) ^ byte]
    return result


def fix_ogg_serial(data: bytes) -> bytes:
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
        out[pos + 14:pos + 18] = struct.pack("<I", FIXED_OGG_SERIAL)
        out[pos + 22:pos + 26] = b"\0\0\0\0"
        out[pos + 22:pos + 26] = struct.pack("<I", _crc(out[pos:pos + page_len]))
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
    for value in samples:
        pcm.append(int(round(clamp(value, -1.0, 1.0) * 32767.0)))
    if sys.byteorder == "big":
        pcm.byteswap()
    fd, tmp_name = tempfile.mkstemp(prefix=".puzzle_music_", suffix=".ogg", dir=RAW_DIR)
    os.close(fd)
    Path(tmp_name).unlink(missing_ok=True)
    try:
        command = [
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "s16le", "-ar", str(MUSIC_SR), "-ac", "1", "-i", "pipe:0",
            "-c:a", "libvorbis", "-q:a", "7",
            "-ar", str(MUSIC_SR), "-ac", "1",
            "-map_metadata", "-1", "-fflags", "+bitexact",
            "-flags:a", "+bitexact", "-threads", "1",
            "-f", "ogg", tmp_name,
        ]
        proc = subprocess.run(command, input=pcm.tobytes(), capture_output=True)
        if proc.returncode != 0:
            raise RuntimeError(proc.stderr.decode("utf-8", "replace"))
        (RAW_DIR / "puzzle_music.ogg").write_bytes(
            fix_ogg_serial(Path(tmp_name).read_bytes()))
    finally:
        Path(tmp_name).unlink(missing_ok=True)


def main() -> int:
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    effects = [
        ("puzzle_move.wav", make_move, -7.0, .006),
        ("puzzle_select.wav", make_select, -4.0, .020),
        ("puzzle_swap.wav", make_swap, -3.4, .020),
        ("puzzle_place.wav", make_place, -3.0, .030),
        ("puzzle_complete.wav", make_complete, -2.0, .120),
        ("puzzle_unlock.wav", make_unlock, -2.6, .050),
        ("puzzle_start.wav", make_start, -3.0, .060),
    ]
    print("Synthesising puzzle audio")
    for name, builder, peak, fade in effects:
        out_name, duration = finish(name, builder(), peak, fade)
        print(f"  {out_name:28s} {duration:6.3f}s")
    print(f"  music: {BPM} BPM, {BARS} bars, {MUSIC_N / MUSIC_SR:.2f}s")
    encode_music(render_music())
    print("  puzzle_music.ogg")
    print("Done.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
