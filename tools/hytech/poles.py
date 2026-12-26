"""Electricity poles: a small and a large one and a wall bracket. Style: STYLE.md.

world/LinePath.java hangs the lines where the block's parameters say (m, 32 model units each): lineHeight above the
floor, the conductors lineSpread apart along x, lineX and lineZ from the middle of the cell. L1, L2, L3, N follow from
west to east. `conductors` puts the insulators at the same places, so the two can't differ."""
import math

import numpy as np

from .emit import IDS, IRON, ROCK, device
from .kit import Model, Sheet
from .paint import enamel, log_end, over, plate, smooth, wood
from .parts import WIRE, port, warning

DIR = 'Blocks/HyTech/Pole/'
ONE, THREE = ('L1', 'N'), ('L1', 'L2', 'L3', 'N')
SOLE = plate('char', 0.36, False)


def line(phases, height, spread, z=0.0):
    """Block parameters for a line at `height`, `spread`, `z` in model units."""
    p = {'phases': float(phases), 'lineHeight': height / 32, 'lineSpread': spread / 32}
    return {**p, 'lineZ': z / 32} if z else p


def conductors(params):
    """(name, x, y, z) of every conductor in model units, as LinePath.insulators computes them."""
    n = int(params['phases'])
    return [(k, (i - n / 2) * params['lineSpread'] * 32, params['lineHeight'] * 32, params.get('lineZ', 0) * 32)
            for i, k in enumerate(THREE if n == 3 else ONE)]


def insulators(m, params, foot):
    """An insulator per conductor from the arm at height `foot` (above or below the line) to the line: a collar in the colour of its phase,
    then broad porcelain sheds on a slim core, at the end the steel clamp that holds the line."""
    for k, x, y, z in conductors(params):
        s = 1 if y > foot else -1

        def part(name, a, b, r, paint, deep=None):
            lo, hi = sorted((foot + s * a, foot + s * b))
            m.box(name, (x - r, lo, z - (deep or r)), (x + r, hi, z + (deep or r)), paint, key=name)
        n = abs(y - foot)
        part('Collar' + k, -0.4, 2.2, 3.2, smooth(WIRE[k], 0.54))
        part(f'Core{n:.0f}', 2, n - 0.6, 1.6, smooth('ceramic', 0.54))
        sheds = max(1, round((n - 3) / 4))
        step = (n - 3.4) / sheds
        for i in range(sheds):
            part(f'Shed{i}', 3 + i * step, 3 + i * step + 2.2, 4 - (0.8 * i / sheds if s > 0 else 0), smooth('ceramic', 0.66))
        part('Clamp', n - 1.2, n + 1, 1.8, smooth('steel', 0.5), 2.6)


def timber(v=0.5, vertical=True, plank=40):
    """One squared beam: long grain, dark cracks, no gaps between planks."""
    return over(wood('wood', v, vertical, plank), lambda c: c.brush(0.04))


def beam(ends, v=0.5, vertical=False):
    """A beam whose sawn ends are the faces `ends`."""
    return {**{f: log_end() for f in ends}, 'all': timber(v, vertical)}


def small():
    """A squared wooden post in an iron shoe, a cross-arm on two braces with a porcelain insulator on each end; the cable climbs up its back."""
    bid = IDS['POLE']
    sh = Sheet('Pole_Small', DIR + 'Pole_Small_Texture.png')
    m = Model('Pole_Small', sh)
    p = line(1, 126, 24)
    m.box('Sole', (-10, 0, -10), (10, 4, 10), SOLE)
    m.box('Shoe', (-7, 3.8, -7), (7, 24, 7), plate('char', 0.44, True))
    m.box('Post', (-5, 23, -5), (5, 122, 5), beam(('top',), 0.5, True))
    m.box('Cap', (-5.8, 121.4, -5.8), (5.8, 124, 5.8), smooth('char', 0.44))
    m.box('Tube', (-2, 22, -7.6), (2, 113, -4.4), smooth('char', 0.36))              # the cable on its way up
    for i, y in enumerate((56, 92)):
        m.box('Band', (-5.8, y, -8.4), (5.8, y + 4, 5.8), smooth('char', 0.46), key=f'Band{i}')
    for f in 'WENS':
        port(bid, f, 'cable', 6.6, colours=ONE)
    m.box('Arm', (-18, 109, -3.4), (18, 116, 3.4), beam(('left', 'right'), 0.54), key='Arm')
    x0, y0, x1, y1 = 3, 94, 14, 110.6
    w = math.hypot(x1 - x0, y1 - y0)
    for s in (-1, 1):
        m.box('Brace', (s * (x0 + x1) / 2 - 1.9, (y0 + y1 - w) / 2, -2.2), (s * (x0 + x1) / 2 + 1.9, (y0 + y1 + w) / 2, 2.2), timber(0.44),
              rot=('z', -s * math.degrees(math.atan2(x1 - x0, y1 - y0))), key=f'Brace{s}')
    insulators(m, p, 116)
    warning(m, (0, 46, 5), 9)
    device(bid, 'Pole', 'Small Pole', 'Holds a hanging line for one phase. Cables join at its foot, on all four sides. Use a line reel on one pole, then on the next.',
           m, [(IRON, 2), (ROCK, 1)], size=(1, 4, 1), heavy=True, params=p,
           boxes=[((-7, 0, -7), (7, 118, 7))])


def lattice(half, y0, y1, fields):
    """The bracing of one side of a mast, painted on a clear plate: crossed angle irons between the heights in `fields` with a bar at each."""
    def f(c):
        c.fill('steel', 0.46).hole()
        c.worn = None
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        h, x = y1 - yy * (y1 - y0) / c.h, xx - c.w / 2
        for a, b in zip(fields, fields[1:]):
            t = (h - a) / (b - a)
            for s in (-1, 1):
                d = x - s * (half(a) + (-half(b) - half(a)) * t)     # from one leg to the other
                d = d * math.cos(math.atan2(half(a) + half(b), b - a))
                k = (np.abs(d) < 1.35) & (t > 0) & (t < 1)
                c.a[k], c.v[k] = 1, np.where(d[k] * s < -0.4, 0.4, 0.54) + (0.02 if s > 0 else -0.03)
        for a in fields:
            d = h - a
            k = np.abs(d) < 1.6
            c.a[k], c.v[k] = 1, np.where(d[k] > 0.4, 0.6, np.where(d[k] > -0.7, 0.5, 0.38))
        c.a[np.abs(x) > half(h) + 0.6] = 0
    return f


def large():
    """A lattice mast on four concrete feet: four stout legs, the bracing between them painted on clear plates, a broad arm with two
    ties, strings of porcelain below it; the cable climbs in the middle."""
    bid = 'HyTech_Pole_Large'
    sh = Sheet('Pole_Large', DIR + 'Pole_Large_Texture.png')
    m = Model('Pole_Large', sh)
    H, B, T = 188, 12, 4.6  # height, half width at the foot and at the top
    p = line(3, 146, 22)

    def half(y):
        return B + (T - B) * y / H
    tilt = math.degrees(math.atan((B - T) / H))
    c = half(H / 2)
    for sx in (-1, 1):
        for sz in (-1, 1):
            m.box('Footing', (sx * 12 - 4, 0, sz * 12 - 4), (sx * 12 + 4, 8, sz * 12 + 4), smooth('stone', 0.66), key='Footing')
            m.box('Leg', (sx * c - 2, 5, sz * c - 2), (sx * c + 2, H, sz * c + 2), smooth('steel', 0.5), rot=[('z', sx * tilt), ('x', -sz * tilt)], key='Leg')
    web = lattice(half, 24, H, [28, 56, 82, 106, 128, 148, 166, 182])
    for s, f in ((1, 'front'), (-1, 'back')):
        m.box('Web', (-B, 24, s * c - 0.3), (B, H, s * c + 0.3), {f: web, 'all': None}, rot=('x', -s * tilt), key='Web').double = True
    for s, f in ((1, 'right'), (-1, 'left')):
        m.box('Web', (s * c - 0.3, 24, -B), (s * c + 0.3, H, B), {f: web, 'all': None}, rot=('z', s * tilt), key='Web').double = True
    # the pillar in the middle where the cables join, and the tube up from it
    m.box('Pillar', (-6, 0, -6), (6, 24, 6), plate('char', 0.44, True))
    m.box('PillarTop', (-7.4, 23.4, -7.4), (7.4, 27, 7.4), smooth('char', 0.4))
    m.box('Tube', (-2.4, 26, -2.4), (2.4, 163, 2.4), smooth('char', 0.36))
    for f in 'WENS':
        port(bid, f, 'cable', 5.6, colours=THREE)
    m.box('Head', (-7, H - 3, -7), (7, H + 2, 7), smooth('char', 0.44))
    m.box('Arm', (-38, 162, -3.6), (38, 167, 3.6), smooth('steel', 0.48))
    for s in (-1, 1):
        x0, y0, x1, y1 = 4, H - 1, 36, 165
        w = math.hypot(x1 - x0, y1 - y0)
        m.box('Tie', (s * (x0 + x1) / 2 - w / 2, (y0 + y1) / 2 - 1.5, -1.5), (s * (x0 + x1) / 2 + w / 2, (y0 + y1) / 2 + 1.5, 1.5), smooth('steel', 0.48),
              rot=('z', -s * math.degrees(math.atan2(y0 - y1, x1 - x0))), key='Tie')
    insulators(m, p, 162)
    for side, s in (('front', 1), ('back', -1)):
        warning(m, (0, 69, s * (half(69) + 0.6)), 15, side)
    device(bid, 'Pole', 'Large Pole', 'A lattice mast that holds a hanging three-phase line. Cables join at the pillar in its foot, on all four sides. Use a three-phase line reel on one pole, then on the next.',
           m, [(IRON, 6), (ROCK, 2)], size=(1, 6, 1), heavy=True, params=p,
           boxes=[((-10, 0, -10), (10, 191, 10))])


def wall():
    """A wooden arm on an iron wall plate, the junction box under it, on it the two insulators."""
    bid = 'HyTech_Pole_Wall'
    sh = Sheet('Pole_Wall', DIR + 'Pole_Wall_Texture.png')
    m = Model('Pole_Wall', sh)
    p = line(1, 30, 20, 5)
    m.box('Plate', (-9.4, 3, -15.7), (9.4, 27, -12.6), plate('char', 0.44, False, True))
    m.box('Bracket', (-3, 17, -13), (3, 21, 3), smooth('char', 0.42))
    m.box('Box', (-6, 7, -12.8), (6, 20, 6), enamel('beige', 0.58))
    m.box('Arm', (-15, 19.6, 1.4), (15, 24, 8.6), beam(('left', 'right'), 0.54))
    for f in 'WES':
        port(bid, f, 'cable', 5.6, colours=ONE)
    port(bid, 'N', 'cable', 13, colours=ONE)
    insulators(m, p, 24)
    device(bid, 'Pole', 'Wall Bracket', 'Holds a hanging line for one phase on a wall, facing you as you place it. Cables join on its sides, front and back.',
           m, [(IRON, 1), (ROCK, 1)], heavy=True, params=p, boxes=[((-14, 3, -16), (14, 24, 9))])


def define():
    small()
    large()
    wall()
