"""The model kit: boxes -> .blockymodel + painted texture sheet with baked ambient occlusion, plus a renderer.

Units: 32 per block, origin at the bottom centre of the origin block: that block spans x, z in [-16, 16], y in
[0, 32]; the next block to the east spans x in [16, 48]. front = +Z (south), back = -Z, right = +X (east),
left = -X (west), top = +Y, bottom = -Y.

    sheet = Sheet('Pump', 'Blocks/HyTech/Pump/Pump_Texture.png')
    m = Model('Pump', sheet)
    m.box('Base', (-14, 0, -10), (46, 4, 10), {'all': metal('iron'), 'top': over(metal('iron'), lambda c: c.rivets())})
    wheel = m.group('Wheel', (0, 16, 12))                      # a pivot; children use coordinates relative to it
    m.box('Spoke', (-1, -8, -1), (1, 8, 1), metal('red'), parent=wheel, rot=('z', 45))

Look variants of one block are several Models on one Sheet. A box is identified by its name (or `key`): a second
model using the same name with the same size and the same place reuses the pixels already painted; give another
name or key when its paint differs.
"""
import hashlib
import inspect
import math
import os
import zlib

import numpy as np

from .base import write_png, write_json, quat, qmul, qmat, r5
from .paint import RAMP_IDS, Canvas
from .zfight import fights

FACES = ('front', 'back', 'right', 'left', 'top', 'bottom')
SIDES = ('front', 'back', 'right', 'left')
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RES = os.path.join(ROOT, 'src', 'main', 'resources')
COMMON = os.path.join(RES, 'Common')
SERVER = os.path.join(RES, 'Server')
AO_RAYS, AO_DIST = 48, 9.0
AO_FLOOR = 0.42   # the darkest a visible texel gets
GAP = 0.06        # between two faces that would else lie in one plane
AXIS_OF = {'right': 0, 'left': 0, 'top': 1, 'bottom': 1, 'front': 2, 'back': 2}
DAY = 0.12, 0.2   # the pipes' steel: how much lighter its tops and darker its undersides are, as the friend paints them
SKY = 0.17        # how much brighter a face looking up is than one looking sideways


def rotation(rot):
    """None, a quaternion, (axis, degrees) or a list of (axis, degrees) applied first to last."""
    if rot is None:
        return 0.0, 0.0, 0.0, 1.0
    if isinstance(rot, list):
        q = (0.0, 0.0, 0.0, 1.0)
        for a, d in rot:
            q = qmul(quat(a, d), q)
        return q
    return quat(*rot) if len(rot) == 2 else tuple(rot)


def face_px(size, face):
    """Texture pixels of a face; sizes are rounded, small rests are stretched."""
    x, y, z = (max(1, int(round(s))) for s in size)
    return {'front': (x, y), 'back': (x, y), 'right': (z, y), 'left': (z, y), 'top': (x, z), 'bottom': (x, z)}[face]


class Region:
    def __init__(self, w, h, canvas, ao):
        self.w, self.h, self.canvas, self.ao = w, h, canvas, ao
        self.x = self.y = 0


class Sheet:
    """One texture. `path` is relative to resources/Common."""

    def __init__(self, name, path=None, max_width=256):
        self.name = name
        self.path = path or f'Blocks/HyTech/{name}/{name}_Texture.png'
        self.max_width = max_width
        self.regions = {}
        self.models = []
        self.image = None
        self.settled = False    # True: faces that would flicker are moved apart before painting (Model.settle)

    def build(self):
        """Paints and packs everything; call once, after all models on the sheet are complete."""
        for m in self.models:
            m._paint()
        regs = sorted(self.regions.values(), key=lambda r: (-r.h, -r.w))
        area = sum((r.w) * (r.h) for r in regs)
        best = None
        for width in range(32, max(self.max_width, max(r.w for r in regs) + 31) // 32 * 32 + 1, 32):
            if width < max(r.w for r in regs):
                continue
            pos, H = self._shelves(regs, width)
            H = max(32, (H + 31) // 32 * 32)
            score = width * H * (1 + 0.15 * abs(math.log2(width / H)))
            if best is None or score < best[0]:
                best = (score, width, H, pos)
        _, W, H, pos = best
        img = np.zeros((H, W, 4))
        for r, (x, y) in zip(regs, pos):
            r.x, r.y = x, y
            img[y:y + r.h, x:x + r.w] = r.canvas.rgba(r.ao)
        self.image = np.clip(np.round(img), 0, 255).astype(np.uint8)
        return self

    @staticmethod
    def _shelves(regs, width):
        shelves, pos, y = [], [], 0  # shelf: [x, y, h]
        for r in regs:
            for s in shelves:
                if s[0] + r.w <= width and r.h <= s[2]:
                    pos.append((s[0], s[1]))
                    s[0] += r.w
                    break
            else:
                shelves.append([r.w, y, r.h])
                pos.append((0, y))
                y += r.h
        return pos, y

    def save(self):
        write_png(os.path.join(COMMON, self.path), self.image)
        for m in self.models:
            write_json(os.path.join(COMMON, m.path), m.to_json())


class Node:
    def __init__(self, name, pos, rot, size=None, paint=None, shade='flat', key=None, ao=True, double=False, dense=1):
        self.name, self.pos, self.rot, self.size = name, np.array(pos, float), rotation(rot), size
        self.paint, self.shade, self.key, self.ao, self.double = paint, shade, key or name, ao, double
        self.dense = dense      # texture pixels per unit
        self.children, self.layout = [], {}


class Model:
    """`path` is relative to resources/Common (default: next to the sheet, <name>.blockymodel)."""

    def __init__(self, name, sheet, path=None, fmt='prop'):
        self.name, self.sheet, self.fmt = name, sheet, fmt
        self.path = path or os.path.dirname(sheet.path) + f'/{name}.blockymodel'
        self.root = Node('Root', (0, 0, 0), None)
        self.names = {}
        self.painted = False
        sheet.models.append(self)

    def _name(self, name):
        n = self.names.get(name, 0)
        self.names[name] = n + 1
        return name if n == 0 else f'{name}_{n + 1}'

    def group(self, name, pivot, rot=None, parent=None):
        """A pivot node. Children's coordinates are relative to it; animate it by its name."""
        n = Node(self._name(name), pivot, rot)
        (parent or self.root).children.append(n)
        return n

    def box(self, name, lo, hi, paint, parent=None, rot=None, shade='flat', key=None, ao=True, dense=1):
        """A box from corner lo to corner hi. rot: turns it about its centre, ('z', 45) or a list of turns.

        paint: a painter function(canvas), or a dict: face name, 'side' (the four sides), 'ends' (left and
        right) or 'all' -> painter; the most specific key wins; a face mapped to None is left out.
        shade: 'flat', 'standard' (soft light by normal), 'fullbright' (light sources, always at full light).
        ao=False: no baked occlusion (lit parts). dense=2: twice as many pixels, for signs only."""
        size = tuple(float(b) - float(a) for a, b in zip(lo, hi))
        assert min(size) > 0.2, (self.name, name, lo, hi)
        for s in size:
            k = s / max(1, round(s))
            assert 0.7 <= k <= 1.3 or s < 1.5, f'{self.name}/{name}: size {size} stretches pixels by {k:.2f} (keep 0.7..1.3)'
        real = self._name(name)
        n = Node(real, [(a + b) / 2 for a, b in zip(lo, hi)], rot, size, paint, shade, key or real, ao, dense=dense)
        (parent or self.root).children.append(n)
        return n

    # ------------------------------------------------------------ painting
    def _boxes(self):
        """(node, rotation matrix, centre) of every box in model space."""
        out = []

        def walk(n, R, T):
            Rl, Tl = R @ qmat(n.rot), T + R @ n.pos
            if n.size:
                out.append((n, Rl, Tl))
            for c in n.children:
                walk(c, Rl, Tl)
        walk(self.root, np.eye(3), np.zeros(3))
        return out

    def bounds(self):
        pts = [T + R @ (np.array(n.size) / 2 * s) for n, R, T in self._boxes()
               for s in np.array(np.meshgrid([-1, 1], [-1, 1], [-1, 1])).T.reshape(-1, 3)]
        return np.min(pts, 0), np.max(pts, 0)

    def painter(self, n, f):
        """The paint of a face, None: left out."""
        p = n.paint
        if isinstance(p, dict):
            for k in (f, 'ends' if f in ('left', 'right') else None, 'side' if f in SIDES else None, 'all'):
                if k in p:
                    return p[k]
            raise KeyError(f'{self.name}/{n.name}: no paint for {f}')
        return p

    def settle(self):
        """Moves faces that lie in one plane apart by GAP: the smaller box grows outwards, or, at the border of a cell,
        the larger one shrinks, so that details stay visible and nothing leaves its cell."""
        for _ in range(12):
            boxes = self._boxes()
            pairs = fights([(np.array(n.size) / 2, R, T, [f for f in FACES if self.painter(n, f)], n.double) for n, R, T in boxes])
            if not pairs:
                return
            moved = set()
            for a, fa, b, fb, _ in pairs:
                if a in moved or b in moved:
                    continue
                small, large = sorted(((a, fa), (b, fb)), key=lambda x: np.prod(face_px(boxes[x[0]][0].size, x[1])))
                n, R, T = boxes[small[0]]
                out = R @ _frame(n.size, small[1])[3]
                k = int(np.argmax(np.abs(out)))
                edge = (T + out * np.array(n.size)[AXIS_OF[small[1]]] / 2)[k] + (0 if k == 1 else 16)
                border = abs(out[k]) > 0.999 and abs(edge / 32 - round(edge / 32)) < 0.003
                (i, f), d = (large, -GAP) if border else (small, GAP)
                n, axis = boxes[i][0], AXIS_OF[f]
                size = list(n.size)
                size[axis] += d
                n.pos = n.pos + qmat(n.rot) @ (_frame(n.size, f)[3] * d / 2)
                n.size = tuple(size)
                moved |= {a, b}

    def _paint(self):
        if self.painted:
            return
        self.painted = True
        if self.sheet.settled:
            self.settle()
        boxes = self._boxes()
        regions = self.sheet.regions
        todo = []
        for n, R, T in boxes:
            for f in FACES:
                p = self.painter(n, f)
                if p is None:
                    continue
                w, h = face_px(np.array(n.size) * n.dense, f)
                key = (n.key, f, w, h)
                if key not in regions:
                    c = Canvas(w, h, f, zlib.crc32(repr((self.sheet.name,) + key).encode()))
                    _, u, down, out = _frame(n.size, f)
                    if abs((R @ out)[1]) < 0.35 and (R @ down)[1] < -0.5 * np.linalg.norm(down):
                        c.low = max(0.0, float((T + R @ (out * np.array(n.size) / 2 + down / 2))[1]))
                    p(c)
                    up = float((R @ _frame(n.size, f)[3])[1])
                    c.sky = up
                    c.v += (DAY[0] if up > 0 else DAY[1]) * up * (c.r == RAMP_IDS['iron'])
                    c.scuff().chip()
                    regions[key] = Region(w, h, c, np.ones((h, w)))
                    if c.raw is None and n.ao and n.shade != 'fullbright':
                        todo.append((regions[key], n, R, T, f))
                n.layout[f] = regions[key]
        if todo:
            _bake(todo, boxes)

    # ------------------------------------------------------------ json
    def to_json(self):
        count = [0]

        def node(n):
            count[0] += 1
            sh = {'type': 'box' if n.size else 'none', 'offset': {'x': 0, 'y': 0, 'z': 0}, 'stretch': {'x': 1, 'y': 1, 'z': 1},
                  'settings': {'isPiece': False}, 'textureLayout': {}, 'unwrapMode': 'custom', 'visible': True,
                  'doubleSided': n.double, 'shadingMode': n.shade}
            if n.size:
                px = [max(1, int(round(s * n.dense))) for s in n.size]
                sh['settings']['size'] = dict(zip('xyz', px))
                sh['stretch'] = {a: r5(s / p) for a, s, p in zip('xyz', n.size, px)}
                for f, r in n.layout.items():
                    sh['textureLayout'][f] = {'offset': {'x': r.x, 'y': r.y}, 'mirror': {'x': False, 'y': False}, 'angle': 0}
            j = {'id': str(count[0]), 'name': n.name, 'position': dict(zip('xyz', map(r5, n.pos))),
                 'orientation': dict(zip('xyzw', map(r5, n.rot))), 'shape': sh}
            if n.children:
                j['children'] = [node(c) for c in n.children]
            return j
        return {'nodes': [node(self.root)], 'format': self.fmt, 'lod': 'auto'}


def _frame(size, face):
    """Origin (top left corner), u and v directions (full face) and normal, in the box's frame."""
    x, y, z = np.array(size) / 2
    o, u, v = {
        'front': ((-x, y, z), (2 * x, 0, 0), (0, -2 * y, 0)), 'back': ((x, y, -z), (-2 * x, 0, 0), (0, -2 * y, 0)),
        'right': ((x, y, z), (0, 0, -2 * z), (0, -2 * y, 0)), 'left': ((-x, y, -z), (0, 0, 2 * z), (0, -2 * y, 0)),
        'top': ((-x, y, -z), (2 * x, 0, 0), (0, 0, 2 * z)), 'bottom': ((-x, -y, z), (2 * x, 0, 0), (0, 0, -2 * z))}[face]
    n = np.zeros(3)
    n[{'r': 0, 'l': 0, 't': 1}.get(face[0], 1 if face == 'bottom' else 2)] = 1 if face in ('front', 'right', 'top') else -1
    return np.array(o, float), np.array(u, float), np.array(v, float), n


def _hemisphere(n):
    """n directions around +z, cosine weighted (a fixed spiral, so every bake is the same)."""
    i = np.arange(n) + 0.5
    r, a = np.sqrt(i / n), i * 2.399963
    return np.stack([r * np.cos(a), r * np.sin(a), np.sqrt(1 - i / n)], 1)


AO_STORE = os.path.join(ROOT, 'build', 'hytech-shadows')


def _bake(todo, boxes):
    """The shadows of a model; those of shapes that were computed before come from build/hytech-shadows (safe to delete)."""
    ids = {id(b[0]): i for i, b in enumerate(boxes)}
    h = hashlib.sha1(repr((AO_RAYS, AO_DIST, AO_FLOOR, SKY, inspect.getsource(_bake_now), inspect.getsource(_spread))).encode())
    for reg, n, R, T, f in todo:
        h.update(repr((reg.w, reg.h, ids[id(n)], f)).encode())
    for n, R, T in boxes:
        h.update(repr((n.shade == 'fullbright', np.round(np.array(n.size, float), 6).tolist())).encode())
        h.update((np.round(np.concatenate([np.ravel(R), np.ravel(T)]).astype(float), 6) + 0.0).tobytes())
    path = os.path.join(AO_STORE, h.hexdigest() + '.npy')
    try:
        flat = np.load(path)
    except (OSError, ValueError, EOFError):
        _bake_now(todo, boxes)
        os.makedirs(AO_STORE, exist_ok=True)
        part = f'{path}.{os.getpid()}.npy'
        np.save(part, np.concatenate([reg.ao.ravel() for reg, *_ in todo]))
        os.replace(part, path)
        return
    k = 0
    for reg, *_ in todo:
        reg.ao = flat[k:k + reg.w * reg.h].reshape(reg.h, reg.w).copy()
        k += reg.w * reg.h


def _bake_now(todo, boxes):
    """Ambient occlusion per texel: rays against every other box and, half as dark, the floor."""
    dirs = _hemisphere(AO_RAYS)
    P, D, N, owner, count = [], [], [], [], []
    ids = {id(b[0]): i for i, b in enumerate(boxes)}
    for reg, n, R, T, f in todo:
        o, u, v, nn = _frame(n.size, f)
        s, t = np.meshgrid((np.arange(reg.w) + 0.5) / reg.w, (np.arange(reg.h) + 0.5) / reg.h)
        p = (o + s[..., None] * u + t[..., None] * v).reshape(-1, 3) + nn * 0.05
        p = p @ R.T + T
        nw = R @ nn
        a = np.array([1.0, 0, 0]) if abs(nw[0]) < 0.8 else np.array([0, 1.0, 0])
        tx = np.cross(nw, a)
        tx /= np.linalg.norm(tx)
        d = dirs @ np.stack([tx, np.cross(nw, tx), nw])
        P.append(np.repeat(p, AO_RAYS, 0))
        D.append(np.tile(d, (len(p), 1)))
        N.append(np.tile(nw, (len(p), 1)))
        owner.append(np.full(len(p) * AO_RAYS, ids[id(n)]))
        count.append(len(p))
    P, D, N, owner = np.concatenate(P), np.concatenate(D), np.concatenate(N), np.concatenate(owner)
    near = np.full(len(P), AO_DIST)
    texel, own = P[::AO_RAYS], owner[::AO_RAYS]
    for i, (n, R, T) in enumerate(boxes):
        if n.shade == 'fullbright':
            continue
        hs = np.array(n.size) / 2
        reach = np.linalg.norm(hs) + AO_DIST
        t = np.nonzero((own != i) & (((texel - T) ** 2).sum(1) < reach * reach))[0]
        t = t[((T - texel[t]) * N[t]).sum(1) + np.abs(N[t] @ R) @ hs > 0]   # the box reaches in front of the face
        if not len(t):
            continue
        sel = (t[:, None] * AO_RAYS + np.arange(AO_RAYS)).ravel()
        p, d = (P[sel] - T) @ R, D[sel] @ R
        d = np.where(np.abs(d) < 1e-9, 1e-9, d)
        t0, t1 = (-hs - p) / d, (hs - p) / d
        lo, hi = np.minimum(t0, t1).max(1), np.maximum(t0, t1).min(1)
        hit = (hi > np.maximum(lo, 0)) & (lo < near[sel])
        near[sel[hit]] = np.maximum(lo[hit], 0)
    # Texels covered by another box (or touching it) say nothing about light: they take the value of the nearest
    # free ones, else their darkness would show as a dark rim along slanted and touching parts.
    covered = np.zeros(len(texel), bool)
    for i, (n, R, T) in enumerate(boxes):
        q = np.abs((texel - T) @ R) - np.array(n.size) / 2
        covered |= (q.max(1) < 0.35) & (own != i)
    occ = (1 - near / AO_DIST) ** 1.3
    with np.errstate(divide='ignore', invalid='ignore'):
        tf = np.where(D[:, 1] < -1e-6, P[:, 1] / -D[:, 1], 1e9)
    occ = np.maximum(occ, 0.4 * np.clip(1 - np.maximum(tf, 0) / AO_DIST, 0, 1))
    k = t = 0
    for (reg, n, R, T, f), c in zip(todo, count):
        a = 1 - occ[k:k + c * AO_RAYS].reshape(c, AO_RAYS).mean(1)
        a = np.clip(a * 1.06, AO_FLOOR, 1).reshape(reg.h, reg.w)
        a = _spread(a, covered[t:t + c].reshape(reg.h, reg.w))
        up = float((R @ _frame(n.size, f)[3])[1])
        reg.ao = np.clip(a * (1 - SKY + SKY * up), 0, 1)
        k += c * AO_RAYS
        t += c


def _spread(a, bad):
    """Fills the bad texels from their neighbours, then softens the whole."""
    if bad.all():
        return np.full_like(a, 0.75)
    a = np.where(bad, 0.0, a)
    good = (~bad).astype(float)
    pad = lambda x: np.pad(x, 1, mode='edge')

    def around(x):
        p = pad(x)
        return sum(p[1 + i:p.shape[0] - 1 + i, 1 + j:p.shape[1] - 1 + j] for i in (-1, 0, 1) for j in (-1, 0, 1))
    while (good == 0).any():
        w, s = around(good), around(a * good)
        new = (good == 0) & (w > 0)
        a[new] = s[new] / w[new]
        good[new] = 1
    return 0.5 * a + 0.5 * around(a) / 9


# ==================================================================== renderer
def quads(model, R0=np.eye(3), T0=np.zeros(3)):
    """Faces of a blockymodel JSON (also vanilla ones): corner points TL, TR, BL, layout, w, h, two-sided, fullbright."""
    out = []

    def walk(n, R, T):
        o, p, sh = n['orientation'], n['position'], n['shape']
        Rl = R @ qmat((o['x'], o['y'], o['z'], o['w']))
        Tl = T + R @ np.array([p['x'], p['y'], p['z']], float)
        off = np.array([sh['offset'][k] for k in 'xyz'], float)
        st = np.array([sh.get('stretch', {}).get(k, 1) for k in 'xyz'], float)
        if sh.get('visible', True) and sh['type'] in ('box', 'quad'):
            s = sh['settings']['size']
            two, lit = sh.get('doubleSided', False), sh.get('shadingMode') == 'fullbright'
            if sh['type'] == 'box':
                size = np.array([s['x'], s['y'], s['z']], float)
                todo = [(f, _frame(size, f)) for f in FACES]
                dims = {f: face_px(size, f) for f in FACES}
            else:
                nrm = sh['settings'].get('normal', '+Z')
                f = {'+Z': 'front', '-Z': 'back', '+X': 'right', '-X': 'left', '+Y': 'top', '-Y': 'bottom'}[nrm]
                a, b = s['x'], s['y']
                size = {'X': (0, b, a), 'Y': (a, 0, b), 'Z': (a, b, 0)}[nrm[1]]
                o_, u, v, _ = _frame([max(q, 1e-6) for q in size], f)
                todo, dims = [('front', (o_, u, v, None))], {'front': (a, b)}
            for f, (o_, u, v, _) in todo:
                lay = sh['textureLayout'].get(f)
                if lay is None:
                    continue
                pts = [Tl + Rl @ (off + q * st) for q in (o_, o_ + u, o_ + v)]
                out.append((pts, lay) + dims[f] + (st.prod() < 0, two, lit))
        for c in n.get('children', []):
            walk(c, Rl, Tl + Rl @ off)
    for n in model['nodes']:
        walk(n, R0, T0)
    return out


def _uv_axes(lay):
    du, dv = (1, 0), (0, 1)
    if lay.get('mirror', {}).get('x'):
        du = (-1, 0)
    if lay.get('mirror', {}).get('y'):
        dv = (0, -1)
    for _ in range((int(lay.get('angle', 0)) // 90) % 4):
        du, dv = (-du[1], du[0]), (-dv[1], dv[0])
    return du, dv


def render(parts, size=256, yaw=-45.0, pitch=30.0, ss=2, bg=None, zoom=1.0):
    """parts: [(model JSON or Model, texture array, (x, y, z) in blocks, yaw quarter turns)] -> RGBA image."""
    cy, sy = math.cos(math.radians(yaw)), math.sin(math.radians(yaw))
    cp, sp = math.cos(math.radians(pitch)), math.sin(math.radians(pitch))
    V = np.array([[1, 0, 0], [0, cp, -sp], [0, sp, cp]]) @ np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]])
    faces = []
    for mdl, tex, at, turns in parts:
        j = mdl.to_json() if isinstance(mdl, Model) else mdl
        R = np.linalg.matrix_power(np.array([[0, 0, 1], [0, 1, 0], [-1, 0, 0]], float), turns % 4)
        faces += [(q, tex) for q in quads(j, R, np.array(at, float) * 32)]
    allp = np.array([p for (q, _) in faces for p in (q[0][0], q[0][1], q[0][2], q[0][1] + q[0][2] - q[0][0])]) @ V.T
    lo, hi = allp.min(0), allp.max(0)
    fit = max(hi[0] - lo[0], hi[1] - lo[1]) * 1.06 / zoom
    c0, N = (lo + hi) / 2, size * ss
    k = N / fit
    col, alp, dep = np.zeros((N, N, 3)), np.zeros((N, N)), np.full((N, N), -1e9)
    L = np.array([-0.35, 0.85, 0.45]) / np.linalg.norm([-0.35, 0.85, 0.45])
    ax = (np.arange(N) + 0.5) / k + c0[0] - fit / 2
    ay = c0[1] + fit / 2 - (np.arange(N) + 0.5) / k
    for (pts, lay, w, h, mir, two, lit), tex in faces:
        a, b, c = (V @ p for p in pts)
        e1, e2 = b - a, c - a
        n = np.cross(e2, e1) * (-1 if mir else 1)
        if n[2] <= 1e-9 and not two:
            continue
        nw = np.cross(pts[2] - pts[0], pts[1] - pts[0]) * (-1 if mir else 1)
        nw = nw / (np.linalg.norm(nw) + 1e-12)
        shade = 1.0 if lit else 0.66 + 0.34 * max(0.0, float(nw @ L))
        q = np.array([a, b, c, b + c - a])
        i0, i1 = np.searchsorted(ax, [q[:, 0].min(), q[:, 0].max()])
        j0, j1 = np.searchsorted(-ay, [-q[:, 1].max(), -q[:, 1].min()])
        det = e1[0] * e2[1] - e1[1] * e2[0]
        if i0 >= i1 or j0 >= j1 or abs(det) < 1e-9:
            continue
        sx, sy_ = ax[None, i0:i1] - a[0], ay[j0:j1, None] - a[1]
        s, t = (sx * e2[1] - sy_ * e2[0]) / det, (e1[0] * sy_ - e1[1] * sx) / det
        m = (s >= 0) & (s <= 1) & (t >= 0) & (t <= 1)
        d = a[2] + s * e1[2] + t * e2[2]
        dz = dep[j0:j1, i0:i1]
        m &= d > dz
        if not m.any():
            continue
        du, dv = _uv_axes(lay)
        ox, oy = lay['offset']['x'], lay['offset']['y']
        s2, t2 = np.clip(s, 1e-6, 1 - 1e-6) * w, np.clip(t, 1e-6, 1 - 1e-6) * h
        uu = np.clip(np.floor(ox + s2 * du[0] + t2 * dv[0]).astype(int), 0, tex.shape[1] - 1)
        vv = np.clip(np.floor(oy + s2 * du[1] + t2 * dv[1]).astype(int), 0, tex.shape[0] - 1)
        tx = tex[vv, uu].astype(float)
        m &= tx[..., 3] > 8
        col[j0:j1, i0:i1][m] = tx[..., :3][m] * shade
        alp[j0:j1, i0:i1][m] = 1
        dz[m] = d[m]
    img = np.concatenate([col, alp[..., None] * 255], 2).reshape(size, ss, size, ss, 4)
    al = img[..., 3:]
    rgb = (img[..., :3] * al).sum((1, 3)) / np.maximum(al.sum((1, 3)), 1e-9)
    img = np.concatenate([rgb, al.mean((1, 3))], 2)
    if bg is not None:
        q = img[..., 3:] / 255
        img = np.concatenate([img[..., :3] * q + np.array(bg, float) * (1 - q), np.full((size, size, 1), 255.0)], 2)
    return np.clip(img, 0, 255).astype(np.uint8)


def contact_sheet(path, cells, size=300, cols=4, bg=(118, 134, 150)):
    """cells: a list of `parts` lists (see render), or (parts, yaw) or (parts, (yaw, pitch)) for another view angle. Writes one PNG to look at."""
    ims = []
    for c in cells:
        parts, yaw = c if isinstance(c, tuple) else (c, -45)
        yaw, pitch = yaw if isinstance(yaw, tuple) else (yaw, 30)
        ims.append(render(parts, size, yaw=yaw, pitch=pitch, bg=bg))
    while len(ims) % cols:
        ims.append(np.concatenate([np.full((size, size, 3), bg), np.full((size, size, 1), 255)], 2).astype(np.uint8))
    write_png(path, np.concatenate([np.concatenate(ims[i:i + cols], 1) for i in range(0, len(ims), cols)], 0))


# ==================================================================== animation
def spin(node, axis='z', turns=1, frames=60):
    """Endless rotation of a node (a group) about its own axis; 60 frames = 1 s at speed 1. Negative turns: the other way."""
    keys, n = [], 8 * abs(turns)
    for i in range(n + 1):
        q = quat(axis, 360 * turns * i / n)
        keys.append({'time': round(frames * i / n), 'delta': dict(zip('xyzw', map(r5, q))), 'interpolationType': 'linear'})
    return animation({node: {'orientation': keys}}, frames)


def animation(nodes, frames, hold=False):
    """nodes: {node name: {'orientation' | 'position' | 'shapeStretch' | 'shapeVisible': [keyframes]}}."""
    blank = {'position': [], 'orientation': [], 'shapeStretch': [], 'shapeVisible': [], 'shapeUvOffset': []}
    return {'formatVersion': 1, 'duration': frames, 'holdLastKeyframe': hold,
            'nodeAnimations': {k: {**blank, **v} for k, v in nodes.items()}}


def sway(node, axis, degrees, frames=40, rest=0.0):
    """Endless swing of a node between -degrees and +degrees about `rest`."""
    keys = [{'time': round(frames * i / 4), 'delta': dict(zip('xyzw', map(r5, quat(axis, rest + d)))), 'interpolationType': 'smooth'}
            for i, d in enumerate((0, degrees, 0, -degrees, 0))]
    return animation({node: {'orientation': keys}}, frames)


def bob(node, axis, distance, frames=30):
    """Endless up and down of a node (pistons)."""
    keys = [{'time': round(frames * i / 2), 'delta': {'x': 0, 'y': 0, 'z': 0, axis: r5(d)}, 'interpolationType': 'smooth'}
            for i, d in enumerate((0, distance, 0))]
    return animation({node: {'position': keys}}, frames)
