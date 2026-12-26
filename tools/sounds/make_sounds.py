"""Synthesize the HyTech sound effects.

Every sound is built from numpy noise, sinusoids and filters with fixed seeds, so a run always
writes the same files. The script writes 32-bit float WAVs to a scratch folder, encodes them with
ffmpeg (libvorbis, mono, 48 kHz, 96 kbit/s, the hums at the best quality, like the game's own sounds) into
src/main/resources/Common/Sounds/HyTech/, and with --json also writes the SoundEvent JSON
files into src/main/resources/Server/Audio/SoundEvents/HyTech/.

Loudness: each event has a target loudness (LUFS, ITU-R BS.1770 integrated, measured on the file
plus the event's layer Volume), matched to comparable vanilla sounds. The file is normalized to
target - layer Volume, so the JSON keeps simple round volumes. Sounds shorter than 400 ms are
measured as if padded with silence to 400 ms (one gating block).

Loops are built on a period grid: every sinusoid and modulation has a whole number of cycles per
loop, noise is shaped by circular (FFT) filtering, and events near the end wrap around to the
start. The loops therefore have no seam at all; check_sounds.py measures the wrap anyway.

Usage (from the repo root, with the Playground venv):
    python -I tools/sounds/make_sounds.py [--json] [--wav-dir DIR] [--only NAME ...]
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import zlib
from dataclasses import dataclass
from typing import Callable

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, lfilter, sosfilt

SR = 48000
ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
OGG_DIR = os.path.join(ROOT, "src", "main", "resources", "Common", "Sounds", "HyTech")
JSON_DIR = os.path.join(ROOT, "src", "main", "resources", "Server", "Audio", "SoundEvents", "HyTech")
ASSET_PREFIX = "Sounds/HyTech/"  # file paths in SoundEvent JSON are relative to Common/
PEAK_CEILING_DB = -1.0


# =============================================================================== measurement
def k_weight(x: np.ndarray) -> np.ndarray:
    """ITU-R BS.1770 K-weighting filter, coefficients for 48 kHz."""
    b1 = [1.53512485958697, -2.69169618940638, 1.19839281085285]
    a1 = [1.0, -1.69065929318241, 0.73248077421585]
    b2 = [1.0, -2.0, 1.0]
    a2 = [1.0, -1.99004745483398, 0.99007225036621]
    return lfilter(b2, a2, lfilter(b1, a1, x))


def loudness(x: np.ndarray, periodic: bool = False) -> float:
    """Integrated loudness in LUFS (BS.1770-4 gating). A loop is measured over three periods."""
    x = np.asarray(x, dtype=np.float64)
    if periodic:
        x = np.tile(x, 3)
    block, hop = int(0.4 * SR), int(0.1 * SR)
    if len(x) < block:
        x = np.pad(x, (0, block - len(x)))
    y = k_weight(x) ** 2
    c = np.concatenate([[0.0], np.cumsum(y)])
    starts = np.arange(0, len(y) - block + 1, hop)
    z = (c[starts + block] - c[starts]) / block
    with np.errstate(divide="ignore"):
        lev = -0.691 + 10 * np.log10(z)
    gated = z[lev > -70]
    if len(gated) == 0:
        return float("-inf")
    rel = -0.691 + 10 * np.log10(np.mean(gated)) - 10
    gated = z[(lev > -70) & (lev > rel)]
    return float(-0.691 + 10 * np.log10(np.mean(gated)))


def wrap_metrics(x: np.ndarray) -> tuple[float, float]:
    """Seam check for a loop.

    jump: the first and second differences across the seam (step and kink), each divided by the
          99.9th percentile of the same differences inside the loop; the larger ratio is returned
          (below 1 means the seam looks like any other point of the loop).
    burst: high-passed (> 4 kHz) energy in a 2 ms window centred on the seam divided by the
          99.5th percentile of the same windows elsewhere (a codec or splice click shows up here).
    """
    x = np.asarray(x, dtype=np.float64)
    seam = np.concatenate([x[-3:], x[:3]])  # x[-1] | x[0] sits between seam[2] and seam[3]
    d1_in, d2_in = np.abs(np.diff(x)), np.abs(np.diff(x, 2))
    d1_seam = abs(seam[3] - seam[2])
    d2_seam = np.max(np.abs(np.diff(seam, 2))[1:3])  # the two second differences that straddle the seam
    jump = max(d1_seam / max(np.percentile(d1_in, 99.9), 1e-12),
               d2_seam / max(np.percentile(d2_in, 99.9), 1e-12))
    n = len(x)
    rolled = np.roll(x, n // 2)  # seam now sits between n//2 - 1 and n//2
    hp = butter(4, 4000, btype="highpass", fs=SR, output="sos")
    tiled = sosfilt(hp, np.tile(rolled, 2))[n:]  # second period: filter has settled
    w = int(0.002 * SR)
    e = np.convolve(tiled ** 2, np.ones(w) / w, mode="same")
    seam = e[n // 2]
    others = np.concatenate([e[: n // 2 - 4 * w], e[n // 2 + 4 * w:]])
    burst = seam / max(np.percentile(others, 99.5), 1e-20)
    return float(jump), float(burst)


def wrap_click(x: np.ndarray) -> float:
    """What the seam of a loop adds above 2 kHz (in 2 ms around it), in dB relative to the whole loop. For pure tones, where
    wrap_metrics compares the seam with next to nothing."""
    n, w = len(x), int(0.002 * SR)
    y = np.tile(np.roll(np.asarray(x, dtype=np.float64), n // 2), 2)
    y = sosfilt(butter(4, 2000, btype="highpass", fs=SR, output="sos"), y)[n:]
    return float(20 * np.log10(rms(y[n // 2 - w // 4: n // 2 + 3 * w // 4]) / rms(x) + 1e-12))


# =============================================================================== building blocks
def rms(x: np.ndarray) -> float:
    return float(np.sqrt(np.mean(np.square(x)))) or 1.0


def secs(n: int) -> np.ndarray:
    return np.arange(n) / SR


def seed_of(name: str) -> int:
    return zlib.crc32(name.encode("utf-8"))


# ---- frequency responses (magnitudes) for circular noise shaping
def mag_band(lo: float | None, hi: float | None, order: int = 2) -> Callable[[np.ndarray], np.ndarray]:
    def m(f: np.ndarray) -> np.ndarray:
        f = np.maximum(f, 1e-3)
        r = np.ones_like(f)
        if lo:
            r = r / np.sqrt(1 + (lo / f) ** (2 * order))
        if hi:
            r = r / np.sqrt(1 + (f / hi) ** (2 * order))
        return r
    return m


def mag_tilt(db_per_octave: float, ref: float = 1000.0) -> Callable[[np.ndarray], np.ndarray]:
    return lambda f: (np.maximum(f, 1.0) / ref) ** (db_per_octave / 6.0206)


def mag_peak(fc: float, q: float, gain_db: float) -> Callable[[np.ndarray], np.ndarray]:
    g = 10 ** (gain_db / 20) - 1
    return lambda f: 1 + g / (1 + ((f - fc) / (fc / (2 * q))) ** 2)


def mag_mul(*ms: Callable[[np.ndarray], np.ndarray]) -> Callable[[np.ndarray], np.ndarray]:
    def m(f: np.ndarray) -> np.ndarray:
        r = np.ones_like(f)
        for mm in ms:
            r = r * mm(f)
        return r
    return m


def pnoise(rng: np.random.Generator, n: int, mag: Callable[[np.ndarray], np.ndarray]) -> np.ndarray:
    """Periodic noise of n samples: white noise filtered circularly, unit RMS."""
    spec = np.fft.rfft(rng.standard_normal(n)) * mag(np.fft.rfftfreq(n, 1 / SR))
    spec[0] = 0
    y = np.fft.irfft(spec, n)
    return y / rms(y)


def plfo(rng: np.random.Generator, n: int, fmax: float, fmin: float = 0.0) -> np.ndarray:
    """Smooth periodic random modulation in [-1, 1] with components between fmin and fmax."""
    period = n / SR
    k = np.arange(max(1, int(np.ceil(fmin * period))), max(1, int(fmax * period)) + 1)
    spec = np.zeros(n // 2 + 1, dtype=complex)
    spec[k] = (rng.standard_normal(len(k)) + 1j * rng.standard_normal(len(k))) / np.sqrt(k)
    y = np.fft.irfft(spec, n)
    return y / np.max(np.abs(y))


def harmonics(n: int, f0: float, amps: np.ndarray, phases: np.ndarray) -> np.ndarray:
    """Sum of harmonics k*f0 (k = 1..len(amps)); periodic in n if f0 * n / SR is an integer."""
    t = secs(n)
    y = np.zeros(n)
    for k, (a, ph) in enumerate(zip(amps, phases), start=1):
        if a:
            y += a * np.sin(2 * np.pi * k * f0 * t + ph)
    return y


def add_at(buf: np.ndarray, ev: np.ndarray, start: int, wrap: bool) -> None:
    """Add event ev into buf at sample start; wrap around (loops) or clip at the end (one-shots)."""
    n = len(buf)
    if wrap:
        idx = (start + np.arange(len(ev))) % n
        np.add.at(buf, idx, ev)
    else:
        end = min(n, start + len(ev))
        if end > start:
            buf[start:end] += ev[: end - start]


# ---- time-domain events (used by one-shots, and placed circularly in loops)
def sos_bp(lo: float, hi: float, order: int = 2):
    return butter(order, [lo, hi], btype="bandpass", fs=SR, output="sos")


def sos_hp(f: float, order: int = 2):
    return butter(order, f, btype="highpass", fs=SR, output="sos")


def sos_lp(f: float, order: int = 2):
    return butter(order, f, btype="lowpass", fs=SR, output="sos")


def ring(f: float, decay: float, dur: float | None = None, amp: float = 1.0, glide: float = 0.0,
         attack: float = 0.0003) -> np.ndarray:
    """Exponentially damped sinusoid; glide = relative frequency change over 3 decay times."""
    dur = dur if dur is not None else 7 * decay
    n = int(dur * SR)
    t = secs(n)
    finst = f * (1 + glide * np.minimum(t / (3 * decay), 1.0))
    ph = 2 * np.pi * np.cumsum(finst) / SR
    env = np.exp(-t / decay) * (1 - np.exp(-t / attack))
    return amp * env * np.sin(ph)


def burst(rng: np.random.Generator, dur: float, decay: float, sos=None, amp: float = 1.0) -> np.ndarray:
    """Exponentially decaying noise burst, optionally filtered, peak-normalized to amp."""
    n = max(8, int(dur * SR))
    t = secs(n)
    y = rng.standard_normal(n) * np.exp(-t / decay)
    if sos is not None:
        y = sosfilt(sos, y)
    return amp * y / (np.max(np.abs(y)) + 1e-12)


def bubble(f0: float, decay: float, amp: float, rise: float) -> np.ndarray:
    """Minnaert-style bubble: damped sine whose pitch rises by 'rise' over its life."""
    dur = 5 * decay
    n = int(dur * SR)
    t = secs(n)
    f = f0 * (1 + rise * t / dur)
    ph = 2 * np.pi * np.cumsum(f) / SR
    env = np.exp(-t / decay) * np.sin(np.minimum(t / 0.0015, 1.0) * np.pi / 2) ** 2
    return amp * env * np.sin(ph)


def smoothstep(x: np.ndarray) -> np.ndarray:
    x = np.clip(x, 0, 1)
    return x * x * (3 - 2 * x)


def finish_oneshot(x: np.ndarray, fade: float = 0.015) -> np.ndarray:
    """Remove DC/rumble, start exactly at zero, fade the tail to zero."""
    x = sosfilt(sos_hp(25, 2), x)
    x[0] = 0.0
    nf = int(fade * SR)
    x[-nf:] *= np.cos(np.linspace(0, np.pi / 2, nf)) ** 2
    return x


def finish_loop(x: np.ndarray) -> np.ndarray:
    """Remove DC and sub-25 Hz content circularly (keeps the loop periodic)."""
    spec = np.fft.rfft(x)
    spec *= mag_band(25, None, 2)(np.fft.rfftfreq(len(x), 1 / SR))
    spec[0] = 0
    return np.fft.irfft(spec, len(x))


# =============================================================================== loops
def make_hum(variant: str, rng: np.random.Generator) -> np.ndarray:
    """Generator hum: a base tone with a few harmonics and nothing else, no noise. Each partial is a close pair that beats
    once in the loop, so that it lives a little. At nominal speed (50 Hz current) the game plays it 6 semitones higher:
    the base tones are then 150, 100 and 50 Hz, so machines of all sizes sound together in tune."""
    f0, amps = {
        "Small": (106.0, [1.0, 0.42, 0.20, 0.10, 0.05, 0.02]),
        "Medium": (70.75, [1.0, 0.62, 0.34, 0.20, 0.11, 0.06, 0.03]),
        "Large": (35.25, [0.75, 1.0, 0.72, 0.52, 0.30, 0.24, 0.15, 0.10, 0.06, 0.04, 0.02]),
    }[variant]
    n = int(4.0 * SR)  # 4 s loop: 0.25 Hz grid
    t = secs(n)
    y = np.zeros(n)
    for k, a in enumerate(amps, start=1):
        f = k * f0
        y += a * (np.sin(2 * np.pi * f * t + rng.uniform(0, 2 * np.pi)) + 0.10 * np.sin(2 * np.pi * (f + 0.25) * t + rng.uniform(0, 2 * np.pi)))
    return finish_loop(y * (1 + 0.03 * plfo(rng, n, 1.0)))


def make_transformer(rng: np.random.Generator) -> np.ndarray:
    """The hum of a transformer's core: twice the mains frequency and its harmonics, no crackle."""
    n = 4 * SR
    a = np.array([1.0, 0.5, 0.62, 0.22, 0.26, 0.1, 0.12, 0.05])
    hum = harmonics(n, 100.0, a, rng.uniform(0, 2 * np.pi, len(a)))
    return finish_loop(hum / rms(hum) * (1 + 0.08 * plfo(rng, n, 1.5)))


def make_high_voltage(rng: np.random.Generator) -> np.ndarray:
    """Corona near a high-voltage line: a thin 100 Hz buzz and a faint crackle that comes twice per period of the mains."""
    n = int(4.0 * SR)
    t = secs(n)
    k = np.arange(1, 31)
    buzz = harmonics(n, 100.0, k ** -0.6 * mag_band(220, 1600, 1)(k * 100.0), rng.uniform(0, 2 * np.pi, len(k)))
    buzz *= 1 + 0.12 * plfo(rng, n, 4.0)
    fizz = pnoise(rng, n, mag_band(2200, 6500, 2)) * ((1 + np.cos(2 * np.pi * 100 * t)) / 2) ** 3 * (1 + 0.5 * plfo(rng, n, 6.0))
    return finish_loop(buzz / rms(buzz) + 0.16 * fizz / rms(fizz))


def make_pump(rng: np.random.Generator) -> np.ndarray:
    """Piston pump: 3.5 strokes per second, each a soft thump, a valve clack and a water surge."""
    n = int(4.0 * SR)  # 14 strokes per loop
    t = secs(n)
    strokes = 14
    y = np.zeros(n)
    for i in range(strokes):
        s = int(round(i * n / strokes + rng.uniform(-0.003, 0.003) * SR))
        push = i % 2 == 0
        a = rng.uniform(0.9, 1.1) * (1.0 if push else 0.72)
        thump = ring(84 if push else 70, 0.055, 0.35, amp=a, glide=-0.35, attack=0.002)
        add_at(y, thump, s, wrap=True)
        # low-mid chuff so the stroke is still heard on small speakers that drop the thump
        add_at(y, burst(rng, 0.10, 0.025, sos_bp(140, 650), amp=0.45 * a), s, wrap=True)
        d = int((0.022 if push else 0.034) * SR)
        add_at(y, burst(rng, 0.05, 0.010, sos_bp(900, 2800), amp=0.30 * a), s + d, wrap=True)
        add_at(y, ring(rng.uniform(1500, 1800) if push else rng.uniform(1100, 1300), 0.018, 0.05, amp=0.12 * a),
               s + d, wrap=True)
        # water surge: band noise with a soft rise and fall
        m = int(0.38 * SR)
        tm = secs(m)
        env = np.sin(np.pi * np.minimum(tm / 0.05, 1) / 2) ** 2 * np.exp(-tm / 0.11)
        slosh = sosfilt(sos_bp(260, 1300), rng.standard_normal(m)) * env
        add_at(y, 0.55 * a * slosh / (np.max(np.abs(slosh)) + 1e-12), s + int(0.03 * SR), wrap=True)
        for _ in range(rng.integers(2, 4)):
            b = bubble(rng.uniform(380, 950), rng.uniform(0.015, 0.035), rng.uniform(0.06, 0.16),
                       rng.uniform(0.2, 0.6))
            add_at(y, b, s + int(rng.uniform(0.05, 0.22) * SR), wrap=True)
    # continuous bed: water moving in sync with the strokes, plus a low motor rumble
    surge = 1 + 0.7 * np.cos(2 * np.pi * 3.5 * t - 1.2)
    bed = pnoise(rng, n, mag_mul(mag_band(160, 1000, 2), mag_tilt(-2))) * surge
    rumble = pnoise(rng, n, mag_band(40, 160, 2)) * (1 + 0.4 * np.cos(2 * np.pi * 3.5 * t))
    y = y / rms(y) + 0.18 * bed / rms(bed) + 0.15 * rumble / rms(rumble)
    return finish_loop(y)


def make_buzz(rng: np.random.Generator) -> np.ndarray:
    """Overloaded bulb: a 120 Hz buzz rich in harmonics, an arc sizzle gated at the buzz rate,
    irregular flicker and sparse crackles."""
    n = int(3.0 * SR)  # 3 s loop: 1/3 Hz grid
    t = secs(n)
    f0 = 120.0
    k = np.arange(1, int(9000 / f0) + 1)
    env = mag_band(150, 3000, 1)(k * f0) * k ** -0.75 * np.where(k % 2 == 1, 1.0, 0.65)
    buzz = harmonics(n, f0, env, rng.uniform(0, 2 * np.pi, len(k)))
    buzz = np.tanh(1.2 * buzz / np.max(np.abs(buzz)))
    # irregular flicker plus two short sputters per loop
    flick = 1 + 0.12 * plfo(rng, n, 7.0)
    for c in rng.uniform(0, 3.0, 2):
        dist = np.minimum(np.abs(t - c), 3.0 - np.abs(t - c))  # circular distance
        flick *= 1 - 0.45 * np.exp(-(dist / 0.025) ** 2)
    buzz *= flick
    sizzle = pnoise(rng, n, mag_band(3500, 11000, 2)) * ((1 + np.cos(2 * np.pi * f0 * t)) / 2) ** 3
    sizzle *= 1 + 0.4 * plfo(rng, n, 5.0)
    crackle = np.zeros(n)
    for c in rng.uniform(0, n, 20).astype(int):
        ev = burst(rng, rng.uniform(0.001, 0.005), rng.uniform(0.0006, 0.0015), sos_hp(2000),
                   amp=float(np.exp(rng.normal(0, 0.5))))
        add_at(crackle, ev, c, wrap=True)
    y = buzz / rms(buzz) + 0.22 * sizzle / rms(sizzle) + 0.20 * crackle / rms(crackle)
    return finish_loop(y)


def make_water(level: str, rng: np.random.Generator) -> np.ndarray:
    """Water rushing in a pipe: three noise bands with their own slow gurgle modulation, a mild
    pipe resonance, and bubbles. High is louder, brighter and busier."""
    p = {
        "Low": dict(lo=110.0, hi=1000.0, split=(400.0, 1100.0), w=(1.0, 0.55, 0.15),
                    peaks=[(320, 2.5, 4.0), (720, 3.0, 3.0)], bubbles=26, bf=(250.0, 900.0),
                    bub=0.35, hiss=0.0),
        "High": dict(lo=140.0, hi=3800.0, split=(450.0, 1300.0), w=(1.0, 0.85, 0.50),
                     peaks=[(380, 2.5, 4.0), (900, 3.0, 3.0), (2100, 2.0, 2.0)], bubbles=100,
                     bf=(350.0, 2200.0), bub=0.45, hiss=0.18),
    }[level]
    n = int(4.0 * SR)
    res = mag_mul(*[mag_peak(fc, q, g) for fc, q, g in p["peaks"]])
    s1, s2 = p["split"]
    bands = [(p["lo"], s1, 2.0), (s1, s2, 3.0), (s2, p["hi"], 4.0)]
    rush = np.zeros(n)
    for (lo, hi, fm), w in zip(bands, p["w"]):
        b = pnoise(rng, n, mag_mul(mag_band(lo, hi, 2), res))
        rush += w * b * (1 + 0.45 * plfo(rng, n, fm, 0.25))
    bubbles = np.zeros(n)
    for _ in range(p["bubbles"]):
        f0 = float(np.exp(rng.uniform(np.log(p["bf"][0]), np.log(p["bf"][1]))))
        dec = rng.uniform(0.010, 0.035) * (500 / f0) ** 0.3
        ev = bubble(f0, dec, float(np.exp(rng.normal(0, 0.6))), rng.uniform(0.2, 0.8))
        add_at(bubbles, ev, int(rng.integers(0, n)), wrap=True)
    y = rush / rms(rush) + p["bub"] * bubbles / rms(bubbles)
    if p["hiss"]:
        hiss = pnoise(rng, n, mag_band(2500, 7000, 2)) * (1 + 0.5 * plfo(rng, n, 5.0))
        y += p["hiss"] * hiss / rms(hiss)
    return finish_loop(y)


def make_siren(rng: np.random.Generator) -> np.ndarray:
    """Hand-made mechanical siren: a chopped-air horn wailing up and down twice per loop, with the
    breath of the rotor and a tin horn resonance."""
    n = int(4.0 * SR)
    t = secs(n)
    f_mid, swing, wail = 560.0, 150.0, 0.5  # Hz; f_mid * 4 s and wail * 4 s are whole numbers
    ph = 2 * np.pi * f_mid * t - swing / wail * np.cos(2 * np.pi * wail * t)
    up = 0.5 + 0.5 * np.sin(2 * np.pi * wail * t)  # 0 at the lowest pitch, 1 at the highest
    y = sum(a * np.sin(k * ph + p0) for k, a, p0 in
            [(1, 1.0, 0.0), (2, 0.55, 0.7), (3, 0.42, 1.9), (4, 0.18, 0.3), (5, 0.12, 2.2), (6, 0.05, 1.0)])
    y = np.tanh(0.9 * y) * (0.72 + 0.28 * up) * (1 + 0.05 * plfo(rng, n, 9.0))
    spec = np.fft.rfft(y) * mag_mul(mag_band(260, 3200, 2), mag_peak(1150, 2.0, 4.0))(np.fft.rfftfreq(n, 1 / SR))
    y = np.fft.irfft(spec, n)
    breath = pnoise(rng, n, mag_band(500, 3500, 2)) * (0.5 + 0.5 * up) * (1 + 0.4 * np.sin(ph))
    rotor = pnoise(rng, n, mag_band(60, 260, 2))
    y = y / rms(y) + 0.10 * breath / rms(breath) + 0.10 * rotor / rms(rotor)
    return finish_loop(y)


def make_wind_turbine(rng: np.random.Generator) -> np.ndarray:
    """Three blades passing the pole (one soft swish per second), two creaks of the shaft and wind around the tower. The
    generator's hum is a sound of its own."""
    n = int(6.0 * SR)
    y = np.zeros(n)
    blades = 6
    for i in range(blades):
        s = int(i * n / blades + rng.uniform(-0.02, 0.02) * SR)
        m = int(1.1 * SR)
        x = np.arange(m) / m
        env = np.sin(np.pi * x ** 0.75) ** 2
        lo = sosfilt(sos_bp(160, 520), rng.standard_normal(m))
        hi = sosfilt(sos_bp(500, 1700), rng.standard_normal(m))
        # the swish brightens as the blade comes down past the pole
        sw = env * (lo / rms(lo) + 0.7 * smoothstep((x - 0.2) / 0.35) * smoothstep((0.95 - x) / 0.4) * hi / rms(hi))
        add_at(y, sw * (1.0 if i % 3 == 0 else rng.uniform(0.78, 0.92)), s, wrap=True)
    wind = pnoise(rng, n, mag_mul(mag_band(90, 700, 2), mag_tilt(-3))) * (1 + 0.35 * plfo(rng, n, 0.8))
    y = y / rms(y) + 0.35 * wind / rms(wind)
    for c in (0.31, 0.83):  # the shaft creaks a little
        add_at(y, 0.45 * creak(rng, rng.uniform(210, 260), 0.35), int(c * n), wrap=True)
    return finish_loop(y)


def creak(rng: np.random.Generator, f0: float, dur: float) -> np.ndarray:
    """Dry wood creak: stick-slip pulses with a wandering rate, ringing in the plank. Peak 1."""
    n = int(dur * SR)
    y = np.zeros(n)
    tt = 0.0
    modes = [f0 * r * rng.uniform(0.96, 1.04) for r in (1.0, 2.3, 3.9, 6.1)]
    while tt < dur * 0.85:
        x = tt / dur
        a = np.sin(np.pi * min(1.0, x / 0.85)) ** 0.8 * rng.uniform(0.7, 1.0)
        s = int(tt * SR)
        for f, g in zip(modes, (0.6, 1.0, 0.55, 0.25)):
            add_at(y, ring(f, 0.007, 0.04, amp=a * g), s, wrap=False)
        tt += rng.uniform(0.9, 1.1) / (46 + 60 * np.sin(np.pi * x) ** 2)
    y[-int(0.01 * SR):] *= np.linspace(1, 0, int(0.01 * SR))
    return y / np.max(np.abs(y))


def make_water_wheel(rng: np.random.Generator) -> np.ndarray:
    """Paddles slapping into the water, water running off them, a wooden thud per spoke and a
    creaking axle."""
    n = int(6.0 * SR)
    y = np.zeros(n)
    paddles = 8
    for i in range(paddles):
        s = int(i * n / paddles + rng.uniform(-0.03, 0.03) * SR)
        a = rng.uniform(0.8, 1.05)
        m = int(0.6 * SR)
        tm = secs(m)
        splash = sosfilt(sos_bp(300, 2600), rng.standard_normal(m))
        splash *= np.sin(np.pi / 2 * np.minimum(tm / 0.05, 1)) ** 2 * np.exp(-tm / 0.14)
        add_at(y, 0.65 * a * splash / np.max(np.abs(splash)), s, wrap=True)
        add_at(y, ring(rng.uniform(98, 112), 0.045, 0.25, amp=0.55 * a, glide=-0.2, attack=0.003), s, wrap=True)
        add_at(y, ring(rng.uniform(300, 345), 0.022, 0.12, amp=0.22 * a, attack=0.001), s + int(0.008 * SR), wrap=True)
        for _ in range(9):  # drops running off
            add_at(y, bubble(float(np.exp(rng.uniform(np.log(450), np.log(1900)))), rng.uniform(0.01, 0.03),
                             rng.uniform(0.05, 0.16), rng.uniform(0.3, 0.9)),
                   s + int(rng.uniform(0.06, 0.7) * SR), wrap=True)
    race = pnoise(rng, n, mag_mul(mag_band(200, 2200, 2), mag_tilt(-2))) * (1 + 0.3 * plfo(rng, n, 2.0, 0.2))
    y = y / rms(y) + 0.42 * race / rms(race)
    for c in (0.09, 0.58):
        add_at(y, 1.1 * creak(rng, rng.uniform(170, 215), rng.uniform(0.5, 0.65)), int(c * n), wrap=True)
    return finish_loop(y)


def make_engine(rng: np.random.Generator) -> np.ndarray:
    """Four-cylinder generator set in its canopy: soft low beats, one a little stronger each round, over the generator's
    hum. 18 beats per second here, 25 at nominal speed (6 semitones up)."""
    n = int(4.0 * SR)
    y = np.zeros(n)
    beats = 72
    for i in range(beats):
        s = int(round(i * n / beats + rng.uniform(-0.0006, 0.0006) * SR))
        a = (1.0, 0.82, 0.92, 0.78)[i % 4] * rng.uniform(0.96, 1.04)
        for f, d, g in ((54, 0.030, 1.0), (108, 0.022, 0.75), (198, 0.013, 0.45), (396, 0.007, 0.16)):
            add_at(y, ring(f, d, amp=g * a, attack=0.0025), s, wrap=True)
    hum = harmonics(n, 72.0, np.array([1.0, 0.6, 0.3, 0.15]), rng.uniform(0, 2 * np.pi, 4))
    return finish_loop(y / rms(y) + 0.45 * hum / rms(hum))


def make_tesla(rng: np.random.Generator) -> np.ndarray:
    """Tesla coil: a spark gap rattling at 100 Hz, long arcs that swell, tear and snap, and air
    crackling in between."""
    n = int(4.0 * SR)
    t = secs(n)
    arcs = np.zeros(n)
    env_all = np.full(n, 0.16)
    starts = np.arange(7) * n / 7
    for s0 in starts:
        dur = rng.uniform(0.22, 0.48)
        m = int(dur * SR)
        x = np.arange(m) / m
        env = np.minimum(x / 0.04, 1) * (1 - x) ** 0.6 * (0.75 + 0.25 * np.sin(2 * np.pi * rng.uniform(9, 16) * x * dur))
        s = int(s0 + rng.uniform(0, 0.09) * SR)
        add_at(env_all, env * rng.uniform(0.7, 1.0), s, wrap=True)
        add_at(arcs, burst(rng, 0.006, 0.0012, sos_hp(900), amp=1.0), s, wrap=True)  # it strikes
        add_at(arcs, ring(130, 0.02, 0.1, amp=0.5, glide=-0.3, attack=0.0008), s, wrap=True)
        for _ in range(int(60 * dur)):
            add_at(arcs, burst(rng, rng.uniform(0.001, 0.003), 0.0007, sos_hp(rng.uniform(1500, 3500)),
                               amp=rng.uniform(0.1, 0.5)), s + int(rng.uniform(0, dur) * SR), wrap=True)
    # every period of the gap is one short, slightly uneven spark
    gap = np.zeros(n)
    f0 = 100
    for i in range(4 * f0):
        s = int(i * n / (4 * f0) + rng.uniform(-0.0003, 0.0003) * SR)
        add_at(gap, burst(rng, 0.005, 0.0011, sos_bp(700, 6500), amp=rng.uniform(0.6, 1.0)), s, wrap=True)
    k = np.arange(1, 31)
    tone = harmonics(n, float(f0), k ** -0.7 * mag_band(180, 2200, 1)(k * f0), rng.uniform(0, 2 * np.pi, 30))
    hum = harmonics(n, 50.0, np.array([0.4, 1.0, 0.2, 0.35]), rng.uniform(0, 2 * np.pi, 4))
    y = (gap / rms(gap) + 0.55 * tone / rms(tone)) * env_all
    y = y / rms(y) + 0.45 * arcs / rms(arcs) + 0.16 * hum / rms(hum) * (1 + 0.1 * plfo(rng, n, 3.0))
    return finish_loop(1.2 * np.tanh(y / 3.2) * np.ones_like(t))


def make_crank(rng: np.random.Generator) -> np.ndarray:
    """Hand crank: a pawl ticking over a ratchet, faster on the down stroke, gears grinding and
    a wooden handle that creaks once per turn."""
    n = int(4.0 * SR)
    t = secs(n)
    turns, teeth = 4, 10
    y = np.zeros(n)
    for i in range(turns * teeth):
        u = i / teeth  # in turns
        tm = (u - 0.035 * np.sin(2 * np.pi * u)) * n / turns
        s = int(tm + rng.uniform(-0.002, 0.002) * SR)
        a = rng.uniform(0.75, 1.0)
        add_at(y, burst(rng, 0.004, 0.0009, sos_bp(900, 5200), amp=0.7 * a), s, wrap=True)
        add_at(y, ring(rng.uniform(1480, 1580), 0.012, 0.06, amp=0.4 * a), s, wrap=True)
        add_at(y, ring(rng.uniform(2650, 2800), 0.008, 0.04, amp=0.2 * a), s, wrap=True)
        add_at(y, ring(rng.uniform(330, 370), 0.016, 0.08, amp=0.35 * a, attack=0.0008), s, wrap=True)
    push = 0.6 + 0.4 * np.cos(2 * np.pi * t - 1.0)
    grind = pnoise(rng, n, mag_band(220, 1300, 2)) * push * (1 + 0.5 * np.cos(2 * np.pi * 40 * t))
    whirr = harmonics(n, 110.0, np.array([1.0, 0.6, 0.35, 0.2]), rng.uniform(0, 2 * np.pi, 4)) * push
    y = y / rms(y) + 0.45 * grind / rms(grind) + 0.25 * whirr / rms(whirr)
    for i in range(turns):
        add_at(y, rng.uniform(0.8, 1.2) * creak(rng, rng.uniform(300, 360), 0.22), int((i + 0.62) * n / turns), wrap=True)
    return finish_loop(y)


# =============================================================================== one-shots
def make_zap(rng: np.random.Generator) -> np.ndarray:
    """Sharp crack, then a decaying train of sparks over a short arc buzz (~0.45 s)."""
    n = int(0.45 * SR)
    y = np.zeros(n)
    t0 = int(0.003 * SR)
    add_at(y, burst(rng, 0.004, 0.0008, sos_hp(800), amp=0.7), t0, wrap=False)
    add_at(y, ring(95, 0.02, 0.12, amp=0.35, glide=-0.3, attack=0.001), t0, wrap=False)
    # sparks: inhomogeneous Poisson process, dense at first
    tt = 0.004
    while tt < 0.40:
        rate = 180 * np.exp(-tt / 0.09) + 14
        tt += rng.exponential(1 / rate)
        if tt >= 0.40:
            break
        lo = rng.uniform(1200, 3000)
        sos = sos_hp(lo) if rng.random() < 0.6 else sos_bp(lo, min(lo * 3, 12000))
        a = rng.uniform(0.25, 1.0) * np.exp(-tt / 0.14)
        add_at(y, burst(rng, rng.uniform(0.0004, 0.003), rng.uniform(0.0003, 0.001), sos, amp=a),
               int(tt * SR), wrap=False)
    # arc buzz underneath
    m = int(0.30 * SR)
    tm = secs(m)
    k = np.arange(1, 40)
    arc = harmonics(m, 120.0, k ** -0.8 * mag_band(200, 4000, 1)(k * 120.0), rng.uniform(0, 2 * np.pi, len(k)))
    arc *= (1 + 0.5 * sosfilt(sos_lp(60), rng.standard_normal(m)) * 3) * (1 - np.exp(-tm / 0.001)) * np.exp(-tm / 0.07)
    add_at(y, 0.35 * arc / np.max(np.abs(arc)), t0, wrap=False)
    return finish_oneshot(y, fade=0.03)


def make_burnout(rng: np.random.Generator) -> np.ndarray:
    """Filament sizzle that swells, then a small glass pop and a cooling tick (~1 s)."""
    n = int(1.05 * SR)
    t = secs(n)
    y = np.zeros(n)
    pop = rng.uniform(0.67, 0.73)
    # sizzle: bright noise with fast random flicker, swelling until the pop, then cut
    sizzle = sosfilt(sos_bp(2500, 11000), rng.standard_normal(n))
    flick = np.abs(sosfilt(sos_lp(45), rng.standard_normal(n)))
    flick /= np.max(flick)
    swell = 0.25 + 0.75 * smoothstep(t / pop)
    cut = np.clip(1 - (t - pop) / 0.03, 0, 1)
    sizzle *= (0.35 + 0.9 * flick) * swell * cut * (1 - np.exp(-t / 0.01))
    y += 0.38 * sizzle / np.max(np.abs(sizzle))
    # fine crackles riding on the sizzle
    tt = 0.02
    while tt < pop:
        tt += rng.exponential(1 / (40 + 110 * tt / pop))
        if tt >= pop:
            break
        add_at(y, burst(rng, rng.uniform(0.0005, 0.002), 0.0005, sos_hp(1800),
                        amp=rng.uniform(0.1, 0.35) * (0.4 + 0.6 * tt / pop)), int(tt * SR), wrap=False)
    # faint filament buzz rising with the sizzle
    k = np.arange(1, 25)
    fil = harmonics(n, 120.0, k ** -1.0, rng.uniform(0, 2 * np.pi, len(k))) * swell * cut
    y += 0.06 * fil / np.max(np.abs(fil))
    # the pop: soft low thump, bright click, a little glass tinkle
    ps = int(pop * SR)
    add_at(y, ring(170, 0.03, 0.18, amp=0.9, glide=-0.25, attack=0.0008), ps, wrap=False)
    add_at(y, burst(rng, 0.003, 0.0007, sos_hp(1000), amp=1.0), ps, wrap=False)
    add_at(y, burst(rng, 0.03, 0.006, sos_bp(300, 2000), amp=0.5), ps, wrap=False)  # the "pock" body
    for f, d, a in [(4300, 0.05, 0.10), (5900, 0.04, 0.08), (7400, 0.03, 0.06)]:
        add_at(y, ring(f * rng.uniform(0.97, 1.03), d, amp=a), ps + int(rng.uniform(0.002, 0.012) * SR), wrap=False)
    add_at(y, burst(rng, 0.002, 0.0005, sos_bp(1500, 6000), amp=0.08), ps + int(rng.uniform(0.15, 0.25) * SR), wrap=False)
    return finish_oneshot(y, fade=0.05)


def make_burst(rng: np.random.Generator) -> np.ndarray:
    """Pipe bursting: metal crack with ringing modes and a thud, then a water splash with spray
    and droplets (~1.1 s)."""
    n = int(1.1 * SR)
    t = secs(n)
    y = np.zeros(n)
    t0 = int(0.003 * SR)
    add_at(y, burst(rng, 0.005, 0.0012, sos_hp(300), amp=0.8), t0, wrap=False)
    fb = rng.uniform(380, 520)
    for r, d, a in zip([1, 2.756, 5.404, 8.933, 13.34], [0.30, 0.20, 0.13, 0.085, 0.055],
                       [0.30, 0.26, 0.20, 0.13, 0.08]):
        add_at(y, ring(fb * r * rng.uniform(0.985, 1.015), d, amp=a, attack=0.0002), t0, wrap=False)
    # tearing metal: a short granular crackle
    for _ in range(14):
        add_at(y, burst(rng, rng.uniform(0.0008, 0.002), 0.0005, sos_bp(1000, 5000), amp=rng.uniform(0.15, 0.45)),
               t0 + int(rng.uniform(0.002, 0.04) * SR), wrap=False)
    add_at(y, ring(65, 0.06, 0.35, amp=0.55, glide=-0.3, attack=0.0015), t0, wrap=False)
    # splash body
    s0 = int(0.008 * SR)
    m = n - s0
    tm = secs(m)
    body = sosfilt(sos_bp(250, 6000), rng.standard_normal(m))
    gurgle = 1 + 0.4 * sosfilt(sos_lp(18), rng.standard_normal(m)) * 4
    body *= np.sin(np.pi / 2 * np.minimum(tm / 0.012, 1)) ** 2 * np.exp(-tm / 0.28) * np.clip(gurgle, 0.2, 2)
    add_at(y, 0.55 * body / np.max(np.abs(body)), s0, wrap=False)
    spray = sosfilt(sos_hp(3000), rng.standard_normal(m)) * np.exp(-tm / 0.15) * (1 - np.exp(-tm / 0.005))
    add_at(y, 0.22 * spray / np.max(np.abs(spray)), s0, wrap=False)
    for _ in range(45):
        tt = min(0.02 + rng.exponential(0.22), 0.95)
        f0 = float(np.exp(rng.uniform(np.log(500), np.log(2800))))
        add_at(y, bubble(f0, rng.uniform(0.008, 0.03), rng.uniform(0.05, 0.25) * np.exp(-tt / 0.4), rng.uniform(0.3, 1.0)),
               int(tt * SR), wrap=False)
    return finish_oneshot(y, fade=0.06)


def make_valve(rng: np.random.Generator) -> np.ndarray:
    """A valve's handle turns within 0.4 s, as in its animation: metal gliding on a greased thread, quickest in the middle,
    a few soft detents, then it comes to rest with a dull tock. Nothing rings or squeaks."""
    n = int(0.5 * SR)
    y = np.zeros(n)
    m = int(0.37 * SR)
    x = np.arange(m) / m
    speed = np.sin(np.pi * x)
    glide = sosfilt(sos_bp(260, 1500), rng.standard_normal(m)) * speed ** 1.5
    add_at(y, 0.30 * glide / np.max(np.abs(glide)), 0, wrap=False)
    for c in (0.20, 0.36, 0.50, 0.64, 0.80):
        s, a = int((c + rng.uniform(-0.02, 0.02)) * m), rng.uniform(0.16, 0.26)
        add_at(y, burst(rng, 0.006, 0.0014, sos_bp(500, 2600), amp=a), s, wrap=False)
        add_at(y, ring(rng.uniform(520, 640), 0.007, amp=0.8 * a, attack=0.0008), s, wrap=False)
    s = int(0.375 * SR)
    add_at(y, burst(rng, 0.012, 0.003, sos_bp(300, 2200), amp=0.62), s, wrap=False)
    add_at(y, ring(rng.uniform(205, 235), 0.016, amp=0.55, attack=0.001), s, wrap=False)
    add_at(y, ring(rng.uniform(820, 920), 0.008, amp=0.25), s, wrap=False)
    return finish_oneshot(y, fade=0.04)


def make_click(rng: np.random.Generator, on: bool | None = None, body: float = 1.0) -> np.ndarray:
    """One dry mechanical click, over within 60 ms: the spring lets go (a tiny tick), then the contact lands. On lands a
    little brighter and harder, off lower and softer; None is the detent of a dial. body: pitch of the case, smaller = heavier."""
    n = int(0.09 * SR)
    y = np.zeros(n)
    a = int(0.003 * SR)
    lift = {True: 1.12, False: 0.88, None: 1.0}[on] * body
    gap = {True: 0.011, False: 0.017, None: 0.005}[on] / body ** 0.5
    add_at(y, burst(rng, 0.002, 0.0003, sos_hp(1800), amp=0.28), a, wrap=False)
    b = a + int(gap * rng.uniform(0.9, 1.1) * SR)
    add_at(y, burst(rng, 0.004, 0.0007, sos_bp(600 * lift, 4600 * lift), amp=0.9), b, wrap=False)
    add_at(y, ring(rng.uniform(1650, 1800) * lift, 0.0035, amp=0.40), b, wrap=False)
    add_at(y, ring(rng.uniform(430, 480) * lift, 0.0060, amp=0.45, attack=0.0005), b, wrap=False)
    return finish_oneshot(y, fade=0.02)


def make_breaker(rng: np.random.Generator, on: bool) -> np.ndarray:
    """A breaker's lever thrown by hand: the click of a switch, only heavier, with the thud of the big contacts in their case."""
    n = int(0.16 * SR)
    y = np.zeros(n)
    click = make_click(rng, on, body=0.62)
    add_at(y, click / np.max(np.abs(click)), 0, wrap=False)
    b = int((0.019 if on else 0.027) * SR)
    add_at(y, ring(150 if on else 125, 0.016, amp=0.70, glide=-0.2, attack=0.001), b, wrap=False)
    add_at(y, burst(rng, 0.014, 0.0035, sos_bp(250, 1600), amp=0.55), b, wrap=False)
    add_at(y, ring(rng.uniform(300, 330), 0.010, amp=0.35, attack=0.0008), b, wrap=False)
    return finish_oneshot(y, fade=0.04)


def make_trip(rng: np.random.Generator) -> np.ndarray:
    """Breaker trip: a spring snap with a short metallic ping, then a heavier clack and a small
    bounce (~0.38 s)."""
    n = int(0.38 * SR)
    y = np.zeros(n)
    a = int(0.004 * SR)
    add_at(y, burst(rng, 0.003, 0.0006, sos_hp(500), amp=1.0), a, wrap=False)
    add_at(y, ring(rng.uniform(2800, 3000), 0.045, amp=0.22, glide=-0.04), a, wrap=False)
    add_at(y, ring(rng.uniform(4600, 4800), 0.03, amp=0.15), a, wrap=False)
    b = a + int(rng.uniform(0.05, 0.07) * SR)
    for off, g in [(0, 1.0), (int(rng.uniform(0.02, 0.03) * SR), 0.25)]:
        add_at(y, burst(rng, 0.006, 0.0012, sos_bp(400, 4000), amp=1.0 * g), b + off, wrap=False)
        add_at(y, ring(rng.uniform(1050, 1150), 0.02, amp=0.55 * g), b + off, wrap=False)
        add_at(y, ring(rng.uniform(1850, 1950), 0.015, amp=0.38 * g), b + off, wrap=False)
        add_at(y, ring(220, 0.03, amp=0.55 * g, attack=0.001), b + off, wrap=False)
    return finish_oneshot(y, fade=0.03)


def make_beep(rng: np.random.Generator) -> np.ndarray:
    """Soft 2 kHz beep, 80 ms with raised-cosine edges."""
    n = int(0.11 * SR)
    y = np.zeros(n)
    m = int(0.08 * SR)
    tm = secs(m)
    env = np.ones(m)
    na, nr = int(0.010 * SR), int(0.025 * SR)
    env[:na] = np.sin(np.linspace(0, np.pi / 2, na)) ** 2
    env[-nr:] = np.cos(np.linspace(0, np.pi / 2, nr)) ** 2
    tone = np.sin(2 * np.pi * 2000 * tm) + 0.04 * np.sin(2 * np.pi * 4000 * tm) + 0.01 * np.sin(2 * np.pi * 6000 * tm)
    add_at(y, 0.5 * tone * env, int(0.005 * SR), wrap=False)
    y[0] = 0.0
    return y


def make_wrench(rng: np.random.Generator) -> np.ndarray:
    """Wrench: the jaw bites, the nut gives with a short groan, then a firm iron clank (~0.5 s)."""
    n = int(0.55 * SR)
    y = np.zeros(n)
    a = int(0.004 * SR)
    add_at(y, burst(rng, 0.005, 0.001, sos_bp(700, 5000), amp=0.45), a, wrap=False)
    add_at(y, ring(rng.uniform(1900, 2100), 0.02, amp=0.2), a, wrap=False)
    # the nut turns: quick stick-slip pulses, slowing down
    tt, gap = 0.05, 0.010
    while tt < 0.21:
        g = rng.uniform(0.20, 0.32)
        add_at(y, ring(rng.uniform(620, 680), 0.008, 0.05, amp=g), int(tt * SR), wrap=False)
        add_at(y, burst(rng, 0.004, 0.001, sos_bp(900, 3500), amp=0.7 * g), int(tt * SR), wrap=False)
        gap *= 1.09
        tt += gap * rng.uniform(0.9, 1.1)
    c = int((tt + 0.015) * SR)
    f = rng.uniform(760, 840)
    for r, d, g in ((1, 0.06, 0.45), (2.31, 0.045, 0.32), (3.87, 0.03, 0.2), (5.6, 0.02, 0.1)):
        add_at(y, ring(f * r * rng.uniform(0.99, 1.01), d, amp=g), c, wrap=False)
    add_at(y, burst(rng, 0.008, 0.0016, sos_bp(400, 4500), amp=0.9), c, wrap=False)
    add_at(y, ring(165, 0.03, 0.18, amp=0.65, glide=-0.2, attack=0.001), c, wrap=False)
    return finish_oneshot(y, fade=0.05)


def make_cut(rng: np.random.Generator) -> np.ndarray:
    """Cutters: blades sliding together, the snap through the wire, the cut end springing away (~0.3 s)."""
    n = int(0.34 * SR)
    y = np.zeros(n)
    m = int(rng.uniform(0.060, 0.075) * SR)
    x = np.arange(m) / m
    slide = sosfilt(sos_bp(2200, 7500), rng.standard_normal(m)) * x ** 1.5
    add_at(y, 0.28 * slide / np.max(np.abs(slide)), int(0.003 * SR), wrap=False)
    s = int(0.003 * SR) + m
    add_at(y, burst(rng, 0.005, 0.0009, sos_hp(700), amp=1.0), s, wrap=False)
    add_at(y, burst(rng, 0.03, 0.006, sos_bp(350, 1800), amp=0.55), s, wrap=False)
    add_at(y, ring(rng.uniform(230, 260), 0.018, 0.1, amp=0.45, attack=0.0008), s, wrap=False)
    for f, d, g in ((rng.uniform(3000, 3300), 0.035, 0.2), (rng.uniform(4700, 5100), 0.025, 0.12)):  # blades ring
        add_at(y, ring(f, d, amp=g), s, wrap=False)
    twang = ring(rng.uniform(560, 660), 0.045, 0.2, amp=0.2, glide=0.18, attack=0.002)
    add_at(y, twang * (1 + 0.6 * np.sin(2 * np.pi * 38 * secs(len(twang)))), s + int(0.012 * SR), wrap=False)
    add_at(y, ring(rng.uniform(1500, 1700), 0.010, amp=0.25), s + int(0.055 * SR), wrap=False)  # handles meet
    add_at(y, burst(rng, 0.004, 0.001, sos_bp(600, 3500), amp=0.3), s + int(0.055 * SR), wrap=False)
    return finish_oneshot(y, fade=0.03)


def make_refuel(rng: np.random.Generator) -> np.ndarray:
    """Fuel into the fire box: a handful of lumps tumbling onto iron, the hatch falling shut and
    the fire flaring up (~1 s)."""
    n = int(1.05 * SR)
    y = np.zeros(n)
    tt = 0.01
    while tt < 0.40:
        a = rng.uniform(0.35, 1.0) * (1 - 0.8 * tt / 0.55)
        f = rng.uniform(380, 900)
        s = int(tt * SR)
        add_at(y, ring(f, 0.010, 0.06, amp=0.45 * a), s, wrap=False)  # dry lumps
        add_at(y, ring(f * 2.7, 0.006, 0.04, amp=0.25 * a), s, wrap=False)
        add_at(y, burst(rng, 0.012, 0.003, sos_bp(500, 4000), amp=0.5 * a), s, wrap=False)
        add_at(y, ring(rng.uniform(205, 225), 0.05, 0.25, amp=0.16 * a, attack=0.001), s, wrap=False)  # the box
        tt += rng.exponential(0.030) + 0.008
    c = int(rng.uniform(0.50, 0.54) * SR)
    f = rng.uniform(500, 560)
    for r, d, g in ((1, 0.09, 0.5), (2.76, 0.06, 0.32), (5.4, 0.035, 0.16)):  # hatch
        add_at(y, ring(f * r, d, amp=g), c, wrap=False)
    add_at(y, burst(rng, 0.008, 0.002, sos_bp(300, 4000), amp=0.95), c, wrap=False)
    add_at(y, ring(120, 0.04, 0.2, amp=0.6, glide=-0.2, attack=0.001), c, wrap=False)
    b = c + int(0.075 * SR)
    add_at(y, burst(rng, 0.006, 0.0015, sos_bp(400, 3500), amp=0.3), b, wrap=False)
    add_at(y, ring(f * 1.02, 0.04, amp=0.14), b, wrap=False)
    m = n - c
    tm = secs(m)
    fire = sosfilt(sos_bp(110, 750), rng.standard_normal(m)) * smoothstep(tm / 0.14) * np.exp(-tm / 0.17)
    add_at(y, 0.5 * fire / np.max(np.abs(fire)), c, wrap=False)
    return finish_oneshot(y, fade=0.08)


def make_leak(rng: np.random.Generator) -> np.ndarray:
    """Water spraying out of a cracked pipe under pressure (4.4 s): a steady hiss with a soft rush below,
    fading in and out so that a repeated one seems to go on."""
    n = int(4.4 * SR)
    t = secs(n)
    hiss = pnoise(rng, n, mag_mul(mag_band(1800, 9000, 2), mag_peak(3400, 2.0, 5.0))) * (1 + 0.18 * plfo(rng, n, 7.0))
    rush = pnoise(rng, n, mag_band(250, 1500, 2)) * (1 + 0.25 * plfo(rng, n, 3.0))
    y = 0.8 * hiss + 0.55 * rush
    for _ in range(26):  # drops that fall on the floor
        add_at(y, bubble(rng.uniform(700, 1900), rng.uniform(0.008, 0.02), rng.uniform(0.2, 0.6), rng.uniform(0.2, 0.6)),
               int(rng.uniform(0.2, 4.1) * SR), wrap=False)
    y *= np.sqrt(smoothstep(t / 0.4) * smoothstep((n / SR - t) / 0.4))
    return finish_oneshot(y)


def make_pipe_creak(rng: np.random.Generator) -> np.ndarray:
    """Steel under strain (~1.3 s): two or three low stick-slip groans and a dull knock in the pipe wall."""
    n = int(1.35 * SR)
    y = np.zeros(n)
    f = rng.uniform(105, 135)
    at = 0.02
    for k in range(int(rng.integers(2, 4))):
        dur = rng.uniform(0.22, 0.42)
        g = creak(rng, f * rng.uniform(0.9, 1.25), dur)
        g = sosfilt(sos_lp(1900), g)
        add_at(y, (0.9 - 0.2 * k) * g / np.max(np.abs(g)), int(at * SR), wrap=False)
        at += dur + rng.uniform(0.02, 0.12)
    k = int(min(at, 0.95) * SR)
    for r, d, g in ((1, 0.09, 0.8), (2.76, 0.05, 0.35), (5.4, 0.025, 0.12)):
        add_at(y, ring(rng.uniform(160, 180) * r, d, amp=g, attack=0.001), k, wrap=False)
    return finish_oneshot(y, fade=0.08)


# =============================================================================== the table
@dataclass
class Sfx:
    id: str                       # sound event id (Ids.java)
    files: list[str]              # OGG base names (variants)
    make: Callable[[np.random.Generator], np.ndarray]
    loop: bool
    target: float                 # effective loudness in LUFS: file + layer Volume
    start: float                  # StartAttenuationDistance (blocks)
    max: float                    # MaxDistance (blocks)
    max_instance: int
    pitch: tuple[float, float] = (0.0, 0.0)   # RandomSettings Min/MaxPitch (semitones)
    min_volume: float = 0.0                   # RandomSettings MinVolume (dB)
    loop_len: float = 4.0                     # loop period in seconds (loops only; checked)
    layer_volume: float | None = None         # layer Volume (dB); default -10 for loops, -4 otherwise
    design: str = ""
    steps: bool = False                       # one event per semitone, id + _00 .. _24 (see step_json)
    tones: bool = False                       # nothing but steady tones: needs encode_tones

    def __post_init__(self) -> None:
        if self.layer_volume is None:
            self.layer_volume = -10.0 if self.loop else -4.0

    @property
    def file_target(self) -> float:
        return self.target - self.layer_volume


SOUNDS: list[Sfx] = [
    Sfx("SFX_HyTech_Hum_Small", ["Hum_Small_Loop"], lambda r: make_hum("Small", r), True,
        -34.0, 3, 22, 6, layer_volume=0.0, steps=True, design="106 Hz and five harmonics"),
    Sfx("SFX_HyTech_Hum_Medium", ["Hum_Medium_Loop"], lambda r: make_hum("Medium", r), True,
        -30.0, 5, 32, 6, layer_volume=0.0, steps=True, design="70.75 Hz and six harmonics"),
    Sfx("SFX_HyTech_Hum_Large", ["Hum_Large_Loop"], lambda r: make_hum("Large", r), True,
        -26.0, 8, 48, 6, layer_volume=0.0, steps=True, design="35.25 Hz and ten harmonics, strongest at 70 Hz"),
    Sfx("SFX_HyTech_Hum_Engine", ["Hum_Engine_Loop"], make_engine, True,
        -27.0, 6, 40, 4, layer_volume=0.0, steps=True, design="18 soft beats per second of four cylinders, 72 Hz hum"),
    Sfx("SFX_HyTech_High_Voltage_Loop", ["High_Voltage_Loop"], make_high_voltage, True,
        -35.0, 3, 14, 3, layer_volume=2.0, design="thin 100 Hz buzz with a faint crackle"),
    Sfx("SFX_HyTech_Transformer_Loop", ["Transformer_Loop"], make_transformer, True,
        -33.0, 3, 14, 3, layer_volume=0.0, tones=True, design="iron core: 100 Hz with its harmonics, strongest at 100 and 300 Hz, slowly swelling"),
    Sfx("SFX_HyTech_Pump_Loop", ["Pump_Loop"], make_pump, True,
        -40.0, 3, 14, 6, pitch=(-1.0, 1.0), min_volume=-1.0,
        design="3.5 Hz piston thumps with valve clacks, water surges and bubbles"),
    Sfx("SFX_HyTech_Electric_Buzz_Loop", ["Electric_Buzz_Loop"], make_buzz, True,
        -41.0, 2, 12, 6, pitch=(-0.5, 0.5), min_volume=-1.0, loop_len=3.0,
        design="120 Hz harmonic buzz, arc sizzle gated at 120 Hz, flicker and crackles"),
    Sfx("SFX_HyTech_Water_Flow_Low_Loop", ["Water_Flow_Low_Loop"], lambda r: make_water("Low", r), True,
        -48.0, 2, 12, 8, pitch=(-2.0, 2.0), min_volume=-1.5,
        design="dark pipe rush (110-1000 Hz) with gurgle modulation, ~6 bubbles/s"),
    Sfx("SFX_HyTech_Water_Flow_High_Loop", ["Water_Flow_High_Loop"], lambda r: make_water("High", r), True,
        -42.0, 3, 14, 8, pitch=(-2.0, 2.0), min_volume=-1.5,
        design="bright pipe rush (140-3800 Hz) with spray hiss, ~25 bubbles/s"),
    Sfx("SFX_HyTech_Zap", ["Zap_01", "Zap_02", "Zap_03"], make_zap, False,
        -23.0, 6, 28, 6, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=2.0,
        design="sharp crack, decaying spark train, short 120 Hz arc buzz"),
    Sfx("SFX_HyTech_Burnout", ["Burnout_01", "Burnout_02"], make_burnout, False,
        -27.0, 5, 22, 6, pitch=(-1.5, 1.5), min_volume=-1.5,
        design="swelling filament sizzle, glass pop at ~0.7 s, cooling tick"),
    Sfx("SFX_HyTech_Burst", ["Burst_01", "Burst_02", "Burst_03"], make_burst, False,
        -21.0, 8, 36, 4, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=0.0,
        design="metal crack with pipe ringing and thud, water splash, spray and droplets"),
    Sfx("SFX_HyTech_Valve_Turn", ["Valve_Turn_01", "Valve_Turn_02", "Valve_Turn_03"], make_valve, False,
        -31.0, 4, 16, 4, pitch=(-0.7, 0.7), min_volume=-1.0,
        design="greased glide with soft detents for 0.37 s, dull tock at rest"),
    Sfx("SFX_HyTech_Switch_Click", ["Switch_Click_01", "Switch_Click_02", "Switch_Click_03"], make_click, False,
        -35.0, 3, 14, 6, pitch=(-0.5, 0.5), min_volume=-1.0, layer_volume=-2.0,
        design="one detent of a dial"),
    Sfx("SFX_HyTech_Switch_On", ["Switch_On_01", "Switch_On_02", "Switch_On_03"], lambda r: make_click(r, True), False,
        -32.5, 3, 14, 6, pitch=(-0.5, 0.5), min_volume=-1.0, layer_volume=-2.0,
        design="tick, 11 ms later a bright dry clack"),
    Sfx("SFX_HyTech_Switch_Off", ["Switch_Off_01", "Switch_Off_02", "Switch_Off_03"], lambda r: make_click(r, False), False,
        -33.5, 3, 14, 6, pitch=(-0.5, 0.5), min_volume=-1.0, layer_volume=-2.0,
        design="tick, 17 ms later a lower clack"),
    Sfx("SFX_HyTech_Button_On", ["Button_On_01", "Button_On_02"], lambda r: make_click(r, True, 1.35), False,
        -34.0, 3, 12, 6, pitch=(-0.5, 0.5), min_volume=-1.0, layer_volume=-2.0,
        design="small light click"),
    Sfx("SFX_HyTech_Button_Off", ["Button_Off_01", "Button_Off_02"], lambda r: make_click(r, False, 1.35), False,
        -36.0, 3, 12, 6, pitch=(-0.5, 0.5), min_volume=-1.0, layer_volume=-2.0,
        design="the same, lower and softer, as it springs back"),
    Sfx("SFX_HyTech_Breaker_On", ["Breaker_On_01", "Breaker_On_02", "Breaker_On_03"], lambda r: make_breaker(r, True), False,
        -27.0, 4, 18, 6, pitch=(-0.5, 0.5), min_volume=-1.0, layer_volume=-2.0,
        design="heavy click with a 150 Hz thud"),
    Sfx("SFX_HyTech_Breaker_Off", ["Breaker_Off_01", "Breaker_Off_02", "Breaker_Off_03"], lambda r: make_breaker(r, False), False,
        -28.0, 4, 18, 6, pitch=(-0.5, 0.5), min_volume=-1.0, layer_volume=-2.0,
        design="heavy click, lower, with a 125 Hz thud"),
    Sfx("SFX_HyTech_Breaker_Trip", ["Breaker_Trip_01", "Breaker_Trip_02", "Breaker_Trip_03"], make_trip, False,
        -25.0, 5, 20, 6, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=-2.0,
        design="spring snap with metallic ping, heavier clack ~60 ms later, small bounce"),
    Sfx("SFX_HyTech_Multimeter_Beep", ["Multimeter_Beep"], make_beep, False,
        -31.0, 2, 8, 2,
        design="soft 2 kHz sine, 80 ms, raised-cosine edges"),
    Sfx("SFX_HyTech_Siren_Loop", ["Siren_Loop"], make_siren, True,
        -31.0, 10, 48, 3, layer_volume=-6.0,
        design="mechanical siren, 410-710 Hz wail every 2 s, tin horn resonance, rotor breath"),
    Sfx("SFX_HyTech_Wind_Turbine_Loop", ["Wind_Turbine_Loop"], make_wind_turbine, True,
        -42.0, 6, 28, 4, pitch=(-1.0, 1.0), min_volume=-1.0, loop_len=6.0,
        design="one blade swish per second, wind, two shaft creaks"),
    Sfx("SFX_HyTech_Water_Wheel_Loop", ["Water_Wheel_Loop"], make_water_wheel, True,
        -40.0, 4, 20, 4, pitch=(-1.0, 1.0), min_volume=-1.0, loop_len=6.0,
        design="paddle splashes with wooden thuds (1.33 per second), run-off drops, axle creaks"),
    Sfx("SFX_HyTech_Tesla_Loop", ["Tesla_Loop"], make_tesla, True,
        -35.0, 5, 28, 4, pitch=(-0.7, 0.7), min_volume=-1.0,
        design="100 Hz spark gap, seven swelling arcs per loop with snaps and crackle"),
    Sfx("SFX_HyTech_Crank_Loop", ["Crank_Loop"], make_crank, True,
        -39.0, 3, 14, 4, pitch=(-0.7, 0.7), min_volume=-1.0,
        design="ratchet at 10 clicks per turn, one turn per second, gear grind, handle creak"),
    Sfx("SFX_HyTech_Wrench", ["Wrench_01", "Wrench_02", "Wrench_03"], make_wrench, False,
        -27.0, 4, 16, 4, pitch=(-1.5, 1.5), min_volume=-1.5,
        design="jaw bite, stick-slip nut, iron clank"),
    Sfx("SFX_HyTech_Cut", ["Cut_01", "Cut_02", "Cut_03"], make_cut, False,
        -27.0, 3, 14, 4, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=-2.0,
        design="blade slide, sharp snap, short wire twang"),
    Sfx("SFX_HyTech_Refuel", ["Refuel_01", "Refuel_02"], make_refuel, False,
        -27.0, 4, 16, 4, pitch=(-1.0, 1.0), min_volume=-1.5,
        design="lumps of fuel tumbling into an iron box, hatch clank, fire flaring up"),
    Sfx("SFX_HyTech_Leak", ["Leak_01", "Leak_02"], make_leak, False,  # one-shot: the world repeats it while the pipe leaks
        -38.0, 3, 18, 6, pitch=(-1.0, 1.0), min_volume=-1.5,
        design="steady spray hiss over a soft rush, drops on the floor, soft ends"),
    Sfx("SFX_HyTech_Pipe_Creak", ["Pipe_Creak_01", "Pipe_Creak_02", "Pipe_Creak_03"], make_pipe_creak, False,
        -32.0, 4, 20, 4, pitch=(-2.0, 2.0), min_volume=-2.0,
        design="low stick-slip groans of strained steel, dull knock"),
]


def event_json(s: Sfx) -> dict:
    """SoundEvent JSON in the vanilla layout (see Server/Audio/SoundEvents in Assets.zip)."""
    rnd: dict = {"MinPitch": s.pitch[0], "MaxPitch": s.pitch[1], "MinVolume": s.min_volume}
    layer: dict = {
        "Files": [ASSET_PREFIX + f + ".ogg" for f in s.files],
        "Volume": s.layer_volume,
        "RandomSettings": rnd,
    }
    if s.loop:
        rnd["MaxStartOffset"] = s.loop_len  # many emitters must not phase against each other
        layer["Looping"] = True
        if s.steps:
            layer["FadeIn"] = STEP_FADE
    elif len(s.files) > 1:
        layer["RoundRobinHistorySize"] = 1
    ev: dict = {
        "AudioCategory": "AudioCat_Ambient" if s.loop else "AudioCat_SFX",
        "Layers": [layer],
        "Volume": 0,
        "StartAttenuationDistance": s.start,
        "MaxDistance": s.max,
        "MaxInstance": s.max_instance,
    }
    if s.loop:
        ev["SpatialBlend"] = 0.5
    else:
        ev["PreventSoundInterruption"] = True
    return ev


STEPS = 25          # semitones -12 .. +12, all the pitch of an event may shift (MachineSounds.STEPS)
STEP_FADE = 0.35    # s; a new step fades in over the one before (MachineSounds.OVERLAP)
STEP_QUIETER = 8.0  # dB the slowest step is quieter than the fastest


def step_json(s: Sfx, step: int) -> dict:
    """The event of one pitch step: the client cannot bend a sound that plays, so every semitone is an event of its own."""
    return {"Parent": s.id, "Pitch": step - STEPS // 2, "Volume": round(STEP_QUIETER * (step / (STEPS - 1) - 1), 2)}


# =============================================================================== main
def encode_tones(x: np.ndarray, wav: str, ogg: str, tries: int = 40) -> float:
    """Encodes a loop of pure tones. Vorbis leaves a small step where the end meets the start, and nothing hides it there; so
    the loop is cut open at many places and the best one kept. Returns its wrap_click."""
    best = (0.0, 0)
    for i in range(tries + 1):
        cut = int(i * len(x) / (tries + 0.37)) if i < tries else best[1]
        wavfile.write(wav, SR, np.roll(x, -cut).astype(np.float32))
        encode(wav, ogg, "-q:a", "10")
        out = subprocess.run(["ffmpeg", "-v", "error", "-i", ogg, "-f", "f32le", "-"], capture_output=True, check=True, stdin=subprocess.DEVNULL)
        best = min(best, (wrap_click(np.frombuffer(out.stdout, dtype=np.float32)), cut))
    return best[0]


def encode(wav: str, ogg: str, *quality: str) -> None:
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        sys.exit("ffmpeg not found on PATH")
    subprocess.run([ffmpeg, "-v", "error", "-y", "-i", wav, "-c:a", "libvorbis", *(quality or ("-b:a", "96k")),
                    "-ar", str(SR), "-ac", "1", "-map_metadata", "-1",
                    "-fflags", "+bitexact", "-flags:a", "+bitexact", ogg],
                   check=True, stdin=subprocess.DEVNULL)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--wav-dir", default=os.path.join(ROOT, "build", "sounds-wav"),
                    help="scratch folder for the WAVs (default: build/sounds-wav)")
    ap.add_argument("--json", action="store_true", help="also (over)write the SoundEvent JSON files")
    ap.add_argument("--events", action="store_true", help="only write the SoundEvent JSON files, leave the OGGs alone (enough when only layer_volume and target moved together)")
    ap.add_argument("--only", nargs="*", help="only these OGG base names or event ids")
    args = ap.parse_args()

    os.makedirs(args.wav_dir, exist_ok=True)
    os.makedirs(OGG_DIR, exist_ok=True)
    failed = False
    for s in SOUNDS:
        if args.only and s.id not in args.only and not set(s.files) & set(args.only):
            continue
        for name in () if args.events else s.files:
            rng = np.random.default_rng(seed_of(name))
            x = np.asarray(s.make(rng), dtype=np.float64)
            if s.loop and len(x) != round(s.loop_len * SR):
                sys.exit(f"{name}: loop is {len(x) / SR} s but the table says {s.loop_len} s")
            lev = loudness(x, periodic=s.loop)
            x *= 10 ** ((s.file_target - lev) / 20)
            peak_db = 20 * np.log10(np.max(np.abs(x)))
            flag = ""
            if peak_db > PEAK_CEILING_DB:
                flag = "  <-- PEAK ABOVE CEILING"
                failed = True
            extra = ""
            if s.loop:
                jump, burst_ratio = wrap_metrics(x)
                extra = f"  wrap jump {jump:.2f} burst {burst_ratio:.2f}"
            wav = os.path.join(args.wav_dir, name + ".wav")
            ogg = os.path.join(OGG_DIR, name + ".ogg")
            if s.steps or s.tones:
                extra += f"  click {encode_tones(x, wav, ogg):.0f} dB"
            else:
                wavfile.write(wav, SR, x.astype(np.float32))
                encode(wav, ogg)
            print(f"{name:24s} {len(x) / SR:5.2f} s  file {loudness(x, s.loop):6.1f} LUFS"
                  f"  peak {peak_db:5.1f} dBFS  -> event {s.target:5.1f} LUFS{extra}{flag}")
        if args.json or args.events:
            os.makedirs(JSON_DIR, exist_ok=True)
            with open(os.path.join(JSON_DIR, s.id + ".json"), "w", encoding="utf-8", newline="\n") as fh:
                json.dump(event_json(s), fh, indent=2)
                fh.write("\n")
            for step in range(STEPS if s.steps else 0):
                os.makedirs(os.path.join(JSON_DIR, "Hum"), exist_ok=True)
                with open(os.path.join(JSON_DIR, "Hum", f"{s.id}_{step:02d}.json"), "w", encoding="utf-8", newline="\n") as fh:
                    json.dump(step_json(s, step), fh, indent=2)
                    fh.write("\n")
    if failed:
        print("ERROR: some sounds peak above the ceiling; lower their layer Volume or target.")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
