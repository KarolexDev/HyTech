"""Pipes of every metal, their ruptured twins, and the inline pieces: valve, check valve, gauge.

The shapes and the paint are the friend's (tools/hydro/source/pipes.png: his texture as drawn; his models gave the
measures). Every face of every shape is composed here from his strips by one rule, so that the paint runs on without a
break over the boxes a shape is made of:
- a face of the 14 x 14 pipe is cut from a 24 x 24 cross for its set of open neighbours: his strip along each open
  axis, blended where the axes meet (cross());
- the inner sides of the flanges have a tile of their own (his flange without mouth and bolts);
- the edges of a flange are symmetric, and at the joint both flanges have the same colours;
- under every seam between two boxes lies a filler, so that no crack can open there.
The metals are the same sheet with other colours (METALS), so light, shadow and flanges are the same on all of them.
"""
import math
import os
import zlib

import numpy as np

from .base import read_png, write_png
from .emit import BRONZE, COPPER, GOLD, IDS, IRON, OPEN, ROCK, SHAPES, TAGS, chain, device, shape_state
from .kit import COMMON, FACES, Model, Sheet, _frame, face_px
from .paint import RAMP_IDS, Canvas, plate

VEC = {'W': (-1, 0, 0), 'E': (1, 0, 0), 'N': (0, 0, -1), 'S': (0, 0, 1), 'U': (0, 1, 0), 'D': (0, -1, 0)}
VEC = {k: np.array(v, float) for k, v in VEC.items()}
FACE = {'W': 'left', 'E': 'right', 'N': 'back', 'S': 'front', 'U': 'top', 'D': 'bottom'}
SIDE_OF = {v: k for k, v in FACE.items()}
OPP = dict(zip('WENSUD', 'EWSNDU'))
C = np.array([0, 16.0, 0])
DRAWN = read_png(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'source', 'pipes.png'))[..., :3].astype(float)


def cut(x, y, w, h, turned=False):
    """A piece of the friend's texture; turned: by 180 degrees (as his models lay the tops)."""
    a = DRAWN[y:y + h, x:x + w]
    return (a[::-1, ::-1] if turned else a).copy()


def frame_axes(face):
    """The world directions (letters) of right and down on a face."""
    _, u, v, _ = _frame((1, 1, 1), face)
    return tuple(next(k for k, d in VEC.items() if d @ w > 0.9) for w in (u, v))


# ==================================================================== tiles
class Tile:
    def __init__(self, img, **meta):
        self.img, self.meta, self.x, self.y = np.asarray(img, float), meta, 0, 0
        self.h, self.w = self.img.shape[:2]


class Spot:
    """A place on a tile, as a layout entry of kit's Model (its x and y are asked for when the JSON is written)."""

    def __init__(self, tile, dx=0, dy=0):
        self.tile, self.dx, self.dy = tile, dx, dy

    x = property(lambda self: self.tile.x + self.dx)
    y = property(lambda self: self.tile.y + self.dy)


class Skin(Sheet):
    """A sheet of tiles; other colours of it are saved along."""

    def __init__(self, name, path):
        super().__init__(name, path)
        self.tiles, self.looks = {}, []

    def tile(self, key, make):
        if key not in self.tiles:
            self.tiles[key] = make()
        return self.tiles[key]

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
            img[t.y:t.y + t.h, t.x:t.x + t.w, 3] = 255
        return img

    def build(self):
        for m in self.models:
            m._paint()
        ts = sorted(self.tiles.values(), key=lambda t: (-t.h, -t.w))
        best = None
        for W in range(32, 257, 32):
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
                    p = Spot(painted(self.sheet, n.key, f, face_px(n.size, f), p))
                n.layout[f] = p


LIGHT = {'top': 0.13, 'bottom': -0.22}


def painted(skin, key, face, size, painter):
    """A tile made with a painter of paint.py, lit like the friend's paint: tops light, sides fading down, undersides dark."""
    def make():
        c = Canvas(*size, face, zlib.crc32(repr((key, face, size)).encode()))
        painter(c)
        c.add(LIGHT.get(face, 0))
        if face not in LIGHT and not getattr(painter, 'even', False):
            c.gradient(0.05, -0.08)
        return Tile(c.rgba(np.ones((size[1], size[0])))[..., :3], kind='paint')
    return skin.tile((key, face, size), make)


# -------------------------------------------------------------------- the pipe's skin
STRIPS = {}  # face class -> (his strip along the face's u axis, along its v axis), 24 long and 14 wide
STRIPS['side'] = cut(19, 14, 24, 14), cut(81, 4, 14, 24)
STRIPS['top'] = cut(19, 0, 24, 14, True), cut(19, 0, 24, 14, True).transpose(1, 0, 2)
STRIPS['bottom'] = cut(19, 28, 24, 14), cut(19, 28, 24, 14).transpose(1, 0, 2)
CAPS = {'side': cut(67, 57, 14, 14), 'top': cut(143, 2, 14, 14, True), 'bottom': cut(143, 38, 14, 14)}


def kind_of(face):
    return face if face in ('top', 'bottom') else 'side'


def cross(face, arms, through, mark=None):
    """24 x 24 paint of a pipe face: arms = the open directions in the face's own frame ('lrud'), through: the pipe also
    goes on towards the viewer, so this face shows only beside that neck."""
    kind = kind_of(face)
    if not arms:
        img = np.zeros((24, 24, 3))
        img[5:19, 5:19] = CAPS[kind]
        return Tile(img, kind='cap', arms='', through=through, face=kind, mark=mark)
    a, b = STRIPS[kind]
    along_u = a[np.clip(np.arange(24) - 5, 0, 13)]              # his strip, its border rows repeated outwards
    along_v = b[:, np.clip(np.arange(24) - 5, 0, 13)]
    y, x = np.mgrid[0:24, 0:24] + 0.5 - 12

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
        q = np.maximum(np.abs(x), np.abs(y)) - 7
        img = img * np.select([q < 0, q < 1, q < 2], [0.8, 0.8, 0.9], 1.0)[..., None]
    return Tile(img, kind='run', arms=arms, through=through, face=kind, mark=mark)


def skin(sheet, box, face, dirs):
    """The Spot for a face of a pipe box (lo, hi) of a shape that opens to dirs."""
    lo, hi = np.array(box[0], float) - C, np.array(box[1], float) - C
    right, down = frame_axes(face)
    arms = ''.join(k for k, d in (('l', OPP[right]), ('r', right), ('u', OPP[down]), ('d', down)) if d in dirs)
    through = SIDE_OF[face] in dirs
    torn_ = tears(dirs)  # these faces get a tile of their own, so that the torn sheets can open them
    mark = 'tear' if SIDE_OF[face] in torn_ else 'crack' if not torn_ and through else None
    t = sheet.tile(('cross', kind_of(face), arms, through and bool(arms), mark), lambda: cross(face, arms, through, mark))

    def start(d):
        i = int(np.argmax(np.abs(VEC[d])))
        return int(round((lo[i] if VEC[d][i] > 0 else -hi[i]) + 12))
    return Spot(t, start(right), start(down))


def symmetric(a, axis):
    return (a + np.flip(a, axis)) / 2


def flange_tiles():
    """Every flange tile once; rims with their outer edge (at the joint) to the right."""
    out = {'mouth_side': cut(122, 78, 18, 18), 'mouth_top': cut(122, 59, 18, 18, True), 'mouth_bottom': cut(141, 78, 18, 18)}
    for k in ('side', 'top', 'bottom'):
        a = out['mouth_' + k].copy()
        plain = np.median(np.concatenate([a[3:15, 0], a[3:15, 17]]), 0)
        for y, x in np.ndindex(18, 18):  # no bolts: the neck would cut them in half
            if min(x, 17 - x) < 4 and min(y, 17 - y) < 4:
                a[y, x] = plain + (a[9, x] - plain + a[y, 9] - plain) * 0.4 if min(x, y, 17 - x, 17 - y) == 0 else plain
        q = np.maximum(np.abs(np.arange(18) - 8.5)[:, None], np.abs(np.arange(18) - 8.5))
        a[q < 7] = plain * 0.6
        out['ring_' + k] = a * np.select([q < 7, q < 8], [1.0, 0.8], 1.0)[..., None]
    side = np.rot90(cut(38, 90, 18, 4), 1)         # 4 wide, 18 high
    side = side if side[4:14, 3].mean() >= side[4:14, 0].mean() else side[:, ::-1]
    out['rim_side'] = side if side[:9].mean() >= side[9:].mean() else side[::-1]
    for k, y in (('top', 86), ('bottom', 90)):
        out['rim_' + k] = symmetric(np.rot90(cut(19, y, 18, 4), 1), 0)
    up, low = symmetric(cut(0, 86, 18, 4), 1), symmetric(cut(0, 90, 18, 4), 1)
    joint = (up[0] + low[3]) / 2                   # the top flange below meets the bottom flange above
    up[0], low[3] = joint, joint
    out['rim_up'], out['rim_low'] = up, low
    return out


FLANGE = flange_tiles()


def fspot(sheet, name, turn=0, mirror=False, mark=None):
    def make():
        a = np.rot90(FLANGE[name][:, ::-1] if mirror else FLANGE[name], turn)
        where = name.split('_')[1]
        edge = {'up': 'u', 'low': 'd'}.get(where) or ('l' if mirror else 'ru?d'[turn])
        return Tile(a, kind=name.split('_')[0], face=where if where in ('top', 'bottom') else 'side', edge=edge, mark=mark)
    return Spot(sheet.tile((name, turn, mirror, mark), make))


def along(d, a, b, h):
    """Box corners: from a to b along direction d (0 = middle of the cell), half as wide as h across."""
    v = VEC[d]
    p, q, side = C + v * a, C + v * b, (1 - np.abs(v)) * h
    return np.minimum(p, q) - side, np.maximum(p, q) + side


def flange(m, d, mark=None):
    """The friend's flange, 18 x 18 x 4, on side d."""
    s, paint = m.sheet, {}
    for f in FACES:
        k = SIDE_OF[f]
        if k == d:
            paint[f] = fspot(s, 'mouth_' + kind_of(f))
        elif k == OPP[d]:
            paint[f] = fspot(s, 'ring_' + kind_of(f))
        elif d in 'UD':
            paint[f] = fspot(s, 'rim_up' if d == 'U' else 'rim_low', mark=mark)
        else:
            right, down = frame_axes(f)
            turn, mirror = {right: (0, False), OPP[right]: (0, True), OPP[down]: (1, False), down: (3, False)}[d]
            paint[f] = fspot(s, 'rim_' + kind_of(f), turn, mirror, mark)
    m.box('Flange_' + {'W': 'Left', 'E': 'Right', 'N': 'Back', 'S': 'Front', 'U': 'Top', 'D': 'Bottom'}[d], *along(d, 12, 16, 9), paint)


def tube(m, name, d, a, b, dirs, h=7.0, end=False):
    """A piece of pipe along d; end: its far side (at a) is an outside of the shape."""
    box = along(d, a, b, h)
    hidden = {FACE[d]} | (set() if end else {FACE[OPP[d]]})
    m.box(name, *box, {f: None if f in hidden else skin(m.sheet, along(d, round(a), round(b), 7), f, dirs) for f in FACES})


def pipe(m, dirs):
    """Flanges, pipe and fillers for the open directions dirs."""
    for d in dirs:
        flange(m, d, None if tears(dirs) else 'crack')
    main = next((d for d in 'EUS' if d in dirs and OPP[d] in dirs), None)
    if main:
        tube(m, 'Pipe', main, -12, 12, dirs)
    else:
        main = dirs[0]
        tube(m, 'Pipe', main, -7, 12, dirs, end=True)
    necks = [d for d in dirs if d not in (main, OPP[main])]
    for d in necks:
        tube(m, 'Neck_' + d, d, 7, 12, dirs)
    if necks:
        for d in [main] + [d for d in necks if not (OPP[d] in necks and d in 'WND')]:
            tube(m, 'Filler_' + d, d, -12 if OPP[d] in dirs else -6.9, 12, dirs, h=6.9)


def pipe_model(shape, sheet):
    m = Cut('pipe_' + (shape_state(shape) if shape not in ('Disconnected', 'FullyConnected') else shape.lower()), sheet)
    if shape == 'Disconnected':  # a cube with a mouth above and below, as he drew it
        side, open_ = (Spot(sheet.tile(('cube_side', k), lambda k=k: Tile(CAPS['side'], kind='cube', face='side', mark=k))) for k in (None, 'tear'))
        m.box('Pipe', (-7, 9, -7), (7, 23, 7), {
            'top': Spot(sheet.tile('cube_top', lambda: Tile(cut(0, 0, 14, 14, True), kind='cube', face='top'))),
            'bottom': Spot(sheet.tile('cube_bottom', lambda: Tile(cut(0, 28, 14, 14), kind='cube', face='bottom'))), 'front': open_, 'back': open_, 'all': side})
    else:
        pipe(m, OPEN[shape])
    return m


# ==================================================================== metals
def ramp(*stops):
    ys, cs = zip(*stops)
    cs = np.array([[int(c[i:i + 2], 16) for i in (1, 3, 5)] for c in cs], float)
    return lambda y: np.stack([np.interp(y, ys, cs[:, i]) for i in range(3)], -1)


def recolour(colours, stain, amount=0.55):
    """His brightness in other colours; his rust spots become `stain` (the metal's own tarnish)."""
    def f(rgb, meta):
        y = rgb @ (0.3, 0.59, 0.11)
        spot = np.clip((rgb[..., 0] - rgb[..., 2] + 20) / 45, 0, 1) * amount * np.clip((y - 28) / 20, 0, 1)
        out = colours(y) * (1 - spot[..., None]) + np.array(stain, float) * (y / 90)[..., None] * spot[..., None]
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
    """A flat ring round every arm of the pipe, from `first` pixels from the middle of the cell to the flange."""
    if meta['kind'] != 'run':
        return rgb
    y, x = np.mgrid[0:24, 0:24] + 0.5 - 12
    arm = np.zeros((24, 24), bool)
    for k, p, q in (('l', -x, y), ('r', x, y), ('u', -y, x), ('d', y, x)):
        if k in meta['arms']:
            arm |= (p > first) & (np.abs(q) < 7)
            rgb[(np.abs(p - first + 0.5) < 0.4) & (np.abs(q) < 7)] *= 0.78  # its shadow
    lum = (rgb @ (0.3, 0.59, 0.11))[..., None] / 80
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
        lum = (rgb @ (0.3, 0.59, 0.11))[..., None] / 78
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


# ==================================================================== torn open
def torn(paint):
    """The same metal, ripped open: one long tear on the faces chosen by tears(), a crack through the necks and
    flanges of shapes that have no free long face."""
    def f(rgb, meta):
        rgb = paint(rgb, meta) if paint else rgb
        mark = meta.get('mark')
        if not mark:
            return rgb
        h, w = rgb.shape[:2]
        y, x = np.mgrid[0:h, 0:w] + 0.5
        kind, arms = meta['kind'], meta.get('arms', '')
        if mark == 'crack':
            if kind == 'rim':  # one thin line across the edge of the flange
                line = np.abs((x if w > h else y) - 9) < 1
                return np.where(line[..., None], rgb * 0.3, rgb)
            d = np.full((h, w), 9.0)
            for k, p, q in (('l', -(x - 12), y), ('r', x - 12, y), ('u', -(y - 12), x), ('d', y - 12, x)):
                if k in arms:
                    d = np.where(p > 7, np.abs(q - 12) - 1, d)
            above = y < 12
        else:
            if kind == 'cube':
                p0, p1, wide = (1.5, 8.5), (12.5, 5.5), 1.9
            elif arms and not set(arms) & set('lr'):
                p0, p1, wide = (13, 3), (11, 21), 2.1
            elif set(arms) & set('lr') and not set(arms) & set('ud'):
                p0, p1, wide = (3, 13), (21, 11), 2.1
            elif arms in ('ld', 'ru', 'lrud'):
                p0, p1, wide = (6.5, 7), (17.5, 17), 2.1
            else:
                p0, p1, wide = (6.5, 16), (17.5, 8), 2.1
            p0, p1 = np.array(p0), np.array(p1)
            n = np.linalg.norm(p1 - p0)
            t = (p1 - p0) / n
            s, q = (x - p0[0]) * t[0] + (y - p0[1]) * t[1], -(x - p0[0]) * t[1] + (y - p0[1]) * t[0]
            q = q - 0.9 * np.sin(np.pi * np.clip(s / n, 0, 1) * 2)  # a slight bend
            half = wide * np.sin(np.pi * np.clip(s / n, 0, 1)) ** 0.8
            d = np.where((s < 0) | (s > n), np.hypot(np.minimum(np.abs(s), np.abs(s - n)), q), np.abs(q) - half)
            above = q < 0 if abs(t[0]) >= abs(t[1]) else q > 0
        wet = np.clip(1 - (d - 1) / 4, 0, 1)[..., None] * 0.22
        rgb = rgb * (1 - wet)
        lip = rgb / np.maximum(rgb.max(-1, keepdims=True), 1) * 60 + np.array((92, 96, 96))
        rgb = np.where(((d >= 0) & (d < 1))[..., None], np.where(above[..., None], lip, rgb * 0.72), rgb)
        return np.where((d < 0)[..., None], np.array((11, 14, 17)), rgb)
    return f


def tears(dirs):
    """Which faces of a shape tear: two free long ones, the top among them if it is free; none: the necks crack."""
    free = [d for d in 'USNEW' if d not in dirs]
    if 'U' in free:
        return free[:2]
    pair = next(([a, b] for a, b in ('SN', 'EW') if a in free and b in free), None)
    return pair or free[:2]


# ==================================================================== inline pieces: valve, check valve, gauge
def flat(name, v=0.5):
    """One colour per side, for parts made of several boxes."""
    def f(c):
        c.fill(name, v)
    f.even = True
    return f


def inline(m, dirs='EW'):
    """The straight pipe with its flanges, on the piece's own sheet."""
    pipe(m, dirs)


def housing(m):
    """The friend's valve block, 18 x 18 x 18."""
    face = {'side': cut(141, 18, 18, 18), 'top': cut(141, 0, 18, 18, True), 'bottom': cut(141, 36, 18, 18)}
    m.box('Housing', (-9, 7, -9), (9, 25, 9),
          {f: Spot(m.sheet.tile(('housing', kind_of(f)), lambda f=f: Tile(face[kind_of(f)], kind='housing', face=kind_of(f)))) for f in FACES})


def mark(base, line='white', wide=2, v=0.8, inset=0):
    """A face with a clear light line along its longer middle."""
    def f(c):
        base(c)
        if c.face in ('front', 'back'):
            c.fill(line, v, (inset, (c.h - wide) // 2, c.w - 2 * inset, wide))
    f.even = True
    return f


def wheel(m, turn, red='valve'):
    """The friend's square hand wheel with its spokes closed up, on a spindle; the light line points along the pipe at
    turn 0 and across it at 90. The far end of the spindle, on the back, shows the same line."""
    steel = flat('steel', 0.42)
    m.box('Seat', (-5, 11, 9), (5, 21, 11), plate('iron', 0.43, False), key='Seat')
    m.box('SeatBack', (-5, 11, -10.5), (5, 21, -9), plate('iron', 0.43, False), key='SeatBack')
    g = m.group('Wheel', (0, 16, 0), rot=('z', turn))
    m.box('Spindle', (-2.5, -2.5, 11), (2.5, 2.5, 13), steel, parent=g)
    paint = flat(red, 0.52)
    r = m.group('Rim', (0, 0, 0), rot=('z', 45), parent=g)
    for name, lo, hi in (('RimUp', (-8, 5, 12.6), (8, 8, 15.4)), ('RimLow', (-8, -8, 12.6), (8, -5, 15.4)),
                         ('RimLeft', (-8, -5, 12.6), (-5, 5, 15.4)), ('RimRight', (5, -5, 12.6), (8, 5, 15.4))):
        m.box(name, lo, hi, paint, parent=r)
    m.box('Bar', (-8.5, -2, 12.8), (8.5, 2, 15.7), mark(paint), parent=g)
    m.box('Spoke', (-1.5, -8.5, 13.1), (1.5, 8.5, 14.9), flat(red, 0.44), parent=g)
    m.box('EndBack', (-4, -2, -12), (4, 2, -10.5), mark(steel), parent=g)


def valve_models(sheet, name, dirs):
    out = {}
    for look, turn in (('Open', 0), ('Half', 45), ('Closed', 90)):
        m = out[look] = Cut(name + '_' + look, sheet)
        inline(m, dirs)
        housing(m)
        wheel(m, turn + (90 if 'U' in dirs else 0))
    return out


VALVE_BOXES = [((-16, 7, -9), (16, 25, 9)), ((-10, 6, 9), (10, 26, 16))]


def valve():
    models = valve_models(Skin('Valve', 'Blocks/Hydrodynamics/Valve/Valve_Texture.png'), 'Valve', 'EW')
    device('Hydro_Valve', 'Valve', 'Valve',
           'Lets water through a pipe or stops it. Use it to turn the wheel. The white line shows how far it is open: along the pipe = open, '
           'slanted = half open, across the pipe = closed.',
           models, [(IRON, 1), (COPPER, 1)], sound=IDS['SFX_VALVE'], icon='Open', boxes=VALVE_BOXES)


def vertical_valve():
    models = valve_models(Skin('ValveVertical', 'Blocks/Hydrodynamics/Valve/Valve_Vertical_Texture.png'), 'Valve_Vertical', 'UD')
    device('Hydro_Valve_Vertical', 'Valve', 'Upright Valve',
           'A valve for a pipe that runs up and down. The white line shows how far it is open: along the pipe = open, slanted = half open, '
           'across the pipe = closed.',
           models, [('Hydro_Valve', 1)], params={'vertical': 1.0}, sound=IDS['SFX_VALVE'], icon='Open',
           boxes=[((-9, 0, -9), (9, 32, 9)), ((-10, 6, 9), (10, 26, 16))])


ARROW = ['......#.....', '......##....', '......###...', '##########..', '############', '############', '##########..', '......###...',
         '......##....', '......#.....']


def check_valve():
    s = Skin('Check_Valve', 'Blocks/Hydrodynamics/Check_Valve/Check_Valve_Texture.png')
    m = Cut('Check_Valve', s)
    inline(m)

    def body(face):
        def make():
            a = {'side': cut(141, 18, 18, 18), 'top': cut(141, 0, 18, 18, True), 'bottom': cut(141, 36, 18, 18)}[kind_of(face)]
            for y, row in enumerate(ARROW if face in ('front', 'back', 'top') else []):
                for x, c in enumerate(row if face != 'back' else row[::-1]):
                    if c != '.':
                        a[y + 4, x + 3] = np.array((214, 214, 206)) * (1.0 if face == 'top' else 0.92 - 0.025 * y)
            return Tile(a, kind='housing', face=face)
        return Spot(s.tile(('body', face), make))
    m.box('Housing', (-9, 7, -9), (9, 25, 9), {f: body(f) for f in FACES})
    device('Hydro_Check_Valve', 'CheckValve', 'Check Valve',
           'Lets water pass only in the direction of the arrow. Its flap shuts when the water tries to run back.',
           m, [(BRONZE, 1), (IRON, 1)], boxes=[((-16, 7, -9), (16, 25, 9))])


def dial(c):
    """White disc, three short marks and one red end sector; the hand is a part of its own."""
    y, x = np.mgrid[0:c.h, 0:c.w] + 0.5
    d, a = np.hypot(x - c.w / 2, y - c.h / 2), np.degrees(np.arctan2(x - c.w / 2, c.h / 2 - y))
    c.fill('char', 0.36).disc(c.w / 2, c.h / 2, c.w / 2, 'white', 0.82)
    red = (d <= c.w / 2) & (d > c.w / 2 - 2.6) & (a >= 45) & (a <= 135)
    c.r[red], c.v[red] = RAMP_IDS['valve'], 0.55
    m = c.w // 2
    for box in ((m, 1, 1, 2), (1, m, 2, 1), (m, c.h - 3, 1, 2)):
        c.fill('char', 0.3, box)


def gauge():
    from .parts import cylinder
    s = Skin('Gauge', 'Blocks/Hydrodynamics/Gauge/Gauge_Texture.png')
    m = Cut('Gauge', s)
    inline(m)
    m.box('Collar', (-4, 8, -8), (4, 24, 8), plate('iron', 0.4, False))
    m.box('Neck', (-3, 13, 8), (3, 19, 9), flat('char', 0.4))
    cylinder(m, 'Case', 'z', (0, 16, 0), 10.6, 9, 13.6, paint=flat('char', 0.42), cap=flat('char', 0.36), n=12)
    m.box('Dial', (-7.5, 8.5, 13), (7.5, 23.5, 14.2), {'front': dial, 'back': None, 'all': flat('char', 0.36)})
    g = m.group('Hand', (0, 16, 14.2), rot=('z', 45))
    m.box('Needle', (-0.6, -0.6, 0), (0.6, 5.6, 0.5), flat('char', 0.12), parent=g)
    device('Hydro_Gauge', 'Gauge', 'Pressure Gauge', 'A piece of pipe with a pressure dial. Use it to read the pressure of the water.',
           m, [(IRON, 1), (COPPER, 1)], boxes=[((-16, 8, -8), (16, 24, 8)), ((-10.6, 5.4, 8), (10.6, 26.6, 14.7))])


# ==================================================================== definitions
PIPE_DIR = 'Blocks/Hydrodynamics/Pipe/'
# id ending -> (name, recipe, how many, resistance, burst head, text)
KINDS = {
    '': ('Pipe', [(IRON, 1)], 4, None, None, 'Carries water. Connects to all pipes and to the water ports of devices.'),
    'Iron': ('Iron Pipe', [(IRON, 2)], 8, 0.012, 80.0, 'Sturdy iron pipe. Holds more pressure than the plain pipe.'),
    'Copper': ('Copper Pipe', [(COPPER, 2)], 8, 0.005, 60.0, 'Smooth copper pipe. Water flows through it with half the resistance.'),
    'Bronze': ('Bronze Pipe', [(BRONZE, 2)], 8, 0.008, 120.0, 'Strong bronze pipe. Holds twice the pressure of the plain pipe.'),
    'Gold': ('Gold Pipe', [(GOLD, 2)], 8, 0.004, 160.0, 'The smoothest pipe, and a strong one, for those who can afford it.'),
    'Zinc': ('Zinc Pipe', [(COPPER, 1), (ROCK, 2)], 4, 0.01, 40.0, 'Cheap zinc pipe. Bursts earlier than the others.'),
    'Reinforced': ('Reinforced Pipe', [(IRON, 4), (BRONZE, 2)], 8, 0.002, 180.0,
                   'Dark painted steel with welded rings, for medium turbines. Holds a water column of 180 metres.'),
    'High_Pressure': ('High Pressure Pipe', [('Hydro_Pipe_Reinforced', 8), (IRON, 6), (BRONZE, 2)], 8, 0.0005, 500.0,
                      'Thick-walled steel with a yellow line at each joint, for large turbines. Holds a water column of 500 metres.'),
}
PAINTS = {**METALS, '': None, 'Reinforced': reinforced, 'High_Pressure': high_pressure}


def pipes():
    sheet = Skin('Pipe', PIPE_DIR + 'Pipe_Texture.png')
    shapes = {s: pipe_model(s, sheet) for s in SHAPES}
    ids = {k: 'Hydro_Pipe' + ('_' + k if k else '') for k in KINDS}
    family = [i + e for i in ids.values() for e in ('', IDS['RUPTURED'])]
    looks = {k: (sheet if not k else sheet.look(PIPE_DIR + f'Pipe_{k}.png', PAINTS[k]),
                 sheet.look(PIPE_DIR + f'Pipe_{k or "Steel"}_Torn.png', torn(PAINTS[k]))) for k in KINDS}
    sheet.build()
    for k, (name, inputs, out, r, burst, text) in KINDS.items():
        chain(ids[k], 'Pipe', name, text + (' Joins every other pipe.' if k else ''), shapes, looks[k][0], inputs, out=out,
              params={'r': r, 'burstHead': burst} if k else None, tag=TAGS['water'], joins=[TAGS['water']], family=family, heavy=True,
              box=8, torn=looks[k][1])


def define():
    pipes()
    valve()
    vertical_valve()
    check_valve()
    gauge()
