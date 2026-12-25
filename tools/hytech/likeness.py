"""Compares our pipes with the friend's: python tools/hytech/likeness.py [PICTURE.png]

For every part and side: mean colour, contrast (standard deviation of the brightness) and hue of his texels and of ours at
the same places, for all shapes he drew; then the same for the thin and the large pipe against his medium one. The
picture shows his models with his texture beside ours."""
import colorsys
import json
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech.base import read_png  # noqa: E402
from hytech.gaps import Shape, texel  # noqa: E402
from hytech.kit import COMMON, FACES, _frame, contact_sheet  # noqa: E402
from hytech.pipes import HIS, LUMA, SOURCE, his, kind_of, turn_of  # noqa: E402

FOLDER = os.path.join(COMMON, 'Blocks', 'HyTech', 'Pipe')
SHOWN = ('disconnected', 'Iflat', 'Ivert', 'Stubside', 'Lflat', 'Lup', 'Tflat', 'Tcurvedup', 'Xflat', 'fullyconnected')


def model(boxes):
    """His boxes as a .blockymodel."""
    def layout(x, y, mx, my, angle):
        return {'offset': {'x': x, 'y': y}, 'mirror': {'x': bool(mx), 'y': bool(my)}, 'angle': angle}
    return {'nodes': [{'name': 'Box', 'position': dict(zip('xyz', b['at'])), 'orientation': dict(zip('xyzw', map(float, turn_of(*np.array(b['turn'], float).T)))),
                       'shape': {'type': 'box', 'offset': dict.fromkeys('xyz', 0), 'stretch': dict.fromkeys('xyz', 1), 'settings': {'size': dict(zip('xyz', b['size']))},
                                 'textureLayout': {f: layout(*v) for f, v in b['faces'].items()}}} for b in boxes]}


def texels(name, img, prefix=''):
    """(part, side) -> (our texels, his at the same places) of the visible surface."""
    s, out = Shape(os.path.join(FOLDER, f'{prefix}pipe_{name}.blockymodel')), {}
    for i, lay in enumerate(s.lay):
        for f, (_, w, h) in lay.items():
            o, u, v, n = _frame(s.size[i], f)
            x, y = np.meshgrid((np.arange(w) + 0.5) / w, (np.arange(h) + 0.5) / h)
            st = np.stack([x.ravel(), y.ravel()], 1)
            p, n = (o + st[:, :1] * u + st[:, 1:] * v) @ s.R[i].T + s.T[i], s.R[i] @ n
            t, box, face, _, _ = s.hit(p + n * 3, np.tile(-n, (len(p), 1)))
            rgb, ok = his(name, p, n)
            ok = (ok if not prefix else np.full(len(p), True)) & (box == i) & (np.abs(t - 3) < 0.02)
            ours = texel(img, s.pixel(np.full(len(p), i), np.full(len(p), FACES.index(f)), st))[:, :3]
            a = out.setdefault((s.label[i].split('_')[0].replace('Neck', 'Pipe'), kind_of(f)), ([], []))
            a[0].append(ours[ok]), a[1].append(rgb[ok])
    return out


def row(a):
    m = a.mean(0)
    return f'{m[0]:5.0f}{m[1]:4.0f}{m[2]:4.0f}  contrast {(a @ LUMA).std():4.1f}  hue {colorsys.rgb_to_hsv(*m / 255)[0] * 360:3.0f}'


def main(argv):
    img, tables = read_png(os.path.join(FOLDER, 'Pipe_Texture.png')), []
    names = [n for n in HIS if not n.endswith('wheel') and os.path.exists(os.path.join(FOLDER, f'pipe_{n}.blockymodel'))]
    for prefix, sheet in (('', img), ('thin_', read_png(os.path.join(FOLDER, 'Pipe_Thin_Texture.png'))), ('large_', read_png(os.path.join(FOLDER, 'Pipe_Large_Texture.png')))):
        all_ = {}
        for n in names:
            for k, (a, b) in texels(n, sheet, prefix).items():
                x = all_.setdefault(k, ([], []))
                x[0].extend(a), x[1].extend(b)
        tables.append({k: [np.concatenate(z) for z in v] for k, v in all_.items() if sum(map(len, v[0]))})
    print(f'{len(names)} shapes, texels at the same places')
    for (part, side), (a, b) in sorted(tables[0].items()):
        d = np.abs(a - b).max(1)
        print(f'{part:7}{side:7} his {row(b)}   ours {row(a)}   the same {100 * (d < 2).mean():3.0f} %, mean difference {np.abs(a - b).mean():.1f}')
    for size, t in zip(('thin', 'large'), tables[1:]):
        for k, (a, _) in sorted(t.items()):
            if k in tables[0]:
                print(f'{k[0]:7}{k[1]:7} his {row(tables[0][k][1])}   {size:5}{row(a)}')
    if argv:
        cells, drawn = [], read_png(os.path.join(SOURCE, 'pipes.png'))
        for n in SHOWN:
            cells += [[(model(HIS[n]), drawn, (0, 0, 0), 0)], [(json.load(open(os.path.join(FOLDER, f'pipe_{n}.blockymodel'), encoding='utf-8')), img, (0, 0, 0), 0)]]
        contact_sheet(argv[0], cells, 420, 4)


if __name__ == '__main__':
    main(sys.argv[1:])
