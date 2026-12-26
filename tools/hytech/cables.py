"""Wires and cables: round rubber jackets, one model per connected shape.

Every jacket is an octagon (parts.cylinder's shape) made of four crossed slabs. A cable carries short dark collars at
its joints, and next to them one ring per phase in the conductor's colour (2- and 3-phase cables). Its end faces show
the pins of parts.cable_socket mirrored, so that each pin lies on the pin of the device it touches; a free end shows
them as short plugs. The jacket's colour is only decoration. (The pipes are in pipes.py; cablecheck.py tests all this.)"""
import math
import os

import numpy as np

from .base import qmat, quat, write_json, write_png
from .emit import CHARCOAL, COPPER, FIBRE, GOLD, IDS, IRON, OPEN, SAP, SHAPES, TAGS, chain
from .kit import COMMON, SERVER, Model, Sheet, _frame
from .paint import RAMP_IDS, plate, smooth
from .parts import AXIS, FACE, OPP, PINS, VEC, WIRE, cylinder

# resistance per block and conductor (ohm), and the current (A) per conductor that burns it. The medium turbine gives
# about 72 A per phase, the large one about 720 A.
TIERS = {'light': {'r': 0.01, 'maxCurrent': 40.0}, 'heavy': {'r': 0.003, 'maxCurrent': 150.0},
         'large': {'r': 0.0004, 'maxCurrent': 1000.0}}
PHASES = {1: ('L1', 'N'), 2: ('L1', 'L2', 'N'), 3: ('L1', 'L2', 'L3', 'N')}
VEC = {k: np.array(v, float) for k, v in VEC.items()}
C = np.array([0, 16.0, 0])  # the middle of the cell
TAN = math.tan(math.pi / 8)
JACKET = 'cyan'  # stands for the jacket's colour in the painted sheet; every written texture swaps it (Dye)


class JacketSheet(Sheet):
    """A sheet that is only written in other colours."""

    def __init__(self, name, path):
        super().__init__(name, path)
        self.dyes = []

    def dye(self, path, ramps):
        self.dyes.append(Dye(self, path, ramps))
        return self.dyes[-1]

    def save(self):
        for m in self.models:
            write_json(os.path.join(COMMON, m.path), m.to_json())
        for d in self.dyes:
            write_png(os.path.join(COMMON, d.path), d.image)


class Dye:
    """The sheet with colour ramps swapped: {old: new or (new, brightness added)}."""

    def __init__(self, sheet, path, ramps):
        self.path = path
        img = sheet.image.copy()
        for reg in sheet.regions.values():
            c = reg.canvas
            r, v = c.r.copy(), c.v.copy()
            for old, new in ramps.items():
                new, dv = new if isinstance(new, tuple) else (new, 0)
                c.r[r == RAMP_IDS[old]] = RAMP_IDS[new]
                c.v[r == RAMP_IDS[old]] += dv
            img[reg.y:reg.y + reg.h, reg.x:reg.x + reg.w] = np.clip(np.round(c.rgba(reg.ao)), 0, 255)
            c.r, c.v = r, v
        self.image = img


# ==================================================================== parts
def straight(shape):
    """The direction of the run through a shape, or None."""
    return next((d for d in 'WUN' if d in OPEN[shape] and OPP[d] in OPEN[shape]), None)


def along(d, a, b, h):
    """Box corners: from a to b along direction d (0 = middle of the cell), half as wide as h across."""
    p, q, side = C + VEC[d] * a, C + VEC[d] * b, (1 - np.abs(VEC[d])) * h
    return np.minimum(p, q) - side, np.maximum(p, q) + side


def skin(ramp, v, d, a, b, rings=(), ribs=0):
    """One facet of a tube that runs from a to b along d. rings: [(from, to, ramp)] along d; ribs: their pitch."""
    lo, hi = sorted((a, b) if sum(VEC[d]) > 0 else (-a, -b))

    def f(c):
        c.fill(ramp, v).brush(0.03)
        upright = AXIS[d] != 0                                       # the tube runs up-down on this face
        n = c.h if upright else c.w
        p = lo + (np.arange(n) + 0.5) * (hi - lo) / n
        if upright and c.face != 'top':                              # these faces count from the high end
            p = p[::-1]
        p = p * (1 if sum(VEC[d]) > 0 else -1)
        for i, x in enumerate(p):
            line = (0, i, c.w, 1) if upright else (i, 0, 1, c.h)
            if ribs:
                c.add((0.05, 0.0, -0.10)[int(math.floor(x)) % ribs], line)
            for s, e, colour in rings:
                if s <= x < e:
                    c.fill(colour, 0.62, line)
    return f


def tube(m, name, d, a, b, r, paint, cap=None, parent=None, key=None, at=C):
    """An octagonal tube from a to b along d; cap: the paint of its ends (None: hidden in something else)."""
    k, w = AXIS[d], r * TAN
    half = [(0, r, w), (w, 0, r), (w, r, 0)][k]
    long = [('top', 'bottom'), ('front', 'back'), ('top', 'bottom')][k]
    s = 1 if VEC[d][k] > 0 else -1
    p, q = sorted((at[k] + s * a, at[k] + s * b))
    for i in range(4):
        lo, hi = [x - h for x, h in zip(at, half)], [x + h for x, h in zip(at, half)]
        lo[k], hi[k] = p + 0.04 * i, q - 0.04 * i
        paints = {f: cap for f in (FACE[d], FACE[OPP[d]])}
        paints.update({f: paint for f in long})
        m.box(name, lo, hi, {**paints, 'all': None}, rot=('xyz'[k], 45 * i), parent=parent, key=f'{key or name}_{i}').double = True


def pins(face, phases):
    """The end face of a cable, 6 x 6: the socket of the device beyond, seen from the other side."""
    device = {v: FACE[OPP[k]] for k, v in FACE.items()}[face]
    o, u, v, _ = _frame((10, 10, 10), device)
    o2, u2, v2, n2 = _frame((6, 6, 6), face)

    def f(c):
        c.fill('char', 0.08)
        size = 1 if phases > 1 else 2
        for y in range(6):
            for x in range(6):
                p = o2 + u2 * (x + 0.5) / 6 + v2 * (y + 0.5) / 6     # this pixel, on the socket's face:
                sx, sy = (p - o) @ u / 10, (p - o) @ v / 10
                for (px, py), k in zip(PINS[phases + 1], PHASES[phases]):
                    if px <= sx < px + size and py <= sy < py + size:
                        c.fill(WIRE[k], 0.62, (x, y, 1, 1))
    return f


def elbow(m, d1, d2, s, r, paint, cap, key):
    """The slanted middle of a bend, from s along d1 to s along d2."""
    a, b = VEC[d1], VEC[d2]
    axis = 'xyz'[int(np.argmax(np.abs(np.cross(a, b))))]
    turn = next(g for g in (45, -45) if abs((qmat(quat(axis, g)) @ a) @ (a - b)) > 1.3)
    k = s * math.sqrt(2) / 2 + r * TAN
    g = m.group('Elbow', C + (a + b) * s / 2, (axis, turn))
    tube(m, 'Elbow', d1, -k, k, r, paint, cap, g, key, at=(0, 0, 0))


# ==================================================================== a line
class Line:
    """How a wire or cable is built.

    r: half its thickness; bend: where the straight arms of a bend begin; joint: half the box where three or more meet; collar: half the
    thickness of the collars at the cell's faces (0: none); phases: 0 for a wire; ribs: pitch of an armoured jacket;
    lid(face, free): the paint of the joint box."""

    def __init__(self, prefix, sheet, r, bend, joint, lid, collar=0, phases=0, ramp=JACKET, v=0.5, ribs=0, accent='char', bead=False):
        self.__dict__.update(prefix=prefix, sheet=sheet, r=r, bend=bend, joint=joint, lid=lid, collar=collar, phases=phases,
                             ramp=ramp, v=v, ribs=ribs, accent=accent, bead=bead)
        self.end = 15 if collar else 16         # whole numbers, so that the rings meet on every facet
        self.bend = bend + r * TAN

    def rings(self, d, both=False):
        """The phase colours beside the collars."""
        if self.phases < 2:
            return []
        out, start = [], 15 - 2 * self.phases
        for i, k in enumerate(PHASES[self.phases][:-1]):
            out.append((start + 2 * i, start + 2 * i + 1, WIRE[k]))
        return out + ([(-e, -s, k) for s, e, k in out] if both else [])

    def run(self, m, d, a, b, key, cap=None, both=False):
        tube(m, 'Run', d, a, b, self.r, skin(self.ramp, self.v, d, a, b, self.rings(d, both), self.ribs), cap, key=f'{key}_{d}')

    def close(self, m, d):
        """The end at the cell's face."""
        if self.collar:
            tube(m, 'Collar', d, 14.5, 15.94, self.collar, smooth(self.accent, 0.42), smooth('char', 0.34), key='Collar_' + d)
            m.box('Pins', *along(d, 15, 16, 3), {FACE[d]: pins(FACE[d], self.phases), FACE[OPP[d]]: None, 'all': smooth('char', 0.34)}, key='Pins_' + d)

    def cut(self, m, d, at):
        """A free end: bare conductors."""
        if not self.phases:
            if self.ramp == JACKET:
                tube(m, 'Core', d, at - 1, at + 3, 1.2, smooth('copper', 0.6), smooth('copper', 0.66), key='Core_' + d)
            return
        tube(m, 'Cut', d, at - 1, at + 1, self.collar, smooth(self.accent, 0.42), smooth('char', 0.3), key='Cut_' + d)
        o, u, v, _ = _frame((2, 2, 2), FACE[d])
        u, v = u / 2, v / 2
        spots = {2: [(1, 0), (-1, 0)], 3: [(1, -1), (-1, -1), (0, 1)], 4: [(1, -1), (-1, -1), (1, 1), (-1, 1)]}[self.phases + 1]
        for (x, y), k in zip(spots, PHASES[self.phases]):
            lo, hi = along(d, at, at + 3, 1)
            shift = (u * x + v * y) * 1.6
            m.box('Pin', lo + shift, hi + shift, smooth(WIRE[k], 0.62), key=f'Pin_{d}_{k}')

    def model(self, shape):
        m = Model(f'{self.prefix}_{shape}', self.sheet)
        dirs, core = '' if shape == 'Disconnected' else OPEN[shape], smooth(self.ramp, self.v)
        for d in dirs:
            self.close(m, d)
        if not dirs:
            self.run(m, 'E', -4, 4, 'Piece', core)
            for d in 'WE':
                self.cut(m, d, 4)
        elif len(dirs) == 1:
            self.run(m, dirs, -4, self.end, 'Stub', core)
            self.cut(m, OPP[dirs], 4)
        elif straight(shape):
            if len(dirs) == 2:
                d = OPP[dirs[0]] if sum(VEC[dirs[0]]) < 0 else dirs[0]
                self.run(m, d, -self.end, self.end, 'Through', both=True)
                if self.bead:
                    tube(m, 'Bead', d, -2, 2, self.r + 1.5, smooth('white', 0.62), smooth('white', 0.55), key='Bead_' + d)
        elif len(dirs) == 2:
            for d in dirs:
                self.run(m, d, round(self.bend - self.r * TAN), self.end, 'Bend', core)
            r = self.r + 0.12
            elbow(m, *dirs, self.bend, r, skin(self.ramp, self.v, dirs[0], -5, 5, ribs=self.ribs), core, 'Elbow_' + dirs)
        if len(dirs) > 2:
            j = self.joint
            for d in dirs:
                self.run(m, d, math.floor(j - 0.5), self.end, 'Arm')
            m.box('Joint', C - j, C + j, {f: self.lid(d not in dirs) for d, f in FACE.items()}, key='Joint_' + ''.join(sorted(dirs)))
        return m

    def shapes(self):
        return {s: self.model(s) for s in SHAPES}


def lid(ramp, v=0.5, box='char'):
    """A cable's joint box: charcoal, with a plain lid in the jacket's colour on every free side."""
    def paint(free):
        def f(c):
            plate(box, 0.42, False)(c)
            if free:
                b = (2, 2, c.w - 4, c.h - 4)
                c.fill(ramp, v, b).edge(0.07, 0.07, b)
        return f
    return paint


# ==================================================================== definitions
# name -> (texture ramp and brightness, dye ingredient)
COLOURS = {
    'Red': (('valve', 0.06), 'Plant_Flower_Common_Red'), 'Black': (('char', -0.1), CHARCOAL), 'Blue': ('blue', 'Plant_Flower_Common_Blue'),
    'Green': (('green', 0.03), 'Plant_Flower_Common_Lime'), 'Yellow': (('yellow', 0.05), 'Plant_Flower_Common_Yellow'),
    'White': (('white', 0.1), 'Plant_Flower_Common_White'), 'Orange': (('orange', 0.02), 'Plant_Flower_Common_Orange'),
    'Purple': ('purple', 'Plant_Flower_Common_Purple')}
WIRE_BOX, CABLE_BOX, LARGE_BOX = 5, 6, 7


def links(kind, neutral, coloured=(), phases=1):
    """tag, joins and family per block: colours join themselves, the neutral blocks and devices; neutral joins all.
    Cables with another number of phases have other tags and lists, so they never join (like BlockGraph)."""
    base = 'HyTechWire' if kind == 'wire' else 'HyTechCable' if phases == 1 else f'HyTechCable{phases}P'
    plain = base + ('Bare' if kind == 'wire' else 'Plain')
    tags = {i: base + i.rsplit('_', 1)[1] for i in coloured}
    out = {i: dict(tag=plain, joins=[TAGS[kind], plain, *tags.values()], family=[*neutral, *coloured]) for i in neutral}
    out.update({i: dict(tag=t, joins=[TAGS[kind], plain, t], family=[*neutral, i]) for i, t in tags.items()})
    return out


ENDS = {}  # block id -> (half its thickness, ramp and brightness, conductors): what sticks out of a block with the wire inside


def ends():
    """Entity models (64 units per block, along +z, from the block's face) for a wire that leaves a full block: a free end, and a
    ring where it goes on outside. Embedding.java puts them there."""
    for id, (r, ramp, wires) in ENDS.items():
        ramp, dv = ramp if isinstance(ramp, tuple) else (ramp, 0)
        short = id.removeprefix('HyTech_')
        for kind in ('End', 'Ring'):
            s = Sheet(f'{kind}_{short}', f'Items/HyTech/End/{kind}_{short}_Texture.png')
            m = Model(f'{kind}_{short}', s, f'Items/HyTech/End/{kind}_{short}.blockymodel')
            a = 2 * r + (2.4 if kind == 'End' else 3)
            m.box('Ring', (-a, -a, -1), (a, a, 2), {'back': None, 'all': smooth('char', 0.4)}, dense=0.5, ao=False)
            if kind == 'End':
                cylinder(m, 'Jacket', 'z', (0, 0, 0), 2 * r, -1, 13, paint=smooth(ramp, 0.5 + dv), cap=smooth(ramp, 0.42 + dv))
                n = len(wires)
                for i, k in enumerate(wires):
                    x = 0 if n == 1 else r * (1 if i % 2 else -1)
                    y = 0 if n < 3 else r * (1 if i < 2 else -1)
                    b = 1.6 if n == 1 else 1.3
                    m.box('Pin', (x - b, y - b, 12), (x + b, y + b, 19), smooth(*((WIRE[k], 0.6) if n > 1 else (k, 0.62))), key='Pin' + k, ao=False)
            s.build().save()
            write_json(os.path.join(SERVER, 'Models', 'HyTech', f'HyTech_{kind}_{short}.json'), {
                'Model': m.path, 'Texture': s.path, 'MinScale': 1, 'MaxScale': 1,
                'HitBox': {'Max': {'X': 0.04, 'Y': 0.04, 'Z': 0.04}, 'Min': {'X': -0.04, 'Y': -0.04, 'Z': -0.04}}})


def finish(dry=False):
    if not dry:
        ends()
    return []


def wires():
    bare = [IDS['WIRE'], 'HyTech_Wire_Iron', 'HyTech_Wire_Gold']
    link = links('wire', bare, ['HyTech_Wire_' + k for k in COLOURS])
    folder = 'Blocks/HyTech/Wire/'
    sheet = JacketSheet('WireBare', folder + 'Wire_Bare.png')
    shapes = Line('Wire_Bare', sheet, 1.6, 3, 3, lambda free: smooth('white', 0.6), ramp='copper', v=0.62, bead=True).shapes()
    sheet.build()
    for id, name, ramp, cost, params, desc in (
            (bare[0], 'Bare Copper Wire', 'copper', COPPER, None, 'Bare wire. Touching it while it is live hurts. Joins every wire.'),
            (bare[1], 'Bare Iron Wire', 'steel', IRON, {'r': 0.06, 'maxCurrent': 25.0},
             'Cheap bare wire with a high resistance. Touching it while it is live hurts.'),
            (bare[2], 'Bare Gold Wire', 'gold', GOLD, {'r': 0.004, 'maxCurrent': 80.0},
             'Fine bare wire with a low resistance. Touching it while it is live hurts.')):
        tex = sheet.dye(folder + f'Wire_Bare_{name.split()[1]}.png', {'copper': ramp})
        chain(id, 'Wire', name, desc, shapes, tex, [(cost, 1)], out=8, params=params, box=WIRE_BOX, **link[id])
        ENDS[id] = 1.6, (ramp, 0.1), (ramp,)
    sheet = JacketSheet('WireInsulated', folder + 'Wire_Insulated.png')
    shapes = Line('Wire_Insulated', sheet, 2, 3, 3, lambda free: smooth(JACKET, 0.44)).shapes()
    sheet.build()
    for k, (ramp, dye) in COLOURS.items():
        chain('HyTech_Wire_' + k, 'Wire', k + ' Wire', 'Insulated wire, safe to touch. Joins devices, bare wires and its own colour.',
              shapes, sheet.dye(folder + f'Wire_{k}.png', {JACKET: ramp}), [(bare[0], 8), (SAP, 1), (dye, 1)], out=8,
              params={'insulated': 1.0}, box=WIRE_BOX, **link['HyTech_Wire_' + k])
        ENDS['HyTech_Wire_' + k] = 2, ramp, ('copper',)


def cables():
    folder = 'Blocks/HyTech/Cable/'
    black = COLOURS['Black'][0]
    ids = {1: [IDS['CABLE'], 'HyTech_Cable_Heavy'], 2: [IDS['CABLE_2P'], 'HyTech_Cable_2P_Heavy'],
           3: [IDS['CABLE_3P'], 'HyTech_Cable_3P_Heavy', 'HyTech_Cable_3P_Large']}
    names = [k for k in COLOURS if k != 'Black']
    link = {}
    for n in ids:
        link.update(links('cable', ids[n], ['HyTech_Cable_' + k for k in names] if n == 1 else (), n))

    def sheet(name):
        return JacketSheet('Cable' + name, folder + f'Cable_{name}.png')
    # ---------------------------------------------------------------- light
    s = sheet('1P')
    shapes = Line('Cable_1P', s, 3.5, 5, 5.5, lid(JACKET), collar=4.4, phases=1).shapes()
    s.build()
    chain(ids[1][0], 'Cable', 'Cable', 'One phase (red) and neutral (blue), or plus and minus, in one jacket. Safe to touch. Joins cables of every colour, and devices with more phases: a wrench picks the phase.',
          shapes, s.dye(folder + 'Cable_Black.png', {JACKET: black}), [(COPPER, 1), (SAP, 1), (FIBRE, 1)], out=4, box=CABLE_BOX, **link[ids[1][0]])
    ENDS[ids[1][0]] = 3.5, black, PHASES[1]
    for k in names:
        ramp, dye = COLOURS[k]
        chain('HyTech_Cable_' + k, 'Cable', k + ' Cable', 'A cable in a coloured jacket, safe to touch. The colour is only a mark. Joins devices, plain cables and its own colour.',
              shapes, s.dye(folder + f'Cable_{k}.png', {JACKET: ramp}), [(ids[1][0], 8), (dye, 1)], out=8, box=CABLE_BOX, **link['HyTech_Cable_' + k])
        ENDS['HyTech_Cable_' + k] = 3.5, ramp, PHASES[1]
    for n, r, what in ((2, 4, 'Two phases (red, yellow) and neutral'), (3, 4.4, 'Three phases (red, yellow, green) and neutral')):
        s = sheet(f'{n}P')
        shapes = Line(f'Cable_{n}P', s, r, 5, 6, lid(JACKET), collar=r + 0.7, phases=n).shapes()
        s.build()
        chain(ids[n][0], 'Cable', f'{n}-Phase Cable', what + f' in one jacket. Safe to touch. Joins only {n}-phase cables.', shapes,
              s.dye(folder + f'Cable_{n}P_Black.png', {JACKET: black}), [(COPPER, n), (SAP, 1), (FIBRE, 1)], out=4,
              params={**TIERS['light'], 'phases': float(n)}, box=CABLE_BOX, **link[ids[n][0]])
        ENDS[ids[n][0]] = r, black, PHASES[n]
    # ---------------------------------------------------------------- heavy: a ribbed steel hose around it
    for n, r, tier, id in ((1, 4, 'heavy', ids[1][1]), (2, 4.4, 'heavy', ids[2][1]), (3, 4.8, 'heavy', ids[3][1]), (3, 6.2, 'large', ids[3][2])):
        big = tier == 'large'
        name = id.removeprefix('HyTech_')
        s = sheet(name.removeprefix('Cable_'))
        shapes = Line(name, s, r, 5, 7 if big else 6.5, lid(JACKET), collar=r + 0.7, phases=n, ribs=3, accent='steel' if big else 'char').shapes()
        s.build()
        params = {**TIERS[tier], **({'phases': float(n)} if n > 1 else {})}
        title = ('' if n == 1 else f'{n}-Phase ') + ('Power Cable' if big else 'Heavy Cable')
        desc = (f'Armoured cable for {params["maxCurrent"]:.0f} A per conductor. ' + ('Made for the large turbine. ' if big else '')
                + ('Joins cables of every colour.' if n == 1 else f'Joins only {n}-phase cables.'))
        cost = [(ids[3][1], 4), (COPPER, 6), (IRON, 2)] if big else [(ids[n][0], 4), (COPPER, n + 1), (IRON, 1)]
        chain(id, 'Cable', title, desc, shapes, s.dye(folder + f'{name}.png', {JACKET: ('char', 0.03) if big else ('iron', -0.02)}), cost, out=4,
              params=params, box=LARGE_BOX if big else CABLE_BOX, **link[id])
        ENDS[id] = r, ('char', 0.03) if big else ('iron', -0.02), PHASES[n]


def define():
    wires()
    cables()
