"""What moves or appears on a block without changing it: needles, water columns, signal lamps and fittings. They are small
entities that Dials.java puts there; dials.json tells it where (DialFace.java explains the fields), Server/Models/HyTech has
their models.

A module calls instrument(), lamp(), column() or fitting() with the block's id while it draws the block. Places are model
units of the block. The models are drawn along +z: the direction a needle points in, for all others the way they look."""
import json
import math
import os

import numpy as np

from .base import quat, qmul, write_json
from .kit import COMMON, RES, SERVER, Model, Sheet
from .letters import centred, width, write
from .paint import RAMP_IDS, light, over, shell, smooth

FILE = os.path.join(RES, 'hytech', 'dials.json')
SIDES = {'W': 'WEST', 'E': 'EAST', 'N': 'NORTH', 'S': 'SOUTH', 'U': 'UP', 'D': 'DOWN'}
OUT = {'W': (-1, 0, 0), 'E': (1, 0, 0), 'N': (0, 0, -1), 'S': (0, 0, 1), 'U': (0, 1, 0), 'D': (0, -1, 0)}
FACE = {'W': 'left', 'E': 'right', 'N': 'back', 'S': 'front', 'U': 'top', 'D': 'bottom'}
DIALS = {}       # block id -> its parts, as in dials.json
MODELS = {}      # model id -> Model, drawn at 64 units per block like every entity


def _model(name, draw):
    """The entity model `name`; draw(model) once."""
    if name not in MODELS:
        s = Sheet('Dial_' + name, f'Items/HyTech/Dial/{name}_Texture.png')
        MODELS[name] = m = Model('Dial_' + name, s, f'Items/HyTech/Dial/{name}.blockymodel')
        draw(m)
    return key(name)


def key(name):
    """The model's name for the server, which wants every word to begin with a capital letter."""
    return 'HyTech_Dial_' + '_'.join(w[:1].upper() + w[1:] for w in name.split('_'))


def _add(block, **part):
    part = {k: v for k, v in part.items() if v is not None}
    parts = DIALS.setdefault(block, [])
    if part not in parts:                 # every look of a block draws the same ones
        parts.append(part)


def facing(side):
    """How something that looks to `side` is turned from the south: (rot for kit, the side in dials.json, its yaw). side: one of
    W E N S U, or an angle about the vertical in degrees from the south towards the east (45: between S and E)."""
    if side == 'U':
        return ('x', -90), 'UP', None
    a = {'S': 0, 'E': 90, 'N': 180, 'W': -90}.get(side, side)
    return ('y', a) if a else None, 'SOUTH', a or None


def _r(p):
    return [round(float(x), 3) for x in p]


def needle(block, at, side, length, key, top, sweep=(-120, 120), param=None, curve=None, ramp='char'):
    """A needle about `at`. key: what it shows (DialFace.value), top: the value at the end of the scale."""
    n, dark = 2 * length, ramp == 'char'

    def draw(m):
        paint = smooth(ramp, 0.12 if dark else 0.5)
        m.box('Tail', (-0.9, -0.5, -0.3 * n), (0.9, 0.5, 0.2 * n), paint, shade='standard')
        m.box('Needle', (-0.55, -0.45, 0.1 * n), (0.55, 0.45, n), paint, shade='standard')
    name = _model(f'Needle_{length:g}'.replace('.', 'p') + ('' if dark else '_' + ramp), draw)
    _, look, yaw = facing(side)
    _add(block, type='NEEDLE', model=name, at=_r(at), side=look, yaw=yaw, until=sweep[1], key=key, max=top, param=param, curve=curve, **{'from': sweep[0]})


LAMPS = {'green': 'lime', 'amber': 'fire', 'red': 'alarm', 'blue': 'spark', 'white': 'glow'}


def lamp(block, at, side, colour, size, key, lo=0.5, hi=None, shape=None):
    """What is lit of a signal lamp whose dark glass the block itself has; at: the middle of its front. shape: (width, height)
    of a bar instead of a round lens."""
    w, h = shape or (size, size)

    def draw(m):
        paint = light(LAMPS[colour], 0.82)
        if shape:
            m.box('Bar', (-w, -h, -0.6), (w, h, 0.5), paint, shade='fullbright', ao=False)
        else:
            a = 1.8 * w
            m.box('Lens', (-a, -a, -0.6), (a, a, 0.7), paint, shade='fullbright', ao=False)
    name = _model(f'Lamp_{colour}_{w:g}x{h:g}'.replace('.', 'p') + ('_Bar' if shape else ''), draw)
    _, look, yaw = facing(side)
    _add(block, type='LAMP', model=name, at=_r(at), side=look, yaw=yaw, key=key, lo=lo, hi=hi)


def column(block, low, high, yaw, half, key='fill', top=1, deep=1.6):
    """The top fifth of the water in a level glass, `low` to `high` = where its surface stands empty and full; the looks
    Fill0 to Fill4 draw full fifths below it. half: half the width of the water."""
    h = (high[1] - low[1]) / 5 + 0.6

    def draw(m):
        g = m.group('Turn', (0, 0, 0), ('y', yaw) if yaw else None)
        water = over(smooth('water', 0.62), lambda c: c.add(0.18, (0, 0, c.w, 1)))
        m.box('Water', (-2 * half, -2 * h, -deep), (2 * half, 0, deep), {'bottom': None, 'all': water}, parent=g, shade='standard', ao=False)
    name = _model(f'Water_{half:g}x{h:.1f}_{yaw:g}'.replace('.', 'p'), draw)
    _add(block, type='FLOAT', model=name, at=_r(low), to=_r(high), side='SOUTH', key=key, max=top)


def fitting(block, side, at, model, draw):
    """Stands on `side` while something of its kind (the first word of `model`: pipe, cable, wire) is connected there: draw(model) once, along +z, 64 units per block, from `at` on."""
    _add(block, type='FITTING', model=_model(model, draw), at=_r(at), side=SIDES[side], key=model.split('_')[0])


# ==================================================================== an instrument with its dial
def clean(c):
    """No wear: rings and hubs repeat, and so would the spots."""
    c.worn = None


def _round(paint, reach, r, n):
    """The painter of a dial without the corners that would look out behind its ring."""
    def f(c):
        paint(c)
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        d = np.hypot(xx - c.w / 2, yy - c.h / 2) * 2 * reach / c.w
        c.a[d > r - 0.2] = 0
    return f


def _marks(top):
    """Round numbers for about five marks up to `top`."""
    raw = top / 4
    p = 10 ** math.floor(math.log10(raw))
    step = next(s * p for s in (1, 2, 2.5, 5, 10) if s * p >= raw * 0.999)
    return [round(i * step, 6) for i in range(int(top / step + 1e-6) + 1)]


def instrument(m, block, at, side, r, key, top, label='', zone=None, sweep=(-120, 120), param=None, curve=1, marks=None, rim='char', deep=2.5,
               face='ceramic', shown=1.0, numbers=True):
    """A round instrument on a wall that looks to `side` (see facing): case, cream dial with its scale, needle. at: the middle of the back of
    its case; r: its radius; zone: (from, to) in parts of the scale, painted red; shown: what a value of 1 is on the scale (0.001: kilo)."""
    rot, _, _ = facing(side)
    g, name = m.group(f'Dial{r:g}', at, rot=rot), f'Dial{r:g}'
    n = 12 if r >= 9 else 8
    wide = max(1.2, 0.13 * r)                             # the ring of voxels around the dial; it stands in front of it and hides the edge
    q, high = r - wide, deep + max(0.8, 0.07 * r)
    for i in range(n):                                   # neighbours overlap at the corners, so every other one is a little lower
        a = 360 / n * i
        w, mid = r * math.tan(math.pi / n), r - wide / 2
        c = mid * math.sin(math.radians(a)), mid * math.cos(math.radians(a))
        m.box(name + 'Rim', (c[0] - w, c[1] - wide / 2, 0.03 * (i % 2)), (c[0] + w, c[1] + wide / 2, high - 0.05 * (i % 2)),
              {'back': None, 'ends': None, 'all': over(smooth(rim, 0.38), clean)}, rot=('z', -a), parent=g, key=f'{name}Rim{rim}{i % 2}', ao=False).double = True
    end = sweep[1] - sweep[0]
    marks = _marks(top * shown) if marks is None else marks
    reach = q / math.cos(math.pi / n) + 0.15             # the dial fills the ring's corners

    def paint(c):
        px = c.w / (2 * reach)
        c.fill(face, 0.82).glaze(0.04)
        cx, cy = c.w / 2, c.h / 2
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        d, ang = np.hypot(xx - cx, yy - cy), np.degrees(np.arctan2(xx - cx, cy - yy))
        R = q * px                                       # what one sees of it
        c.v[(d > R - 1.6) & (yy < cy)] -= 0.09           # the ring's shadow
        long, thick = max(2.6, 0.24 * R), 1.0 if r >= 5 else 0.55
        if zone:
            lo, hi = (sweep[0] + end * z for z in zone)
            z = (ang >= lo) & (ang <= hi) & (d > R - long * 0.8)
            c.r[z], c.v[z] = RAMP_IDS['valve'], 0.55
        few = [v for i, v in enumerate(marks) if len(marks) <= 6 or i % 2 == 0 or len(marks) == 10]
        for v in few:
            part = (v / (top * shown)) ** curve
            if part > 1.001:
                continue
            w = math.radians(sweep[0] + end * part)
            u, side_ = (xx - cx) * math.sin(w) - (yy - cy) * math.cos(w), (xx - cx) * math.cos(w) + (yy - cy) * math.sin(w)
            k = (np.abs(side_) <= thick) & (u > R - long) & (u < R + 1)
            c.r[k], c.v[k] = RAMP_IDS['char'], 0.16
        if numbers and r >= 9:                           # the first and the last, inside their marks
            for v in (few[0], few[-1]):
                text, w = f'{v:g}', math.radians(sweep[0] + end * (v / (top * shown)) ** curve)
                u = R - long - 2.5 - 0.5 * width(text)
                write(c, text, round(cx + u * math.sin(w) - width(text) / 2), round(cy - u * math.cos(w) - 4.5), 'char', 0.2)
        if label and r >= 4:
            centred(c, label, cy + R * (0.5 if r >= 9 else 0.34), 'char', 0.2)
        c.worn = None
    m.box(name + 'Face', (-reach, -reach, deep - 0.4), (reach, reach, deep + 0.1), {'front': _round(paint, reach, r, n), 'all': None}, dense=2, ao=False, parent=g,
          key=f'{name}{key}{top:g}{label}{param or ""}{zone or ""}{shown:g}')
    cap = 0.2 * r
    m.box(name + 'Hub', (-cap / 2, -cap / 2, deep), (cap / 2, cap / 2, high + 0.5), over(smooth(rim, 0.3), clean), parent=g, ao=False, key=f'{name}Hub{rim}') if cap >= 0.9 else None
    d = deep + 0.7
    at = (at[0], at[1] + d, at[2]) if side == 'U' else (at[0] + d * math.sin(math.radians(rot[1] if rot else 0)), at[1], at[2] + d * math.cos(math.radians(rot[1] if rot else 0)))
    needle(block, at, side, round((q - 1.0) * 2) / 2, key, top, sweep, param, curve if curve != 1 else None)


# ==================================================================== pictures and files
def _half(n, f=0.5):
    """An entity's node in block units."""
    for k in 'xyz':
        n['position'][k] *= f
        n['shape']['offset'][k] *= f
        n['shape']['stretch'][k] *= f
    for c in n.get('children', []):
        _half(c, f)


def shown(block, value=0.62, sides=''):
    """What to render with a block: (model JSON, texture) of its parts, with every value at `value` of its scale and fittings
    on `sides`."""
    out = []
    for p in DIALS.get(block, []):
        if p['type'] == 'FITTING' and not any(SIDES[s] == p['side'] for s in sides):
            continue
        if p['type'] == 'LAMP' and not (p['lo'] <= value < p.get('hi', 1e30)):
            continue
        m = next(m for n, m in MODELS.items() if key(n) == p['model'])
        if m.sheet.image is None:
            m.sheet.build()
        side = next(k for k, v in SIDES.items() if v == p['side'])
        d, at = np.array(OUT[side], float), np.array(p['at'], float)
        if p['type'] == 'NEEDLE':
            a = math.radians(p['from'] + (p['until'] - p['from']) * value)
            r, u = math.sin(a), math.cos(a)
            d = np.array((r, 0, -u) if side == 'U' else (r, u, 0.0))
        elif p['type'] == 'FLOAT':
            d, at = np.array((0, 0, 1.0)), at + (np.array(p['to']) - at) * value
        if p.get('yaw'):
            a = math.radians(p['yaw'])
            d = np.array((d[0] * math.cos(a) + d[2] * math.sin(a), d[1], d[2] * math.cos(a) - d[0] * math.sin(a)))
        j = json.loads(json.dumps(m.to_json()))
        root = j['nodes'][0]
        _half(root)
        q = qmul(quat('y', math.degrees(math.atan2(d[0], d[2])) if abs(d[1]) < 0.9999 else 0), quat('x', -math.degrees(math.asin(np.clip(d[1], -1, 1)))))
        root['orientation'] = dict(zip('xyzw', map(float, q)))
        root['position'] = dict(zip('xyz', map(float, at)))
        out.append((j, m.sheet.image))
    return out


def write_list():
    """dials.json for everything that is defined."""
    write_json(FILE, dict(sorted(DIALS.items())))


def write_files(blocks, everything):
    """dials.json for these blocks (everything: only these are left) and the models."""
    have = {}
    if not everything and os.path.exists(FILE):
        have = {k: v for k, v in json.load(open(FILE, encoding='utf-8')).items() if k not in blocks}
    have.update({k: DIALS[k] for k in (DIALS if everything else blocks) if k in DIALS})
    write_json(FILE, dict(sorted(have.items())))
    for name, m in MODELS.items():
        if m.sheet.image is None:
            m.sheet.build()
        m.sheet.save()
        write_json(os.path.join(SERVER, 'Models', 'HyTech', key(name) + '.json'), {
            'Model': m.path, 'Texture': m.sheet.path, 'MinScale': 1, 'MaxScale': 1,
            'HitBox': {'Max': {'X': 0.04, 'Y': 0.04, 'Z': 0.04}, 'Min': {'X': -0.04, 'Y': -0.04, 'Z': -0.04}}})
