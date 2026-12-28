"""Steel pipes in three sizes, the medium one in other metals, their ruptured twins, and the inline pieces: valves,
check valve, gauge.

The medium pipe is the friend's: every texel of its skin is read off his own model of the same shape, at the same place
(tools/hytech/source: pipes.png is his texture, pipes.json his models). Where he drew nothing (the shape XTdown, a pipe
that goes on without a flange) pieces of his strips are copied, and so are the skins of the thin and the large pipe:
fit() keeps his edges, stretches only the soft light and shadow, and lays his scratches and spots on top at their own
size. The other metals are the same texels in other colours (METALS).

Every second joint has no flange: the straight shapes have the looks A, B and N (flange only at the low end, only at the
high end, none). There the pipe runs on to the cell's face with one common piece of paint, half of it on each side.

A ruptured pipe has the same shapes, burst open: a hole with a ragged outline cut out of the skin (with more texels per unit,
so that it is smooth), the wall inside, and petals of bent plate around it.
"""
import json
import math
import os
import zlib

import numpy as np

from .base import quat, read_png, write_png
from .emit import BRONZE, COPPER, FLANGED, GOLD, IDS, IRON, OPEN, ROCK, SHAPES, TAGS, Animation, chain, device, shape_state
from .kit import COMMON, FACES, Model, Sheet, _frame, animation, face_px, r5
from .paint import Canvas

VEC = {'W': (-1, 0, 0), 'E': (1, 0, 0), 'N': (0, 0, -1), 'S': (0, 0, 1), 'U': (0, 1, 0), 'D': (0, -1, 0)}
VEC = {k: np.array(v, float) for k, v in VEC.items()}
FACE = {'W': 'left', 'E': 'right', 'N': 'back', 'S': 'front', 'U': 'top', 'D': 'bottom'}
SIDE_OF = {v: k for k, v in FACE.items()}
FLANGE_NAME = {'W': 'Left', 'E': 'Right', 'N': 'Back', 'S': 'Front', 'U': 'Top', 'D': 'Bottom'}
OPP = dict(zip('WENSUD', 'EWSNDU'))
C = np.array([0, 16.0, 0])
SOURCE = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'source')
DRAWN = read_png(os.path.join(SOURCE, 'pipes.png'))[..., :3].astype(float)
HIS = json.load(open(os.path.join(SOURCE, 'pipes.json'), encoding='utf-8'))
LUMA = np.array((0.3, 0.59, 0.11))


class Size:
    """Half the thickness of the pipe, half the width and the depth of its flanges, in model units."""

    def __init__(self, name, h, f, t, his=False):
        self.name, self.h, self.f, self.t, self.his = name, h, f, t, his
        self.end = 16 - t       # where the flange begins


THIN, MEDIUM, LARGE = Size('Thin', 3, 5, 3), Size('Medium', 7, 9, 4, his=True), Size('Large', 14, 15.5, 4)


def cut(x, y, w, h, turned=False):
    """A piece of the friend's texture; turned: by 180 degrees (as his models lay the tops)."""
    a = DRAWN[y:y + h, x:x + w]
    return (a[::-1, ::-1] if turned else a).copy()


def frame_axes(face):
    """The world directions (letters) of right and down on a face."""
    _, u, v, _ = _frame((1, 1, 1), face)
    return tuple(next(k for k, d in VEC.items() if d @ w > 0.9) for w in (u, v))


def kind_of(face):
    return face if face in ('top', 'bottom') else 'side'


# ==================================================================== tiles
class Tile:
    """A piece of a sheet: colours, optionally with holes (alpha), and what the repaints need to know about it."""

    def __init__(self, img, alpha=None, **meta):
        self.img, self.alpha, self.meta, self.x, self.y = np.asarray(img, float), alpha, meta, 0, 0
        self.h, self.w = self.img.shape[:2]


class Spot:
    """A tile as a layout entry of kit's Model (its x and y are asked for when the JSON is written)."""

    def __init__(self, tile):
        self.tile = tile

    x = property(lambda self: self.tile.x)
    y = property(lambda self: self.tile.y)


class Skin(Sheet):
    """A sheet of tiles; equal tiles are stored once. Other colours of it are saved along."""

    def __init__(self, name, path):
        super().__init__(name, path)
        self.tiles, self.looks = {}, []

    def put(self, img, alpha=None, **meta):
        t = Tile(img, alpha, **meta)
        key = np.round(t.img).astype(np.uint8).tobytes(), t.img.shape, None if alpha is None else alpha.tobytes(), repr(sorted(meta.items()))
        return Spot(self.tiles.setdefault(key, t))

    def look(self, path, paint):
        """The same sheet repainted: paint(rgb, meta) -> rgb per tile."""
        v = Repaint(self, path, paint)
        self.looks.append(v)
        return v

    def picture(self, paint=None):
        img = np.zeros((self.size[1], self.size[0], 4), np.uint8)
        for t in self.tiles.values():
            rgb = paint(t.img.copy(), t.meta) if paint else t.img
            img[t.y:t.y + t.h, t.x:t.x + t.w, :3] = np.clip(np.round(rgb), 0, 255)
            img[t.y:t.y + t.h, t.x:t.x + t.w, 3] = 255 if t.alpha is None else np.where(t.alpha, 255, 0)
        return img

    def build(self):
        for m in self.models:
            m._paint()
        ts = sorted(self.tiles.values(), key=lambda t: (-t.h, -t.w))
        best = None
        for W in range(32, 513, 32):
            if W >= max(t.w for t in ts):
                pos, H = self._shelves(ts, W)
                H = (H + 31) // 32 * 32
                score = W * H * (1 + 0.15 * abs(math.log2(W / H)))
                if best is None or score < best[0]:
                    best = score, W, H, pos
        _, W, H, pos = best
        self.size = W, H
        for t, (t.x, t.y) in zip(ts, pos):
            pass
        self.image = self.picture()
        for v in self.looks:
            v.image = self.picture(v.paint)
        return self

    def save(self):
        super().save()
        for v in self.looks:
            write_png(os.path.join(COMMON, v.path), v.image)


class Repaint:
    def __init__(self, skin, path, paint):
        self.path, self.paint, self.image = path, paint, None


class Cut(Model):
    """A model whose box faces are Spots (or a painter of paint.py, painted without baked shadows)."""

    def box(self, *args, dense=1, **kw):
        """dense: texels per unit."""
        n = super().box(*args, **kw)
        n.dense = dense
        return n

    def _paint(self):
        if self.painted:
            return
        self.painted = True
        for n, _, _ in self._boxes():
            for f in FACES:
                p = n.paint.get(f, n.paint.get('all')) if isinstance(n.paint, dict) else n.paint
                if p is None:
                    continue
                if not isinstance(p, Spot):
                    w, h = face_px(np.array(n.size) * n.dense, f)
                    p = p.fitted(self.sheet, f, w, h) if hasattr(p, 'fitted') else painted(self.sheet, n.key, f, (w, h), p, n.dense == 1 and n.ao)
                n.layout[f] = p

    def to_json(self):
        j = super().to_json()

        def walk(nodes, out):
            for n, o in zip(nodes, out):
                if n.size and n.dense > 1:
                    px = [max(1, round(s * n.dense)) for s in n.size]
                    o['shape']['settings']['size'] = dict(zip('xyz', px))
                    o['shape']['stretch'] = {a: r5(s / p) for a, s, p in zip('xyz', n.size, px)}
                walk(n.children, o.get('children', []))
        walk([self.root], j['nodes'])
        return j


LIGHT = {'top': 0.13, 'bottom': -0.22}


def painted(skin, key, face, size, painter, shaded=True):
    """A tile made with a painter of paint.py, lit like the friend's paint: tops light, sides fading down, undersides dark."""
    c = Canvas(*size, face, zlib.crc32(repr((key, face, size)).encode()))
    painter(c)
    if shaded and not getattr(painter, 'plain', False):
        c.add(LIGHT.get(face, 0))
        if face not in LIGHT and not getattr(painter, 'even', False):
            c.gradient(0.05, -0.08)
    return skin.put(c.rgba(np.ones((size[1], size[0])))[..., :3], None if c.a.all() else c.a > 0, kind='paint')


# ==================================================================== copying his paint
def blur(a, r):
    """Soft average along the first axis, about r pixels wide."""
    k = np.exp(-0.5 * (np.arange(-3 * r, 3 * r + 1) / r) ** 2)
    p = np.pad(a, [(3 * r, 3 * r)] + [(0, 0)] * (a.ndim - 1), mode='edge')
    return np.stack([np.tensordot(k / k.sum(), p[i:i + len(k)], 1) for i in range(len(a))])


def fit_rows(a, n, border=2):
    """His piece with n rows: the border rows as they are, between them the light stretched and the details at their size."""
    if n == len(a):
        return a
    b = min(border, (n - 1) // 2)
    if b < 1 or n - 2 * b < 1 or len(a) < 2 * b + 3:
        return a[np.minimum(np.arange(n) * len(a) // n, len(a) - 1)]
    mid, m = a[b:-b], n - 2 * b
    low = blur(mid, 1)
    at = np.linspace(0, len(mid) - 1, m)
    i = np.minimum(at.astype(int), len(mid) - 2)
    f = (at - i).reshape(-1, *[1] * (a.ndim - 1))
    wide = low[i] * (1 - f) + low[i + 1] * f
    k = (np.arange(m) - (m - len(mid)) // 2) % (2 * len(mid) - 2)     # to and fro, his own piece in the middle
    return np.concatenate([a[:b], wide + (mid - low)[np.where(k < len(mid), k, 2 * len(mid) - 2 - k)], a[-b:]])


def fit(a, w, h, border=2):
    return fit_rows(fit_rows(a, h, border).transpose(1, 0, 2), w, border).transpose(1, 0, 2)


class Steel:
    """His valve block's paint, fitted to any box; tint darkens or lightens it."""

    def __init__(self, tint=1.0, border=2):
        self.tint, self.border = tint, border

    def fitted(self, sheet, face, w, h):
        return sheet.put(np.clip(fit(BLOCK[kind_of(face)], w, h, self.border) * self.tint, 0, 255), kind='housing')


BLOCK = {'side': cut(141, 18, 18, 18), 'top': cut(141, 0, 18, 18, True), 'bottom': cut(141, 36, 18, 18)[:, ::-1]}
STEEL, DARK = Steel(), Steel(0.72)

STRIPS = {}  # face class -> (his strip along the face's u axis, along its v axis), 24 long and 14 wide
STRIPS['side'] = cut(19, 14, 24, 14), cut(81, 4, 14, 24)
STRIPS['top'] = cut(19, 0, 24, 14, True), cut(19, 0, 24, 14, True).transpose(1, 0, 2)
STRIPS['bottom'] = cut(19, 28, 24, 14), cut(19, 28, 24, 14).transpose(1, 0, 2)
SECOND = {}  # another piece of his, for the paint that runs across a joint without a flange
SECOND['side'] = cut(58, 14, 8, 14), cut(111, 8, 14, 8)
SECOND['top'] = cut(58, 0, 8, 14, True), cut(58, 0, 8, 14, True).transpose(1, 0, 2)
SECOND['bottom'] = cut(58, 28, 8, 14), cut(58, 28, 8, 14).transpose(1, 0, 2)
CAPS = {'side': cut(67, 57, 14, 14), 'top': cut(143, 2, 14, 14, True), 'bottom': cut(143, 38, 14, 14)}



def _grain(kind):
    """(his mean colour, its brightness, the texels against their soft average) of his tube on one side."""
    a = STRIPS[kind][0][2:-2, 2:-2]
    low = blur(blur(a, 3).transpose(1, 0, 2), 3).transpose(1, 0, 2)
    mean = np.median(a, (0, 1))
    return mean, float(mean @ LUMA), (a / low) ** (0.55 if kind == 'top' else 0.8)   # calmer: a machine has larger faces than a tube


GRAIN = {k: _grain(k) for k in STRIPS}


def steel(c, rgb):
    """Every blue surface of the machines: `rgb` is what the painter made of the canvas c. Its light and shade stay, the colour and
    the strokes are his: at the brightness of his tube one gets his tube."""
    up = c.sky or 0.0
    share = {'top': max(0.0, up), 'bottom': max(0.0, -up)}
    share['side'] = 1 - share['top'] - share['bottom']
    out = 0
    for kind, k in share.items():
        if k > 1e-3:
            mean, bright, grain = GRAIN[kind]
            h, w = grain.shape[:2]
            y, x = np.arange(c.h) + c.h * 7 % (2 * h - 2), np.arange(c.w) + c.w * 5 % (2 * w - 2)   # to and fro, so that no seam shows
            y, x = np.abs((y + h - 1) % (2 * h - 2) - h + 1), np.abs((x + w - 1) % (2 * w - 2) - w + 1)
            out = out + k * (mean / bright)[None, None] * grain[y][:, x]
    light = rgb @ LUMA * (1 + 0.24 * share['top'])                   # his tops catch more light than the ramp gives
    tint = rgb / np.maximum(rgb @ LUMA, 1)[..., None]                     # deep shadows and glints keep the ramp's own hue
    k = np.clip(1.6 - np.abs(light - 100) / 60, 0, 1)[..., None]
    return np.clip(light[..., None] * (out * k + tint * (1 - k)), 0, 255)


def his(shape, points, normal):
    """The texels of his model of a shape at points of its surface: colours, and where he has a surface at all."""
    out, top = np.zeros((len(points), 3)), np.full(len(points), -0.4)
    for b in HIS.get(shape, []):
        R, T, size = np.array(b['turn'], float), np.array(b['at'], float), b['size']
        for face, (x, y, mx, my, angle) in b['faces'].items():
            o, u, v, n = _frame(size, face)
            if (R @ n) @ normal < 0.99:
                continue
            p = (points - T) @ R - o
            s, t, d = p @ u / (u @ u), p @ v / (v @ v), -(p @ n)
            on = (s > 0) & (s < 1) & (t > 0) & (t < 1) & (np.abs(d) < 0.4) & (-d > top)
            du, dv = (-1 if mx else 1, 0), (0, -1 if my else 1)
            for _ in range(angle // 90 % 4):
                du, dv = (-du[1], du[0]), (-dv[1], dv[0])
            w, h = face_px(size, face)
            s, t = s[on] * w, t[on] * h
            out[on] = DRAWN[np.floor(y + s * du[1] + t * dv[1]).astype(int), np.floor(x + s * du[0] + t * dv[0]).astype(int)]
            top[on] = -d[on]
    return out, top > -0.4


def on_face(box, face, k=1):
    """The middles of the texels of a box face, k per unit, as an array (rows, columns, xyz), and the face's normal."""
    lo, hi = (np.array(p, float) for p in box)
    w, h = (k * n for n in face_px(hi - lo, face))
    o, u, v, n = _frame(hi - lo, face)
    s, t = np.meshgrid((np.arange(w) + 0.5) / w, (np.arange(h) + 0.5) / h)
    return (lo + hi) / 2 + o + s[..., None] * u + t[..., None] * v, n


def strips(size, kind):
    """His two strips, fitted to a size: 2h wide, 32 long with the last texels repeated (they lie under the flange)."""
    a, b = STRIPS[kind]
    n, e = 2 * size.h, size.end
    i = np.clip(np.arange(32) - 16 + e, 0, 2 * e - 1)
    return fit(a, 2 * e, n)[:, i], fit(b, n, 2 * e)[i]


def cross(size, face, arms, through):
    """32 x 32 paint of one side of a shape: arms = the open directions in the face's own frame ('lrud'), through: the pipe
    also goes on towards the viewer, so this face shows only beside that neck."""
    kind, h = kind_of(face), size.h
    if not arms:
        img = np.zeros((32, 32, 3))
        img[16 - h:16 + h, 16 - h:16 + h] = fit(CAPS[kind], 2 * h, 2 * h)
        return img
    k = np.clip(np.arange(32) - 16 + h, 0, 2 * h - 1)
    a, b = strips(size, kind)
    along_u, along_v = a[k], b[:, k]                            # the border rows repeated outwards
    y, x = np.mgrid[0:32, 0:32] + 0.5 - 16

    def far(p, q, neg, pos):
        """Distance to the open half axes along p."""
        d = np.full(p.shape, 1e9)
        if neg:
            d = np.minimum(d, np.hypot(np.maximum(p, 0), q))
        if pos:
            d = np.minimum(d, np.hypot(np.minimum(p, 0), q))
        return d
    du, dv = far(x, y, 'l' in arms, 'r' in arms), far(y, x, 'u' in arms, 'd' in arms)
    w = 1.0 if dv.min() > 1e8 else 0.0 if du.min() > 1e8 else (dv ** 2 / (du ** 2 + dv ** 2 + 1e-9))[..., None]
    img = along_u * w + along_v * (1 - w)
    if through:  # contact shadow in the corner between two necks
        q = np.maximum(np.abs(x), np.abs(y)) - h
        img = img * np.select([q < 1, q < 2], [0.8, 0.9], 1.0)[..., None]
    return img


def heal(img, h, arms):
    """Where the paint of a neck does not go on in the paint of the pipe, the step in brightness is spread over four texels
    on both sides."""
    img = img.copy()
    for a, neg, pos in ((img, 'u', 'd'), (img.transpose(1, 0, 2), 'l', 'r')):
        for at, arm in ((16 - h, neg), (16 + h, pos)):
            if arm in arms:
                part = slice(16 - h, 16 + h)
                step = blur(a[at, part] - a[at - 1, part], 1) / 2
                if np.abs(step @ LUMA).mean() * 2 > 7:
                    for i, w in enumerate((0.9, 0.65, 0.4, 0.15)):
                        a[at - 1 - i, part] += step * w
                        a[at + i, part] -= step * w
    return np.clip(img, 0, 255)


def run_on(size, kind, img, upright, first, last):
    """The paint of a straight pipe (32 x 32) carried on to the cell's face where it has no flange (first: at the left or
    top, last: at the right or bottom): near the joint it blends into his second piece, half of which lies on each side."""
    a = (img.transpose(1, 0, 2) if upright else img).copy()
    p = SECOND[kind][upright]
    p = fit(p.transpose(1, 0, 2) if upright else p, 8, 2 * size.h)
    base = a[16 - size.h:16 + size.h]
    p = p + (base[:, 12:20].mean(1) - p.mean(1))[:, None]       # the same light on both pieces
    old, w = base.copy(), np.clip((np.arange(9) + 1.5) / 6, 0, 1)[None, :, None]
    if first:
        base[:, :9] = old[:, 14:5:-1] * (1 - w[:, ::-1]) + np.concatenate([p[:, 4:], p[:, 7:2:-1]], 1) * w[:, ::-1]
    if last:
        base[:, 23:] = old[:, 25:16:-1] * (1 - w) + np.concatenate([p[:, 5:0:-1], p[:, :4]], 1) * w
    return a.transpose(1, 0, 2) if upright else a


# ==================================================================== the shapes
def along(d, a, b, h):
    """Box corners: from a to b along direction d (0 = middle of the cell), half as wide as h across."""
    v = VEC[d]
    p, q, side = C + v * a, C + v * b, (1 - np.abs(v)) * h
    return np.minimum(p, q) - side, np.maximum(p, q) + side


def mouth(kind):
    """The large flange, 31 x 31: his plate, his mouth and his bolts, these also half way along each side. The mouth is
    small enough to hide behind the flange of a thin pipe."""
    small = his_flange('S' if kind == 'side' else kind[0].upper().replace('T', 'U').replace('B', 'D'), 18, 18)
    a = fit(BLOCK[kind], 31, 31)
    y, x = np.mgrid[0:17, 0:17] - 8.0
    w = np.clip((8.5 - np.maximum(np.abs(x), np.abs(y))) / 2, 0, 1)[..., None]
    i = np.minimum(np.arange(17) * 14 // 17, 13)
    a[7:24, 7:24] = a[7:24, 7:24] * (1 - w) + small[2:16, 2:16][i][:, i] * w
    bolt = small[:4, :4] - np.median(small[:4, :4], (0, 1))
    for j in (0, 13, 27):
        for k in (0, 13, 27):
            if (j, k) != (13, 13):
                a[j:j + 4, k:k + 4] += bolt[::-1 if j > 20 else 1, ::-1 if k > 20 else 1]
    return a


def his_flange(d, w, h, face=None):
    """A face of his flange on side d, fitted to w x h."""
    face = face or FACE[d]
    pts, n = on_face(along(d, 12, 16, 9), face)
    rgb, ok = his('fullyconnected', pts.reshape(-1, 3), n)
    assert ok.all(), (d, face)
    rgb = rgb.reshape(pts.shape)
    a = fit(rgb, w, h, 4 if min(rgb.shape[:2]) > 4 else 1)
    if w == h < 14:                      # too small for his mouth: the same one, only narrower
        y, x = np.abs(np.mgrid[0:h, 0:w] + 0.5 - w / 2)
        k = np.clip((w * 0.27 + 0.7 - np.maximum(np.maximum(x, y), (x + y) * 0.7)) / 1.4, 0, 1)[..., None]
        a = a * (1 - k) + np.array((13, 17, 20.0)) * k
    return a


def main_of(dirs):
    """The direction of the longest box of a shape: an axis that is open on both sides, else the first opening."""
    return next((d for d in 'EUS' if d in dirs and OPP[d] in dirs), dirs[0])


class Pipe:
    """Builds one shape into a model. ends: the open directions without a flange; burst: a Burst, or None."""

    def __init__(self, m, size, dirs, shape='', ends='', burst=None):
        self.m, self.size, self.dirs, self.shape, self.ends, self.burst = m, size, dirs, shape, ends, burst

    def build(self):
        h, dirs = self.size.h, self.dirs
        for d in dirs:
            if d not in self.ends:
                self.flange(d)
        main = main_of(dirs)
        first = -self.reach(OPP[main]) if OPP[main] in dirs else -h
        self.tube('Pipe', main, first, self.reach(main), end=first == -h)
        necks = [d for d in dirs if d not in (main, OPP[main])]
        for d in necks:
            if self.reach(d) > h:
                self.tube('Neck_' + d, d, h, self.reach(d))
        if necks and self.reach(main) > h and not (self.burst and self.burst.on == 'Pipe'):
            for d in [main] + [d for d in necks if not (OPP[d] in necks and d in 'WND') and not (self.burst and d == 'U')]:  # under every seam, so that no crack can open
                self.tube('Filler_' + d, d, -self.reach(OPP[d]) if OPP[d] in dirs else 0.1 - h, self.reach(d), inset=0.1)
        if self.burst:
            self.burst.petals(self.m, self.size)
            if self.burst.on == 'Flange':           # what one sees in the torn corners
                for x in (-1, 1):
                    m, lo, hi = self.m, C + (14.6 * x - 0.6, -12, 14.6 * x - 0.6), C + (14.6 * x + 0.6, 12, 14.6 * x + 0.6)
                    m.box('Inside', lo, hi, {f: m.sheet.put(inside(f, *face_px(hi - lo, f)) * 0.6, kind='inside') for f in FACES})
        return self.m

    def reach(self, d):
        """How far the pipe goes along an open direction: to its flange, or to the cell's face."""
        return 16 if d in self.ends else self.size.end

    def flange(self, d):
        s, e = self.size, self.size.end
        lo, hi = along(d, e, 16, s.f)
        if s.f > e:  # flanges of neighbouring sides cross in the corners: no two in one plane
            step = np.array((0, 0, 0.06) if d in 'WE' else (0, 0.06, 0) if d in 'NS' else (0.06, 0, 0))
            lo, hi = lo + step, hi - step
        paint, torn = {}, self.burst and self.burst.on == 'Flange'
        for f in FACES:
            k = SIDE_OF[f]
            pts, n = on_face((np.round(lo, 1), np.round(hi, 1)), f)
            kind = 'mouth' if k in (d, OPP[d]) else 'rim'
            if s.his:               # the same on every shape, so that both sides of a joint fit
                img = his('fullyconnected', pts.reshape(-1, 3), n)[0].reshape(pts.shape)
            elif kind == 'mouth' and s.f > 9:
                img = mouth(kind_of(f))
            else:
                img = his_flange(d, pts.shape[1], pts.shape[0], f)
            right, down = frame_axes(f)
            edge = {right: 'r', OPP[right]: 'l', OPP[down]: 'u', down: 'd'}.get(d, '')
            alpha = None if not torn or kind == 'mouth' else self.burst.whole(on_face((lo, hi), f)[0], n)
            paint[f] = self.m.sheet.put(img, None if alpha is None or alpha.all() else alpha, kind=kind, face=kind_of(f), edge=edge)
        self.m.box('Flange_' + FLANGE_NAME[d], lo, hi, paint).double = bool(torn)

    def paint(self, face, box, dense=1):
        """His paint for a face of a box of the shape: colours, holes, and what the repaints need."""
        s, dirs = self.size, self.dirs
        right, down = frame_axes(face)
        arms = ''.join(k for k, d in (('l', OPP[right]), ('r', right), ('u', OPP[down]), ('d', down)) if d in dirs)
        img = cross(s, face, arms, SIDE_OF[face] in dirs and bool(arms))
        plane = [np.where(np.abs(VEC[SIDE_OF[face]]) > 0, C + VEC[SIDE_OF[face]] * s.h, C + sign * 16.0) for sign in (-1, 1)]
        if s.his:
            pts, n = on_face((plane[0] - 1e-3, plane[1] + 1e-3), face)
            rgb, ok = his(self.shape, pts.reshape(-1, 3), n)
            rgb, ok = rgb.reshape(img.shape), ok.reshape(img.shape[:2])
            light = [np.mean(rgb[part][ok[part]] @ LUMA) for part in (slice(9, 14), slice(18, 23))] if kind_of(face) == 'side' and ok[9:23].any(1).all() else (0, 0)
            if light[1] < light[0] + 10:        # one of his sides is upside down
                img = np.where(ok[..., None], rgb, img)
            img = heal(img, s.h, arms)
        if self.ends:
            upright = self.ends[0] in 'UD'
            img = run_on(s, kind_of(face), img, upright, ('U' if upright else OPP[right]) in self.ends, ('D' if upright else right) in self.ends)
        lo, hi = np.round(np.array(box[0], float) - C), np.round(np.array(box[1], float) - C)

        def start(d):
            i = int(np.argmax(np.abs(VEC[d])))
            return int((lo if VEC[d][i] > 0 else -hi)[i]) + 16
        w, h = face_px(hi - lo, face)
        u, v = start(right), start(down)
        img = np.kron(img[v:v + h, u:u + w], np.ones((dense, dense, 1)))
        bare = ''.join(k for k, d in (('l', OPP[right]), ('r', right), ('u', OPP[down]), ('d', down)) if d in self.ends)
        return img, dict(kind='run' if arms else 'cap', arms=arms, bare=bare, face=kind_of(face), at=(u - 16, v - 16), dense=dense)

    def tube(self, name, d, a, b, inset=0.0, end=False):
        """A piece of pipe along d; end: its far side (at a) is an outside of the shape."""
        size, h, m = self.size, self.size.h, self.m
        box, full = along(d, a, b, h - inset), along(d, round(a), round(b), h)
        seen = [f for f in FACES if f != FACE[d] and (end or f != FACE[OPP[d]]) and (h < size.end or SIDE_OF[f] not in self.dirs)]
        burst = self.burst if self.burst and self.burst.on == name else None
        torn = [f for f in seen if burst and SIDE_OF[f] in burst.sides]

        def spot(f):
            img, meta = self.paint(f, full)
            return m.sheet.put(img, **meta)
        m.box(name, *box, {f: spot(f) if f in seen and f not in torn else None for f in FACES}).double = bool(burst)
        if burst:
            holed, k = {f: None for f in FACES}, 3 if h < 10 else 2
            for f in torn:
                img, meta = self.paint(f, full, k)
                pts, n = on_face(full, f, k)
                rgb, alpha = burst.edge(img, pts, n)
                holed[f] = m.sheet.put(rgb, alpha, **meta)
            m.box(name + '_Torn', *box, holed, dense=k).double = True
            wall = along(d, a + (0.9 if end else 0), b, h - 0.9)
            m.box('Inside', *wall, {f: m.sheet.put(inside(f, *face_px(np.subtract(wall[1], wall[0]), f)), kind='inside') if f in seen and f not in torn else None
                                    for f in FACES}).double = True


def inside(face, w, h):
    """The inner wall: his plate in the shade, a little rusty."""
    return fit(BLOCK['side'][2:16, 2:16], w, h) * (0.95, 0.8, 0.74) + (10, 7, 4)


# ==================================================================== burst open
def zigzag(rng, step, reach=40):
    """A ragged line in -1..1: straight pieces about `step` long."""
    xs = np.cumsum(rng.uniform(0.6, 1.4, int(2 * reach / step)) * step) - reach
    ys = rng.uniform(0.25, 1, len(xs)) * np.where(np.arange(len(xs)) % 2, 1, -1)
    return lambda p: np.interp(p, xs, ys)


class Burst:
    """Where a shape is torn: a hole over the edge between two free sides, or in the only free one, and the bent petals.

    on: the box that is torn ('Pipe', 'Neck_U', 'Flange'); sides: the torn sides; twin: the opposite sides are torn too."""

    def __init__(self, size, dirs, seed, lone=False):
        self.rng = np.random.default_rng(seed)
        free = [d for d in 'USEWND' if d not in dirs]
        if free == ['D']:                           # nobody would see it
            free = []
        pairs = [(a, b) for a in free for b in free if a != OPP[b] and a != b]
        h = size.h
        self.on, self.plane, self.centre, self.sheets = 'Pipe', float(h), 0.0, []
        self.half = 1.2 * h if h < 10 else 10.0     # half the length of the tear
        self.deep = 0.95 * h
        main = main_of(dirs)
        if pairs:                                   # best an edge along the longest box
            self.sides = min(pairs, key=lambda p: ('D' in p, bool({main, OPP[main]} & set(p))))
            k = next(d for d in 'EUS' if d not in self.sides and OPP[d] not in self.sides)
            ends = [size.end if d in dirs and main in (k, OPP[k]) and not lone else h for d in (OPP[k], k)]
            self.half = min(self.half, (sum(ends) - 3) / 2)
            self.centre = float(np.clip(0, -ends[0] + 1.5 + self.half, ends[1] - 1.5 - self.half))
        elif free:
            self.sides, k = (free[0],), next(d for d in 'EUS' if d not in (free[0], OPP[free[0]]))
            self.half = 0.95 * h
        else:                                       # all six open: a neck, or the flanges of the large pipe
            self.sides, k = ('S', 'E'), 'U'
            if h < size.end:
                self.on, self.half, self.centre, self.deep = 'Neck_U', (size.end - h) / 2 - 0.2, (size.end + h) / 2, 0.7 * h
            else:
                self.on, self.plane, self.half, self.deep = 'Flange', size.f, 9.0, 3.2
        self.axis, self.twin = VEC[k], self.on != 'Pipe'
        self.jag, self.cuts = {d: zigzag(self.rng, 2.2) for d in self.sides}, {d: () for d in self.sides}
        self.plan(size)

    def depth(self, side, p, ragged=True):
        """How far the hole reaches from the common edge into a side, at p along the edge."""
        q = np.clip(np.abs(p) / self.half, 0, 1)
        d = self.deep * (1 - q ** 2.6) ** 0.7
        if ragged:
            d = d + self.jag[side](p) * 0.5 * np.clip((1 - q) * 5, 0, 1)
            for c in self.cuts[side]:               # the skin is ripped a little further between two petals
                d = d + 0.35 * self.deep * np.clip(1 - np.abs(p - c) / (0.13 * self.half), 0, 1)
        return d

    def away(self, pts, n):
        """Distance to the outline of the hole on a side with normal n, negative inside it (roughly, in units)."""
        side, r = next((d for d in self.sides if VEC[d] @ n > 0.9), None), pts - C
        if side is None and self.twin:
            side, r = next((d for d in self.sides if VEC[d] @ n < -0.9), None), r * (-1, 1, -1)
        if side is None:
            return np.full(pts.shape[:-1], 9.0)
        p = r @ self.axis - self.centre
        if len(self.sides) == 1:
            q = r @ np.cross(VEC[side], self.axis)
            a, d = np.arctan2(q, p), np.hypot(p, q)
            return d - self.half * (1 - 0.18 * np.abs(np.sin(a))) * (0.9 + 0.05 * self.jag[side](a * 6) + 0.2 * np.abs(np.sin(a * 2.5 + 0.4)) ** 9)
        other = next(d for d in self.sides if d != side)
        q = self.plane + (0.5 if self.on == 'Flange' else 0) - r @ VEC[other]
        return np.where(np.abs(p) >= self.half, np.hypot(np.abs(p) - self.half, q) + 0.2, q - self.depth(side, p))

    def whole(self, pts, n):
        return self.away(pts, n) > 0

    def edge(self, img, pts, n):
        """The skin with its hole: bare bright metal along the torn edge."""
        d = self.away(pts, n)
        lip = np.clip(1 - d / 0.8, 0, 1)[..., None] * 0.55
        return img * (1 - lip) + np.array((128, 138, 142)) * lip, d > 0

    def plan(self, size):
        """The petals: (side, place on the surface, direction away from the hole, width, length)."""
        rng, h = self.rng, size.h
        n = 2 if h < 14 else 3
        long = 8.5 if self.on != 'Pipe' else 0.5 * h + 5
        if len(self.sides) == 1:
            side, = self.sides
            t = np.cross(VEC[side], self.axis)
            for i in range(5):
                a = math.radians(72 * i + rng.uniform(-6, 6) + 13)
                e = self.axis * math.cos(a) + t * math.sin(a)
                r = self.half * (1 - 0.18 * abs(math.sin(a))) * 0.96
                self.sheets.append((side, C + VEC[side] * self.plane + e * r, e, 1.05 * h * rng.uniform(0.9, 1.1), long * rng.uniform(0.7, 1.05)))
            return
        for side, other in (self.sides, self.sides[::-1]):
            edges = np.linspace(-0.86, 0.86, n + 1) * self.half
            edges[1:-1] += rng.uniform(-0.16, 0.16, n - 1) * self.half
            self.cuts[side] = tuple(edges[1:-1])
            for a, b in zip(edges, edges[1:]):
                p = (a + b) / 2
                inner = self.depth(side, np.array([a, b]), False)
                q = float(np.mean(self.depth(side, np.linspace(a, b, 5), False))) + 0.4
                tilt = float(inner[1] - inner[0]) / (b - a) * 0.8
                e = -VEC[other] + self.axis * tilt
                e /= np.linalg.norm(e)
                at = C + VEC[side] * self.plane + VEC[other] * (self.plane - q) + self.axis * (p + self.centre)
                self.sheets.append((side, at, e, (b - a) * 0.97 * math.hypot(1, tilt), long * rng.uniform(0.85, 1.15)))
            if self.on == 'Pipe':
                for sign in (-1, 1):
                    at = C + VEC[side] * self.plane + VEC[other] * (self.plane - 0.36 * self.deep) + self.axis * (sign * self.half * 0.96 + self.centre)
                    self.sheets.append((side, at, self.axis * sign, 0.66 * self.deep, 0.62 * long * rng.uniform(0.8, 1.2)))

    def petals(self, m, size):
        for i, (side, at, e, w, length) in enumerate(self.sheets):
            petal(m, i, side, at, e, w, length, self.rng)
            if self.twin:
                petal(m, i + len(self.sheets), OPP[side], C + (at - C) * (-1, 1, -1), e * (-1, 1, -1), w, length, self.rng)


def turn_of(X, Y, Z):
    """The quaternion that turns the axes to X, Y, Z."""
    m = np.stack([X, Y, Z], 1)
    a, b, c = m[2, 1] - m[1, 2], m[0, 2] - m[2, 0], m[1, 0] - m[0, 1]
    s = m + m.T - np.eye(3) * np.trace(m)
    return tuple(np.linalg.eigh(np.block([[s, np.array([[a], [b], [c]])], [np.array([[a, b, c, np.trace(m)]])]]))[1][:, -1])


K = 4       # texels per unit of the petals


def petal(m, i, side, at, e, w, length, rng):
    """A torn flap of the wall, hinged at `at` and bent outwards, in two pieces so that it curls; it ends in a ragged tip."""
    n = VEC[side]
    angle, curl, lean = math.radians(rng.uniform(48, 92)), math.radians(rng.uniform(22, 48)), rng.uniform(-0.25, 0.25)
    t = np.cross(-e, n)
    w2, parts = round(K * w), (0.52 * length, 0.48 * length)
    left, right = zigzag(rng, 2.4), zigzag(rng, 2.4)
    base = at - n * 0.1
    y0 = 0.0
    for k, part in enumerate(parts):
        a = angle + k * curl
        up, out = -e * math.cos(a) + n * math.sin(a), n * math.cos(a) + e * math.sin(a)
        hp = round(K * part)
        y = (y0 + (hp - np.arange(hp) - 0.5) / hp * part) / length          # 0 at the hinge, 1 at the tip
        x = ((np.arange(w2) + 0.5) / w2 - 0.5) * 2
        half = np.clip(1 - 0.16 * y - 0.76 * y ** 2.2, 0, 1)
        lo = lean * y - half + 0.09 * left(y * length) * np.clip(y * 4, 0, 1)
        hi = lean * y + half + 0.09 * right(y * length) * np.clip(y * 4, 0, 1)
        d = np.minimum(x[None] - lo[:, None], hi[:, None] - x[None]) * w / 2
        whole = d > 0
        lip = np.clip(1 - d / 0.7, 0, 1)[..., None] * 0.6
        light = np.linspace(1.12, 0.9, hp)[:, None, None]
        skin = fit(BLOCK['side'][3:15, 3:15], w2 // K + 1, hp // K + 1)[np.arange(hp) // K][:, np.arange(w2) // K] * 1.12 * light
        bare = np.array((112, 116, 116)) * light * np.linspace(1.08, 0.92, w2)[None, :, None]
        front, back = (p * (1 - lip) + np.array((136, 146, 150)) * lip for p in (skin, bare[:, ::-1]))
        lo3, hi3 = np.array((-w / 2, -part / 2, -0.13)), np.array((w / 2, part / 2, 0.13))
        middle = base + up * part / 2
        g = m.group(f'Petal_{i}_{k}', middle, turn_of(t, up, out))
        m.box(f'Plate_{i}_{k}', lo3, hi3, {'front': m.sheet.put(front, whole, kind='petal'), 'back': m.sheet.put(back, whole[:, ::-1], kind='petal'), 'all': None},
              parent=g, dense=K).double = True
        base, y0 = base + up * (part - 0.25), y0 + part


# ==================================================================== every shape
def pipe_model(shape, size, sheet, torn=False):
    """shape: one of SHAPES, or a straight one with the ending A, B or N."""
    name, look = (shape[:-1], shape[-1]) if shape[:-1] in FLANGED else (shape, '')
    file = {'Disconnected': 'disconnected', 'FullyConnected': 'fullyconnected'}.get(name) or shape_state(shape)
    m = Cut(('' if size.his else size.name.lower() + '_') + ('torn_' if torn else 'pipe_') + file, sheet)
    seed = zlib.crc32((size.name + name).encode())
    if name == 'Disconnected':  # a cube with a mouth above and below, as he drew it
        return lone(m, size, Burst(size, 'UD', seed, lone=True) if torn else None)
    dirs = OPEN[name]
    low, high = ('W', 'E') if name == 'IFlat' else ('D', 'U')
    ends = {'': '', 'A': high, 'B': low, 'N': low + high}[look]
    return Pipe(m, size, dirs, file if not look else shape_state(name), ends, Burst(size, dirs, seed) if torn else None).build()


def lone(m, size, burst):
    h, s = size.h, m.sheet
    p = Pipe(m, size, '', 'disconnected', '', burst)
    p.tube('Pipe', 'U', -h, h)
    lid = {'top': cut(0, 0, 14, 14, True), 'bottom': cut(0, 28, 14, 14)[:, ::-1]}
    paint = {f: s.put(fit(lid[f], 2 * h, 2 * h, 3), kind='cube', face=f) for f in lid}
    for f, y in (('top', h - 0.4), ('bottom', -h)):
        lo, hi = (-h, 16 + y, -h), (h, 16 + y + 0.4, h)
        m.box('Lid_' + f, lo, hi, {g: paint[f] if g == f else None for g in FACES}).double = bool(burst)
    if burst:
        burst.petals(m, size)
    return m


# ==================================================================== metals
def ramp(*stops):
    ys, cs = zip(*stops)
    cs = np.array([[int(c[i:i + 2], 16) for i in (1, 3, 5)] for c in cs], float)
    return lambda y: np.stack([np.interp(y, ys, cs[:, i]) for i in range(3)], -1)


def recolour(colours, stain, amount=0.55):
    """His brightness in other colours; his rust spots become `stain` (the metal's own tarnish)."""
    def f(rgb, meta):
        y = rgb @ LUMA
        spot = np.clip((rgb[..., 0] - rgb[..., 2] + 20) / 45, 0, 1) * amount * np.clip((y - 28) / 20, 0, 1)
        out = colours(y) * (1 - spot[..., None]) + np.array(stain, float) * (y / 90)[..., None] * spot[..., None]
        if meta['kind'] not in ('mouth', 'cube'):
            return out
        dark = np.clip((30 - y) / 12, 0, 1)[..., None]  # the mouths stay black
        return out * (1 - dark) + rgb * dark
    return f


# brightness (of his paint) -> colour. Muted, so that they sit next to the blue-grey steel.
METALS = {
    'Iron': recolour(ramp((0, '#0d0d0f'), (35, '#28282b'), (75, '#515156'), (110, '#77777c'), (150, '#a2a2a5')), (104, 76, 60)),
    'Copper': recolour(ramp((0, '#120c0a'), (35, '#372825'), (75, '#6f5047'), (110, '#987365'), (150, '#c2a294')), (84, 100, 92)),
    'Bronze': recolour(ramp((0, '#0f0d0a'), (35, '#2f2920'), (75, '#605441'), (110, '#867760'), (150, '#afa288')), (72, 84, 72)),
    'Gold': recolour(ramp((0, '#120e08'), (35, '#3f3320'), (75, '#827046'), (110, '#ae9a66'), (150, '#d3c295')), (112, 82, 52)),
    'Zinc': recolour(ramp((0, '#101214'), (35, '#3a4044'), (75, '#757c80'), (110, '#9ba2a5'), (150, '#c2c7c9')), (110, 112, 108)),
}


def bands(rgb, meta, colour, first):
    """A flat ring round every arm of the pipe that has a flange, from `first` units from the middle of the cell to the flange."""
    if meta['kind'] != 'run':
        return rgb
    y, x = (np.mgrid[0:rgb.shape[0], 0:rgb.shape[1]] + 0.5) / meta['dense']
    x, y = x + meta['at'][0], y + meta['at'][1]
    arm = np.zeros(x.shape, bool)
    for k, p, q in (('l', -x, y), ('r', x, y), ('u', -y, x), ('d', y, x)):
        if k in meta['arms'] and k not in meta['bare']:
            arm |= (p > first) & (np.abs(q) < 7)
            rgb[(p < first) & (p > first - 1) & (np.abs(q) < 7)] *= 0.78  # its shadow
    lum = (rgb @ LUMA)[..., None] / 80
    rgb[arm] = (np.array(colour, float) * lum)[arm]
    return rgb


def reinforced(rgb, meta):
    """Dark blue paint on the pipe, bare steel flanges and a welded ring beside each."""
    if meta['kind'] in ('rim', 'mouth'):
        return rgb
    rgb = recolour(ramp((0, '#0a0d11'), (35, '#19222b'), (75, '#2f3f4d'), (110, '#475c6c'), (150, '#768a97')), (74, 62, 56), 0.3)(rgb, meta)
    return bands(rgb, meta, (92, 108, 115), first=9)


def high_pressure(rgb, meta):
    """Charcoal paint, broad rings, and a safety yellow line along the joint."""
    rgb = recolour(ramp((0, '#0b0b0d'), (35, '#222126'), (75, '#424047'), (110, '#626068'), (150, '#8d8b92')), (74, 66, 62), 0.25)(rgb, meta)
    if meta['kind'] == 'run':
        return bands(rgb, meta, (92, 91, 98), first=9)
    if meta['kind'] == 'rim':
        lum = (rgb @ LUMA)[..., None] / 78
        y = np.clip(np.array((184, 136, 54)) * (0.55 + 0.45 * lum), 0, 255)
        side = edge_of(rgb, meta)
        rgb[side] = y[side]
    return rgb


def edge_of(rgb, meta, n=1):
    """The n pixels of a rim tile next to the joint."""
    m = np.zeros(rgb.shape[:2], bool)
    s = meta['edge']
    if s == 'r':
        m[:, -n:] = True
    elif s == 'l':
        m[:, :n] = True
    elif s == 'u':
        m[:n] = True
    else:
        m[-n:] = True
    return m


# ==================================================================== inline pieces: valves, check valve, gauge
def flat(name, v=0.5):
    """One colour per side, for parts made of several boxes."""
    def f(c):
        c.fill(name, v)
    f.even = True
    return f


def line(name='white', v=0.82):
    """The same colour on every side: pointers and marks."""
    def f(c):
        c.fill(name, v)
    f.plain = True
    return f


HIS_RING = cut(105, 80, 16, 16)      # his red hand wheel


class Red:
    """The paint of his hand wheel, fitted to any box."""

    def __init__(self, tint=1.0):
        self.tint = tint

    def fitted(self, sheet, face, w, h):
        light = {'top': 1.12, 'bottom': 0.7}.get(face, 1.0) * self.tint
        return sheet.put(np.clip(fit(HIS_RING[:3] if w >= h else HIS_RING[:3].transpose(1, 0, 2), w, h, 1) * light, 0, 255), kind='red')


def inline(m, size, dirs):
    """The straight pipe with its flanges, on the piece's own sheet."""
    Pipe(m, size, dirs, 'Iflatwheel' if 'E' in dirs else 'Ivertwheel').build()


TURN = 22.5         # degrees between two looks of a valve
LOOKS = ('Open', 'Q3', 'Half', 'Q1', 'Closed')
FRAMES = 24         # 0.4 s


def turning(name, axis, sign):
    """The two animations of a valve: from the neighbouring look's angle to rest, easing in and out."""
    out = {}
    for end, start in (('', -TURN * sign), ('Up', TURN * sign)):
        keys = []
        for i in range(7):
            t = i / 6
            left = 1 - t * t * (3 - 2 * t)
            keys.append({'time': round(FRAMES * t), 'delta': dict(zip('xyzw', map(r5, quat(axis, start * left)))), 'interpolationType': 'linear'})
        out[end] = Animation(f'Blocks/HyTech/Valve/{name}_Turn{end}.blockyanim', animation({'Turn': {'orientation': keys}}, FRAMES, hold=True))
    return out


def valve_device(id, name, desc, recipe, build, axis, sign, params=None, boxes=None):
    """build(model, angle) draws one look; the node 'Turn' is what moves, by `sign` times the angle about `axis`."""
    short = id[len('HyTech_'):]
    sheet = Skin(short, f'Blocks/HyTech/Valve/{short}_Texture.png')
    models, looks, turn = {}, {}, turning(short, axis, sign)
    for i, look in enumerate(LOOKS):
        m = Cut(f'{short}_{look}', sheet)
        build(m, sign * TURN * i)
        models[look], looks[look] = m, {'anim': turn['' if i else 'Up'], 'loop': False}      # Open is only reached from Q3
        if i < 4:
            models[look + 'Up'], looks[look + 'Up'] = m, {'anim': turn['Up'], 'loop': False}
    device(id, 'Valve', name, desc, models, recipe, params=params, looks=looks, icon='Open', boxes=boxes)


def ring(m, name, at, r, width, d0, d1, paint, parent, n=12):
    """A round rim of n straight pieces about axis z; every second one lies 0.04 deeper, so that no two faces share a plane."""
    w = (r + width / 2) * math.tan(math.pi / n) + 0.05
    for i in range(n):
        g = m.group(f'{name}_{i}', at, rot=('z', 360 / n * i), parent=parent)
        d = 0.04 * (i % 2)
        m.box(name, (-w, r - width / 2, d0 + d), (w, r + width / 2, d1 - d), paint, parent=g, key=name)


# -------------------------------------------------------------------- medium: a square hand wheel
def housing(m):
    """The friend's valve block, 18 x 18 x 18."""
    m.box('Housing', (-9, 7, -9), (9, 25, 9), STEEL)


def wheel_valve(dirs):
    """The valve block with a square hand wheel in front; on the back a small line turns with it."""
    def build(m, angle):
        inline(m, MEDIUM, dirs)
        housing(m)
        m.box('Seat', (-5, 11, 9), (5, 21, 11), STEEL, key='Seat')
        g = m.group('Turn', (0, 16, 0), rot=('z', angle + (90 if 'U' in dirs else 0)))
        m.box('Spindle', (-2.2, -2.2, 10.8), (2.2, 2.2, 12.9), DARK, parent=g)
        square_rim(m, m.group('Rim', (0, 0, 0), rot=('z', 45), parent=g), 8, 3, 12.6, 15.4)   # it stands on its corner: the bar is its diagonal
        pointer(m, g, 8.5, 2, 12.8, 15.6)
        m.box('EndBack', (-5, -2, -11), (5, 2, -9), DARK, parent=g)
        m.box('LineBack', (-4.4, -0.8, -11.4), (4.4, 0.8, -10.8), line(), parent=g)
    return build


def square_rim(m, g, r, w, d0, d1):
    """A square hand wheel of four bars."""
    for name, lo, hi in (('RimUp', (-r, r - w, d0), (r, r, d1)), ('RimLow', (-r, -r, d0), (r, w - r, d1)),
                         ('RimLeft', (-r, w - r, d0), (w - r, r - w, d1)), ('RimRight', (r - w, w - r, d0), (r, r - w, d1))):
        m.box(name, lo, hi, Red(), parent=g)


def pointer(m, g, r, w, d0, d1):
    """The bar of a wheel with its white line, along the pipe when the valve is open."""
    m.box('Bar', (-r, -w, d0), (r, w, d1), Red(), parent=g)
    m.box('Line', (-r + 0.5, -0.8, d1 - 0.4), (r - 0.5, 0.8, d1 + 0.3), line(), parent=g)


# -------------------------------------------------------------------- thin: a lever
def lever_valve(dirs):
    """A ball valve: a square body and a strong red lever. On the flat one it lies on top, on the upright one in front."""
    def build(m, angle):
        inline(m, THIN, dirs)
        d = 'E' if 'E' in dirs else 'U'
        m.box('Body', *along(d, -6, 6, 5), STEEL)
        g = m.group('Turn', (0, 16, 0), rot=('y' if d == 'E' else 'z', angle + (0 if d == 'E' else 90)))
        f = m.group('Lever', (0, 0, 0), rot=('x', -90) if d == 'E' else None, parent=g)      # drawn in front, laid on top
        m.box('Stem', (-2, -2, 4.8), (2, 2, 6.6), DARK, parent=f)
        m.box('Grip', (-3, -2.5, 6.4), (14, 2.5, 8.8), Red(), parent=f)
        m.box('Line', (1, -0.8, 8.5), (13, 0.8, 9.1), line(), parent=f)
    return build


# -------------------------------------------------------------------- large: gate valve with a big wheel
def gate_valve(dirs):
    """Wider than its pipe everywhere: a cast body between the flanges, in front of it a square bonnet and a big wheel with eight sides."""
    def build(m, angle):
        d = 'E' if 'E' in dirs else 'U'
        p = Pipe(m, LARGE, dirs)
        for k in dirs:
            p.flange(k)
        m.box('Shoulder', *along(d, -12.2, 12.2, 14.6), STEEL)
        m.box('Body', *along(d, -8, 8, 16.2), STEEL)
        across = 'U' if d == 'E' else 'E'
        m.box('Gate', *along(across, -17.4, 17.4, 5), DARK)            # the ribs of the slot the gate slides in
        m.box('Seat', (-11.5, 4.5, 16), (11.5, 27.5, 18.4), STEEL)
        m.box('Bonnet', (-6.5, 9.5, 18.2), (6.5, 22.5, 22), STEEL)
        g = m.group('Turn', (0, 16, 0), rot=('z', angle + (90 if d == 'U' else 0)))
        m.box('Spindle', (-2, -2, 21.8), (2, 2, 25.8), DARK, parent=g)
        ring(m, 'Rim', (0, 0, 0), 13, 3.4, 25.4, 28.4, Red(), g, 8)
        m.box('Spoke', (-1.8, -12, 26), (1.8, 12, 27.8), Red(0.85), parent=g)
        pointer(m, g, 12.4, 2.2, 25.8, 28.45)
        m.box('EndBack', (-7, -3, -18.4), (7, 3, -16), DARK, parent=g)
        m.box('LineBack', (-6, -1, -18.8), (6, 1, -18.2), line(), parent=g)
    return build


def valves():
    read = 'The white line shows how much water it lets through: along the pipe = all, across the pipe = none, with 75, 50 and 25 % between.'
    up = {'vertical': 1.0}
    valve_device('HyTech_Valve', 'Valve', 'Lets water through a pipe or stops it. Use it to turn the wheel. ' + read, [(IRON, 1), (COPPER, 1)],
                 wheel_valve('WE'), 'z', 1, boxes=[((-16, 7, -9), (16, 25, 9)), ((-10, 6, 9), (10, 26, 16))])
    valve_device('HyTech_Valve_Vertical', 'Upright Valve', 'A valve for a pipe that runs up and down. ' + read, [('HyTech_Valve', 1)],
                 wheel_valve('DU'), 'z', 1, params=up, boxes=[((-9, 0, -9), (9, 32, 9)), ((-10, 6, 9), (10, 26, 16))])
    lever = 'The lever lies along the pipe = all the water, across the pipe = none, with 75, 50 and 25 % between.'
    thin, large = {'size': 0.0, 'r': 0.05}, {'size': 2.0, 'r': 0.0004}
    valve_device('HyTech_Valve_Thin', 'Lever Valve', 'A small valve for thin pipes. Use it to swing the lever. ' + lever, [(IRON, 1)],
                 lever_valve('WE'), 'y', -1, params=thin, boxes=[((-16, 11, -5), (16, 21, 5)), ((-4, 21, -4), (14, 25.2, 14))])
    valve_device('HyTech_Valve_Thin_Vertical', 'Upright Lever Valve', 'A small valve for thin pipes that run up and down. ' + lever, [('HyTech_Valve_Thin', 1)],
                 lever_valve('DU'), 'z', -1, params={**thin, **up}, boxes=[((-5, 0, -5), (5, 32, 5)), ((-4, 12, 5), (14, 30, 9.2))])
    box = [((-16, 0, -16), (16, 32, 16))]
    valve_device('HyTech_Valve_Large', 'Large Valve', 'A gate valve with a big hand wheel, for large pipes. ' + read, [(IRON, 4), (COPPER, 2)],
                 gate_valve('WE'), 'z', 1, params=large, boxes=box)
    valve_device('HyTech_Valve_Large_Vertical', 'Upright Large Valve', 'A gate valve for large pipes that run up and down. ' + read, [('HyTech_Valve_Large', 1)],
                 gate_valve('DU'), 'z', 1, params={**large, **up}, boxes=box)


ARROW = ['......#.....', '......##....', '......###...', '##########..', '############', '############', '##########..', '......###...',
         '......##....', '......#.....']


def check_valve():
    s = Skin('Check_Valve', 'Blocks/HyTech/Check_Valve/Check_Valve_Texture.png')
    m = Cut('Check_Valve', s)
    inline(m, MEDIUM, 'WE')

    def body(face):
        a = BLOCK[kind_of(face)].copy()
        for y, row in enumerate(ARROW if face in ('front', 'back', 'top') else []):
            for x, c in enumerate(row if face != 'back' else row[::-1]):
                if c != '.':
                    a[y + 4, x + 3] = np.array((214, 214, 206)) * (1.0 if face == 'top' else 0.92 - 0.025 * y)
        return s.put(a, kind='housing')
    m.box('Housing', (-9, 7, -9), (9, 25, 9), {f: body(f) for f in FACES})
    device('HyTech_Check_Valve', 'CheckValve', 'Check Valve',
           'Lets water pass only in the direction of the arrow. Its flap shuts when the water tries to run back.',
           m, [(BRONZE, 1), (IRON, 1)], boxes=[((-16, 7, -9), (16, 25, 9))])


def gauge():
    """A length of pipe with a pressure instrument on a short neck; its needle is an entity (dials.py)."""
    from .dials import instrument
    m = Cut('Gauge', Skin('Gauge', 'Blocks/HyTech/Gauge/Gauge_Texture.png'))
    inline(m, MEDIUM, 'WE')
    m.box('Collar', (-4, 8.4, -7.6), (4, 23.6, 7.6), DARK)
    m.box('Neck', (-3, 13, 7), (3, 19, 9), DARK)
    instrument(m, 'HyTech_Gauge', (0, 16, 8.6), 'S', 10, 'pressure', 600, 'bar', zone=(0.82, 1), deep=4, shown=0.01, marks=[0, 1, 2, 3, 4, 5, 6])
    device('HyTech_Gauge', 'Gauge', 'Pressure Gauge', 'A piece of pipe with a pressure dial, up to 600 kPa. Use it to read the pressure of the water exactly.',
           m, [(IRON, 1), (COPPER, 1)], boxes=[((-16, 8, -8), (16, 24, 8)), ((-10.6, 5.4, 8), (10.6, 26.6, 14.7))])


# ==================================================================== definitions
PIPE_DIR = 'Blocks/HyTech/Pipe/'
# id ending -> (name, recipe, how many, resistance, burst head, text)
KINDS = {
    '': ('Steel Pipe', [(IRON, 1)], 4, None, None, 'Carries water. Connects to pipes of every metal and size, and to the water ports of devices.'),
    'Iron': ('Iron Pipe', [(IRON, 2)], 8, 0.012, 80.0, 'Sturdy iron pipe. Holds more pressure than the steel pipe.'),
    'Copper': ('Copper Pipe', [(COPPER, 2)], 8, 0.005, 60.0, 'Smooth copper pipe. Water flows through it with half the resistance.'),
    'Bronze': ('Bronze Pipe', [(BRONZE, 2)], 8, 0.008, 120.0, 'Strong bronze pipe. Holds twice the pressure of the steel pipe.'),
    'Gold': ('Gold Pipe', [(GOLD, 2)], 8, 0.004, 160.0, 'The smoothest pipe, and a strong one, for those who can afford it.'),
    'Zinc': ('Zinc Pipe', [(COPPER, 1), (ROCK, 2)], 4, 0.01, 40.0, 'Cheap zinc pipe. Bursts earlier than the others.'),
    'Reinforced': ('Reinforced Pipe', [(IRON, 4), (BRONZE, 2)], 8, 0.002, 180.0,
                   'Dark painted steel with welded rings, for medium turbines. Holds a water column of 180 metres.'),
    'High_Pressure': ('High Pressure Pipe', [('HyTech_Pipe_Reinforced', 8), (IRON, 6), (BRONZE, 2)], 8, 0.0005, 500.0,
                      'Thick-walled steel with a yellow line at each joint. Holds a water column of 500 metres.'),
}
# the other sizes: id ending -> (size, its parameter, name, recipe, how many, resistance, burst head, text)
SIZES = {
    'Thin': (THIN, 0.0, 'Thin Steel Pipe', [(IRON, 1)], 8, 0.05, 90.0, 'A slim cheap pipe for short branches and small flows, less than half as thick as the steel pipe.'),
    'Large': (LARGE, 2.0, 'Large Steel Pipe', [(IRON, 4)], 2, 0.0004, 500.0,
              'A wide pipe with hardly any resistance, for large turbines, pumps and vats. Holds a water column of 500 metres.'),
}
PAINTS = {**METALS, '': None, 'Reinforced': reinforced, 'High_Pressure': high_pressure}
FAMILY = [f'HyTech_Pipe{"_" + k if k else ""}{e}' for k in [*KINDS, *SIZES] for e in ('', IDS['RUPTURED'])]


def pipe_skins(size):
    """The sheet with every shape of a size, whole and torn."""
    names = [s + e for s in SHAPES for e in ('', *(FLANGED.get(s, '')))]
    name = '' if size.his else '_' + size.name
    whole, torn = Skin('Pipe' + name, f'{PIPE_DIR}Pipe{name}_Texture.png'), Skin('Torn' + name, f'{PIPE_DIR}Pipe{name or "_Steel"}_Torn.png')
    return whole, torn, {s: pipe_model(s, size, whole) for s in names}, {s: pipe_model(s, size, torn, True) for s in names}


def pipes():
    tag = dict(tag=TAGS['water'], joins=[TAGS['water']], family=FAMILY, heavy=True)
    whole, torn, shapes, torn_shapes = pipe_skins(MEDIUM)
    looks = {k: (whole.look(f'{PIPE_DIR}Pipe_{k}.png', PAINTS[k]), torn.look(f'{PIPE_DIR}Pipe_{k}_Torn.png', PAINTS[k])) if k else (whole, torn) for k in KINDS}
    whole.build(), torn.build()
    for k, (name, inputs, out, r, burst, text) in KINDS.items():
        chain('HyTech_Pipe' + ('_' + k if k else ''), 'Pipe', name, text + (' Joins every other pipe.' if k else ''), shapes, looks[k][0], inputs, out=out,
              params={'r': r, 'burstHead': burst} if k else None, box=8, torn=(torn_shapes, looks[k][1]), **tag)
    for k, (size, number, name, inputs, out, r, burst, text) in SIZES.items():
        whole, torn, shapes, torn_shapes = pipe_skins(size)
        whole.build(), torn.build()
        chain('HyTech_Pipe_' + k, 'Pipe', name, text + ' Joins every other pipe.', shapes, whole, inputs, out=out,
              params={'size': number, 'r': r, 'burstHead': burst}, box=size.h + 1, torn=(torn_shapes, torn), **tag)


def define():
    pipes()
    valves()
    check_valve()
    gauge()
