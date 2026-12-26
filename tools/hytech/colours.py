"""Compares the blue steel of every block with the friend's pipe, at equal brightness: python tools/hytech/colours.py [limit]

In the game a turbine beside a pipe looked bluer although the average colours were close: only the light parts, where the sun
falls, differed. So the ratios red/blue and green/blue are compared for each step of brightness. Lists what is over the limit."""
import glob
import os
import sys

import numpy as np
from PIL import Image

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'src', 'main', 'resources', 'Common', 'Blocks', 'HyTech')
STEP, LOW, HIGH = 12, 52, 124


def steel(path):
    """(red/blue, green/blue, texels) of the bluish steel for each step of brightness."""
    a = np.asarray(Image.open(path).convert('RGBA')).reshape(-1, 4).astype(float)
    r, g, b = a[a[:, 3] > 200][:, :3].T + 1e-9
    blue = (b > r * 1.24) & (b < r * 1.75) & (g > r) & (g < b) & (g / b > 0.8)
    out = {}
    for lo in range(LOW, HIGH, STEP):
        k = blue & (g >= lo) & (g < lo + STEP)
        if k.sum() > 60:
            out[lo] = np.median(r[k] / b[k]), np.median(g[k] / b[k]), int(k.sum())
    return out


def main():
    limit = float(sys.argv[1]) if len(sys.argv) > 1 else 0.02
    pipe = steel(os.path.join(ROOT, 'Pipe', 'Pipe_Texture.png'))
    bad = 0
    for path in sorted(glob.glob(os.path.join(ROOT, '*', '*_Texture.png'))):
        mine = steel(path)
        if sum(v[2] for v in mine.values()) < 400:
            continue                                                # hardly any steel on it
        k = [b for b in mine if b in pipe]
        n = np.array([mine[b][2] for b in k], float)
        red, green = (abs(np.average([mine[b][c] - pipe[b][c] for b in k], weights=n)) for c in (0, 1))
        if max(red, green) > limit:
            bad += 1
            print(f'{os.path.basename(path)[:-12]}: off by {red:.3f} red/blue, {green:.3f} green/blue')
    print(f'{bad} textures differ from the pipe by more than {limit}')
    return bad


if __name__ == '__main__':
    sys.exit(1 if main() else 0)
