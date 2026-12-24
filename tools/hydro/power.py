"""Power: everything that makes or stores electricity (solar panels, wind, water and steam machines, batteries)."""
import math

import numpy as np

from .emit import (BRONZE, CELL, CIRCUIT, COIL, COPPER, IDS, IRON, MAGNET, PARTS, PLANKS, ROCK, SAP, SILVER, Animation, device)
from .kit import Model, Sheet, bob, spin
from .paint import (RAMP_IDS, ceramic, glass, leather, light, log_end, masonry, metal, over, rod, stone, wood)


# ==================================================================== painters
def rivets(margin=2, every=None, ramp=None, size=2):
    return lambda c: c.rivets(margin, ramp, size, every)


def on(face, *details):
    """Details for one face only (a face name, or several in a tuple)."""
    faces = (face,) if isinstance(face, str) else face

    def f(c):
        if c.face in faces:
            for d in details:
                d(c)
    return f


def plate(ramp='iron', v=0.5, every=None):
    """A riveted cast plate with a raised rim."""
    def f(c):
        metal(ramp, v)(c)
        if min(c.w, c.h) >= 12:
            c.panel((3, 3, c.w - 6, c.h - 6), depth=0.1)
        if min(c.w, c.h) >= 7:
            c.rivets(1, None, 2 if min(c.w, c.h) >= 10 else 1, every)
    return f


def beam(ramp='wood', v=0.5, nails=True):
    """One squared timber: grain along its long side, sawn ends where the face is nearly square and small."""
    def f(c):
        if max(c.w, c.h) <= 1.35 * min(c.w, c.h) and max(c.w, c.h) <= 10:
            log_end(ramp)(c)
            return
        vert = c.h > c.w
        c.fill(ramp, v).blotch(0.06, 6).streaks(0.13, vert, 14).streaks(0.05, vert, 5)
        c.bevel(0.2, 0.2).wear(0.35, 0.12)
        if nails and min(c.w, c.h) >= 5:
            a = 3
            pts = [(c.w // 2 - 1, a), (c.w // 2 - 1, c.h - a - 2)] if vert else [(a, c.h // 2 - 1), (c.w - a - 2, c.h // 2 - 1)]
            for x, y in pts:
                c.rivet(x, y, 'iron', 2, 0.6)
    return f


def band(ramp='brass', v=0.55):
    """A strap around something, with studs along it."""
    def f(c):
        metal(ramp, v, 0.2, 0.03)(c)
        n = max(c.w, c.h)
        if min(c.w, c.h) >= 3 and n >= 8:
            k = max(1, round(n / 10))
            for i in range(k + 1):
                p = 2 + round((n - 6) * i / k)
                x, y = (p, c.h // 2 - 1) if c.w >= c.h else (c.w // 2 - 1, p)
                c.px(x, y, v=0.92).px(x + 1, y, v=0.75).px(x, y + 1, v=0.5).px(x + 1, y + 1, v=0.28)
    return f


def solar_cells(sections=1, across=4):
    """Our solar glass, after the jam's panels: deep blue cells, lavender lines, a grey frame with cross bars."""
    def f(c):
        metal('iron', 0.62, 0.2, 0.03, 0.4)(c)
        F, B = 3, 3
        ih = (c.h - 2 * F - B * (sections - 1)) / sections
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        for k in range(sections):
            y0, y1 = round(F + k * (ih + B)), round(F + k * (ih + B) + ih)
            x0, x1 = F, c.w - F
            c.fill('dark', 0.16, (x0, y0, x1 - x0, y1 - y0))
            c.fill('steel', 0.86, (x0, y1, x1 - x0, 1)).fill('steel', 0.8, (x1, y0, 1, y1 - y0 + 1))
            gx0, gy0, gx1, gy1 = x0 + 1, y0 + 1, x1 - 1, y1 - 1
            nx = across
            ny = max(1, round((gy1 - gy0) / ((gx1 - gx0) / nx)))
            for j in range(ny):
                for i in range(nx):
                    a, b = gx0 + round(i * (gx1 - gx0) / nx), gx0 + round((i + 1) * (gx1 - gx0) / nx)
                    d, e = gy0 + round(j * (gy1 - gy0) / ny), gy0 + round((j + 1) * (gy1 - gy0) / ny)
                    v = 0.27 + c.rng.uniform(-0.05, 0.05)
                    c.fill('cell', v, (a, d, b - a, e - d)).gradient(0.1, -0.09, (a, d, b - a, e - d))
                    if i:
                        c.fill('blue', 0.6, (a, d, 1, e - d))
                    if j:
                        c.fill('blue', 0.6, (a, d, b - a, 1))
                    c.add(-0.08, (a + 1, e - 1, b - a - 1, 1))
            for j in range(1, ny):  # silver diamonds where the lines cross
                for i in range(1, nx):
                    x, y = gx0 + round(i * (gx1 - gx0) / nx), gy0 + round(j * (gy1 - gy0) / ny)
                    c.px(x, y, 0.95, 'steel')
                    for p, q in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                        c.px(x + p, y + q, 0.52, 'spark')
        # the sky on the glass: one broad and one thin slanted reflection
        m = np.isin(c.r, [RAMP_IDS['cell'], RAMP_IDS['blue']])
        t = xx + yy * 0.75
        L = c.w + c.h * 0.75
        for at, wide, amp in ((0.30, 0.10, 0.17), (0.44, 0.03, 0.13), (0.80, 0.05, 0.09)):
            c.v += amp * (m & (t > at * L) & (t < (at + wide) * L))
        for x, y in ((0, 0), (c.w - 4, 0), (0, c.h - 4), (c.w - 4, c.h - 4)):  # brass corner clips
            c.fill('brass', 0.55, (x, y, 4, 4)).bevel(0.2, 0.2, box=(x, y, 4, 4))
            c.px(x + 1, y + 1, 0.95).px(x + 2, y + 2, 0.25)
    return f


def solar_back(c):
    metal('zinc', 0.36)(c)
    for x in range(4, c.w - 3, 6):
        c.seam(x=x, amp=0.14)
    c.panel((c.w // 2 - 4, c.h // 2 - 4, 8, 8), 'dark', 0.4, raised=True)


def solar_edge(c):
    metal('iron', 0.55, 0.2, 0.03, 0.4)(c)
    if c.h >= 4 and c.w >= 12:
        c.seam(y=c.h - 2, amp=0.12)
        for x in (0, c.w - 4):
            c.fill('brass', 0.5, (x, 0, 4, c.h)).bevel(0.18, 0.18, box=(x, 0, 4, c.h))


def slab(sections=1, across=4):
    return {'top': solar_cells(sections, across), 'bottom': solar_back, 'side': solar_edge}


def rubber_side(c):
    c.fill('rubber', 0.44).blotch(0.05, 4).gradient(0.12, -0.12)
    for i in range(0, c.w, 2):
        c.add(-0.1, (i, 0, 1, c.h))
    c.bevel(0.1, 0.1)


def socket_face(c):
    c.fill('rubber', 0.5).blotch(0.05, 4).bevel(0.22, 0.2)
    c.disc(6, 6, 5, 'brass', 0.56, rim=0.32)
    c.disc(6, 6, 3.9, 'dark', 0.06)
    for y in (3, 7):  # the two cores, one above the other
        c.fill('copper', 0.8, (5, y, 2, 2)).px(6, y + 1, 0.5).px(5, y, 0.97)


def fire(c):
    """Flames: tongues of different height, brightest at the bottom."""
    c.fill('fire', 0.12)
    base = c.h * 0.42
    x = np.arange(c.w)
    p = c.rng.uniform(0, 6.28, 3)
    tall = base + c.h * (0.20 * np.sin(x * 0.95 + p[0]) + 0.15 * np.sin(x * 1.9 + p[1]) + 0.08 * np.sin(x * 0.4 + p[2])) \
        + c.rng.uniform(0, c.h * 0.14, c.w)
    for i in range(c.w):
        edge = 1 - 0.55 * abs((i + 0.5) / c.w * 2 - 1) ** 2
        t = max(2.0, (tall[i] + c.h * 0.18) * edge)
        for y in range(c.h):
            k = (c.h - y) / t
            c.v[y, i] = 0.98 - 0.62 * k if k <= 1 else 0.16 - 0.1 * min(1, k - 1)
    for _ in range(max(1, c.w // 6)):
        c.px(c.rng.integers(1, max(2, c.w - 1)), c.rng.integers(0, max(1, c.h // 3)), 0.8)
    c.light()


def embers(c):
    c.fill('fire', 0.45).blotch(0.30, 3).blotch(0.12, 1.7)
    for _ in range(c.w * c.h // 14):
        x, y = c.rng.integers(0, c.w), c.rng.integers(0, c.h)
        c.px(x, y, 0.95).px(x + 1, y, 0.8)
    for _ in range(c.w * c.h // 12):
        c.px(c.rng.integers(0, c.w), c.rng.integers(0, c.h), 0.08)
    c.light()


def coal(c):
    c.fill('dark', 0.26).blotch(0.22, 3).blotch(0.1, 1.7)
    for _ in range(c.w * c.h // 20):
        c.px(c.rng.integers(0, c.w), c.rng.integers(0, c.h), 0.7)


def soot(c):
    c.fill('dark', 0.12).blotch(0.07, 4).gradient(-0.04, 0.05)


# ==================================================================== parts
def terminal(m, side, inner, y=16, z=0, x0=0, mark=True):
    """Wire terminal: a 6 x 6 brass block with a screw out to the cell face, in an enamel ring: west = minus, blue;
    east = plus, red. inner: where the body ends, x measured from the middle of the cell x0."""
    s = -1 if side == 'W' else 1
    name = 'Minus' if s < 0 else 'Plus'
    out = 'left' if s < 0 else 'right'

    def screw(c):
        metal('brass', 0.62, 0.2, 0.02)(c)
        c.fill('copper', 0.66, (1, 1, 4, 4)).bevel(0.22, 0.2, box=(1, 1, 4, 4))
        c.fill('dark', 0.2, (1, 3, 4, 1))

    def rng(a, b):
        a, b = x0 + s * a, x0 + s * b
        return min(a, b), max(a, b)
    a, b = rng(inner - 1, 16.1)
    k = f'{round(b - a, 1)}'
    m.box(name + 'Terminal', (a, y - 3, z - 3), (b, y + 3, z + 3), {'all': metal('brass', 0.58, 0.2, 0.02), out: screw}, key=name + 'T' + k)
    if mark:
        a, b = rng(inner - 0.5, min(inner + 1.6, 15.5))
        col = 'blue' if s < 0 else 'red'
        m.box(name + 'Ring', (a, y - 4.5, z - 4.5), (b, y + 4.5, z + 4.5), metal(col, 0.6, 0.18, 0.02), key=name + 'R')


def socket(m, side, inner, x=0, z=0, y=16, edge=16):
    """Cable socket: a 12 x 12 rubber collar from the body (inner) out to the cell face (edge), both measured outwards."""
    out = {'W': 'left', 'E': 'right', 'N': 'back', 'S': 'front'}[side]
    p = {'all': rubber_side, out: socket_face}
    s = -1 if side in 'WN' else 1
    a, b = sorted((s * (inner - 0.5), s * (edge + 0.1)))
    k = f'socket{side}{round(b - a, 1)}'
    if side in 'WE':
        return m.box('Socket' + side, (a, y - 6, z - 6), (b, y + 6, z + 6), p, key=k)
    return m.box('Socket' + side, (x - 6, y - 6, a), (x + 6, y + 6, b), p, key=k)


SPEEDS = {'Slow': 0.35, 'Normal': 1.0, 'Fast': 2.0}


def turning(anim, sound, k=1.0):
    """The looks of a machine that turns with the wind or the water."""
    return {'Off': {}, **{n: {'anim': anim, 'speed': round(v * k, 3), 'sound': IDS[sound]} for n, v in SPEEDS.items()}}


def merge(*anims):
    out = {}
    for a in anims:
        out.update(a['nodeAnimations'])
    return {**anims[0], 'nodeAnimations': out}


# ==================================================================== solar
def solar():
    sh = Sheet('Solar')
    oak, dark = beam('wood', 0.5), beam('darkwood', 0.5)

    # flat, on low wooden feet
    m = Model('Solar_Panel', sh)
    for i, (x, z) in enumerate(((-12, -12), (12, -12), (-12, 12), (12, 12))):
        m.box('Foot', (x - 3, 0, z - 3), (x + 3, 9, z + 3), beam('wood', 0.5, False), key=f'foot{i}')
    m.box('RailN', (-9, 4, -13.5), (9, 8, -10.5), beam('darkwood', 0.5, False), key='rail')
    m.box('RailS', (-9, 4, 10.5), (9, 8, 13.5), beam('darkwood', 0.5, False), key='rail')
    m.box('Slab', (-15.5, 9, -15.5), (15.5, 14, 15.5), slab(1, 4))
    for s in 'WE':
        terminal(m, s, 11.5)
    device(IDS['SOLAR_PANEL'], 'SolarPanel', 'Solar Panel',
           'Makes 6 volts of direct current from light on its glass. Chain panels west to east for more voltage.', m,
           [(CELL, 2), (IRON, 1), (PLANKS, 2)], boxes=[((-16, 0, -16), (16, 19, 16))])

    # tilted, between two wooden cheeks
    m = Model('Solar_Panel_Tilted', sh)
    for s in (-1, 1):
        a, b = sorted((s * 12, s * 15.5))
        m.box('Sole', (a - 0.5, 0, -14), (b + 0.5, 4, 14), dark, key='sole')
        m.box('Post', (a, 3, -3.5), (b, 21, 3.5), oak, key='post')
        m.box('Brace', (a + 0.4, 1.5, -10.5), (b - 0.4, 19.5, -6.5), beam('wood', 0.42, False), rot=('x', 28), key='brace')
        terminal(m, 'W' if s < 0 else 'E', 15, mark=False)
        c, d = sorted((s * 11.4, s * 13))
        m.box('Ring', (c, 11.5, -4.5), (d, 20.5, 4.5), metal('blue' if s < 0 else 'red', 0.6, 0.18, 0.02), key=f'tring{s}')
    m.box('Tie', (-12, 1, -12.5), (12, 4, -9.5), dark, key='tie')
    g = m.group('Tilt', (0, 17, 0), ('x', 35))
    m.box('Slab', (-11.5, -2.5, -17.5), (11.5, 2.5, 17.5), slab(1, 3), parent=g, key='tslab')
    device('Hydro_Solar_Panel_Tilted', 'SolarPanel', 'Tilted Solar Panel',
           'A solar panel on a wooden stand, facing you as you place it. Makes 6 volts of direct current from light.', m,
           [(CELL, 2), (IRON, 1), (PLANKS, 3)], boxes=[((-16, 0, -14), (16, 28, 14))])

    # roofs: angle and height of the jam's (and the game's) roof slopes; they overlap their neighbours up the roof
    # name, text, size, slab length, sections, pivot (front edge or middle), angle, slab z range
    for suf, name, size, L, sec, piv, ang, z0 in (
            ('', 'Solar Roof', (1, 1, 1), 49, 2, (0, 23, -1.25), 37.4, -22.1),
            ('_Shallow', 'Shallow Solar Roof', (1, 1, 2), 73, 3, (0, 10, 52), 20.3, -73),
            ('_Steep', 'Steep Solar Roof', (1, 2, 1), 73, 3, (0, 11, 19), 60.8, -73)):
        m = Model('Solar_Panel_Roof' + suf, sh)
        g = m.group('Tilt', piv, ('x', ang))
        m.box('Slab', (-15.9, 0, z0), (15.9, 5, z0 + L), slab(sec, 4), parent=g, key='roof' + suf)
        for s in (-1, 1):  # rafters under the glass
            a = min(s * 9, s * 13)
            m.box('Rafter', (a, -4, z0 + 4), (a + 4, 0, z0 + L - 6), beam('wood', 0.46, False), parent=g, key=f'raft{L}', ao=False)
        for k in range(size[2]):
            z = 32 * k
            def under(zz):  # height of the slab's underside above z
                return piv[1] - (zz - piv[2]) * math.tan(math.radians(ang))
            h = min(20.2, under(z + 3) - 1)
            if h > 14:
                m.box('Purlin', (-12.8, h - 7, z - 3.3), (12.8, h, z + 3.3), dark, key=f'purlin{k}')
            for s in 'WE':
                terminal(m, s, 13, z=z)
            steep = suf == '_Steep'
            top = under(z + 3) - 2.5 if steep else h - 6 if h > 14 else under(z + 3) - 1
            m.box('Stud', (-3.5, 0, z - 3.5), (3.5, top, z + 3.5), oak, key=f'stud{suf}{k}')
            if steep:
                for y in (3, 24):
                    m.box('Arm', (-2.5, y, z + 3), (2.5, y + 5, piv[2] - (y + 5 - piv[1]) / math.tan(math.radians(ang)) - 2), beam('wood', 0.46, False), key=f'arm{y}')
                for x in (-11, 11):
                    m.box('Leg', (x - 2, 0, z - 2), (x + 2, 13, z + 2), beam('wood', 0.46, False), key='sleg')
        hb = {'': [((-16, 0, -16), (16, 32, 0)), ((-16, 0, 0), (16, 20, 16))],
              '_Shallow': [((-16, 0, -16), (16, 32, 16)), ((-16, 0, 16), (16, 20, 48))],
              '_Steep': [((-16, 0, -16), (16, 64, 0)), ((-16, 0, 0), (16, 36, 16))]}[suf]
        device('Hydro_Solar_Panel_Roof' + suf, 'SolarPanel', name,
               'A solar panel shaped like a roof tile, to build into a roof. Makes %d volts of direct current from light.'
               % (6 if sec == 2 else 9), m,
               [(CELL, 2 if sec == 2 else 3), (IRON, 1), (PLANKS, 2)], size=size, boxes=hb,
               params=None if sec == 2 else {'volts': 9.0, 'rInternal': 0.5})

    # the array: two big panels on a timber trestle
    m = Model('Solar_Array', sh)
    ang = 30
    for x in (-8, 40):
        m.box('Pad', (x - 6, 0, -7), (x + 6, 5, 7), stone(), key='pad')
        m.box('Pad', (x - 6, 0, 25), (x + 6, 5, 39), stone(), key='pad')
        m.box('Back', (x - 4, 5, -4), (x + 4, 36, 4), oak, key='aback')
        m.box('Front', (x - 4, 5, 28), (x + 4, 19, 36), oak, key='afront')
        m.box('Side', (x - 2.5, 7, 4), (x + 2.5, 13, 28), dark, key='aside')
        m.box('Strut', (x - 2, 5, 13), (x + 2, 34, 18), dark, rot=('x', -38), key='astrut')
    m.box('BeamN', (-13, 12.5, -3.3), (45, 19.5, 3.3), over(beam('wood', 0.52), on(('front', 'back'), lambda c: [c.fill('iron', 0.5, (x, 0, 4, c.h)).bevel(0.18, 0.18, box=(x, 0, 4, c.h)) for x in (14, 40)])), key='abeam')
    m.box('BeamS', (-13, 12.4, 28.7), (45, 19.4, 35.3), beam('wood', 0.52), key='abeam')
    for z in (0, 32):
        terminal(m, 'W', 13, z=z)
        terminal(m, 'E', 13, z=z, x0=32)
    g = m.group('Tilt', (16, 34, 16), ('x', ang))
    m.box('PanelW', (-31.5, -2.5, -30), (-0.6, 2.5, 30), slab(2, 4), parent=g, key='apanel')
    m.box('PanelE', (0.6, -2.5, -30), (31.5, 2.5, 30), slab(2, 4), parent=g, key='apanel')
    for z in (-19, 15):
        m.box('Rail', (-29, -5.5, z), (29, -2.5, z + 5), metal('iron', 0.42), parent=g, key='arail')
    m.box('Lamp', (13, 17, 35), (19, 24, 37), over(metal('brass', 0.55), on('front', lambda c: c.glyph('sun', 0, 0, 'dark', 0.2) if c.w >= 7 else c.disc(3, 3.5, 2, 'yellow', 0.7))))
    device('Hydro_Solar_Array', 'SolarPanel', 'Solar Array',
           'Two large panels on a heavy trestle. Makes 24 volts of direct current from light, at more amps than a small panel.', m,
           [(CELL, 8), (IRON, 4), (COPPER, 2), (PLANKS, 6)], size=(2, 2, 2), heavy=True,
           params={'volts': 24.0, 'rInternal': 0.2},
           boxes=[((-16, 0, -16), (48, 52, 10)), ((-16, 0, 10), (48, 34, 44))])


# ==================================================================== wind
def sail(c):
    """A blade: cream cloth on wooden ribs, a timber leading edge."""
    c.fill('cloth', 0.66).blotch(0.05, 6).streaks(0.04, True, 9).gradient(0.05, -0.05)
    for y in range(6, c.h, 9):
        c.seam(y=y, amp=0.13)
    for y in range(6, c.h, 9):
        for x in range(6, c.w - 1, 3):
            c.px(x, y + 2, dv=-0.1)
    e = (c.w - 4, 0, 4, c.h) if c.face == 'back' else (0, 0, 4, c.h)
    c.fill('wood', 0.52, e).streaks(0.12, True, 12, e).bevel(0.18, 0.18, box=e)
    c.bevel(0.13, 0.16)


def sail_tip(c):
    c.fill('red', 0.56).blotch(0.07, 5).streaks(0.05, True, 8).gradient(0.05, -0.05)
    c.fill('cloth', 0.7, (0, c.h - 7, c.w, 3))
    e = (c.w - 4, 0, 4, c.h) if c.face == 'back' else (0, 0, 4, c.h)
    c.fill('wood', 0.52, e).streaks(0.12, True, 12, e).bevel(0.18, 0.18, box=e)
    c.bevel(0.16, 0.18)


def wind():
    sh = Sheet('Wind_Turbine')
    m = Model('Wind_Turbine', sh)
    m.box('Plinth', (-15, 0, -15), (15, 6, 15), {'side': masonry('stone', 0.5, 10, 6), 'all': stone()})
    m.box('Housing', (-11, 6, -11), (11, 25, 11), plate('iron', 0.5))
    m.box('Collar', (-12.5, 25, -12.5), (12.5, 29, 12.5), {'side': band('brass'), 'all': metal('brass')})
    for s in 'WENS':
        socket(m, s, 11)
    tower = wood('wood', 0.5, True, 5)
    m.box('TowerA', (-10, 29, -10), (10, 60, 10), tower)
    m.box('BandA', (-10.6, 57, -10.6), (10.6, 61, 10.6), band('iron', 0.5))
    m.box('TowerB', (-8, 61, -8), (8, 92, 8), tower)
    m.box('BandB', (-8.6, 89, -8.6), (8.6, 93, 8.6), band('iron', 0.5))
    m.box('TowerC', (-6.5, 93, -6.5), (6.5, 119, 6.5), tower)
    for x in (-1, 1):
        for z in (-1, 1):  # buttresses
            m.box('Buttress', (x * 11.2 - 2.5, 28, z * 11.2 - 2.5), (x * 11.2 + 2.5, 52, z * 11.2 + 2.5), beam('darkwood', 0.5, False),
                  rot=[('x', -5 * z), ('z', 5 * x)], key=f'buttress{x}{z}')
    m.box('Yaw', (-9, 118, -9), (9, 123, 9), {'side': band('brass'), 'all': metal('brass')})
    copper = over(metal('copper', 0.52), lambda c: c.stain('patina', 0.16, 4))
    m.box('Nacelle', (-10, 123, -15), (10, 143, 11), {
        'all': over(copper, rivets(2)), 'ends': over(copper, rivets(2), lambda c: c.vents((6, 6, 10, 9), 3)),
        'back': over(copper, rivets(2), lambda c: c.opening(rad=5)), 'bottom': metal('copper', 0.4)})
    m.box('Roof', (-7.5, 143, -13), (7.5, 147, 8), copper)
    m.box('Strap', (-10.6, 122.6, -4), (10.6, 143.6, 0), band('brass'))
    m.box('Fin', (-1.5, 147, -13), (1.5, 157, -2), over(metal('red', 0.55), lambda c: c.seam(y=3) if c.w > 5 else None))
    m.box('Neck', (-7, 126, 11), (7, 140, 14), metal('dark', 0.5))
    r = m.group('Rotor', (0, 133, 17.5))
    for i in range(2):
        m.box('Hub', (-7, -7, -3 - 0.2 * i), (7, 7, 3 + 0.3 * i), over(metal('brass', 0.56), on('front', rivets(1))), parent=r, rot=('z', 45 * i), key=f'hub{i}')
    m.box('Nose', (-4.5, -4.5, 3), (4.5, 4.5, 7), over(metal('red', 0.55), on('front', lambda c: c.disc(4.5, 4.5, 2, 'brass', 0.75, rim=0.2))), parent=r)
    for i in range(3):
        b = m.group(f'Blade{i}', (0, 0, 0), [('y', -14), ('z', 120 * i)], parent=r)
        m.box('Spar', (-2.5, 5, -1.8), (2.5, 21, 1.8), over(beam('darkwood', 0.52, False), lambda c: c.fill('brass', 0.58, (0, c.h - 8, c.w, 2))), parent=b, key='spar')
        m.box('Sail', (-4, 17, -1.2), (14, 48, 1.2), {'front': sail, 'back': sail, 'all': beam('wood', 0.5, False)}, parent=b, key='sail')
        m.box('Tip', (-4, 48, -1.2), (10, 66, 1.2), {'front': sail_tip, 'back': sail_tip, 'all': metal('red', 0.5)}, parent=b, key='tip')
    a = Animation('Blocks/Hydrodynamics/Wind_Turbine/Wind_Turbine_Spin.blockyanim', spin('Rotor', 'z', -1, 240))
    device(IDS['WIND_TURBINE'], 'WindTurbine', 'Wind Turbine',
           'Makes up to 60 volts of alternating current from wind. Build it high up and in the open; the blades need room.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(IRON, 6), (BRONZE, 2), (COIL, 3), (MAGNET, 2), (PARTS, 2), (PLANKS, 12)], size=(1, 5, 1), heavy=True, icon='Fast',
           looks=turning(a, 'SFX_WIND_TURBINE'),
           boxes=[((-16, 0, -16), (16, 29, 16)), ((-10, 29, -10), (10, 119, 10)), ((-11, 118, -15), (11, 148, 16))])

    sh = Sheet('Wind_Turbine_Small', 'Blocks/Hydrodynamics/Wind_Turbine/Wind_Turbine_Small_Texture.png')
    m = Model('Wind_Turbine_Small', sh)
    m.box('Sill', (-15, 0, -15), (15, 5, 15), {'side': beam('darkwood', 0.52), 'all': wood('darkwood', 0.5, False, 6)})
    m.box('Case', (-9.5, 5, -9.5), (9.5, 24, 9.5), plate('iron', 0.5))
    m.box('CaseTop', (-10.5, 23, -10.5), (10.5, 26, 10.5), {'side': band('brass'), 'all': metal('brass')})
    for s in 'WENS':
        socket(m, s, 9.5)
    for x in (-1, 1):
        for z in (-1, 1):  # four legs lean together
            m.box('Leg', (x * 8.5 - 2, 3, z * 8.5 - 2), (x * 8.5 + 2, 61, z * 8.5 + 2), beam('wood', 0.52, False), rot=[('x', -8.5 * z), ('z', 8.5 * x)], key=f'leg{x}{z}')
    m.box('Shelf', (-9, 40, -9), (9, 43, 9), {'side': band('iron', 0.5), 'all': wood('wood', 0.5, False, 6)})
    m.box('Shaft', (-2, 26, -2), (2, 60, 2), rod('steel', 0.5))
    m.box('Cap', (-6.5, 58, -6.5), (6.5, 62, 6.5), metal('brass'))
    m.box('Head', (-5.5, 62, -9), (5.5, 75, 8), over(metal('copper', 0.52), lambda c: c.stain('patina', 0.14, 4), rivets(1)))
    m.box('Boom', (-1.5, 67, -19), (1.5, 70, -9), metal('dark', 0.55))
    m.box('Vane', (-1, 61, -31), (1, 77, -17), {'side': over(metal('red', 0.56), lambda c: (c.fill('cloth', 0.72, (4, 0, 3, c.h)), c.bevel(0.16, 0.16)) if c.w > 5 else None), 'all': metal('red', 0.6)})
    r = m.group('Rotor', (0, 69, 11.5))
    m.box('Axle', (-2.5, -2.5, -4), (2.5, 2.5, 0), metal('dark', 0.5), parent=r)
    for i in range(2):
        m.box('Hub', (-4.5, -4.5, -1.5 - 0.2 * i), (4.5, 4.5, 2.5 + 0.3 * i), over(metal('brass', 0.62), on('front', lambda c: c.disc(4.5, 4.5, 3, 'red', 0.62, rim=0.25))), parent=r, rot=('z', 45 * i), key=f'hub{i}')

    def vane(c):
        metal('zinc', 0.6, 0.2, 0.05)(c)
        c.fill('red', 0.55, (0, 0, c.w, 4)).bevel(0.15, 0.15, box=(0, 0, c.w, 4))
        c.seam(x=c.w // 2, amp=0.12)
    for i in range(8):
        b = m.group(f'Blade{i}', (0, 0, 0), [('y', -24), ('z', 45 * i)], parent=r)
        m.box('Blade', (-4.5, 8, -0.75), (4.5, 26.5, 0.75), {'front': vane, 'back': vane, 'all': metal('zinc', 0.55)}, parent=b, key='blade')
        m.box('Arm', (-1, 3, -1.3), (1, 12, 1.3), metal('dark', 0.55), parent=b, key='arm')
    a = Animation('Blocks/Hydrodynamics/Wind_Turbine/Wind_Turbine_Small_Spin.blockyanim', spin('Rotor', 'z', -1, 120))
    device('Hydro_Wind_Turbine_Small', 'WindTurbine', 'Small Wind Turbine',
           'A farm windmill that makes up to 24 volts of alternating current from wind. Build it high up and in the open.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}, [(IRON, 3), (COPPER, 2), (COIL, 1), (MAGNET, 1), (PLANKS, 6)],
           size=(1, 3, 1), heavy=True, icon='Fast', looks=turning(a, 'SFX_WIND_TURBINE'),
           params={'volts': 24.0, 'rInternal': 0.5},
           boxes=[((-16, 0, -16), (16, 26, 16)), ((-9, 26, -9), (9, 62, 9)), ((-7, 62, -10), (7, 78, 14))])


# ==================================================================== water wheel
def water_wheel():
    sh = Sheet('Water_Wheel')
    m = Model('Water_Wheel', sh)
    w = m.group('Wheel', (32, 48, 0))

    def rim(c):
        wood('wood', 0.52, False, 7)(c)
        if c.w > 14 and c.h >= 6:
            c.fill('iron', 0.5, (0, 0, 3, c.h)).bevel(0.16, 0.16, box=(0, 0, 3, c.h))
            c.rivet(6, c.h // 2 - 1, 'iron').rivet(c.w - 5, c.h // 2 - 1, 'iron')

    def wet(ramp):
        def f(c):
            wood(ramp, 0.46, False, 6)(c)
            c.stain('green', 0.13, 5, v=0.3)
        return f
    for i in range(12):
        s = m.group(f'Segment{i}', (0, 0, 0), ('z', 30 * i), parent=w)
        d = 6 + 0.5 * (i % 2)
        m.box('Rim', (-10.4, 32, -d), (10.4, 39, d), rim, parent=s, key=f'rim{i % 2}')
        m.box('Paddle', (-1.5, 38, -7), (1.5, 46.6, 7), wet('darkwood'), parent=s, key='paddle')
        m.box('Bucket', (-6.5, 38.6, -6.8), (-1.2, 41.4, 6.8), wet('wood'), parent=s, key='bucket')
        if i % 2 == 0:
            m.box('Spoke', (-2.5, 7, -4), (2.5, 32.5, 4), beam('wood', 0.5), parent=s, key='spoke')
    for i in range(2):
        m.box('Hub', (-9, -9, -6.6 - 0.3 * i), (9, 9, 6.6 + 0.3 * i), over(plate('iron', 0.5), on(('front', 'back'), lambda c: c.disc(9, 9, 5, 'brass', 0.55, rim=0.25))), parent=w, rot=('z', 45 * i), key=f'hub{i}')

    gear = over(metal('brass', 0.52), rivets(2, 8), lambda c: c.panel((5, 5, c.w - 10, c.h - 10), 'copper', 0.5, depth=0.12) if c.w > 14 and c.h > 14 else None)
    for s in (-1, 1):
        def zz(a, b):
            return (a, b) if s > 0 else (-b, -a)
        side = 'S' if s > 0 else 'N'
        a, b = zz(8, 15)
        m.box('Sill', (-16, 0, a), (80, 6, b), beam('darkwood', 0.5), key='sill')
        a, b = zz(8, 13)
        for t in (-1, 1):  # A-frame
            a, b = zz(8.2 + 0.1 * t, 13 + 0.1 * t)
            m.box('Leg', (32 + t * 12.5 - 3.5, 1, a), (32 + t * 12.5 + 3.5, 51, b), beam('wood', 0.5), rot=('z', 28 * t), key=f'leg{side}{t}')
        a, b = zz(8.4, 12.6)
        m.box('Tie', (15, 17, a), (49, 22, b), beam('darkwood', 0.5), key='tie' + side)
        a, b = zz(7.6, 14)
        m.box('Gearbox', (21, 37, a), (43, 59, b), gear, key='gearbox' + side)
        m.box('GearboxCap', (24, 59, a + 1), (40, 62, b - 1), metal('copper', 0.52), key='gearcap')
        socket(m, side, 14, x=32, y=48)
        # the lower socket for a cable on the ground, with a copper conduit up to the gearbox
        a, b = zz(8.2, 14)
        m.box('Box', (-9, 6, a), (9, 25, b), plate('iron', 0.5), key='box' + side)
        socket(m, side, 14, x=0)
        a, b = zz(9.5, 12.5)
        m.box('Conduit', (-1.5, 25, a), (1.5, 48, b), rod('copper', 0.5), key='condv')
        m.box('Conduit', (-1.5, 48, a), (21.5, 51, b), rod('copper', 0.5, False), key='condh')
        a, b = zz(8.9, 13.1)
        m.box('Clamp', (-2.5, 46.5, a), (2.5, 52, b), metal('brass', 0.58), key='clamp')
    a = Animation('Blocks/Hydrodynamics/Water_Wheel/Water_Wheel_Spin.blockyanim', spin('Wheel', 'z', -1, 360))
    device(IDS['WATER_WHEEL'], 'WaterWheel', 'Water Wheel',
           'Makes up to 30 volts of alternating current from flowing water. Stand its lower third in a stream.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(PLANKS, 16), (IRON, 4), (COPPER, 2), (COIL, 2), (MAGNET, 2), (PARTS, 1)], size=(3, 3, 1), heavy=True, icon='Fast',
           looks=turning(a, 'SFX_WATER_WHEEL'))


# ==================================================================== heat
def thermal():
    sh = Sheet('Thermal_Generator')
    ms = {}
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = ms[look] = Model('Thermal_Generator' + ('_On' if hot else ''), sh)
        for x in (-1, 1):
            for z in (-1, 1):
                m.box('Foot', (x * 11 - 4, 0, z * 11 - 4), (x * 11 + 4, 6, z * 11 + 4), stone('slate', 0.62), key=f'foot{x}{z}')
        m.box('Heat', (-13, 0.5, -13), (13, 6, 13), embers if hot else coal, shade='fullbright' if hot else 'flat', key='heat' + look, ao=not hot)

        def hotplate(c, hot=hot):
            stone('slate', 0.6)(c)
            if hot and c.face not in ('top', 'bottom'):
                for x in range(c.w):
                    k = c.rng.random()
                    c.px(x, c.h - 1, 0.62 + 0.2 * k, 'fire')
                    if k > 0.45:
                        c.px(x, c.h - 2, 0.35 + 0.2 * k, 'fire')
        m.box('Plate', (-15.3, 6, -15.3), (15.3, 10, 15.3), hotplate, key='plate' + look)
        m.box('Core', (-10, 10, -8), (10, 26, 8), light('fire', 0.5) if hot else metal('dark', 0.35), shade='fullbright' if hot else 'flat', key='core' + look, ao=not hot)
        for i in range(6):
            x = -10.5 + 4.2 * i
            r = 'copper' if i % 2 == 0 else 'zinc'

            def fin(c, r=r, hot=hot):
                metal(r, 0.54, 0.2)(c)
                if c.w > 8:
                    c.rivets(2, None, 1)
                if hot:  # the heat climbs up the fins
                    for y in range(c.h - 5, c.h):
                        for q in range(c.w):
                            if c.rng.random() < (y - c.h + 6) * 0.2:
                                c.px(q, y, 0.3 + 0.09 * (y - c.h + 5), 'fire')
            m.box('Fin', (x - 1, 10, -12.5), (x + 1, 26, 12.5), fin, key=f'fin{i % 2}{look}')
        for s in 'WE':
            a, b = sorted(((-1 if s == 'W' else 1) * 11.6, (-1 if s == 'W' else 1) * 13.6))
            m.box('End' + s, (a, 10, -11), (b, 26, 11), plate('iron', 0.5), key='end' + s)
            terminal(m, s, 13.4)
        m.box('Lid', (-14.5, 26, -13.5), (14.5, 29, 13.5), {'side': band('brass'), 'all': over(metal('brass', 0.55), lambda c: c.panel((4, 4, c.w - 8, c.h - 8), depth=0.12))})
        m.box('Crown', (-8, 29, -8), (8, 31.5, 8), {'top': over(metal('copper', 0.55), lambda c: c.vents((3, 3, 10, 10), 3)), 'all': metal('copper', 0.5)})
        m.box('Badge', (-5, 14, 12), (5, 23, 14), over(ceramic(), on('front', lambda c: c.glyph('flame', 2, 1, 'red', 0.5))))
    device(IDS['THERMAL_GENERATOR'], 'ThermalGenerator', 'Thermal Generator',
           'Copper and zinc fins turn heat into up to 24 volts of direct current. Put it next to lava or fire.', ms,
           [(COPPER, 4), (IRON, 2), (SILVER, 1), (ROCK, 4), (CIRCUIT, 1)], heavy=True, looks={'On': {'light': '#a51'}})


# ==================================================================== the steam engine
def combustion():
    sh = Sheet('Combustion_Generator')
    ms = {}
    brick = masonry('brick', 0.5, 8, 5)
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = ms[look] = Model('Combustion_Generator' + ('_On' if hot else ''), sh)
        m.box('Deck', (-16, 0, -16), (80, 5, 48), {'top': masonry('stone', 0.5, 16, 12), 'side': stone(), 'bottom': stone('stone', 0.35)})
        # the dynamo: copper windings between iron end shields
        m.box('Coils', (-11, 6, -4), (11, 32, 37), {'front': None, 'back': None, 'bottom': None, 'all': lambda c: (c.windings(c.face in ('top', 'bottom'), 'copper', 3), c.blotch(0.05, 6), c.gradient(0.08, -0.12))})
        for i, (a, b) in enumerate(((-10, -4), (34, 41))):
            m.box('Shield', (-14, 5, a), (14, 35, b), over(plate('iron', 0.5), on(('front', 'back'), lambda c: c.vents((7, 5, 14, 6), 3))), key=f'shield{i}')
        m.box('Yoke', (-12.5, 5, 12), (12.5, 34, 19), {'side': band('brass'), 'all': band('brass')})
        m.box('Eye', (-3, 34, 13.5), (3, 38, 17.5), metal('brass', 0.6))
        socket(m, 'S', 41, x=0, edge=48)
        socket(m, 'N', 10, x=0)
        m.box('PortW', (-15, 7, -9), (-11, 25, 9), plate('iron', 0.46), key='portw')
        m.box('PortW', (-15, 7, 23), (-11, 25, 39), plate('iron', 0.46), key='portw2')
        socket(m, 'W', 15, z=0)
        socket(m, 'W', 15, z=32)
        # boiler
        copper = over(metal('copper', 0.54, 0.12), lambda c: c.stain('patina', 0.1, 4))
        m.box('Boiler', (13, 17, -11), (50, 37, 17), {'front': over(copper, lambda c: c.gradient(0.05, -0.1)), 'right': None, 'all': copper})
        m.box('BoilerRound', (13.3, 13, -7), (50, 41, 13), {'right': None, 'all': copper})
        for x in (17, 41):
            m.box('Hoop', (x, 16.4, -11.6), (x + 4, 37.6, 17.6), band('brass'), key='hoop')
            m.box('HoopRound', (x - 0.2, 12.4, -7.6), (x + 4.2, 41.6, 13.6), band('brass'), key='hoop2')
        m.box('Cradle', (23, 5, -11.5), (39, 15, 15), {'side': masonry('stone', 0.46, 9, 5), 'all': None})
        m.box('PortN', (23.3, 7, -13), (41, 25, -10), plate('iron', 0.46), key='portn')
        socket(m, 'N', 13, x=32)
        m.box('Dome', (25, 41, -3), (37, 48, 9), over(metal('brass', 0.56), rivets(1, None, None, 1)))
        m.box('DomeTop', (27.5, 48, -0.5), (34.5, 51, 6.5), metal('brass', 0.6))
        m.box('Whistle', (29.5, 51, 1.5), (32.5, 57, 4.5), metal('red', 0.56))
        # two pistons
        for i, x in enumerate((15.5, 40)):
            m.box('Cylinder', (x, 40, -1.5), (x + 9, 50, 7.5), {'side': over(metal('iron', 0.52), lambda c: c.seam(y=3), lambda c: c.seam(y=7)), 'all': plate('iron')}, key='cyl')
            p = m.group(f'Piston{i + 1}', (x + 4.5, 51 + 3 * i, 3))
            m.box('Rod', (-1.5, -8, -1.5), (1.5, 2, 1.5), metal('steel', 0.62), parent=p, key='rod')
            m.box('Head', (-3.5, 2, -3.5), (3.5, 6, 3.5), metal('brass', 0.6), parent=p, key='head')
        # flywheel
        m.box('Axle', (28.5, 24.5, 13), (33.5, 29.5, 29), rod('steel', 0.5))
        f = m.group('Flywheel', (31, 27, 31))
        for i in range(8):
            s = m.group(f'Rim{i}', (0, 0, 0), ('z', 45 * i), parent=f)
            d = 3.5 + 0.4 * (i % 2)
            m.box('RimPart', (-8.6, 15, -d), (8.6, 20.5, d), over(metal('red', 0.55), lambda c: c.seam(y=c.h - 2, amp=0.1), on(('front', 'back'), lambda c: c.rivet(c.w // 2 - 1, 1, 'brass'))), parent=s, key=f'frim{i % 2}')
            if i < 4:
                m.box('Spoke', (-1.5, -15.5, -1.5 - 0.1 * i), (1.5, 15.5, 1.5 + 0.1 * i), metal('dark', 0.6), parent=s, key='fspoke')
        m.box('FlyHub', (-4.5, -4.5, -4.4), (4.5, 4.5, 4.4), over(metal('brass', 0.58), on('front', lambda c: c.disc(4.5, 4.5, 2.4, 'dark', 0.5, rim=0.25))), parent=f)
        # firebox
        m.box('Firebox', (50, 5, -12), (77, 41, 33), {'side': brick, 'all': None})
        jamb = stone('stone', 0.54)
        m.box('JambL', (49, 5, 32), (55, 27, 40), jamb, key='jambL')
        m.box('JambR', (72, 5, 32), (78, 27, 40), jamb, key='jambR')
        m.box('Lintel', (47.5, 27, 32), (79.5, 35, 41), masonry('stone', 0.56, 11, 8), key='lintel')
        m.box('Hearth', (47.5, 5, 33), (79.5, 9, 46), stone('stone', 0.52), key='hearth')
        m.box('Fire', (55, 9, 31.5), (72, 27, 33.4), fire if hot else soot, shade='fullbright' if hot else 'flat', key='fire' + look, ao=not hot)
        m.box('Coals', (55.5, 9, 33.4), (71.5, 13, 39), embers if hot else coal, shade='fullbright' if hot else 'flat', key='coals' + look, ao=not hot)
        for i in range(3):
            m.box('Grate', (58.5 + 4.2 * i, 9, 39), (60.3 + 4.2 * i, 16, 40.6), metal('dark', 0.55), key='grate')
        m.box('Crown', (47.5, 41, -14), (79.5, 45, 35), {'side': band('iron', 0.5), 'all': over(metal('iron', 0.5), rivets(2, 9))})
        m.box('Hood', (51, 45, -10), (76, 49.5, 27), {'bottom': None, 'all': masonry('brick', 0.52, 8, 5)})
        for z in (0, 32):
            socket(m, 'E', 77 - 64, z=z - 0).pos[0] += 64
        socket(m, 'N', 12, x=64)
        m.box('Chimney', (56, 49.5, -5), (71, 57, 10), over(metal('dark', 0.55), rivets(1)))
        m.box('Cowl', (53.5, 57, -7.5), (73.5, 63, 12.5), {'top': over(metal('brass', 0.56), lambda c: c.panel((4, 4, 12, 12), 'dark', 0.06, depth=0.05)), 'side': band('brass'), 'all': metal('brass', 0.4)})
        m.box('Gauge', (57, 36.5, 33), (69, 48.5, 37.5), {'front': over(metal('brass', 0.5), lambda c, hot=hot: c.dial(6, 6, 5.9, 50 if hot else -110, ticks=5, zone=1)), 'all': metal('brass', 0.5)}, key='gauge' + look)
    a = Animation('Blocks/Hydrodynamics/Combustion_Generator/Combustion_Generator_Run.blockyanim',
                  merge(spin('Flywheel', 'z', -1, 60), bob('Piston1', 'y', 3, 60), bob('Piston2', 'y', -3, 60)))
    device(IDS['COMBUSTION_GENERATOR'], 'CombustionGenerator', 'Steam Generator',
           'Burns fuel to make 120 volts of alternating current. Use it with fuel in your hand to refill it.', ms,
           [(IRON, 10), (COPPER, 6), (BRONZE, 2), (COIL, 4), (MAGNET, 4), (PARTS, 3), (ROCK, 12)], size=(3, 2, 2), heavy=True,
           looks={'On': {'anim': a, 'speed': 1.0, 'sound': IDS['SFX_ENGINE'], 'light': '#c72'}},
           boxes=[((-16, 0, -16), (80, 5, 48)), ((-16, 5, -16), (14, 37, 48)), ((13, 5, -16), (50, 51, 36)), ((47.5, 5, -16), (80, 64, 46))])


# ==================================================================== hand crank
def crank():
    sh = Sheet('Hand_Crank')
    m = Model('Hand_Crank', sh)
    m.box('Base', (-15, 0, -12), (15, 4, 12), {'top': wood('wood', 0.52, False, 6), 'ends': log_end(), 'all': beam('wood', 0.5)})

    def tip(c):  # bare steel pole shoes on a red magnet
        metal('red', 0.55, 0.2)(c)
        if c.face not in ('top', 'bottom'):
            c.fill('steel', 0.62, (0, c.h - 5, c.w, 5)).bevel(0.18, 0.18, box=(0, c.h - 5, c.w, 5))
    m.box('LegW', (-13, 4, -10), (-6.5, 23, -1), tip, key='mleg')
    m.box('LegE', (6.5, 4, -10), (13, 23, -1), tip, key='mleg')
    m.box('Bow', (-13, 23, -10), (13, 30, -1), over(metal('red', 0.57, 0.2), on('front', lambda c: c.panel((c.w // 2 - 5, 1, 10, 5), 'brass', 0.6, raised=True))))
    m.box('Armature', (-6, 9, -9), (6, 23, -2.5), {'all': lambda c: (c.windings(False, 'copper', 3), c.gradient(0.1, -0.12))})
    m.box('ArmatureBand', (-6.4, 14.5, -9.4), (6.4, 17.5, -2.2), metal('dark', 0.5))
    m.box('Stand', (-4, 4, -2.4), (4, 21, 2.4), plate('iron', 0.5))
    for s in 'WE':
        terminal(m, s, 13)
    g = m.group('Crank', (0, 16, 4))
    for i in range(4):  # four bars make eight teeth behind a round wheel
        m.box('Teeth', (-9.5, -1.8, -1.5 - 0.1 * i), (9.5, 1.8, 0.4 + 0.1 * i), metal('brass', 0.42, 0.2), parent=g, rot=('z', 45 * i), key='teeth', ao=False)

    def wheel(c):
        metal('brass', 0.6, 0.03, 0.02, 0)(c)
        if c.face == 'front':
            c.disc(6.5, 6.5, 4.6, 'copper', 0.4).disc(6.5, 6.5, 3.4, 'brass', 0.6, rim=0.25)
    for i in range(2):
        m.box('GearWheel', (-6.5, -6.5, -1 - 0.2 * i), (6.5, 6.5, 1.3 - 0.15 * i), wheel, parent=g, rot=('z', 45 * i), key=f'gwheel{i}', ao=False)
    m.box('Arm', (-2, -3, 1.6), (2, 12, 4.2), over(metal('iron', 0.62), on('front', lambda c: c.rivet(1, c.h - 4, 'brass'))), parent=g)
    m.box('Handle', (-2.5, 7, 4.2), (2.5, 12, 11.6), {'all': over(beam('wood', 0.6, False), lambda c: c.fill('brass', 0.6, (0, 0, 1, c.h)) if c.w > 5 else None), 'front': log_end()}, parent=g)
    a = Animation('Blocks/Hydrodynamics/Hand_Crank/Hand_Crank_Turn.blockyanim', spin('Crank', 'z', -1, 60))
    device(IDS['HAND_CRANK'], 'HandCrank', 'Hand Crank',
           'Use it to wind it up. It makes 12 volts of direct current until it runs down.', {'Off': m, 'On': m},
           [(IRON, 2), (COIL, 1), (MAGNET, 1), (PLANKS, 2)], looks={'On': {'anim': a, 'speed': 1.0, 'sound': IDS['SFX_CRANK']}},
           boxes=[((-16, 0, -12), (16, 30, 16))])


# ==================================================================== storage
def pile(vertical, rep=(('copper', 0.6, 3), ('cloth', 0.62, 2), ('zinc', 0.6, 3))):
    """A voltaic pile: copper, brine-soaked cloth and zinc discs, over and over, along the axis."""
    def f(c):
        n = c.h if vertical else c.w
        i = 0
        while i < n:
            for r, v, t in rep:
                t = min(t, n - i)
                if t <= 0:
                    break
                b = (0, i, c.w, t) if vertical else (i, 0, t, c.h)
                c.fill(r, v, b)
                if r != 'cloth' and t > 1:
                    c.add(0.14, (0, i, c.w, 1) if vertical else (i, 0, 1, c.h))
                    c.add(-0.14, (0, i + t - 1, c.w, 1) if vertical else (i + t - 1, 0, 1, c.h))
                elif r == 'cloth':
                    c.add(-0.12, b)
                i += t
        c.blotch(0.06, 4).round_(0.14, vertical)
    return f


def batteries():
    sh = Sheet('Battery')
    m = Model('Battery', sh)
    m.box('Tray', (-15, 0, -11), (15, 4, 11), {'top': wood('darkwood', 0.5), 'ends': log_end('wood'), 'all': beam('wood', 0.5)})
    m.box('Pile', (-8, 5, -8.5), (8, 25, 8.5), {'all': pile(False), 'ends': metal('dark')})
    m.box('Rack', (-7.8, 3.5, -7), (7.8, 6, 7), metal('dark', 0.45))
    for s, r, col, g in ((-1, 'zinc', 'blue', 'minus'), (1, 'copper', 'red', 'plus')):
        a, b = sorted((s * 8, s * 14))
        n = 'Zinc' if s < 0 else 'Copper'
        m.box(n + 'End', (a, 4, -10), (b, 27, 10), metal(r, 0.56, 0.2))
        a, b = sorted((s * 7.5, s * 13.5))
        m.box(n + 'Cap', (a, 26.5, -5), (b, 31, 5), over(metal(col, 0.56, 0.2), on('top', lambda c, g=g: c.glyph(g, 0 if c.w < 6 else (c.w - 5) // 2, 2, 'white', 0.9))))
        terminal(m, 'W' if s < 0 else 'E', 14, mark=False)
    m.box('Strap', (-2.5, 3.6, -9.6), (2.5, 26.4, 9.6), leather())
    m.box('Buckle', (-3.5, 13, 9.4), (3.5, 19, 10.8), over(metal('brass', 0.6), on('front', lambda c: c.fill('leather', 0.35, (2, 2, 3, 2)))))

    def sign_box(m, x, y, z, g, col, key):
        """An enamel plate with a mark you can read from across the room."""
        m.box(key, (x - 4.5, y - 4.5, z), (x + 4.5, y + 4.5, z + 1.2), {
            'front': over(ceramic('ceramic', 0.74), lambda c: (c.fill(col, 0.52, (1, 3, 7, 3)), c.fill(col, 0.52, (3, 1, 3, 7)) if g == 'plus' else None)),
            'all': ceramic('ceramic', 0.6)}, key=key)
    sign_box(m, -10.9, 15, 10, 'minus', 'blue', 'SignMinus')
    sign_box(m, 10.9, 15, 10, 'plus', 'red', 'SignPlus')
    device(IDS['BATTERY'], 'Battery', 'Battery',
           'Stores electricity and gives 12 volts of direct current. Connect the red side to plus to charge it. Too much current makes it explode.',
           m, [(COPPER, 2), (IRON, 1), (SILVER, 1), (SAP, 2), (PLANKS, 2)], boxes=[((-16, 0, -11), (16, 31, 12))])

    m = Model('Battery_Large', sh)
    m.box('Sill', (-15, 0, -13), (47, 6, 13), {'top': wood('darkwood', 0.5), 'all': beam('wood', 0.5)}, key='lsill')
    m.box('Cellar', (-13, 6, -10), (45, 9, 10), metal('dark', 0.45))
    for i in range(4):
        x = -4.8 + 13.87 * i
        m.box('Pile', (x - 5.5, 9, -6.5), (x + 5.5, 48, 6.5), {'side': pile(True), 'all': metal('zinc')}, key='lpile')
        m.box('PileCap', (x - 4, 48, -4), (x + 4, 51, 4), metal('brass', 0.6), key='lcap')
    for s, col, g in ((-1, 'zinc', 'minus'), (1, 'copper', 'plus')):
        x = 16 + s * 27
        m.box('Post' + g, (x - 3.5, 5, -11.5), (x + 3.5, 56, 11.5), {'ends': over(metal(col, 0.54, 0.2), rivets(2, 12)), 'all': over(metal(col, 0.56, 0.2), rivets(2))}, key='lpost' + g)
        terminal(m, 'W' if s < 0 else 'E', 15, x0=0 if s < 0 else 32, mark=False)
        cap = 'blue' if s < 0 else 'red'
        m.box('Knob' + g, (x - 4.5, 56, -6), (x + 4.5, 62, 6), over(metal(cap, 0.56, 0.2), on('top', lambda c, g=g: c.glyph(g, 2, 3, 'white', 0.9))), key='lknob' + g)
    m.box('Bar', (-8, 51, -5), (40, 55, 5), beam('wood', 0.54), key='lbar')
    for y in (18, 36):
        for z, nm in ((6.6, 'F'), (-9.6, 'B')):
            m.box('Rail', (-8, y, z), (40, y + 4, z + 3), band('iron', 0.5), key='lrail')

    def big(m, x, y, z, g, col, key):
        m.box(key, (x - 6.5, y - 6.5, z), (x + 6.5, y + 6.5, z + 1.6), {
            'front': over(ceramic('ceramic', 0.74), lambda c: (c.fill(col, 0.52, (2, 5, 9, 3)), c.fill(col, 0.52, (5, 2, 3, 9)) if g == 'plus' else None)),
            'all': ceramic('ceramic', 0.6)}, key=key)
    big(m, -8.5, 32, 11.5, 'minus', 'blue', 'BigMinus')
    big(m, 40.5, 32, 11.5, 'plus', 'red', 'BigPlus')
    device('Hydro_Battery_Large', 'Battery', 'Large Battery',
           'Tall piles of copper, brine and zinc. Gives 24 volts of direct current and holds much more than a battery. Too much current makes it explode.',
           m, [(COPPER, 6), (IRON, 3), (SILVER, 2), (SAP, 6), (PLANKS, 6)], size=(2, 2, 1), heavy=True,
           params={'emptyVolts': 22.0, 'fullVolts': 26.0, 'capacity': 144000.0, 'maxCurrent': 120.0},
           boxes=[((-16, 0, -13), (48, 62, 13))])


def capacitor():
    sh = Sheet('Capacitor')
    m = Model('Capacitor', sh)
    m.box('Base', (-14, 0, -11), (14, 4, 11), {'top': wood('darkwood', 0.52, False, 6), 'ends': log_end('wood'), 'all': beam('wood', 0.5)})

    def foil(c):
        metal('zinc', 0.6, 0.1, 0.03)(c)
        c.round_(0.14, True).streaks(0.09, True, 5)
        c.wear(0.5, 0.2)

    def jar(c):
        c.fill('glass', 0.52).round_(0.16, True, 0.3).blotch(0.03, 5)
        c.fill('zinc', 0.42, (4, 4, c.w - 8, c.h - 4)).add(-0.05, (4, 4, 2, c.h))  # the inner foil, seen through the glass
        c.fill('glass', 0.92, (2, 0, 2, c.h)).fill('glass', 0.8, (c.w - 3, 1, 1, c.h - 2))
    m.box('Foil', (-8.5, 4, -8.5), (8.5, 15.5, 8.5), {'side': foil, 'all': metal('zinc')})
    m.box('FoilX', (-9.5, 4, -5.5), (9.5, 15.2, 5.5), {'side': foil, 'all': metal('zinc')})
    m.box('Glass', (-8, 15.5, -8), (8, 24, 8), {'side': jar, 'all': glass('glass', 0.6)})
    m.box('Belt', (-9.8, 7.5, -8.9), (9.8, 10.5, 8.9), band('brass', 0.56))
    m.box('Cork', (-6, 24, -6), (6, 26.5, 6), over(wood('wood', 0.62, False, 12), lambda c: c.blotch(0.12, 2)))
    m.box('Stem', (-1.5, 26, -1.5), (1.5, 28, 1.5), metal('brass', 0.6))
    ball = over(metal('brass', 0.62, 0.22, 0.02, 0), lambda c: c.px(1, 1, 0.99) if c.w > 3 and c.h > 3 else None)
    m.box('Ball', (-3, 27, -3), (3, 32, 3), ball)
    terminal(m, 'W', 9.5)
    terminal(m, 'E', 11, mark=False)
    m.box('Insulator', (9.8, 4, -3.5), (15, 13, 3.5), ceramic())
    m.box('Riser', (11, 19, -1.5), (14, 31, 1.5), metal('brass', 0.56))
    m.box('Arm', (2.5, 28, -1.4), (11.5, 31, 1.4), metal('brass', 0.58))
    m.box('Bead', (10, 20.5, -2.5), (15, 24.5, 2.5), metal('red', 0.58, 0.2))
    m.box('Tag', (-4.5, 4.5, 8.5), (4.5, 13.5, 10), over(ceramic('ceramic', 0.72), on('front', lambda c: c.glyph('bolt', 2, 1, 'blue', 0.45))))
    device(IDS['CAPACITOR'], 'Capacitor', 'Capacitor',
           'A foil-covered glass jar that stores a little charge and gives it back at once. More than 300 volts burns it out.', m,
           [(SILVER, 1), (COPPER, 1), (SAP, 1), (PLANKS, 1)], boxes=[((-16, 0, -11), (16, 32, 11))])


def define():
    solar()
    wind()
    water_wheel()
    thermal()
    combustion()
    crank()
    batteries()
    capacitor()
