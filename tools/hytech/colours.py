"""Compares the blue steel of every block with the friend's pipe, at equal brightness: python tools/hytech/colours.py [limit]

In the game a turbine beside a pipe looked bluer although the average colours were close: only the light parts, where the sun
falls, differed. So the ratios red/blue and green/blue are compared for each step of brightness. Lists what is over the limit."""
import glob
import os
import sys

import numpy as np
from PIL import Image

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'src', 'main', 'resources', 'Common', 'Blocks', 'HyTech')
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
STEP, LOW, HIGH = 12, 52, 124


def steel(path):
    """(red/blue, green/blue, texels) of the bluish steel for each step of brightness."""
    a = np.asarray(Image.open(path).convert('RGBA')).reshape(-1, 4).astype(float)
    r, g, b = a[a[:, 3] > 200][:, :3].T + 1e-9
    blue = (b > r * 1.24) & (b < r * 1.75) & (g > r * 1.1) & (g < b) & (g / b > 0.8)
    out = {}
    for lo in range(LOW, HIGH, STEP):
        k = blue & (g >= lo) & (g < lo + STEP)
        if k.sum() > 60:
            out[lo] = np.median(r[k] / b[k]), np.median(g[k] / b[k]), int(k.sum())
    return out


def seen(path, texture):
    """The blue steel of a model per direction (top, side, bottom): the median colour of its brighter half (without baked shadows)."""
    from hytech.gaps import Shape
    from hytech.kit import _frame
    a, shape, out = np.asarray(Image.open(texture).convert('RGBA')).astype(float), Shape(path), {}
    for i, lay in enumerate(shape.lay):
        for f, (l, w, h) in lay.items():
            up = (shape.R[i] @ _frame(shape.size[i], f)[3])[1]
            kind = 'top' if up > 0.9 else 'bottom' if up < -0.9 else 'side' if abs(up) < 0.1 else None
            x, y = int(l['offset']['x']), int(l['offset']['y'])
            if kind and l.get('angle', 0) == 0 and not any(l.get('mirror', {}).values()):
                out.setdefault(kind, []).append(a[y:y + h, x:x + w].reshape(-1, 4))
    result = {}
    for k, v in out.items():
        r, g, b, alpha = np.concatenate(v).T + 1e-9
        blue = (alpha > 200) & (b > r * 1.18) & (b < r * 1.85) & (g > r * 1.1) & (g < b) & (g / b > 0.76) & (g > 38)
        c = np.stack([r, g, b], 1)[blue]
        if len(c) > 300:
            light = c @ (0.3, 0.59, 0.11)
            result[k] = np.median(c[light >= np.median(light)], 0)
    return result


def blocks():
    """(block, model, texture) of every machine."""
    import json
    res = os.path.join(ROOT, '..', '..', '..')
    for p in sorted(glob.glob(os.path.join(res, 'Server', 'Item', 'Items', 'HyTech_*.json'))):
        bt = json.load(open(p, encoding='utf-8')).get('BlockType', {})
        if 'CustomModel' in bt and '/Pipe/' not in bt['CustomModel'] and '/Cable' not in bt['CustomModel']:     # black jackets are no steel
            yield os.path.basename(p)[7:-5], os.path.join(res, 'Common', bt['CustomModel']), os.path.join(res, 'Common', bt['CustomModelTexture'][0]['Texture'])


SHADED = {('Pump_Large', 'top'), ('Electric_Pump_Large', 'top')}     # their only blue tops lie in the shadow under the deck


def main():
    """1. every texture: the tint at each brightness. 2. every machine: how bright its walls and tops are beside the pipe's."""
    limit = float(sys.argv[1]) if len(sys.argv) > 1 else 0.03
    bad = 0
    pipe = steel(os.path.join(ROOT, 'Pipe', 'Pipe_Texture.png'))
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
    like = seen(os.path.join(ROOT, 'Pipe', 'pipe_Iflat.blockymodel'), os.path.join(ROOT, 'Pipe', 'Pipe_Texture.png'))
    for name, model, texture in blocks():
        for k, c in seen(model, texture).items():
            d = c - like[k] if k in like else np.zeros(3)
            if (name, k) in SHADED:
                continue
            if k != 'bottom' and np.abs(d).max() > 14:
                bad += 1
                print(f'{name}: its {k}s are off by {np.round(d).astype(int).tolist()} (red, green, blue)')
    print(f'{bad} blue surfaces differ from the pipe')
    return bad


if __name__ == '__main__':
    sys.exit(1 if main() else 0)
