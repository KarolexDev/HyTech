"""Check the HyTech sound assets.

- every SFX_* id in Ids.java has Server/Audio/SoundEvents/HyTech/<id>.json;
- every JSON there parses, uses only fields the server's SoundEvent codec knows, keeps values in
  the codec's ranges, and follows the block validators: ids ending in _Loop (AmbientSoundEventId)
  need a looping layer, the others (InteractionSoundEventId, code) must have none;
- every referenced file exists: ours under Common/, vanilla ones (and vanilla Parent / AudioCategory
  ids) in the game's Assets.zip;
- every OGG of ours decodes, is Vorbis, mono (the block validators require mono) and 48 kHz, and
  does not clip; loops have no click at the wrap;
- every hum has its 25 pitch steps, children of its event with only a pitch and a volume;
- prints the loudness of each event (file + layer Volume + event Volume) next to the target in
  make_sounds.py.

Usage (from the repo root, with the Playground venv):
    python -I tools/sounds/check_sounds.py [--assets PATH_TO_Assets.zip]
Exit status 1 if anything failed.
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.dont_write_bytecode = True  # no __pycache__ in the repo (python -I ignores PYTHONDONTWRITEBYTECODE)
import make_sounds as ms  # noqa: E402  (shared loudness and seam measurements, the target table)

ROOT = ms.ROOT
RES = os.path.join(ROOT, "src", "main", "resources")
IDS_JAVA = os.path.join(ROOT, "src", "main", "java", "com", "karolex", "hytech", "grid", "api", "Ids.java")
DEFAULT_ZIP = r"D:\Hytale Game Files\install\release\package\game\latest\Assets.zip"

EVENT_KEYS = {"$Comment", "Parent", "AudioCategory", "Layers", "Volume", "Pitch", "StartAttenuationDistance",
              "MaxDistance", "SpatialBlend", "MaxInstance", "PreventSoundInterruption", "StateBindings",
              "DuckingRules", "BypassDucking"}
LAYER_KEYS = {"Files", "Volume", "StartDelay", "FadeIn", "Looping", "Probability", "ProbabilityRerollDelay",
              "RandomSettings", "RoundRobinHistorySize"}
RANDOM_KEYS = {"MinVolume", "MaxVolume", "MinPitch", "MaxPitch", "MaxStartOffset"}
RANGES = {  # (min, max) as in the server's codec validators
    "Volume": (-100.0, 10.0), "Pitch": (-12.0, 12.0), "SpatialBlend": (0.0, 1.0), "MaxInstance": (1, 100),
    "StartAttenuationDistance": (0.0, 1e9), "MaxDistance": (0.0, 1e9),
    "RoundRobinHistorySize": (0, 32), "Probability": (0, 100), "StartDelay": (0.0, 1e9), "FadeIn": (0.0, 1e9),
    "MinVolume": (-100.0, 0.0), "MaxVolume": (0.0, 10.0), "MinPitch": (-12.0, 0.0), "MaxPitch": (0.0, 12.0),
    "MaxStartOffset": (0.0, 1e9),
}
WRAP_JUMP_MAX = 1.5    # seam step / 99.9th percentile of steps
WRAP_BURST_MAX = 2.0   # HF energy at the seam / 99.5th percentile elsewhere
WRAP_CLICK_MAX = -60.0  # hums only: dB of the seam above 2 kHz relative to the loop
LOUDNESS_TOL = 1.0     # LU between measured event loudness and the make_sounds target


class Report:
    def __init__(self) -> None:
        self.fails: list[str] = []
        self.warns: list[str] = []

    def fail(self, msg: str) -> None:
        self.fails.append(msg)
        print("FAIL  " + msg)

    def warn(self, msg: str) -> None:
        self.warns.append(msg)
        print("warn  " + msg)


def sfx_ids() -> dict[str, str]:
    with open(IDS_JAVA, encoding="utf-8") as fh:
        src = fh.read()
    return dict(re.findall(r'static\s+final\s+String\s+(SFX_\w+)\s*=\s*"([^"]+)"', src))


def check_ranges(obj: dict, keys: set[str], where: str, rep: Report) -> None:
    for k, v in obj.items():
        if k not in keys:
            rep.fail(f"{where}: unknown field '{k}'")
            continue
        if k in RANGES and isinstance(v, (int, float)) and not isinstance(v, bool):
            lo, hi = RANGES[k]
            if not lo <= v <= hi:
                rep.fail(f"{where}: {k} = {v} outside [{lo}, {hi}]")


def probe(path: str) -> dict:
    out = subprocess.run([shutil.which("ffprobe") or "ffprobe", "-v", "error", "-show_entries",
                          "stream=codec_name,channels,sample_rate:format=duration", "-of", "json", path],
                         capture_output=True, text=True, stdin=subprocess.DEVNULL)
    if out.returncode != 0:
        raise RuntimeError(out.stderr.strip() or "ffprobe failed")
    info = json.loads(out.stdout)
    st = info["streams"][0]
    return {"codec": st.get("codec_name"), "channels": int(st.get("channels", 0)),
            "rate": int(st.get("sample_rate", 0)), "duration": float(info["format"]["duration"])}


def decode(path: str) -> np.ndarray:
    out = subprocess.run([shutil.which("ffmpeg") or "ffmpeg", "-v", "error", "-i", path, "-f", "f32le", "-ac", "1",
                          "-ar", str(ms.SR), "-"], capture_output=True, stdin=subprocess.DEVNULL)
    if out.returncode != 0:
        raise RuntimeError(out.stderr.decode("utf-8", "replace").strip() or "ffmpeg decode failed")
    return np.frombuffer(out.stdout, dtype=np.float32).astype(np.float64)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--assets", default=os.environ.get("HYTALE_ASSETS_ZIP", DEFAULT_ZIP),
                    help="the game's Assets.zip, to verify references to vanilla files and ids")
    args = ap.parse_args()
    rep = Report()

    vanilla: set[str] | None = None
    vanilla_ids: dict[str, set[str]] = {"SoundEvents": set(), "AudioCategories": set()}
    if os.path.isfile(args.assets):
        with zipfile.ZipFile(args.assets) as z:
            vanilla = set(z.namelist())
        for n in vanilla:
            for kind in vanilla_ids:
                if n.startswith(f"Server/Audio/{kind}/") and n.endswith(".json"):
                    vanilla_ids[kind].add(os.path.splitext(os.path.basename(n))[0])
    else:
        rep.warn(f"Assets.zip not found at {args.assets}: references to vanilla assets are not verified")

    ids = sfx_ids()
    if not ids:
        rep.fail(f"no SFX_* constants found in {IDS_JAVA}")
    json_dir = ms.JSON_DIR
    ours_events = {os.path.splitext(os.path.basename(p))[0]
                   for p in glob.glob(os.path.join(RES, "Server", "Audio", "SoundEvents", "**", "*.json"), recursive=True)}
    ours_cats = {os.path.splitext(os.path.basename(p))[0]
                 for p in glob.glob(os.path.join(RES, "Server", "Audio", "AudioCategories", "**", "*.json"), recursive=True)}
    targets = {s.id: s for s in ms.SOUNDS}
    referenced: set[str] = set()
    decoded: dict[str, tuple[np.ndarray, dict]] = {}
    rows = []

    for const, sid in sorted(ids.items(), key=lambda kv: kv[1]):
        path = os.path.join(json_dir, sid + ".json")
        where = os.path.relpath(path, ROOT)
        if not os.path.isfile(path):
            rep.fail(f"{const} = {sid}: missing {where}")
            continue
        try:
            with open(path, encoding="utf-8") as fh:
                ev = json.load(fh)
        except (OSError, json.JSONDecodeError) as e:
            rep.fail(f"{where}: does not parse: {e}")
            continue
        check_ranges(ev, EVENT_KEYS, where, rep)
        parent = ev.get("Parent")
        if parent and parent not in ours_events and vanilla is not None and parent not in vanilla_ids["SoundEvents"]:
            rep.fail(f"{where}: Parent '{parent}' is not a known sound event")
        cat = ev.get("AudioCategory")
        if cat and cat not in ours_cats and vanilla is not None and cat not in vanilla_ids["AudioCategories"]:
            rep.fail(f"{where}: AudioCategory '{cat}' is not a known audio category")
        layers = ev.get("Layers")
        if not isinstance(layers, list) or not 1 <= len(layers) <= 8:
            rep.fail(f"{where}: Layers must be a list of 1..8 layers")
            continue
        want_loop = sid.endswith("_Loop") or sid in targets and targets[sid].steps
        looping = [bool(layer.get("Looping", False)) for layer in layers]
        if want_loop and not any(looping):
            rep.fail(f"{where}: an ambient loop needs at least one layer with \"Looping\": true")
        if not want_loop and any(looping):
            rep.fail(f"{where}: a one-shot must not have a looping layer")
        ev_vol = float(ev.get("Volume", 0.0))
        levels = []
        for li, layer in enumerate(layers):
            lw = f"{where} layer {li}"
            check_ranges(layer, LAYER_KEYS, lw, rep)
            check_ranges(layer.get("RandomSettings", {}), RANDOM_KEYS, lw + " RandomSettings", rep)
            files = layer.get("Files")
            if not isinstance(files, list) or not files:
                rep.fail(f"{lw}: Files must be a non-empty list")
                continue
            for f in files:
                if not (isinstance(f, str) and f.startswith("Sounds/") and f.endswith(".ogg")):
                    rep.fail(f"{lw}: '{f}' must be a path 'Sounds/...ogg' relative to Common/")
                    continue
                local = os.path.join(RES, "Common", *f.split("/"))
                if os.path.isfile(local):
                    referenced.add(os.path.normcase(os.path.abspath(local)))
                    if local not in decoded:
                        try:
                            decoded[local] = (decode(local), probe(local))
                        except RuntimeError as e:
                            rep.fail(f"{f}: does not decode: {e}")
                            continue
                    x, info = decoded[local]
                    if info["codec"] != "vorbis":
                        rep.fail(f"{f}: codec {info['codec']}, must be Ogg Vorbis")
                    if info["channels"] != 1:
                        rep.fail(f"{f}: {info['channels']} channels; block sound events must be mono")
                    if info["rate"] != ms.SR:
                        rep.fail(f"{f}: {info['rate']} Hz, expected {ms.SR} Hz like the newer vanilla sounds")
                    peak = float(np.max(np.abs(x))) if len(x) else 0.0
                    if peak >= 0.999:
                        rep.fail(f"{f}: clips (decoded peak {peak:.3f})")
                    if layer.get("Looping"):
                        jump, burst = ms.wrap_metrics(x)
                        tones = sid in targets and targets[sid].steps
                        if ms.wrap_click(x) > WRAP_CLICK_MAX if tones else jump > WRAP_JUMP_MAX or burst > WRAP_BURST_MAX:
                            rep.fail(f"{f}: click at the loop wrap (jump {jump:.2f}, HF burst {burst:.2f}, click {ms.wrap_click(x):.0f} dB)")
                    lev = ms.loudness(x, periodic=bool(layer.get("Looping")))
                    levels.append(lev + float(layer.get("Volume", 0.0)) + ev_vol)
                    rows.append((f.split("/")[-1], info["duration"], lev, 20 * np.log10(max(peak, 1e-9)),
                                 ms.wrap_metrics(x) if layer.get("Looping") else None))
                elif vanilla is not None and ("Common/" + f) in vanilla:
                    pass  # a vanilla file, referenced by path
                elif vanilla is None:
                    rep.warn(f"{lw}: '{f}' is not ours; cannot verify it without Assets.zip")
                else:
                    rep.fail(f"{lw}: '{f}' exists neither under Common/ nor in Assets.zip")
        if levels:
            eff = 10 * np.log10(np.mean(10 ** (np.array(levels) / 10)))
            t = targets.get(sid)
            note = ""
            if t is not None:
                note = f"target {t.target:6.1f}"
                if abs(eff - t.target) > LOUDNESS_TOL:
                    rep.warn(f"{sid}: event loudness {eff:.1f} LUFS differs from the make_sounds target {t.target:.1f}")
            print(f"ok    {sid:34s} event {eff:6.1f} LUFS  {note}  "
                  f"dist {ev.get('StartAttenuationDistance', 2)}-{ev.get('MaxDistance', 16)}  "
                  f"{'loop' if want_loop else 'one-shot'}")

    steps = {f"{s.id}_{i:02d}": ms.step_json(s, i) for s in ms.SOUNDS if s.steps for i in range(ms.STEPS)}
    for path in glob.glob(os.path.join(json_dir, "Hum", "*.json")):
        with open(path, encoding="utf-8") as fh:
            ev = json.load(fh)
        check_ranges(ev, EVENT_KEYS, os.path.relpath(path, ROOT), rep)
        if steps.pop(os.path.splitext(os.path.basename(path))[0], None) != ev:
            rep.fail(f"{os.path.relpath(path, ROOT)}: not what make_sounds.py writes")
    for sid in steps:
        rep.fail(f"{sid}: pitch step missing")

    for path in sorted(glob.glob(os.path.join(json_dir, "*.json"))):
        sid = os.path.splitext(os.path.basename(path))[0]
        if sid not in ids.values():
            rep.warn(f"{os.path.relpath(path, ROOT)}: not an SFX id in Ids.java")
    for path in sorted(glob.glob(os.path.join(ms.OGG_DIR, "*"))):
        if os.path.normcase(os.path.abspath(path)) not in referenced:
            rep.warn(f"{os.path.relpath(path, ROOT)}: not referenced by any sound event")

    print()
    print(f"{'file':26s} {'length':>7s} {'LUFS':>6s} {'peak':>6s}  wrap(jump, burst)")
    for name, dur, lev, pk, wrap in rows:
        w = f"{wrap[0]:.2f}, {wrap[1]:.2f}" if wrap else ""
        print(f"{name:26s} {dur:6.2f}s {lev:6.1f} {pk:6.1f}  {w}")
    print()
    print(f"{len(ids)} sound event ids, {len(rows)} files of ours checked: "
          f"{len(rep.fails)} failures, {len(rep.warns)} warnings")
    return 1 if rep.fails else 0


if __name__ == "__main__":
    sys.exit(main())
