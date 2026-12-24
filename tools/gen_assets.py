#!/usr/bin/env python3
"""Generates the Hydrodynamics asset pack.

Writes, under src/main/resources: block and item models (.blockymodel), placeholder textures,
animations, item JSON, connected-block templates, hitboxes, icons and the en-US language file;
under docs/textures: the UV templates (PNG + JSON) and BRIEF.md for the texture painter.

Run from anywhere (paths are relative to this file):
    python -I tools/gen_assets.py                 # everything; keeps textures that already exist
    python -I tools/gen_assets.py --placeholders  # also overwrite every texture with a fresh placeholder
    python -I tools/gen_assets.py --icons         # only re-render the icons from the current textures
    python -I tools/gen_assets.py --preview DIR   # also write large preview renders to DIR

Needs numpy only. Textures are painted later by hand (see docs/textures/BRIEF.md): the generator
never overwrites an existing texture unless --placeholders is given, so after painting, rerun it
with --icons to get icons in the final colours.

Model units: 32 per block, origin at the bottom centre of the block: x and z in [-16, 16], y in
[0, 32]. Faces: front = +Z (south), back = -Z, right = +X (east), left = -X, top = +Y, bottom = -Y.
Every box is centred on its node (shape offset 0), every texture face uses angle 0, no mirror.
"""
import json
import math
import os
import struct
import sys
import zlib

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
RES = os.path.join(ROOT, 'src', 'main', 'resources')
COMMON = os.path.join(RES, 'Common')
SERVER = os.path.join(RES, 'Server')
DOCS = os.path.join(ROOT, 'docs', 'textures')
JAVA_API = os.path.join(ROOT, 'src', 'main', 'java', 'com', 'karolex', 'hydrodynamics', 'grid', 'api')

PIPE_TEXTURE = 'Resources/Pipes/2026_3D_Hytale_Items_Industrial_Pipes_01_v04.png'


# ============================================================================ PNG
def read_png(path):
    data = open(path, 'rb').read()
    assert data[:8] == b'\x89PNG\r\n\x1a\n', path
    pos, idat, plte, trns = 8, b'', None, None
    w = h = bd = ct = il = 0
    while pos < len(data):
        ln, typ = struct.unpack('>I4s', data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + ln]
        pos += 12 + ln
        if typ == b'IHDR':
            w, h, bd, ct, _, _, il = struct.unpack('>IIBBBBB', body)
        elif typ == b'IDAT':
            idat += body
        elif typ == b'PLTE':
            plte = np.frombuffer(body, np.uint8).reshape(-1, 3)
        elif typ == b'tRNS':
            trns = np.frombuffer(body, np.uint8)
    assert bd == 8 and il == 0, (path, bd, il)
    ch = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[ct]
    raw = zlib.decompress(idat)
    stride = w * ch
    out = np.zeros((h, stride), np.uint8)
    prev = np.zeros(stride, np.int32)
    i = 0
    for y in range(h):
        f = raw[i]
        line = np.frombuffer(raw[i + 1:i + 1 + stride], np.uint8).astype(np.int32)
        i += 1 + stride
        if f == 0:
            cur = line
        elif f == 2:
            cur = (line + prev) & 255
        else:
            cur = np.zeros(stride, np.int32)
            for x in range(stride):
                a = cur[x - ch] if x >= ch else 0
                b = prev[x]
                c = prev[x - ch] if x >= ch else 0
                if f == 1:
                    p = a
                elif f == 3:
                    p = (a + b) // 2
                else:
                    pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                    p = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
                cur[x] = (line[x] + p) & 255
        out[y] = cur
        prev = cur
    img = out.reshape(h, w, ch)
    if ct == 3:
        pal = np.concatenate([plte, np.full((len(plte), 1), 255, np.uint8)], 1)
        if trns is not None:
            pal[:len(trns), 3] = trns
        img = pal[img[:, :, 0]]
    elif ct == 2:
        img = np.concatenate([img, np.full((h, w, 1), 255, np.uint8)], 2)
    elif ct == 0:
        img = np.concatenate([img, img, img, np.full((h, w, 1), 255, np.uint8)], 2)
    elif ct == 4:
        img = np.concatenate([img[:, :, :1]] * 3 + [img[:, :, 1:]], 2)
    return img


def write_png(path, img):
    img = np.ascontiguousarray(np.clip(img, 0, 255).astype(np.uint8))
    h, w, c = img.shape
    ct = {3: 2, 4: 6}[c]
    raw = b''.join(b'\x00' + img[y].tobytes() for y in range(h))

    def chunk(t, b):
        return struct.pack('>I', len(b)) + t + b + struct.pack('>I', zlib.crc32(t + b) & 0xffffffff)

    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, ct, 0, 0, 0))
                + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))


def write_text(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        f.write(text)


def write_json(path, obj):
    write_text(path, json.dumps(obj, indent=2, ensure_ascii=False) + '\n')


# ============================================================================ materials
def hexc(s):
    s = s.lstrip('#')
    return tuple(int(s[i:i + 2], 16) for i in (0, 2, 4))


# Base colours. Iron is sampled from the pipe texture (its mid, dark and light greys); the others
# are chosen to sit next to it: slightly desaturated, warm metals, dark rubber, warm wood.
MATERIALS = {
    'iron':        ('#6f6f80', 'iron, the blue-grey metal of the pipes'),
    'iron_dark':   ('#4a4a5c', 'dark iron (shadowed or blackened parts)'),
    'iron_light':  ('#9292a0', 'polished iron'),
    'hole':        ('#1d1d24', 'dark opening (inside of a pipe)'),
    'brass':       ('#b08d43', 'brass'),
    'copper':      ('#b8693c', 'copper'),
    'copper_bare': ('#c97c48', 'bright bare copper wire'),
    'rubber':      ('#2d2b31', 'dark rubber or tarred cloth'),
    'wood':        ('#8a5f3c', 'warm wood'),
    'wood_dark':   ('#5e3f27', 'dark wood'),
    'stone':       ('#76777f', 'blue-grey stone'),
    'slate':       ('#3e4250', 'dark slate'),
    'ceramic':     ('#ddd3bd', 'ivory ceramic'),
    'clay':        ('#c19a72', 'fired clay'),
    'dial':        ('#e6dfc8', 'cream dial face'),
    'black':       ('#24242c', 'black paint or ebonite'),
    'red':         ('#8b2e30', 'red paint (the red of the pipe valve wheel)'),
    'yellow':      ('#c9a23a', 'yellow paint'),
    'green':       ('#4f7d3a', 'green paint'),
    'water':       ('#3f6f9a', 'water'),
    'glass':       ('#bcd7d9', 'clear glass'),
    'glass_dim':   ('#d9a35a', 'glass, glowing dim amber'),
    'glass_on':    ('#f2d27a', 'glass, glowing warm yellow'),
    'glass_bright': ('#fff2c4', 'glass, glowing bright white-yellow'),
    'glass_burnt': ('#3a3632', 'smoky blackened glass'),
    'band_brown':  ('#6b3f22', 'brown colour band'),
    'band_black':  ('#1c1c1c', 'black colour band'),
    'band_red':    ('#a8302c', 'red colour band'),
    'band_gold':   ('#c9a440', 'gold colour band'),
}

FACE_TINT = {  # UV template colours per face direction
    'front': (70, 120, 220), 'back': (35, 60, 130), 'right': (60, 170, 80),
    'left': (25, 100, 45), 'top': (230, 180, 40), 'bottom': (130, 75, 165),
}
FACES = ('front', 'back', 'right', 'left', 'top', 'bottom')


# ============================================================================ math
def quat(axis, deg):
    a = math.radians(deg) / 2
    ax = {'x': (1, 0, 0), 'y': (0, 1, 0), 'z': (0, 0, 1)}[axis]
    s = math.sin(a)
    return (ax[0] * s, ax[1] * s, ax[2] * s, math.cos(a))


def qmul(a, b):
    ax, ay, az, aw = a
    bx, by, bz, bw = b
    return (aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz)


def qmat(q):
    x, y, z, w = q
    return np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                     [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                     [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])


def r5(v):
    v = round(float(v), 5)
    return int(v) if v == int(v) else v


# ============================================================================ atlas
class Region:
    def __init__(self, key, w, h, mat, desc):
        self.key, self.w, self.h, self.mat, self.desc = key, w, h, mat, desc
        self.x = self.y = None
        self.uses = []  # (model, node, face, w, h)


class Atlas:
    """One texture: named regions, packed into a sheet. Faces reference a region by key and may
    use a smaller crop (top-left) of it."""

    def __init__(self, name, path, title):
        self.name, self.path, self.title = name, path, title  # path: under Common/
        self.regions = {}
        self.order = []
        self.width = self.height = None
        self.notes = []  # free text for the brief

    def declare(self, key, w, h, mat, desc):
        if key in self.regions:
            r = self.regions[key]
            assert r.mat == mat, (self.name, key, r.mat, mat)
            r.w, r.h = max(r.w, w), max(r.h, h)
            return r
        r = Region(key, w, h, mat, desc)
        self.regions[key] = r
        self.order.append(key)
        return r

    def use(self, key, w, h, mat, desc, model, node, face):
        if key not in self.regions:
            self.declare(key, w, h, mat, desc)
        r = self.regions[key]
        if r.mat != mat:
            raise ValueError(f'{self.name}: face {model}/{node}/{face} is {mat} but region {key} is {r.mat}')
        r.w, r.h = max(r.w, w), max(r.h, h)  # regions grow to their largest face (pack() shrinks them again)
        r.uses.append((model, node, face, w, h))
        return r

    def pack(self):
        # drop regions no face uses, shrink every region to the largest face that uses it
        self.order = [k for k in self.order if self.regions[k].uses]
        self.regions = {k: self.regions[k] for k in self.order}
        for r in self.regions.values():
            r.w = max(u[3] for u in r.uses)
            r.h = max(u[4] for u in r.uses)
        regs = [self.regions[k] for k in self.order]
        maxw = max(r.w for r in regs) + 1
        height = None
        for width in (32, 64, 96, 128, 160, 192, 224, 256, 320, 384, 448, 512):
            if width < maxw:
                continue
            height = self._shelf(regs, width)
            if height <= width:
                break
        self.width = width
        self.height = int(math.ceil(height / 16.0) * 16)

    def _shelf(self, regs, width):
        x = y = shelf_h = 0
        for r in sorted(regs, key=lambda r: (-r.h, -r.w, r.key)):
            if x + r.w > width:
                y += shelf_h + 1
                x = shelf_h = 0
            r.x, r.y = x, y
            x += r.w + 1
            shelf_h = max(shelf_h, r.h)
        return y + shelf_h

    def placeholder(self):
        img = np.zeros((self.height, self.width, 4), np.uint8)
        for k in self.order:
            r = self.regions[k]
            base = np.array(hexc(MATERIALS[r.mat][0]), float)
            img[r.y:r.y + r.h, r.x:r.x + r.w, :3] = base
            img[r.y:r.y + r.h, r.x:r.x + r.w, 3] = 255
            dark = base * 0.62
            if r.w >= 3 and r.h >= 3:
                img[r.y, r.x:r.x + r.w, :3] = dark
                img[r.y + r.h - 1, r.x:r.x + r.w, :3] = dark
                img[r.y:r.y + r.h, r.x, :3] = dark
                img[r.y:r.y + r.h, r.x + r.w - 1, :3] = dark
        return img

    def uv_template(self):
        img = np.full((self.height, self.width, 4), (255, 255, 255, 255), np.uint8)
        img[:, :, :3] = 40
        for k in self.order:
            r = self.regions[k]
            face = r.uses[0][2] if r.uses else 'front'
            tint = np.array(FACE_TINT[face], float)
            img[r.y:r.y + r.h, r.x:r.x + r.w, :3] = 255 * 0.55 + tint * 0.45
            if r.w >= 2 and r.h >= 2:
                img[r.y, r.x:r.x + r.w, :3] = tint * 0.6
                img[r.y + r.h - 1, r.x:r.x + r.w, :3] = tint * 0.6
                img[r.y:r.y + r.h, r.x, :3] = tint * 0.6
                img[r.y:r.y + r.h, r.x + r.w - 1, :3] = tint * 0.6
        return img

    def uv_json(self):
        rects = []
        for k in self.order:
            r = self.regions[k]
            for (model, node, face, w, h) in r.uses:
                rects.append({'model': model, 'node': node, 'face': face, 'x': r.x, 'y': r.y, 'w': w, 'h': h,
                              'rotation': 0, 'material': r.mat, 'region': k})
        regions = [{'region': k, 'x': self.regions[k].x, 'y': self.regions[k].y, 'w': self.regions[k].w,
                    'h': self.regions[k].h, 'material': self.regions[k].mat, 'description': self.regions[k].desc,
                    'faces': len(self.regions[k].uses)} for k in self.order]
        return {'texture': 'src/main/resources/Common/' + self.path, 'width': self.width, 'height': self.height,
                'note': 'model = path under src/main/resources/Common. Faces: front=+Z (south), back=-Z, right=+X (east), left=-X, top=+Y, bottom=-Y. '
                        'On side faces image-up is world-up; on top faces image-up is north (-Z). '
                        'A face smaller than its region uses the region\'s top-left part.',
                'regions': regions, 'rectangles': rects}


# ============================================================================ models
class Node:
    def __init__(self, name, pos, rot=None, size=None, mat=None, skin=None, desc='', fmat=None):
        self.name = name
        self.pos = pos
        self.rot = rot or (0.0, 0.0, 0.0, 1.0)
        self.size = size  # None: a group (no shape)
        self.mat = mat
        self.skin = skin  # face -> region key
        self.desc = desc
        self.fmat = fmat or {}
        self.children = []
        self.layout = {}  # face -> region (after build)

    def add(self, child):
        self.children.append(child)
        return child


def face_dims(size, face):
    sx, sy, sz = size
    return {'front': (sx, sy), 'back': (sx, sy), 'right': (sz, sy), 'left': (sz, sy),
            'top': (sx, sz), 'bottom': (sx, sz)}[face]


class Model:
    """A blockymodel built from boxes, with a texture atlas shared by its family."""

    def __init__(self, name, atlas, path, fmt='prop'):
        self.name, self.atlas, self.path, self.fmt = name, atlas, path, fmt
        self.root = Node('Root', (0, 0, 0))
        self.names = {}

    def _unique(self, name):
        n = self.names.get(name, 0)
        self.names[name] = n + 1
        return name if n == 0 else f'{name}_{n + 1}'

    def box(self, name, lo, hi, mat, skin='sym', desc='', parent=None, rot=None, fmat=None, key=None):
        """Box from corner lo to corner hi (in the parent's frame). skin: 'sym' (opposite faces share a
        region), 'all' (every face its own), 'same' (all faces one region per size), or a dict
        face -> region key (missing faces fall back to 'sym'). key: region key prefix (default: name)."""
        size = tuple(int(round(h - l)) for l, h in zip(lo, hi))
        for l, h, s in zip(lo, hi, size):
            assert abs((h - l) - s) < 1e-6 and s > 0, (self.name, name, lo, hi)
        centre = tuple((l + h) / 2 for l, h in zip(lo, hi))
        return self.box_c(name, centre, size, mat, skin, desc, parent, rot, fmat, key)

    def box_c(self, name, centre, size, mat, skin='sym', desc='', parent=None, rot=None, fmat=None, key=None):
        name = self._unique(name)
        k = key or name
        if skin == 'sym':
            sk = {'front': k + '.fb', 'back': k + '.fb', 'right': k + '.lr', 'left': k + '.lr',
                  'top': k + '.tb', 'bottom': k + '.tb'}
        elif skin == 'all':
            sk = {f: k + '.' + f for f in FACES}
        elif skin == 'same':
            sk = {}
            for f in FACES:
                w, h = face_dims(size, f)
                sk[f] = f'{k}.{w}x{h}'
        else:
            sk = {'front': k + '.fb', 'back': k + '.fb', 'right': k + '.lr', 'left': k + '.lr',
                  'top': k + '.tb', 'bottom': k + '.tb'}
            sk.update(skin)
        fm = dict(fmat or {})
        for f, m in fm.items():
            if f not in (skin if isinstance(skin, dict) else {}):
                sk[f] = k + '.' + f
        node = Node(name, centre, rot, size, mat, sk, desc, fm)
        (parent or self.root).add(node)
        return node

    def group(self, name, pivot, rot=None, parent=None):
        node = Node(self._unique(name), pivot, rot)
        (parent or self.root).add(node)
        return node

    # -------------------------------------------------------------- build / json
    def register(self):
        def walk(n):
            if n.size:
                for f in FACES:
                    w, h = face_dims(n.size, f)
                    mat = n.fmat.get(f, n.mat)
                    n.layout[f] = self.atlas.use(n.skin[f], w, h, mat, n.desc, self.path, n.name, f)
            for c in n.children:
                walk(c)
        walk(self.root)

    def to_json(self):
        counter = [0]

        def node_json(n):
            counter[0] += 1
            shape = {'type': 'box' if n.size else 'none', 'offset': {'x': 0, 'y': 0, 'z': 0},
                     'stretch': {'x': 1, 'y': 1, 'z': 1}, 'settings': {'isPiece': False}, 'textureLayout': {},
                     'unwrapMode': 'custom', 'visible': True, 'doubleSided': False, 'shadingMode': 'flat'}
            if n.size:
                shape['settings']['size'] = {'x': n.size[0], 'y': n.size[1], 'z': n.size[2]}
                for f in FACES:
                    r = n.layout[f]
                    shape['textureLayout'][f] = {'offset': {'x': r.x, 'y': r.y}, 'mirror': {'x': False, 'y': False},
                                                 'angle': 0}
            j = {'id': str(counter[0]), 'name': n.name,
                 'position': {'x': r5(n.pos[0]), 'y': r5(n.pos[1]), 'z': r5(n.pos[2])},
                 'orientation': {'x': r5(n.rot[0]), 'y': r5(n.rot[1]), 'z': r5(n.rot[2]), 'w': r5(n.rot[3])},
                 'shape': shape}
            if n.children:
                j['children'] = [node_json(c) for c in n.children]
            return j

        return {'nodes': [node_json(self.root)], 'format': self.fmt, 'lod': 'auto'}


# ============================================================================ renderer
VIEW_YAW, VIEW_PITCH = -45.0, 30.0


def view_matrix(yaw=VIEW_YAW, pitch=VIEW_PITCH):
    cy, sy = math.cos(math.radians(yaw)), math.sin(math.radians(yaw))
    cp, sp = math.cos(math.radians(pitch)), math.sin(math.radians(pitch))
    ry = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]])
    rx = np.array([[1, 0, 0], [0, cp, -sp], [0, sp, cp]])
    return rx @ ry


def uv_axes(lay):
    """Texture directions of a face's u (its width) and v (its height) axes. A face's top-left corner is at
    the layout's offset; mirror x / y reverse the u / v direction, then `angle` turns both clockwise (in
    image coordinates, y down) about the offset. Fits every face of the v1 pipe models (all inside the
    texture, 99.5 % on painted pixels); our own models use angle 0 and no mirror."""
    du, dv = (1, 0), (0, 1)
    if lay.get('mirror', {}).get('x'):
        du = (-1, 0)
    if lay.get('mirror', {}).get('y'):
        dv = (0, -1)
    for _ in range((int(lay.get('angle', 0)) // 90) % 4):
        du, dv = (-du[1], du[0]), (-dv[1], dv[0])
    return du, dv


def uv_rect(lay, w, h):
    """(x0, y0, x1, y1) of the texture pixels a w x h face uses."""
    du, dv = uv_axes(lay)
    ox, oy = lay['offset']['x'], lay['offset']['y']
    xs = [ox + a * w * du[0] + b * h * dv[0] for a in (0, 1) for b in (0, 1)]
    ys = [oy + a * w * du[1] + b * h * dv[1] for a in (0, 1) for b in (0, 1)]
    return min(xs), min(ys), max(xs), max(ys)



def json_quads(model_json):
    """Faces of a blockymodel JSON as (corners TL, TR, BL in model units, layout dict, w, h, mirrored).
    TL, TR, BL are the face's corners as seen from outside the box; `mirrored` is set when the shape's
    stretch mirrors it (an odd number of negative stretch factors, used by vanilla models): the corners
    then appear in mirrored order and the outward normal flips."""
    out = []

    def walk(n, R, T):
        Rl = R @ qmat((n['orientation']['x'], n['orientation']['y'], n['orientation']['z'], n['orientation']['w']))
        Tl = T + R @ np.array([n['position']['x'], n['position']['y'], n['position']['z']], float)
        sh = n['shape']
        off = np.array([sh['offset']['x'], sh['offset']['y'], sh['offset']['z']], float)
        if sh['type'] == 'box':
            s = sh['settings']['size']
            st = sh.get('stretch', {'x': 1, 'y': 1, 'z': 1})
            size = np.array([s['x'], s['y'], s['z']], float)
            hs = size * np.array([st['x'], st['y'], st['z']]) / 2
            x0, y0, z0 = -hs
            x1, y1, z1 = hs
            corners = {
                'front': ((x0, y1, z1), (x1, y1, z1), (x0, y0, z1), (s['x'], s['y'])),
                'back': ((x1, y1, z0), (x0, y1, z0), (x1, y0, z0), (s['x'], s['y'])),
                'right': ((x1, y1, z1), (x1, y1, z0), (x1, y0, z1), (s['z'], s['y'])),
                'left': ((x0, y1, z0), (x0, y1, z1), (x0, y0, z0), (s['z'], s['y'])),
                'top': ((x0, y1, z0), (x1, y1, z0), (x0, y1, z1), (s['x'], s['z'])),
                'bottom': ((x0, y0, z1), (x1, y0, z1), (x0, y0, z0), (s['x'], s['z'])),
            }
            for f, (a, b, c, (w, h)) in corners.items():
                lay = sh['textureLayout'].get(f)
                if lay is None:
                    continue
                pts = [Tl + Rl @ (off + np.array(p)) for p in (a, b, c)]
                out.append((pts, lay, w, h, st['x'] * st['y'] * st['z'] < 0))
        Tc = Tl + Rl @ off
        for c in n.get('children', []):
            walk(c, Rl, Tc)

    for n in model_json['nodes']:
        walk(n, np.eye(3), np.zeros(3))
    return out


def render(model_json, tex, size, ss=3, yaw=VIEW_YAW, pitch=VIEW_PITCH, fit=None, centre=None):
    """Orthographic render of a blockymodel (textured, flat shaded). Returns RGBA uint8 (size x size)."""
    V = view_matrix(yaw, pitch)
    quads = json_quads(model_json)
    allp = np.array([p for q in quads for p in (q[0][0], q[0][1], q[0][2], q[0][1] + q[0][2] - q[0][0])])
    vp = allp @ V.T
    lo, hi = vp.min(0), vp.max(0)
    if fit is None:
        fit = max(hi[0] - lo[0], hi[1] - lo[1]) * 1.08
    if centre is None:
        centre = (lo + hi) / 2
    N = size * ss
    scale = N / fit
    colour = np.zeros((N, N, 3))
    alpha = np.zeros((N, N))
    depth = np.full((N, N), -1e9)
    light = np.array([-0.35, 0.85, 0.45])
    light /= np.linalg.norm(light)
    th, tw = tex.shape[:2]
    ys, xs = np.mgrid[0:N, 0:N]
    px = (xs + 0.5) / scale + centre[0] - fit / 2
    py = -((ys + 0.5) / scale) + centre[1] + fit / 2
    for pts, lay, w, h, mirrored in quads:
        a, b, c = [V @ p for p in pts]
        e1, e2 = b - a, c - a
        # corners are TL, TR, BL as seen from outside, so (BL - TL) x (TR - TL) = down x right is the
        # outward normal; the camera sits at +z in view space and looks along -z
        n = np.cross(e1, e2) if mirrored else np.cross(e2, e1)
        if n[2] <= 1e-9:  # back face
            continue
        nw = np.cross(pts[2] - pts[0], pts[1] - pts[0]) * (-1 if mirrored else 1)
        nw /= (np.linalg.norm(nw) + 1e-12)
        shade = 0.62 + 0.38 * max(0.0, float(nw @ light))
        corners = np.array([a, b, c, b + c - a])
        x0, x1 = corners[:, 0].min(), corners[:, 0].max()
        y0, y1 = corners[:, 1].min(), corners[:, 1].max()
        i0 = max(int((x0 - centre[0] + fit / 2) * scale) - 1, 0)
        i1 = min(int((x1 - centre[0] + fit / 2) * scale) + 2, N)
        j0 = max(int((centre[1] + fit / 2 - y1) * scale) - 1, 0)
        j1 = min(int((centre[1] + fit / 2 - y0) * scale) + 2, N)
        if i0 >= i1 or j0 >= j1:
            continue
        sx, sy = px[j0:j1, i0:i1] - a[0], py[j0:j1, i0:i1] - a[1]
        det = e1[0] * e2[1] - e1[1] * e2[0]
        if abs(det) < 1e-9:
            continue
        s = (sx * e2[1] - sy * e2[0]) / det
        t = (e1[0] * sy - e1[1] * sx) / det
        m = (s >= 0) & (s <= 1) & (t >= 0) & (t <= 1)
        if not m.any():
            continue
        d = a[2] + s * e1[2] + t * e2[2]
        dz = depth[j0:j1, i0:i1]
        m &= d > dz
        # texture lookup: face point (s, t) -> offset + s w du + t h dv (see uv_axes)
        du, dv = uv_axes(lay)
        ox, oy = lay['offset']['x'], lay['offset']['y']
        fu = ox + s * w * du[0] + t * h * dv[0]
        fv = oy + s * w * du[1] + t * h * dv[1]
        rx0, ry0, rx1, ry1 = uv_rect(lay, w, h)
        u = np.clip(np.floor(fu).astype(int), int(rx0), max(int(rx1) - 1, int(rx0)))
        v = np.clip(np.floor(fv).astype(int), int(ry0), max(int(ry1) - 1, int(ry0)))
        u = np.clip(u, 0, tw - 1)
        v = np.clip(v, 0, th - 1)
        texel = tex[v, u].astype(float)
        m &= texel[..., 3] > 8
        sub_c = colour[j0:j1, i0:i1]
        sub_c[m] = texel[..., :3][m] * shade
        alpha[j0:j1, i0:i1][m] = 1.0
        dz[m] = d[m]
    img = np.concatenate([colour, alpha[..., None] * 255], 2)
    if ss > 1:
        img = img.reshape(size, ss, size, ss, 4)
        a = img[..., 3:4]
        col = (img[..., :3] * a).sum((1, 3)) / np.maximum(a.sum((1, 3)), 1e-9)
        img = np.concatenate([col, a.mean((1, 3))], -1)
    return np.clip(img, 0, 255).astype(np.uint8)


# ============================================================================ parts
CY = 16  # height of the pipe / wire axis


def slab(face, d0, d1, cw, ch, cy=CY):
    """Box spanning distance d0..d1 from the block centre along `face`'s normal, with cross-section
    cw (horizontal tangent) x ch (vertical tangent; for UP/DOWN: along z)."""
    if face in ('W', 'E'):
        s = -1 if face == 'W' else 1
        xs = sorted((s * d0, s * d1))
        return (xs[0], cy - ch / 2, -cw / 2), (xs[1], cy + ch / 2, cw / 2)
    if face in ('N', 'S'):
        s = -1 if face == 'N' else 1
        zs = sorted((s * d0, s * d1))
        return (-cw / 2, cy - ch / 2, zs[0]), (cw / 2, cy + ch / 2, zs[1])
    s = -1 if face == 'D' else 1
    ys = sorted((16 + s * d0, 16 + s * d1))
    return (-cw / 2, ys[0], -ch / 2), (cw / 2, ys[1], ch / 2)


AXIS_OF = {'W': 'x', 'E': 'x', 'N': 'z', 'S': 'z', 'U': 'y', 'D': 'y'}


def rod_skin(axis, size, cap, side_h, side_v, plate=False):
    """Region keys for a box whose faces perpendicular to `axis` are caps. Rods (plate=False): the
    other faces show the rod running left-right (side_h) or up-down (side_v) in the image. Plates
    (plate=True, `axis` is the plate's normal): the edges are horizontal or vertical strips by shape."""
    sk = {}
    for f in FACES:
        perp = {'front': 'z', 'back': 'z', 'right': 'x', 'left': 'x', 'top': 'y', 'bottom': 'y'}[f]
        if perp == axis:
            sk[f] = cap
        elif plate:
            w, h = face_dims(size, f)
            sk[f] = side_h if w >= h else side_v
        elif axis == 'x' or (axis == 'z' and f in ('left', 'right')):
            sk[f] = side_h
        else:
            sk[f] = side_v
    return sk


def rod(m, name, lo, hi, axis, mat, cap, side_h, side_v, desc='', parent=None, rot=None, plate=False):
    size = tuple(int(round(b - a)) for a, b in zip(lo, hi))
    return m.box(name, lo, hi, mat, rod_skin(axis, size, cap, side_h, side_v, plate), desc, parent, rot)


def declare_water(at, pipe_len=24):
    at.declare('flange.face', 18, 18, 'iron', 'pipe flange, outer face: a square iron flange with four bolt heads in the '
               'corners around a dark round opening, exactly like the flange faces in the pipe texture')
    at.declare('flange.edge_h', 18, 4, 'iron', 'flange rim (edge of the flange plate), horizontal')
    at.declare('flange.edge_v', 4, 18, 'iron', 'flange rim (edge of the flange plate), vertical')
    at.declare('pipe.side_h', pipe_len, 14, 'iron', 'pipe wall, the pipe runs left-right in the image; same look as the pipes')
    at.declare('pipe.side_v', 14, pipe_len, 'iron', 'pipe wall, the pipe runs up-down in the image; same look as the pipes')
    at.declare('pipe.end', 14, 14, 'iron', 'pipe end (hidden inside the flange or the device body)')


def water_port(m, face, inner=12):
    rod(m, 'Flange_' + face, *slab(face, 12, 16, 18, 18), AXIS_OF[face], 'iron',
        'flange.face', 'flange.edge_h', 'flange.edge_v', 'water port flange', plate=True)
    if inner < 12:
        rod(m, 'Pipe_' + face, *slab(face, inner, 12, 14, 14), AXIS_OF[face], 'iron',
            'pipe.end', 'pipe.side_h', 'pipe.side_v', 'pipe stub')


def declare_wire(at, lead_len=12):
    at.declare('lug.face', 8, 8, 'brass', 'wire terminal: square brass plate')
    at.declare('lug.edge_h', 8, 2, 'brass', 'edge of the brass terminal plate')
    at.declare('lug.edge_v', 2, 8, 'brass', 'edge of the brass terminal plate')
    at.declare('nut.face', 4, 4, 'brass', 'terminal nut seen from the front: hexagonal brass nut, the bare copper '
               'wire of the neighbouring block ends here')
    at.declare('nut.edge_h', 4, 2, 'brass', 'side of the terminal nut')
    at.declare('nut.edge_v', 2, 4, 'brass', 'side of the terminal nut')
    at.declare('lead.side_h', lead_len, 4, 'copper', 'copper lead (bare copper wire, a few twisted strands)')
    at.declare('lead.side_v', 4, lead_len, 'copper', 'copper lead (bare copper wire), vertical')
    at.declare('lead.end', 4, 4, 'copper', 'cut end of the copper lead')


def wire_lug(m, face, body=12, lug_key='lug'):
    """Wire terminal on `face`: copper lead from the body to 12, brass plate 12..14, nut 14..16."""
    ax = AXIS_OF[face]
    if body < 12:
        rod(m, 'Lead_' + face, *slab(face, body, 12, 4, 4), ax, 'copper', 'lead.end', 'lead.side_h', 'lead.side_v',
            'copper lead to the terminal')
    rod(m, 'Lug_' + face, *slab(face, 12, 14, 8, 8), ax, 'brass', lug_key + '.face', 'lug.edge_h', 'lug.edge_v',
        'wire terminal plate', plate=True)
    rod(m, 'Nut_' + face, *slab(face, 14, 16, 4, 4), ax, 'brass', 'nut.face', 'nut.edge_h', 'nut.edge_v',
        'terminal nut', plate=True)


def declare_cable(at, stub_len=8):
    at.declare('gland.face', 12, 12, 'brass', 'cable gland, outer face: brass ring around the dark rubber end of a '
               'cable (two copper cores showing as two small dots)')
    at.declare('gland.edge_h', 12, 3, 'brass', 'side of the brass cable gland')
    at.declare('gland.edge_v', 3, 12, 'brass', 'side of the brass cable gland')
    at.declare('sheath.side_h', stub_len, 8, 'rubber', 'insulated cable: dark rubber / tarred cloth sheath')
    at.declare('sheath.side_v', 8, stub_len, 'rubber', 'insulated cable sheath, vertical')
    at.declare('sheath.end', 8, 8, 'rubber', 'end of the cable sheath')


def cable_gland(m, face, body=12):
    ax = AXIS_OF[face]
    if body < 13:
        rod(m, 'Sheath_' + face, *slab(face, body, 13, 8, 8), ax, 'rubber', 'sheath.end', 'sheath.side_h',
            'sheath.side_v', 'cable stub')
    rod(m, 'Gland_' + face, *slab(face, 13, 16, 12, 12), ax, 'brass', 'gland.face', 'gland.edge_h', 'gland.edge_v',
        'cable gland (cable port)', plate=True)


def wheel(m, name, pivot, radius, depth, mat, key, parent=None, spokes=2, hub=5):
    """Octagonal spoked wheel in the XY plane facing +Z, built around a pivot group (for animation)."""
    g = m.group(name, pivot, parent=parent)
    seg = int(round(2 * radius * math.tan(math.radians(22.5)))) + 1
    for k in range(8):
        a = k * 45.0
        r = radius - 1
        cx, cy = -r * math.sin(math.radians(a)), r * math.cos(math.radians(a))
        dz = 0.25 if k % 2 else 0.0
        m.box_c(name + '_Rim', (cx, cy, dz), (seg, 2, depth), mat, 'sym', 'wheel rim segment', g, quat('z', a),
                key=key + '_rim')
    for k in range(spokes):
        a = 45.0 + k * 90.0
        m.box_c(name + '_Spoke', (0, 0, -0.5 - 0.25 * k), (2, 2 * radius - 3, 1), mat, 'sym', 'wheel spoke', g,
                quat('z', a), key=key + '_spoke')
    m.box_c(name + '_Hub', (0, 0, 0.5), (hub, hub, depth + 1), 'iron_dark', 'sym', 'wheel hub', g, key=key + '_hub')
    return g


# ============================================================================ water devices
def blocks(name):
    return f'Blocks/Hydrodynamics/{name}'


def valve_models():
    at = Atlas('Valve', blocks('Valve/Valve_Texture.png'), 'Valve (inline stopcock)')
    declare_water(at)
    models = {}
    for look, angle in (('Open', 0), ('Half', 45), ('Closed', 90)):
        m = Model(f'Valve_{look}', at, blocks(f'Valve/Valve_{look}.blockymodel'))
        for f in 'WE':
            water_port(m, f, 7)
        m.box('Body', (-7, 6, -10), (7, 26, 10), 'brass', desc='valve body, cast brass, a flow arrow (west to east) '
              'cast into the front and back')
        m.box('Bonnet', (-5, 26, -5), (5, 28, 5), 'brass', desc='bonnet on top of the body')
        m.box('Stem', (-1.5, 28, -1.5), (1.5, 29, 1.5), 'iron', desc='valve stem')
        h = m.group('Handle', (0, 29.5, 0), quat('y', angle))
        m.box('Handle_Bar', (-10, -1.5, -1.5), (10, 1.5, 1.5), 'iron', desc='handle bar (iron)', parent=h)
        m.box('Handle_Grip', (-13, -2, -2), (-9, 2, 2), 'red', desc='red-painted handle grip', parent=h, key='Grip')
        m.box('Handle_Grip', (9, -2, -2), (13, 2, 2), 'red', desc='red-painted handle grip', parent=h, key='Grip')
        models[look] = m
    at.notes.append('Looks: the handle bar turns with the look (Open: along the pipe, Half: 45 degrees, Closed: '
                    'across the pipe). The texture is the same for every look.')
    return at, models


def pump_models():
    at = Atlas('Pump', blocks('Pump/Pump_Texture.png'), 'Pump')
    declare_water(at)
    models = {}
    for look, tilt in (('Off', 30), ('On', -30)):
        m = Model(f'Pump_{look}', at, blocks(f'Pump/Pump_{look}.blockymodel'))
        for f in 'WE':
            water_port(m, f, 9)
        m.box('Base', (-15, 0, -13), (15, 3, 13), 'wood_dark', desc='wooden base board, iron corner brackets')
        m.box('Housing', (-9, 3, -11), (9, 27, 9), 'iron', desc='pump housing, riveted iron, an inlet arrow on the '
              'west side, outlet on the east')
        m.box('Band', (-10, 2.5, -12), (-8, 27.5, 10), 'brass', desc='brass band around the housing', key='Band')
        m.box('Band', (8, 2.5, -12), (10, 27.5, 10), 'brass', desc='brass band around the housing', key='Band')
        wheel(m, 'Flywheel', (0, 15, 11), 9, 2, 'brass', 'Flywheel')
        m.box('Lever_Base', (3, 27, -3), (9, 29, 3), 'iron_dark', desc='switch lever socket')
        lv = m.group('Lever', (6, 28.5, 0), quat('z', tilt))
        m.box('Lever_Arm', (-1, 0, -1), (1, 6, 1), 'iron', desc='switch lever', parent=lv)
        m.box('Lever_Knob', (-1.5, 5, -1.5), (1.5, 8, 1.5), 'red', desc='red lever knob', parent=lv)
        models[look] = m
    at.notes.append('Look On: the flywheel spins (animation Pump_Spin.blockyanim) and the lever on top tilts '
                    'east; Off: the lever tilts west. Same texture for both looks.')
    return at, models


def spring_models():
    at = Atlas('Spring', blocks('Spring/Spring_Texture.png'), 'Spring (water source)')
    declare_water(at)
    models = {}
    for look, h in (('H3', 18), ('H6', 27), ('H1', 9)):
        m = Model(f'Spring_{look}', at, blocks(f'Spring/Spring_{look}.blockymodel'))
        m.box('Core', (-12, 4, -12), (12, 28, 12), 'stone',
              skin={'top': 'Core.top', 'bottom': 'Core.bottom'}, fmat={'top': 'water'},
              desc='spring stone: rough wet blue-grey stone with moss in the cracks and water trickling down')
        for f in 'WENSUD':
            water_port(m, f)
        m.box('Gauge_Post', (-15.5, 0, 12.5), (-12.5, h, 15.5), 'brass', desc='brass level post (its height shows '
              'the head setting)', key='Post')
        m.box('Gauge_Float', (-16, h, 12), (-12, h + 3, 16), 'water', desc='blue float on top of the level post',
              key='Float')
        models[look] = m
    at.notes.append('Looks H1, H3, H6: the brass level post at the front-west corner is short, medium or tall. '
                    'Same texture for every look. The core\'s top face is mostly hidden by the top flange; paint '
                    'it as wet stone with water.')
    return at, models


def drain_models():
    at = Atlas('Drain', blocks('Drain/Drain_Texture.png'), 'Drain')
    declare_water(at)
    m = Model('Drain', at, blocks('Drain/Drain.blockymodel'))
    m.box('Body', (-12, 0, -12), (12, 28, 12), 'iron_dark', desc='cast-iron sump box, heavy, with a raised rim at the '
          'bottom and the word-free embossed pattern of a drain cover')
    for f in 'WENS':
        water_port(m, f)
    m.box('Grate', (-9, 28, -9), (9, 32, 9), 'iron', skin={'top': 'Grate.top', 'bottom': 'Grate.top'},
          desc='drain grate frame; its top face is an iron grate with dark slots (water drains through it)')
    at.notes.append('No looks.')
    return at, {'default': m}


def gauge_models():
    at = Atlas('Gauge', blocks('Gauge/Gauge_Texture.png'), 'Pressure gauge')
    declare_water(at)
    m = Model('Gauge', at, blocks('Gauge/Gauge.blockymodel'))
    for f in 'WE':
        water_port(m, f)
    rod(m, 'Pipe', (-12, 9, -7), (12, 23, 7), 'x', 'iron', 'pipe.end', 'pipe.side_h', 'pipe.side_v', 'pipe')
    m.box('Neck', (-2, 14, 7), (2, 18, 10), 'iron', desc='short neck from the pipe to the gauge')
    m.box('Dial', (-8, 8, 10), (8, 24, 13), 'brass', skin={'front': 'Dial.face'}, fmat={'front': 'dial'},
          desc='gauge case (brass); its front face is the dial: cream face, black tick marks on a 270 degree arc '
               'from lower left to lower right, a red zone at the right end, brass bezel ring')
    nd = m.group('Needle', (0, 16, 13.5), quat('z', -35))
    m.box('Needle_Bar', (-0.5, 0, -0.5), (0.5, 6, 0.5), 'black', desc='needle', parent=nd)
    m.box('Needle_Hub', (-1, 15, 13), (1, 17, 14), 'brass', desc='needle hub')
    at.notes.append('No looks (the reading is shown by the mod as text).')
    return at, {'default': m}


def generator_models():
    at = Atlas('Generator', blocks('Generator/Generator_Texture.png'), 'Water turbine generator')
    declare_water(at)
    declare_cable(at)
    models = {}
    for look in ('Off', 'Slow', 'Normal', 'Fast'):
        m = Model(f'Generator_{look}', at, blocks(f'Generator/Generator_{look}.blockymodel'))
        for f in 'WE':
            water_port(m, f, 9)
        m.box('Base', (-15, 0, -12), (15, 3, 12), 'wood_dark', desc='wooden skid, iron corner brackets')
        m.box('Casing', (-9, 3, -9), (9, 25, 9), 'iron', desc='turbine casing, riveted iron')
        wheel(m, 'Rotor', (0, 14, 10.5), 8, 2, 'brass', 'Rotor')
        m.box('Coil', (-7, 25, -6), (7, 31, 6), 'copper', desc='dynamo coil: tightly wound copper wire')
        m.box('Pole', (-9, 24, -7), (-7, 32, 7), 'iron_dark', desc='dynamo pole piece (dark iron)', key='Pole')
        m.box('Pole', (7, 24, -7), (9, 32, 7), 'iron_dark', desc='dynamo pole piece (dark iron)', key='Pole')
        m.box('Terminal_Box', (-7, 9, -12), (7, 23, -9), 'brass', desc='terminal box on the north side')
        cable_gland(m, 'N', 12)
        models[look] = m
    at.notes.append('Looks Off, Slow, Normal, Fast share model geometry and texture; the rotor wheel on the front '
                    'spins faster per look (animation Generator_Spin.blockyanim at different speeds).')
    return at, models


# ============================================================================ electric devices
def terminal_posts(m, base_top=3, h=20):
    for f, x0, x1 in (('W', -15, -11), ('E', 11, 15)):
        m.box('Post_' + f, (x0, base_top, -3), (x1, h, 3), 'brass', desc='brass terminal post', key='Post')
        rod(m, 'Nut_' + f, *slab(f, 15, 16, 4, 4), 'x', 'brass', 'nut.face', 'nut.edge_h', 'nut.edge_v',
            'terminal nut', plate=True)


def declare_posts(at):
    at.declare('nut.face', 4, 4, 'brass', 'terminal nut seen from the side: hexagonal brass nut, the bare copper wire '
               'of the neighbouring block ends here')
    at.declare('nut.edge_h', 4, 1, 'brass', 'side of the terminal nut')
    at.declare('nut.edge_v', 1, 4, 'brass', 'side of the terminal nut')


def splitter_models():
    at = Atlas('Cable_Splitter', blocks('Cable_Splitter/Cable_Splitter_Texture.png'), 'Cable splitter')
    declare_wire(at)
    declare_cable(at)
    at.declare('luga.face', 8, 8, 'brass', 'terminal plate of wire "a": brass with a red paint dot')
    at.declare('lugb.face', 8, 8, 'brass', 'terminal plate of wire "b": brass with a black paint dot')
    m = Model('Cable_Splitter', at, blocks('Cable_Splitter/Cable_Splitter.blockymodel'))
    m.box('Box', (-10, 0, -10), (10, 24, 10), 'wood', desc='junction box: wooden box with iron corner fittings')
    m.box('Lid', (-11, 24, -11), (11, 26, 11), 'iron', desc='iron lid with four screws')
    cable_gland(m, 'W', 10)
    wire_lug(m, 'N', 10, 'luga')
    wire_lug(m, 'S', 10, 'lugb')
    at.notes.append('No looks. The cable enters on the west; wire "a" leaves north (red dot), wire "b" south (black '
                    'dot).')
    return at, {'default': m}


BAND_COLOURS = {'R10': ('band_brown', 'band_black', 'band_black'), 'R100': ('band_brown', 'band_black', 'band_brown'),
                'R1000': ('band_brown', 'band_black', 'band_red'), 'R1': ('band_brown', 'band_black', 'band_gold')}


def resistor_models():
    at = Atlas('Resistor', blocks('Resistor/Resistor_Texture.png'), 'Resistor')
    declare_posts(at)
    models = {}
    for look in ('R10', 'R100', 'R1000', 'R1'):
        m = Model(f'Resistor_{look}', at, blocks(f'Resistor/Resistor_{look}.blockymodel'))
        m.box('Base', (-15, 0, -8), (15, 3, 8), 'slate', desc='slate base plate')
        terminal_posts(m, 3, 20)
        rod(m, 'Lead', (-11, 15, -1), (-8, 17, 1), 'x', 'copper', 'Lead.end', 'Lead.side_h', 'Lead.side_v',
            'copper lead')
        rod(m, 'Lead', (8, 15, -1), (11, 17, 1), 'x', 'copper', 'Lead.end', 'Lead.side_h', 'Lead.side_v',
            'copper lead')
        m.box('Body', (-8, 12, -4), (8, 20, 4), 'clay', desc='resistor body: fired clay cylinder (painted as round)')
        cols = BAND_COLOURS[look] + ('band_gold',)
        for (x0, x1), col in zip(((-6, -4), (-3, -1), (0, 2), (4, 6)), cols):
            m.box('Band', (x0, 11.5, -4.5), (x1, 20.5, 4.5), col, desc=MATERIALS[col][1], key=col)
        models[look] = m
    at.notes.append('Looks R10, R100, R1000, R1 use the same texture; the third colour band changes by using a '
                    'different band region (brown-black-black, brown-black-brown, brown-black-red, '
                    'brown-black-gold); the fourth band is always gold. Paint each band region as a ring of that '
                    'colour.')
    return at, models


BULB_GLASS = {'Off': 'glass', 'Dim': 'glass_dim', 'On': 'glass_on', 'Bright': 'glass_bright', 'Burnt': 'glass_burnt'}


def bulb_models():
    at = Atlas('Bulb', blocks('Bulb/Bulb_Texture.png'), 'Light bulb')
    declare_posts(at)
    models = {}
    for look, gm in BULB_GLASS.items():
        m = Model(f'Bulb_{look}', at, blocks(f'Bulb/Bulb_{look}.blockymodel'))
        m.box('Base', (-15, 0, -8), (15, 3, 8), 'wood', desc='wooden base board')
        terminal_posts(m, 3, 20)
        rod(m, 'Lead', (-11, 15, -1), (-5, 17, 1), 'x', 'copper', 'Lead.end', 'Lead.side_h', 'Lead.side_v',
            'copper lead')
        rod(m, 'Lead', (5, 15, -1), (11, 17, 1), 'x', 'copper', 'Lead.end', 'Lead.side_h', 'Lead.side_v',
            'copper lead')
        m.box('Socket_Foot', (-4, 3, -4), (4, 6, 4), 'ceramic', desc='ceramic socket foot')
        m.box('Socket', (-5, 6, -5), (5, 14, 5), 'brass', skin='same', desc='brass screw socket (screw thread rings)')
        g = 'G' + look
        m.box('Glass', (-7, 14, -7), (7, 26, 7), gm, skin={f: g + '.side' for f in ('front', 'back', 'left', 'right')}
              | {'top': g + '.top', 'bottom': g + '.top'}, desc=f'glass bulb ({MATERIALS[gm][1]}), lower part; '
              'a coiled filament visible through the glass')
        m.box('Glass_Top', (-5, 26, -5), (5, 30, 5), gm, skin={f: g + '.tside' for f in ('front', 'back', 'left',
              'right')} | {'top': g + '.ttop', 'bottom': g + '.ttop'}, desc=f'glass bulb ({MATERIALS[gm][1]}), '
              'upper part')
        m.box('Glass_Tip', (-1.5, 30, -1.5), (1.5, 31, 1.5), gm, skin='same', key=g + '_tip',
              desc='glass tip')
        models[look] = m
    at.notes.append('Looks: Off (clear glass, dark filament), Dim (amber glow), On (warm yellow glow), Bright '
                    '(white-yellow glare), Burnt (smoky black glass, broken filament). Each look uses its own glass '
                    'regions (prefix GOff, GDim, GOn, GBright, GBurnt); the rest is shared.')
    return at, models


def battery_models():
    at = Atlas('Battery', blocks('Battery/Battery_Texture.png'), 'Battery')
    declare_wire(at)
    at.declare('lugm.face', 8, 8, 'brass', 'minus terminal plate: brass, a black "-" painted on it')
    at.declare('lugp.face', 8, 8, 'brass', 'plus terminal plate: brass, a red "+" painted on it')
    m = Model('Battery', at, blocks('Battery/Battery.blockymodel'))
    m.box('Crate', (-12, 0, -10), (12, 20, 10), 'wood', desc='wooden battery crate with iron corner bands; a '
          'black "-" near the west end and a red "+" near the east end on the front and back')
    for i, x in enumerate((-7, 0, 7)):
        m.box('Cell', (x - 3, 20, -3), (x + 3, 28, 3), 'ceramic', desc='ceramic cell jar', key='Cell')
        m.box('Cap', (x - 2, 28, -2), (x + 2, 30, 2), 'iron_dark', desc='cell cap (dark lead)', key='Cap')
    m.box('Strap', (-7, 29, -1), (7, 30, 1), 'copper', desc='copper strap joining the cells')
    wire_lug(m, 'W', 12, 'lugm')
    wire_lug(m, 'E', 12, 'lugp')
    at.notes.append('No looks. West terminal = minus, east terminal = plus.')
    return at, {'default': m}


def dial_device(m, cab_mat, cab_desc, needle_deg, dial_y, cab_top, needle_len=8):
    m.box('Cabinet', (-11, 0, -10), (11, cab_top, 9), cab_mat, desc=cab_desc)
    m.box('Dial', (-6, dial_y - 6, 9), (6, dial_y + 6, 10), 'dial', skin={'front': 'Dial.face'},
          desc='dial plate: cream face with a black scale arc (four marks, left to right: low to high), brass rim')
    nd = m.group('Needle', (0, dial_y - 4, 10.5), quat('z', needle_deg))
    m.box('Needle_Bar', (-0.5, 0, -0.5), (0.5, needle_len, 0.5), 'black', desc='needle', parent=nd)
    m.box('Needle_Hub', (-1, dial_y - 5, 10), (1, dial_y - 3, 11), 'brass', desc='needle hub')


def voltage_source_models():
    at = Atlas('Voltage_Source', blocks('Voltage_Source/Voltage_Source_Texture.png'), 'Voltage source')
    declare_wire(at)
    at.declare('lugm.face', 8, 8, 'brass', 'minus terminal plate: brass, a black "-" painted on it')
    at.declare('lugp.face', 8, 8, 'brass', 'plus terminal plate: brass, a red "+" painted on it')
    models = {}
    for look, deg in (('V24', 20), ('V120', -15), ('V230', -50), ('V12', 50)):
        m = Model(f'Voltage_Source_{look}', at, blocks(f'Voltage_Source/Voltage_Source_{look}.blockymodel'))
        dial_device(m, 'iron', 'iron cabinet with riveted edges and a small brass name plate with a lightning '
                    'bolt', deg, 16, 26)
        m.box('Knob', (-3, 26, -3), (3, 29, 3), 'black', desc='adjusting knob (black ebonite, knurled)')
        m.box('Knob_Cap', (-1, 29, -1), (1, 30, 1), 'brass', desc='knob cap')
        wire_lug(m, 'W', 11, 'lugm')
        wire_lug(m, 'E', 11, 'lugp')
        models[look] = m
    at.notes.append('Looks V12, V24, V120, V230: only the needle angle changes (geometry). Same texture.')
    return at, models


def current_source_models():
    at = Atlas('Current_Source', blocks('Current_Source/Current_Source_Texture.png'), 'Current source')
    declare_wire(at)
    at.declare('lugm.face', 8, 8, 'brass', 'minus terminal plate: brass, a black "-" painted on it')
    at.declare('lugp.face', 8, 8, 'brass', 'plus terminal plate: brass, a red "+" painted on it')
    models = {}
    for look, deg in (('A1', 20), ('A5', -15), ('A10', -50), ('A0p1', 50)):
        m = Model(f'Current_Source_{look}', at, blocks(f'Current_Source/Current_Source_{look}.blockymodel'))
        dial_device(m, 'wood', 'wooden cabinet with brass corner fittings', deg, 13, 22)
        m.box('Bracket', (-10, 22, -3), (-8, 30, 3), 'iron_dark', desc='coil bracket', key='Bracket')
        m.box('Bracket', (8, 22, -3), (10, 30, 3), 'iron_dark', desc='coil bracket', key='Bracket')
        m.box('Coil', (-8, 23, -4), (8, 29, 4), 'copper', desc='copper coil, tightly wound wire')
        m.box('Core', (-11, 25, -1), (11, 27, 1), 'iron', desc='iron core rod through the coil')
        wire_lug(m, 'W', 11, 'lugm')
        wire_lug(m, 'E', 11, 'lugp')
        models[look] = m
    at.notes.append('Looks A0p1, A1, A5, A10: only the needle angle changes (geometry). Same texture.')
    return at, models


def rectifier_models():
    at = Atlas('Rectifier', blocks('Rectifier/Rectifier_Texture.png'), 'Rectifier')
    declare_cable(at)
    m = Model('Rectifier', at, blocks('Rectifier/Rectifier.blockymodel'))
    m.box('Body', (-12, 0, -9), (12, 24, 9), 'iron', skin={'left': 'Body.ac', 'right': 'Body.dc'},
          desc='rectifier housing, iron with louvres; west side (AC) marked with a wave "~", east side (DC) with '
               '"=" and a small red "+" / black "-"')
    m.box('Rod', (-1, 24, -1), (1, 32, 1), 'iron_dark', desc='stack rod')
    for y in (25, 27, 29, 31):
        m.box('Plate', (-7, y, -7), (7, y + 1, 7), 'copper', desc='rectifier plate (copper oxide, dark copper with '
              'a lighter edge)', key='Plate')
    cable_gland(m, 'W', 12)
    cable_gland(m, 'E', 12)
    at.notes.append('No looks. West = AC side, east = DC side.')
    return at, {'default': m}


def toggle(m, look_up, knob_mat, base_z=8):
    m.box('Toggle_Base', (-4, 14, base_z), (4, 22, base_z + 2), 'black', desc='toggle socket plate')
    g = m.group('Toggle', (0, 18, base_z + 2), quat('x', 25 if look_up else 155))
    m.box('Toggle_Arm', (-1, 0, -1), (1, 7, 1), 'iron_light', desc='toggle lever', parent=g)
    m.box('Toggle_Knob', (-1.5, 6, -1.5), (1.5, 9, 1.5), knob_mat, desc='toggle knob', parent=g)


def breaker_models():
    at = Atlas('Breaker', blocks('Breaker/Breaker_Texture.png'), 'Circuit breaker')
    declare_wire(at)
    models = {}
    for look, up in (('Closed', True), ('Tripped', False)):
        m = Model(f'Breaker_{look}', at, blocks(f'Breaker/Breaker_{look}.blockymodel'))
        m.box('Box', (-10, 0, -8), (10, 26, 8), 'slate', desc='breaker box: dark slate with brass screws, a white '
              'rating plate')
        toggle(m, up, 'black')
        flag = 'green' if up else 'red'
        m.box('Flag', (4, 5, 8), (8, 9, 9), flag, desc='trip flag window: ' + ('green (closed)' if up else
              'red (tripped)'), key='Flag_' + look)
        wire_lug(m, 'W', 10)
        wire_lug(m, 'E', 10)
        models[look] = m
    at.notes.append('Looks: Closed (toggle up, green flag), Tripped (toggle down, red flag). The flag uses region '
                    'Flag_Closed or Flag_Tripped; the rest is shared.')
    return at, models


def rcd_models():
    at = Atlas('Rcd', blocks('Rcd/Rcd_Texture.png'), 'Residual current device')
    declare_cable(at)
    models = {}
    for look, up in (('Closed', True), ('Tripped', False)):
        m = Model(f'Rcd_{look}', at, blocks(f'Rcd/Rcd_{look}.blockymodel'))
        m.box('Box', (-11, 0, -8), (11, 26, 8), 'ceramic', desc='RCD housing: ivory ceramic with brass screws')
        toggle(m, up, 'black')
        m.box('Test_Button', (-8, 5, 8), (-4, 9, 10), 'yellow', desc='yellow test button')
        flag = 'green' if up else 'red'
        m.box('Flag', (4, 5, 8), (8, 9, 9), flag, desc='trip flag window: ' + ('green (closed)' if up else
              'red (tripped)'), key='Flag_' + look)
        cable_gland(m, 'W', 11)
        cable_gland(m, 'E', 11)
        models[look] = m
    at.notes.append('Looks: Closed (toggle up, green flag), Tripped (toggle down, red flag). The flag uses region '
                    'Flag_Closed or Flag_Tripped; the rest is shared.')
    return at, models


def switch_models():
    at = Atlas('Switch', blocks('Switch/Switch_Texture.png'), 'Knife switch')
    declare_posts(at)
    models = {}
    for look, deg in (('Off', 42), ('On', 0)):
        m = Model(f'Switch_{look}', at, blocks(f'Switch/Switch_{look}.blockymodel'))
        m.box('Base', (-15, 0, -7), (15, 4, 7), 'slate', desc='slate base plate with brass screws')
        for f, x0, x1 in (('W', -15, -12), ('E', 12, 15)):
            m.box('Post_' + f, (x0, 4, -3), (x1, 19, 3), 'brass', desc='brass terminal post', key='Post')
            rod(m, 'Nut_' + f, *slab(f, 15, 16, 4, 4), 'x', 'brass', 'nut.face', 'nut.edge_h', 'nut.edge_v',
                'terminal nut', plate=True)
        rod(m, 'Strap', (-12, 6, -1), (-10, 8, 1), 'x', 'copper', 'Strap.end', 'Strap.side', 'Strap.side_v',
            'copper strap')
        rod(m, 'Strap', (10, 6, -1), (12, 8, 1), 'x', 'copper', 'Strap.end', 'Strap.side', 'Strap.side_v',
            'copper strap')
        m.box('Hinge', (-10, 4, -3), (-6, 18, 3), 'brass', desc='hinge block (brass)')
        m.box('Clip', (6, 4, -3), (10, 15, 3), 'brass', desc='clip block (brass)')
        m.box('Jaw', (7, 15, -2.5), (9, 19, -1.5), 'brass', desc='clip jaw', key='Jaw')
        m.box('Jaw', (7, 15, 1.5), (9, 19, 2.5), 'brass', desc='clip jaw', key='Jaw')
        b = m.group('Blade', (-8, 17, 0), quat('z', deg))
        m.box('Blade_Bar', (0, -1, -1), (16, 1, 1), 'copper', desc='copper knife blade', parent=b)
        m.box('Blade_Handle', (13, 1, -1.5), (16, 6, 1.5), 'black', desc='black ebonite handle', parent=b)
        models[look] = m
    at.notes.append('Looks: Off (blade raised), On (blade down in the clip). Same texture.')
    return at, models


def ground_models():
    at = Atlas('Ground', blocks('Ground/Ground_Texture.png'), 'Grounding rod')
    m = Model('Ground', at, blocks('Ground/Ground.blockymodel'))
    m.box('Collar', (-6, 0, -6), (6, 3, 6), 'stone', desc='stone collar where the rod enters the ground')
    rod(m, 'Rod', (-2, 0, -2), (2, 32, 2), 'y', 'copper', 'Rod.end', 'Rod.side_h', 'Rod.side',
        'copper grounding rod')
    m.box('Clamp', (-4, 13, -4), (4, 19, 4), 'brass', desc='brass clamp, a grounding symbol (three lines of '
          'decreasing length) stamped on it')
    for f in 'WENS':
        rod(m, 'Strap_' + f, *slab(f, 4, 15, 2, 2), AXIS_OF[f], 'copper', 'Strap.end', 'Strap.side_h',
            'Strap.side_v', 'copper strap')
        rod(m, 'Lug_' + f, *slab(f, 15, 16, 6, 6), AXIS_OF[f], 'brass', 'Lug.face', 'Lug.edge_h', 'Lug.edge_v',
            'brass terminal plate (a wire from the neighbouring block ends here)', plate=True)
    at.notes.append('No looks. Wires connect on the four sides (the brass plates) and on top (the rod end).')
    return at, {'default': m}


# ============================================================================ chain blocks (wire, cable)
PIPE_TEMPLATE = os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates', 'PipeConnectedBlockTemplate.json')
TAG_DIR = {'West': 'W', 'East': 'E', 'North': 'N', 'South': 'S', 'Up': 'U', 'Down': 'D'}
DIR_TAG = {v: k for k, v in TAG_DIR.items()}
OPP = {'W': 'E', 'E': 'W', 'N': 'S', 'S': 'N', 'U': 'D', 'D': 'U'}


def shape_state(shape):
    """State name of a connected shape (as in the v1 pipe: IFlat -> Iflat, XTUp -> XTup)."""
    if shape.startswith('XT'):
        return 'XT' + shape[2:].lower()
    return shape[0] + shape[1:].lower()


def pipe_shapes():
    """Shape name -> set of directions (from the pipe template's face tags), template order."""
    t = json.load(open(PIPE_TEMPLATE, encoding='utf-8'))
    return {name: {TAG_DIR[f] for f in s.get('FaceTags', {})} for name, s in t['Shapes'].items()}


def chain_models(kind):
    """Wire or cable: one model per connected shape of the pipe template."""
    if kind == 'Wire':
        at = Atlas('Wire', blocks('Wire/Wire_Texture.png'), 'Bare copper wire')
        t, mat = 4, 'copper_bare'
        side = 'bare copper wire: a few twisted strands, bright copper with a darker oxidised edge (it must read '
        side += 'as UNinsulated metal)'
    else:
        at = Atlas('Cable', blocks('Cable/Cable_Texture.png'), 'Insulated cable')
        t, mat = 8, 'rubber'
        side = 'insulated cable: dark rubber or tarred cloth, a faint spiral wrap, two thin lighter lines along it'
    at.declare('run_h', 32, t, mat, side + ' (running left-right in the image)')
    at.declare('run_v', t, 32, mat, side + ' (running up-down in the image)')
    at.declare('end', t, t, mat, 'cross-section of the ' + kind.lower())
    models = {}
    for shape, dirs in pipe_shapes().items():
        m = Model(f'{kind}_{shape}', at, blocks(f'{kind}/{kind}_{shape_state(shape)}.blockymodel'))
        if shape == 'Disconnected':
            if kind == 'Wire':
                m.box('Coil', (-5, 13, -5), (5, 19, 5), mat, desc='small coil of bare copper wire (loose block)')
                m.box('Coil_Core', (-2, 12, -2), (2, 20, 2), 'wood', desc='wooden spool core')
            else:
                m.box('Coil', (-8, 12, -8), (8, 20, 8), mat, desc='coiled cable (loose block)')
                m.box('Coil_Core', (-3, 11, -3), (3, 21, 3), 'wood', desc='wooden spool core')
            models[shape] = m
            continue
        h = t / 2
        axes = {'x': {'W', 'E'}, 'y': {'U', 'D'}, 'z': {'N', 'S'}}
        straight = [a for a, s in axes.items() if dirs == s]
        if straight:
            a = straight[0]
            f = 'W' if a == 'x' else ('D' if a == 'y' else 'N')
            rod(m, 'Run', *slab(f, -16, 16, t, t), a, mat, 'end', 'run_h', 'run_v', side.split(':')[0])
            models[shape] = m
            continue
        j = h if len(dirs) == 2 else (3 if kind == 'Wire' else 6)
        if len(dirs) >= 3 or len(dirs) == 1:
            jm = mat if kind == 'Wire' else ('brass' if len(dirs) == 1 else 'rubber')
            jdesc = {('Wire', True): 'solder blob joining the wires (copper, a little tin-grey)',
                     ('Wire', False): 'crimped wire end (copper)',
                     ('Cable', True): 'cable splice: thick wrap of tarred cloth tape',
                     ('Cable', False): 'brass end cap of the cable'}[(kind, len(dirs) >= 3)]
            jj = j if len(dirs) >= 3 else (3 if kind == 'Wire' else 5)
            m.box('Joint', (-jj, CY - jj, -jj), (jj, CY + jj, jj), jm, skin='same', desc=jdesc,
                  key='Joint' if len(dirs) >= 3 else 'Cap')
            j = jj if len(dirs) >= 3 else h
        else:
            m.box('Elbow', (-h, CY - h, -h), (h, CY + h, h), mat, skin='same', desc='bend of the ' + kind.lower(),
                  key='Elbow')
        for d in sorted(dirs):
            rod(m, 'Arm_' + d, *slab(d, j, 16, t, t), AXIS_OF[d], mat, 'end', 'run_h', 'run_v', side.split(':')[0])
        models[shape] = m
    at.notes.append('Connected block: one model per shape (straight, bend, T, cross, vertical, stubs). Arms shorter '
                    'than 32 px use the left (or top) part of run_h / run_v, so paint those strips so that any '
                    'left part looks right; they also repeat end to end across blocks.')
    return at, models


# ============================================================================ tank
TANK_H = [  # (name, open horizontal sides in canonical orientation, rotatable)
    ('H0', set(), False), ('H1', {'W'}, True), ('H2o', {'W', 'E'}, True), ('H2a', {'W', 'S'}, True),
    ('H3', {'W', 'E', 'S'}, True), ('H4', {'W', 'E', 'N', 'S'}, False)]
TANK_V = [('Single', False, False), ('Bottom', True, False), ('Middle', True, True), ('Top', False, True)]  # above, below


def tank_shapes():
    out = []
    for vname, above, below in TANK_V:
        for hname, open_, rot in TANK_H:
            out.append((f'{vname}{hname}', open_, above, below, rot))
    return out


def tank_models():
    at = Atlas('Tank', blocks('Tank/Tank_Texture.png'), 'Tank')
    at.declare('wall.out', 32, 32, 'iron', 'tank wall, outside: riveted iron plate; a row of rivets along every edge, a '
               'riveted strap at the bottom; it must tile seamlessly with itself left-right and up-down, because big '
               'tanks repeat it on every block')
    at.declare('wall.in', 32, 32, 'iron_dark', 'tank wall, inside (dark, wet iron; seen only through gaps)')
    models = {}
    for name, open_, above, below, _ in tank_shapes():
        m = Model(f'Tank_{name}', at, blocks(f'Tank/Tank_{name}.blockymodel'))
        walled = {'W', 'E', 'N', 'S'} - open_
        x0, x1 = (-14 if 'W' in walled else -16), (14 if 'E' in walled else 16)
        z0, z1 = (-14 if 'N' in walled else -16), (14 if 'S' in walled else 16)
        for f in sorted(walled):
            if f in 'NS':
                lo, hi = ((-16, 0, -16), (16, 32, -14)) if f == 'N' else ((-16, 0, 14), (16, 32, 16))
                out_face, in_face = ('back', 'front') if f == 'N' else ('front', 'back')
            else:
                lo, hi = ((-16, 0, z0), (-14, 32, z1)) if f == 'W' else ((14, 0, z0), (16, 32, z1))
                out_face, in_face = ('left', 'right') if f == 'W' else ('right', 'left')
            sk = {out_face: 'wall.out', in_face: 'wall.in'}
            m.box('Wall_' + f, lo, hi, 'iron', skin=sk, fmat={in_face: 'iron_dark'}, key='Wall',
                  desc='tank wall')
            nd = m.root.children[-1]
            for ff in FACES:  # edges of the wall plate
                if ff not in sk:
                    w, h = face_dims(nd.size, ff)
                    nd.skin[ff] = 'edge_h' if w >= h else 'edge_v'
        if not walled:  # inside a big tank: an iron tie rod (also keeps the model from being empty)
            m.box('Tie_Rod', (-1, 0, -1), (1, 32, 1), 'iron_dark', desc='tie rod inside big tanks', key='Tie_Rod')
        if not above:
            m.box('Lid', (x0, 28, z0), (x1, 30, z1), 'iron', skin={'top': 'lid.top', 'bottom': 'lid.bottom',
                  'front': 'lid.edge', 'back': 'lid.edge', 'left': 'lid.edge', 'right': 'lid.edge'},
                  desc='tank lid: riveted iron plate seen from above (tiles like the walls)')
            if not open_:
                m.box('Hatch', (-6, 30, -6), (6, 32, 6), 'iron_light', desc='round inspection hatch with a handle')
        if not below:
            m.box('Floor', (x0, 0, z0), (x1, 2, z1), 'iron_dark', skin={'top': 'floor.top', 'bottom': 'floor.top',
                  'front': 'floor.edge', 'back': 'floor.edge', 'left': 'floor.edge', 'right': 'floor.edge'},
                  desc='tank floor (inside, dark)')
        models[name] = m
    at.declare('edge_h', 32, 2, 'iron', 'top or side edge of a wall plate')
    at.declare('edge_v', 2, 32, 'iron', 'vertical edge of a wall plate')
    at.notes.append('Connected block: 24 shapes. Walls appear only on sides without a neighbouring tank, the lid '
                    'only without a tank above, the floor only without a tank below, so stacked and side-by-side '
                    'tanks merge into one big tank. Every wall uses region wall.out (or a left part of it).')
    return at, models


def tank_template():
    def rule(d, include, tag='HydroTank'):
        dx, dy, dz = {'W': (-1, 0, 0), 'E': (1, 0, 0), 'D': (0, -1, 0), 'U': (0, 1, 0), 'N': (0, 0, -1),
                      'S': (0, 0, 1)}[d]
        return {'Position': {'X': dx, 'Y': dy, 'Z': dz}, 'IncludeOrExclude': 'Include' if include else 'Exclude',
                'FaceTags': {DIR_TAG[OPP[d]]: [tag]}}

    tags = {DIR_TAG[d]: ['PipeConnection', 'HydroTank'] for d in 'EWSNUD'}
    shapes = {}
    for name, open_, above, below, rot in tank_shapes():
        rules = [rule(d, d in open_) for d in 'WENS'] + [rule('U', above), rule('D', below)]
        shapes[name] = {'FaceTags': tags, 'PatternsToMatchAnyOf': [
            {'Type': 'Custom', 'AllowedPatternTransformations': {'IsCardinallyRotatable': rot}, 'RulesToMatch': rules}]}
    return {'ConnectsToOtherMaterials': True, 'DefaultShape': 'SingleH0', 'Shapes': shapes}


# ============================================================================ multimeter
def multimeter_models():
    at = Atlas('Multimeter', 'Items/Hydrodynamics/Multimeter/Multimeter_Texture.png', 'Multimeter (handheld)')
    m = Model('Multimeter', at, 'Items/Hydrodynamics/Multimeter/Multimeter.blockymodel', fmt='character')
    m.box('Case', (-8, 0, -3), (8, 22, 3), 'wood', skin={'front': 'Case.face', 'back': 'Case.face'},
          fmat={'front': 'dial', 'back': 'dial'}, desc='front and back of the meter: a wooden case frame around a '
          'cream dial window (scale arc and black needle in the upper half), a brass range switch below')
    m.box('Knob', (-2, 3, -4), (2, 7, 4), 'brass', desc='brass range selector knob (front and back)')
    m.box('Corner', (-9, 20, -3.5), (9, 23, 3.5), 'brass', desc='brass top rail')
    for x, col in ((-5, 'red'), (5, 'black')):
        m.box('Lead', (x - 1, 23, -1), (x + 1, 31, 1), col, desc=f'{col} probe lead (rubber)', key='Lead_' + col)
        m.box('Probe', (x - 1.5, 31, -1.5), (x + 1.5, 37, 1.5), col, desc=f'{col} probe handle', key='Probe_' + col)
        m.box('Tip', (x - 0.5, 37, -0.5), (x + 0.5, 41, 0.5), 'iron_light', desc='steel probe tip', key='Tip')
    at.notes.append('Handheld item, no looks.')
    return at, {'default': m}


# ============================================================================ pipe XTdown (mirror of XTup)
def mirror_y_model(src):
    """Mirror a blockymodel at the plane y = 16 (for the pipe's missing XTdown shape). Every box is
    mirrored in its own frame too: its top and bottom layouts swap and every face's image flips
    vertically (same texture pixels, see uv_axes)."""
    m = json.loads(json.dumps(src))
    dims = {'front': 'y', 'back': 'y', 'left': 'y', 'right': 'y', 'top': 'z', 'bottom': 'z'}

    def flip_v(lay, h):
        du, dv = uv_axes(lay)
        lay['offset']['x'] = r5(lay['offset']['x'] + h * dv[0])
        lay['offset']['y'] = r5(lay['offset']['y'] + h * dv[1])
        lay['mirror']['y'] = not lay['mirror']['y']

    def walk(n, top_level):
        p = n['position']
        p['y'] = r5(32 - p['y']) if top_level else r5(-p['y'])
        n['shape']['offset']['y'] = r5(-n['shape']['offset']['y'])
        o = n['orientation']
        o['x'], o['z'] = r5(-o['x']), r5(-o['z'])
        sh = n['shape']
        lay = sh.get('textureLayout', {})
        if sh.get('type') == 'box' and lay:
            size = sh['settings']['size']
            top, bottom = lay.pop('top', None), lay.pop('bottom', None)
            if bottom is not None:
                lay['top'] = bottom
            if top is not None:
                lay['bottom'] = top
            for f, l in lay.items():
                flip_v(l, size[dims[f]])
        for c in n.get('children', []):
            walk(c, False)

    for n in m['nodes']:
        walk(n, True)
    return m


# ============================================================================ contract (parsed from the Java API)
def parse_ids():
    src = open(os.path.join(JAVA_API, 'Ids.java'), encoding='utf-8').read()
    import re
    return dict(re.findall(r'public static final String (\w+) = "([^"]*)";', src))


def parse_kinds():
    """ElementKind entries: name -> dict(id, domain, block, shape, ports, looks)."""
    import re
    src = open(os.path.join(JAVA_API, 'ElementKind.java'), encoding='utf-8').read()
    ids = parse_ids()
    body = src[src.index('public enum ElementKind {'):src.index('/** How blocks of this kind group')]
    starts = [m for m in re.finditer(r'^\s{4}([A-Z_]+)\("(\w+)", Domain\.(\w+), (Ids\.\w+|null), Shape\.(\w+),\s*'
                                     r'"((?:[^"\\]|\\.)*)"', body, re.M)]
    kinds = {}
    for i, m in enumerate(starts):
        text = body[m.start():starts[i + 1].start() if i + 1 < len(starts) else len(body)]
        lists = re.findall(r'List\.of\(([^)]*)\)', text)
        looks = re.findall(r'"([^"]*)"', lists[-1]) if lists else []
        block = None if m.group(4) == 'null' else ids[m.group(4)[4:]]
        kinds[m.group(1)] = {'id': m.group(2), 'domain': m.group(3), 'block': block, 'shape': m.group(5),
                             'ports': m.group(6).replace('\\"', '"'), 'looks': looks}
    return kinds


# ============================================================================ item specs
TAG = {'water': 'PipeConnection', 'wire': 'WireConnection', 'cable': 'CableConnection'}
PORT_TEMPLATES = {  # template id -> face -> conductor (the faces in the block's local frame)
    'Hydro_Ports_Water_WE': {'W': 'water', 'E': 'water'},
    'Hydro_Ports_Water_All': {d: 'water' for d in 'WENSUD'},
    'Hydro_Ports_Water_NoDown': {d: 'water' for d in 'WENSU'},
    'Hydro_Ports_Generator': {'W': 'water', 'E': 'water', 'N': 'cable'},
    'Hydro_Ports_Wire_WE': {'W': 'wire', 'E': 'wire'},
    'Hydro_Ports_Wire_NoDown': {d: 'wire' for d in 'WENSU'},
    'Hydro_Ports_Cable_WE': {'W': 'cable', 'E': 'cable'},
    'Hydro_Ports_Splitter': {'W': 'cable', 'N': 'wire', 'S': 'wire'},
}

R_IRON, R_COPPER, R_PLANKS, R_ROCK = 'Ingredient_Bar_Iron', 'Ingredient_Bar_Copper', 'Wood_Planks', 'Rock'
SAP, FIBRE, CHARCOAL, LEATHER = 'Ingredient_Tree_Sap', 'Ingredient_Fibre', 'Ingredient_Charcoal', 'Ingredient_Leather_Light'
RESOURCE_TYPES = {R_PLANKS, R_ROCK}

IDS = parse_ids()
# kind name -> spec
SPECS = {
    'VALVE': dict(models=valve_models, template='Hydro_Ports_Water_WE', name='Valve', heavy=True,
                  desc='Inline stopcock for pipes. Use it to open it, half open it or close it.',
                  recipe=[(R_IRON, 1), (R_COPPER, 1)], out=1, sound=IDS['SFX_VALVE']),
    'PUMP': dict(models=pump_models, template='Hydro_Ports_Water_WE', name='Pump', heavy=True,
                 desc='Raises the water head from its west port to its east port while it runs. Use it to switch it '
                      'on or off.', recipe=[(R_IRON, 3), (R_COPPER, 2), (R_PLANKS, 2)], out=1, sound=IDS['SFX_CLICK']),
    'SPRING': dict(models=spring_models, template='Hydro_Ports_Water_All', name='Spring', heavy=True,
                   desc='A source of water at a fixed head. Use it to change the head.',
                   recipe=[(R_ROCK, 4), (R_IRON, 2)], out=1, sound=IDS['SFX_VALVE']),
    'DRAIN': dict(models=drain_models, template='Hydro_Ports_Water_NoDown', name='Drain', heavy=True,
                  desc='Lets water run off into the ground.', recipe=[(R_IRON, 2), (R_ROCK, 2)], out=1),
    'GAUGE': dict(models=gauge_models, template='Hydro_Ports_Water_WE', name='Pressure Gauge', heavy=True,
                  desc='An inline pipe piece with a pressure dial. Use it to read the pressure.',
                  recipe=[(R_IRON, 1), (R_COPPER, 1)], out=1),
    'GENERATOR': dict(models=generator_models, template='Hydro_Ports_Generator', name='Water Turbine', heavy=True,
                      desc='Flowing water turns its rotor and makes alternating current on its cable side (north).',
                      recipe=[(R_IRON, 4), (R_COPPER, 4), (R_PLANKS, 2)], out=1),
    'SPLITTER': dict(models=splitter_models, template='Hydro_Ports_Splitter', name='Cable Splitter',
                     desc='Splits an insulated cable (west) into two bare wires, a (north) and b (south).',
                     recipe=[(R_COPPER, 1), (R_PLANKS, 1), (SAP, 1)], out=1),
    'RESISTOR': dict(models=resistor_models, template='Hydro_Ports_Wire_WE', name='Resistor',
                     desc='Limits the current. Use it to change its resistance. Burns out when overloaded.',
                     recipe=[(R_COPPER, 1), (R_ROCK, 1), (CHARCOAL, 1)], out=1, sound=IDS['SFX_CLICK']),
    'BULB': dict(models=bulb_models, template='Hydro_Ports_Wire_WE', name='Light Bulb', light=True,
                 desc='Glows when current flows through it. Too much power burns it out.',
                 recipe=[(R_COPPER, 1), (CHARCOAL, 1), (SAP, 1)], out=1),
    'BATTERY': dict(models=battery_models, template='Hydro_Ports_Wire_WE', name='Battery',
                    desc='Stores charge. Minus terminal west, plus terminal east.',
                    recipe=[(R_COPPER, 2), (R_IRON, 1), (R_PLANKS, 1)], out=1),
    'VOLTAGE_SOURCE': dict(models=voltage_source_models, template='Hydro_Ports_Wire_WE', name='Voltage Source',
                           desc='Holds a fixed voltage between its terminals (minus west, plus east). Use it to '
                                'change the voltage.', recipe=[(R_COPPER, 3), (R_IRON, 2), (R_PLANKS, 1)], out=1,
                           sound=IDS['SFX_CLICK']),
    'CURRENT_SOURCE': dict(models=current_source_models, template='Hydro_Ports_Wire_WE', name='Current Source',
                           desc='Drives a fixed current (out of the east terminal). Use it to change the current.',
                           recipe=[(R_COPPER, 3), (R_IRON, 1), (R_PLANKS, 2)], out=1, sound=IDS['SFX_CLICK']),
    'RECTIFIER': dict(models=rectifier_models, template='Hydro_Ports_Cable_WE', name='Rectifier',
                      desc='Turns alternating current (west cable) into direct current (east cable).',
                      recipe=[(R_COPPER, 2), (R_IRON, 2)], out=1),
    'BREAKER': dict(models=breaker_models, template='Hydro_Ports_Wire_WE', name='Circuit Breaker',
                    desc='Opens the circuit when the current is too high. Use it to close or open it.',
                    recipe=[(R_COPPER, 1), (R_IRON, 1), (R_ROCK, 1)], out=1, sound=IDS['SFX_CLICK']),
    'RCD': dict(models=rcd_models, template='Hydro_Ports_Cable_WE', name='Residual Current Device',
                desc='Opens a cable when current leaks away. Use it to close or open it.',
                recipe=[(R_COPPER, 2), (R_IRON, 1), (R_ROCK, 1)], out=1, sound=IDS['SFX_CLICK']),
    'SWITCH': dict(models=switch_models, template='Hydro_Ports_Wire_WE', name='Switch',
                   desc='A knife switch. Use it to switch it on or off.', recipe=[(R_COPPER, 1), (R_PLANKS, 1)],
                   out=1, sound=IDS['SFX_CLICK']),
    'GROUND': dict(models=ground_models, template='Hydro_Ports_Wire_NoDown', name='Grounding Rod',
                   desc='Connects wires to the earth.', recipe=[(R_COPPER, 2)], out=1),
}
CHAIN_SPECS = {
    'PIPE': dict(name='Pipe', desc='Carries water. Connects to pipes and to the water ports of devices.',
                 recipe=[(R_IRON, 1)], out=4, template='PipeConnectedBlockTemplate', heavy=True),
    'WIRE': dict(name='Bare Wire', desc='Uninsulated copper wire. Touching it while current flows hurts.',
                 recipe=[(R_COPPER, 1)], out=8, template='Hydro_Wire_Template', hitbox='Hydro_Wire'),
    'CABLE': dict(name='Insulated Cable', desc='Two insulated conductors in one sheath. Safe to touch.',
                  recipe=[(R_COPPER, 1), (SAP, 1), (FIBRE, 1)], out=4, template='Hydro_Cable_Template',
                  hitbox='Hydro_Cable'),
    'TANK': dict(name='Tank', desc='Stores water. Tanks next to each other or stacked form one big tank.',
                 recipe=[(R_IRON, 4)], out=1, template='Hydro_Tank_Template', heavy=True),
}
OLD_NAMES = {'Debug_Pipe': 'Debug Pipe (v1)', 'Debug_Pump': 'Debug Pump (v1)', 'Debug_Sink': 'Debug Sink (v1)',
             'Debug_Source': 'Debug Source (v1)', 'Debug_Tank': 'Debug Tank (v1)', 'Debug_Valve': 'Debug Valve (v1)'}

LIGHTS = {'Dim': '#642', 'On': '#b95', 'Bright': '#fdb'}
ANIMS = {
    ('PUMP', 'On'): ('Blocks/Hydrodynamics/Pump/Pump_Spin.blockyanim', 1.0, IDS['SFX_PUMP']),
    ('GENERATOR', 'Slow'): ('Blocks/Hydrodynamics/Generator/Generator_Spin.blockyanim', 0.5, IDS['SFX_GENERATOR_SLOW']),
    ('GENERATOR', 'Normal'): ('Blocks/Hydrodynamics/Generator/Generator_Spin.blockyanim', 1.2,
                              IDS['SFX_GENERATOR_NORMAL']),
    ('GENERATOR', 'Fast'): ('Blocks/Hydrodynamics/Generator/Generator_Spin.blockyanim', 2.5, IDS['SFX_GENERATOR_FAST']),
}


def recipe(inputs, out):
    inp = []
    for item, q in inputs:
        inp.append({'ResourceTypeId': item, 'Quantity': q} if item in RESOURCE_TYPES else {'ItemId': item, 'Quantity': q})
    r = {'TimeSeconds': 1, 'Input': inp,
         'BenchRequirement': [{'Id': 'Workbench', 'Type': 'Crafting', 'Categories': ['Workbench_Tinkering']}]}
    if out != 1:
        r['OutputQuantity'] = out
    return r


def tex_colour(path):
    img = read_png(os.path.join(COMMON, path))
    px = img[img[..., 3] > 0][:, :3].astype(float)
    return '#%02x%02x%02x' % tuple(int(v) for v in np.median(px, 0))


def item_json(bid, kind_id, name_desc, model, texture, recipe_, categories, heavy, extra_bt, states=None,
              rule_set=None, hitbox='Full', rotation='NESW'):
    colour = tex_colour(texture)
    bt = {'Material': 'Solid', 'DrawType': 'Model', 'Opacity': 'Transparent', 'CustomModel': model,
          'CustomModelTexture': [{'Texture': texture, 'Weight': 1}], 'HitboxType': hitbox}
    if rotation:
        bt['VariantRotation'] = rotation
    bt.update({'Group': 'Metal', 'Flags': {},
               'Gathering': {'Breaking': {'GatherType': 'Rocks', 'ItemId': bid}} if heavy else
               {'Soft': {'ItemId': bid}},
               'BlockParticleSetId': 'Metal', 'ParticleColor': colour, 'BlockSoundSetId': 'Metal',
               'PhysicalMaterialId': 'Metal', 'Interactions': {'Use': SFX_USE}})
    bt.update(extra_bt)
    bt['BlockEntity'] = {'Components': {IDS['COMPONENT']: {'Kind': kind_id}}}
    if rule_set:
        bt['ConnectedBlockRuleSet'] = rule_set
    if states:
        bt['State'] = {'Definitions': states}
    bt['TextureComputedColor'] = colour
    return {
        'TranslationProperties': {'Name': f'server.items.{bid}.name', 'Description': f'server.items.{bid}.description'},
        'ItemLevel': 10, 'MaxStack': 100 if not heavy else 64,
        'Icon': f'Icons/ItemsGenerated/{bid}.png', 'Categories': categories, 'PlayerAnimationsId': 'Block',
        'Interactions': {'Primary': 'Block_Primary', 'Secondary': 'Block_Secondary'},
        'Recipe': recipe_, 'BlockType': bt, 'Tags': {'Type': ['Metal'], 'Family': ['Hydrodynamics']},
        'IconProperties': {'Scale': 0.8, 'Rotation': [22.5, 45, 22.5], 'Translation': [0, -13.5]},
        'ItemSoundSetId': 'ISS_Items_Metal'}


SFX_USE = IDS['USE']


def device_item(kname, kind, spec, models, at):
    bid = kind['block']
    looks = kind['looks'] or ['default']
    base = looks[0]
    tex = at.path

    def look_fields(look):
        d = {'CustomModel': models[look].path, 'CustomModelTexture': [{'Texture': tex, 'Weight': 1}]}
        if (kname, look) in ANIMS:
            anim, speed, snd = ANIMS[(kname, look)]
            d.update({'CustomModelAnimation': anim, 'CustomModelAnimationSpeed': speed, 'Looping': True,
                      'AmbientSoundEventId': snd})
        if kname == 'BULB':
            d['Light'] = {'Color': LIGHTS[look], 'Radius': 0} if look in LIGHTS else None
            if look == 'Bright':
                d['AmbientSoundEventId'] = IDS['SFX_BUZZ']
        return d

    extra = {}
    if spec.get('sound'):
        extra['InteractionSoundEventId'] = spec['sound']
    states = None
    if kind['looks']:
        states = {look: look_fields(look) for look in looks}
        for k, v in look_fields(base).items():
            if v is not None and k not in ('CustomModel', 'CustomModelTexture'):
                extra[k] = v
    pattern = ','.join([bid] + [f'*{bid}_State_Definitions_{lk}' for lk in kind['looks']])
    rule_set = {'Type': 'CustomTemplate', 'TemplateShapeAssetId': spec['template'],
                'TemplateShapeBlockPatterns': {'Ports': pattern}}
    cats = ['Blocks.Metal', 'Blocks.Deco'] + (['Furniture.Lighting'] if kname == 'BULB' else [])
    return item_json(bid, kind['id'], None, models[base].path, tex, recipe(spec['recipe'], spec['out']), cats,
                     spec.get('heavy', False), extra, states, rule_set)


def chain_item(kname, kind, spec, shape_states, base_model, texture, state_models, hitbox='Full'):
    """Pipe, wire, cable, tank: connected blocks whose states are the template's shapes."""
    bid = kind['block']
    states = {}
    patterns = {}
    for shape, state in shape_states.items():
        if state is None:
            patterns[shape] = bid
            continue
        states[state] = {'CustomModel': state_models[state], 'CustomModelTexture': [{'Texture': texture, 'Weight': 1}]}
        patterns[shape] = f'*{bid}_State_Definitions_{state}'
    rule_set = {'Type': 'CustomTemplate', 'TemplateShapeAssetId': spec['template'],
                'TemplateShapeBlockPatterns': patterns}
    return item_json(bid, kind['id'], None, base_model, texture, recipe(spec['recipe'], spec['out']),
                     ['Blocks.Metal'], spec.get('heavy', False), {}, states, rule_set, hitbox=hitbox, rotation=None)


def port_template(faces):
    tags = {DIR_TAG[d]: [TAG[c]] for d, c in faces.items()}
    return {'ConnectsToOtherMaterials': True, 'Shapes': {'Ports': {'FaceTags': tags, 'PatternsToMatchAnyOf': []}}}


def chain_template(tag):
    t = json.load(open(PIPE_TEMPLATE, encoding='utf-8'))
    return json.loads(json.dumps(t).replace('"PipeConnection"', json.dumps(tag)))


def spin_anim(node):
    keys = []
    for i, a in enumerate((0, -90, -180, -270, -360)):
        q = quat('z', a)
        keys.append({'time': i * 15, 'delta': {'x': 0, 'y': 0, 'z': r5(q[2]), 'w': r5(q[3])},
                     'interpolationType': 'linear'})
    return {'formatVersion': 1, 'duration': 60, 'holdLastKeyframe': False,
            'nodeAnimations': {node: {'position': [], 'orientation': keys, 'shapeStretch': [], 'shapeVisible': [],
                                      'shapeUvOffset': []}}}


# ============================================================================ icons
def write_icon(bid, model_json, tex):
    img = render(model_json, tex, 64, ss=4)
    write_png(os.path.join(COMMON, 'Icons', 'ItemsGenerated', bid + '.png'), img)
    return img


def preview(path, model_json, tex, size=256):
    a = render(model_json, tex, size, ss=2)
    b = render(model_json, tex, size, ss=2, yaw=135)
    img = np.concatenate([a, b], 1)
    bg = np.full(img.shape, 205, np.uint8)
    al = img[..., 3:4] / 255.0
    comp = (img * al + bg * (1 - al)).astype(np.uint8)
    comp[..., 3] = 255
    write_png(path, comp)


# ============================================================================ brief
BRIEF_HEAD = """# Texture brief: Hydrodynamics

*Generated by `tools/gen_assets.py`; the region tables come from the models. Edit the generator's text, not this
file.*

## The project

Hydrodynamics is a mod for the game Hytale that adds water networks (pipes, valves, pumps, tanks, springs, drains,
gauges, a water turbine) and electric networks (bare wire, insulated cable, bulbs, batteries, switches, breakers, and
other parts) to the world. Every part is a block made of a few boxes (a "blocky model"); each model has one texture
sheet. The sheets in this folder are **placeholders**: flat material colours with a darker 1 px outline per face.
Your job is to paint the final textures.

## Hytale's art style

- Hand-painted, low-resolution pixel art: **32 pixels per block**, so one texture pixel is 1/32 of a block. A face
  that is 18 x 18 pixels in the sheet is 18 x 18 pixels on screen-space of the model; keep that density.
- Light comes **from the top**. Paint the shading into the texture: top edges a little lighter, bottom edges darker,
  painted ambient occlusion where parts meet (creases, edges next to a flange, the foot of a post).
- Subtle colour variation inside a material (a few hand-placed lighter and darker pixels, slight hue shifts), but
  **no photo noise** and **no smooth gradients across a whole face**.
- A limited palette per material (3 to 5 shades). Chunky, stylized, readable at a distance; details slightly
  oversized (rivets, bolts, rims).
- Medieval-fantasy with a tinkering streak: iron, brass, copper, wood, ceramic, dark rubber or tarred cloth.
- **The reference for the metal is the existing pipe texture** (already final, do not change it):
  `src/main/resources/Common/Resources/Pipes/2026_3D_Hytale_Items_Industrial_Pipes_01_v04.png` (160 x 96). Its
  blue-grey iron (about #414253 dark, #6f6f80 mid, #9292a0 light, #acacb7 highlight), dark pipe openings and the
  red of its valve wheel (#8b2e30) set the palette. Water parts here must look like they belong to those pipes:
  every "flange" region below is the same flange as in the pipe texture.

## Rules

- **Overwrite each texture file in place, same size, same layout.** Do not move, resize or add regions; the models
  point at the pixel rectangles listed below. Pixels outside the regions are unused (leave them transparent).
- A region may be used by several faces. Some faces are smaller than their region and show only its **top-left
  part** (the tables say which regions are cropped). Paint such regions so that any top-left part still looks
  right (for strips: so that any left part, or top part for vertical strips, looks right).
- Face directions (the UV templates are tinted by them): front = south (+Z, the side that faces the player when the
  block is placed), back = north, right = east (+X), left = west, top, bottom. On side faces the image's up is the
  world's up; on top faces the image's up is north. Prefer motifs that also work mirrored (exact left/right
  orientation of a face is not guaranteed).
- Fully transparent pixels are see-through in the game; use them only where a region says so. All other pixels must
  be fully opaque.
- Indicators that change with the block's state (needles, levers, handles) are separate boxes; do not paint them on
  the dial. Only the bulb glass, the resistor colour bands and the breaker and RCD flags change per look, through their own
  regions (see each texture's notes).
- For each texture there is a UV template in `docs/textures/templates/`: `<texture>_uv.png` (same size, every
  region outlined and tinted by face direction: blue front, dark blue back, green right, dark green left, yellow
  top, purple bottom) and `<texture>_uv.json` (every rectangle: model, node, face, x, y, w, h, rotation, material,
  region).

## Icons

The item icons in `src/main/resources/Common/Icons/ItemsGenerated/Hydro_*.png` (64 x 64) are placeholder renders of
the models in the placeholder colours. After painting, run `python -I -B tools/gen_assets.py --icons` to re-render
them with the painted textures (the pipe icon is rendered from its existing model and texture).

## Textures
"""


def brief_section(at, models):
    lines = [f'### {at.title}', '',
             f'- File: `src/main/resources/Common/{at.path}` ({at.width} x {at.height} px)',
             f'- UV template: `docs/textures/templates/{os.path.basename(at.path)[:-4]}_uv.png` and `.json`',
             f'- Models: ' + ', '.join(f'`{os.path.basename(m.path)}`' for m in models.values()),
             '']
    for n in at.notes:
        lines.append(n)
        lines.append('')
    lines.append('| region | x, y | w x h | material | paint |')
    lines.append('|---|---|---|---|---|')
    for k in at.order:
        r = at.regions[k]
        crop = any((u[3], u[4]) != (r.w, r.h) for u in r.uses)
        desc = r.desc + (' *(cropped by some faces)*' if crop else '')
        lines.append(f'| `{k}` | {r.x}, {r.y} | {r.w} x {r.h} | {MATERIALS[r.mat][1]} | {desc} |')
    lines.append('')
    return '\n'.join(lines)


# ============================================================================ main
def main(argv):
    placeholders = '--placeholders' in argv
    icons_only = '--icons' in argv
    prev_dir = argv[argv.index('--preview') + 1] if '--preview' in argv else None
    kinds = parse_kinds()
    by_name = {k: v for k, v in kinds.items()}
    families = []  # (kind name, atlas, models)
    for kname, spec in SPECS.items():
        at, models = spec['models']()
        families.append((kname, at, models))
    for kname, kind in (('WIRE', 'Wire'), ('CABLE', 'Cable')):
        at, models = chain_models(kind)
        families.append((kname, at, models))
    at, models = tank_models()
    families.append(('TANK', at, models))
    at, models = multimeter_models()
    families.append(('MULTIMETER', at, models))

    for _, at, models in families:
        for m in models.values():
            m.register()
        at.pack()

    textures = {}
    for _, at, models in families:
        tpath = os.path.join(COMMON, at.path)
        if icons_only:
            textures[at.name] = read_png(tpath)
            continue
        if placeholders or not os.path.exists(tpath):
            write_png(tpath, at.placeholder())
        else:
            cur = read_png(tpath)
            if cur.shape[:2] != (at.height, at.width):
                raise SystemExit(f'{tpath} is {cur.shape[1]}x{cur.shape[0]} but the layout needs {at.width}x'
                                 f'{at.height}: the layout changed; rerun with --placeholders (overwrites!)')
        textures[at.name] = read_png(tpath)
        base = os.path.basename(at.path)[:-4]
        write_png(os.path.join(DOCS, 'templates', base + '_uv.png'), at.uv_template())
        write_json(os.path.join(DOCS, 'templates', base + '_uv.json'), at.uv_json())
        for m in models.values():
            write_json(os.path.join(COMMON, m.path), m.to_json())

    pipe_tex = read_png(os.path.join(COMMON, PIPE_TEXTURE))
    shapes = pipe_shapes()

    # ---------------------------------------------------------------- icons
    def fam(name):
        return next(f for f in families if f[0] == name)

    for kname, at, models in families:
        if kname == 'MULTIMETER':
            bid = IDS['MULTIMETER']
            m = models['default']
        else:
            bid = by_name[kname]['block']
            m = {'WIRE': models.get('IFlat'), 'CABLE': models.get('IFlat'), 'TANK': models.get('SingleH0')}.get(
                kname) or list(models.values())[0]
        write_icon(bid, m.to_json(), textures[at.name])
        if prev_dir:
            for look, mm in models.items():
                preview(os.path.join(prev_dir, f'{mm.name}.png'), mm.to_json(), textures[at.name])
    pipe_model = json.load(open(os.path.join(COMMON, 'Resources', 'Pipes', 'pipe_Iflat.blockymodel'), encoding='utf-8'))
    write_icon(by_name['PIPE']['block'], pipe_model, read_png(os.path.join(COMMON, PIPE_TEXTURE)))
    if icons_only:
        return

    # ---------------------------------------------------------------- pipe (v1 models, renamed item)
    pipe_dir = os.path.join(COMMON, 'Resources', 'Pipes')
    xtup = json.load(open(os.path.join(pipe_dir, 'pipe_XTup.blockymodel'), encoding='utf-8'))
    write_json(os.path.join(pipe_dir, 'pipe_XTdown.blockymodel'), mirror_y_model(xtup))

    def pipe_model(state):
        return 'Resources/Pipes/pipe_' + ('fullyconnected' if state == 'Fullyconnected' else state) + '.blockymodel'

    pipe_states = {s: (None if s == 'Disconnected' else shape_state(s)) for s in shapes}
    pk = by_name['PIPE']
    pj = chain_item('PIPE', pk, CHAIN_SPECS['PIPE'], pipe_states, 'Resources/Pipes/pipe_disconnected.blockymodel',
                    PIPE_TEXTURE, {st: pipe_model(st) for st in pipe_states.values() if st})
    pj['IconProperties'] = {'Scale': 1.3, 'Rotation': [22.5, 45, 22.5], 'Translation': [0, -13.5]}
    write_json(os.path.join(SERVER, 'Item', 'Items', pk['block'] + '.json'), pj)

    # ---------------------------------------------------------------- wire, cable
    for kname, kind_name in (('WIRE', 'Wire'), ('CABLE', 'Cable')):
        _, at, models = fam(kname)
        k = by_name[kname]
        states = {s: (None if s == 'Disconnected' else shape_state(s)) for s in shapes}
        smodels = {shape_state(s): models[s].path for s in shapes if s != 'Disconnected'}
        j = chain_item(kname, k, CHAIN_SPECS[kname], states, models['Disconnected'].path, at.path, smodels,
                       hitbox=CHAIN_SPECS[kname]['hitbox'])
        write_json(os.path.join(SERVER, 'Item', 'Items', k['block'] + '.json'), j)
        tag = TAG['wire' if kname == 'WIRE' else 'cable']
        write_json(os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates', CHAIN_SPECS[kname]['template'] +
                                '.json'), chain_template(tag))

    # ---------------------------------------------------------------- tank
    _, at, models = fam('TANK')
    k = by_name['TANK']
    tstates = {name: (None if name == 'SingleH0' else name) for name, *_ in tank_shapes()}
    j = chain_item('TANK', k, CHAIN_SPECS['TANK'], tstates, models['SingleH0'].path, at.path,
                   {n: models[n].path for n in tstates if n != 'SingleH0'})
    write_json(os.path.join(SERVER, 'Item', 'Items', k['block'] + '.json'), j)
    write_json(os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates', 'Hydro_Tank_Template.json'),
               tank_template())

    # ---------------------------------------------------------------- devices
    for kname, at, models in families:
        if kname not in SPECS:
            continue
        k = by_name[kname]
        write_json(os.path.join(SERVER, 'Item', 'Items', k['block'] + '.json'),
                   device_item(kname, k, SPECS[kname], models, at))
    for tid, faces in PORT_TEMPLATES.items():
        write_json(os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates', tid + '.json'), port_template(faces))

    # ---------------------------------------------------------------- multimeter
    _, at, models = fam('MULTIMETER')
    mid = IDS['MULTIMETER']
    write_json(os.path.join(SERVER, 'Item', 'Items', mid + '.json'), {
        'TranslationProperties': {'Name': f'server.items.{mid}.name', 'Description': f'server.items.{mid}.description'},
        'Categories': ['Items.Tools'], 'ItemLevel': 10, 'Icon': f'Icons/ItemsGenerated/{mid}.png',
        'Model': models['default'].path, 'Texture': at.path, 'PlayerAnimationsId': 'Item', 'MaxStack': 1,
        'Tags': {'Type': ['Tool']}, 'ItemSoundSetId': 'ISS_Items_Metal',
        'Recipe': recipe([(R_COPPER, 1), (R_IRON, 1), (LEATHER, 1), (R_PLANKS, 1)], 1),
        'Interactions': {'Secondary': IDS['PROBE']},
        'IconProperties': {'Scale': 0.6, 'Rotation': [22.5, 45, 22.5], 'Translation': [0, -10]}})

    # ---------------------------------------------------------------- animations, hitboxes
    write_json(os.path.join(COMMON, 'Blocks', 'Hydrodynamics', 'Pump', 'Pump_Spin.blockyanim'), spin_anim('Flywheel'))
    write_json(os.path.join(COMMON, 'Blocks', 'Hydrodynamics', 'Generator', 'Generator_Spin.blockyanim'),
               spin_anim('Rotor'))
    for hid, lo, hi in (('Hydro_Wire', 0.3, 0.7), ('Hydro_Cable', 0.25, 0.75)):
        write_json(os.path.join(SERVER, 'Item', 'Block', 'Hitboxes', hid + '.json'),
                   {'Boxes': [{'Min': {'X': lo, 'Y': lo, 'Z': lo}, 'Max': {'X': hi, 'Y': hi, 'Z': hi}}]})

    # ---------------------------------------------------------------- language
    lang = ['# Hydrodynamics (generated by tools/gen_assets.py)']
    for kname, spec in list(CHAIN_SPECS.items()) + list(SPECS.items()):
        bid = by_name[kname]['block']
        lang.append(f'items.{bid}.name = {spec["name"]}')
        lang.append(f'items.{bid}.description = {spec["desc"]}')
    lang.append(f'items.{mid}.name = Multimeter')
    lang.append(f'items.{mid}.description = Use it on a block of a network (secondary use) to measure it.')
    lang.append('')
    lang.append('# v1 leftovers')
    for oid, oname in OLD_NAMES.items():
        lang.append(f'items.{oid}.name = {oname}')
    write_text(os.path.join(SERVER, 'Languages', 'en-US', 'server.lang'), '\n'.join(lang) + '\n')

    # ---------------------------------------------------------------- brief
    parts = [BRIEF_HEAD]
    for _, at, models in families:
        parts.append(brief_section(at, models))
    write_text(os.path.join(DOCS, 'BRIEF.md'), '\n'.join(parts))
    print('done:', len(families), 'textures,', sum(len(f[2]) for f in families), 'models')


if __name__ == '__main__':
    main(sys.argv[1:])
