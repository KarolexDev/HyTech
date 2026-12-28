"""Measures the wear on painted faces beside the friend's pipe texture: python tools/hytech/wear.py [OUT.png]

A face's detail is its brightness minus its 5 x 5 median: scratches, dents and rubbed edges remain, soft shading goes.
Prints how much of a face stands out (in levels of 255) and writes both, enlarged, into one picture. Fails if wear makes a pixel of a
painted face differ from its surroundings by more than LIMIT: worn paint is soft, it must not catch the eye."""
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech.base import read_png, write_png  # noqa: E402
from hytech.paint import Canvas, enamel, plate, shell, smooth  # noqa: E402

PIPES = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'source', 'pipes.png')
FACES = [(19, 1, 24, 12), (52, 1, 24, 12), (5, 44, 24, 12), (38, 44, 24, 12), (19, 15, 24, 12), (38, 58, 24, 12)]  # his tubes, between the flanges


LIMIT = 14


def detail(img):
    y = img[..., :3].astype(float) @ (0.3, 0.59, 0.11)
    p = np.pad(y, 2, mode='edge')
    around = [p[2 + i:p.shape[0] - 2 + i, 2 + j:p.shape[1] - 2 + j] for i in range(-2, 3) for j in range(-2, 3)]
    return (y - np.median(around, 0))[2:-2, 2:-2]


def line(name, faces):
    d = np.concatenate([np.abs(detail(f)).ravel() for f in faces])
    print(f'{name:14s} mean {d.mean():.2f}  above 5: {(d > 5).mean() * 100:.1f} %  above 10: {(d > 10).mean() * 100:.1f} %  strongest percent {np.percentile(d, 99):.1f}')


def paints():
    """The strongest wear on each coat, over many faces of several sizes."""
    bad = 0
    for ramp, paint in (('beige', enamel('beige', 0.6)), ('safety', smooth('safety', 0.54)), ('char', plate('char', 0.44, False)), ('valve', smooth('valve', 0.52))):
        worst = []
        for i in range(60):
            pair = []
            for worn in (True, False):
                c = Canvas(*((12, 8), (24, 24), (48, 40))[i % 3], 'front', 2000 + i)
                paint(c)
                c.low = 2.0
                pair.append((c.scuff().rub() if worn else c).rgba(np.ones((c.h, c.w))))
            worst.append(np.abs(detail(pair[0]) - detail(pair[1])).ravel())
        worst = np.concatenate(worst)
        bad += worst.max() > LIMIT
        print(f'{ramp:14s} wear: strongest pixel {worst.max():.1f} (limit {LIMIT}), strongest percent {np.percentile(worst, 99):.1f}')
    return bad


def main(out=None):
    tex = read_png(PIPES)
    his = [tex[y:y + h, x:x + w] for x, y, w, h in FACES]
    ours, clean = [], []
    for i in range(36):
        for worn in (True, False):
            c = Canvas(24, 24, 'front', 1000 + i)
            (plate('iron', 0.54, False) if i % 2 else shell('iron', 0.56))(c)
            (ours if worn else clean).append((c.scuff() if worn else c).rgba(np.ones((c.h, c.w))))
    line("friend's pipes", his), line('ours', ours), line('ours, clean', clean)
    sheet = np.full((3 * 26 + 14, 6 * 26, 3), 90.0)
    for i, f in enumerate(his + ours[:18]):
        x, y = i % 6 * 26, 0 if i < 6 else 14 + (i // 6 - 1) * 26
        sheet[y:y + f.shape[0], x:x + f.shape[1]] = f[..., :3]
    if out:
        write_png(out, np.kron(sheet, np.ones((6, 6, 1))))
    bad = paints()
    print(f'{bad} coats with wear that is too strong')
    return int(bad > 0)


if __name__ == '__main__':
    sys.exit(main(*sys.argv[1:2]))
