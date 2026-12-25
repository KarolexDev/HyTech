"""Water machines: turbines, pumps, spring, drain, flow source, reservoir, vats and the tank. Style: STYLE.md."""
import math
import os

from . import emit
from .base import write_json, write_png
from .emit import COIL, COPPER, IRON, MAGNET, PARTS, IDS, Animation, device
from .kit import COMMON, SERVER, Model, Sheet, render, spin
from .paint import fins, over, plate, shell, smooth
from .parts import cable_socket, cylinder, flange, lamp

BLOCKS = 'Blocks/HyTech/'
FAMILY = {}  # the tank's sheet and models, for finish()
PHASES = ('L1', 'L2', 'L3', 'N')

# Block parameters per machine: heads in m, flows in L/s, 9.81 W per m and L/s, volts phase to neutral.
# medium: 50 kW at about 100 m and 51 L/s; large: 500 kW at about 340 m and 150 L/s
TIERS = {  # simulated in TierTest; large electric pump: 230 m against a closed valve at 767 A per phase
    'HyTech_Generator': dict(phases=3.0, emfPerFlow=6.0, r=0.05, rInternal=0.5, maxPower=5000.0, burstHead=40.0),
    'HyTech_Generator_Medium': dict(phases=3.0, inertia=10.0, emfPerFlow=2.95, freqPerFlow=0.625, r=0.2, friction=0.05, rInternal=0.08, maxPower=50000.0, burstHead=120.0),
    'HyTech_Generator_Large': dict(phases=3.0, inertia=15.0, emfPerFlow=0.97, freqPerFlow=0.2, r=0.22, friction=0.065, rInternal=0.006, maxPower=500000.0, burstHead=400.0),
    'HyTech_Pump_Large': dict(head=240.0, r=0.005),
    'HyTech_Electric_Pump_Large': dict(phases=3.0, headPerAmp=0.1, r=0.01, rWinding=0.3, maxPower=600000.0),
}


# ==================================================================== shared
def coupling(m, at, r, x0, x1):
    """A shaft coupling along x whose facets alternate, so that one sees it turn: the group Shaft."""
    g = m.group('Shaft', at)
    w = r * math.tan(math.pi / 8)
    for i in range(4):
        col = smooth('steel', 0.52) if i % 2 else smooth('char', 0.4)
        m.box('Coupling', (x0 - at[0] + 0.02 * i, -r, -w), (x1 - at[0] - 0.02 * i, r, w), {'ends': smooth('char', 0.36), 'all': col},
              parent=g, rot=('x', 45 * i), key=f'Coupling{i % 2}_{r}').double = True


TURN = {'Slow': 0.5, 'Normal': 1.2, 'Fast': 2.5}
STATUS = {'Off': 'lime', 'Slow': 'yellow', 'Normal': 'lime', 'Fast': 'alarm'}


def turbine_looks(folder):
    anim = Animation(BLOCKS + folder + f'/{folder}_Spin.blockyanim', spin('Shaft', 'x', 1, 60))
    return {k: {'anim': anim, 'speed': v, 'sound': IDS['SFX_GENERATOR_' + k.upper()]} for k, v in TURN.items()}


def gauge_glass(m, at, yaw, half, y0, y1, level, tag=''):
    """An upright sight glass on a wall: `at` = (x, z) on the wall, yaw 0 looks south, 45 south-east."""
    g = m.group('Sight', (at[0], 0, at[1]), rot=('y', yaw) if yaw else None)
    ys = y0 + min(y1 - y0 - 1, max(1, round(level * (y1 - y0))))
    m.box('SightFrame', (-half - 1.5, y0 - 1.5, -2), (half + 1.5, y1 + 1.5, 1), smooth('char', 0.4), parent=g, key='SightFrame' + tag)
    m.box('SightAir', (-half + 0.1, ys - 0.5, 0.1), (half - 0.1, y1, 1.3), smooth('char', 0.14), parent=g, key=f'SightAir{tag}{ys}', ao=False)
    m.box('SightWater', (-half, y0, 0), (half, ys, 1.5), {'all': over(smooth('water', 0.62), lambda c: c.add(0.16, (0, 0, c.w, 1)))},
          parent=g, key=f'SightWater{tag}{ys}', ao=False)


def panel(m, name, lo, hi, paint, yaws=(45, 135, 225, 315), **kw):
    """The same small box on the diagonals of a one-block machine, between its flanges. z of lo, hi = distance from the axis."""
    for yaw in yaws:
        g = m.group(name + 'Side', (0, 0, 0), rot=('y', yaw))
        m.box(name, lo, hi, paint, parent=g, **{'key': name, **kw})


def vessel(m, name, lo, hi, cut, ramp, v, side=None):
    """An upright box with chamfered corners. side: another paint for the four walls."""
    paint, cap = side or smooth(ramp, v), lambda c: c.fill(ramp, v + 0.02)
    (x0, y0, z0), (x1, y1, z1) = lo, hi
    m.box(name, (x0 + cut, y0, z0), (x1 - cut, y1, z1), {'front': paint, 'back': paint, 'top': cap, 'bottom': cap, 'all': None}, key=name + 'A')
    m.box(name, (x0, y0 + 0.1, z0 + cut), (x1, y1 - 0.1, z1 - cut), {'ends': paint, 'top': cap, 'bottom': cap, 'all': None}, key=name + 'B')
    d = cut / 2
    for x, z, yaw in ((x1 - d, z1 - d, 45), (x1 - d, z0 + d, 135), (x0 + d, z0 + d, 225), (x0 + d, z1 - d, 315)):
        g = m.group(name + 'Corner', (x, 0, z), rot=('y', yaw))
        w = cut * math.sqrt(2) / 2
        m.box(name + 'Chamfer', (-w, y0 + 0.2, -w), (w, y1 - 0.2, 0), {'front': shell(ramp, v, vertical=True, ends=0.03), 'top': cap, 'bottom': cap, 'all': None}, parent=g, key=name + 'C')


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
        m.box('Box', (12, 26, -6), (26, 31, 6), plate('iron', 0.55, True, margin=1))
        lamp(m, (17, 31, -1), (21, 32, 1), 'lime', look == 'On')
        for x in (-3, 24):
            m.box('Foot', (x, 0, -9), (x + 6, 7, 9), plate('char', 0.42, False), key='Foot')
    device('HyTech_Pump', 'Pump', 'Pump', 'Pushes water from its left side to its right side and lifts it 6 m. Switch it on and off by hand.',
           models, [(IRON, 3), (PARTS, 1)], size=(2, 1, 1), heavy=True, looks={'On': {'sound': IDS['SFX_PUMP']}},
           boxes=[((-16, 3, -13), (48, 29, 13)), ((-3, 0, -9), (30, 32, 9))])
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
           looks={'On': {'anim': Animation(BLOCKS + 'Electric_Pump/Electric_Pump_On.blockyanim', spin('Shaft', 'x', 1, 60)), 'speed': 1.5, 'sound': IDS['SFX_PUMP']}},
           boxes=[((-16, 3, -13), (48, 29, 13)), ((27, 0, -16), (37, 32, 16))])


def big_pump(electric):
    """A long stage barrel at the bottom, its motor above it, both joined by a guarded drive at the east end."""
    name = 'Electric_Pump_Large' if electric else 'Pump_Large'
    s = Sheet(name)
    models = {}
    for look in ('Off', 'On'):
        m = models[look] = Model(f'{name}_{look}', s)
        m.box('Sole', (-14, 0, -13), (78, 3, 13), plate('char', 0.36, False))
        flange(m, 'W')
        flange(m, 'E', at=(64, 16, 0))
        cylinder(m, 'Barrel', 'x', (0, 16, 0), 11.5, -12.2, 76.2, v=0.55, n=8)
        for x in (-6, 12, 30):
            cylinder(m, 'Stage', 'x', (0, 16, 0), 13.2, x, x + 9, v=0.6, n=8)
        for x in (4, 40):
            m.box('Saddle', (x, 24, -9), (x + 7, 37, 9), plate('char', 0.4, False), key='Saddle')
        cylinder(m, 'Motor', 'x', (0, 46, 0), 13, 0, 48, paint=fins('char', 0.47, 5, True, 0.1), cap=smooth('char', 0.42), n=8)
        cylinder(m, 'Fan', 'x', (0, 46, 0), 13.8, -7, 3, v=0.52, n=8)
        coupling(m, (52, 46, 0), 7, 47.5, 57)
        m.box('Drive', (56, 26, -9), (68, 57, 9), plate('safety', 0.55, True, margin=2))
        m.box('Box', (16, 57, -6), (32, 62, 6), plate('iron', 0.55, True, margin=1))
        lamp(m, (22, 62, -1), (26, 63, 1), 'lime', look == 'On')
        if electric:
            for f in 'NS':
                cable_socket(m, f, at=(64, 16, 0), inner=9, colours=PHASES)
            m.box('Conduit', (69, 27.2, -4), (75, 30, 4), smooth('char', 0.42))
    anim = Animation(BLOCKS + f'{name}/{name}_On.blockyanim', spin('Shaft', 'x', 1, 60))
    boxes = [((-16, 0, -14), (80, 30, 14)), ((-7, 28, -14), (68, 63, 14))]
    if electric:
        boxes.append(((59, 11, -16), (69, 21, 16)))
        device('HyTech_' + name, 'ElectricPump', 'Large Electric Pump', 'A strong pump on three-phase current, for high-pressure pipes. Cables join at its right end, front and back. Too much power burns it out.',
               models, [(IRON, 10), (COIL, 6), (PARTS, 3)], size=(3, 2, 1), heavy=True, params=TIERS['HyTech_' + name],
               looks={'On': {'anim': anim, 'speed': 2.0, 'sound': IDS['SFX_PUMP']}}, boxes=boxes)
    else:
        device('HyTech_' + name, 'Pump', 'Large Pump', 'Lifts water by 240 m from its left side to its right side, enough for a large turbine. Only high-pressure pipes hold that.',
               models, [(IRON, 10), (COIL, 2), (PARTS, 3)], size=(3, 2, 1), heavy=True, params=TIERS['HyTech_' + name],
               looks={'On': {'anim': anim, 'speed': 2.0, 'sound': IDS['SFX_PUMP']}}, boxes=boxes)


# ==================================================================== turbines
def generator():
    s = Sheet('Generator')
    models = {}
    for look in STATUS:
        m = models[look] = Model('Generator_' + look, s)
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
        lamp(m, (1, 28.5, -1.5), (5, 30, 1.5), STATUS[look], look != 'Off')
    device('HyTech_Generator', 'Generator', 'Small Water Turbine', 'Water flowing through it from left to right makes three-phase current, up to 5 kW. The faster the flow, the higher the voltage. Bursts above 40 m of pressure.',
           models, [(IRON, 4), (COIL, 2), (MAGNET, 1), (PARTS, 1)], size=(2, 1, 1), heavy=True, icon='Normal', params=TIERS['HyTech_Generator'],
           looks=turbine_looks('Generator'), boxes=[((-16, 3, -13), (48, 29, 13)), ((-13, 0, -11), (45, 3, 11)), ((27, 11, -16), (37, 32, 16))])


def generator_medium():
    s = Sheet('Generator_Medium', max_width=384)
    models = {}
    Z = 16
    for look in STATUS:
        m = models[look] = Model('Generator_Medium_' + look, s)
        m.box('Condenser', (-12, 3, -11), (60, 30, 43), {'top': plate('iron', 0.55, False), 'bottom': None, 'all': plate('iron', 0.52, True, True, margin=3)})
        m.box('Bed', (60, 3, -8), (108, 24, 40), {'bottom': None, 'all': plate('char', 0.45, True, True, margin=3)})
        m.box('Sole', (-14, 0, -13), (110, 3, 45), plate('char', 0.36, False))
        for z in (0, 32):
            flange(m, 'W', at=(0, 16, z))
            flange(m, 'E', at=(96, 16, z))
        cylinder(m, 'High', 'x', (0, 42, Z), 13, -8, 12, v=0.56, n=12)
        cylinder(m, 'Mid', 'x', (0, 42, Z), 17, 12.3, 28, v=0.6, n=12)
        cylinder(m, 'Low', 'x', (0, 42, Z), 21, 28.3, 50, v=0.64, n=12)
        m.box('Joint_a', (-10, 40.5, Z - 17), (12, 43.5, Z + 17), plate('iron', 0.42, False))
        m.box('Joint_b', (12, 40.5, Z - 21), (28, 43.5, Z + 21), plate('iron', 0.42, False))
        m.box('Joint_c', (28, 40.5, Z - 25), (52, 43.5, Z + 25), plate('iron', 0.42, False))
        m.box('Guard', (50, 30, Z - 11), (62, 40, Z + 11), plate('safety', 0.56, True, margin=2))
        coupling(m, (56, 42, Z), 9, 49, 63)
        cylinder(m, 'Stator', 'x', (0, 42, Z), 18, 65, 100, paint=fins('char', 0.48, 5, True, 0.1), cap=plate('char', 0.42, False), n=12)
        cylinder(m, 'Shield_a', 'x', (0, 42, Z), 19.5, 62, 67, v=0.5, n=12)
        cylinder(m, 'Shield_b', 'x', (0, 42, Z), 19.5, 98, 104, v=0.5, n=12)
        cylinder(m, 'Stripe', 'x', (0, 42, Z), 18.6, 79, 86, ramp='safety', v=0.55, cap=smooth('safety', 0.5), n=12)
        for x in (66, 93):
            m.box('Saddle', (x, 23, Z - 15), (x + 8, 32, Z + 15), plate('char', 0.4, False), key='Saddle')
        m.box('Exciter', (104, 34, Z - 8), (110, 50, Z + 8), plate('char', 0.42, True))
        for x in (64, 96):
            for z, side in ((32, 'S'), (0, 'N')):
                cable_socket(m, side, at=(x, 16, z), inner=6, colours=PHASES)
        lamp(m, (79, 17, 39.5), (85, 20, 40.8), STATUS[look], look != 'Off')
    device('HyTech_Generator_Medium', 'Generator', 'Medium Water Turbine', 'A turbine set for three-phase current, up to 50 kW. Water flows in on the left and out on the right; cables join at the generator, front and back. Bursts above 120 m of pressure.',
           models, [(IRON, 16), (COIL, 6), (MAGNET, 3), (PARTS, 3)], size=(4, 2, 2), heavy=True, icon='Normal', params=TIERS['HyTech_Generator_Medium'],
           looks=turbine_looks('Generator_Medium'), boxes=[((-16, 0, -16), (112, 30, 48)), ((-10, 30, -9), (52, 63, 41)), ((52, 30, -4), (110, 62, 36))])
    return models


def generator_large():
    s = Sheet('Generator_Large', max_width=512)
    models = {}
    Y, Z = 54, 32
    for look in STATUS:
        m = models[look] = Model('Generator_Large_' + look, s)
        m.box('Sole', (-10, 0, -6), (202, 3.2, 70), {'top': None, 'all': plate('char', 0.34, False)})  # set back; its top is hidden
        m.box('Condenser', (-12, 3, -11), (108, 30, 75), {'top': plate('iron', 0.55, False), 'all': plate('iron', 0.52, True, True, margin=3)})
        m.box('Bed', (108, 3, -8), (204, 26, 72), {'left': None, 'all': plate('char', 0.45, True, True, margin=3)})
        for z in (0, 32, 64):
            flange(m, 'W', at=(0, 16, z))
            flange(m, 'E', at=(192, 16, z))
        # turbine: a slim high-pressure casing, the gland, the wide low-pressure casing
        cylinder(m, 'High', 'x', (0, Y, Z), 16, -8, 24, v=0.56, n=12)
        cylinder(m, 'Gland', 'x', (0, Y, Z), 9, 23, 41, ramp='char', v=0.42, n=8)
        cylinder(m, 'LowEnd', 'x', (0, Y, Z), 24, 38, 102, v=0.58, n=12)
        cylinder(m, 'Low', 'x', (0, Y, Z), 30, 47, 93, v=0.63, n=12)
        m.box('JointHigh', (-10, Y - 1.5, Z - 20), (26, Y + 1.5, Z + 20), plate('iron', 0.42, False))
        m.box('JointLow', (36, Y - 1.7, Z - 35), (104, Y + 1.7, Z + 35), plate('iron', 0.42, False))
        m.box('Pedestal', (-6, 29, Z - 11), (22, 42, Z + 11), plate('char', 0.4, False))
        # crossover pipe from the high- to the low-pressure casing
        cylinder(m, 'Riser', 'y', (8, 0, Z), 6, 66, 85, v=0.6, n=8)
        cylinder(m, 'Crossover', 'x', (0, 88.4, Z), 6.6, 1, 77, v=0.6, n=8)
        cylinder(m, 'Inlet', 'y', (70, 0, Z), 6, 80, 85, v=0.6, n=8)
        # coupling, generator, exciter
        m.box('Guard', (102, 29, Z - 13), (118, 49, Z + 13), plate('safety', 0.56, True, margin=2))
        coupling(m, (110, Y, Z), 11, 101, 119)
        cylinder(m, 'Shield_a', 'x', (0, Y, Z), 27.5, 118, 125, v=0.5, n=12)
        cylinder(m, 'Stator', 'x', (0, Y, Z), 25.5, 123, 180, paint=fins('char', 0.48, 5, True, 0.1), cap=plate('char', 0.42, False), n=12)
        cylinder(m, 'Stripe', 'x', (0, Y, Z), 26.2, 146, 156, ramp='safety', v=0.55, cap=smooth('safety', 0.5), n=12)
        cylinder(m, 'Shield_b', 'x', (0, Y, Z), 27.5, 178, 186, v=0.5, n=12)
        cylinder(m, 'Exciter', 'x', (0, Y, Z), 13, 185, 201, ramp='char', v=0.44, n=8)
        for x in (127, 166):
            m.box('Saddle', (x, 25, Z - 21), (x + 11, 38, Z + 21), plate('char', 0.4, False), key='Saddle')
        for x in (128, 160, 192):
            for z, side in ((64, 'S'), (0, 'N')):
                cable_socket(m, side, at=(x, 16, z), inner=6, colours=PHASES)
        lamp(m, (140, 18, 71.5), (148, 22, 72.8), STATUS[look], look != 'Off')
    device('HyTech_Generator_Large', 'Generator', 'Large Water Turbine', 'A power-plant turbine set for three-phase current, up to 500 kW. Water flows in on the left and out on the right; cables join at the generator, front and back. Bursts above 400 m of pressure.',
           models, [(IRON, 40), (COIL, 16), (MAGNET, 8), (PARTS, 8)], size=(7, 3, 3), heavy=True, icon='Normal', params=TIERS['HyTech_Generator_Large'],
           looks=turbine_looks('Generator_Large'),
           boxes=[((-16, 0, -16), (208, 30, 80)), ((-10, 30, 12), (36, 70, 52)), ((36, 30, -3), (104, 84, 67)), ((1, 70, 25), (77, 95, 39)), ((104, 30, 4), (186, 82, 60)), ((186, 41, 19), (201, 67, 45))])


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
           models, [(IRON, 5), (PARTS, 1)], heavy=True, sound=IDS['SFX_VALVE'], icon='H6', looks={k: {'sound': IDS['SFX_WATER_LOW']} for k in models})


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


DIGITS = {'0': ['###', '#.#', '#.#', '#.#', '###'], '1': ['.#.', '##.', '.#.', '.#.', '###'], '2': ['###', '..#', '###', '#..', '###'],
          '5': ['###', '#..', '###', '..#', '###']}


def flow_source():
    s = Sheet('Flow_Source')
    models = {}
    for look, num in (('Q5', '5'), ('Q20', '20'), ('Q50', '50'), ('Q1', '1')):
        m = models[look] = Model('Flow_Source_' + look, s)
        m.box('Base', (-13, 0, -13), (13, 4, 13), plate('char', 0.4, False))
        cylinder(m, 'Motor', 'y', (0, 0, 0), 11, 4, 22, paint=fins('char', 0.46, 4, False), cap=smooth('char', 0.42), n=8)
        cylinder(m, 'Head', 'y', (0, 0, 0), 11.8, 20, 27, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=8)
        for f in 'WENS':
            flange(m, f, neck=3)
        flange(m, 'U', neck=2)

        def digits(c, num=num):
            c.fill('char', 0.1)
            x0 = (c.w - 4 * len(num) + 1) // 2
            for i, ch in enumerate(num):
                for j, row in enumerate(DIGITS[ch]):
                    for k, on in enumerate(row):
                        if on == '#':
                            c.px(x0 + 4 * i + k, 2 + j, v=0.75, ramp='lime')
            c.light()
        panel(m, 'Display', (-4, 8, 10), (4, 17, 16.9), {'front': digits, 'all': smooth('char', 0.42)}, key='Display' + look)
    device('HyTech_Flow_Source', 'FlowSource', 'Metering Pump', 'Pushes the same amount of water into the pipes every second. Use it to choose 1, 5, 20 or 50 litres per second; the display shows the setting.',
           models, [(IRON, 4), (COPPER, 1), (PARTS, 1)], heavy=True, sound=IDS['SFX_CLICK'], icon='Q50')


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
        gauge_glass(m, (16, 46.5), 0, 3, 10, 52, level)
    device('HyTech_Reservoir', 'Reservoir', 'Reservoir', 'An open basin whose water level never changes, no matter how much you take out or pour in. Pipes join on every side. Use it to set the level: full, half or low.',
           models, [(IRON, 12), (PARTS, 1)], size=(2, 2, 2), heavy=True, sound=IDS['SFX_VALVE'], icon='Full')


FILLS = (0.07, 0.3, 0.5, 0.72, 0.95)


def vats(name):
    s = Sheet(name, BLOCKS + f'Vat/{name}_Texture.png', max_width=384)
    for i, level in enumerate(FILLS):
        yield f'Fill{i}', level, Model(f'{name}_Fill{i}', s)


def vat_small():
    models = {}
    for look, level, m in vats('Vat_Small'):
        models[look] = m
        m.box('Base', (-12, 0, -12), (12, 4, 12), plate('char', 0.4, False))
        cylinder(m, 'Body', 'y', (0, 0, 0), 13.2, 4, 27, v=0.58, n=8)
        for f in 'WENS':
            flange(m, f)
        flange(m, 'U', neck=2)
        for k, yaw in enumerate((45, 135, 225, 315)):
            a = math.radians(yaw)
            gauge_glass(m, (14.8 * math.sin(a), 14.8 * math.cos(a)), yaw, 2, 7, 24, level)
    device('HyTech_Vat_Small', 'Vat', 'Small Vat', 'A steel tank for 1000 litres. Pipes join on every side. The glasses between them show how full it is. Bursts above 15 m of pressure.', models,
           [(IRON, 4)], params={'burstHead': 15.0}, icon='Fill3')


def vat_medium():
    models = {}
    for look, level, m in vats('Vat_Medium'):
        models[look] = m
        m.box('Sole', (-14, 0, -14), (46, 4, 46), plate('char', 0.38, False))
        vessel(m, 'Body', (-14.5, 4, -14.5), (46.5, 60, 46.5), 5, 'iron', 0.54, plate('iron', 0.54, False))
        vessel(m, 'Band', (-14.9, 40, -14.9), (46.9, 44, 46.9), 5.2, 'safety', 0.55)
        m.box('Lid', (-9, 59, -9), (41, 63, 41), plate('char', 0.42, True, margin=3))
        low_flanges(m, 2)
        gauge_glass(m, (16, 46.5), 0, 3, 10, 54, level)
    device('HyTech_Vat_Medium', 'Vat', 'Medium Vat', 'A steel tank of 2 by 2 by 2 blocks for 8000 litres. Pipes join on every side. The glass at its front shows how full it is. Bursts above 25 m of pressure.',
           models, [(IRON, 12), (PARTS, 1)], size=(2, 2, 2), params={'burstHead': 25.0}, heavy=True, icon='Fill3')


def vat_large():
    models = {}
    for look, level, m in vats('Vat_Large'):
        models[look] = m
        m.box('Sole', (-12, 0, -12), (76, 3.2, 76), {'top': None, 'all': plate('char', 0.36, False)})
        m.box('Base', (-14.5, 3, -14.5), (78.5, 29, 78.5), {'top': plate('iron', 0.5, False), 'all': plate('iron', 0.52, True, True, margin=3)})
        vessel(m, 'Body', (-14.4, 28.5, -14.4), (78.4, 90, 78.4), 14, 'iron', 0.56, plate('iron', 0.56, False))
        vessel(m, 'Band', (-14.8, 72, -14.8), (78.8, 77, 78.8), 14.2, 'safety', 0.55)
        vessel(m, 'Lid', (-12, 89.5, -12), (76, 95, 76), 13, 'char', 0.42)
        low_flanges(m, 3)
        gauge_glass(m, (32, 78.4), 0, 4, 34, 86, level)
    device('HyTech_Vat_Large', 'Vat', 'Large Vat', 'A pressure tank of 3 by 3 by 3 blocks for 27000 litres. Pipes join its foot on every side, and its lid. The glass at its front shows how full it is. Bursts above 40 m of pressure.',
           models, [(IRON, 30), (PARTS, 3)], size=(3, 3, 3), params={'burstHead': 40.0}, heavy=True, icon='Fill3')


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
    flow_source()
    reservoir()
    vat_small()
    vat_medium()
    vat_large()
    tank()
