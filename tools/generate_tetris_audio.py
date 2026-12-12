#!/usr/bin/env python3
"""Deterministic original soundtrack and effects for the neon Tetris game.

All material is synthesized from scratch with the Python standard library.
Effects are 24 kHz / 16-bit / mono WAV.  The loopable music bed is rendered at
22050 Hz and encoded to Vorbis with ffmpeg.

    python3 tools/generate_tetris_audio.py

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
FIXED_OGG_SERIAL = 0x54455452  # "TETR"
BPM = 110
BARS = 16
BEAT = int(round(MUSIC_SR * 60.0 / BPM))
BAR = BEAT * 4
EIGHTH = BEAT // 2
SIXTEENTH = BEAT // 4
MUSIC_N = BAR * BARS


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


# ---------------------------------------------------------------------------
# Small DSP helpers
# ---------------------------------------------------------------------------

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
    """A tiny wooden tick plus a very short high blip."""
    count = int(.046 * SR)
    body = sine_sweep(count, 880.0, 520.0, .010, .020, (1.0, .25))
    click = noise(count, random.Random(0x401))
    out = [body[i] + .10 * click[i] * math.exp(-(i / SR) / .004) for i in range(count)]
    return lowpass(out, 7000.0)


def make_rotate() -> list[float]:
    """Mechanical chirp with a soft airy edge."""
    count = int(.095 * SR)
    body = sine_sweep(count, 420.0, 1240.0, .045, .045, (1.0, .38, .12))
    air = noise(count, random.Random(0x402))
    out = [body[i] + .075 * air[i] * math.exp(-(i / SR) / .018) for i in range(count)]
    return highpass(lowpass(out, 6200.0), 260.0)


def make_lock() -> list[float]:
    """Solid low thud, deliberately dry so repeated locks do not smear."""
    count = int(.13 * SR)
    out = [0.0] * count
    phase = 0.0
    for i in range(count):
        t = i / SR
        frequency = 96.0 + 54.0 * math.exp(-t / .025)
        phase = (phase + TAU * frequency / SR) % TAU
        out[i] = math.sin(phase) * math.exp(-t / .052)
        out[i] += .18 * math.sin(phase * 3.0) * math.exp(-t / .018)
    click = noise(count, random.Random(0x403))
    out = [out[i] + .12 * click[i] * math.exp(-(i / SR) / .006) for i in range(count)]
    return lowpass(out, 2600.0)


def make_clear() -> list[float]:
    """Bright ascending glass arpeggio with a shimmer tail."""
    count = int(.38 * SR)
    out = [0.0] * count
    notes = (76, 79, 83, 88)
    for index, note in enumerate(notes):
        start = int(index * .052 * SR)
        length = count - start
        for i in range(length):
            t = i / SR
            frequency = midi_hz(note)
            env = math.exp(-t / .17) * min(1.0, t / .002)
            out[start + i] += (.42 if index < 3 else .58) * (
                math.sin(TAU * frequency * t)
                + .30 * math.sin(TAU * frequency * 2.0 * t)) * env
    shimmer = noise(count, random.Random(0x404))
    shimmer = highpass(shimmer, 6800.0)
    for i in range(count):
        out[i] += .045 * shimmer[i] * math.exp(-(i / SR) / .20)
    return lowpass(out, 10500.0)


def make_tetris() -> list[float]:
    """Celebratory four-line hit: chord stab, sub drop and sparks."""
    count = int(.72 * SR)
    out = [0.0] * count
    chord = (57, 60, 64, 67, 72)
    for note in chord:
        frequency = midi_hz(note)
        for i in range(count):
            t = i / SR
            env = math.exp(-t / .30) * min(1.0, t / .003)
            out[i] += .15 * (math.sin(TAU * frequency * t)
                             + .26 * math.sin(TAU * frequency * 2.0 * t)) * env
    phase = 0.0
    for i in range(count):
        t = i / SR
        frequency = 78.0 + 30.0 * math.exp(-t / .055)
        phase = (phase + TAU * frequency / SR) % TAU
        out[i] += .42 * math.sin(phase) * math.exp(-t / .16)
    sparkle = noise(count, random.Random(0x405))
    sparkle = highpass(sparkle, 7600.0)
    for i in range(count):
        out[i] += .10 * sparkle[i] * math.exp(-(i / SR) / .16)
    out = lowpass(out, 11500.0)
    return out


def make_hard_drop() -> list[float]:
    """Fast falling whoosh followed by a compact impact."""
    count = int(.24 * SR)
    out = [0.0] * count
    whoosh = noise(count, random.Random(0x406))
    whoosh = lowpass(highpass(whoosh, 500.0), 5200.0)
    for i in range(count):
        t = i / SR
        env = min(1.0, t / .012) * (1.0 - min(1.0, t / .10))
        out[i] += .30 * whoosh[i] * env
    impact_start = int(.072 * SR)
    for i in range(impact_start, count):
        t = (i - impact_start) / SR
        phase = TAU * (88.0 * t - 26.0 * t * t)
        out[i] += .52 * math.sin(phase) * math.exp(-t / .070)
    return lowpass(out, 7200.0)


def make_hold() -> list[float]:
    """A quick two-note teleport blip."""
    count = int(.15 * SR)
    out = [0.0] * count
    for index, (start, note) in enumerate(((0.0, 72), (.045, 79))):
        offset = int(start * SR)
        frequency = midi_hz(note)
        for i in range(offset, count):
            t = (i - offset) / SR
            env = math.exp(-t / .045) * min(1.0, t / .002)
            out[i] += (.30 if index == 0 else .24) * math.sin(
                TAU * frequency * t) * env
    return lowpass(out, 9000.0)


def make_level() -> list[float]:
    """Short rising fanfare for a level-up."""
    count = int(.56 * SR)
    out = [0.0] * count
    notes = (69, 73, 76, 81)
    for index, note in enumerate(notes):
        offset = int(index * .075 * SR)
        frequency = midi_hz(note)
        for i in range(offset, count):
            t = (i - offset) / SR
            env = math.exp(-t / .18) * min(1.0, t / .002)
            out[i] += .22 * (math.sin(TAU * frequency * t)
                             + .22 * math.sin(TAU * frequency * 2.0 * t)) * env
    return lowpass(out, 9500.0)


def make_start() -> list[float]:
    """Polished arcade start chord."""
    count = int(.46 * SR)
    out = [0.0] * count
    for note in (57, 64, 69, 76):
        frequency = midi_hz(note)
        for i in range(count):
            t = i / SR
            env = math.exp(-t / .22) * min(1.0, t / .004)
            out[i] += .14 * (math.sin(TAU * frequency * t)
                             + .24 * math.sin(TAU * frequency * 2.0 * t)) * env
    return lowpass(out, 9000.0)


def make_game_over() -> list[float]:
    """Descending minor cadence with a soft noise tail."""
    count = int(1.0 * SR)
    out = [0.0] * count
    for index, note in enumerate((69, 65, 62, 57)):
        offset = int(index * .17 * SR)
        frequency = midi_hz(note)
        for i in range(offset, count):
            t = (i - offset) / SR
            env = math.exp(-t / .33) * min(1.0, t / .003)
            out[i] += .19 * (math.sin(TAU * frequency * t)
                             + .30 * math.sin(TAU * frequency * 2.0 * t)) * env
    tail = noise(count, random.Random(0x407))
    tail = lowpass(highpass(tail, 700.0), 3200.0)
    for i in range(count):
        out[i] += .025 * tail[i] * math.exp(-(i / SR) / .5)
    return lowpass(out, 6000.0)


# ---------------------------------------------------------------------------
# Music
# ---------------------------------------------------------------------------

# A minor synthwave progression.  Each entry is (bass root, chord tones).
PROGRESSION = [
    (45, (57, 60, 64, 67)),  # Am7
    (41, (53, 57, 60, 64)),  # Fmaj7
    (48, (60, 64, 67, 71)),  # Cmaj7
    (43, (55, 59, 62, 66)),  # G7
    (45, (57, 60, 64, 67)),
    (41, (53, 57, 60, 64)),
    (50, (62, 65, 69, 72)),  # Dm7
    (40, (52, 55, 59, 62)),  # Em7
    (45, (57, 60, 64, 67)),
    (41, (53, 57, 60, 64)),
    (48, (60, 64, 67, 71)),
    (43, (55, 59, 62, 66)),
    (50, (62, 65, 69, 72)),
    (40, (52, 55, 59, 62)),
    (41, (53, 57, 60, 64)),
    (43, (55, 59, 62, 66)),
]


def pad_voice(frequency: float, length: int) -> list[float]:
    out = [0.0] * length
    ph1 = ph2 = 0.0
    for i in range(length):
        t = i / MUSIC_SR
        ph1 = (ph1 + TAU * frequency * 1.003 / MUSIC_SR) % TAU
        ph2 = (ph2 + TAU * frequency * .997 / MUSIC_SR) % TAU
        attack = min(1.0, t / .28)
        release = min(1.0, max(0.0, (length / MUSIC_SR - t) / .35))
        wave = (math.sin(ph1) + .22 * math.sin(2 * ph1)
                + math.sin(ph2) + .18 * math.sin(2 * ph2))
        out[i] = wave * attack * release * .012
    return out


def bass_voice(frequency: float, length: int, velocity: float) -> list[float]:
    out = [0.0] * length
    phase = 0.0
    for i in range(length):
        t = i / MUSIC_SR
        phase = (phase + TAU * frequency / MUSIC_SR) % TAU
        wave = math.sin(phase) + .42 * math.sin(2 * phase) + .17 * math.sin(3 * phase)
        env = min(1.0, t / .004) * math.exp(-t / .13)
        release = min(1.0, max(0.0, (length / MUSIC_SR - t) / .02))
        out[i] = wave * env * release * velocity
    return lowpass(out, 850.0, MUSIC_SR)


def pluck_voice(frequency: float, length: int, velocity: float) -> list[float]:
    out = [0.0] * length
    phase = 0.0
    for i in range(length):
        t = i / MUSIC_SR
        phase = (phase + TAU * frequency / MUSIC_SR) % TAU
        wave = math.sin(phase) + .18 * math.sin(2 * phase) + .08 * math.sin(3 * phase)
        env = min(1.0, t / .002) * math.exp(-t / .095)
        out[i] = wave * env * velocity
    return lowpass(out, 6200.0, MUSIC_SR)


def kick_voice(rng: random.Random) -> list[float]:
    length = int(.42 * MUSIC_SR)
    out = [0.0] * length
    phase = 0.0
    for i in range(length):
        t = i / MUSIC_SR
        frequency = 46.0 + 92.0 * math.exp(-t / .045)
        phase = (phase + TAU * frequency / MUSIC_SR) % TAU
        out[i] = math.sin(phase) * math.exp(-t / .14) * min(1.0, t / .0015)
    click = rng.uniform(-1, 1)
    out[0] += click * .06
    return lowpass(out, 2500.0, MUSIC_SR)


def snare_voice(rng: random.Random) -> list[float]:
    length = int(.24 * MUSIC_SR)
    raw = highpass(noise(length, rng), 700.0, MUSIC_SR)
    out = [0.0] * length
    for i in range(length):
        t = i / MUSIC_SR
        out[i] = raw[i] * math.exp(-t / .075) * .48
        out[i] += .18 * math.sin(TAU * 185.0 * t) * math.exp(-t / .05)
    return out


def hat_voice(rng: random.Random, open_hat: bool = False) -> list[float]:
    length = int((.14 if open_hat else .045) * MUSIC_SR)
    raw = highpass(noise(length, rng), 6500.0, MUSIC_SR)
    out = [0.0] * length
    for i in range(length):
        t = i / MUSIC_SR
        out[i] = raw[i] * math.exp(-t / (.07 if open_hat else .014)) * .26
    return out


def render_music() -> array.array:
    rng = random.Random(0x7E7215)
    drums = array.array("d", [0.0]) * MUSIC_N
    bass = array.array("d", [0.0]) * MUSIC_N
    pad = array.array("d", [0.0]) * MUSIC_N
    arp = array.array("d", [0.0]) * MUSIC_N

    for bar, (root, chord) in enumerate(PROGRESSION):
        start_bar = bar * BAR
        breakdown = bar in (7, 8)
        for note in chord:
            wrap_add(pad, start_bar, pad_voice(midi_hz(note), BAR + int(.7 * MUSIC_SR)))
        for eighth in range(8):
            start = start_bar + eighth * EIGHTH
            note = root + (12 if eighth in (2, 6) else 0) + (7 if eighth in (3, 7) else 0)
            if breakdown and eighth % 2:
                continue
            wrap_add(bass, start, bass_voice(
                midi_hz(note), int((.30 if not breakdown else .62) * MUSIC_SR),
                .92 if eighth in (0, 4) else .70))
        pattern = (0, 1, 2, 3, 2, 1, 2, 3) if bar % 2 == 0 else (0, 2, 1, 3, 1, 2, 3, 2)
        for sixteenth in range(16):
            if sixteenth % 2 == 1 and sixteenth not in (3, 7, 11, 15):
                continue
            start = start_bar + sixteenth * SIXTEENTH
            note = chord[pattern[sixteenth % 8]] + (12 if sixteenth % 4 == 0 else 0)
            velocity = .32 if sixteenth % 4 else .46
            if breakdown:
                velocity *= .7
            wrap_add(arp, start, pluck_voice(midi_hz(note), int(.22 * MUSIC_SR), velocity))
        for beat in range(4):
            start = start_bar + beat * BEAT
            wrap_add(drums, start, kick_voice(rng), .78 if beat in (0, 2) else .30)
        for beat in (1, 3):
            start = start_bar + beat * BEAT
            wrap_add(drums, start, snare_voice(rng), .64)
        for eighth in range(8):
            start = start_bar + eighth * EIGHTH
            wrap_add(drums, start, hat_voice(rng, open_hat=eighth in (3, 7)),
                     .62 if eighth % 2 else .35)

    mix = array.array("d", [0.0]) * MUSIC_N
    for i in range(MUSIC_N):
        mix[i] = (pad[i] + bass[i] * 1.15 + arp[i] + drums[i] * .90)
    mix = periodic_lowpass(mix, 10500.0)
    peak = max(abs(v) for v in mix)
    gain = db_amp(-1.2) / peak
    for i in range(MUSIC_N):
        mix[i] = math.tanh(mix[i] * gain * 1.15) * .82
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
    fd, tmp_name = tempfile.mkstemp(prefix=".tetris_music_", suffix=".ogg", dir=RAW_DIR)
    os.close(fd)
    Path(tmp_name).unlink(missing_ok=True)
    try:
        command = [
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "s16le", "-ar", str(MUSIC_SR), "-ac", "1", "-i", "pipe:0",
            "-c:a", "libvorbis", "-q:a", "8",
            "-ar", str(MUSIC_SR), "-ac", "1",
            "-map_metadata", "-1", "-fflags", "+bitexact",
            "-flags:a", "+bitexact", "-threads", "1",
            "-f", "ogg", tmp_name,
        ]
        proc = subprocess.run(command, input=pcm.tobytes(), capture_output=True)
        if proc.returncode != 0:
            raise RuntimeError(proc.stderr.decode("utf-8", "replace"))
        (RAW_DIR / "tetris_music.ogg").write_bytes(
            fix_ogg_serial(Path(tmp_name).read_bytes()))
    finally:
        Path(tmp_name).unlink(missing_ok=True)


def main() -> int:
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    effects = [
        ("tetris_move.wav", make_move, -4.0, .006),
        ("tetris_rotate.wav", make_rotate, -3.2, .010),
        ("tetris_lock.wav", make_lock, -2.4, .030),
        ("tetris_clear.wav", make_clear, -2.0, .040),
        ("tetris_tetris.wav", make_tetris, -1.8, .090),
        ("tetris_hard_drop.wav", make_hard_drop, -2.5, .040),
        ("tetris_hold.wav", make_hold, -3.0, .020),
        ("tetris_level.wav", make_level, -2.4, .060),
        ("tetris_start.wav", make_start, -2.2, .060),
        ("tetris_game_over.wav", make_game_over, -2.6, .110),
    ]
    print("Synthesising neon Tetris audio")
    for name, builder, peak, fade in effects:
        out_name, duration = finish(name, builder(), peak, fade)
        print(f"  {out_name:28s} {duration:6.3f}s")
    print(f"  music: {BPM} BPM, {BARS} bars, {MUSIC_N / MUSIC_SR:.2f}s")
    encode_music(render_music())
    print("  tetris_music.ogg")
    print("Done.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
