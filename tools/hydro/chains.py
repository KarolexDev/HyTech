"""Every connected block: pipes (the friend's and the metal families), wires and cables.

Three sources of shapes:
- Hydro_Pipe: the friend's models, copied, with the missing and the wrong shape put together from its parts.
- Metal pipes: our geometry, textured with the game's own pipe textures BY PATH (class Mosaic: boxes whose faces
  point at chosen pixels). The pixels are only read here for icons and the block colour.
- Wires and cables: painted with the kit; colours share the models, a Dye is the same sheet with one ramp swapped.
"""
import json
import math
import os
import tempfile
import zipfile

import numpy as np

from .base import qmat, quat, r5, read_png, write_json, write_png
from .emit import COPPER, BRONZE, CHARCOAL, FIBRE, GOLD, IRON, DIRS, OPEN, ROCK, SAP, SHAPES, TAGS, chain, shape_state
from .kit import COMMON, FACES, Model, Sheet, _frame, _uv_axes, face_px
from .paint import RAMP_IDS, metal, over

ASSETS = os.environ.get('HYTALE_ASSETS', r'D:\Hytale Game Files\install\release\package\game\latest\Assets.zip')
VEC = {k: np.array(v, float) for k, (_, v) in DIRS.items()}
FACE_DIR = {'right': 'E', 'left': 'W', 'top': 'U', 'bottom': 'D', 'front': 'S', 'back': 'N'}
DIR_FACE = {v: k for k, v in FACE_DIR.items()}
OPP = dict(zip('WENSUD', 'EWSNDU'))
AXIS = dict(W='x', E='x', N='z', S='z', U='y', D='y')
C = np.array([0, 16.0, 0])  # the middle of the cell


def straight(shape):
    """The direction of the run through a shape, or None."""
    return next((d for d in 'WUN' if d in OPEN[shape] and OPP[d] in OPEN[shape]), None)


def along(d, a, b, h, h2=None):
    """Box corners: from a to b along direction d (0 = middle of the cell), half as wide as h across."""
    v = VEC[d]
    side = (1 - np.abs(v)) * h
    p, q = C + v * a, C + v * b
    return np.minimum(p, q) - side, np.maximum(p, q) + side


# ==================================================================== the friend's pipes
class FileSheet:
    """A texture that exists already: `image` for icons; saving writes its models (and, with copy, the texture)."""

    def __init__(self, path, image, copy=False):
        self.path, self.image, self.copy, self.models = path, image, copy, []

    def save(self):
        if self.copy:
            write_png(os.path.join(COMMON, self.path), self.image)
        for m in self.models:
            write_json(os.path.join(COMMON, m.path), m.to_json())


class RawModel(Model):
    def __init__(self, name, sheet, data):
        super().__init__(name, sheet)
        self.data = data

    def to_json(self):
        return self.data


def with_down(flat, up):
    """A flat shape with an opening down: the upper flange and neck of `up`, moved to the bottom. Images are not
    flipped, so the light still comes from above (every flange has its mouth painted on both sides)."""
    m = json.loads(json.dumps(flat))
    origin = m['nodes'][0]
    parts = [n for n in json.loads(json.dumps(up))['nodes'][0]['children'][0]['children']
             if n['name'].startswith(('Flange_Top', 'Pipe_Short_Vertical'))]
    assert len(parts) == 2
    for i, n in enumerate(parts):
        n['position'] = {'x': 0, 'y': 2 if n['name'].startswith('Flange') else 6.5, 'z': 0}
        n['name'], n['id'] = n['name'].split('--')[0].replace('Top', 'Bottom') + '--Down', str(900 + i)
        origin['children'].append(n)
    return m


def visible(nodes):
    """Without hidden parts: pipe_Lflat still carries most other shapes, switched off, from its drawing file."""
    out = []
    for n in nodes:
        n = {**n, 'children': visible(n.get('children', []))}
        if n['children'] or (n['shape']['type'] != 'none' and n['shape'].get('visible', True)):
            out.append(n)
    return out


PIPE_DIR = 'Blocks/Hydrodynamics/Pipe'
PIPE_SOURCE = os.environ.get('HYDRO_PIPE_SOURCE')  # a folder with a new version of the friend's models, to import it


def friend_pipes():
    """Reads the models from our own folder (or from HYDRO_PIPE_SOURCE, to import a new version). TCurvedDown is
    wrong in v06 (it opens up, not down) and XTDown is missing: both are made of a flat shape and the parts of XTUp."""
    src = PIPE_SOURCE or os.path.join(COMMON, PIPE_DIR)
    if PIPE_SOURCE:
        png = [f for f in os.listdir(src) if f.endswith('.png')][0]
    else:
        png = 'Pipe_Texture.png'
    sheet = FileSheet(PIPE_DIR + '/Pipe_Texture.png', read_png(os.path.join(src, png)), copy=True)
    out = {}

    def name(s):
        return 'pipe_' + (shape_state(s) if s not in ('Disconnected', 'FullyConnected') else s.lower())

    def load(s):
        with open(os.path.join(src, name(s) + '.blockymodel'), encoding='utf-8') as f:
            m = json.load(f)
        m['nodes'] = visible(m['nodes'])
        return m
    for s in SHAPES:
        flat = {'XTDown': 'XFlat', 'TCurvedDown': 'LFlat'}.get(s)
        out[s] = RawModel(name(s), sheet, with_down(load(flat), load('XTUp')) if flat else load(s))
    return sheet, out


# ==================================================================== metal pipes from the game's textures
class Mosaic(Model):
    """Boxes whose faces show given pixels of an existing texture."""

    def __init__(self, name, sheet):
        super().__init__(name, sheet, path=f'Blocks/Hydrodynamics/Pipe_Metal/{name}.blockymodel')
        self.tiles = []

    def tile(self, lo, hi, faces, rot=None):
        """faces: {face: (x, y, down, right)}: the texture rectangle starts at (x, y) and its size is the face's;
        `down` is the direction in the model that the texture's downward axis follows, `right` (or None) the same
        for its rightward axis."""
        lo, hi = np.array(lo, float), np.array(hi, float)
        size = hi - lo
        lays = {}
        for f, (x, y, down, right) in faces.items():
            _, u, v, _ = _frame(size, f)
            u, v = u / np.linalg.norm(u), v / np.linalg.norm(v)
            w, h = face_px(size, f)
            for k in range(8):
                lay = {'mirror': {'x': bool(k & 4), 'y': False}, 'angle': 90 * (k & 3)}
                du, dv = _uv_axes(lay)
                if np.dot(du[1] * u + dv[1] * v, down) > 0.9 and (right is None or np.dot(du[0] * u + dv[0] * v, right) > 0.9):
                    break
            else:
                raise ValueError((f, down, right))
            tw, th = (h, w) if k & 1 else (w, h)
            lay['offset'] = {'x': x + (tw if du[0] + dv[0] < 0 else 0), 'y': y + (th if du[1] + dv[1] < 0 else 0)}
            lays[f] = lay
        self.tiles.append(((lo + hi) / 2, size, lays, rot or (0, 0, 0, 1)))

    def to_json(self):
        nodes = []
        for i, (pos, size, lays, rot) in enumerate(self.tiles):
            px = np.maximum(1, np.round(size))
            nodes.append({'id': str(i + 2), 'name': f'Part_{i + 1}', 'position': dict(zip('xyz', map(r5, pos))),
                          'orientation': dict(zip('xyzw', map(r5, rot))),
                          'shape': {'type': 'box', 'offset': {'x': 0, 'y': 0, 'z': 0},
                                    'stretch': dict(zip('xyz', map(r5, size / px))),
                                    'settings': {'isPiece': False, 'size': dict(zip('xyz', map(int, px)))},
                                    'textureLayout': lays, 'unwrapMode': 'custom', 'visible': True, 'doubleSided': False,
                                    'shadingMode': 'flat'}})
        root = {'id': '1', 'name': 'Root', 'position': {'x': 0, 'y': 0, 'z': 0}, 'orientation': {'x': 0, 'y': 0, 'z': 0, 'w': 1},
                'shape': {'type': 'none', 'offset': {'x': 0, 'y': 0, 'z': 0}, 'stretch': {'x': 1, 'y': 1, 'z': 1},
                          'settings': {'isPiece': False}, 'textureLayout': {}, 'unwrapMode': 'custom', 'visible': True,
                          'doubleSided': False, 'shadingMode': 'flat'}, 'children': nodes}
        return {'nodes': [root], 'format': 'prop', 'lod': 'auto'}


# Places in the game's Metal_*.png (all metals share the layout)
FLANGE = (59, 1, 26)     # x, y, size: square flange with bolts in its corners and a 16 px mouth
RIM = (8, 1)             # the edge of a flange: 18 px long, 4 high, bright in the middle
BODY_X, BODY_END = 38, 52  # the middle 14 px of the pipe's skin; its rows end in a contact shadow
ELBOW = (62, 34)         # skin of a bend: openings to the left and down
RIVET = (12, 40)         # 10 x 10 plate with one bolt


def skin(d, faces, length):
    """Pipe skin on `faces`, running along d, with the contact shadow at its far end."""
    return {f: (BODY_X, BODY_END - length, VEC[d], None) for f in faces}


def flange(m, d, a, b, depth_faces=True):
    """18 x 18 flange from four quarters, each with its corner bolt; a < b: from a to b along d."""
    ax = [i for i in range(3) if VEC[d][i] == 0]
    for sb in (-1, 1):
        for sc in (-1, 1):
            off = np.zeros(3)
            off[ax[0]], off[ax[1]] = sb, sc
            lo, hi = along(d, a, b, 0)
            lo, hi = lo + np.minimum(off * 9, 0), hi + np.maximum(off * 9, 0)
            faces = {}
            for f in FACES:
                n = VEC[FACE_DIR[f]]
                _, u, v, _ = _frame(hi - lo, f)
                if abs(n @ VEC[d]) > 0.5:
                    x0, y0, s = FLANGE
                    faces[f] = (x0 + (0 if u @ off < 0 else s - 9), y0 + (0 if v @ off < 0 else s - 9), v / np.linalg.norm(v),
                                u / np.linalg.norm(u))
                elif n @ off > 0.5:
                    run = off - n * (n @ off)
                    faces[f] = (RIM[0] + 9, RIM[1], -VEC[d], run)
            m.tile(lo, hi, faces)


def plug(m, d, at=7):
    """A bolted cap on a closed side."""
    lo, hi = along(d, at, at + 1, 5)
    faces = {}
    for f in FACES:
        n = VEC[FACE_DIR[f]]
        if n @ VEC[d] > 0.5:
            _, _, v, _ = _frame(hi - lo, f)
            faces[f] = (*RIVET, v / np.linalg.norm(v), None)
        elif n @ VEC[d] > -0.5:
            faces[f] = (RIVET[0], 48, VEC[OPP[d]], None)
    m.tile(lo, hi, faces)


def sides(d):
    return [f for f, k in FACE_DIR.items() if k not in (d, OPP[d])]


def metal_pipe(shape, sheet):
    m = Mosaic('Pipe_Metal_' + shape, sheet)
    dirs = OPEN[shape]
    if shape == 'Disconnected':
        flange(m, 'U', 0, 9)
        flange(m, 'D', 0, 9)
        # the four sides: mouths too, as plates on the core
        for d in 'WENS':
            flange(m, d, 9, 9.5)
        return m
    for d in dirs:
        flange(m, d, 12, 16)
    if len(dirs) == 1:
        d = dirs
        m.tile(*along(d, -7, 12, 7), {**skin(d, sides(d), 19), DIR_FACE[OPP[d]]: (BODY_X, 20, VEC['D' if d in 'WENS' else 'S'], None)})
        plug(m, OPP[d])
    elif len(dirs) == 2 and straight(shape):
        for d in dirs:
            m.tile(*along(d, 0, 12, 7), skin(d, sides(d), 12))
    elif len(dirs) == 2:
        elbow(m, *dirs)
    else:
        for d in dirs:
            m.tile(*along(d, 7, 12, 7), skin(d, sides(d), 5))
        run = straight(shape)
        closed = [d for d in 'WENSUD' if d not in dirs]
        if closed:
            faces = {}
            for d in closed:
                r = run if run and run not in (d, OPP[d]) else next(k for k in dirs if k not in (d, OPP[d]))
                faces[DIR_FACE[d]] = (BODY_X, 18, VEC[r], None)
            m.tile(*along('U', -7, 7, 7), faces)
            for d in closed:
                plug(m, d)
    return m


def elbow(m, d1, d2):
    """A bend with a cut-off outer corner, like the game's large pipe corner."""
    a, b = VEC[d1], VEC[d2]
    n = np.cross(a, b)
    flat = [f for f, k in FACE_DIR.items() if abs(VEC[k] @ n) > 0.5]
    for d in (d1, d2):
        m.tile(*along(d, 7, 12, 7), skin(d, sides(d), 5))
    ex, ey = ELBOW

    def block(s0, s1, t0, t1, outer, d):
        p, q = C + a * s0 + b * t0 - n * 7, C + a * s1 + b * t1 + n * 7
        faces = {f: (ex + 7 - s1, ey + 7 + t0, b, -a) for f in flat}
        faces.update({DIR_FACE[outer]: (BODY_X, 30, VEC[d], None)})
        m.tile(np.minimum(p, q), np.maximum(p, q), faces)
    block(0, 7, -7, 7, OPP[d2], d1)
    block(-7, 0, 0, 7, OPP[d1], d2)
    # the corner: a box along d1, its outside facing -d2, turned by 45 degrees
    k, t = 7 * math.sqrt(2) / 2, 4.6
    mid = C - (a + b) * (3.5 - t / 2 / math.sqrt(2))
    p, q = mid - a * k - b * t / 2 - n * 6.9, mid + a * k + b * t / 2 + n * 6.9
    axis = 'xyz'[int(np.argmax(np.abs(n)))]
    rot = next(r for r in (quat(axis, 45), quat(axis, -45)) if (qmat(r) @ b) @ (a + b) > 1.3)
    faces = {f: (62, 55, b, None) for f in flat}
    faces[DIR_FACE[OPP[d2]]] = (BODY_X, 30, a, None)
    m.tile(np.minimum(p, q), np.maximum(p, q), faces, rot)


class GameTexture:
    """A texture of the game, used by its path; the pixels are read only for the icon and the block's colour."""

    def __init__(self, path):
        self.path = path
        with zipfile.ZipFile(ASSETS) as z, tempfile.TemporaryDirectory() as t:
            f = os.path.join(t, 'x.png')
            with open(f, 'wb') as o:
                o.write(z.read('Common/' + path))
            self.image = read_png(f)


# ==================================================================== wires and cables: paint
class DyedSheet(Sheet):
    """A sheet whose copies in other colours are saved with it."""

    def __init__(self, name, path, **kw):
        super().__init__(name, path, **kw)
        self.dyes = []

    def dye(self, path, ramps):
        d = Dye(self, path, ramps)
        self.dyes.append(d)
        return d

    def save(self):
        super().save()
        for d in self.dyes:
            write_png(os.path.join(COMMON, d.path), d.image)


class Dye:
    """The same sheet with colour ramps swapped: {old: new}."""

    def __init__(self, sheet, path, ramps):
        self.path = path
        img = sheet.image.copy()
        for reg in sheet.regions.values():
            c = reg.canvas
            keep = c.r.copy()
            for old, new in ramps.items():
                c.r[keep == RAMP_IDS[old]] = RAMP_IDS[new]
            img[reg.y:reg.y + reg.h, reg.x:reg.x + reg.w] = np.clip(np.round(c.rgba(reg.ao)), 0, 255)
            c.r = keep
        self.image = img


def upright(axis, face):
    """Whether the axis runs up-down on this face (None: it is an end face)."""
    if FACE_DIR[face] in {'x': 'WE', 'y': 'UD', 'z': 'NS'}[axis]:
        return None
    return axis == 'y' or (axis == 'z' and face in ('top', 'bottom'))


def coords(c, lo, hi, axis):
    """Per pixel of a face: position along the axis, and around it (0 .. 4 x thickness)."""
    lo, hi = np.array(lo, float), np.array(hi, float)
    o, u, v, _ = _frame(hi - lo, c.face)
    s, t = np.meshgrid((np.arange(c.w) + 0.5) / c.w, (np.arange(c.h) + 0.5) / c.h)
    p = o + s[..., None] * u + t[..., None] * v
    i = 'xyz'.index(axis)
    j, k = (i + 1) % 3, (i + 2) % 3
    h = (hi - lo)[j] / 2
    y, z = p[..., j], p[..., k]
    face = 'xyz'.index({'E': 'x', 'W': 'x', 'U': 'y', 'D': 'y', 'S': 'z', 'N': 'z'}[FACE_DIR[c.face]])
    pos = FACE_DIR[c.face] in 'EUS'
    if face == j:
        q = z + h if pos else 5 * h - z
    else:
        q = 3 * h - y if pos else 7 * h + y
    return p[..., i] + (lo + hi)[i] / 2, q


def light_side(c):
    c.add({'top': 0.09, 'bottom': -0.12}.get(c.face, 0))


def strands(ramp='copper'):
    """Twisted bare wire: strands winding around the box."""
    def make(lo, hi, axis):
        def f(c):
            if upright(axis, c.face) is None:
                c.fill(ramp, 0.62).disc(c.w / 2, c.h / 2, 1.1, v=0.4)
                return
            a, q = coords(c, lo, hi, axis)
            c.fill(ramp, 0.52).round_(0.06, upright(axis, c.face))
            c.v += np.array([0.17, 0.13, -0.02, -0.27])[np.floor((a + q) % 4).astype(int)]
            light_side(c)
        return f
    return make


def sheath(ramp, v=0.5, amp=0.17, tracer=8):
    """Woven round sheath with a lighter tracer thread winding around it."""
    def make(lo, hi, axis):
        def f(c):
            up = upright(axis, c.face)
            if up is None:
                c.fill(ramp, v - 0.12).disc(c.w / 2, c.h / 2, 1.1, 'copper', 0.62)
                return
            a, q = coords(c, lo, hi, axis)
            c.fill(ramp, v).round_(amp, up)
            c.v += np.where(np.floor((a + q) % 4) < 2, 0.02, -0.02)
            c.v += np.where(np.floor((a - q) % tracer) < 1, 0.15, 0)
            light_side(c)
        return f
    return make


def twin(ramp, v=0.48, amp=0.15):
    """Two cores side by side under one sheath: two soft ridges with a groove between them."""
    def make(lo, hi, axis):
        def f(c):
            up = upright(axis, c.face)
            if up is None:
                c.fill('rubber', 0.3)
                for x, y in ((0.28, 0.5), (0.72, 0.5)):
                    c.disc(c.w * x, c.h * y, 1.3, 'copper', 0.65)
                return
            n = c.w if up else c.h
            c.fill(ramp, v).blotch(0.03, 5)
            for i in (0, 1):
                b = (i * n // 2, 0, n // 2, c.h) if up else (0, i * n // 2, c.w, n // 2)
                c.round_(amp, up, 0.4, box=b)
                c.add(0.05 - 0.09 * i, b)
            c.add(-0.13, (n // 2, 0, 1, c.h) if up else (0, n // 2, c.w, 1))
            light_side(c)
        return f
    return make


def braid(lo, hi, axis):
    """Copper wire mesh woven around the armoured cable."""
    def f(c):
        up = upright(axis, c.face)
        if up is None:
            return twin('rubber')(lo, hi, axis)(c)
        a, q = coords(c, lo, hi, axis)
        c.fill('copper', 0.47).round_(0.15, up)
        i, j = np.floor((a + q) % 4).astype(int), np.floor((a - q) % 4).astype(int)
        c.v += np.where(i < 2, 0.12, 0) + np.where(j < 2, 0.03, -0.05)
        light_side(c)
    return f


def band(ramp='brass', v=0.6):
    return over(metal(ramp, v, worn=0.2, grime=0.0), light_side)


# ==================================================================== wires and cables: geometry
class Line:
    """How a wire or cable is built. h: half its thickness; bend: how early it turns; paint(lo, hi, axis)."""

    def __init__(self, prefix, sheet, h, bend, paint, joint, end=None, middle=None, core=None):
        self.prefix, self.sheet, self.h, self.bend, self.paint = prefix, sheet, h, bend, paint
        self.joint, self.end, self.middle, self.core = joint, end, middle, core

    def shapes(self):
        return {s: self.model(s) for s in SHAPES}

    def seg(self, m, d, a, b, name='Run'):
        if self.end:  # the coupling closes the end
            a, b = max(a, -14), min(b, 14)
        lo, hi = along(d, a, b, self.h)
        paint = {'all': self.paint(lo, hi, AXIS[d])}
        if a > -14:
            paint[DIR_FACE[OPP[d]]] = None  # this end is inside a bend, a joint or a ferrule
        m.box(f'{name}_{d}_{a}_{b}'.replace('.', 'p').replace('-', 'm'), lo, hi, paint)

    def model(self, shape):
        m = Model(f'{self.prefix}_{shape}', self.sheet)
        dirs = OPEN[shape]
        if shape == 'Disconnected':
            self.seg(m, 'W', -8, 8)
            for d in 'WE':
                self.cut(m, d, 8)
            return m
        if self.end:
            for d in dirs:
                self.end(m, d)
        if len(dirs) == 1:
            self.seg(m, dirs, -3, 16)
            self.cut(m, OPP[dirs], 3)
        elif len(dirs) == 2 and straight(shape):
            self.seg(m, dirs[0], -16, 16)
            if self.middle:
                self.middle(m, dirs[0])
        elif len(dirs) == 2:
            for d in dirs:
                self.seg(m, d, round(self.bend - self.h * math.tan(math.pi / 8), 2), 16, 'Run' + ''.join(dirs))
            self.turn(m, *dirs)
        else:
            for d in dirs:
                self.seg(m, d, 2, 16)
            self.joint(m, dirs)
        return m

    def cut(self, m, d, at):
        """An open end: a ferrule and the bare core(s)."""
        self.core(m, d, at)

    def turn(self, m, d1, d2):
        a, b = VEC[d1], VEC[d2]
        n = np.cross(a, b)
        s, h = self.bend, self.h
        k = s * math.sqrt(2) / 2 + h * math.tan(math.pi / 8)
        mid = C + (a + b) * s / 2
        p, q = mid - a * k - b * h - n * (h - 0.1), mid + a * k + b * h + n * (h - 0.1)
        lo, hi = np.minimum(p, q), np.maximum(p, q)
        axis = 'xyz'[int(np.argmax(np.abs(n)))]
        rot = next((axis, g) for g in (45, -45) if abs((qmat(quat(axis, g)) @ a) @ (a - b)) > 1.3)
        m.box(f'Bend_{d1}{d2}', lo, hi, self.paint(lo, hi, AXIS[d1]), rot=rot, ao=False)


def ring(m, name, d, a, b, h, paint):
    m.box(f'{name}_{d}_{a}'.replace('.', 'p').replace('-', 'm'), *along(d, a, b, h), paint)


def screw(ramp='brass'):
    def f(c):
        c.disc(c.w / 2, c.h / 2, min(c.w, c.h) / 2 - 0.8, ramp, 0.62, rim=0.3)
        y = c.h // 2
        c.fill('dark', 0.35, (c.w // 2 - 1, y - (c.h % 2 == 0), 2, 1))
    return f


def wire_joint(material):
    """The 6 x 6 x 6 joint of wires with a screw on every free side."""
    def f(m, dirs):
        m.box('Joint', (-3, 13, -3), (3, 19, 3), {DIR_FACE[d]: material if d in dirs else over(material, screw()) for d in 'WENSUD'},
              key='Joint_' + dirs)
    return f


def wire_core(m, d, at):
    ring(m, 'Ferrule', d, at - 1, at + 1, 2.5, band())
    lo, hi = along(d, at + 1, at + 4, 1)
    m.box(f'Core_{d}_{at}', lo, hi, strands()(lo, hi, AXIS[d]))


def cable_core(collar):
    def f(m, d, at):
        ring(m, 'Collar', d, at - 1, at + 1, 4.5, collar)
        side = VEC['S'] if AXIS[d] != 'z' else VEC['E']
        for i in (-1, 1):
            p, q = along(d, at + 1, at + 4, 1)
            m.box(f'Core_{d}_{at}_{i + 1}', p + side * 2 * i, q + side * 2 * i, metal('copper', 0.62))
    return f


def coupling(paint):
    def f(m, d):
        def mouth(c):
            for i in (-1, 1):
                c.disc(c.w / 2 + 2 * i, c.h / 2, 1.8, 'dark', 0.1).disc(c.w / 2 + 2 * i, c.h / 2, 1.1, 'copper', 0.62)
        ring(m, 'Coupling', d, 13, 16, 5, {DIR_FACE[d]: over(paint, mouth), 'all': paint})
    return f


def cable_joint(frame, lid):
    """Junction box, 12 x 12 x 12, with a lid in the cable's colour on every free side."""
    def panel(c):
        c.panel((2, 2, c.w - 4, c.h - 4), lid, 0.5, raised=True)
        for x in (3, c.w - 5):
            c.rivet(x, c.h // 2 - 1, 'brass')

    def f(m, dirs):
        m.box('Junction', (-6, 10, -6), (6, 22, 6), {DIR_FACE[d]: frame if d in dirs else over(frame, panel) for d in 'WENSUD'},
              key='Junction_' + dirs)
    return f


# ==================================================================== definitions
# name -> (texture ramp, dye ingredient)
COLOURS = {
    'Red': ('red', 'Plant_Flower_Common_Red'), 'Black': ('rubber', CHARCOAL), 'Blue': ('blue', 'Plant_Flower_Common_Blue'),
    'Green': ('green', 'Plant_Flower_Common_Lime'), 'Yellow': ('yellow', 'Plant_Flower_Common_Yellow'),
    'White': ('white', 'Plant_Flower_Common_White'), 'Orange': ('orange', 'Plant_Flower_Common_Orange'),
    'Purple': ('purple', 'Plant_Flower_Common_Purple')}
WIRE_BOX = ((-6, 10, -6), (6, 22, 6))
CABLE_BOX = ((-7, 9, -7), (7, 23, 7))


def coloured(kind, neutral_tag, neutral, coloured_ids):
    """tag, joins and family per block: colours join themselves, the neutral blocks and devices; neutral joins all."""
    prefix = 'HydroWire' if kind == 'wire' else 'HydroCable'
    tags = {i: prefix + i.rsplit('_', 1)[1] for i in coloured_ids}
    out = {i: dict(tag=neutral_tag, joins=[TAGS[kind], neutral_tag, *tags.values()], family=[*neutral, *coloured_ids]) for i in neutral}
    out.update({i: dict(tag=t, joins=[TAGS[kind], neutral_tag, t], family=[*neutral, i]) for i, t in tags.items()})
    return out


def define():
    # ---------------------------------------------------------------- pipes
    metals = {'Iron': (IRON, 0.012, 80.0, 'Sturdy iron pipe. Holds more pressure than the plain pipe.'),
              'Copper': (COPPER, 0.005, 60.0, 'Smooth copper pipe. Water flows through it with half the resistance.'),
              'Bronze': (BRONZE, 0.008, 120.0, 'Strong bronze pipe. Holds twice the pressure of the plain pipe.'),
              'Gold': (GOLD, 0.004, 160.0, 'The smoothest and strongest pipe, for those who can afford it.'),
              'Zinc': (None, 0.01, 40.0, 'Cheap zinc pipe. Bursts earlier than the others.')}
    family = ['Hydro_Pipe'] + ['Hydro_Pipe_' + k for k in metals]
    water = dict(tag=TAGS['water'], joins=[TAGS['water']], family=family, heavy=True)
    sheet, shapes = friend_pipes()
    chain('Hydro_Pipe', 'Pipe', 'Pipe', 'Carries water. Connects to all pipes and to the water ports of devices.',
          shapes, sheet, [(IRON, 1)], out=4, **water)
    tex = {k: GameTexture(f'Blocks/Structures/Pillars/Pillar_Base_Textures/Metal_{k}.png') for k in metals}
    skin_sheet = FileSheet(tex['Iron'].path, tex['Iron'].image)
    shapes = {s: metal_pipe(s, skin_sheet) for s in SHAPES}
    for k, (bar, r, burst, text) in metals.items():
        inputs = [(bar, 2)] if bar else [(COPPER, 1), (ROCK, 2)]
        chain('Hydro_Pipe_' + k, 'Pipe', k + ' Pipe', text + ' Joins every other pipe.', shapes, tex[k], inputs, out=8 if bar else 4,
              params={'r': r, 'burstHead': burst}, **water)

    # ---------------------------------------------------------------- wires
    bare = ['Hydro_Wire', 'Hydro_Wire_Iron', 'Hydro_Wire_Gold']
    colours = ['Hydro_Wire_' + k for k in COLOURS]
    link = coloured('wire', 'HydroWireBare', bare, colours)
    folder = 'Blocks/Hydrodynamics/Wire/'
    porcelain = over(metal('ceramic', 0.66, worn=0.1, grime=0), light_side)
    sheet = DyedSheet('WireBare', folder + 'Wire_Bare_Copper.png')
    shapes = Line('Wire_Bare', sheet, 2, 3, strands(), wire_joint(porcelain), core=wire_core,
                  middle=lambda m, d: bead(m, d, porcelain)).shapes()
    sheet.build()
    chain('Hydro_Wire', 'Wire', 'Bare Copper Wire', 'Bare wire. Touching it while it is live hurts. Joins every wire.', shapes, sheet,
          [(COPPER, 1)], out=8, box=WIRE_BOX, **link['Hydro_Wire'])
    chain('Hydro_Wire_Iron', 'Wire', 'Bare Iron Wire', 'Cheap bare wire with a high resistance. Touching it while it is live hurts.',
          shapes, sheet.dye(folder + 'Wire_Bare_Iron.png', {'copper': 'steel'}), [(IRON, 1)], out=8,
          params={'r': 0.06, 'maxCurrent': 25.0}, box=WIRE_BOX, **link['Hydro_Wire_Iron'])
    chain('Hydro_Wire_Gold', 'Wire', 'Bare Gold Wire', 'Fine bare wire with a low resistance. Touching it while it is live hurts.',
          shapes, sheet.dye(folder + 'Wire_Bare_Gold.png', {'copper': 'gold', 'brass': 'copper'}), [(GOLD, 1)], out=8,
          params={'r': 0.004, 'maxCurrent': 80.0}, box=WIRE_BOX, **link['Hydro_Wire_Gold'])
    sheet = DyedSheet('WireInsulated', folder + 'Wire_Red.png')
    shapes = Line('Wire_Insulated', sheet, 2, 3, sheath('red'), wire_joint(over(metal('red', 0.5, worn=0.1), light_side)),
                  core=wire_core).shapes()
    sheet.build()
    for k, (ramp, dye) in COLOURS.items():
        chain('Hydro_Wire_' + k, 'Wire', k + ' Wire', 'Insulated wire, safe to touch. Joins devices, bare wires and its own colour.',
              shapes, sheet if k == 'Red' else sheet.dye(folder + f'Wire_{k}.png', {'red': ramp}),
              [('Hydro_Wire', 8), (SAP, 1), (dye, 1)], out=8, params={'insulated': 1.0}, box=WIRE_BOX, **link['Hydro_Wire_' + k])

    # ---------------------------------------------------------------- cables
    neutral = ['Hydro_Cable', 'Hydro_Cable_Heavy']
    names = [k for k in COLOURS if k != 'Black']
    link = coloured('cable', 'HydroCablePlain', neutral, ['Hydro_Cable_' + k for k in names])
    folder = 'Blocks/Hydrodynamics/Cable/'
    dark = over(metal('dark', 0.5, worn=0.2, grime=0), light_side)
    brass = band('brass')
    sheet = DyedSheet('CableTwin', folder + 'Cable_Red.png')
    shapes = Line('Cable_Twin', sheet, 4, 6, twin('red'), cable_joint(dark, 'red'), end=coupling(dark), core=cable_core(brass)).shapes()
    sheet.build()
    chain('Hydro_Cable', 'Cable', 'Cable', 'Two insulated wires in one sheath, safe to touch. Joins cables of every colour.', shapes,
          sheet.dye(folder + 'Cable_Black.png', {'red': 'rubber'}), [(COPPER, 1), (SAP, 1), (FIBRE, 1)], out=4, box=CABLE_BOX,
          **link['Hydro_Cable'])
    for k in names:
        ramp, dye = COLOURS[k]
        chain('Hydro_Cable_' + k, 'Cable', k + ' Cable',
              'Two insulated wires in one sheath, safe to touch. Joins devices, plain cables and its own colour.', shapes,
              sheet if k == 'Red' else sheet.dye(folder + f'Cable_{k}.png', {'red': ramp}),
              [('Hydro_Cable', 8), (dye, 1)], out=8, box=CABLE_BOX, **link['Hydro_Cable_' + k])
    sheet = Sheet('CableHeavy', folder + 'Cable_Heavy.png')
    iron = over(metal('iron', 0.52, grime=0), light_side)
    shapes = Line('Cable_Heavy', sheet, 4, 6, braid, cable_joint(iron, 'copper'), end=coupling(iron), core=cable_core(iron),
                  middle=lambda m, d: ring(m, 'Armour', d, -2, 2, 4.5, iron)).shapes()
    chain('Hydro_Cable_Heavy', 'Cable', 'Heavy Cable', 'Thick armoured cable for large currents. Joins cables of every colour.', shapes,
          sheet, [('Hydro_Cable', 4), (COPPER, 2), (IRON, 1)], out=4, params={'r': 0.003, 'maxCurrent': 150.0}, box=CABLE_BOX,
          **link['Hydro_Cable_Heavy'])


def bead(m, d, paint):
    """A porcelain bead on a straight wire."""
    ring(m, 'Bead', d, -2, 2, 3, paint)
    for s in (-1, 1):
        ring(m, 'Crimp', d, min(2 * s, 3 * s), max(2 * s, 3 * s), 2.5, band())
