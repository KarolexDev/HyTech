"""Power: everything that makes or stores electricity: solar panels, wind and water machines, heat and fuel, batteries.

Style: STYLE.md. Ports as in emit.PORTS: two-pole devices have a wire terminal west (minus, blue) and east (plus, red)
and a cable socket on the back; wind turbines, the water wheel and the generator set have three-phase cable sockets.
The gasoline canister, their fuel, is here too."""
import math

import numpy as np

from .emit import CELL, CHARCOAL, CIRCUIT, COIL, COPPER, IDS, IRON, MAGNET, PARTS, SAP, SILVER, Animation, device, item
from .kit import Model, Sheet, spin
from .paint import RAMP_IDS, enamel, fins, light, plate, smooth
from .parts import Panel, cable_socket, cylinder, lamp, spinning, terminal, warning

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
    return {'top': cells(sections, across), 'bottom': smooth('steel', 0.36), 'side': smooth('steel', 0.52)}


def stand(m, z=0, top=21.4, front=8.5, width=8.5):
    """The junction box of a panel on its post: all solar panels have it, at the height of the ports."""
    m.box('Junction', (-width, 10, z - 8.5), (width, top, z + front), smooth('char', 0.42), key=f'Junction{top:.1f}_{front}')


def solar():
    sh = Sheet('Solar')

    def post(m, z, top, half=3.5):
        m.box('Foot', (-9, 0, z - 9), (9, 2.4, z + 9), SOLE, key='Foot')
        m.box('Post', (-half, 2, z - half), (half, top, z + half), smooth('iron', 0.5), key=f'Post{top:.1f}')

    m = Model('Solar_Panel', sh)
    post(m, 0, 10.5)
    stand(m)
    poles(m)
    m.box('Slab', (-15.5, 21, -15.5), (15.5, 25, 15.5), slab(1, 4))
    device(IDS['SOLAR_PANEL'], 'SolarPanel', 'Solar Panel',
           'Makes 6 volts of direct current from light on its glass. Chain panels west to east for more voltage.', m,
           [(CELL, 2), (IRON, 1)], boxes=[((-16, 0, -16), (16, 25, 16))])

    m = Model('Solar_Panel_Tilted', sh)
    post(m, 0, 10.5)
    stand(m, top=19, front=3.7)
    poles(m)
    g = m.group('Tilt', (0, 23.4, 0), ('x', 30))
    m.box('Slab', (-15.5, -2, -13), (15.5, 2, 13), slab(1, 4), parent=g, key='TiltedSlab')
    for x in (-9, 6):
        m.box('Rail', (x, -4, -10), (x + 3, -2, 10), smooth('char', 0.4), parent=g, key='TiltedRail')
    device('HyTech_Solar_Panel_Tilted', 'SolarPanel', 'Tilted Solar Panel',
           'A solar panel on a stand, facing you as you place it. Makes 6 volts of direct current from light.', m,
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
            m.box('Arm', (-3.4, 12, 2.5), (3.4, 18, 16), smooth('iron', 0.46))
        hb = {'': [((-16, 0, -16), (16, 32, 0)), ((-16, 0, 0), (16, 20, 16))],
              '_Shallow': [((-16, 0, -16), (16, 32, 16)), ((-16, 0, 16), (16, 20, 48))],
              '_Steep': [((-16, 0, -16), (16, 64, 0)), ((-16, 0, 0), (16, 36, 16))]}[suf]
        device('HyTech_Solar_Panel_Roof' + suf, 'SolarPanel', name,
               'A solar panel shaped like a roof tile, to build into a roof. Makes %d volts of direct current from light.'
               % (6 if sec == 2 else 9), m,
               [(CELL, 2 if sec == 2 else 3), (IRON, 1)], size=size, boxes=hb,
               params=None if sec == 2 else {'volts': 9.0, 'rInternal': 0.5})

    # the array: two big panels on a steel frame; its two cable trunks carry the ports of the lowest cells
    m = Model('Solar_Array', sh)
    for x in (0, 32):
        for z in (0, 32):
            m.box('Pad', (x - 8, 0, z - 8), (x + 8, 3, z + 8), SOLE, key='Pad')
            m.box('Leg', (x - 4, 2.5, z - 4), (x + 4, 12, z + 4), smooth('iron', 0.5), key='ArrayLeg')
        m.box('Back', (x - 4, 19, -4), (x + 4, 38, 4), smooth('iron', 0.5), key='ArrayBack')
        m.box('Side', (x - 3, 12.5, 4), (x + 3, 18.5, 27.5), smooth('iron', 0.46), key='ArraySide')
    for z in (0, 32):
        m.box('Trunk', (-9, 11.3, z - 5), (41, 19.6, z + 3), smooth('char', 0.42), key='Trunk')
        poles(m, z=z, width=2, back=z == 0, socket_inner=4)
    g = m.group('Tilt', (16, 34, 16), ('x', 30))
    m.box('PanelW', (-31.5, -2, -30), (-0.4, 2, 30), slab(2, 4), parent=g, key='ArrayPanel')
    m.box('PanelE', (0.4, -2, -30), (31.5, 2, 30), slab(2, 4), parent=g, key='ArrayPanel')
    for z in (-20, 15):
        m.box('Rail', (-29, -5, z), (29, -2, z + 5), smooth('char', 0.4), parent=g, key='ArrayRail')
    device('HyTech_Solar_Array', 'SolarPanel', 'Solar Array',
           'Two large panels on a steel frame. Makes 24 volts of direct current from light, at more amps than a small panel.', m,
           [(CELL, 8), (IRON, 5), (COPPER, 2)], size=(2, 2, 2), heavy=True,
           params={'volts': 24.0, 'rInternal': 0.2},
           boxes=[((-16, 0, -14), (48, 48, 16)), ((-16, 0, 16), (48, 32, 44))])


# ==================================================================== wind
def wind():
    white, edge = 'white', smooth('white', 0.5)
    sh = Sheet('Wind_Turbine')
    m = Model('Wind_Turbine', sh)
    m.box('Sole', (-14, 0, -14), (14, 4, 14), SOLE)
    y = 4
    for r, top in ((10.5, 32), (9.5, 62), (8.5, 92), (7.5, 121)):
        cylinder(m, 'Tower', 'y', (0, 0, 0), r, y, top, ramp=white, v=0.56, n=12)
        y = top - 0.3
    for s in 'WENS':
        cable_socket(m, s, inner=9, colours=PHASES)
    cylinder(m, 'Yaw', 'y', (0, 0, 0), 8.6, 120, 125, ramp='char', v=0.42, n=12)
    m.box('Nacelle', (-8, 124.5, -15.5), (8, 141, 11), {'back': fins('char', 0.4, 4, False), 'bottom': smooth(white, 0.44), 'all': smooth(white, 0.6)})
    m.box('NacelleTop', (-6, 140.5, -14), (6, 143, 9), smooth(white, 0.62))
    lamp(m, (-1.5, 143, -11), (1.5, 145.5, -8), 'alarm')
    r = m.group('Rotor', (0, 133, 11.2))
    cylinder(m, 'Hub', 'z', (0, 0, 0), 7, 0.2, 7, ramp=white, v=0.55, n=8, parent=r)
    cylinder(m, 'Nose', 'z', (0, 0, 0), 4.6, 6.8, 10, ramp=white, v=0.6, n=8, parent=r)
    for i in range(3):
        b = m.group(f'Blade{i}', (0, 0, 3.8), [('y', -14), ('z', 120 * i)], parent=r)
        m.box('Root', (-2, 4, -2), (2, 15, 2), smooth(white, 0.5), parent=b, key='Root')
        for name, lo, hi, d, ramp, v in (('Inner', (-3, 13), (7, 36), 1.5, white, 0.64), ('Outer', (-2.8, 35.8), (4.8, 57), 1.2, white, 0.66),
                                         ('Tip', (-2.6, 56.8), (3, 66), 0.9, 'safety', 0.55)):
            m.box(name, (*lo, -d), (*hi, d), smooth(ramp, v), parent=b, key=name)
    device(IDS['WIND_TURBINE'], 'WindTurbine', 'Wind Turbine',
           'Makes three-phase current of up to 60 volts from wind. Build it high up and in the open; the blades need room.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(IRON, 12), (COIL, 3), (MAGNET, 2), (PARTS, 2)], size=(1, 5, 1), heavy=True, icon='Fast', params={'phases': 3.0},
           looks=turning('Wind_Turbine/Wind_Turbine', 'Rotor', -1, 'SFX_WIND_TURBINE'), boxes=[((-10, 0, -10), (10, 143, 10))])

    sh = Sheet('Wind_Turbine_Small', DIR + 'Wind_Turbine/Wind_Turbine_Small_Texture.png')
    m = Model('Wind_Turbine_Small', sh)
    m.box('Sole', (-12, 0, -12), (12, 4, 12), SOLE)
    m.box('Cabinet', (-9, 4, -9), (9, 25, 9), smooth('iron', 0.52))
    for s in 'WENS':
        cable_socket(m, s, inner=8.5, colours=PHASES)
    cylinder(m, 'Mast', 'y', (0, 0, 0), 5, 25, 44, ramp=white, v=0.54, n=8)
    cylinder(m, 'MastTop', 'y', (0, 0, 0), 4, 43.7, 63.5, ramp=white, v=0.56, n=8)
    cylinder(m, 'Head', 'z', (0, 69, 0), 6.5, -8, 9, ramp=white, v=0.6, n=8)
    m.box('Boom', (-1.5, 67.5, -19), (1.5, 70.5, -7.5), smooth('char', 0.44))
    m.box('Vane', (-1, 61, -31), (1, 77, -18), smooth('safety', 0.55))
    r = m.group('Rotor', (0, 69, 9.2))
    cylinder(m, 'Hub', 'z', (0, 0, 0), 4.6, 0, 5, ramp='char', v=0.44, n=8, parent=r)
    for i in range(3):
        b = m.group(f'Blade{i}', (0, 0, 2.5), [('y', -16), ('z', 120 * i)], parent=r)
        m.box('Inner', (-2, 3.5, -1), (4, 16, 1), smooth(white, 0.62), parent=b, key='Inner')
        m.box('Outer', (-1.8, 15.8, -0.75), (2, 27, 0.75), smooth(white, 0.64), parent=b, key='Outer')
    device('HyTech_Wind_Turbine_Small', 'WindTurbine', 'Small Wind Turbine',
           'Makes three-phase current of up to 24 volts from wind. Its vane turns it into the wind. Build it high up and in the open.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}, [(IRON, 5), (COIL, 1), (MAGNET, 1)],
           size=(1, 3, 1), heavy=True, icon='Fast', looks=turning('Wind_Turbine/Wind_Turbine_Small', 'Rotor', -1, 'SFX_WIND_TURBINE'),
           params={'volts': 24.0, 'rInternal': 0.5, 'phases': 3.0},
           boxes=[((-9, 0, -9), (9, 75, 9))])


# ==================================================================== water wheel
def water_wheel():
    sh = Sheet('Water_Wheel')
    m = Model('Water_Wheel', sh)
    # a flume of two steel walls guides the water below the wheel; the walls carry the cable sockets
    m.box('Floor', (-15, 0.2, -9.6), (79, 1.5, 9.6), SOLE)
    w = m.group('Wheel', (32, 48, 0))
    for i in range(12):
        s = m.group(f'Segment{i}', (0, 0, 0), ('z', 30 * i), parent=w)
        for z in (-7, 5):
            m.box('Rim', (-10.2, 33, z + 0.04 * (i % 2)), (10.2, 38, z + 2 + 0.04 * (i % 2)), smooth('iron', 0.54), parent=s, key='Rim')
            if i % 2 == 0:
                m.box('Spoke', (-1.8, 7, z + 0.3), (1.8, 33.4, z + 1.7), smooth('char', 0.45), parent=s, key='Spoke')
        m.box('Paddle', (-1, 30, -5.1), (1, 45, 5.1), smooth('steel', 0.55), parent=s, key='Paddle')
    cylinder(m, 'Hub', 'z', (0, 0, 0), 9, -7.6, 7.6, v=0.5, n=8, parent=w)
    for s, side in ((-1, 'N'), (1, 'S')):
        def zz(a, b):
            return (a, b) if s > 0 else (-b, -a)
        a, b = zz(9.5, 13.5)
        m.box('Wall', (-15.5, 0, a), (79.5, 23, b), plate('iron', 0.52, True, margin=3), key='Wall' + side)
        for i in range(3):
            cable_socket(m, side, at=(32 * i, 16, 0), inner=13, colours=PHASES)
        for t in (-1, 1):  # the frame that holds the shaft
            a, b = zz(9.7 + 0.1 * t, 12.7 + 0.1 * t)
            m.box('Leg', (32 + t * 11.5 - 3, 20, a), (32 + t * 11.5 + 3, 50, b), smooth('char', 0.42), rot=('z', 30 * t), key=f'Leg{side}{t}')
        a, b = zz(8.4, 13.8)
        m.box('Bearing', (24, 40, a), (40, 56, b), plate('char', 0.42, False), key='Bearing' + side)
    cylinder(m, 'Generator', 'z', (32, 48, 0), 11.5, 9, 14.6, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=8)
    cylinder(m, 'Cover', 'z', (32, 48, 0), 8, 14.4, 15.8, ramp='char', v=0.42, n=8)
    device(IDS['WATER_WHEEL'], 'WaterWheel', 'Water Wheel',
           'Makes three-phase current of up to 30 volts from flowing water. Stand its lower third in a stream.',
           {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')},
           [(IRON, 10), (COIL, 2), (MAGNET, 2), (PARTS, 1)], size=(3, 3, 1), heavy=True, icon='Fast', params={'phases': 3.0},
           looks=turning('Water_Wheel/Water_Wheel', 'Wheel', -1, 'SFX_WATER_WHEEL'),
           boxes=[((-16, 0, -14), (80, 64, 14)), ((0, 64, -9), (64, 93, 9))])


# ==================================================================== heat
def thermal():
    """Thermoelectric: the hot plate below, the modules in the middle, a cooler on top."""
    sh = Sheet('Thermal_Generator')
    ms = {}
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = ms[look] = Model('Thermal_Generator' + ('_On' if hot else ''), sh)
        m.box('Foot', (-13, 0, -13), (13, 3, 13), SOLE)
        m.box('Hot', (-11, 3, -11), (11, 7, 11), light('fire', 0.55) if hot else smooth('char', 0.2), shade='fullbright' if hot else 'flat', key='Hot' + look, ao=not hot)
        m.box('Spreader', (-13, 7, -13), (13, 10, 13), smooth('steel', 0.5))
        m.box('Body', (-10, 10, -10), (10, 21.5, 10), smooth('iron', 0.54))
        m.box('Sink', (-13, 21.5, -13), (13, 24, 13), smooth('char', 0.44))
        for i in range(6):
            x = -13 + 4.8 * i
            m.box('Fin', (x, 24, -12.8), (x + 2, 31, 12.8), smooth('char', 0.46), key='Fin')
        poles(m, inner=9.5)
    device(IDS['THERMAL_GENERATOR'], 'ThermalGenerator', 'Thermal Generator',
           'Turns heat into up to 24 volts of direct current. Put it next to lava or fire.', ms,
           [(COPPER, 4), (IRON, 3), (SILVER, 1), (CIRCUIT, 1)], heavy=True, looks={'On': {'light': '#a51'}})


# ==================================================================== the generator set
def combustion():
    sh = Sheet('Combustion_Generator', max_width=384)
    ms = {}
    Y, Z = 41.5, 16
    for look in ('Off', 'On'):
        m = ms[look] = Model('Combustion_Generator' + ('_On' if look == 'On' else ''), sh)
        m.box('Sole', (-14, 0, -14), (78, 3, 46), SOLE)
        m.box('Bed', (-11, 3, -11), (75, 27, 43), {'bottom': None, 'all': plate('char', 0.45, True, True, margin=3)})
        for z in (0, 32):
            cable_socket(m, 'W', at=(0, 16, z), inner=10, colours=PHASES)
            cable_socket(m, 'E', at=(64, 16, z), inner=10, colours=PHASES)
        for x in (0, 32, 64):
            cable_socket(m, 'N', at=(x, 16, 0), inner=10, colours=PHASES)
            cable_socket(m, 'S', at=(x, 16, 32), inner=10, colours=PHASES)
        wall = plate('iron', 0.54, True, margin=3)
        m.box('Canopy', (-9, 27, -9), (73, 54, 41), {'bottom': None, 'top': plate('iron', 0.57, False), 'all': wall})
        m.box('Roof', (-5, 54, -5), (69, 56.5, 37), {'bottom': None, 'all': plate('iron', 0.58, False)})
        m.box('Skirt', (-9.5, 26.9, -9.5), (73.5, 30, 41.5), {'top': smooth('safety', 0.56), 'bottom': None, 'all': smooth('safety', 0.55)})
        for z0, z1, f in ((40.5, 42, 'front'), (-10, -8.5, 'back')):  # air intakes
            m.box('Louvre', (26, 34, z0), (64, 49, z1), {f: fins('char', 0.36, 4, False), 'all': smooth('char', 0.42)}, key='Louvre' + f)
        # control panel: a dark screen and the one light
        m.box('Panel', (-3, 34, 40.5), (17, 49, 42), {'front': smooth('char', 0.32), 'all': smooth('char', 0.42)}, key='Panel')
        lamp(m, (1, 42, 41.6), (13, 46, 42.8), 'glow', look == 'On')
        cylinder(m, 'StartRing', 'z', (7, 37.6, 0), 2.6, 41.8, 42.6, ramp='steel', v=0.5, n=8)
        cylinder(m, 'Start', 'z', (7, 37.6, 0), 1.8, 42.2, 43.1 if look == 'On' else 44, ramp='green', v=0.6, cap=smooth('green', 0.62), n=8)
        # the filler neck with its cap, and the sign beside it
        cylinder(m, 'Filler', 'y', (6, 0, 28), 5, 56, 58.4, ramp='char', v=0.42, n=8)
        cylinder(m, 'FuelCap', 'y', (6, 0, 28), 4, 58.2, 60.8, ramp='safety', v=0.55, cap=smooth('safety', 0.58), n=8)
        m.box('CapGrip', (2.8, 60.6, 27.2), (9.2, 62, 28.8), smooth('char', 0.42))
        # radiator with its fan at the right end
        cylinder(m, 'Ring', 'x', (0, Y, Z), 11.8, 72.5, 76, ramp='char', v=0.42, cap=smooth('char', 0.14), n=12)
        f = m.group('Fan', (76.6, Y, Z))
        for i in range(3):
            m.box('FanBlade', (-0.5 - 0.05 * i, -10.4, -1.8), (0.5 + 0.05 * i, 10.4, 1.8), smooth('steel', 0.52), parent=f, rot=('x', 60 * i), key='FanBlade')
        m.box('FanHub', (-0.8, -2.5, -2.5), (1, 2.5, 2.5), smooth('char', 0.42), parent=f)
        cylinder(m, 'Exhaust', 'y', (58, 0, 4), 4, 56, 62, ramp='char', v=0.44, cap=smooth('char', 0.1), n=8)
    a = Animation(DIR + 'Combustion_Generator/Combustion_Generator_Run.blockyanim', spin('Fan', 'x', 1, 60))
    device(IDS['COMBUSTION_GENERATOR'], 'CombustionGenerator', 'Generator Set',
           'Burns fuel to make three-phase current of 120 volts. Use it with fuel in your hand to refill it.', ms,
           [(IRON, 14), (COPPER, 4), (COIL, 4), (MAGNET, 3), (PARTS, 3)], size=(3, 2, 2), heavy=True, params={'phases': 3.0},
           looks={'Off': {'anim': a, 'speed': 0.0}, 'On': {'anim': a, 'speed': 2.0, 'light': '#c72'}},
           boxes=[((-14, 0, -12), (78, 57, 44))])


# ==================================================================== hand crank
def crank():
    sh = Sheet('Hand_Crank')
    m = Model('Hand_Crank', sh)
    m.box('Base', (-12, 0, -11), (12, 3, 10), SOLE)
    m.box('Saddle', (-7, 2.5, -8), (7, 8, 2.5), plate('char', 0.4, False))
    cylinder(m, 'Dynamo', 'z', (0, 16, 0), 10, -10, 3, paint=fins('char', 0.46, 4, False), cap=smooth('char', 0.42), n=8)
    cylinder(m, 'Gearing', 'z', (0, 16, 0), 11, 2, 6, v=0.56, n=8)
    poles(m, inner=9)
    g = m.group('Crank', (0, 16, 6))
    cylinder(m, 'Boss', 'z', (0, 0, 0), 3.6, 0, 3.6, ramp='steel', v=0.55, n=8, parent=g)
    m.box('Arm', (-1.8, -2.5, 1), (1.8, 13, 3.2), smooth('steel', 0.56), parent=g)
    m.box('Handle', (-2, 9, 3.2), (2, 13, 10), smooth('safety', 0.56), parent=g)
    a = Animation(DIR + 'Hand_Crank/Hand_Crank_Turn.blockyanim', spin('Crank', 'z', -1, 60))
    device(IDS['HAND_CRANK'], 'HandCrank', 'Hand Crank',
           'Use it to wind it up. It makes 12 volts of direct current until it runs down.', {'Off': m, 'On': m},
           [(IRON, 2), (COIL, 1), (MAGNET, 1)], looks={'Off': {'anim': a, 'speed': 0.0}, 'On': {'anim': a, 'speed': 1.0, 'sound': IDS['SFX_CRANK']}},
           boxes=[((-16, 0, -13), (16, 28, 13))])


# ==================================================================== storage
def battery():
    sh = Sheet('Battery')
    m = Model('Battery', sh)
    m.box('Tray', (-13.5, 0, -9.5), (13.5, 3, 9.5), SOLE)
    for i in range(4):
        x = -10.25 + 5.3 * i
        m.box('Cell', (x, 2.3, -8), (x + 4.7, 24, 8), smooth('iron', 0.56), key='Cell')
    m.box('Strap', (-11, 10.6, -8.7), (11, 13.4, 8.7), smooth('safety', 0.55))
    for s, pole in ((-1, 'blue'), (1, 'valve')):
        a, b = sorted((s * 10.3, s * 13))
        m.box('End', (a, 2.5, -9), (b, 25, 9), plate('char', 0.42, False), key=f'End{s}')
        a, b = sorted((s * 5.2, s * 12))
        m.box('Cap', (a, 23.5, -4.5), (b, 28, 4.5), smooth(pole, 0.55), key='Cap' + pole)
    poles(m, inner=12, socket_inner=7.5)
    device(IDS['BATTERY'], 'Battery', 'Battery',
           'Stores electricity and gives 12 volts of direct current. Connect the red side to plus to charge it. Too much current makes it explode.',
           m, [(COPPER, 2), (IRON, 1), (SILVER, 1), (SAP, 2)], boxes=[((-16, 0, -13), (16, 28, 10))])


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
    sh = Sheet('Capacitor')
    m = Model('Capacitor', sh)
    m.box('Base', (-11, 0, -11), (11, 4, 11), SOLE)
    cylinder(m, 'Can', 'y', (0, 0, 0), 9.6, 4, 28, ramp='char', v=0.42, n=8)
    cylinder(m, 'Lid', 'y', (0, 0, 0), 8.6, 27.5, 30, ramp='steel', v=0.56, n=8)
    cylinder(m, 'Clamp', 'y', (0, 0, 0), 10.2, 5, 9, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=8)
    poles(m, inner=8.8)
    device(IDS['CAPACITOR'], 'Capacitor', 'Capacitor',
           'Stores a little charge and gives it back at once. More than 300 volts burns it out.', m,
           [(SILVER, 1), (COPPER, 1), (IRON, 1), (SAP, 1)], boxes=[((-16, 0, -13), (16, 30, 11))])


# ==================================================================== fuel
def canister():
    """A jerrycan: steel, three handles, a yellow cap and a yellow label with a flame."""
    sh = Sheet('Gasoline_Canister', 'Items/HyTech/Gasoline_Canister_Texture.png')
    m = Model('Gasoline_Canister', sh)
    side = plate('iron', 0.54, False)

    def label(c):
        smooth('safety', 0.58)(c)
        c.glyph('flame', (c.w - 5) // 2, (c.h - 5) // 2, 'char', 0.2)
    m.box('Body', (-9, 0, -4.5), (9, 21, 4.5), {'front': plate('iron', 0.54, margin=2), 'back': plate('iron', 0.54, margin=2), 'all': side})
    m.box('Seam', (-9.5, 1, -0.7), (9.5, 21.6, 0.7), smooth('iron', 0.42))
    m.box('Shoulder', (-8, 20.8, -3.5), (8, 23, 3.5), smooth('iron', 0.56))
    for s in (-1, 1):
        m.box('Label', *(((-5, 6, 4.4), (5, 15, 5.1)) if s > 0 else ((-5, 6, -5.1), (5, 15, -4.4))), {'front' if s > 0 else 'back': label, 'all': smooth('safety', 0.5)}, key=f'Label{s}')
    for z in (-3.1, -0.7, 1.7):
        m.box('Handle', (-7, 25.6, z), (3, 27.2, z + 1.4), smooth('char', 0.46), key='Handle')
    for x in (-7, 1.4):
        m.box('Bracket', (x, 22.6, -3.2), (x + 1.6, 26, 3.2), smooth('char', 0.44), key='Bracket')
    cylinder(m, 'Spout', 'y', (6, 0, 0), 2.2, 22.8, 25, ramp='steel', v=0.5, n=8)
    cylinder(m, 'Cap', 'y', (6, 0, 0), 2.8, 24.8, 27.4, ramp='safety', v=0.56, cap=smooth('safety', 0.6), n=8)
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
