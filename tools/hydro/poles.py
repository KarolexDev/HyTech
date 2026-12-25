"""Electricity poles: a small and a large one and a wall bracket. Style: STYLE.md.

world/LinePath.java hangs the lines where the block's parameters say (m, 32 model units each): lineHeight above the
floor, the conductors lineSpread apart along x, lineX and lineZ from the middle of the cell. L1, L2, L3, N follow from
west to east. `conductors` puts the insulators at the same places, so the two can't differ."""
import math

from .emit import IDS, IRON, ROCK, device
from .kit import Model, Sheet
from .paint import plate, smooth
from .parts import WIRE, cable_socket, cylinder

DIR = 'Blocks/Hydrodynamics/Pole/'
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
    """A ceramic insulator per conductor from the arm at height `foot` (above or below the line) to the line."""
    for k, x, y, z in conductors(params):
        s = 1 if y > foot else -1

        def yy(a, b):
            return sorted((foot + s * a, foot + s * b))
        n = abs(y - foot)
        a, b = yy(-0.4, 2)
        m.box('Collar', (x - 2.6, a, z - 2.6), (x + 2.6, b, z + 2.6), smooth(WIRE[k], 0.58), key='Collar' + k)
        a, b = yy(1.8, n)
        m.box('Core', (x - 1.4, a, z - 1.4), (x + 1.4, b, z + 1.4), smooth('white', 0.56), key=f'Core{n:.0f}')
        sheds = max(2, int((n - 3) // 3))
        for i in range(sheds):
            a, b = yy(3 + i * 3, 4.6 + i * 3)
            cylinder(m, 'Shed', 'y', (x, 0, z), 3.1, a, b, ramp='white', v=0.64, n=8)
        m.box('Clamp', (x - 1.8, y - 1, z - 1.8), (x + 1.8, y + 1, z + 1.8), smooth('steel', 0.55), key='Clamp')


def sign(m, lo, hi):
    """The yellow plate that warns of high voltage."""
    def bolt(c):
        smooth('safety', 0.57)(c)
        c.glyph('bolt', (c.w - 5) // 2, (c.h - 6) // 2, 'char', 0.2)
    m.box('Sign', lo, hi, {'front': bolt, 'all': smooth('safety', 0.5)})


def small():
    sh = Sheet('Pole_Small', DIR + 'Pole_Small_Texture.png')
    m = Model('Pole_Small', sh)
    p = line(1, 126, 20)
    m.box('Sole', (-12, 0, -12), (12, 3, 12), SOLE)
    m.box('Cabinet', (-9, 3, -9), (9, 25, 9), smooth('char', 0.42))
    for f in 'WENS':
        cable_socket(m, f, inner=8.5, colours=ONE)
    cylinder(m, 'Shaft', 'y', (0, 0, 0), 5.5, 24.8, 70, ramp='white', v=0.44, n=8)
    cylinder(m, 'ShaftTop', 'y', (0, 0, 0), 4.5, 69.7, 118, ramp='white', v=0.46, n=8)
    m.box('Arm', (-14, 111, -3), (14, 115.5, 3), smooth('char', 0.44))
    insulators(m, p, 115.5)
    sign(m, (-4, 48, 5), (4, 58, 6.4))
    device(IDS['POLE'], 'Pole', 'Small Pole', 'Holds a hanging line for one phase. Cables join at its foot. Use a line reel on one pole, then on the next.',
           m, [(IRON, 2), (ROCK, 1)], size=(1, 4, 1), heavy=True, params=p,
           boxes=[((-16, 0, -16), (16, 25, 16)), ((-6, 25, -6), (6, 111, 6)), ((-14, 111, -4), (14, 127.5, 4))])


def large():
    sh = Sheet('Pole_Large', DIR + 'Pole_Large_Texture.png')
    m = Model('Pole_Large', sh)
    H, B, T = 190, 12.5, 4.5  # height, half width at the foot and at the top
    p = line(3, 146, 22)

    def half(y):
        return B + (T - B) * y / H
    m.box('Sole', (-15.5, 0, -15.5), (15.5, 3, 15.5), SOLE)
    m.box('Cabinet', (-9, 3, -9), (9, 25, 9), smooth('char', 0.42))
    for f in 'WENS':
        cable_socket(m, f, inner=8.5, colours=THREE)
    tilt = math.degrees(math.atan((B - T) / H))
    steel = smooth('steel', 0.52)
    for sx in (-1, 1):
        for sz in (-1, 1):
            c = half(H / 2)
            m.box('Leg', (sx * c - 1.6, 1, sz * c - 1.6), (sx * c + 1.6, H, sz * c + 1.6), steel, rot=[('z', sx * tilt), ('x', -sz * tilt)], key='Leg')
    levels = [28, 54, 78, 100, 120, 138, 156]
    for i, (a, b) in enumerate(zip(levels, levels[1:] + [172])):
        h, mid = half(a), half((a + b) / 2)
        w, ang = math.hypot(2 * mid, b - a), math.degrees(math.atan2(2 * mid, b - a)) * (1 if i % 2 else -1)
        for s in (-1, 1):
            m.box('Rung', (-h, a - 1, s * h - 0.9), (h, a + 1, s * h + 0.9), steel, key=f'RungX{i}')
            m.box('Rung', (s * h - 0.9, a - 0.9, -h), (s * h + 0.9, a + 0.9, h), steel, key=f'RungZ{i}')
            m.box('Brace', (-0.9, (a + b - w) / 2, s * mid - 0.8), (0.9, (a + b + w) / 2, s * mid + 0.8), steel, rot=('z', s * ang), key=f'BraceX{i}')
            m.box('Brace', (s * mid - 0.8, (a + b - w) / 2, -0.9), (s * mid + 0.8, (a + b + w) / 2, 0.9), steel, rot=('x', s * ang), key=f'BraceZ{i}')
    m.box('Head', (-6, H - 2, -6), (6, H + 1.5, 6), smooth('char', 0.42))
    m.box('Arm', (-37, 162, -3.2), (37, 167, 3.2), smooth('char', 0.44))
    for s in (-1, 1):  # ties from the head to the ends of the arm
        x0, y0, x1, y1 = 5, H - 1, 35, 166
        w = math.hypot(x1 - x0, y1 - y0)
        m.box('Tie', (s * (x0 + x1) / 2 - w / 2, (y0 + y1) / 2 - 1, -1), (s * (x0 + x1) / 2 + w / 2, (y0 + y1) / 2 + 1, 1), steel,
              rot=('z', s * math.degrees(math.atan2(y1 - y0, x1 - x0))), key='Tie')
    insulators(m, p, 162)
    sign(m, (-5, 60, half(66) + 1), (5, 72, half(66) + 2.4))
    device('Hydro_Pole_Large', 'Pole', 'Large Pole', 'A lattice mast that holds a hanging three-phase line. Cables join at its foot. Use a three-phase line reel on one pole, then on the next.',
           m, [(IRON, 6), (ROCK, 2)], size=(1, 6, 1), heavy=True, params=p,
           boxes=[((-16, 0, -16), (16, 26, 16)), ((-12, 26, -12), (12, 100, 12)), ((-9, 100, -9), (9, 191.5, 9)), ((-16, 161, -4), (16, 168, 4))])


def wall():
    sh = Sheet('Pole_Wall', DIR + 'Pole_Wall_Texture.png')
    m = Model('Pole_Wall', sh)
    p = line(1, 30, 20, 5)
    m.box('Plate', (-10.5, 4, -15.6), (10.5, 27, -13), smooth('iron', 0.52))
    m.box('Cabinet', (-9, 8, -13.2), (9, 22, 8), smooth('char', 0.42))
    for f in 'WES':
        cable_socket(m, f, inner=7.5, colours=ONE)
    cable_socket(m, 'N', inner=12, colours=ONE)
    m.box('Arm', (-13.5, 19, 2), (13.5, 22.5, 8.2), smooth('iron', 0.55))
    insulators(m, p, 22.5)
    device('Hydro_Pole_Wall', 'Pole', 'Wall Bracket', 'Holds a hanging line for one phase on a wall, facing you as you place it. Cables join on its sides, front and back.',
           m, [(IRON, 1), (ROCK, 1)], heavy=True, params=p, boxes=[((-14, 2, -16), (14, 31, 9)), ((-16, 11, -5), (16, 21, 16))])


def define():
    small()
    large()
    wall()
