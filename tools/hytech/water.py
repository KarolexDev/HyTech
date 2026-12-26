"""Water machines: turbines, pumps, spring, drain, flow source, reservoir, vats, the boiler and the tank. Style: STYLE.md."""
import math
import os

import numpy as np

from . import emit
from .base import write_json, write_png
from .emit import COIL, COPPER, IRON, MAGNET, PARTS, IDS, Animation, device
from .kit import COMMON, SERVER, Model, Sheet, render, spin
from .dials import column
from .letters import write
from .paint import RAMP_IDS, enamel, fins, light, over, plate, rows, shell, smooth
from .parts import Panel, big_flange, cable_socket, conduit, cylinder, eye, flange, ladder, lamp, port, railing, spinning

BLOCKS = 'Blocks/HyTech/'
FAMILY = {}  # the tank's sheet and models, for finish()
PHASES = ('L1', 'L2', 'L3', 'N')
BIG = dict(size=2.0, bigPort=1.0)

# Block parameters per machine: heads in m, flows in L/s, 9.81 W per m and L/s, volts phase to neutral.
# size, bigPort: one large pipe in the middle of the lowest row of each side, instead of a medium one per cell.
# medium: 50 kW at about 100 m and 51 L/s; large: 500 kW at about 340 m and 150 L/s
TIERS = {  # simulated in TierTest; large electric pump: 3 x 0.15 m per A, so 230 m need about 510 A per phase
    'HyTech_Generator': dict(phases=3.0, emfPerFlow=6.0, r=0.05, rInternal=0.5, maxPower=5000.0, burstHead=40.0),
    'HyTech_Generator_Medium': dict(phases=3.0, inertia=10.0, emfPerFlow=2.95, freqPerFlow=0.625, r=0.2, friction=0.05, rInternal=0.08, maxPower=50000.0, burstHead=120.0),
    'HyTech_Generator_Large': dict(phases=3.0, inertia=15.0, emfPerFlow=0.97, freqPerFlow=0.2, r=0.22, friction=0.065, rInternal=0.006, maxPower=500000.0, burstHead=400.0, **BIG),
    'HyTech_Pump_Large': dict(head=240.0, r=0.005, **BIG),
    'HyTech_Electric_Pump_Large': dict(phases=3.0, headPerAmp=0.15, r=0.01, rWinding=0.4, maxPower=600000.0, **BIG),
}


# ==================================================================== shared
def coupling(m, at, r, x0, x1):
    """A shaft coupling along x whose facets alternate, so that one sees it turn: the group Shaft."""
    g = m.group('Shaft', at)
    w = r * math.tan(math.pi / 8)
    for i in range(4):
        col = smooth('steel', 0.52) if i % 2 else smooth('char', 0.4)
        m.box('Coupling', (x0 - at[0] + 0.04 * i, -r, -w), (x1 - at[0] - 0.04 * i, r, w), {'ends': smooth('char', 0.36), 'all': col},
              parent=g, rot=('x', 45 * i), key=f'Coupling{i % 2}_{r}').double = True


def turbine_looks(folder):
    return spinning(BLOCKS + folder + f'/{folder}_Spin.blockyanim', 'Shaft', 'x')


def running(name):
    """The looks of a pump with a visible shaft: at rest, and turning (one turn per second at speed 1)."""
    anim = Animation(BLOCKS + f'{name}/{name}_On.blockyanim', spin('Shaft', 'x'))
    return {'Off': {'anim': anim, 'speed': 0.0}, 'On': {'anim': anim, 'speed': 2.0, 'sound': IDS['SFX_PUMP']}}


def panel(m, name, lo, hi, paint, yaws=(45, 135, 225, 315), **kw):
    """The same small box on the diagonals of a one-block machine, between its flanges. z of lo, hi = distance from the axis."""
    for yaw in yaws:
        g = m.group(name + 'Side', (0, 0, 0), rot=('y', yaw))
        m.box(name, lo, hi, paint, parent=g, **{'key': name, **kw})


def grating(c):
    """Walkway of open steel grid."""
    c.fill('char', 0.3)
    c.worn = None
    yy, xx = np.mgrid[0:c.h, 0:c.w]
    c.v[(xx % 4 == 0) | (yy % 4 == 0)] = 0.46


def hazard(c):
    """Yellow and black stripes along the upper edge."""
    n = min(4, c.h)
    yy, xx = np.mgrid[0:n, 0:c.w]
    k = (xx + yy) % 8 < 4
    c.r[:n], c.v[:n] = np.where(k, RAMP_IDS['safety'], RAMP_IDS['char']), np.where(k, 0.52, 0.2)


def vessel(m, name, lo, hi, cut, ramp, v, side=None, top=None):
    """An upright box with chamfered corners. side: another paint for the four walls, top: for its upper side (two boxes share it)."""
    corner = top if top is grating else lambda c: c.fill(ramp, v + 0.02)
    paint, cap = side or smooth(ramp, v), top or corner
    (x0, y0, z0), (x1, y1, z1) = lo, hi
    m.box(name, (x0 + cut, y0, z0), (x1 - cut, y1, z1), {'front': paint, 'back': paint, 'top': cap, 'bottom': cap, 'all': None}, key=name + 'A')
    m.box(name, (x0, y0 + 0.1, z0 + cut), (x1, y1 - 0.1, z1 - cut), {'ends': paint, 'top': cap, 'bottom': cap, 'all': None}, key=name + 'B')
    d = cut / 2
    for x, z, yaw in ((x1 - d, z1 - d, 45), (x1 - d, z0 + d, 135), (x0 + d, z0 + d, 225), (x0 + d, z1 - d, 315)):
        g = m.group(name + 'Corner', (x, 0, z), rot=('y', yaw))
        w = cut * math.sqrt(2) / 2
        m.box(name + 'Chamfer', (-w, y0 + 0.2, -w - 0.5), (w, y1 - 0.2, 0), {'front': shell(ramp, v, vertical=True, ends=0.03), 'top': corner, 'bottom': corner, 'all': None}, parent=g, key=name + 'C')


# ==================================================================== pumps
def pump():
    s = Sheet('Pump')
    models = {}
    for look in ('Off', 'On'):
        m = models[look] = Model('Pump_' + look, s)
        flange(m, 'W', neck=6)
        flange(m, 'E', at=(32, 16, 0), neck=7)
        cylinder(m, 'Volute', 'x', (0, 16, 0), 13, -7, 8, v=0.6, cap=plate('iron', 0.5, False), n=8)
        cylinder(m, 'Motor', 'x', (0, 16, 0), 10.5, 8, 36, paint=fins('char', 0.46, 4, True), cap=smooth('char', 0.42), n=8)
        cylinder(m, 'Band', 'x', (0, 16, 0), 11.5, 32, 38, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=8)
        m.box('Box', (12, 25, -6), (26, 29, 6), plate('iron', 0.55, True, margin=1))
        lamp(m, (17, 29, -1), (21, 30, 1), 'lime', look == 'On')
        for x in (-3, 24):
            m.box('Foot', (x, 0, -9), (x + 6, 7, 9), plate('char', 0.42, False), key='Foot')
    device('HyTech_Pump', 'Pump', 'Pump', 'Pushes water from its left side to its right side and lifts it 6 m. Switch it on and off by hand.',
           models, [(IRON, 3), (PARTS, 1)], size=(2, 1, 1), heavy=True, looks={'On': {'sound': IDS['SFX_PUMP']}},
           boxes=[((-16, 0, -13), (48, 29, 13))])
    return models


def electric_pump():
    s = Sheet('Electric_Pump')
    models = {}
    for look in ('Off', 'On'):
        m = models[look] = Model('Electric_Pump_' + look, s)
        flange(m, 'W', neck=6)
        flange(m, 'E', at=(32, 16, 0), neck=4)
        cylinder(m, 'Volute', 'x', (0, 16, 0), 13, -7, 7, v=0.6, cap=plate('iron', 0.5, False), n=8)
        coupling(m, (10, 16, 0), 7, 6.5, 14)
        cylinder(m, 'Shield', 'x', (0, 16, 0), 12.2, 13, 17, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=8)
        cylinder(m, 'Motor', 'x', (0, 16, 0), 11, 17, 41, paint=fins('char', 0.46, 4, True), cap=smooth('char', 0.42), n=8)
        for f in 'NSU':
            cable_socket(m, f, at=(32, 16, 0), inner=9)
        lamp(m, (20, 26.5, -1), (24, 28, 1), 'lime', look == 'On')
        for x in (-3, 29):
            m.box('Foot', (x, 0, -9), (x + 6, 7, 9), plate('char', 0.42, False), key='Foot')
    device('HyTech_Electric_Pump', 'ElectricPump', 'Electric Pump', 'Pushes water from its left side to its right side as long as its cable gives power. More current lifts the water higher. Too much power burns it out.',
           models, [(IRON, 3), (COIL, 2), (PARTS, 1)], size=(2, 1, 1), heavy=True,
           looks=running('Electric_Pump'), boxes=[((-16, 0, -13), (48, 29, 13))])


def big_pump(electric):
    """A long stage barrel at the bottom, its motor above it, both joined by a guarded drive at the east end."""
    name = 'Electric_Pump_Large' if electric else 'Pump_Large'
    s = Sheet(name)
    models = {}
    for look in ('Off', 'On'):
        m = models[look] = Model(f'{name}_{look}', s)
        m.box('Sole', (-14, 0, -13), (78, 3, 13), plate('char', 0.36, False))
        big_flange(m, 'W')
        big_flange(m, 'E', at=(64, 16, 0))
        cylinder(m, 'Barrel', 'x', (0, 16, 0), 12.6, -12.2, 76.2, v=0.55, n=8)
        for x in (-6, 12, 30):
            cylinder(m, f'Stage{x}', 'x', (0, 16, 0), 14.4, x, x + 9, v=0.6, n=8)
        for x in (4, 40):
            m.box('Saddle', (x, 25, -9), (x + 7, 37, 9), plate('char', 0.4, False), key='Saddle')
        cylinder(m, 'Motor', 'x', (0, 46, 0), 13, -4, 48, paint=fins('char', 0.47, 5, True, 0.1), cap=smooth('char', 0.42), n=8)
        cylinder(m, 'Fan', 'x', (0, 46, 0), 13.8, -13, -2, v=0.52, n=8)
        coupling(m, (54, 46, 0), 7, 47.5, 59)
        m.box('Drive', (58, 26, -9), (74, 59, 9), plate('safety', 0.55, True, margin=2))
        m.box('Box', (14, 57, -6), (30, 61, 6), plate('iron', 0.55, True, margin=1))
        lamp(m, (20, 61, -1), (24, 62, 1), 'lime', look == 'On')
        if electric:
            for f in 'NS':
                cable_socket(m, f, at=(64, 16, 0), inner=11, colours=PHASES)
    boxes = [((-16, 0, -14), (80, 59, 14))]
    if electric:
        device('HyTech_' + name, 'ElectricPump', 'Large Electric Pump', 'A strong pump on three-phase current, for high-pressure pipes. Cables join at its right end, front and back. Too much power burns it out.',
               models, [(IRON, 10), (COIL, 6), (PARTS, 3)], size=(3, 2, 1), heavy=True, params=TIERS['HyTech_' + name],
               looks=running(name), boxes=boxes)
    else:
        device('HyTech_' + name, 'Pump', 'Large Pump', 'Lifts water by 240 m from its left side to its right side, enough for a large turbine. Only high-pressure pipes hold that.',
               models, [(IRON, 10), (COIL, 2), (PARTS, 3)], size=(3, 2, 1), heavy=True, params=TIERS['HyTech_' + name],
               looks=running(name), boxes=boxes)


# ==================================================================== turbines
def generator():
    s = Sheet('Generator')
    m = Model('Generator', s)
    m.box('Sole', (-13, 0, -11), (45, 3, 11), plate('char', 0.36, False))
    flange(m, 'W', neck=3)
    flange(m, 'E', at=(32, 16, 0), neck=4)
    cylinder(m, 'High', 'x', (0, 16, 0), 10, -10, -3, v=0.56, n=8)
    cylinder(m, 'Low', 'x', (0, 16, 0), 13, -3, 9, v=0.62, n=8)
    m.box('Joint', (-4.5, 14.8, -15), (10.5, 17.2, 15), plate('iron', 0.42, False))
    coupling(m, (12.5, 16, 0), 7, 8.5, 17)
    cylinder(m, 'Shield', 'x', (0, 16, 0), 12.4, 16, 20, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=8)
    cylinder(m, 'Stator', 'x', (0, 16, 0), 11.2, 20, 42, paint=fins('char', 0.47, 4, True), cap=smooth('char', 0.42), n=8)
    for x in (-2, 21):
        m.box('Saddle', (x, 2.5, -8), (x + 6, 8, 8), plate('char', 0.4, False), key='Saddle')
    for f in 'NSU':
        cable_socket(m, f, at=(32, 16, 0), inner=9, colours=PHASES)
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device('HyTech_Generator', 'Generator', 'Small Water Turbine', 'Water flowing through it from left to right makes three-phase current, up to 5 kW. The faster the flow, the higher the voltage. Bursts above 40 m of pressure.',
           models, [(IRON, 4), (COIL, 2), (MAGNET, 1), (PARTS, 1)], size=(2, 1, 1), heavy=True, icon='Normal', params=TIERS['HyTech_Generator'],
           looks=turbine_looks('Generator'), boxes=[((-16, 0, -13), (48, 29, 13))])


def generator_medium():
    bid = 'HyTech_Generator_Medium'
    s = Sheet('Generator_Medium', max_width=384)
    Z = 16
    m = Model('Generator_Medium', s)
    # the foot: condenser (water, blue) and the bed of the generator
    m.box('Condenser', (-12, 3, -11), (60, 29, 43), {'top': plate('iron', 0.55, False), 'bottom': None, 'all': rows(plate('iron', 0.52, True, False, margin=3), 11)})
    m.box('Bed', (60, 3, -8), (108, 26, 40), {'bottom': None, 'all': plate('char', 0.42, True, True, margin=3)})
    m.box('Sole', (-14, 0, -13), (110, 3, 45), plate('char', 0.36, False))
    m.box('Deck', (-12.6, 28.6, -11.6), (60.6, 30.4, 43.6), smooth('iron', 0.46))
    for z in (0, 32):
        flange(m, 'W', at=(0, 16, z))
        flange(m, 'E', at=(96, 16, z))
    # the turbine: three stages with a bolted joint, the steam chest's ribs and an eye to lift the upper half
    for name, r, x0, x1, v in (('High', 14.5, -8, 12, 0.56), ('Mid', 17, 12.3, 28, 0.59), ('Low', 21, 28.3, 50, 0.62)):
        cylinder(m, name, 'x', (0, 42, Z), r, x0, x1, v=v, n=12)
        m.box('Joint' + name, (x0 - (2 if name == 'High' else 0), 40.5, Z - r - 3.6), (x1 + (2 if name == 'Low' else 0), 43.5, Z + r + 3.6), smooth('iron', 0.44), key='Joint' + name)
        n = max(2, round((x1 - x0) / 8))
        for i in range(n):
            for zz in (Z - r - 2, Z + r + 2):
                x = x0 + 2.4 + (x1 - x0 - 4.8) * i / (n - 1)
                m.box('Bolt', (x - 1, 43, zz - 1), (x + 1, 45, zz + 1), smooth('steel', 0.52), key='Bolt')
    for x, r in ((11.2, 18.2), (27.4, 22.2), (38, 22)):
        cylinder(m, f'Rib{x}', 'x', (0, 42, Z), r, x, x + 2.2, v=0.46, n=12)
    eye(m, (20, 58.6, Z))
    # the coupling under its guard
    m.box('Guard', (50.5, 30, Z - 11), (61.5, 38, Z + 11), plate('safety', 0.54, True, margin=2))
    coupling(m, (56, 42, Z), 9, 49, 63)
    # the generator: beige enamel, louvres where the air goes in and out, bare end shields
    cylinder(m, 'Stator', 'x', (0, 42, Z), 18, 66, 99, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
    for x in (62, 98):
        cylinder(m, f'Shield{x}', 'x', (0, 42, Z), 19.6, x, x + 5, ramp='char', v=0.44, n=12)
    for x in (71, 86):
        cylinder(m, f'Louvre{x}', 'x', (0, 42, Z), 18.5, x, x + 8, paint=fins('bakelite', 0.4, 2, True, 0.2), cap=smooth('bakelite', 0.4), n=12)
    cylinder(m, 'Stripe', 'x', (0, 42, Z), 18.7, 81, 84, ramp='safety', v=0.52, cap=smooth('safety', 0.48), n=12)
    for x in (66, 91):
        m.box('Saddle', (x, 25, Z - 15), (x + 8, 32, Z + 15), plate('char', 0.4, False), key='Saddle')
    eye(m, (82.5, 59.4, Z))
    cylinder(m, 'Exciter', 'x', (0, 42, Z), 9.5, 102, 110, ramp='bakelite', v=0.44, n=8)
    for x in (64, 96):
        for z, side in ((32, 'S'), (0, 'N')):
            cable_socket(m, side, at=(x, 16, z), inner=6, colours=PHASES)
    # the operating place, front and back: an enamelled board on the condenser
    for side, x, z in (('S', 25, 43), ('N', 25, -11)):
        p = Panel(m, bid, side, (x, 16.5, z), 'Board')
        p.box('Desk', (-23, -10.5, -0.5), (23, 11, 1.8), enamel('beige', 0.62, frame=True))
        p.dial(-16, 1.6, 5.8, 'headIn', 120, 'm', z=1.8, zone=(0.9, 1), numbers=False)
        p.dial(-3, 1.6, 5.8, 'flow', 150, 'L/s', z=1.8, numbers=False)
        p.dial(10, 1.6, 5.8, 'load', 1, 'kW', z=1.8, zone=(0.9, 1), marks=[0, 0.2, 0.4, 0.6, 0.8, 1], numbers=False)
        for y, colour, key, lo, hi in ((6, 'green', 'load', 0.002, 0.8), (1.4, 'amber', 'load', 0.8, 0.95), (-3.2, 'red', 'load', 0.95, None)):
            p.lamp(19, y, colour, key, lo, hi, r=1.3, z=1.8)
        p.text(-3, -7.4, 'TURBINE 50 kW', z=1.8)
        p.knob(19, -7.4, 2, z=1.8)
    # oil for the bearings: from the pump box along the deck to both ends
    m.box('OilBox', (-9, 30, 32), (3, 38, 42), over(plate('char', 0.42, False), lambda c: c.touched(c.w / 2, 2)))
    conduit(m, [(2, 33, 39.6), (57, 33, 39.6), (57, 33, 27)], 1.2, 'steel', 0.42, 'Oil')
    p = Panel(m, bid, 'S', (-3, 34, 42), 'OilPanel')
    p.dial(0, 0, 3.2, 'frequency', 100, z=0, marks=[0, 25, 50, 75, 100])
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device('HyTech_Generator_Medium', 'Generator', 'Medium Water Turbine', 'A turbine set for three-phase current, up to 50 kW. Water flows in on the left and out on the right; cables join at the generator, front and back. Bursts above 120 m of pressure.',
           models, [(IRON, 16), (COIL, 6), (MAGNET, 3), (PARTS, 3)], size=(4, 2, 2), heavy=True, icon='Normal', params=TIERS['HyTech_Generator_Medium'],
           looks=turbine_looks('Generator_Medium'), boxes=[((-16, 0, -12), (112, 62, 44))])
    return models


def generator_large():
    s = Sheet('Generator_Large', max_width=512)
    Y, Z = 54, 32
    m = Model('Generator_Large', s)
    m.box('Sole', (-10, 0, -2), (202, 3.2, 66), {'top': None, 'all': plate('char', 0.34, False)})  # set back; its top is hidden
    m.box('Condenser', (-12, 3, -4), (108, 30, 68), {'top': plate('iron', 0.55, False), 'all': plate('iron', 0.52, True, True, margin=3)})
    m.box('Bed', (108, 3, -3), (204, 30, 67), {'left': None, 'all': plate('char', 0.45, True, True, margin=3)})
    big_flange(m, 'W', at=(0, 16, Z))
    big_flange(m, 'E', at=(192, 16, Z))
    # turbine: a slim high-pressure casing, the gland, the wide low-pressure casing
    cylinder(m, 'High', 'x', (0, Y, Z), 16, -8, 24, v=0.56, n=12)
    cylinder(m, 'Gland', 'x', (0, Y, Z), 9, 23, 41, ramp='char', v=0.42, n=8)
    cylinder(m, 'LowEnd', 'x', (0, Y, Z), 24, 38, 102, v=0.58, n=12)
    cylinder(m, 'Low', 'x', (0, Y, Z), 30, 47, 93, v=0.63, n=12)
    m.box('JointHigh', (-10, Y - 1.5, Z - 20), (26, Y + 1.5, Z + 20), plate('iron', 0.42, False))
    m.box('JointLow', (36, Y - 1.7, Z - 35), (104, Y + 1.7, Z + 35), plate('iron', 0.42, False))
    m.box('Pedestal', (-6, 29, Z - 11), (22, 42, Z + 11), plate('char', 0.4, False))
    # crossover pipe from the high- to the low-pressure casing
    cylinder(m, 'Riser', 'y', (8, 0, Z), 6, 66, 81, v=0.6, n=8)
    cylinder(m, 'Crossover', 'x', (0, 84, Z), 6.6, 1, 77, v=0.6, n=8)
    cylinder(m, 'Inlet', 'y', (70, 0, Z), 6, 78, 81, v=0.6, n=8)
    # coupling, generator, exciter
    m.box('Guard', (102, 29, Z - 13), (118, 49, Z + 13), plate('safety', 0.56, True, margin=2))
    coupling(m, (110, Y, Z), 11, 101, 119)
    cylinder(m, 'Shield_a', 'x', (0, Y, Z), 27.5, 118, 125, v=0.5, n=12)
    cylinder(m, 'Stator', 'x', (0, Y, Z), 25.5, 123, 180, paint=fins('char', 0.48, 5, True, 0.1), cap=plate('char', 0.42, False), n=12)
    cylinder(m, 'Stripe', 'x', (0, Y, Z), 26.2, 146, 156, ramp='safety', v=0.55, cap=smooth('safety', 0.5), n=12)
    cylinder(m, 'Shield_b', 'x', (0, Y, Z), 27.5, 178, 186, v=0.5, n=12)
    cylinder(m, 'Exciter', 'x', (0, Y, Z), 13, 185, 201, ramp='char', v=0.44, n=8)
    for x in (127, 166):
        m.box('Saddle', (x, 29, Z - 21), (x + 11, 38, Z + 21), plate('char', 0.4, False), key='Saddle')
    for x in (128, 160, 192):
        for z, side in ((64, 'S'), (0, 'N')):
            cable_socket(m, side, at=(x, 16, z), inner=2, colours=PHASES)
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device('HyTech_Generator_Large', 'Generator', 'Large Water Turbine', 'A power-plant turbine set for three-phase current, up to 500 kW. Water flows in on the left and out on the right; cables join at the generator, front and back. Bursts above 400 m of pressure.',
           models, [(IRON, 40), (COIL, 16), (MAGNET, 8), (PARTS, 8)], size=(7, 3, 3), heavy=True, icon='Normal', params=TIERS['HyTech_Generator_Large'],
           looks=turbine_looks('Generator_Large'),
           boxes=[((-16, 0, -4), (208, 84, 68))])


# ==================================================================== sources and drains
def spring():
    s = Sheet('Spring')
    models = {}
    for look, bars in (('H3', 2), ('H6', 3), ('H1', 1)):
        m = models[look] = Model('Spring_' + look, s)
        m.box('Base', (-13, 0, -13), (13, 4, 13), plate('char', 0.4, False))
        cylinder(m, 'Casing', 'y', (0, 0, 0), 11, 4, 27, v=0.56, n=8)
        for f in 'WENS':
            flange(m, f, neck=3)
        flange(m, 'U', neck=2)

        def level(c, bars=bars):
            smooth('char', 0.2)(c)
            for k in range(3):
                c.fill('water' if k < bars else 'char', 0.74 if k < bars else 0.34, (2, c.h - 5 - 5 * k, c.w - 4, 3))
        panel(m, 'Level', (-4, 7.4, 10), (4, 24, 16.9), {'front': level, 'all': smooth('char', 0.42)}, key='Level' + look)
    device('HyTech_Spring', 'Spring', 'Wellhead', 'A drilled well that never runs dry. It pushes water into pipes on any side. Use it to set the pressure: 1, 3 or 6 m, shown by one to three blue bars.',
           models, [(IRON, 5), (PARTS, 1)], heavy=True, icon='H6', looks={k: {'sound': IDS['SFX_WATER_LOW']} for k in models})


def drain():
    s = Sheet('Drain')
    m = Model('Drain', s)

    def grate(c):
        plate('char', 0.42, False)(c)
        for x in range(3, c.w - 4, 5):
            c.fill('char', 0.1, (x, 2, 3, c.h - 4))
    m.box('Sump', (-15, 0, -15), (15, 9.3, 15), {'side': grate, 'all': plate('char', 0.42, True)})
    m.box('Body', (-10, 9, -10), (10, 27, 10), plate('iron', 0.54, False))
    for f in 'WENS':
        flange(m, f, neck=3)
    flange(m, 'U', neck=2)
    device('HyTech_Drain', 'Drain', 'Drain', 'Water that reaches it runs off into the ground. Takes pipes on every side and on top.', m, [(IRON, 3)])


DIGITS = {'3': ['###', '..#', '.##', '..#', '###'], '4': ['#.#', '#.#', '###', '..#', '..#'], '6': ['###', '#..', '###', '#.#', '###'], '7': ['###', '..#', '..#', '.#.', '.#.'],
          '8': ['###', '#.#', '###', '#.#', '###'], '9': ['###', '#.#', '###', '..#', '###'], '0': ['###', '#.#', '#.#', '#.#', '###'], '1': ['.#.', '##.', '.#.', '.#.', '###'], '2': ['###', '..#', '###', '#..', '###'],
          '5': ['###', '#..', '###', '..#', '###']}


def source(bid):
    """The common body of the two sources, a pair: the same foot, the same round body, and an instrument in front and behind."""
    name = bid[len('HyTech_'):]
    s = Sheet(name)
    m = Model(name, s)
    m.box('Base', (-13.5, 0, -13.5), (13.5, 3.5, 13.5), over(plate('char', 0.4, False), lambda c: c.bolts(3)))
    for f in 'WENSU':
        port(bid, f, 'pipe', 9 if f != 'U' else 11)
    return m


def pressure_source():
    """A pressure vessel with hoops, a riveted dome and a relief valve: it keeps what the round gauge shows."""
    bid = IDS['PRESSURE_SOURCE']
    m = source(bid)
    cylinder(m, 'Vessel', 'y', (0, 0, 0), 12, 5, 24, v=0.5, n=12)
    for y in (3.4, 21.5):
        cylinder(m, f'Hoop{y}', 'y', (0, 0, 0), 12.9, y, y + 2.8, v=0.44, n=12)
    cylinder(m, 'Dome', 'y', (0, 0, 0), 9.5, 23, 27, v=0.54, n=12)
    cylinder(m, 'Crown', 'y', (0, 0, 0), 6, 26, 29.5, v=0.56, n=8)
    for side in 'SN':
        p = Panel(m, bid, side, (0, 15, 12))
        p.box('Mount', (-4, -9.5, -0.6), (4, 8, 1.2), smooth('char', 0.36))
        p.dial(0, 1.5, 6.6, 'head', 200, 'm', z=0.8, zone=(0.88, 1), curve=0.5, marks=[0, 10, 50, 100, 200], numbers=False, deep=2)
        p.text(0, -7.6, 'P=', z=1.2, w=9)
    for yaw in (45, 225):                                           # the relief valve with its spring
        p = Panel(m, bid, yaw, (0, 0, 0), f'Relief{yaw}')
        p.box('Seat', (-2, 14, 10), (2, 19, 14.6), smooth('steel', 0.46))
        p.box('Spring', (-1.3, 19, 12), (1.3, 26, 14.4), fins('valve', 0.5, 2, False, 0.2))
        p.box('Cap', (-1.8, 25.6, 11.6), (1.8, 27.4, 14.9), smooth('valve', 0.44))
    device(bid, 'PressureSource', 'Pressure Source', 'Keeps the pressure of the water constant, however much flows. Use it to set any height of water from 0 to 1000 m (10 m are about 1 bar); the needle shows it.',
           {k: m for k in ('H10', 'H50', 'H200', 'H2')}, [(IRON, 5), (COPPER, 1), (PARTS, 1)], heavy=True, icon='H50')


def flow_source():
    """A metering pump: a finned motor under a blue pump head. It keeps the flow that the round gauge shows."""
    bid = IDS['FLOW_SOURCE']
    m = source(bid)
    cylinder(m, 'Motor', 'y', (0, 0, 0), 11.6, 3.4, 15, paint=fins('char', 0.46, 4, False), cap=smooth('char', 0.42), n=12)
    cylinder(m, 'Stripe', 'y', (0, 0, 0), 12.6, 14.4, 16.4, ramp='safety', v=0.5, cap=smooth('safety', 0.48), n=12)
    cylinder(m, 'Head', 'y', (0, 0, 0), 12, 16.2, 25.5, v=0.52, n=12)
    cylinder(m, 'Lid', 'y', (0, 0, 0), 9, 25, 28.4, v=0.46, n=12)
    for i in range(6):
        a = math.radians(60 * i + 30)
        x, z = 10.4 * math.sin(a), 10.4 * math.cos(a)
        m.box('Bolt', (x - 1, 25, z - 1), (x + 1, 26.8, z + 1), smooth('steel', 0.5), key='Bolt')
    for side in 'SN':
        p = Panel(m, bid, side, (0, 15, 11.6))
        p.box('Mount', (-4, -9.5, -0.6), (4, 8, 1.6), smooth('char', 0.36))
        p.dial(0, 1.5, 6.6, 'flow', 100, 'L/s', z=1.2, curve=0.5, marks=[0, 5, 20, 50, 100], numbers=False, deep=2)
        p.text(0, -7.6, 'Q=', z=1.6, w=9)
    for yaw in (45, 225):                                           # the stroke setting: a bakelite wheel
        p = Panel(m, bid, yaw, (0, 20.6, 0), f'Stroke{yaw}')
        p.round('Wheel', 0, 0, 4, 11.4, 14, 'bakelite', 0.42)
        p.round('Axle', 0, 0, 1.3, 13.6, 15, 'steel', 0.6)
        p.box('Mark', (-0.4, 1.6, 13.4), (0.4, 3.8, 14.3), smooth('white', 0.8))
    device(bid, 'FlowSource', 'Flow Source', 'Keeps the flow constant: it pushes the same amount of water into the pipes every second, up to a height of 30 m. Use it to set any flow from 0 to 1000 litres per second; the needle shows what really flows.',
           {k: m for k in ('Q5', 'Q20', 'Q50', 'Q1')}, [(IRON, 4), (COPPER, 1), (PARTS, 1)], heavy=True, icon='Q50')


# ==================================================================== standing water
def low_flanges(m, n):
    """Flanges on the lowest layer of a machine n x n cells wide."""
    for i in range(n):
        for f, at in (('W', (0, 16, 32 * i)), ('E', (32 * n - 32, 16, 32 * i)), ('N', (32 * i, 16, 0)), ('S', (32 * i, 16, 32 * n - 32))):
            flange(m, f, at=at)


def reservoir():
    s = Sheet('Reservoir')
    models = {}
    wall, inner = plate('iron', 0.53, True, margin=3), smooth('iron', 0.4)
    for look, level in (('Full', 0.95), ('Half', 0.5), ('Low', 0.2)):
        m = models[look] = Model('Reservoir_' + look, s)
        m.box('Sole', (-15, 0, -15), (47, 4, 47), plate('char', 0.38, False))
        m.box('WallN', (-14.5, 4, -14.5), (46.5, 58, -10.5), {'front': inner, 'all': wall})
        m.box('WallS', (-14.5, 4, 42.5), (46.5, 58, 46.5), {'back': inner, 'all': wall})
        m.box('WallW', (-14.4, 4, -10.5), (-10.5, 57.9, 42.5), {'right': inner, 'front': None, 'back': None, 'all': wall})
        m.box('WallE', (42.5, 4, -10.5), (46.4, 57.9, 42.5), {'left': inner, 'front': None, 'back': None, 'all': wall})
        rim = smooth('safety', 0.55)
        for z in (-15.2, 41.8):
            m.box('RimX', (-15.2, 57, z), (47.2, 60, z + 5.4), rim, key='RimX')
        for x in (-15.2, 41.8):
            m.box('RimZ', (x + 0.1, 57.1, -9.8), (x + 5.3, 59.9, 41.8), {'front': None, 'back': None, 'all': rim}, key='RimZ')
        low_flanges(m, 2)
        y = 4 + round(54 * level)
        m.box('Water', (-10.5, y - 2, -10.5), (42.5, y, 42.5), {'top': over(smooth('water', 0.6, 0.05)), 'all': None}, key='Water', ao=False)
        level_gauge(m, 'HyTech_Reservoir', (16, 46.5), 0, 16, 54, int(level * 5), (2, 5, 8), 10, half=2.5)
    device('HyTech_Reservoir', 'Reservoir', 'Reservoir', 'An open basin whose water level never changes, no matter how much you take out or pour in. Pipes join on every side. Use it to set the level: full, half or low; the scale counts in tenths.',
           models, [(IRON, 12), (PARTS, 1)], size=(2, 2, 2), heavy=True, icon='Full', boxes=[((-15, 0, -15), (47, 60, 47))])


def vats(name):
    s = Sheet(name, BLOCKS + f'Vat/{name}_Texture.png', max_width=384)
    for i in range(5):
        yield i, Model(f'{name}_Fill{i}', s)


def level_gauge(m, block, at, yaw, y0, y1, fifth, marks, full, half=2, digits=1, ticks=(), margin=1, deep=2):
    """A sight glass with its scale to the right, on a wall: `at` = (x, z) of the middle on the wall. marks: the numbers, ticks: lines
    without one; `full` is the number at y1. The block draws whole fifths of the water (`fifth`: 0 to 4), the surface is a float that
    moves with the level (dials.column); below the glass a cock as high as a fifth hides its lower end."""
    wide = 4 * digits + 1 + margin                                        # a line, digits
    g = m.group('Sight', (at[0], 0, at[1]), rot=('y', yaw) if yaw else None)
    a = -(2 * half + 2 + wide) / 2                              # left edge
    x0, x1, h = a + 1, a + 1 + 2 * half, (y1 - y0) / 5

    def scale(c):
        c.fill('ceramic', 0.76).edge(0.05, 0.1)
        c.worn = None
        for n in sorted({*marks, *ticks}):
            y = round((y1 + 1.5) - (y0 + n / full * (y1 - y0)))  # rows below the plate's top
            c.fill('char', 0.2, (0, y, 1 if n in marks else 2, 1))
            if n in marks:
                write(c, str(n), 2, y - 2, 'char', 0.2)
    m.box('SightBack', (a, y0 - 0.5, -deep), (x1 + 1, y1 + 1.5, 0.3), smooth('char', 0.16), parent=g, key='SightBack')
    for x in (a, x1):
        m.box('SightRod', (x, y0 - 0.5, 0), (x + 1, y1 + 1.5, 2.4), smooth('brass', 0.5), parent=g, key='SightRod')
    for n, y, hh in (('Top', y1 + 1, 3), ('Cock', y0 - h - 1.2, h + 1.4)):
        m.box('Sight' + n, (a - 0.6, y, -deep), (x1 + 1.6, y + hh, 3), smooth('brass', 0.46), parent=g, key=f'Sight{n}')
    m.box('SightTap', ((x0 + x1) / 2 - 2.4, y0 - h * 0.6, 2.8), ((x0 + x1) / 2 + 2.4, y0 - h * 0.6 + 1.6, 4.6), smooth('valve', 0.5), parent=g, key='SightTap')
    m.box('Scale', (x1 + 1, y0 - 1.5, -deep), (x1 + 1 + wide, y1 + 1.5, 1), {'front': scale, 'back': None, 'left': None, 'all': smooth('ceramic', 0.6)}, parent=g, key='Scale', ao=False)
    if fifth:
        m.box('SightWater', (x0 + 0.1, y0, 0.2), (x1 - 0.1, y0 + h * fifth, 1.9), smooth('water', 0.62), parent=g, key=f'SightWater{fifth}', ao=False)
    w = math.radians(yaw or 0)
    c, z = (x0 + x1) / 2, 1.06
    place = lambda y: (at[0] + c * math.cos(w) + z * math.sin(w), y, at[1] - c * math.sin(w) + z * math.cos(w))
    column(block, place(y0), place(y1), yaw or 0, half - 0.05, deep=0.9)


def hatch(m, axis, at, r, d):
    """A round manhole with a yellow handwheel; d: +1 = it looks along the axis."""
    k = 'xyz'.index(axis)

    def ring(name, r, a, b, ramp, v, n=12):
        lo, hi = sorted((at[k] + d * a, at[k] + d * b))
        cylinder(m, name, axis, at, r, lo, hi, ramp=ramp, v=v, n=n)
    ring('HatchRing', r, -1, 1.2, 'iron', 0.46)
    ring('HatchCover', r - 2, 1, 2, 'iron', 0.6)
    ring('HatchHub', 1.7, 1.8, 3.2, 'steel', 0.5, 8)
    for i in (0, 1):
        half = [r - 2.6 if j == (k + 1) % 3 else 0.8 for j in range(3)]
        half[k] = 0.5
        c = list(at)
        c[k] += d * (2.6 + 0.1 * i)
        m.box('HatchBar', [p - h for p, h in zip(c, half)], [p + h for p, h in zip(c, half)], smooth('safety', 0.56), rot=(axis, 45 + 90 * i), key='HatchBar')


def vat_small():
    models = {}
    for fifth, m in vats('Vat_Small'):
        models[f'Fill{fifth}'] = m
        m.box('Base', (-12, 0, -12), (12, 4, 12), plate('char', 0.4, False))
        cylinder(m, 'Body', 'y', (0, 0, 0), 12.8, 4, 28, v=0.58, n=8)
        for y in (3.5, 25.5):                                    # rolled rims
            cylinder(m, 'Rim', 'y', (0, 0, 0), 13.8, y, y + 3, v=0.5, n=8)
        for f in 'WENS':
            flange(m, f)
        flange(m, 'U', neck=2)
        for yaw in (45, 135, 225, 315):
            a = math.radians(yaw)
            level_gauge(m, 'HyTech_Vat_Small', (17.2 * math.sin(a), 17.2 * math.cos(a)), yaw, 11, 23.5, fifth, (5,), 10, half=1, ticks=(2, 8), margin=0, deep=5)
    device('HyTech_Vat_Small', 'Vat', 'Small Vat', 'A steel tank for 1000 litres. Pipes join on every side. The glasses between them show how full it is, in hundreds of litres. Bursts above 15 m of pressure.', models,
           [(IRON, 4)], params={'burstHead': 15.0}, icon='Fill3')


def hoops(m, lo, hi, cut, ys, h=2.4):
    """Steel hoops around a vessel, at these heights."""
    for y in ys:
        vessel(m, 'Hoop', (lo - 0.9, y, lo - 0.9), (hi + 0.9, y + h, hi + 0.9), cut, 'iron', 0.47)


def vat_medium():
    models = {}
    for fifth, m in vats('Vat_Medium'):
        models[f'Fill{fifth}'] = m
        m.box('Sole', (-14, 0, -14), (46, 3.2, 46), plate('char', 0.38, False))
        vessel(m, 'Body', (-13, 3, -13), (45, 58, 45), 6, 'iron', 0.56, plate('iron', 0.56, False))
        hoops(m, -13, 45, 6.2, (3.2, 27.5, 41))
        vessel(m, 'Rim', (-14.2, 55.5, -14.2), (46.2, 59.5, 46.2), 6.6, 'safety', 0.55)   # the rolled rim
        vessel(m, 'Lid', (-11, 58, -11), (43, 61, 43), 5.5, 'iron', 0.6)
        hatch(m, 'y', (16, 61, 16), 11, 1)
        low_flanges(m, 2)
        level_gauge(m, 'HyTech_Vat_Medium', (16, 46), 0, 14, 53, fifth, (2, 4, 6), 8, half=2.5, ticks=(1, 3, 5, 7))
    device('HyTech_Vat_Medium', 'Vat', 'Medium Vat', 'A steel tank of 2 by 2 by 2 blocks for 8000 litres. Pipes join on every side. The glass at its front shows how full it is, in thousands of litres. Bursts above 25 m of pressure.',
           models, [(IRON, 12), (PARTS, 1)], size=(2, 2, 2), params={'burstHead': 25.0}, heavy=True, icon='Fill3', boxes=[((-15, 0, -15), (47, 61, 47))])


def relief_valve(m, at, h=9):
    """A safety valve: seat, bonnet with its spring, outlet to the side."""
    x, y, z = at
    cylinder(m, 'ReliefSeat', 'y', (x, 0, z), 3.4, y, y + h * 0.3, ramp='steel', v=0.46)
    m.box('ReliefOut', (x + 1, y + h * 0.3, z - 1.6), (x + 7, y + h * 0.3 + 3.2, z + 1.6), smooth('steel', 0.42), key='ReliefOut')
    m.box('ReliefBody', (x - 2.2, y + h * 0.28, z - 2.2), (x + 2.2, y + h * 0.72, z + 2.2), smooth('valve', 0.5), key='ReliefBody')
    m.box('ReliefCap', (x - 1.4, y + h * 0.7, z - 1.4), (x + 1.4, y + h, z + 1.4), smooth('brass', 0.52), key='ReliefCap')


def dome(m, lo, hi, cut, y, steps, v=0.56):
    """A vaulted lid: chamfered layers, each (inset, height), with weld seams from the rim to the middle."""
    for i, (d, h) in enumerate(steps):
        c = max(2, cut - d * 0.42)
        last = i == len(steps) - 1

        def top(c_, n=i):
            c_.fill('iron', v + 0.02 * n).brush(0.04, 9).glaze(0.05)
            c_.worn = 'xy'
            if not last and c_.w >= c_.h:                                     # only on the middle strip, else the seams cross at the corners
                c_.seam(x=round(c_.w * 0.3), amp=0.12).seam(x=round(c_.w * 0.7), amp=0.12)
        vessel(m, f'Dome{i}', (lo + d, y, lo + d), (hi - d, y + h, hi - d), c, 'iron', v + 0.02 * i, top=top)
        y += h - 0.05
    return y


def vat_large():
    bid, models = 'HyTech_Vat_Large', {}
    for fifth, m in vats('Vat_Large'):
        models[f'Fill{fifth}'] = m
        m.box('Sole', (-12, 0, -12), (76, 3.2, 76), {'top': None, 'all': plate('char', 0.36, False)})
        m.box('Base', (-13, 3, -13), (77, 32.5, 77), {'top': plate('iron', 0.5, False), 'all': rows(plate('iron', 0.52, True, False, margin=3), 14)})
        vessel(m, 'Body', (-12, 32, -12), (76, 77, 76), 16, 'iron', 0.56, over(plate('iron', 0.56, False), lambda c: c.seam(x=c.w // 3, amp=0.12).seam(x=2 * c.w // 3, amp=0.12)))
        hoops(m, -12, 76, 16.2, (33, 52), 3)
        for f, at in (('W', (0, 16, 32)), ('E', (64, 16, 32)), ('N', (32, 16, 0)), ('S', (32, 16, 64))):
            big_flange(m, f, at=at)
        # the walkway around the dome, with its rail
        vessel(m, 'Walkway', (-14.5, 74, -14.5), (78.5, 77.6, 78.5), 16.8, 'char', 0.42, over(smooth('char', 0.42), lambda c: hazard(c)), top=grating)
        k, q = 76.8, 60.2
        railing(m, [(3.8, k), (q, k)], 77, 14)
        railing(m, [(q + 0.2, -12.8), (3.8, -12.8)], 77, 14)
        railing(m, [(k, q), (k, 41)], 77, 14)
        railing(m, [(k, 23), (k, 3.8)], 77, 14)
        railing(m, [(-12.8, 3.8), (-12.8, q)], 77, 14)
        ladder(m, 'E', (76, 33, 32), 44, 11)
        y = dome(m, -8, 72, 14, 77, ((0, 4), (4.5, 4), (11, 3.4), (20, 2.4)))
        # on the dome: manhole, relief valve, vent, dial for who stands up here
        hatch(m, 'y', (32, y, 32), 11, 1)
        relief_valve(m, (10, y - 5.8, 32), 11)
        cylinder(m, 'Vent', 'y', (54, 0, 32), 3, y - 6, y + 2.6, ramp='steel', v=0.46)
        cylinder(m, 'VentCap', 'y', (54, 0, 32), 5, y + 2, y + 4.4, ramp='char', v=0.42)
        eye(m, (32, y - 2.6, 9))
        eye(m, (32, y - 2.6, 55))
        level_gauge(m, bid, (25, 77), 0, 46, 72, fifth, (10, 20), 27, half=3, digits=2, ticks=(5, 15, 25))
        p = Panel(m, bid, 'S', (46, 59, 76), 'Instruments')
        p.box('Board', (-8, -12, -0.5), (8, 12, 1.4), enamel('beige', 0.6, frame=True))
        p.dial(0, 4, 6.6, 'pressure', 400, 'bar', z=1.4, shown=0.01, zone=(0.9, 1), numbers=False)
        p.text(0, -7, '27000 L', z=1.4)
    device(bid, 'Vat', 'Large Vat', 'A pressure tank of 3 by 3 by 3 blocks for 27000 litres. One large pipe joins the middle of its foot on every side. The glass at its front shows how full it is, in thousands of litres. Bursts above 40 m of pressure.',
           models, [(IRON, 30), (PARTS, 3)], size=(3, 3, 3), params={'burstHead': 40.0, **BIG}, heavy=True, icon='Fill3', boxes=[((-15, 0, -15), (79, 94, 79))])


# ==================================================================== heat
def boiler():
    """An upright boiler: the firebox with its door below, the round vessel above it, a flue at the back."""
    s = Sheet('Boiler')
    models = {}
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = models[look] = Model('Boiler_' + look, s)
        m.box('Base', (-13, 0, -13), (13, 4, 13), plate('char', 0.4, False))
        m.box('Firebox', (-11, 4, -11), (11, 27, 11), plate('char', 0.46, True, margin=2))
        flange(m, 'W', neck=2)
        flange(m, 'E', neck=2)
        m.box('Door', (-7.5, 7, 10.5), (7.5, 23, 12.6), {'back': None, 'all': plate('iron', 0.54, False)})
        m.box('Glow', (-5, 13, 12), (5, 20, 13.2), {'back': None, 'all': light('fire', 0.62) if hot else smooth('char', 0.12)}, shade='fullbright' if hot else 'flat', key='Glow' + look, ao=not hot)
        for x in (-2.6, 0.9):
            m.box('Grate', (x, 12.6, 12.4), (x + 1.7, 20.4, 13.8), smooth('char', 0.4), key='Grate')
        m.box('Handle', (-4, 8.6, 12.4), (4, 10.6, 14.4), smooth('safety', 0.56))
        cylinder(m, 'Collar', 'y', (0, 0, 0), 13, 26.6, 30, ramp='char', v=0.44, n=12)
        cylinder(m, 'Vessel', 'y', (0, 0, 0), 12, 29.8, 52, v=0.58, n=12)
        cylinder(m, 'Band', 'y', (0, 0, 0), 12.7, 47, 50, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=12)
        cylinder(m, 'Dome', 'y', (0, 0, 0), 9.5, 51.8, 55, v=0.6, n=12)
        cylinder(m, 'Flue', 'y', (0, 0, -3), 4, 54.8, 62.5, ramp='char', v=0.44, cap=smooth('char', 0.1), n=8)
        cylinder(m, 'Cowl', 'y', (0, 0, -3), 5, 58.5, 60.5, ramp='char', v=0.5, n=8)

        def scale(c, hot=hot):
            c.fill('white', 0.72).edge(0.05, 0.1)
            for y in range(2, c.h - 3, 2):
                c.fill('char', 0.35, (c.w - 2, y, 1, 1))
            c.fill('char', 0.25, (1, 1, 3, c.h - 2))
            c.fill('valve', 0.6, (2, 2 if hot else c.h - 5, 1, c.h))
            c.fill('valve', 0.6, (1, c.h - 4, 3, 3))
        m.box('Thermometer', (-3.5, 32, 11), (3.5, 46, 13.2), {'front': scale, 'back': None, 'all': smooth('char', 0.4)}, key='Thermometer' + look)
    device('HyTech_Boiler', 'Boiler', 'Boiler', 'Burns fuel to heat the water that flows through it from side to side. Use it to add fuel and to see its temperature. Bursts above 40 m of pressure.',
           models, [(IRON, 8), (COPPER, 2), (PARTS, 1)], size=(1, 2, 1), heavy=True, looks={'On': {'light': '#c62'}}, boxes=[((-16, 0, -13), (16, 54, 13))])


# ==================================================================== the tank that grows
TANK_H = [('H0', '', False), ('H1', 'W', True), ('H2o', 'WE', True), ('H2a', 'WS', True), ('H3', 'WES', True), ('H4', 'WENS', False)]
TANK_V = [('Single', False, False), ('Bottom', True, False), ('Middle', True, True), ('Top', False, True)]  # above, below


def tank_shapes():
    """(state name, open sides, tank above, tank below, rotatable), as HyTech_Tank_Template.json has always had them."""
    return [(v + h, o, up, down, rot) for v, up, down in TANK_V for h, o, rot in TANK_H]


def tank():
    """A sectional steel tank: one pressed panel per block, dark posts and beams along its outer edges."""
    s = Sheet('Tank')
    models = {}
    pane, bar = plate('iron', 0.54, True, margin=5), smooth('char', 0.42)
    lid, floor = plate('iron', 0.56, True, margin=5), plate('char', 0.36, False)
    turn = {'S': 0, 'E': 90, 'N': 180, 'W': 270}
    for name, open_, above, below, _ in tank_shapes():
        m = models[name] = Model('Tank_' + name, s)
        walled = [f for f in 'WENS' if f not in open_]
        for f in walled:
            g = m.group('Wall' + f, (0, 0, 0), rot=('y', turn[f]) if turn[f] else None)
            m.box('Pane', (-16, 0, 13), (16, 32, 15), {'all': None, 'front': pane}, parent=g, key='Pane', ao=False)
            # a bar runs to the cell's edge on open sides, and stops at the corner post elsewhere
            left, right = {'S': 'WE', 'E': 'SN', 'N': 'EW', 'W': 'NS'}[f]
            a, b = -12 if left in walled else -16, 12 if right in walled else 16
            for on, y, k in ((not above, 28, 'Top'), (not below, 0, 'Bottom')):
                if on:
                    key = f'Bar{k}{int(b - a)}{"L" if a == -12 else ""}'
                    m.box('Bar' + k, (a, y, 12), (b, y + 4, 16), {'all': bar, 'ends': None, 'back': None}, parent=g, key=key, ao=False)
        for f, h in ('WN', 'WS', 'EN', 'ES'):
            if f in walled and h in walled:
                x, z = (-16 if f == 'W' else 12), (-16 if h == 'N' else 12)
                m.box('Post', (x, 0, z), (x + 4, 32, z + 4), bar, key='Post', ao=False)
        if not above:
            m.box('Lid', (-16, 29, -16), (16, 31, 16), {'all': None, 'top': lid}, ao=False)
            if not open_:
                m.box('Hatch', (-7, 30.9, -7), (7, 32, 7), plate('char', 0.42, True))
        if not below:
            m.box('Floor', (-16, 0.5, -16), (16, 2, 16), {'all': None, 'bottom': floor}, ao=False)
        if not walled:  # inside a big tank: a tie rod, so that no model is empty
            m.box('Tie_Rod', (-1, 0, -1), (1, 32, 1), smooth('char', 0.4), ao=False)
    FAMILY.update(sheet=s, models=models)


def tank_template():
    def rule(side, include):
        n, (x, y, z) = emit.DIRS[side]
        return {'Position': {'X': x, 'Y': y, 'Z': z}, 'IncludeOrExclude': 'Include' if include else 'Exclude',
                'FaceTags': {emit.DIRS[emit.OPPOSITE[side]][0]: ['HyTechTank']}}
    tags = {emit.DIRS[d][0]: ['PipeConnection', 'HyTechTank'] for d in 'EWSNUD'}
    return {'ConnectsToOtherMaterials': True, 'DefaultShape': 'SingleH0', 'Shapes': {
        name: {'FaceTags': tags, 'PatternsToMatchAnyOf': [
            {'Type': 'Custom', 'AllowedPatternTransformations': {'IsCardinallyRotatable': rot},
             'RulesToMatch': [rule(d, d in open_) for d in 'WENS'] + [rule('U', above), rule('D', below)]}]}
        for name, open_, above, below, rot in tank_shapes()}}


def finish(dry=False):
    """Writes the tank (not a device: its looks are the shapes of its own template). Returns its language lines."""
    s, models, bid = FAMILY['sheet'], FAMILY['models'], 'HyTech_Tank'
    if s.image is None:
        s.build()
    spec = dict(id=bid, kind='Tank', group='Metal', heavy=True, params={}, category=None, recipe=[(IRON, 4)], out=1, size=(1, 1, 1))
    tex = [{'Texture': s.path, 'Weight': 1}]
    states = {k: {'CustomModel': m.path, 'CustomModelTexture': tex} for k, m in models.items() if k != 'SingleH0'}
    rule = {'Type': 'CustomTemplate', 'TemplateShapeAssetId': bid + '_Template',
            'TemplateShapeBlockPatterns': {k: bid if k == 'SingleH0' else f'*{bid}_State_Definitions_{k}' for k in models}}
    item = emit._block_item(spec, models['SingleH0'], s, 'Full', None, {}, states, rule)
    if not dry:
        s.save()
        write_json(os.path.join(SERVER, 'Item', 'Items', bid + '.json'), item)
        write_json(os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates', bid + '_Template.json'), tank_template())
        write_png(os.path.join(COMMON, 'Icons', 'ItemsGenerated', bid + '.png'), render([(models['SingleH0'], s.image, (0, 0, 0), 0)], 64, ss=4))
    return [f'items.{bid}.name = Tank',
            f'items.{bid}.description = A steel tank that stores water. Tanks next to each other or on top of each other grow into one big tank. Pipes join on every side.']


def define():
    pump()
    big_pump(False)
    electric_pump()
    big_pump(True)
    generator()
    generator_medium()
    generator_large()
    spring()
    drain()
    pressure_source()
    flow_source()
    reservoir()
    vat_small()
    vat_medium()
    vat_large()
    boiler()
    tank()
