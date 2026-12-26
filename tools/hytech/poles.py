"""Electricity poles: a small and a large one and a wall bracket. Style: STYLE.md.

world/LinePath.java hangs the lines where the block's parameters say (m, 32 model units each): lineHeight above the
floor, the conductors lineSpread apart along x, lineX and lineZ from the middle of the cell. L1, L2, L3, N follow from
west to east. `conductors` puts the insulators at the same places, so the two can't differ."""
import math

from .emit import IDS, IRON, ROCK, device
from .kit import Model, Sheet
from .paint import enamel, over, plate, shell, smooth
from .parts import WIRE, Panel, cylinder, disc, port, warning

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
    """A porcelain insulator per conductor from the arm at height `foot` (above or below the line) to the line: a coloured ring for the
    phase, then wide and narrow sheds in turn, at the end the steel clamp that holds the line."""
    for k, x, y, z in conductors(params):
        s = 1 if y > foot else -1

        def yy(a, b):
            return sorted((foot + s * a, foot + s * b))
        n = abs(y - foot)
        a, b = yy(-0.4, 1.8)
        cylinder(m, 'Ring' + k, 'y', (x, 0, z), 3, a, b, ramp=WIRE[k], v=0.52, cap=smooth(WIRE[k], 0.55), n=8)
        sheds = max(2, int((n - 2) / 2.4))
        d = (n - 2.2) / sheds
        a, b = yy(1.2, n - 0.6)
        m.box('Core', (x - 1.5, a, z - 1.5), (x + 1.5, b, z + 1.5), smooth('ceramic', 0.56), key=f'Core{n:.0f}')
        for i in range(sheds):
            r = (3.7 if n < 12 else 3.5) - (0.7 * i / sheds if s > 0 else 0)
            a, b = yy(1.9 + i * d, 1.9 + i * d + 1.3)
            cylinder(m, f'Shed{i % 3}', 'y', (x, 0, z), r, a, b, ramp='ceramic', v=0.64, cap=disc('ceramic', 0.7), n=8)
        m.box('Clamp', (x - 1.7, y - 0.9, z - 2.2), (x + 1.7, y + 0.9, z + 2.2), smooth('steel', 0.5), key='Clamp')


def number(m, at, side='front'):
    """The enamel plate with the pole's number."""
    p = Panel(m, '', 'S' if side == 'front' else 'N', at, 'Number')
    p.text(0, 0, '1960', ramp='char', plate_ramp='beige')


def small():
    """A tapered concrete pole in a cast shoe, with steps, a cable tube up its back, a steel arm and two porcelain insulators."""
    bid = IDS['POLE']
    sh = Sheet('Pole_Small', DIR + 'Pole_Small_Texture.png')
    m = Model('Pole_Small', sh)
    p = line(1, 126, 20)
    m.box('Sole', (-10, 0, -10), (10, 3, 10), over(SOLE, lambda c: c.bolts(2)))
    cylinder(m, 'Shoe', 'y', (0, 0, 0), 7.4, 3, 9, ramp='char', v=0.42, n=8)
    for r, y0, y1 in ((6, 8.6, 50), (5.2, 49.8, 86), (4.4, 85.8, 119)):
        cylinder(m, f'Shaft{r}', 'y', (0, 0, 0), r, y0, y1, ramp='stone', v=0.72, n=8)
    cylinder(m, 'Cap', 'y', (0, 0, 0), 5.2, 118.6, 120.6, ramp='char', v=0.44, n=8)
    for f in 'WENS':
        port(bid, f, 'cable', 3, colours=ONE)
    for i in range(9):                                              # steps, left and right in turn; the first out of reach
        y, s = 34 + 8 * i, 1 if i % 2 else -1
        a, b = sorted((s * 3, s * 9.6))
        m.box('Step', (a, y, -0.8), (b, y + 1.6, 0.8), smooth('steel', 0.5), key='Step')
        a, b = sorted((s * 9, s * 10.2))
        m.box('StepEnd', (a, y + 0.1, -0.9), (b, y + 3, 0.9), smooth('steel', 0.46), key='StepEnd')
    m.box('Tube', (-1.4, 8, -7.4), (1.4, 112, -4), shell('char', 0.4, vertical=True))     # the cable on its way up
    for y in (30, 62, 94):
        m.box('Band', (-2.6, y, -7.8), (2.6, y + 2, -3.4), smooth('steel', 0.48), key='Band')
    m.box('Arm', (-14, 111.5, -2.8), (14, 115.5, 2.8), over(smooth('steel', 0.44), lambda c: c.bolts(1)))
    for s in (-1, 1):
        x0, y0, x1, y1 = 4, 102.6, 11.4, 112
        w = math.hypot(x1 - x0, y1 - y0)
        m.box('Strut', (s * (x0 + x1) / 2 - 0.9, (y0 + y1 - w) / 2, -1), (s * (x0 + x1) / 2 + 0.9, (y0 + y1 + w) / 2, 1), smooth('steel', 0.46),
              rot=('z', -s * math.degrees(math.atan2(x1 - x0, y1 - y0))), key='Strut')
        x = s * 10
        m.box('Tap', (min(0, x), 116.6, -0.6 + 0.05 * s), (max(0, x), 117.8, 0.6 + 0.05 * s), smooth(WIRE['N' if s > 0 else 'L1'], 0.45), key=f'Tap{s}')
    insulators(m, p, 115.5)
    warning(m, (0, 56, 5.6), 11)
    number(m, (0, 45, 6))
    device(bid, 'Pole', 'Small Pole', 'Holds a hanging line for one phase. Cables join at its foot, on all four sides. Use a line reel on one pole, then on the next.',
           m, [(IRON, 2), (ROCK, 1)], size=(1, 4, 1), heavy=True, params=p,
           boxes=[((-7, 0, -7), (7, 118, 7))])


def large():
    """A lattice mast on four concrete feet: angle steel, a tapered arm with ties, strings of porcelain discs; the cable climbs in a
    tube in the middle."""
    bid = 'HyTech_Pole_Large'
    sh = Sheet('Pole_Large', DIR + 'Pole_Large_Texture.png')
    m = Model('Pole_Large', sh)
    H, B, T = 188, 12.5, 4.2  # height, half width at the foot and at the top
    p = line(3, 146, 22)

    def half(y):
        return B + (T - B) * y / H
    tilt = math.degrees(math.atan((B - T) / H))
    steel, dark = smooth('steel', 0.5), smooth('steel', 0.42)
    for sx in (-1, 1):
        for sz in (-1, 1):
            m.box('Footing', (sx * 12.4 - 3.4, 0, sz * 12.4 - 3.4), (sx * 12.4 + 3.4, 7, sz * 12.4 + 3.4), smooth('stone', 0.68), key='Footing')
            m.box('Base', (sx * 12.3 - 2.6, 6.6, sz * 12.3 - 2.6), (sx * 12.3 + 2.6, 8.2, sz * 12.3 + 2.6), smooth('char', 0.42), key='Base')
            c = half(H / 2)
            m.box('Leg', (sx * c - 1.7, 6, sz * c - 1.7), (sx * c + 1.7, H, sz * c + 1.7), steel, rot=[('z', sx * tilt), ('x', -sz * tilt)], key='Leg')
    # the pillar in the middle where the cables join, and the tube up from it
    m.box('Pillar', (-6, 0, -6), (6, 24, 6), plate('char', 0.44, True))
    m.box('PillarTop', (-6.8, 23.4, -6.8), (6.8, 25.4, 6.8), smooth('char', 0.4))
    cylinder(m, 'Tube', 'y', (0, 0, 0), 2.1, 25, 166, ramp='char', v=0.4, n=8)
    for f in 'WENS':
        port(bid, f, 'cable', 5.6, colours=THREE)
    levels = [30, 58, 84, 107, 127, 145, 162]
    for i, (a, b) in enumerate(zip(levels, levels[1:] + [176])):
        h, mid = half(a), half((a + b) / 2)
        w, ang = math.hypot(2 * mid, b - a), math.degrees(math.atan2(2 * mid, b - a)) * (1 if i % 2 else -1)
        for s in (-1, 1):
            m.box('Rung', (-h, a - 1, s * h - 0.9), (h, a + 1, s * h + 0.9), steel, key=f'RungX{i}')
            m.box('Rung', (s * h - 0.9, a - 0.9, -h), (s * h + 0.9, a + 0.9, h), steel, key=f'RungZ{i}')
            m.box('Brace', (-0.9, (a + b - w) / 2, s * mid - 0.8), (0.9, (a + b + w) / 2, s * mid + 0.8), dark, rot=('z', s * ang), key=f'BraceX{i}')
            m.box('Brace', (s * mid - 0.8, (a + b - w) / 2, -0.9), (s * mid + 0.8, (a + b + w) / 2, 0.9), dark, rot=('x', s * ang), key=f'BraceZ{i}')
    for i in range(15):                                             # steps on one leg
        y = 40 + 8 * i
        h = half(y)
        m.box('Step', (h, y, h - 0.7), (h + 6, y + 1.4, h + 0.7), dark, key='Step')
    m.box('Head', (-5.6, H - 2, -5.6), (5.6, H + 1.4, 5.6), smooth('char', 0.42))
    # the arm: two beams with rungs between them, the ties up to the head
    for z in (-4.2, 1.8):
        m.box('Beam', (-37, 162, z), (37, 165, z + 2.4), smooth('steel', 0.46), key='Beam')
    for x in (-36.8, -23, -12, 9.6, 20.6, 34.4):
        m.box('Cross', (x, 162.3, -2.2), (x + 2.4, 164.7, 2.2), smooth('steel', 0.42), key='Cross')
    for k, x, _, _ in conductors(p):                                # plates that carry the strings
        m.box('Hanger', (x - 2.8, 162.2, -3), (x + 2.8, 164, 3), smooth('char', 0.42), key='Hanger')
    for s in (-1, 1):
        x0, y0, x1, y1 = 4, H - 2, 35, 165
        w = math.hypot(x1 - x0, y1 - y0)
        m.box('Tie', (s * (x0 + x1) / 2 - w / 2, (y0 + y1) / 2 - 1, -1), (s * (x0 + x1) / 2 + w / 2, (y0 + y1) / 2 + 1, 1), steel,
              rot=('z', -s * math.degrees(math.atan2(y0 - y1, x1 - x0))), key='Tie')
    insulators(m, p, 162)
    for side, s in (('front', 1), ('back', -1)):
        warning(m, (0, 66, s * (half(60) + 1.6)), 15, side)
        number(m, (0, 53.6, s * (half(53) + 1.2)), side)
    device(bid, 'Pole', 'Large Pole', 'A lattice mast that holds a hanging three-phase line. Cables join at the pillar in its foot, on all four sides. Use a three-phase line reel on one pole, then on the next.',
           m, [(IRON, 6), (ROCK, 2)], size=(1, 6, 1), heavy=True, params=p,
           boxes=[((-10, 0, -10), (10, 191, 10))])


def wall():
    """A cast bracket on a wall plate: a small junction box under the arm with its two insulators."""
    bid = 'HyTech_Pole_Wall'
    sh = Sheet('Pole_Wall', DIR + 'Pole_Wall_Texture.png')
    m = Model('Pole_Wall', sh)
    p = line(1, 30, 20, 5)
    m.box('Plate', (-10.5, 3.4, -15.6), (10.5, 26, -13.4), plate('char', 0.42, True))
    for x in (-8.6, 7):
        for y in (5.4, 22.4):
            m.box('Bolt', (x, y, -13.8), (x + 1.6, y + 1.6, -12.4), smooth('steel', 0.54), key='Bolt')
    m.box('Box', (-6, 9.6, -13.6), (6, 21, 6), over(enamel('beige', 0.58), lambda c: c.touched(c.w / 2, c.h / 2, 3)))
    m.box('Lid', (-6.6, 8.6, -12.6), (6.6, 10.6, 6.6), smooth('char', 0.42))
    for s in (-1, 1):                                               # the two cheeks that carry the arm
        a, b = sorted((s * 6.6, s * 8.8))
        m.box('Cheek', (a, 21.3, -13.6), (b, 23.6, 7), smooth('steel', 0.46), key='Cheek')
        w = math.hypot(12, 12)
        m.box('Strut', (a + 0.3, 16.4 - 1, -8 - w / 2 + 1.6), (b - 0.3, 16.4 + 1, -8 + w / 2 + 1.6), smooth('steel', 0.42), rot=('x', -45), key='Strut')
    m.box('Arm', (-13.6, 21.2, 1.5), (13.6, 23.8, 8.6), over(smooth('steel', 0.48), lambda c: c.bolts(1)))
    for f in 'WES':
        port(bid, f, 'cable', 5.6, colours=ONE)
    port(bid, 'N', 'cable', 13, colours=ONE)
    insulators(m, p, 23.8)
    for s, k in ((-1, 'L1'), (1, 'N')):                             # the taps from the box up to the lines
        a, b = sorted((s * 4, s * 10))
        m.box('Tap' + k, (a, 25.6, -2.6), (b, 26.8, -1.4), smooth(WIRE[k], 0.45), key='Tap' + k)
        a, b = sorted((s * 3.4, s * 4.6))
        m.box('Rise' + k, (a, 20.6, -2.65), (b, 26.8, -1.35), smooth(WIRE[k], 0.45), key='Rise' + k)
        a, b = sorted((s * 9.4, s * 10.6))
        m.box('Run' + k, (a, 25.65, -2.6), (b, 26.85, 5), smooth(WIRE[k], 0.45), key='Run' + k)
    device(bid, 'Pole', 'Wall Bracket', 'Holds a hanging line for one phase on a wall, facing you as you place it. Cables join on its sides, front and back.',
           m, [(IRON, 1), (ROCK, 1)], heavy=True, params=p, boxes=[((-14, 3, -16), (14, 24, 9))])


def define():
    small()
    large()
    wall()
