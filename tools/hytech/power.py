"""Power: everything that makes or stores electricity: solar panels, wind and water machines, heat and fuel, batteries.

Style: STYLE.md. Ports as in emit.PORTS: two-pole devices have a wire terminal west (minus, blue) and east (plus, red)
and a cable socket on the back; wind turbines, the water wheel and the generator set have three-phase cable sockets.
The gasoline canister, their fuel, is here too."""
import math

import numpy as np

from .emit import CELL, CHARCOAL, CIRCUIT, COIL, COPPER, IDS, IRON, MAGNET, PARTS, SAP, SILVER, Animation, device, item
from .kit import Model, Sheet, spin
from .paint import RAMP_IDS, enamel, fins, light, over, plate, rows, shell, smooth
from .parts import Panel, cable_socket, conduit, cylinder, disc, eye, lamp, outlet, port, spinning, terminal, warning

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
def cells(sections=1, across=4):
    """Solar glass after the jam's panels: dark blue cells, faint lines, a grey frame with cross bars."""
    def f(c):
        smooth('steel', 0.5)(c)
        F, B = 2, 2
        ih = (c.h - 2 * F - B * (sections - 1)) / sections
        for k in range(sections):
            y0, y1 = round(F + k * (ih + B)), round(F + k * (ih + B) + ih)
            x0, x1 = F, c.w - F
            c.fill('cell', 0.21, (x0, y0, x1 - x0, y1 - y0))
            ny = max(1, round((y1 - y0) / ((x1 - x0) / across)))
            for i in range(1, across):
                c.add(0.12, (x0 + round(i * (x1 - x0) / across), y0, 1, y1 - y0))
            for j in range(1, ny):
                c.add(0.12, (x0, y0 + round(j * (y1 - y0) / ny), x1 - x0, 1))
        # the sky on the glass: one broad, soft, slanted reflection
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        t = (xx + yy * 0.6) / (c.w + c.h * 0.6)
        c.v += (c.r == RAMP_IDS['cell']) * (0.13 * np.exp(-((t - 0.36) / 0.13) ** 2) + 0.05 * (0.5 - t))
    return f


def slab(sections=1, across=4):
    return {'top': cells(sections, across), 'bottom': smooth('white', 0.4), 'side': smooth('steel', 0.52)}


def corners(m, x0, z0, x1, z1, y0, y1, parent=None, name='Corner'):
    """Cast corner pieces with a bolt that hold the frame of a slab together."""
    for sx, x in ((1, x0), (-1, x1)):
        for sz, z in ((1, z0), (-1, z1)):
            a, b = sorted((x - 0.4 * sx, x + 3.6 * sx))
            c, d = sorted((z - 0.4 * sz, z + 3.6 * sz))
            m.box(name, (a, y0 - 0.5, c), (b, y1 + 0.5, d), over(smooth('char', 0.42), lambda c: c.fill('steel', 0.6, (1, 1, 2, 2)) if c.face == 'top' else None), parent=parent, key=name)


def stand(m, z=0, top=21.4, front=8.5, width=8.5):
    """The junction box of a panel on its post: all solar panels have it, at the height of the ports."""
    m.box('Junction', (-width, 10, z - 8.5), (width, top, z + front), enamel('beige', 0.56), key=f'Junction{top:.1f}_{front}')
    m.box('JunctionFoot', (-width - 0.6, 9.4, z - 9.1), (width + 0.6, 11.4, z + front + 0.6), smooth('char', 0.42), key=f'JunctionFoot{front}')


def solar():
    sh = Sheet('Solar')

    def post(m, z, top, half=3.5):
        m.box('Foot', (-9, 0, z - 9), (9, 2.4, z + 9), over(SOLE, lambda c: c.bolts(2)), key='Foot')
        cylinder(m, f'Post{top:.1f}', 'y', (0, 0, z), half, 2, top, ramp='white', v=0.52, n=8)
        cylinder(m, 'Collar', 'y', (0, 0, z), half + 1.4, 2, 4.6, ramp='char', v=0.42, n=8)

    bid = IDS['SOLAR_PANEL']
    m = Model('Solar_Panel', sh)
    post(m, 0, 10.5)
    stand(m, front=9.5)
    poles(m)
    m.box('Slab', (-15.2, 21.2, -15.2), (15.2, 24.6, 15.2), slab(1, 4))
    corners(m, -15.2, -15.2, 15.2, 15.2, 21.2, 24.6)
    for x in (-13, 10):                                             # the bearers under the glass
        m.box('Bearer', (x, 18.6, -13), (x + 3, 21.4, 13), smooth('char', 0.42), key='Bearer')
    p = Panel(m, bid, 'S', (0, 15.4, 9.5))
    p.dial(0, 0, 4.9, 'volts', 8, 'V', z=0, marks=[0, 2, 4, 6, 8], deep=2.4)
    conduit(m, [(7, 12, 9), (7, 3.4, 9)], 0.9, 'char', 0.36, 'Lead')
    device(bid, 'SolarPanel', 'Solar Panel',
           'Makes 6 volts of direct current from light on its glass; the meter below shows them. Chain panels west to east for more voltage.', m,
           [(CELL, 2), (IRON, 1)], boxes=[((-16, 0, -16), (16, 25, 16))])

    bid = 'HyTech_Solar_Panel_Tilted'
    m = Model('Solar_Panel_Tilted', sh)
    post(m, 0, 10.5)
    stand(m, top=19, front=3.7)
    poles(m)
    g = m.group('Tilt', (0, 23.4, 0), ('x', 30))
    m.box('Slab', (-15.2, -1.7, -13), (15.2, 1.7, 13), slab(1, 4), parent=g, key='TiltedSlab')
    corners(m, -15.2, -13, 15.2, 13, -1.7, 1.7, g, 'TiltedCorner')
    for x in (-10, 7):
        m.box('Rail', (x, -4, -11), (x + 3, -1.6, 11), smooth('char', 0.42), parent=g, key='TiltedRail')
    for x in (-9.6, 7.2):                                           # struts that hold the tilt
        m.box('Strut', (x, 12, -8), (x + 2.4, 25.4, -5), smooth('white', 0.54), key='Strut')
    w = Panel(m, bid, 'S', (0, 8.2, 8), 'Desk')                     # the meter on a small desk below the edge of the glass
    w.box('Case', (-6, -6, -2.4), (6, 4.2, 2), enamel('beige', 0.6))
    w.dial(0, -0.7, 4.6, 'volts', 8, 'V', z=2, marks=[0, 2, 4, 6, 8], deep=1.8)
    device(bid, 'SolarPanel', 'Tilted Solar Panel',
           'A solar panel on a stand, facing you as you place it. Makes 6 volts of direct current from light; the meter at its foot shows them.', m,
           [(CELL, 2), (IRON, 1)], boxes=[((-16, 0, -14), (16, 30, 0)), ((-16, 0, 0), (16, 20, 12))])


    # roofs: angle and height of the jam's (and the game's) roof slopes; they overlap their neighbours up the roof
    # name, text, size, slab length, sections, pivot (front edge or middle), angle, slab z range
    for suf, name, size, L, sec, piv, ang, z0 in (
            ('', 'Solar Roof', (1, 1, 1), 49, 2, (0, 23, -1.25), 37.4, -22.1),
            ('_Shallow', 'Shallow Solar Roof', (1, 1, 2), 73, 3, (0, 10, 52), 20.3, -73),
            ('_Steep', 'Steep Solar Roof', (1, 2, 1), 73, 3, (0, 11, 19), 60.8, -73)):
        m = Model('Solar_Panel_Roof' + suf, sh)
        g = m.group('Tilt', piv, ('x', ang))
        m.box('Slab', (-15.9, 0, z0), (15.9, 4, z0 + L), slab(sec, 4), parent=g, key='Roof' + suf)
        for x in (-12, 9):
            m.box('Rail', (x, -2.5, z0 + 4), (x + 3, 0, z0 + L - 5), smooth('char', 0.4), parent=g, key=f'Rail{L}', ao=False)

        def under(z):  # height of the slab's underside above z
            return piv[1] - (z - piv[2]) * math.tan(math.radians(ang))
        for k in range(size[2]):
            z = 32 * k
            post(m, z, min(under(z + 3.5), 60) if suf else 11, 3.5)
            stand(m, z, top=min(21.4, round(under(z + 3)) + 1.8), front=3)
            poles(m, z=z, back=k == 0)
        if suf == '_Steep':
            m.box('Arm', (-3.4, 12, 2.5), (3.4, 18, 16), smooth('char', 0.42))
        hb = {'': [((-16, 0, -16), (16, 32, 0)), ((-16, 0, 0), (16, 20, 16))],
              '_Shallow': [((-16, 0, -16), (16, 32, 16)), ((-16, 0, 16), (16, 20, 48))],
              '_Steep': [((-16, 0, -16), (16, 64, 0)), ((-16, 0, 0), (16, 36, 16))]}[suf]
        device('HyTech_Solar_Panel_Roof' + suf, 'SolarPanel', name,
               'A solar panel shaped like a roof tile, to build into a roof. Makes %d volts of direct current from light.'
               % (6 if sec == 2 else 9), m,
               [(CELL, 2 if sec == 2 else 3), (IRON, 1)], size=size, boxes=hb,
               params=None if sec == 2 else {'volts': 9.0, 'rInternal': 0.5})

    # the array: two large panels on a torque tube between two trestles; its cable trunks carry the ports of the lowest cells
    bid = 'HyTech_Solar_Array'
    m = Model('Solar_Array', sh)
    for x in (0, 32):
        m.box('Beam', (x - 4.5, 0, -10), (x + 4.5, 3, 42), over(SOLE, lambda c: c.bolts(2)), key='Beam')
        for z, a in ((9.6, 1), (22.4, -1)):                         # the legs lean towards the tube
            m.box('Leg', (x - 1.8, 0.6, z - 1.8), (x + 1.8, 25, z + 1.8), smooth('white', 0.54), rot=('x', 18 * a), key=f'ArrayLeg{a}')
        cylinder(m, 'Bearing', 'x', (0, 25, 16), 4.2, x - 3.6, x + 3.6, ramp='char', v=0.44, n=8)
    cylinder(m, 'Tube', 'x', (0, 25, 16), 2.6, -9, 41, ramp='steel', v=0.5, n=8)
    for z in (0, 32):
        m.box('Trunk', (-9, 11.3, z - 4.6), (41, 20.4, z + 4.4), smooth('char', 0.42), key='Trunk')
        poles(m, z=z, width=2, back=z == 0, socket_inner=4)
        m.box('Junction', (9, 9.6, z - 6), (23, 21.4, z + 5.6), enamel('beige', 0.58), key='ArrayJunction')
    g = m.group('Tilt', (16, 34, 16), ('x', 30))
    m.box('PanelW', (-31.2, -1.4, -30), (-0.5, 2, 30), slab(2, 4), parent=g, key='ArrayPanel')
    m.box('PanelE', (0.5, -1.4, -30), (31.2, 2, 30), slab(2, 4), parent=g, key='ArrayPanel')
    corners(m, -31.2, -30, 31.2, 30, -1.4, 2, g, 'ArrayCorner')
    for z in (-21, 0, 18):                                          # clamps in the gap between the two panels
        m.box('Clamp', (-2, -1.8, z), (2, 2.6, z + 3), smooth('char', 0.42), parent=g, key='ArrayClamp')
    for x in (-24, -9, 6, 21):
        m.box('Rib', (x, -3.8, -28), (x + 3, -1.2, 28), smooth('char', 0.42), parent=g, key='ArrayRib')
    # the drive that turns the tube, and the board below the front edge
    m.box('Drive', (10, 18.4, 10.6), (22, 28, 21), smooth('char', 0.46), key='Drive')
    p = Panel(m, bid, 'S', (16, 8.2, 38), 'Board')
    p.box('Desk', (-21, -5.6, -0.6), (21, 5.8, 2), enamel('beige', 0.62, frame=True))
    p.box('Back', (-19, -5, -3), (19, 5, -0.5), smooth('char', 0.4))
    p.dial(-14.6, 0.1, 4.8, 'volts', 30, 'V', z=2, marks=[0, 10, 20, 30], deep=1.8)
    p.dial(-4.4, 0.1, 4.8, 'current', 120, 'A', z=2, marks=[0, 40, 80, 120], deep=1.8)
    p.dial(5.8, 0.1, 4.8, 'drive', 1, '%', z=2, marks=[0, 0.25, 0.5, 0.75, 1], deep=1.8)
    p.lamp(15.6, 2, 'green', 'drive', 0.05, r=1.3, z=2)
    device(bid, 'SolarPanel', 'Solar Array',
           'Two large panels on a steel frame. Makes 24 volts of direct current from light, at more amps than a small panel. The board shows volts, amps and the sunlight.', m,
           [(CELL, 8), (IRON, 5), (COPPER, 2)], size=(2, 2, 2), heavy=True,
           params={'volts': 24.0, 'rInternal': 0.2},
           boxes=[((-16, 0, -14), (48, 48, 16)), ((-16, 0, 16), (48, 32, 44))])


# ==================================================================== wind
def reading_board(m, bid, y, z, volts, amps, name='Board', limits=(0.5, 0.75)):
    """The board of a wind or water machine: volts and frequency above, amps and the three lamps below. Beyond three quarters of
    the amps more load only pulls the voltage down: red. y, z: the middle of its back on a south wall."""
    p = Panel(m, bid, 'S', (0, y, z), name)
    p.box('Desk', (-10.6, -10, -0.5), (10.6, 10, 1.8), enamel('beige', 0.62, frame=False))
    p.dial(-5, 4.6, 4.8, 'volts', volts, 'V', z=1.8, marks=[0, volts / 3, volts * 2 / 3, volts], deep=2)
    p.dial(5, 4.6, 4.8, 'frequency', 60, 'Hz', z=1.8, marks=[0, 20, 40, 60], deep=2)
    p.dial(-5, -5, 4.4, 'current', amps, 'A', z=1.8, zone=(0.75, 1), marks=[0, amps / 4, amps / 2, amps * 3 / 4, amps], deep=2)
    for y0, colour, key, lo, hi in ((-2, 'green', 'drive', 0.05, None), (-5, 'amber', 'current', limits[0] * amps, limits[1] * amps), (-8, 'red', 'current', limits[1] * amps, None)):
        p.lamp(5, y0, colour, key, lo, hi, r=0.9, z=1.8)
    return p


def wind():
    white = 'white'
    bid = IDS['WIND_TURBINE']
    sh = Sheet('Wind_Turbine')
    m = Model('Wind_Turbine', sh)
    m.box('Sole', (-15, 0, -15), (15, 3.4, 15), over(SOLE, lambda c: c.bolts(3)))
    for i in range(8):                                              # the anchor bolts around the foot
        a = math.radians(45 * i + 22.5)
        x, z = 13.4 * math.sin(a), 13.4 * math.cos(a)
        m.box('Anchor', (x - 1, 3, z - 1), (x + 1, 5.4, z + 1), smooth('steel', 0.5), key='Anchor')
    y = 3.4
    for r, top, n in ((11.4, 48, 8), (9.6, 84, 12), (8.2, 119, 12)):
        cylinder(m, 'Tower', 'y', (0, 0, 0), r, y, top, ramp=white, v=0.56, n=n)
        cylinder(m, 'Joint', 'y', (0, 0, 0), r + 0.9, top - 1.4, top + 0.8, ramp='char', v=0.44, n=n)
        y = top
    for s in 'WENS':
        port(bid, s, 'cable', 11, colours=PHASES)
    reading_board(m, bid, 35.4, 11.4, 75, 160)
    m.box('Hood', (-11.4, 45.2, 10.8), (11.4, 47, 16), smooth('char', 0.44))
    d = Panel(m, bid, 135, (0, 0, 0), 'Door')                       # the way in, at the back
    d.box('Frame', (-4.6, 3, 11), (4.6, 30, 12.2), smooth('char', 0.4))
    d.box('Leaf', (-3.6, 4, 12), (3.6, 29, 13), over(enamel('beige', 0.58), lambda c: c.slots((2, 4, c.w - 4, 5), 2), lambda c: c.touched(c.w - 2, c.h / 2, 3)))
    d.handle(2, 16, 4.4, z=13, upright=True)
    # the ladder up to the nacelle
    e = Panel(m, bid, 'W', (-11.4, 0, 0), 'Ladder')
    for s in (-1, 1):
        e.box('Stile', (s * 3.6 - 0.6, 24, 1.6), (s * 3.6 + 0.6, 121, 2.8), smooth('steel', 0.46), key='Stile')
    for i in range(19):
        e.box('Rung', (-3.6, 26 + 5 * i, 1.8), (3.6, 27.2 + 5 * i, 2.6), {'ends': None, 'all': smooth('steel', 0.56)}, key='Rung')
    for y, deep in ((26, 0.4), (52, 2), (80, 2), (88, 3.6), (116, 3.6)):
        e.box('Hold', (-4, y, -deep), (4, y + 1.4, 1.8), smooth('char', 0.4), key=f'Hold{deep}')
    # the nacelle: an open bed with generator, brake disc and gearbox, one behind the other on the shaft
    cylinder(m, 'Yaw', 'y', (0, 0, 0), 9.4, 119.4, 123, ramp='char', v=0.42, n=12)
    m.box('Bed', (-9, 122.6, -15.8), (9, 126.6, 11), {'bottom': smooth('char', 0.3), 'all': plate('char', 0.42, False)})
    cylinder(m, 'Generator', 'z', (0, 133.4, 0), 8.4, -14.4, -2.4, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
    for z in (-15.8, -4.6):
        cylinder(m, f'Shield{z}', 'z', (0, 133.4, 0), 9.2, z, z + 2.6, ramp='char', v=0.44, n=12)
    cylinder(m, 'Louvre', 'z', (0, 133.4, 0), 8.7, -11.4, -6.8, paint=fins('bakelite', 0.4, 2, False, 0.2), cap=smooth('bakelite', 0.4), n=12)
    m.box('Gearbox', (-7.6, 126, 1.6), (7.6, 140.4, 10.6), over(plate('char', 0.5, False), lambda c: c.bolts(2)))
    m.box('GearLid', (-6, 140, 2.8), (6, 142, 9.4), smooth('char', 0.46))
    m.box('Brake', (4.4, 128, -2.2), (9.6, 134, 1.2), smooth('valve', 0.46))
    p = Panel(m, bid, 'U', (0, 142, 6), 'Light')                    # the obstruction light, always on
    p.lamp(0, 0, 'red', 'one', 0.5, r=1.7, z=0.6)
    m.box('Vane', (-0.6, 142, -12), (0.6, 149, -10.8), smooth('steel', 0.5))     # wind vane and cups on the generator
    m.box('Arrow', (-0.4, 147, -15.6), (0.4, 151, -11), smooth('safety', 0.52))
    r = m.group('Rotor', (0, 133, 11.2))
    cylinder(m, 'Disc', 'z', (0, 0, 0), 6.6, -12.2, -10.4, ramp='safety', v=0.52, cap=disc('safety', 0.5), n=12, parent=r)
    cylinder(m, 'Shaft', 'z', (0, 0, 0), 2, -14, 0.4, ramp='steel', v=0.5, n=8, parent=r)
    cylinder(m, 'Hub', 'z', (0, 0, 0), 6.6, 0.4, 7, ramp='char', v=0.46, n=12, parent=r)
    cylinder(m, 'Nose', 'z', (0, 0, 0), 4.4, 6.8, 9.6, ramp=white, v=0.6, n=8, parent=r)
    for i in range(3):
        b = m.group(f'Blade{i}', (0, 0, 3.8), [('y', -14), ('z', 120 * i)], parent=r)
        cylinder(m, 'Root', 'y', (0, 0, 0), 2.2, 5, 15, ramp='steel', v=0.5, n=8, parent=b)
        for name, lo, hi, d, ramp, v in (('Inner', (-3, 13), (7, 36), 1.5, white, 0.64), ('Outer', (-2.8, 35.8), (4.8, 57), 1.2, white, 0.66),
                                         ('Tip', (-2.6, 56.8), (3, 66), 0.9, 'safety', 0.55)):
            m.box(name, (*lo, -d), (*hi, d), smooth(ramp, v), parent=b, key=name)
        s = m.group(f'Stay{i}', (0, 0, 4.4), ('z', 120 * i + 60), parent=r)      # rods from blade to blade
        m.box('Rod', (-26, 14.5, -0.6 - 0.05 * i), (26, 15.7, 0.6 - 0.05 * i), smooth('steel', 0.5), parent=s, key='Rod')
    device(bid, 'WindTurbine', 'Wind Turbine',
           'Makes three-phase current of up to 60 volts from wind. Build it high up and in the open; the blades need room. The board at its foot shows volts, frequency and amps; red: more load only pulls the voltage down.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(IRON, 12), (COIL, 3), (MAGNET, 2), (PARTS, 2)], size=(1, 5, 1), heavy=True, icon='Fast', params={'phases': 3.0},
           looks=turning('Wind_Turbine/Wind_Turbine', 'Rotor', -1, 'SFX_WIND_TURBINE'), boxes=[((-10, 0, -10), (10, 143, 10))])

    bid = 'HyTech_Wind_Turbine_Small'
    sh = Sheet('Wind_Turbine_Small', DIR + 'Wind_Turbine/Wind_Turbine_Small_Texture.png')
    m = Model('Wind_Turbine_Small', sh)
    m.box('Sole', (-12, 0, -12), (12, 3.4, 12), over(SOLE, lambda c: c.bolts(3)))
    m.box('Cabinet', (-8.4, 3, -8.4), (8.4, 22, 8.4), plate('char', 0.44, True))
    m.box('Cover', (-9.2, 21.4, -9.2), (9.2, 23.4, 9.2), smooth('char', 0.4))
    for s in 'WENS':
        port(bid, s, 'cable', 8, colours=PHASES)
    cylinder(m, 'Mast', 'y', (0, 0, 0), 4.6, 23, 46, ramp=white, v=0.54, n=8)
    cylinder(m, 'Joint', 'y', (0, 0, 0), 5.8, 44.6, 47, ramp='char', v=0.44, n=8)
    cylinder(m, 'MastTop', 'y', (0, 0, 0), 3.6, 46.6, 62, ramp=white, v=0.56, n=8)
    p = Panel(m, bid, 'S', (0, 32.6, 4.4), 'Board')
    p.box('Desk', (-8.4, -8, -0.5), (8.4, 7.4, 2), enamel('beige', 0.62))
    p.dial(-3, 1, 4.9, 'volts', 30, 'V', z=2, marks=[0, 10, 20, 30], deep=2)
    for y0, colour, key, lo, hi in ((4.4, 'green', 'drive', 0.05, None), (0.8, 'amber', 'current', 20, 28), (-2.8, 'red', 'current', 28, None)):
        p.lamp(5, y0, colour, key, lo, hi, r=1, z=2)
    p.box('Plate', (-5.4, -7, 1.8), (1, -5, 2.5), smooth('brass', 0.52), ao=False)
    q = Panel(m, bid, 'N', (0, 32, -4.6), 'Fuse')                   # behind it the fuse box
    q.box('Box', (-5, -6, -0.6), (5, 6, 3.4), over(plate('char', 0.42, True), lambda c: c.touched(c.w / 2, c.h / 2, 3)))
    q.handle(0, 0, 5, z=3.4, ramp='steel', v=0.5)
    cylinder(m, 'Swivel', 'y', (0, 0, 0), 4.8, 61, 64.4, ramp='char', v=0.42, n=8)
    cylinder(m, 'Head', 'z', (0, 69, 0), 6.2, -6.6, 5, paint=enamel('beige', 0.62), cap=smooth('char', 0.4), n=8)
    cylinder(m, 'Louvre', 'z', (0, 69, 0), 6.6, -5, -0.6, paint=fins('bakelite', 0.4, 2, False, 0.2), cap=smooth('bakelite', 0.4), n=8)
    cylinder(m, 'Front', 'z', (0, 69, 0), 7, 4.4, 8.4, ramp='char', v=0.46, n=8)
    cylinder(m, 'Rear', 'z', (0, 69, 0), 5, -8.8, -6.4, ramp='char', v=0.42, n=8)
    m.box('Boom', (-1.2, 67.8, -20), (1.2, 70.2, -8.4), smooth('steel', 0.48))
    m.box('Vane', (-0.8, 61, -31), (0.8, 77, -18.4), over(enamel('safety', 0.52), lambda c: c.fill('char', 0.3, (0, 0, c.w, 3)) and None))
    r = m.group('Rotor', (0, 69, 9.2))
    cylinder(m, 'Hub', 'z', (0, 0, 0), 4.4, -0.4, 4.6, ramp='steel', v=0.5, n=8, parent=r)
    cylinder(m, 'Nose', 'z', (0, 0, 0), 2.6, 4.4, 6.6, ramp='char', v=0.4, n=8, parent=r)
    for i in range(3):
        b = m.group(f'Blade{i}', (0, 0, 2.5), [('y', -16), ('z', 120 * i)], parent=r)
        m.box('Clamp', (-1.8, 3, -1.6), (2.6, 7.4, 1.6), smooth('char', 0.42), parent=b, key='Clamp')
        m.box('Inner', (-2, 7, -1), (4, 17, 1), smooth(white, 0.62), parent=b, key='Inner')
        m.box('Outer', (-1.8, 16.8, -0.75), (2.2, 24, 0.75), smooth(white, 0.64), parent=b, key='Outer')
        m.box('Tip', (-1.7, 23.8, -0.7), (1.6, 27, 0.7), smooth('safety', 0.55), parent=b, key='Tip')
    device(bid, 'WindTurbine', 'Small Wind Turbine',
           'Makes three-phase current of up to 24 volts from wind. Its vane turns it into the wind. Build it high up and in the open. The board on its mast shows the voltage; red: too much load.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}, [(IRON, 5), (COIL, 1), (MAGNET, 1)],
           size=(1, 3, 1), heavy=True, icon='Fast', looks=turning('Wind_Turbine/Wind_Turbine_Small', 'Rotor', -1, 'SFX_WIND_TURBINE'),
           params={'volts': 24.0, 'rInternal': 0.5, 'phases': 3.0},
           boxes=[((-9, 0, -9), (9, 75, 9))])


# ==================================================================== water wheel
def water_wheel():
    """An undershot wheel of riveted steel in a flume. In front on its shaft the flat generator, behind it the hand brake; the
    board stands on the wall of the flume."""
    bid = IDS['WATER_WHEEL']
    sh = Sheet('Water_Wheel')
    m = Model('Water_Wheel', sh)
    m.box('Floor', (-15, 0.2, -9.6), (79, 1.5, 9.6), SOLE)
    w = m.group('Wheel', (32, 48, 0))
    for i in range(12):
        s = m.group(f'Segment{i}', (0, 0, 0), ('z', 30 * i), parent=w)
        for z in (-7, 5):
            m.box('Rim', (-10.2, 33, z + 0.04 * (i % 2)), (10.2, 38, z + 2 + 0.04 * (i % 2)), rows(smooth('iron', 0.54), 4, 0.14), parent=s, key='Rim')
            if i % 2 == 0:
                m.box('Spoke', (-1.8, 7, z + 0.3), (1.8, 33.4, z + 1.7), smooth('iron', 0.42), parent=s, key='Spoke')
        m.box('Paddle', (-1, 31, -5.1), (1, 40, 5.1), smooth('steel', 0.52), parent=s, key='Paddle')
        q = m.group('Lip', (0, 39.6, 0), ('z', -24), parent=s)      # the bent end of a bucket
        m.box('PaddleLip', (-0.9, -0.6, -5), (0.9, 5, 5), smooth('steel', 0.58), parent=q, key='PaddleLip')
    cylinder(m, 'Hub', 'z', (0, 0, 0), 8, -7.4, 7.4, v=0.48, n=8, parent=w)
    for z in (-7.8, 5.2):
        cylinder(m, f'HubDisc{z}', 'z', (0, 0, 0), 11, z, z + 2.6, v=0.54, cap=disc('iron', 0.54), n=12, parent=w)
    for s, side in ((-1, 'N'), (1, 'S')):
        def zz(a, b):
            return (a, b) if s > 0 else (-b, -a)
        a, b = zz(9.5, 13.5)
        m.box('Wall', (-15.5, 0, a), (79.5, 22, b), plate('iron', 0.52, True, margin=3), key='Wall' + side)
        a, b = zz(8.9, 14.1)
        m.box('Coping', (-15.8, 21.6, a), (79.8, 24, b), smooth('iron', 0.46), key='Coping')
        for i in range(3):
            outlet(m, bid, side, at=(32 * i, 16, 0), inner=13, colours=PHASES)
        for x in (14, 46):                                          # stiffeners between the sockets
            a, b = zz(13.3, 14.6)
            m.box('Stiffener', (x, 1, a), (x + 4, 22, b), smooth('iron', 0.46), key='Stiffener' + side)
        for t in (-1, 1):                                           # the frame that holds the shaft
            a, b = zz(9.7 + 0.1 * t, 12.7 + 0.1 * t)
            m.box('Leg', (32 + t * 11.5 - 3, 20, a), (32 + t * 11.5 + 3, 50, b), smooth('char', 0.42), rot=('z', 30 * t), key=f'Leg{side}{t}')
    m.box('BearingN', (24.6, 40.6, -13), (39.4, 55.4, -8.4), over(plate('char', 0.44, False), lambda c: c.bolts(2)))
    cylinder(m, 'BearingS', 'z', (32, 48, 0), 9, 8.4, 11, ramp='char', v=0.42, n=8)
    # the generator: a wide flat drum, louvres around its middle
    cylinder(m, 'Generator', 'z', (32, 48, 0), 15, 10.4, 15, paint=enamel('beige', 0.6), cap=disc('beige', 0.62), n=12)
    cylinder(m, 'Louvre', 'z', (32, 48, 0), 15.5, 11.4, 13.6, paint=smooth('bakelite', 0.36), cap=smooth('bakelite', 0.36), n=12)
    cylinder(m, 'Ring', 'z', (32, 48, 0), 10, 14.6, 15.5, ramp='bakelite', v=0.4, cap=disc('bakelite', 0.42), n=12)
    cylinder(m, 'Cover', 'z', (32, 48, 0), 5, 15.2, 16, ramp='steel', v=0.5, cap=disc('steel', 0.5), n=8)
    eye(m, (32, 62.4, 12.7))
    conduit(m, [(32, 34, 13), (32, 25, 13)], 1.3, 'char', 0.38, 'Lead')
    b = Panel(m, bid, 'N', (32, 48, -13), 'Brake')                  # the hand brake
    b.round('Axle', 0, 0, 1.6, -0.3, 2.4, 'steel', 0.5)
    for a in (0, 60, 120):
        b.box('Spoke', (-7, -0.8, 1 + 0.05 * a / 60), (7, 0.8, 2 + 0.05 * a / 60), smooth('valve', 0.42), rot=('z', a), key='BrakeSpoke')
    for i in range(8):
        a = math.radians(45 * i)
        x, y = 7 * math.sin(a), 7 * math.cos(a)
        b.box('BrakeRim', (x - 3, y - 0.9, 0.7), (x + 3, y + 0.9, 2.5), smooth('valve', 0.48), rot=('z', -45 * i), key='BrakeRim')
    # the board on two posts
    for x in (-10.6, 8):
        m.box('BoardPost', (x, 23.6, 9.4), (x + 2.6, 42, 11.6), smooth('char', 0.42), key='BoardPost')
    p = reading_board(m, bid, 36.4, 11.4, 36, 80)
    p.box('Hood', (-11.4, 9.6, -2.4), (11.4, 11.4, 4.2), smooth('char', 0.44))
    p.box('Rear', (-9.6, -9, -2), (9.6, 9.4, -0.5), smooth('char', 0.4))
    device(bid, 'WaterWheel', 'Water Wheel',
           'Makes three-phase current of up to 30 volts from flowing water. Stand its lower third in a stream. The board shows volts, frequency and amps; red: more load only pulls the voltage down.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(IRON, 10), (COIL, 2), (MAGNET, 2), (PARTS, 1)], size=(3, 3, 1), heavy=True, icon='Fast', params={'phases': 3.0},
           looks=turning('Water_Wheel/Water_Wheel', 'Wheel', -1, 'SFX_WATER_WHEEL'),
           boxes=[((-16, 0, -14), (80, 64, 14)), ((0, 64, -9), (64, 93, 9))])


# ==================================================================== heat
def thermal():
    """Thermoelectric: a cast hearth below, the modules behind the enamelled band, a round finned cooler on top."""
    bid = IDS['THERMAL_GENERATOR']
    sh = Sheet('Thermal_Generator')
    ms = {}

    def grate(c):                                                   # cast bars; between them one sees the hot plate
        smooth('char', 0.4)(c)
        n = (c.w - 4) // 3
        for i in range(n):
            c.hole(((c.w - 3 * n + 1) // 2 + 3 * i, 2, 2, c.h - 3))
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = ms[look] = Model('Thermal_Generator' + ('_On' if hot else ''), sh)
        m.box('Foot', (-13, 0, -13), (13, 3, 13), over(SOLE, lambda c: c.bolts(3)))
        m.box('Hot', (-11, 3, -11), (11, 9, 11), {'top': None, 'bottom': None, 'all': light('fire', 0.6) if hot else smooth('char', 0.12)}, shade='fullbright' if hot else 'flat', key='Hot' + look, ao=not hot)
        m.box('Hearth', (-12, 3, -12), (12, 9.4, 12), {'top': None, 'bottom': None, 'all': grate}, ao=False).double = True
        m.box('Spreader', (-12.8, 9.2, -12.8), (12.8, 11.4, 12.8), smooth('char', 0.46))
        m.box('Body', (-10, 11, -10), (10, 21, 10), {'top': None, 'bottom': None, 'all': enamel('beige', 0.6)})
        p = Panel(m, bid, 'S', (0, 16.2, 10))
        p.dial(-4.8, 0, 4.6, 'volts', 30, 'V', z=0, marks=[0, 10, 20, 30], deep=2)
        p.dial(4.8, 0, 4.6, 'drive', 1, '%', z=0, zone=(0.88, 1), marks=[0, 0.25, 0.5, 0.75, 1], deep=2)
        for x in (-8.9, 8.9):
            for y in (-3.6, 3.6):
                p.box('Bolt', (x - 0.6, y - 0.6, -0.3), (x + 0.6, y + 0.6, 0.6), smooth('steel', 0.5), key='Bolt', ao=False)
        for i, (r, y) in enumerate(((13, 20.9), (13, 23.7), (12, 26.5), (10, 29.3))):
            cylinder(m, f'Fin{i}', 'y', (0, 0, 0), r, y, y + 1.3, ramp='char', v=0.5, cap=disc('char', 0.46), n=12)
        cylinder(m, 'Core', 'y', (0, 0, 0), 7, 20.6, 31.4, ramp='char', v=0.26, cap=disc('char', 0.42), n=8)
        eye(m, (0, 30.4, 0))
        poles(m, inner=9.4)
    device(bid, 'ThermalGenerator', 'Thermal Generator',
           'Turns heat into up to 24 volts of direct current. Put it next to lava or fire. Its dials show the voltage and how much heat it gets.', ms,
           [(COPPER, 4), (IRON, 3), (SILVER, 1), (CIRCUIT, 1)], heavy=True, looks={'On': {'light': '#a51'}})


# ==================================================================== the generator set
def combustion():
    """A diesel set on its fuel tank, left to right: alternator, coupling, engine with four cylinders, radiator with the fan. The two
    boards sit in the front of the tank between the cable sockets."""
    bid = IDS['COMBUSTION_GENERATOR']
    sh = Sheet('Combustion_Generator', max_width=384)
    ms = {}
    Y, Z = 41.5, 16
    for look in ('Off', 'On'):
        m = ms[look] = Model('Combustion_Generator' + ('_On' if look == 'On' else ''), sh)
        m.box('Sole', (-14, 0, -12), (78, 3, 44), SOLE)
        m.box('Bed', (-11, 3, -10.4), (75, 25, 42.4), {'bottom': None, 'top': None, 'all': plate('char', 0.45, True, True, margin=3)})
        m.box('Deck', (-12, 24.6, -11.4), (76, 27, 43.4), rows(plate('char', 0.42, False), 0, 0.09))
        for z in (0, 32):
            outlet(m, bid, 'W', at=(0, 16, z), inner=10.6, colours=PHASES)
            outlet(m, bid, 'E', at=(64, 16, z), inner=10.6, colours=PHASES)
        for x in (0, 32, 64):
            outlet(m, bid, 'N', at=(x, 16, 0), inner=10, colours=PHASES)
            outlet(m, bid, 'S', at=(x, 16, 32), inner=10, colours=PHASES)
        # the alternator
        cylinder(m, 'Stator', 'x', (0, Y, Z), 13.4, -7, 15, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
        for x in (-10, 13):
            cylinder(m, f'Shield{x}', 'x', (0, Y, Z), 14.4, x, x + 3.6, ramp='char', v=0.44, n=12)
        for x in (-4.6, 6):
            cylinder(m, f'Louvre{x}', 'x', (0, Y, Z), 13.9, x, x + 5, paint=fins('bakelite', 0.4, 2, True, 0.2), cap=smooth('bakelite', 0.4), n=12)
        cylinder(m, 'Exciter', 'x', (0, Y, Z), 7, -13.4, -9.6, ramp='bakelite', v=0.44, n=8)
        m.box('Saddle', (-6, 26.5, Z - 11), (12, 32, Z + 11), smooth('char', 0.4))
        eye(m, (3.2, 54.4, Z))
        # the coupling under its guard
        m.box('Guard', (16.4, 27, Z - 8), (22.4, 48, Z + 8), plate('safety', 0.52, True))
        # the engine: crankcase with inspection covers, four heads with rocker covers, valves, injection
        m.box('Crankcase', (22, 27, Z - 9.6), (58, 42, Z + 9.6), plate('char', 0.5, False))
        m.box('Joint', (21.6, 41.4, Z - 10.4), (58.4, 43.4, Z + 10.4), smooth('char', 0.42))
        for i in range(4):
            x = 23 + 8.8 * i
            m.box('Cylinder', (x, 43, Z - 6.6), (x + 7.4, 50, Z + 6.6), fins('char', 0.5, 3, False), key='Cylinder')
            m.box('Head', (x + 0.4, 49.8, Z - 7.2), (x + 7, 52, Z + 7.2), smooth('steel', 0.5), key='Head')
            m.box('Rocker', (x + 1.2, 51.8, Z - 5.4), (x + 6.2, 54.4, Z + 5.4), smooth('beige', 0.58), key='Rocker')
            m.box('Pipe', (x + 3, 38.4, Z + 11.4), (x + 4.2, 50.8, Z + 12.6), smooth('copper', 0.44), key='InjectorPipe')
            m.box('PipeEnd', (x + 3.1, 49.8, Z + 6.8), (x + 4.1, 51, Z + 12.4), smooth('copper', 0.46), key='InjectorPipeEnd')
            m.box('Port', (x + 2, 45, Z - 11), (x + 5.4, 48.6, Z - 6.2), smooth('steel', 0.4), key='ExhaustPort')
            f = Panel(m, bid, 'S', (x + 3.7, 33, Z + 9.6), 'Hatch')
            f.round('Cover', 0, 0, 3.4, -0.4, 1.2, 'char', 0.44, cap=disc('char', 0.48))
            f.round('Nut', 0, 0, 0.9, 1, 2, 'steel', 0.55)
        m.box('Pump', (30, 34.8, Z + 9.4), (53, 38.8, Z + 13.6), over(smooth('steel', 0.46), lambda c: c.bolts(1)))
        # behind: the exhaust, with a silencer along the engine and its pipe up
        m.box('Manifold', (24, 43.8, Z - 15), (58, 49.4, Z - 10.6), smooth('char', 0.36))
        cylinder(m, 'Silencer', 'x', (0, 33.6, Z - 15.4), 5, 24, 52, ramp='steel', v=0.4, cap=disc('steel', 0.42), n=8)
        m.box('Down', (52, 31.8, Z - 17), (55.6, 45, Z - 13.4), smooth('char', 0.36))
        cylinder(m, 'Exhaust', 'y', (20, 0, Z - 15.4), 2.8, 31, 61, ramp='char', v=0.4, cap=smooth('char', 0.1), n=8)
        m.box('Elbow', (20, 31.4, Z - 17.6), (25, 35.8, Z - 13.2), smooth('char', 0.38))
        # the radiator: water, blue; its fan looks out to the right
        m.box('Core', (63, 28, Z - 17), (71, 53, Z + 17), {'left': fins('iron', 0.4, 2, True), 'right': fins('iron', 0.36, 2, True), 'all': smooth('iron', 0.5)})
        m.box('Tank', (62, 52, Z - 18), (72, 57, Z + 18), smooth('iron', 0.54))
        m.box('TankLow', (62, 26.8, Z - 18), (72, 30, Z + 18), smooth('iron', 0.46))
        for z in (Z - 18.4, Z + 15.4):
            m.box('Frame', (61.8, 27, z), (72.2, 56, z + 3), smooth('iron', 0.46), key='Frame')
        cylinder(m, 'RadiatorCap', 'y', (67, 0, Z - 9), 2.4, 56.8, 59.4, ramp='brass', v=0.46, cap=disc('brass', 0.5), n=8)
        m.box('HoseTop', (57, 46.6, Z + 1), (63, 50.4, Z + 5), smooth('bakelite', 0.4))
        m.box('HoseLow', (57.6, 30.6, Z - 5), (63, 34.4, Z - 1), smooth('bakelite', 0.4))
        cylinder(m, 'Ring', 'x', (0, Y, Z), 12.4, 70.6, 76, ramp='char', v=0.42, cap=smooth('char', 0.14), n=12)
        f = m.group('Fan', (76.6, Y, Z))
        for i in range(3):
            m.box('FanBlade', (-0.5 - 0.05 * i, -10.8, -1.8), (0.5 + 0.05 * i, 10.8, 1.8), smooth('safety', 0.5), parent=f, rot=('x', 60 * i), key='FanBlade')
        m.box('FanHub', (-0.8, -2.5, -2.5), (1, 2.5, 2.5), smooth('char', 0.42), parent=f)
        # air filter over the coupling, filler neck of the tank
        cylinder(m, 'Filter', 'y', (19.4, 0, Z), 5.4, 48, 57, paint=fins('steel', 0.46, 3, False), cap=disc('steel', 0.5), n=8)
        cylinder(m, 'Filler', 'y', (46, 0, 38), 3.4, 26.6, 29.6, ramp='char', v=0.42, n=8)
        cylinder(m, 'FuelCap', 'y', (46, 0, 38), 4, 29.2, 31.6, ramp='brass', v=0.46, cap=disc('brass', 0.5), n=8)
        m.box('CapGrip', (43, 31.2, 37.2), (49, 32.6, 38.8), smooth('brass', 0.4))
        # the operating place
        p = Panel(m, bid, 'S', (16, 14.4, 42.4), 'Board')
        p.box('Desk', (-10.4, -9.6, -0.5), (10.4, 9.8, 1.4), enamel('beige', 0.62))
        p.dial(-5, 4, 4.8, 'volts', 150, 'V', z=1.4, marks=[0, 50, 100, 150], zone=(0.88, 1), deep=1.8)
        p.dial(5, 4, 4.8, 'frequency', 60, 'Hz', z=1.4, marks=[0, 20, 40, 60], deep=1.8)
        for x, colour, key, lo, hi in ((-7.4, 'green', 'load', 0.0001, 0.8), (-3.6, 'amber', 'load', 0.8, 0.95), (0.2, 'red', 'load', 0.95, None)):
            p.lamp(x, -5, colour, key, lo, hi, r=1, z=1.4)
        p.knob(6.4, -5, 2.4, z=1.4)
        q = Panel(m, bid, 'S', (48, 14.4, 42.4), 'Fuel')
        q.box('Desk', (-10.4, -9.6, -0.5), (10.4, 9.8, 1.4), enamel('beige', 0.6))
        q.dial(-5, 4, 4.8, 'fuel', 1, 'E-F', z=1.4, marks=[0, 0.25, 0.5, 0.75, 1], zone=(0, 0.15), deep=1.8)
        q.dial(5, 4, 4.8, 'load', 1, 'kW', z=1.4, marks=[0, 0.25, 0.5, 0.75, 1], zone=(0.9, 1), deep=1.8)
        q.text(0, -5.4, 'DIESEL', z=1.4)
        warning(m, (16, 15, -10.4), 15, 'back')
        r = Panel(m, bid, 'N', (48, 14.5, -10.4), 'Drain')
        r.box('Hatch', (-9, -8, -0.4), (9, 7.6, 1.2), over(plate('char', 0.4, False), lambda c: c.bolts(1)))
        r.handle(0, 0, 7, z=1.2)
    a = Animation(DIR + 'Combustion_Generator/Combustion_Generator_Run.blockyanim', spin('Fan', 'x', 1, 60))
    device(bid, 'CombustionGenerator', 'Generator Set',
           'A diesel engine with a three-phase generator of 120 volts. Use it with fuel in your hand to refill it. The boards show volts, frequency, load and the fuel that is left.', ms,
           [(IRON, 14), (COPPER, 4), (COIL, 4), (MAGNET, 3), (PARTS, 3)], size=(3, 2, 2), heavy=True, params={'phases': 3.0},
           looks={'Off': {'anim': a, 'speed': 0.0}, 'On': {'anim': a, 'speed': 2.0, 'light': '#c72'}},
           boxes=[((-14, 0, -12), (78, 57, 44))])


# ==================================================================== hand crank
def crank():
    """A field dynamo: a bakelite case with a cast gear housing in front, on top the board with its two instruments."""
    bid = IDS['HAND_CRANK']
    sh = Sheet('Hand_Crank')
    m = Model('Hand_Crank', sh)
    m.box('Base', (-12, 0, -11), (12, 3, 9), over(SOLE, lambda c: c.bolts(2)))
    m.box('Case', (-10, 3, -10), (10, 21, 4), over(smooth('bakelite', 0.4), lambda c: c.touched(c.w / 2, 3)))
    for x in (-10.7, 8.5):                                          # steel angles at the corners
        for z in (-10.7, 2.4):
            m.box('Corner', (x, 2.8, z), (x + 2.2, 21.4, z + 2.2), smooth('steel', 0.44), key='Corner')
    m.box('Lid', (-11.4, 21, -11), (11.4, 24, 5.2), enamel('beige', 0.6))
    p = Panel(m, bid, 'U', (0, 24, -3), 'Top')
    p.dial(-5.2, 0.6, 4.9, 'volts', 15, 'V', z=0, marks=[0, 5, 10, 15], deep=1.8, numbers=False)
    p.dial(5.2, 0.6, 4.9, 'fuel', 1, 's', z=0, marks=[0, 0.25, 0.5, 0.75, 1], deep=1.8, numbers=False)
    p.lamp(0, -5.6, 'green', 'volts', 1, r=1.1, z=0)
    # the gears: the big wheel sits on the crank, the small one on the dynamo beside it
    cylinder(m, 'Gearing', 'z', (0, 13, 0), 9.4, 3.6, 7.6, ramp='char', v=0.5, cap=disc('char', 0.5), n=12)
    cylinder(m, 'Rim', 'z', (0, 13, 0), 10.2, 5, 6.4, ramp='char', v=0.42, n=12)
    for i in range(6):
        a = math.radians(60 * i + 30)
        x, y = 7.9 * math.sin(a), 13 + 7.9 * math.cos(a)
        m.box('Bolt', (x - 0.8, y - 0.8, 7), (x + 0.8, y + 0.8, 8.4), smooth('steel', 0.52), key='Bolt')
    m.box('Cup', (-1.3, 21.6, 5.2), (1.3, 24.6, 7.6), smooth('brass', 0.5))      # the oil cup above the shaft
    poles(m, inner=9.6)
    g = m.group('Crank', (0, 13, 7.6))
    cylinder(m, 'Boss', 'z', (0, 0, 0), 3.2, 0, 3, ramp='steel', v=0.52, n=8, parent=g)
    m.box('Arm', (-1.7, -3.4, 1.2), (1.7, 11.4, 3.2), smooth('steel', 0.56), parent=g)
    cylinder(m, 'Pin', 'z', (0, 9.6, 0), 1.1, 3, 8.8, ramp='steel', v=0.5, n=8, parent=g)
    cylinder(m, 'Handle', 'z', (0, 9.6, 0), 2.1, 3.6, 8.2, ramp='safety', v=0.52, cap=smooth('safety', 0.55), n=8, parent=g)
    a = Animation(DIR + 'Hand_Crank/Hand_Crank_Turn.blockyanim', spin('Crank', 'z', -1, 60))
    device(bid, 'HandCrank', 'Hand Crank',
           'Use it to wind it up. It makes 12 volts of direct current until it runs down; the right dial on top shows how long it still turns.', {'Off': m, 'On': m},
           [(IRON, 2), (COIL, 1), (MAGNET, 1)], looks={'Off': {'anim': a, 'speed': 0.0}, 'On': {'anim': a, 'speed': 1.0, 'sound': IDS['SFX_CRANK']}},
           boxes=[((-16, 0, -13), (16, 28, 13))])


# ==================================================================== storage
def battery():
    """An accumulator of three hard-rubber cells in a steel tray: lead bridges and filler plugs on top, in front the board with a
    voltmeter and five lamps for the charge."""
    bid = IDS['BATTERY']
    sh = Sheet('Battery')
    m = Model('Battery', sh)
    m.box('Tray', (-13.4, 0, -10), (13.4, 3.4, 10.4), over(SOLE, lambda c: c.bolts(2)))
    for i in range(3):
        x = -12 + 8.1 * i
        m.box('Cell', (x, 3, -9), (x + 7.8, 21, 8), smooth('bakelite', 0.38), key='Cell')
        m.box('CellLid', (x + 0.2, 20.6, -8.8), (x + 7.6, 23, 7.8), smooth('char', 0.44), key='CellLid')
        for z in (-3.6, 3.4):
            cylinder(m, 'Plug', 'y', (x + 3.9, 0, z), 1.8, 22.8, 25, ramp='ceramic', v=0.6, cap=disc('ceramic', 0.66), n=8)
    for x, z in ((-7.4, -7.4), (0.7, 5.6)):                         # the bridges from cell to cell
        m.box('Bridge', (x, 22.8, z), (x + 6.8, 24.6, z + 2.4), smooth('copper', 0.42), key='Bridge')
    m.box('Hoop', (-12.8, 16.4, -9.8), (12.8, 18.6, -8.4), smooth('steel', 0.46))
    for s, pole in ((-1, 'blue'), (1, 'valve')):                    # from each stud up to its end cell
        for part, lo, hi, v in (('Riser', (12.2, 9, -3), (13.6, 26.4, 3), 0.5), ('Lug', (6.6, 24.4, -2.4), (13.8, 26.8, 2.4), 0.53)):
            a, b = sorted((s * lo[0], s * hi[0]))
            m.box(part + pole, (a, *lo[1:]), (b, *hi[1:]), smooth(pole, v), key=part + pole)
        x = s * 8.9
        m.box('Post' + pole, (x - 1.5, 22.6, -1.5), (x + 1.5, 28, 1.5), smooth('copper', 0.5), key='Post')
    p = Panel(m, bid, 'S', (0, 12.2, 8))
    p.box('Board', (-11.6, -7.6, -0.5), (11.6, 8.2, 1.8), enamel('beige', 0.62))
    p.dial(-4.6, 0.3, 6, 'volts', 16, 'V', z=1.8, marks=[0, 4, 8, 12, 16], numbers=False, deep=2)
    p.box('ChargeFrame', (3.2, -6.4, 1.6), (10.4, 7, 2.5), smooth('char', 0.24))
    for i, (colour, lo) in enumerate((('red', 0.02), ('amber', 0.2), ('green', 0.4), ('green', 0.6), ('green', 0.8))):
        p.bar(6.8, -4.8 + 2.55 * i, 5.4, 2, colour, 'soc', lo, z=2.5)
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
    m.box('Sole', (-14.5, 0, -12.5), (46.5, 4, 13), SOLE)
    m.box('Cabinet', (-13.5, 4, -11.5), (45.5, 53, 10), {'back': plate('char', 0.42), 'all': enamel('beige', 0.58)})
    m.box('Head', (-14.6, 52, -12.4), (46.6, 56, 12.4), smooth('char', 0.44))
    for x in (-14.6, 14.2, 43):                                  # the frame between the drawers
        m.box('Post', (x, 3.8, 8.5), (x + 3.6, 53, 12.6), smooth('char', 0.42), key='Post')
    p = Panel(m, bid, 'S', (16, 0, 10), 'Front')
    for col, x in enumerate((-14.4, 14.4)):
        for row in range(3):                                    # a module: louvres, two terminals with a copper strap, a grip at each end
            y = 5 + 10.8 * row

            def face(c):
                enamel('beige', 0.62)(c)
                c.touched(3, c.h / 2, 4).touched(c.w - 3, c.h / 2, 4).bolts(1)
            p.box('Module', (x - 12.4, y, 0), (x + 12.4, y + 10, 2.4), face, key=f'Module{(col + row) % 3}')
            for s in (-1, 1):
                p.handle(x + s * 10.6, y + 5, 7.6, z=2.4, ramp='steel', v=0.44, upright=True)
            p.grille(x - 8.4, y + 1.6, x - 0.6, y + 8.4, z=2.4)
            for s, pole in ((-1, 'blue'), (1, 'valve')):
                p.round(f'Pole{pole}', x + 4.4 + 2.5 * s, y + 6.2, 1.7, 2, 4, pole, 0.5)
                p.round('Nut', x + 4.4 + 2.5 * s, y + 6.2, 0.9, 3.6, 5, 'copper', 0.64)
            p.box('Number', (x + 1.8, y + 1, 2.2), (x + 7, y + 3.4, 2.8), smooth('brass', 0.56), key='Number', ao=False)
    p.box('Board', (-12.4 - 14.4, 38, 0), (26.8, 51.4, 2.2), smooth('bakelite', 0.34))
    p.dial(-20, 44.7, 6.2, 'volts', 40, 'V', z=2.2, marks=[0, 10, 20, 30, 40], numbers=False)
    p.dial(20, 44.7, 6.2, 'current', 160, 'A', z=2.2, marks=[0, 40, 80, 120, 160], zone=(0.75, 1), numbers=False)
    p.box('ChargeFrame', (-12.6, 41, 2), (12.6, 50, 3), smooth('char', 0.24))
    for i in range(10):
        colour = 'red' if i < 2 else 'amber' if i < 4 else 'green'
        p.bar(-10.8 + 2.4 * i, 45.5, 2, 6.6, colour, 'soc', 0.02 if i == 0 else 0.1 * i + 0.005, z=3)
    # on top: the bus bars, minus to the west, plus to the east
    for s, pole, x in ((-1, 'blue', 1), (1, 'valve', 31)):
        for z in (-6, 6):
            cylinder(m, 'Insulator', 'y', (x, 0, z), 3, 56, 57.6, ramp='ceramic', v=0.66)
            cylinder(m, 'InsulatorTop', 'y', (x, 0, z), 2.2, 57.4, 60, ramp='ceramic', v=0.72)
        m.box('Bus' + pole, (x - 3, 59.6, -8.4), (x + 3, 62, 8.4), smooth('copper', 0.42), key='Bus' + pole)
        m.box('Link' + pole, (-13 if s < 0 else x, 59.8, -2.4), (x if s < 0 else 45, 61.7, 2.4), smooth('copper', 0.42), key='Link' + pole)
        a = -13.4 if s < 0 else 41.6
        m.box('Riser' + pole, (-16 + 1.8 if s < 0 else 45.4, 18, -3), (-13.2 if s < 0 else 46.2 + 0.4, 61, 3), smooth(pole, 0.5), key='Riser' + pole)
        m.box('Lug' + pole, (-14.2 if s < 0 else a, 59.2, -3), (a + 3 if s < 0 else 46.6, 62, 3), smooth(pole, 0.52), key='Lug' + pole)
    q = Panel(m, bid, 'U', (16, 56, 0), 'Roof')
    q.grille(-7, -8, 7, 8, vertical=True)
    poles(m, inner=11.4, width=2, socket_inner=11)
    warning(m, (16, 37, -11.9), 17, 'back')
    device('HyTech_Battery_Large', 'Battery', 'Large Battery',
           'A cabinet with six modules of large cells. Gives 24 volts of direct current and holds much more than a battery. Too much current makes it explode.',
           m, [(COPPER, 6), (IRON, 5), (SILVER, 2), (SAP, 6)], size=(2, 2, 1), heavy=True,
           params={'emptyVolts': 22.0, 'fullVolts': 26.0, 'capacity': 144000.0, 'maxCurrent': 120.0},
           boxes=[((-16, 0, -13), (48, 61, 13))])


def capacitor():
    """A power capacitor: an enamelled tank full of oil and foil with two porcelain bushings, copper straps down to the studs."""
    bid = IDS['CAPACITOR']
    sh = Sheet('Capacitor')
    m = Model('Capacitor', sh)
    m.box('Base', (-11.6, 0, -9.6), (11.6, 3, 10), over(SOLE, lambda c: c.bolts(2)))
    m.box('Tank', (-10.4, 3, -8.6), (10.4, 19, 7.6), enamel('beige', 0.58))
    m.box('Cover', (-11.2, 18.4, -9.4), (11.2, 20.6, 8.4), smooth('char', 0.44))
    for s, pole in ((-1, 'blue'), (1, 'valve')):
        x = 6 * s
        for i, (r, y0, y1) in enumerate(((3, 20.2, 21.8), (2, 21.5, 23), (3.4, 22.8, 24.4), (2, 24.1, 25.6), (2.9, 25.4, 27))):
            cylinder(m, f'Shed{i}', 'y', (x, 0, -0.5), r, y0, y1, ramp='ceramic', v=0.64 + 0.02 * (i % 2 == 0), cap=disc('ceramic', 0.7), n=8)
        m.box('Stem', (x - 1, 26.6, -1.5), (x + 1, 30, 0.5), smooth('copper', 0.5), key='Stem')
        a, b = sorted((s * 4.4, s * 13.6))
        m.box('Strap' + pole, (a, 27, -2.6), (b, 28.8, 1.6), smooth('copper', 0.42), key='Strap')
        a, b = sorted((s * 12, s * 13.8))
        m.box('Riser' + pole, (a, 9, -3), (b, 29, 3), smooth(pole, 0.5), key='Riser' + pole)
    q = Panel(m, bid, 'U', (0, 20.6, -0.5), 'Roof')                 # the filler plug between the bushings
    q.round('Filler', 0, 0, 1.9, -0.4, 1.8, 'steel', 0.5)
    p = Panel(m, bid, 'S', (0, 11, 7.6))
    p.dial(-2.8, 0, 6.6, 'volts', 300, 'V', z=0, zone=(0.9, 1), marks=[0, 100, 200, 300], numbers=False)
    p.lamp(7, 3.4, 'amber', 'volts', 5, r=1.3)
    p.lamp(7, -2, 'red', 'volts', 270, r=1.3)
    poles(m, inner=10.2, socket_inner=8.2)
    device(bid, 'Capacitor', 'Capacitor',
           'Stores a little charge and gives it back at once. The amber lamp warns that it is charged; more than 300 volts burn it out.', m,
           [(SILVER, 1), (COPPER, 1), (IRON, 1), (SAP, 1)], boxes=[((-16, 0, -13), (16, 30, 11))])


# ==================================================================== fuel
def canister():
    """A jerrycan: red lead, the pressed cross on both sides, three handles, a brass cap and a yellow label with a flame."""
    sh = Sheet('Gasoline_Canister', 'Items/HyTech/Gasoline_Canister_Texture.png')
    m = Model('Gasoline_Canister', sh)

    def label(c):
        smooth('safety', 0.56)(c)
        c.glyph('flame', (c.w - 5) // 2, (c.h - 6) // 2, 'char', 0.2)
    m.box('Body', (-9, 0, -4.5), (9, 21, 4.5), smooth('valve', 0.42))
    m.box('Seam', (-9.6, 1, -0.7), (9.6, 21.6, 0.7), smooth('valve', 0.32))
    for s in (-1, 1):                                               # the pressed cross and its frame
        for t in (-1, 1):
            m.box('Rib', (-9.6, 9.6 + 0.0, s * 4.6 - 0.5 - 0.04 * t), (9.6, 11.4, s * 4.6 + 0.5 - 0.04 * t), smooth('valve', 0.52), rot=('z', 52 * t), key='Rib')
        for y in (1.6, 17.8):
            m.box('RibFlat', (-7, y, s * 4.6 - 0.4), (7, y + 1.6, s * 4.6 + 0.4), smooth('valve', 0.5), key='RibFlat')
    m.box('Shoulder', (-8, 20.8, -3.5), (8, 23, 3.5), smooth('valve', 0.44))
    for s in (-1, 1):
        m.box('Label', *(((-4, 6.5, 4.4), (4, 14.5, 5.6)) if s > 0 else ((-4, 6.5, -5.6), (4, 14.5, -4.4))), {'front' if s > 0 else 'back': label, 'all': smooth('safety', 0.5)}, key=f'Label{s}')
    for z in (-3.1, -0.7, 1.7):
        m.box('Handle', (-7, 25.6, z), (3, 27.2, z + 1.4), smooth('char', 0.44), key='Handle')
    for x in (-7, 1.4):
        m.box('Bracket', (x, 22.6, -3.2), (x + 1.6, 26, 3.2), smooth('char', 0.42), key='Bracket')
    cylinder(m, 'Spout', 'y', (6, 0, 0), 2.2, 22.8, 25, ramp='steel', v=0.5, n=8)
    cylinder(m, 'Cap', 'y', (6, 0, 0), 2.8, 24.8, 27.4, ramp='brass', v=0.48, cap=disc('brass', 0.54), n=8)
    m.box('Lever', (4.4, 27.2, -0.8), (9.4, 28.4, 0.8), smooth('steel', 0.52))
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
