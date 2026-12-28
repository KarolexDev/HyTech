"""Power: everything that makes or stores electricity: solar panels, wind and water machines, heat and fuel, batteries.

Style: STYLE.md. Ports as in emit.PORTS: two-pole devices have a wire terminal west (minus, blue) and east (plus, red)
and a cable socket on the back; wind turbines, the water wheel and the generator set have three-phase cable sockets.
The gasoline canister, their fuel, is here too."""
import math

import numpy as np

from . import dials
from .emit import CELL, CHARCOAL, CIRCUIT, COIL, COPPER, IDS, IRON, MAGNET, PARTS, SAP, SILVER, Animation, device, item
from .kit import Model, Sheet, spin
from .paint import enamel, fins, light, over, plate, rows, smooth, wood
from .parts import Panel, cable_socket, cylinder, disc, lamp, lead, outlet, port, spinning, terminal, warning

DIR = 'Blocks/HyTech/'
PHASES = ('L1', 'L2', 'L3', 'N')
DC = ('plus', 'minus')
SOLE = plate('char', 0.36, False)


# ==================================================================== shared
def poles(m, inner=8, z=0, width=1, back=True, socket_inner=None):
    """The ports of a direct source in the row of cells at z: minus west, plus east, a socket with both on the back."""
    terminal(m, 'W', 'minus', at=(0, 16, z), inner=inner)
    terminal(m, 'E', 'plus', at=(32 * width - 32, 16, z), inner=inner)
    for i in range(width if back else 0):
        cable_socket(m, 'N', at=(32 * i, 16, z), inner=inner if socket_inner is None else socket_inner, colours=DC)


def turning(name, node, turns, sound):
    """The looks of a machine that turns with the wind or the water."""
    return spinning(DIR + name + '_Spin.blockyanim', node, 'z', turns, {k: IDS[sound] for k in ('Slow', 'Normal', 'Fast')})


# ==================================================================== solar
def cells(nx, ny, frame=0, bars=()):
    """Solar glass: large dark blue wafers with cut corners and two silver lines each, one soft reflection of the sky over all of them.
    frame: width of a painted steel frame; bars: heights (parts of the whole) where a steel bar crosses the glass."""
    def f(c):
        c.fill('cell', 0.1)
        w, h = (c.w - 2 * frame) / nx, (c.h - 2 * frame) / ny
        for j in range(ny):
            for i in range(nx):
                x0, x1 = round(frame + i * w), round(frame + (i + 1) * w) - 1
                y0, y1 = round(frame + j * h), round(frame + (j + 1) * h) - 1
                b = (x0, y0, x1 - x0, y1 - y0)
                c.fill('cell', 0.3 + c.rng.uniform(-0.02, 0.02), b).edge(0.06, 0.04, b)
                for x in (x0, x1 - 1):
                    for y in (y0, y1 - 1):
                        c.px(x, y, v=0.1)
                for t in (0.3, 0.7):
                    c.add(0.07, (x0 + round(t * (x1 - x0 - 1)), y0, 1, y1 - y0))
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        t = (xx + yy * 0.6) / (c.w + c.h * 0.6)
        c.v += 0.17 * np.exp(-((t - 0.36) / 0.12) ** 2) + 0.07 * np.exp(-((t - 0.58) / 0.035) ** 2) + 0.05 * (0.5 - t)
        edges = [(0, 0, c.w, frame), (0, c.h - frame, c.w, frame), (0, 0, frame, c.h), (c.w - frame, 0, frame, c.h)] if frame else []
        for b in edges + [(0, round(q * c.h) - 1, c.w, 3) for q in bars]:
            c.fill('steel', 0.52, b).edge(0.1, 0.1, b)
    return f


def framed(m, x0, x1, z0, z1, y, nx, ny, parent=None, name='Glass', thick=4, wide=3, middle=()):
    """A sheet of cells in a strong steel frame that stands above the glass; y: its underside. middle: x of further bars."""
    m.box(name, (x0 + 1, y + 0.5, z0 + 1), (x1 - 1, y + thick - 1.2, z1 - 1), {'top': cells(nx, ny), 'bottom': plate('char', 0.4), 'side': None}, parent=parent)
    for z in (z0, z1 - wide):
        m.box('FrameX', (x0, y, z), (x1, y + thick, z + wide), smooth('steel', 0.52), parent=parent, key=f'{name}X{z > z0}')
    for x in (x0, x1 - wide, *middle):
        m.box('FrameZ', (x + 0.1, y + 0.1, z0 + wide - 0.5), (x + wide - 0.1, y + thick - 0.1, z1 - wide + 0.5), smooth('steel', 0.52), parent=parent, key=f'{name}Z{x > x0}')


class Back:
    """The back of a panel tilted by `angle` about the point piv; h: its underside in the tilted frame. Places on it are given by their
    x and z in the block."""

    def __init__(self, piv=(0, 0, 0), angle=0.0, h=0.0):
        self.piv, self.h, self.sin, self.cos = piv, h, math.sin(math.radians(angle)), math.cos(math.radians(angle))

    def along(self, z, off=0.0):
        """The place z in the tilted frame, `off` below the back."""
        return (z - self.piv[2] - (self.h - off) * self.sin) / self.cos

    def y(self, z, off=0.0):
        return self.piv[1] + (self.h - off) * self.cos - self.along(z, off) * self.sin

    def at(self, x, z, off=1.4):
        return x, self.y(z, off), z


def post(m, back, x=0, z=0, half=6, deep=2.2, foot=10, name='Post'):
    """A steel post under a panel, on a dark foot."""
    m.box('Foot', (x - foot, 0, z - foot), (x + foot, 3, z + foot), SOLE, key=f'Foot{foot}')
    m.box('Post', (x - half, 2.8, z - deep), (x + half, back.y(z - deep) + 0.4, z + deep), {'top': None, 'bottom': None, 'all': smooth('steel', 0.46)}, key=f'{name}{half}')


def junction(m, back, parent, x, z, half=(5, 3.4), deep=2.6):
    """The flat box on the back of a panel in which its cells come together. x: in the frame of `parent`."""
    k = back.along(z)
    m.box('Junction', (x - half[0], back.h - deep, k - half[1]), (x + half[0], back.h + 0.7, k + half[1]), {'top': None, 'all': smooth('char', 0.44)}, parent=parent)


def leads(bid, back, cells=(0,), box=-7.6, half=6, deep=2.2):
    """The cables of a panel one cell wide with a post in the first cell and in the others: from the box down the post, then out."""
    for s, pole, k in (('W', 'minus', -1), ('E', 'plus', 1)):
        for i, z in enumerate(cells):
            x, z0 = k * (half + 1.5 + 3.4 * i), box + 1.8 - 3.2 * i
            lead(bid, s, 'wire', f'{bid[13:]}_{s}{i}', [back.at(k * 3, z0), back.at(x, z0), back.at(x, z), (x, 16, z)], (0, 16, z), pole)
    z = -deep - 2
    lead(bid, 'N', 'cable', f'{bid[13:]}_N', [back.at(0, z - 1, 2), back.at(0, z, 2), (0, 16, z)], colours=DC)


def solar():
    sh = Sheet('Solar')
    bid = IDS['SOLAR_PANEL']
    m = Model('Solar_Panel', sh)
    back = Back((0, 21, 0))
    post(m, back)
    framed(m, -15.8, 15.8, -15.8, 15.8, 21, 3, 3)
    g = m.group('Tilt', back.piv)
    junction(m, back, g, 0, -7.6)
    leads(bid, back)
    device(bid, 'SolarPanel', 'Solar Panel',
           'Makes 6 volts of direct current from light on its glass. Chain panels west to east for more voltage.', m,
           [(CELL, 2), (IRON, 1)], boxes=[((-16, 0, -16), (16, 25, 16))])

    bid = 'HyTech_Solar_Panel_Tilted'
    m = Model('Solar_Panel_Tilted', sh)
    back = Back((0, 23.6, 0), 30, -2)
    post(m, back)
    g = m.group('Tilt', back.piv, ('x', 30))
    framed(m, -15.8, 15.8, -13.6, 13.6, -2, 3, 3, g, 'TiltedGlass')
    junction(m, back, g, 0, -7.6)
    leads(bid, back)
    device(bid, 'SolarPanel', 'Tilted Solar Panel',
           'A solar panel on a stand, facing you as you place it. Makes 6 volts of direct current from light.', m,
           [(CELL, 2), (IRON, 1)], boxes=[((-16, 0, -14), (16, 30, 0)), ((-16, 0, 0), (16, 20, 12))])

    # roofs: angle and height of the jam's (and the game's) roof slopes; they overlap their neighbours up the roof
    # name, text, size, slab length, sections, pivot (front edge or middle), angle, slab z range
    for suf, name, size, L, sec, piv, ang, z0 in (
            ('', 'Solar Roof', (1, 1, 1), 49, 2, (0, 23, -1.25), 37.4, -22.1),
            ('_Shallow', 'Shallow Solar Roof', (1, 1, 2), 73, 3, (0, 10, 52), 20.3, -73),
            ('_Steep', 'Steep Solar Roof', (1, 2, 1), 73, 3, (0, 11, 19), 60.8, -73)):
        bid = 'HyTech_Solar_Panel_Roof' + suf
        m = Model('Solar_Panel_Roof' + suf, sh)
        g = m.group('Tilt', piv, ('x', ang))
        m.box('Slab', (-15.9, 0, z0), (15.9, 4, z0 + L), {'top': cells(3, 2 * sec, 2, [k / sec for k in range(1, sec)]), 'bottom': plate('char', 0.4), 'side': smooth('steel', 0.52)},
              parent=g, key='Roof' + suf)
        back = Back(piv, ang)
        zs, box, deep = [32 * k for k in range(size[2])], -4.6 if suf == '_Steep' else -7.6, 1.6 if suf == '_Steep' else 2.2
        for z in zs:
            post(m, back, z=z, deep=deep, name=f'Post{suf}{z}')
        junction(m, back, g, 0, box)
        leads(bid, back, zs, box, deep=deep)
        hb = {'': [((-16, 0, -16), (16, 32, 0)), ((-16, 0, 0), (16, 20, 16))],
              '_Shallow': [((-16, 0, -16), (16, 32, 16)), ((-16, 0, 16), (16, 20, 48))],
              '_Steep': [((-16, 0, -16), (16, 64, 0)), ((-16, 0, 0), (16, 36, 16))]}[suf]
        device(bid, 'SolarPanel', name,
               'A solar panel shaped like a roof tile, to build into a roof. Makes %d volts of direct current from light.'
               % (6 if sec == 2 else 9), m,
               [(CELL, 2 if sec == 2 else 3), (IRON, 1)], size=size, boxes=hb,
               params=None if sec == 2 else {'volts': 9.0, 'rInternal': 0.5})

    # the array: one large framed field on four posts, each in the middle of its cell, where the cables come down
    bid = 'HyTech_Solar_Array'
    m = Model('Solar_Array', sh)
    back = Back((16, 36, 16), 30, -2)
    for x in (0, 32):
        m.box('Beam', (x - 5, 0, -14), (x + 5, 4, 46), SOLE, key='Beam')
        for z in (0, 32):
            m.box('Post', (x - 3, 3.8, z - 3), (x + 3, back.y(z - 3) + 0.4, z + 3), {'top': None, 'bottom': None, 'all': smooth('steel', 0.46)}, key=f'ArrayPost{z}')
    for y in (10, 30):
        m.box('Tie', (2.8, y, -2), (29.2, y + 4, 2), {'left': None, 'right': None, 'all': smooth('char', 0.44)}, key='ArrayTie')
    g = m.group('Tilt', back.piv, ('x', 30))
    framed(m, -31.4, 31.4, -31, 31, -2, 6, 6, g, 'ArrayGlass', 5, 4, middle=(-2,))
    junction(m, back, g, 0, 12, (8, 6), 3.4)
    for s, pole, k, x0 in (('W', 'minus', -1, 0), ('E', 'plus', 1, 32)):
        for z, zb in ((0, 9.5), (32, 14.5)):
            x = x0 + 4.5 * k
            lead(bid, s, 'wire', f'Array_{s}{z // 32}', [back.at(16 + 6 * k, zb), back.at(x, zb), back.at(x, z), (x, 16, z)], (x0, 16, z), pole)
        lead(bid, 'N', 'cable', f'Array_N{x0 // 32}', [back.at(16 + 5 * k, 8, 2), back.at(16 + 5 * k, -5.1, 2), back.at(x0, -5.1, 2), (x0, 16, -5.1)], (x0, 16, 0), colours=DC)
    device(bid, 'SolarPanel', 'Solar Array',
           'A large field of cells on a steel frame. Makes 24 volts of direct current from light, at more amps than a small panel.', m,
           [(CELL, 8), (IRON, 5), (COPPER, 2)], size=(2, 2, 2), heavy=True,
           params={'volts': 24.0, 'rInternal': 0.2},
           boxes=[((-16, 0, -14), (48, 48, 16)), ((-16, 0, 16), (48, 32, 44))])


# ==================================================================== wind
def door(ramp, v):
    """A cabinet wall with a painted door in it: seam, louvres, a dark grip."""
    def f(c):
        enamel(ramp, v)(c)
        w, h = round(c.w * 0.56), c.h - 5
        x, y = (c.w - w) // 2, 3
        c.inset(0, 0.2, 0.08, (x, y, w, h))
        if w > 11:
            c.slots((x + 3, y + 3, w - 6, 5), 2)
        c.fill('char', 0.24, (x + w - 4, y + h // 2, 2, 4)).touched(x + w - 3, y + h // 2 + 2, 3)
    return f


def wind():
    white = 'white'
    bid = IDS['WIND_TURBINE']
    sh = Sheet('Wind_Turbine')
    m = Model('Wind_Turbine', sh)
    m.box('Sole', (-15, 0, -15), (15, 4, 15), SOLE)
    m.box('Base', (-11.5, 3.8, -11.5), (11.5, 27, 11.5), {'top': None, 'bottom': None, 'front': door('beige', 0.57), 'all': enamel('beige', 0.57)})
    m.box('BaseLid', (-13, 26.6, -13), (13, 30.6, 13), smooth('char', 0.44))
    for s in 'WENS':
        port(bid, s, 'cable', 11.4, colours=PHASES)
    for r, y0, y1 in ((10, 30.4, 78), (8.2, 77, 120)):
        cylinder(m, f'Tower{r}', 'y', (0, 0, 0), r, y0, y1, ramp=white, v=0.54, n=8)
    cylinder(m, 'Joint', 'y', (0, 0, 0), 11, 75, 79, ramp='char', v=0.44, n=8)
    # the nacelle: one long housing between two dark end shields
    cylinder(m, 'Yaw', 'y', (0, 0, 0), 9.6, 118.6, 124, ramp='char', v=0.42, n=8)
    m.box('Nacelle', (-9, 123, -18), (9, 142, 9), {'front': None, 'back': None, 'top': over(enamel('beige', 0.6), lambda c: c.slots((4, 3, c.w - 8, 9), 3)),
                                                   'all': over(enamel('beige', 0.58), lambda c: c.seam(y=round(c.h * 0.6), amp=0.12))})
    m.box('Tail', (-10, 122, -21.6), (10, 143, -16), {'back': over(plate('char', 0.44), lambda c: c.slots((5, 6, c.w - 10, c.h - 12), 3)), 'all': smooth('char', 0.44)})
    m.box('Shield', (-10, 122, 5), (10, 143, 10.4), smooth('char', 0.44))
    p = Panel(m, bid, 'U', (0, 143, -18.8), 'Light')                # the obstruction light, always on
    p.lamp(0, 0, 'red', 'one', 0.5, r=1.7, z=0.6)
    r = m.group('Rotor', (0, 133, 11.2))
    cylinder(m, 'Hub', 'z', (0, 0, 0), 7.4, -1.4, 8, ramp='char', v=0.46, n=8, parent=r)
    m.box('Nose', (-4, -4, 7), (4, 4, 11), smooth(white, 0.56), parent=r)
    for i in range(3):
        b = m.group(f'Blade{i}', (0, 0, 3.6), [('y', -14), ('z', 120 * i)], parent=r)
        for name, lo, hi, d, ramp, v in (('Root', (-3.2, 4), (3.2, 14), 2.2, 'steel', 0.5), ('Inner', (-4.4, 12), (9, 38), 1.6, white, 0.6),
                                         ('Outer', (-4, 37.6), (6, 58), 1.3, white, 0.62), ('Tip', (-3.7, 57.6), (3.6, 66), 1.1, 'safety', 0.55)):
            m.box(name, (*lo, -d), (*hi, d), smooth(ramp, v), parent=b, key=f'{name}{i}')
    device(bid, 'WindTurbine', 'Wind Turbine',
           'Makes three-phase current of up to 60 volts from wind. Build it high up and in the open; the blades need room. Too much load pulls the voltage down.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(IRON, 12), (COIL, 3), (MAGNET, 2), (PARTS, 2)], size=(1, 5, 1), heavy=True, icon='Fast', params={'phases': 3.0},
           looks=turning('Wind_Turbine/Wind_Turbine', 'Rotor', -1, 'SFX_WIND_TURBINE'), boxes=[((-10, 0, -10), (10, 143, 10))])

    bid = 'HyTech_Wind_Turbine_Small'
    sh = Sheet('Wind_Turbine_Small', DIR + 'Wind_Turbine/Wind_Turbine_Small_Texture.png')
    m = Model('Wind_Turbine_Small', sh)
    m.box('Sole', (-12, 0, -12), (12, 4, 12), SOLE)
    m.box('Base', (-8.6, 3.8, -8.6), (8.6, 22, 8.6), {'top': None, 'bottom': None, 'front': door('beige', 0.57), 'all': enamel('beige', 0.57)})
    m.box('BaseLid', (-10, 21.6, -10), (10, 25, 10), smooth('char', 0.44))
    for s in 'WENS':
        port(bid, s, 'cable', 8.5, colours=PHASES)
    cylinder(m, 'Mast', 'y', (0, 0, 0), 4.6, 24.8, 62, ramp=white, v=0.54, n=8)
    m.box('Swivel', (-5.6, 60, -5.6), (5.6, 63.4, 5.6), smooth('char', 0.42))
    m.box('Head', (-5.6, 62.8, -8), (5.6, 75.2, 4), over(enamel('beige', 0.6), lambda c: c.slots((3, 2, c.w - 6, 5), 2) if c.face == 'top' else None))
    m.box('Shield', (-6.8, 61.8, 3.6), (6.8, 76.2, 8.4), smooth('char', 0.44))
    m.box('Boom', (-1.6, 67.2, -22), (1.6, 70.8, -7.6), smooth('char', 0.44))

    def fin(c):
        smooth(white, 0.58)(c)
        x = 0 if c.face == 'left' else c.w - 4
        c.fill('safety', 0.54, (x, 0, 4, c.h)).seam(x=4 if x == 0 else c.w - 5, amp=0.1)
    m.box('Vane', (-1.1, 60.4, -33), (1.1, 77.6, -19), {'left': fin, 'right': fin, 'back': smooth('safety', 0.54), 'all': smooth(white, 0.58)})
    r = m.group('Rotor', (0, 69, 9.2))
    cylinder(m, 'Hub', 'z', (0, 0, 0), 5, -1, 5.6, ramp='char', v=0.48, n=8, parent=r)
    for i in range(3):
        b = m.group(f'Blade{i}', (0, 0, 2.5), [('y', -16), ('z', 120 * i)], parent=r)
        m.box('Blade', (-3, 3, -1.2), (4.6, 22, 1.2), smooth(white, 0.6), parent=b, key=f'Blade{i}')
        m.box('Tip', (-2.7, 21.6, -1), (3, 27, 1), smooth('safety', 0.55), parent=b, key=f'Tip{i}')
    device(bid, 'WindTurbine', 'Small Wind Turbine',
           'Makes three-phase current of up to 24 volts from wind. Its vane turns it into the wind. Build it high up and in the open. Too much load pulls the voltage down.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}, [(IRON, 5), (COIL, 1), (MAGNET, 1)],
           size=(1, 3, 1), heavy=True, icon='Fast', looks=turning('Wind_Turbine/Wind_Turbine_Small', 'Rotor', -1, 'SFX_WIND_TURBINE'),
           params={'volts': 24.0, 'rInternal': 0.5, 'phases': 3.0},
           boxes=[((-9, 0, -9), (9, 75, 9))])


# ==================================================================== water wheel
def water_wheel():
    """An undershot wheel in a flume: dark steel rims, broad wooden paddles. In front on its shaft the flat generator."""
    bid = IDS['WATER_WHEEL']
    sh = Sheet('Water_Wheel')
    m = Model('Water_Wheel', sh)
    m.box('Floor', (-15, 0.2, -9.6), (79, 1.5, 9.6), SOLE)
    w = m.group('Wheel', (32, 48, 0))
    for i in range(12):
        s = m.group(f'Segment{i}', (0, 0, 0), ('z', 30 * i), parent=w)
        for z in (-7.4, 4.4):
            m.box('Rim', (-9.9, 31, z + 0.04 * (i % 2)), (9.9, 37, z + 3 + 0.04 * (i % 2)), smooth('char', 0.48), parent=s, key=f'Rim{i % 3}')
        m.box('Paddle', (-1.8, 32.4, -8), (1.8, 45, 8), wood('wood', 0.52, False, 6), parent=s, key=f'Paddle{i % 3}')
    for i in range(3):                                              # beams right across the wheel
        for z in (-6.8, 5):
            m.box('Spoke', (-2.4, -32, z + 0.06 * i), (2.4, 32, z + 1.8 + 0.06 * i), wood('wood', 0.44, True, 6), parent=w, rot=('z', 60 * i + 30), key=f'Spoke{i}')
    cylinder(m, 'Hub', 'z', (0, 0, 0), 9, -7.8, 7.8, ramp='char', v=0.46, n=8, parent=w)
    for s, side in ((-1, 'N'), (1, 'S')):
        def zz(a, b):
            return (a, b) if s > 0 else (-b, -a)
        a, b = zz(9.5, 13.5)
        m.box('Wall', (-15.5, 0, a), (79.5, 21, b), plate('iron', 0.52, True, margin=3), key='Wall' + side)
        a, b = zz(8.9, 14.4)
        m.box('Coping', (-15.9, 20.6, a), (79.9, 25, b), smooth('char', 0.44), key='Coping' + side)
        for i in range(3):
            outlet(m, bid, side, at=(32 * i, 16, 0), inner=13, colours=PHASES)
        for t in (-1, 1):                                           # the frame that holds the shaft
            a, b = zz(9.3 + 0.1 * t, 12.9 + 0.1 * t)
            m.box('Leg', (32 + t * 12 - 3.4, 20, a), (32 + t * 12 + 3.4, 52, b), smooth('char', 0.42), rot=('z', 30 * t), key=f'Leg{side}{t}')
    m.box('Bearing', (23, 39, -14), (41, 57, -8.6), over(plate('char', 0.46, False), lambda c: c.bolts(2), lambda c: c.disc(c.w / 2, c.h / 2, 4.4, 'steel', 0.5, 0.1) if c.face == 'back' else None))
    cylinder(m, 'Generator', 'z', (32, 48, 0), 15, 9.6, 15.4, paint=fins('char', 0.44, 3, False), cap=disc('beige', 0.6, (0.86,)), n=12)
    cylinder(m, 'Cover', 'z', (32, 48, 0), 7, 15, 16, ramp='char', v=0.46, cap=disc('char', 0.46), n=8)
    device(bid, 'WaterWheel', 'Water Wheel',
           'Makes three-phase current of up to 30 volts from flowing water. Stand its lower third in a stream. Too much load pulls the voltage down.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(IRON, 10), (COIL, 2), (MAGNET, 2), (PARTS, 1)], size=(3, 3, 1), heavy=True, icon='Fast', params={'phases': 3.0},
           looks=turning('Water_Wheel/Water_Wheel', 'Wheel', -1, 'SFX_WATER_WHEEL'),
           boxes=[((-16, 0, -14), (80, 64, 14)), ((0, 64, -9), (64, 93, 9))])


# ==================================================================== heat
def thermal():
    """Thermoelectric: a cast hearth below, the enamelled block of modules in the middle, three broad cooling plates on top."""
    bid = IDS['THERMAL_GENERATOR']
    sh = Sheet('Thermal_Generator')
    ms = {}

    def grate(c):                                                   # cast bars; between them one sees the hot plate
        smooth('char', 0.42)(c)
        n = (c.w - 4) // 4
        for i in range(n):
            c.hole(((c.w - 4 * n + 2) // 2 + 4 * i, 2, 2, c.h - 4))
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = ms[look] = Model('Thermal_Generator' + ('_On' if hot else ''), sh)
        m.box('Foot', (-14, 0, -14), (14, 3, 14), SOLE)
        m.box('Hot', (-11.4, 3, -11.4), (11.4, 10, 11.4), {'bottom': None, 'all': light('fire', 0.6) if hot else smooth('char', 0.12)}, shade='fullbright' if hot else 'flat', key='Hot' + look, ao=not hot)
        m.box('Hearth', (-12.6, 2.8, -12.6), (12.6, 10.4, 12.6), {'top': None, 'bottom': None, 'all': grate}, ao=False).double = True
        m.box('Body', (-10, 9, -10), (10, 21.6, 10), {'top': None, 'bottom': None, 'all': enamel('beige', 0.6)})
        m.box('Core', (-6.6, 21, -6.6), (6.6, 29, 6.6), {'top': None, 'bottom': None, 'all': smooth('char', 0.2)})
        for i, (r, y) in enumerate(((13, 20.2), (12.9, 24.4), (12.8, 28.6))):
            top = over(plate('char', 0.5, True, margin=3), lambda c: c.slots((7, 7, c.w - 14, c.h - 14), 4, depth=0.1)) if i == 2 else plate('char', 0.5, False)
            m.box('Fin', (-r, y, -r), (r, y + 2.4, r), {'top': top, 'all': smooth('char', 0.5)}, key=f'Fin{i}')
        poles(m, inner=9.4)
    device(bid, 'ThermalGenerator', 'Thermal Generator',
           'Turns heat into up to 24 volts of direct current. Put it next to lava or fire.', ms,
           [(COPPER, 4), (IRON, 3), (SILVER, 1), (CIRCUIT, 1)], heavy=True, looks={'On': {'light': '#a51'}})


# ==================================================================== the generator set
def combustion():
    """A diesel set under a sound-proof canopy on its long fuel tank: louvres in front and behind, the cooling fan at the right end,
    filler cap and exhaust on the roof. The two gauges sit in the tank between the cable sockets."""
    bid = IDS['COMBUSTION_GENERATOR']
    sh = Sheet('Combustion_Generator', max_width=384)
    ms = {}
    Y, Z = 41, 16
    for look in ('Off', 'On'):
        m = ms[look] = Model('Combustion_Generator' + ('_On' if look == 'On' else ''), sh)
        m.box('Sole', (-14, 0, -12), (78, 3, 44), SOLE)
        m.box('Bed', (-11, 3, -10.4), (75, 25, 42.4), {'bottom': None, 'top': None, 'all': plate('char', 0.45, True, True, margin=3)})
        m.box('Deck', (-12, 24.6, -11.4), (76, 27.4, 43.4), rows(plate('char', 0.42, False), 0, 0.09))
        for z in (0, 32):
            outlet(m, bid, 'W', at=(0, 16, z), inner=10.6, colours=PHASES)
            outlet(m, bid, 'E', at=(64, 16, z), inner=10.6, colours=PHASES)
        for x in (0, 32, 64):
            outlet(m, bid, 'N', at=(x, 16, 0), inner=10, colours=PHASES)
            outlet(m, bid, 'S', at=(x, 16, 32), inner=10, colours=PHASES)
        for x, key, zone in ((16, 'load', (0.9, 1)), (48, 'fuel', (0, 0.15))):
            Panel(m, bid, 'S', (x, 14, 42.4), 'Gauge' + key).dial(0, 0, 8.4, key, 1, 'kW' if key == 'load' else 'E-F', z=-0.3, marks=[0, 0.25, 0.5, 0.75, 1], zone=zone, deep=2)
        # the canopy between four dark corner posts
        m.box('Canopy', (-8, 27, -7.4), (72, 53, 39.4), {'bottom': None, 'top': None, 'all': enamel('beige', 0.58)})
        for x in (-9.6, 68.6):
            for z in (-9, 36):
                m.box('Corner', (x, 27, z), (x + 5, 53.2, z + 5), smooth('char', 0.44), key=f'Corner{x > 0}{z > 0}')
        m.box('Eaves', (-10.6, 52.4, -10), (74.6, 55.6, 42), smooth('char', 0.45))
        m.box('Roof', (-7, 55, -6.4), (71, 57.6, 38.4), {'bottom': None, 'top': over(enamel('beige', 0.6), lambda c: c.seam(x=c.w // 3, amp=0.13), lambda c: c.seam(x=2 * c.w // 3, amp=0.13)), 'all': smooth('beige', 0.56)})
        for z0, z1, f in ((38.6, 41, 'front'), (-9, -6.6, 'back')):
            m.box('Louvre', (25, 31, z0), (63, 49, z1), {f: over(smooth('char', 0.4), lambda c: c.slots((3, 2, c.w - 6, c.h - 4), 4, depth=0.12)), 'all': smooth('char', 0.4)}, key='Louvre' + f)
        m.box('Panel', (1, 32, 38.6), (19, 48, 40.8), {'front': plate('char', 0.4), 'all': smooth('char', 0.42)})
        lamp(m, (4, 40, 40.4), (16, 44.6, 41.8), 'lime', look == 'On')
        warning(m, (10, 40, -7.4), 15, 'back')
        cylinder(m, 'Ring', 'x', (0, Y, Z), 12, 71.4, 76, ramp='char', v=0.42, cap=smooth('char', 0.14), n=8)
        f = m.group('Fan', (76.6, Y, Z))
        for i in range(3):
            m.box('FanBlade', (-0.6 - 0.06 * i, -10.6, -2), (0.6 + 0.06 * i, 10.6, 2), smooth('safety', 0.5), parent=f, rot=('x', 60 * i), key='FanBlade')
        m.box('FanHub', (-0.8, -3, -3), (1.4, 3, 3), smooth('char', 0.42), parent=f)
        cylinder(m, 'Filler', 'y', (4, 0, 28), 5, 57.2, 60.4, ramp='char', v=0.42, n=8)
        m.box('FuelCap', (0.4, 60, 26), (7.6, 62.6, 30), smooth('safety', 0.54))
        cylinder(m, 'Exhaust', 'y', (58, 0, 4), 4.4, 57.2, 63.8, ramp='char', v=0.44, cap=over(disc('char', 0.4), lambda c: c.disc(c.w / 2, c.h / 2, 2.6, 'char', 0.06)), n=8)
    a = Animation(DIR + 'Combustion_Generator/Combustion_Generator_Run.blockyanim', spin('Fan', 'x', 1, 60))
    device(bid, 'CombustionGenerator', 'Generator Set',
           'A diesel engine with a three-phase generator of 120 volts. Use it with fuel in your hand to refill it. The gauges show the load and the fuel that is left.', ms,
           [(IRON, 14), (COPPER, 4), (COIL, 4), (MAGNET, 3), (PARTS, 3)], size=(3, 2, 2), heavy=True, params={'phases': 3.0},
           looks={'Off': {'anim': a, 'speed': 0.0}, 'On': {'anim': a, 'speed': 2.0, 'light': '#c72'}},
           boxes=[((-14, 0, -12), (78, 57, 44))])


# ==================================================================== hand crank
def crank():
    """A field dynamo: a stout box, in front the round gear housing with one big handle."""
    bid = IDS['HAND_CRANK']
    sh = Sheet('Hand_Crank')
    m = Model('Hand_Crank', sh)
    m.box('Base', (-13, 0, -13), (13, 4, 8), SOLE)
    m.box('Case', (-10.4, 3.8, -11), (10.4, 24, 2), enamel('beige', 0.58))
    m.box('Lid', (-12, 23.6, -12.4), (12, 28, 3.4), {'top': over(plate('char', 0.47, True, margin=3), lambda c: c.touched(c.w / 2, c.h / 2, 5)), 'all': smooth('char', 0.44)})
    cylinder(m, 'Gearing', 'z', (0, 15, 0), 8.6, 1.6, 5.4, ramp='char', v=0.46, cap=disc('char', 0.48, (0.8,)), n=8)
    poles(m, inner=10)
    g = m.group('Crank', (0, 15, 5.4))
    m.box('Boss', (-3, -3, -0.4), (3, 3, 4.4), smooth('steel', 0.52), parent=g)
    m.box('Arm', (-2.2, -2.2, 1), (2.2, 12.4, 4), smooth('steel', 0.56), parent=g)
    m.box('Handle', (-2.8, 7, 3.6), (2.8, 12.6, 10.6), {'all': smooth('safety', 0.54)}, parent=g)
    a = Animation(DIR + 'Hand_Crank/Hand_Crank_Turn.blockyanim', spin('Crank', 'z', -1, 60))
    device(bid, 'HandCrank', 'Hand Crank',
           'Use it to wind it up. It makes 12 volts of direct current until it runs down.', {'Off': m, 'On': m},
           [(IRON, 2), (COIL, 1), (MAGNET, 1)], looks={'Off': {'anim': a, 'speed': 0.0}, 'On': {'anim': a, 'speed': 1.0, 'sound': IDS['SFX_CRANK']}},
           boxes=[((-16, 0, -13), (16, 28, 13))])


# ==================================================================== storage
def battery():
    """An accumulator: a ribbed hard-rubber case, a pale lid with the filler strip, a stout pole on each side, in front the charge in fifths."""
    bid = IDS['BATTERY']
    sh = Sheet('Battery')
    m = Model('Battery', sh)

    def ribs(c):
        smooth('char', 0.46)(c)
        for x in range(c.w // 2 % 7, c.w, 7):
            c.seam(x=x, amp=0.12)

    m.box('Tray', (-13.4, 0, -11), (13.4, 4, 11), SOLE)
    m.box('Case', (-11.4, 3.8, -9), (11.4, 20, 9), ribs)
    m.box('Lid', (-12.6, 19.6, -10.2), (12.6, 24.4, 10.2), enamel('beige', 0.6))
    m.box('Fillers', (-5.6, 24, -3.4), (5.6, 26.6, 3.4), over(smooth('char', 0.44), lambda c: [c.seam(x=x, amp=0.14) for x in (3, 7)] and None))
    for s, pole in ((-1, 'blue'), (1, 'valve')):
        a, b = sorted((s * 11, s * 14))
        m.box('Strap' + pole, (a, 10.4, -4.6), (b, 26.4, 4.6), smooth(pole, 0.48), key='Strap' + pole)
        a, b = sorted((s * 7.4, s * 13.9))
        m.box('Pole' + pole, (a, 24, -4.5), (b, 28, 4.5), smooth(pole, 0.52), key='Pole' + pole)
    m.box('Charge', (-9, 7.6, 8.6), (9, 15.6, 11.2), {'front': over(smooth('char', 0.4), lambda c: c.fill('char', 0.12, (1, 1, c.w - 2, c.h - 2))), 'all': smooth('char', 0.4)}, ao=False)
    for i, (colour, lo) in enumerate((('red', 0.02), ('amber', 0.2), ('green', 0.4), ('green', 0.6), ('green', 0.8))):
        dials.lamp(bid, (3.2 * (i - 2), 11.6, 11.2), 'S', colour, 0, 'soc', lo, shape=(2.4, 5))
    poles(m, inner=12, socket_inner=8.6)
    device(bid, 'Battery', 'Battery',
           'Stores electricity and gives 12 volts of direct current. The lamps show its charge in fifths. Connect the red side to plus to charge it. Too much current makes it explode.',
           m, [(COPPER, 2), (IRON, 1), (SILVER, 1), (SAP, 2)], boxes=[((-16, 0, -13), (16, 28, 12))])


def battery_large():
    """The battery of a power station: a heavy cabinet with six modules of cells, above them the instruments and ten lamps for the
    charge, on top the bus bars on porcelain insulators."""
    bid = 'HyTech_Battery_Large'
    sh = Sheet('Battery_Large', DIR + 'Battery/Battery_Large_Texture.png')
    m = Model('Battery_Large', sh)
    m.box('Sole', (-14.5, 0, -12.5), (46.5, 5, 13), SOLE)
    m.box('Cabinet', (-13, 4.8, -11), (45, 51, 9), {'back': plate('char', 0.42), 'all': enamel('beige', 0.58)})
    m.box('Head', (-14.6, 50, -12.4), (46.6, 56, 13), {'top': over(smooth('char', 0.46), lambda c: c.slots((c.w // 2 - 11, 5, 22, c.h - 10), 5)), 'all': smooth('char', 0.44)})
    for i, x in enumerate((-14.6, 13.4, 41.4)):                     # the frame between the drawers
        m.box('Post', (x, 4.8, 7), (x + 5.2, 50.2, 12.4), smooth('char', 0.42), key=f'Post{i}')
    p = Panel(m, bid, 'S', (16, 0, 9), 'Front')

    def drawer(c):
        enamel('beige', 0.6)(c)
        for x, pole in ((2, 'blue'), (c.w - 5, 'valve')):             # the two poles
            c.fill(pole, 0.52, (x, c.h // 2 - 2, 3, 4))
        c.touched(c.w / 2, c.h / 2, 5)
    for col, x in enumerate((-14, 14)):
        for row in range(3):
            y = 5.6 + 11 * row
            p.box('Drawer', (x - 11.4, y, 0), (x + 11.4, y + 10, 1.8), drawer, key=f'Drawer{col}{row}')
            p.box('Grip', (x - 3.5, y + 3.6, 1.6), (x + 3.5, y + 6.4, 3.4), smooth('char', 0.36), key='Grip')
        p.box('Board', (x - 11.4, 38.8, 0), (x + 11.4, 50, 1.6), smooth('bakelite', 0.3), key='Board')
    for i in range(10):
        colour = 'red' if i < 2 else 'amber' if i < 4 else 'green'
        p.bar((-14 if i < 5 else 14) + 4 * (i % 5 - 2), 44.4, 2.8, 7, colour, 'soc', 0.02 if i == 0 else 0.1 * i + 0.005, z=1.6)
    for s, pole in ((-1, 'blue'), (1, 'valve')):                     # a pole on each end of the roof, its strap down the side
        x = 16 + s * 22
        m.box('Pole' + pole, (x - 5, 55.8, -6), (x + 5, 60, 6), smooth(pole, 0.5), key='Pole' + pole)
        a, b = sorted((16 + s * 28.8, 16 + s * 31.2))
        m.box('Strap' + pole, (a, 5, -4), (b, 57.6, 4), smooth(pole, 0.48), key='Strap' + pole)
        a, b = sorted((16 + s * 26.8, 16 + s * 31.1))
        m.box('Bend' + pole, (a, 55.9, -3.9), (b, 58.4, 3.9), smooth(pole, 0.52), key='Bend' + pole)
    poles(m, inner=11.4, width=2, socket_inner=11)
    warning(m, (16, 37, -11.9), 17, 'back')
    device('HyTech_Battery_Large', 'Battery', 'Large Battery',
           'A cabinet with six modules of large cells. Gives 24 volts of direct current and holds much more than a battery. Too much current makes it explode.',
           m, [(COPPER, 6), (IRON, 5), (SILVER, 2), (SAP, 6)], size=(2, 2, 1), heavy=True,
           params={'emptyVolts': 22.0, 'fullVolts': 26.0, 'capacity': 144000.0, 'maxCurrent': 120.0},
           boxes=[((-16, 0, -13), (48, 61, 13))])


def capacitor():
    """A power capacitor: a round tank full of oil and foil, on its lid two porcelain bushings with a strap down to each side."""
    bid = IDS['CAPACITOR']
    sh = Sheet('Capacitor')
    m = Model('Capacitor', sh)
    m.box('Base', (-12, 0, -11), (12, 4, 11), SOLE)
    cylinder(m, 'Tank', 'y', (0, 0, 0), 9.8, 3.6, 19, paint=enamel('beige', 0.58), cap=smooth('char', 0.4), n=8)
    m.box('Cover', (-11.4, 17.6, -10.6), (11.4, 21.4, 10.6), smooth('char', 0.46))
    for s, pole in ((-1, 'blue'), (1, 'valve')):
        x = 6 * s
        for i, (r, y0, y1) in enumerate(((3.9, 21, 23.2), (2.6, 23, 24.6), (3.5, 24.4, 26.6))):
            m.box('Shed', (x - r, y0, -r), (x + r, y1, r), smooth('ceramic', 0.6 + 0.04 * (i % 2 == 0)), key=f'Shed{i}')
        a, b = sorted((s * 3.6, s * 14))
        m.box('Bar' + pole, (a, 26.4, -2.6), (b, 29, 2.6), smooth(pole, 0.52), key='Bar' + pole)
        a, b = sorted((s * 11.6, s * 13.9))
        m.box('Strap' + pole, (a, 10.6, -2.5), (b, 27, 2.5), smooth(pole, 0.48), key='Strap' + pole)
    Panel(m, bid, 'S', (0, 11, 9.8)).lamp(0, 0, 'amber', 'volts', 5, r=2.4)
    poles(m, inner=10, socket_inner=9.4)
    device(bid, 'Capacitor', 'Capacitor',
           'Stores a little charge and gives it back at once. The amber lamp warns that it is charged; more than 300 volts burn it out.', m,
           [(SILVER, 1), (COPPER, 1), (IRON, 1), (SAP, 1)], boxes=[((-16, 0, -13), (16, 30, 11))])


# ==================================================================== fuel
def canister():
    """A jerrycan: red, the pressed cross on both sides, one broad handle, a brass cap and a yellow label with a flame."""
    sh = Sheet('Gasoline_Canister', 'Items/HyTech/Gasoline_Canister_Texture.png')
    m = Model('Gasoline_Canister', sh)

    def side(c):
        smooth('valve', 0.44)(c)
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        x, y = np.abs(xx - c.w / 2) / (c.w / 2 - 2), np.abs(yy - c.h / 2) / (c.h / 2 - 2)
        d = np.abs(x - y) * 8                                       # the pressed cross, lit from above
        c.v += np.where((d < 1.2) & (x < 1), 0.1, 0) - np.where((d >= 1.2) & (d < 2.2) & (x < 1), 0.08, 0)
        a, b = c.w // 2 - 4, c.h // 2 - 4
        c.fill('safety', 0.56, (a, b, 8, 9)).edge(0.08, 0.08, (a, b, 8, 9)).glyph('flame', a + 1, b + 1, 'char', 0.2)
    m.box('Body', (-9, 0, -5), (9, 21, 5), {'front': side, 'back': side, 'all': smooth('valve', 0.42)})
    m.box('Seam', (-9.8, 1, -1), (9.8, 21.8, 1), smooth('valve', 0.32))
    m.box('Shoulder', (-8, 20.8, -4), (8, 23.4, 4), smooth('valve', 0.46))
    m.box('Handle', (-8, 25.6, -2), (2.6, 28, 2), smooth('char', 0.44))
    for x in (-7.4, 0):
        m.box('Bracket', (x, 23, -1.9), (x + 2.4, 26, 1.9), smooth('char', 0.42), key='Bracket')
    m.box('Cap', (3.4, 23, -2.8), (9, 27.4, 2.8), smooth('brass', 0.48))
    item(IDS['GASOLINE'], 'Gasoline Canister', 'Fuel for the generator set. Use the generator set with it in your hand to fill it up.',
         m, [(IRON, 2), (SAP, 2), (CHARCOAL, 2)], stack=16)


def define():
    solar()
    wind()
    water_wheel()
    thermal()
    combustion()
    crank()
    battery()
    battery_large()
    capacitor()
    canister()
