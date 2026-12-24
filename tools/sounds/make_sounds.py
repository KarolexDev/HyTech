"""Synthesize the Hydrodynamics sound effects.

Every sound is built from numpy noise, sinusoids and filters with fixed seeds, so a run always
writes the same files. The script writes 32-bit float WAVs to a scratch folder, encodes them with
ffmpeg (libvorbis, mono, 48 kHz, 96 kbit/s like the game's own sounds) into
src/main/resources/Common/Sounds/Hydrodynamics/, and with --json also writes the SoundEvent JSON
files into src/main/resources/Server/Audio/SoundEvents/Hydrodynamics/.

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
OGG_DIR = os.path.join(ROOT, "src", "main", "resources", "Common", "Sounds", "Hydrodynamics")
JSON_DIR = os.path.join(ROOT, "src", "main", "resources", "Server", "Audio", "SoundEvents", "Hydrodynamics")
ASSET_PREFIX = "Sounds/Hydrodynamics/"  # file paths in SoundEvent JSON are relative to Common/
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
def make_generator(variant: str, rng: np.random.Generator) -> np.ndarray:
    """Turbine generator: rotor whir (band noise modulated at the shaft rate) plus electrical hum
    at twice the shaft rate with a few harmonics; Fast adds a faint slot whine."""
    p = {
        "Slow": dict(rot=22.5, harm=[1.0, 0.28, 0.10, 0.04], hum=0.45, whir=0.60, rumble=0.55,
                     brush=0.03, whine=0.0, am=0.45, bright=1300.0),
        "Normal": dict(rot=25.0, harm=[1.0, 0.85, 0.30, 0.18, 0.08, 0.04], hum=0.85, whir=0.55,
                       rumble=0.45, brush=0.05, whine=0.0, am=0.55, bright=1900.0),
        "Fast": dict(rot=35.0, harm=[1.0, 0.95, 0.40, 0.25, 0.12, 0.07, 0.04], hum=0.90, whir=0.65,
                     rumble=0.40, brush=0.07, whine=0.075, am=0.60, bright=2600.0),
    }[variant]
    n = int(4.0 * SR)  # 4 s loop: 0.25 Hz grid, every frequency below is a multiple of it
    t = secs(n)
    rot = p["rot"]
    f_hum = 2 * rot

    # electrical hum: harmonics, slight saturation (adds the odd partials that small speakers
    # can still reproduce), slow periodic wobble
    hum = harmonics(n, f_hum, np.array(p["harm"]), rng.uniform(0, 2 * np.pi, len(p["harm"])))
    hum = np.tanh(1.4 * hum / np.max(np.abs(hum)))
    hum *= 1 + 0.06 * plfo(rng, n, 1.5)

    # rotor whir: warm band noise, amplitude-modulated at the shaft rate and its 2nd harmonic
    whir = pnoise(rng, n, mag_mul(mag_band(180, p["bright"], 2), mag_tilt(-2.0)))
    am = 1 + p["am"] * np.cos(2 * np.pi * rot * t) + 0.3 * p["am"] * np.cos(2 * np.pi * 2 * rot * t + 1.1)
    whir *= np.maximum(am, 0.05) * (1 + 0.12 * plfo(rng, n, 1.0))

    # low rumble of the shaft and housing
    rumble = pnoise(rng, n, mag_band(35, 220, 2)) * (1 + 0.3 * np.cos(2 * np.pi * rot * t + 0.4))

    # brush/commutator hiss, gated at 8 segments per revolution
    brush = pnoise(rng, n, mag_band(3000, 9000, 2)) * (0.6 + 0.4 * np.cos(2 * np.pi * 8 * rot * t)) ** 2

    y = (p["hum"] * hum / rms(hum) + p["whir"] * whir / rms(whir)
         + p["rumble"] * rumble / rms(rumble) + p["brush"] * brush / rms(brush))

    if p["whine"]:
        f_w = 30 * rot  # slot harmonic: 1050 Hz at 35 Hz shaft speed
        ph = 2 * np.pi * f_w * t + (3.0 / 0.5) * np.sin(2 * np.pi * 0.5 * t)  # 3 Hz vibrato at 0.5 Hz
        whine = (np.sin(ph) + 0.25 * np.sin(2 * ph)) * (1 + 0.3 * plfo(rng, n, 0.75))
        y += p["whine"] * whine / rms(whine)
    return finish_loop(y)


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
    """Hand wheel turning: a short metal squeak with stick-slip grain over a rumble of threads,
    then a soft clunk as the valve seats (~0.55 s)."""
    n = int(0.55 * SR)
    y = np.zeros(n)
    s0 = int(0.02 * SR)
    length = rng.uniform(0.22, 0.30)
    m = int(length * SR)
    tm = secs(m)
    f0 = rng.uniform(520, 700)
    wobble = sosfilt(sos_lp(12), rng.standard_normal(m)) * 2
    f = f0 * (1 + 0.08 * np.sin(np.pi * tm / length) + 0.03 * wobble)
    ph = 2 * np.pi * np.cumsum(f) / SR
    sq = sum(k ** -1.2 * np.sin(k * ph) for k in range(1, 9))
    grab = 1 + 0.3 * np.sin(2 * np.pi * rng.uniform(30, 40) * tm)
    swell = np.abs(sosfilt(sos_lp(10), rng.standard_normal(m)))
    swell = 0.4 + swell / np.max(swell)
    sq *= np.sin(np.pi * tm / length) ** 0.7 * grab * swell
    sq = sosfilt(sos_bp(500, 5000), sq)
    sq = sosfilt(sos_lp(5000, 2), sq + 0.8 * sosfilt(sos_bp(1700, 2200, 1), sq))
    add_at(y, 0.30 * sq / np.max(np.abs(sq)), s0, wrap=False)
    threads = sosfilt(sos_bp(150, 900), rng.standard_normal(m)) * (0.6 + 0.4 * np.cos(2 * np.pi * 28 * tm))
    threads *= np.sin(np.pi * tm / length) ** 0.5
    add_at(y, 0.20 * threads / np.max(np.abs(threads)), s0, wrap=False)
    tc = s0 + m + int(0.03 * SR)
    add_at(y, ring(110, 0.04, 0.2, amp=0.8, glide=-0.2, attack=0.0015), tc, wrap=False)
    add_at(y, burst(rng, 0.03, 0.008, sos_bp(300, 1500), amp=0.6), tc, wrap=False)
    add_at(y, ring(rng.uniform(1250, 1450), 0.05, amp=0.12), tc, wrap=False)
    return finish_oneshot(y, fade=0.04)


def make_click(rng: np.random.Generator) -> np.ndarray:
    """Toggle switch: a light tick, then about 28 ms later the main clack (~0.13 s)."""
    n = int(0.13 * SR)
    y = np.zeros(n)
    a = int(0.004 * SR)
    add_at(y, burst(rng, 0.002, 0.0004, sos_hp(2000), amp=0.45), a, wrap=False)
    add_at(y, ring(rng.uniform(3000, 3600), 0.006, amp=0.30), a, wrap=False)
    add_at(y, ring(rng.uniform(4900, 5400), 0.003, amp=0.18), a, wrap=False)
    b = a + int(rng.uniform(0.022, 0.034) * SR)
    add_at(y, burst(rng, 0.004, 0.0008, sos_bp(700, 5000), amp=0.9), b, wrap=False)
    add_at(y, ring(rng.uniform(1600, 1900), 0.012, amp=0.55), b, wrap=False)
    add_at(y, ring(rng.uniform(2500, 2800), 0.008, amp=0.32), b, wrap=False)
    add_at(y, ring(rng.uniform(350, 410), 0.015, amp=0.35, attack=0.0008), b, wrap=False)
    return finish_oneshot(y, fade=0.02)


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

    def __post_init__(self) -> None:
        if self.layer_volume is None:
            self.layer_volume = -10.0 if self.loop else -4.0

    @property
    def file_target(self) -> float:
        return self.target - self.layer_volume


SOUNDS: list[Sfx] = [
    Sfx("SFX_Hydro_Generator_Slow_Loop", ["Generator_Slow_Loop"], lambda r: make_generator("Slow", r), True,
        -45.0, 3, 16, 4, design="22.5 Hz rotor whir, 45 Hz hum with weak harmonics, quiet"),
    Sfx("SFX_Hydro_Generator_Normal_Loop", ["Generator_Normal_Loop"], lambda r: make_generator("Normal", r), True,
        -41.0, 3, 16, 4, design="25 Hz rotor whir, clear 50/100 Hz hum, brush hiss"),
    Sfx("SFX_Hydro_Generator_Fast_Loop", ["Generator_Fast_Loop"], lambda r: make_generator("Fast", r), True,
        -38.0, 3, 16, 4, design="35 Hz rotor whir, 70/140 Hz hum, faint 1050 Hz slot whine"),
    Sfx("SFX_Hydro_Pump_Loop", ["Pump_Loop"], make_pump, True,
        -40.0, 3, 14, 6, pitch=(-1.0, 1.0), min_volume=-1.0,
        design="3.5 Hz piston thumps with valve clacks, water surges and bubbles"),
    Sfx("SFX_Hydro_Electric_Buzz_Loop", ["Electric_Buzz_Loop"], make_buzz, True,
        -41.0, 2, 12, 6, pitch=(-0.5, 0.5), min_volume=-1.0, loop_len=3.0,
        design="120 Hz harmonic buzz, arc sizzle gated at 120 Hz, flicker and crackles"),
    Sfx("SFX_Hydro_Water_Flow_Low_Loop", ["Water_Flow_Low_Loop"], lambda r: make_water("Low", r), True,
        -48.0, 2, 12, 8, pitch=(-2.0, 2.0), min_volume=-1.5,
        design="dark pipe rush (110-1000 Hz) with gurgle modulation, ~6 bubbles/s"),
    Sfx("SFX_Hydro_Water_Flow_High_Loop", ["Water_Flow_High_Loop"], lambda r: make_water("High", r), True,
        -42.0, 3, 14, 8, pitch=(-2.0, 2.0), min_volume=-1.5,
        design="bright pipe rush (140-3800 Hz) with spray hiss, ~25 bubbles/s"),
    Sfx("SFX_Hydro_Zap", ["Zap_01", "Zap_02", "Zap_03"], make_zap, False,
        -23.0, 6, 28, 6, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=2.0,
        design="sharp crack, decaying spark train, short 120 Hz arc buzz"),
    Sfx("SFX_Hydro_Burnout", ["Burnout_01", "Burnout_02"], make_burnout, False,
        -27.0, 5, 22, 6, pitch=(-1.5, 1.5), min_volume=-1.5,
        design="swelling filament sizzle, glass pop at ~0.7 s, cooling tick"),
    Sfx("SFX_Hydro_Burst", ["Burst_01", "Burst_02", "Burst_03"], make_burst, False,
        -21.0, 8, 36, 4, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=0.0,
        design="metal crack with pipe ringing and thud, water splash, spray and droplets"),
    Sfx("SFX_Hydro_Valve_Turn", ["Valve_Turn_01", "Valve_Turn_02", "Valve_Turn_03"], make_valve, False,
        -29.0, 4, 16, 4, pitch=(-1.5, 1.5), min_volume=-1.5,
        design="short stick-slip metal squeak over thread rumble, soft seating clunk"),
    Sfx("SFX_Hydro_Switch_Click", ["Switch_Click_01", "Switch_Click_02", "Switch_Click_03"], make_click, False,
        -29.0, 3, 14, 6, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=-2.0,
        design="light tick, then the main clack ~28 ms later"),
    Sfx("SFX_Hydro_Breaker_Trip", ["Breaker_Trip_01", "Breaker_Trip_02", "Breaker_Trip_03"], make_trip, False,
        -25.0, 5, 20, 6, pitch=(-1.5, 1.5), min_volume=-1.5, layer_volume=-2.0,
        design="spring snap with metallic ping, heavier clack ~60 ms later, small bounce"),
    Sfx("SFX_Hydro_Multimeter_Beep", ["Multimeter_Beep"], make_beep, False,
        -31.0, 2, 8, 2,
        design="soft 2 kHz sine, 80 ms, raised-cosine edges"),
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


# =============================================================================== main
def encode(wav: str, ogg: str) -> None:
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        sys.exit("ffmpeg not found on PATH")
    subprocess.run([ffmpeg, "-v", "error", "-y", "-i", wav, "-c:a", "libvorbis", "-b:a", "96k",
                    "-ar", str(SR), "-ac", "1", "-map_metadata", "-1",
                    "-fflags", "+bitexact", "-flags:a", "+bitexact", ogg],
                   check=True, stdin=subprocess.DEVNULL)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--wav-dir", default=os.path.join(ROOT, "build", "sounds-wav"),
                    help="scratch folder for the WAVs (default: build/sounds-wav)")
    ap.add_argument("--json", action="store_true", help="also (over)write the SoundEvent JSON files")
    ap.add_argument("--only", nargs="*", help="only these OGG base names or event ids")
    args = ap.parse_args()

    os.makedirs(args.wav_dir, exist_ok=True)
    os.makedirs(OGG_DIR, exist_ok=True)
    failed = False
    for s in SOUNDS:
        if args.only and s.id not in args.only and not set(s.files) & set(args.only):
            continue
        for name in s.files:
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
            wavfile.write(wav, SR, x.astype(np.float32))
            encode(wav, os.path.join(OGG_DIR, name + ".ogg"))
            print(f"{name:24s} {len(x) / SR:5.2f} s  file {loudness(x, s.loop):6.1f} LUFS"
                  f"  peak {peak_db:5.1f} dBFS  -> event {s.target:5.1f} LUFS{extra}{flag}")
        if args.json:
            os.makedirs(JSON_DIR, exist_ok=True)
            with open(os.path.join(JSON_DIR, s.id + ".json"), "w", encoding="utf-8", newline="\n") as fh:
                json.dump(event_json(s), fh, indent=2)
                fh.write("\n")
    if failed:
        print("ERROR: some sounds peak above the ceiling; lower their layer Volume or target.")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
