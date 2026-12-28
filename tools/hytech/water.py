"""Water machines: turbines, pumps, spring, drain, flow source, reservoir, vats, the boiler and the tank. Style: STYLE.md."""
import math
import os

import numpy as np

from . import dials, emit
from .base import write_json, write_png
from .emit import COIL, COPPER, IRON, MAGNET, PARTS, IDS, Animation, device
from .kit import COMMON, SERVER, Model, Sheet, render, spin
from .letters import write
from .paint import RAMP_IDS, enamel, fins, light, masonry, over, plate, rows, shell, smooth
from .parts import FACE, OPP, Panel, big_flange, cylinder, disc, flange, out, outlet, port, spinning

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


def hazard_edge(c):
    """The edge of a walkway: striped where one could step off, dark at its ends."""
    smooth('char', 0.42)(c)
    if c.w > 40:
        hazard(c)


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


def bolted(ramp='iron', v=0.5, margin=2):
    """A heavy plate with a bolt in every corner."""
    return over(smooth(ramp, v), lambda c: c.bolts(margin, 0.16))


def louvred(ramp='beige', v=0.6, part=0.5):
    """Sheet metal with a field of dark cooling slots in the middle of its larger faces."""
    def f(c):
        (enamel if ramp == 'beige' else smooth)(ramp, v)(c)
        if min(c.w, c.h) >= 12:
            n, h = int(c.w * 0.6) // 4, round(c.h * part)
            for i in range(n):
                x, y = (c.w - 4 * n + 2) // 2 + 4 * i, (c.h - h) // 2
                c.fill('char', 0.06, (x, y, 2, h)).add(0.07, (x + 2, y, 1, h)).add(0.05, (x, y + h, 2, 1))
    return f


def fence(m, x0, x1, y0, y1, z, half, t=2.4):
    """A yellow guard board on both sides of a turning coupling, open above, so that one sees it turn; z: the shaft, half: how far beside it."""
    for s in (-1, 1):
        m.box('Fence', (x0, y0, z + s * half - t / 2), (x1, y1, z + s * half + t / 2), over(smooth('safety', 0.54), lambda c: c.touched(c.w / 2, 1, 4)), key=f'Fence{s}')


def load_lamps(p, x, y, step, r=1.8, z=0):
    """Green: it works; amber: near its limit; red: over it. step: from one lamp to the next."""
    for i, (colour, lo, hi) in enumerate((('green', 0.002, 0.8), ('amber', 0.8, 0.95), ('red', 0.95, None))):
        p.lamp(x + step[0] * (i - 1), y + step[1] * (i - 1), colour, 'load', lo, hi, r=r, z=z)


# ==================================================================== pumps
def small_pump(m, x):
    """What the two small pumps share: a skid, the round pump casing with its square cover, a square motor from x on (the turbines' generators are
    round), two ducts past it and the square end piece the water leaves through."""
    m.box('Skid', (-13.5, 0, -12), (45.5, 4, 12), over(plate('char', 0.4, False), lambda c: c.bolts(3)))
    flange(m, 'W', neck=2)
    flange(m, 'E', at=(32, 16, 0), neck=2)
    cylinder(m, 'Volute', 'x', (0, 16, 0), 12.4, -10.6, 2, v=0.6, n=8)
    m.box('Cover', (-1, 3.8, -13.6), (4, 29.2, 13.6), bolted('iron', 0.48))
    m.box('Motor', (x + 1, 4.6, -10.4), (34, 26.6, 10.4), {'ends': None, 'top': enamel('beige', 0.62), 'all': louvred()})
    for i, a in enumerate((x, 32)):
        m.box('Shield', (a, 3.9, -12), (a + 3.6, 28, 12), bolted('char', 0.44), key=f'Shield{i}')
    m.box('End', (35.4, 4.4, -10), (42.4, 26.4, 10), smooth('iron', 0.56))
    for z in (-1, 1):
        m.box('Bypass', (3, 3.95, 10.4 * z - 2.4), (37, 8.6, 10.4 * z + 2.4), smooth('iron', 0.54), key=f'Bypass{z}')


def pump():
    """A workshop pump: pump casing, square motor, and on its back a big switch."""
    bid = 'HyTech_Pump'
    m = Model('Pump', Sheet('Pump'))
    small_pump(m, 5)
    p = Panel(m, bid, 'U', (20.3, 26.4, 0), 'Switch')
    p.box('Box', (-9, -7, -0.4), (9, 7, 2.6), over(smooth('char', 0.42), lambda c: c.touched(c.w * 0.7, c.h / 2, 5)))
    p.lamp(-4.6, 0, 'green', 'running', r=2, z=2.6)
    p.box('Lever', (1.6, -1.4, 1.6), (6.4, 1.4, 4.6), smooth('valve', 0.52), rot=('y', -24))
    device(bid, 'Pump', 'Pump', 'Pushes water from its left side to its right side and lifts it 6 m. Switch it on and off by hand; a green lamp burns while it runs.',
           {k: m for k in ('Off', 'On')}, [(IRON, 3), (PARTS, 1)], size=(2, 1, 1), heavy=True, looks={'On': {'sound': IDS['SFX_PUMP']}},
           boxes=[((-16, 0, -14), (48, 31, 14))])


def electric_pump():
    """The same pump for the mains: its motor stands apart, with the turning coupling between two yellow boards, and three lamps on its back."""
    bid = 'HyTech_Electric_Pump'
    m = Model('Electric_Pump', Sheet('Electric_Pump'))
    small_pump(m, 13.4)
    coupling(m, (8.7, 16.6, 0), 8, 3.4, 14)
    fence(m, 4.4, 13, 3.9, 17, 0, 10.8)
    for f in 'NSU':
        outlet(m, bid, f, at=(32, 16, 0), inner=11.6)
    p = Panel(m, bid, 'U', (21, 26.4, 0), 'Lamps')
    p.box('Box', (-3.4, -8.4, -0.4), (3.4, 8.4, 1.8), smooth('char', 0.42))
    load_lamps(p, 0, 0, (0, -5.2), r=1.7, z=1.8)
    device(bid, 'ElectricPump', 'Electric Pump', 'Pushes water from its left side to its right side as long as its cable gives power. More current lifts the water higher. The lamps show its load: green works, amber is near the limit, red is too much and burns it out.',
           {k: m for k in ('Off', 'On')}, [(IRON, 3), (COIL, 2), (PARTS, 1)], size=(2, 1, 1), heavy=True,
           looks=running('Electric_Pump'), boxes=[((-16, 0, -14), (48, 30, 14))])


def big_pump(electric):
    """The feed pump of a power station: below, a barrel of three stages between heavy plates; on the deck above it the switch cabinet, the motor and the
    gear case that brings the power down to the pump."""
    name = 'Electric_Pump_Large' if electric else 'Pump_Large'
    bid = 'HyTech_' + name
    m = Model(name, Sheet(name, max_width=384))
    Y = 46.5
    m.box('Sole', (-14, 0, -14.4), (78, 4, 14.4), bolted('char', 0.38, 3))
    big_flange(m, 'W')
    big_flange(m, 'E', at=(64, 16, 0))
    cylinder(m, 'Barrel', 'x', (0, 16.6, 0), 11.6, -12.2, 76.2, v=0.6, n=8)
    for i, x in enumerate((-12.1, 9, 30, 51)):                      # the plates that hold the stages together and carry the deck
        m.box('Plate', (x, 3.8, -13.4), (x + 6, 30.6, 13.4), bolted('iron', 0.46), key=f'Plate{i}')
    m.box('Deck', (-14.2, 29.8, -14.6), (78.2, 34, 14.6), {'top': plate('char', 0.42, False), 'all': rows(smooth('char', 0.44), 0, 0.12)})
    # motor, coupling, gear case
    cylinder(m, 'Motor', 'x', (0, Y, 0), 11.6, 17, 52, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=8)
    cylinder(m, 'Louvre', 'x', (0, Y, 0), 12.2, 26, 41, paint=fins('bakelite', 0.42, 3, True, 0.2), cap=smooth('bakelite', 0.38), n=8)
    for i, x in enumerate((15, 48)):
        m.box('Shield', (x, 33.8, -13), (x + 4.4, 59.6, 13), bolted('char', 0.44), key=f'Shield{i}')
    coupling(m, (57, Y, 0), 9, 51, 63)
    fence(m, 52.8, 61.2, 33.8, 46, 0, 11)
    m.box('Gear', (61.6, 33.8, -11.6), (76.6, 57, 11.6), plate('char', 0.46, True, True))
    m.box('GearTop', (63.4, 56.8, -8.6), (74.8, 60, 8.6), smooth('char', 0.5))
    # the switch cabinet
    m.box('Cabinet', (-13, 33.8, -10), (11.6, 58, 10), {'back': louvred(part=0.6), 'all': enamel('beige', 0.6, frame=True)})
    m.box('Hood', (-14, 57.6, -11.4), (12.6, 61.4, 11.4), {'top': louvred('char', 0.44, 0.5), 'all': smooth('char', 0.44)})
    p = Panel(m, bid, 'S', (-0.7, 46, 10), 'Board')
    if electric:
        p.box('Desk', (-8.6, -3.4, -0.4), (8.6, 3.4, 1.2), smooth('char', 0.36))
        load_lamps(p, 0, 0, (5.4, 0), r=1.9, z=1.2)
    else:
        p.box('Desk', (-6, -7, -0.4), (6, 7.6, 1.2), smooth('char', 0.36))
        p.lamp(0, 4, 'green', 'running', r=2, z=1.2)
        p.box('Lever', (-1.4, -5, 0.6), (1.4, 0.4, 3.8), smooth('valve', 0.52), rot=('x', -20))
    if electric:
        for f in 'NS':
            m.box('Entry', *out(f, 9, 12.4, 7, at=(68.6, 16, 0)), smooth('char', 0.42), key='Entry' + f)
            outlet(m, bid, f, at=(64, 16, 0), inner=12.4, colours=PHASES)
    models = {k: m for k in ('Off', 'On')}
    boxes = [((-16, 0, -15), (80, 62, 15))]
    if electric:
        device(bid, 'ElectricPump', 'Large Electric Pump', 'A strong pump on three-phase current, for high-pressure pipes. Cables join at its right end, front and back. The lamps show its load: green works, amber is near the limit, red is too much and burns it out.',
               models, [(IRON, 10), (COIL, 6), (PARTS, 3)], size=(3, 2, 1), heavy=True, params=TIERS[bid],
               looks=running(name), boxes=boxes)
    else:
        device(bid, 'Pump', 'Large Pump', 'Lifts water by 240 m from its left side to its right side, enough for a large turbine. Switch it on and off by hand. Only high-pressure pipes hold that.',
               models, [(IRON, 10), (COIL, 2), (PARTS, 3)], size=(3, 2, 1), heavy=True, params=TIERS[bid],
               looks=running(name), boxes=boxes)


# ==================================================================== turbines
def generator():
    """The smallest turbine set, five plain parts on a skid: the round blue casing, the turning coupling, the motor between two dark shields and the
    end piece the water leaves through. The water flows below the motor in one broad duct."""
    bid = 'HyTech_Generator'
    m = Model('Generator', Sheet('Generator'))
    m.box('Skid', (-13.5, 0, -12), (45.5, 4, 12), smooth('char', 0.4))
    flange(m, 'W', neck=2)
    flange(m, 'E', at=(32, 16, 0), neck=2)
    cylinder(m, 'Casing', 'x', (0, 16, 0), 12, -11, 7, v=0.6, n=8)
    coupling(m, (11, 16, 0), 6, 6, 16)
    m.box('Duct', (4, 3.8, -10.4), (37, 9, 10.4), smooth('iron', 0.54))
    m.box('Motor', (17, 6, -9.4), (34, 25.4, 9.4), louvred('beige', 0.6))
    for i, x in enumerate((15, 32)):
        m.box('Shield', (x, 3.6, -11.4), (x + 3.6, 27.6, 11.4), smooth('char', 0.44), key=f'Shield{i}')
    m.box('End', (35.4, 4.4, -10), (42.4, 26.6, 10), smooth('iron', 0.56))
    for f in 'NSU':
        port(bid, f, 'cable', 9, (32, 16, 0), PHASES)
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device(bid, 'Generator', 'Small Water Turbine', 'Water flowing through it from left to right makes three-phase current, up to 5 kW. Cables join at its motor, on both sides and on top. The faster the flow, the higher the voltage. Bursts above 40 m of pressure.',
           models, [(IRON, 4), (COIL, 2), (MAGNET, 1), (PARTS, 1)], size=(2, 1, 1), heavy=True, icon='Normal', params=TIERS[bid],
           looks=turbine_looks('Generator'), boxes=[((-16, 0, -13), (48, 28.5, 13))])


def generator_medium():
    """Three casings that grow from step to step on a blue condenser, the turning coupling, and the round generator between square shields on its own bed."""
    bid = 'HyTech_Generator_Medium'
    m = Model('Generator_Medium', Sheet('Generator_Medium', max_width=384))
    Y, Z = 42, 16
    m.box('Sole', (-14, 0, -13), (110, 4, 45), plate('char', 0.36, False))
    m.box('Condenser', (-12, 3.8, -11), (60, 27, 43), {'top': plate('iron', 0.5, False), 'bottom': None, 'all': rows(plate('iron', 0.55, True, False, margin=3), 11)})
    m.box('Deck', (-13, 26.4, -12), (61, 31, 44), {'top': plate('iron', 0.5, False), 'all': rows(smooth('iron', 0.46), 12, 0.14)})
    m.box('Bed', (59.8, 3.8, -8), (108, 26, 40), {'bottom': None, 'all': plate('char', 0.42, True, True, margin=3)})
    for z in (0, 32):
        flange(m, 'W', at=(0, 16, z))
        flange(m, 'E', at=(96, 16, z))
    for name, r, x0, x1, v in (('High', 13.5, -9, 9, 0.6), ('Mid', 16.4, 8, 25, 0.6), ('Low', 19.6, 24, 47, 0.62)):
        cylinder(m, name, 'x', (0, Y, Z), r, x0, x1, v=v, n=12)
        m.box('Joint' + name, (x0 - 1, Y - 2.4, Z - r - 3.4), (x1 + 0.6, Y + 2.4, Z + r + 3.4), rows(smooth('iron', 0.44), 0, 0.2), key='Joint' + name)
    m.box('Collar', (22.4, 30, Z - 18.6), (27, 60.6, Z + 18.6), bolted('iron', 0.48))
    m.box('EndPlate', (45.6, 30, Z - 21), (50.4, 62, Z + 21), bolted('iron', 0.48, 3))
    # the coupling under its guard, the generator
    coupling(m, (56, Y, Z), 13, 49, 63)
    fence(m, 50.8, 61.6, 25.8, 43, Z, 16.6, 3)
    cylinder(m, 'Stator', 'x', (0, Y, Z), 17.4, 65, 101, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
    cylinder(m, 'Louvre', 'x', (0, Y, Z), 18.2, 76, 90, paint=fins('bakelite', 0.42, 3, True, 0.2), cap=smooth('bakelite', 0.4), n=12)
    for i, x in enumerate((62, 97)):
        m.box('Shield', (x, 25, Z - 20), (x + 6, 61.6, Z + 20), bolted('char', 0.44, 3), key=f'Shield{i}')
    cylinder(m, 'Exciter', 'x', (0, Y, Z), 9.5, 102, 110, ramp='bakelite', v=0.46, n=8)
    for x in (64, 96):
        for z, side in ((32, 'S'), (0, 'N')):
            outlet(m, bid, side, at=(x, 16, z), inner=8, colours=PHASES)
    p = Panel(m, bid, 'S', (24, 15.6, 43), 'Board')
    p.box('Desk', (-16, -6.4, -0.5), (16, 6.4, 1.8), over(enamel('beige', 0.62), lambda c: c.edge(0.05, 0.05)))
    load_lamps(p, 0, 0, (10, 0), r=3, z=1.8)
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device(bid, 'Generator', 'Medium Water Turbine', 'A turbine set for three-phase current, up to 50 kW. Water flows in on the left and out on the right; cables join at the generator, front and back. The lamps show its load: green works, amber is near the limit, red is too much. Bursts above 120 m of pressure.',
           models, [(IRON, 16), (COIL, 6), (MAGNET, 3), (PARTS, 3)], size=(4, 2, 2), heavy=True, icon='Normal', params=TIERS[bid],
           looks=turbine_looks('Generator_Medium'), boxes=[((-16, 0, -13), (112, 62.5, 45))])
    return models


def rail(m, x0, x1, z, y, h=13, n=4, t=1.1):
    """A handrail along x: n strong posts, two bars."""
    for i, k in enumerate((0.5, 1)):
        m.box('Rail', (x0 - t, y + h * k - 2 * t, z - t), (x1 + t, y + h * k, z + t), smooth('safety', 0.54), key=f'Rail{i}')
    for i in range(n):
        x = x0 + (x1 - x0) * i / (n - 1)
        m.box('RailPost', (x - t + 0.1, y, z - t + 0.1), (x + t - 0.1, y + h - t, z + t - 0.1), smooth('safety', 0.48), key=f'RailPost{i % 2}')


def steps(m, side, at, h, w=11, pitch=7):
    """A ladder of few strong bars on a wall; at: the middle of its foot on the wall."""
    p = Panel(m, '', side, at, 'Ladder')
    for s in (-1, 1):
        p.box('Stile', (s * w / 2 - 1.1, 0, -0.4), (s * w / 2 + 1.1, h, 3.4), smooth('steel', 0.42), key=f'Stile{s}')
    for i in range(int((h - 2) // pitch)):
        p.box('Rung', (-w / 2, 4 + pitch * i, 1.2), (w / 2, 6 + pitch * i, 3), {'ends': None, 'all': smooth('steel', 0.54)}, key=f'Rung{i % 3}')


def generator_large():
    """The turbine set of a power station. On the condenser: the slim high-pressure casing, the crossover pipe, the wide low-pressure casing between two
    walkways with railings, a ladder up to them. On its bed: the generator with its exciter."""
    bid = 'HyTech_Generator_Large'
    m = Model('Generator_Large', Sheet('Generator_Large', max_width=512))
    Y, Z, S, N = 54, 32, 75, -11                                    # the shaft; the long sides
    m.box('Sole', (-13, 0, N - 3), (206, 4, S + 3), plate('char', 0.34, False))
    m.box('Condenser', (-12, 3.8, N), (108, 30, S), {'top': plate('iron', 0.5, False), 'all': rows(plate('iron', 0.54, True, False, margin=3), 20)})
    for i, x in enumerate((-13, 28, 100)):                          # buttresses that carry the walkways
        m.box('Buttress', (x, 3.6, N - 1.4), (x + 7, 29.6, S + 1.4), smooth('iron', 0.45), key=f'Buttress{i}')
    m.box('Bed', (107.8, 3.8, N + 1), (204, 30, S - 1), {'left': None, 'all': plate('char', 0.42, True, True, margin=3)})
    big_flange(m, 'W', at=(0, 16, Z))
    big_flange(m, 'E', at=(192, 16, Z))
    # the casings
    m.box('Pedestal', (-8, 29, Z - 13), (22, 44, Z + 13), plate('char', 0.42, False))
    cylinder(m, 'High', 'x', (0, Y, Z), 16, -10, 25, v=0.6, n=12)
    m.box('JointHigh', (-11.5, Y - 2.6, Z - 20), (26.5, Y + 2.6, Z + 20), rows(smooth('iron', 0.45), 0, 0.2))
    cylinder(m, 'Gland', 'x', (0, Y, Z), 10, 24, 41, ramp='char', v=0.44, n=8)
    cylinder(m, 'LowEnd', 'x', (0, Y, Z), 22.6, 37, 101, v=0.6, n=12)
    cylinder(m, 'Low', 'x', (0, Y, Z), 28.6, 45, 93, v=0.63, n=12)
    for x in (53, 80):
        cylinder(m, f'Rib{x}', 'x', (0, Y, Z), 30.4, x, x + 5, v=0.47, n=12)
    m.box('JointLow', (35.4, Y - 3, Z - 34), (102.6, Y + 3, Z + 34), rows(smooth('iron', 0.45), 0, 0.2))
    # crossover pipe from the high- to the low-pressure casing
    cylinder(m, 'Riser', 'y', (15, 0, Z), 6.4, 66, 82, v=0.6, n=8)
    cylinder(m, 'Crossover', 'x', (0, 86, Z), 6.8, 14, 70, v=0.6, n=8)
    for i, x in enumerate((15, 69)):                                # its elbows are cast blocks
        m.box('Elbow', (x - 8.4, 77.4, Z - 8.4), (x + 8.4, 93, Z + 8.4), bolted('iron', 0.5), key=f'Elbow{i}')
    m.box('Governor', (-9, 64, Z - 9), (4.6, 78, Z + 9), plate('char', 0.46, True))
    m.box('GovernorCap', (-7, 77.8, Z - 6.4), (2.6, 82, Z + 6.4), smooth('valve', 0.48))
    # walkways left and right of the casings
    for i, (z0, z1, zr) in enumerate(((61.5, S + 2, S), (N - 2, 2.5, N))):
        m.box('Walkway', (-14, 29.2, z0), (107, 32.6, z1), {'top': grating, 'bottom': None, 'all': hazard_edge}, key=f'Walkway{i}')
        rail(m, -12, 80 if i == 0 else 105, zr, 32, 14, 4)
    steps(m, 'S', (92, 3.8, S), 41)
    # coupling, generator, exciter
    coupling(m, (110, Y, Z), 18, 99, 119)
    fence(m, 103.4, 116.4, 29.8, 54, Z, 23, 4)
    cylinder(m, 'Stator', 'x', (0, Y, Z), 25, 121, 183, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
    cylinder(m, 'Louvre', 'x', (0, Y, Z), 26, 137, 166, paint=fins('bakelite', 0.42, 3, True, 0.2), cap=smooth('bakelite', 0.4), n=12)
    for i, x in enumerate((117, 178)):
        m.box('Shield', (x, 29, Z - 29), (x + 8.4, 83, Z + 29), bolted('char', 0.44, 4), key=f'Shield{i}')
    cylinder(m, 'Exciter', 'x', (0, Y, Z), 13, 185, 199, ramp='bakelite', v=0.46, n=8)
    m.box('ExciterFoot', (187.6, 29, Z - 9), (196, 46, Z + 9), smooth('char', 0.42))
    for x in (128, 160, 192):
        for side, z in (('S', 64), ('N', 0)):
            outlet(m, bid, side, at=(x, 16, z), inner=10, colours=PHASES)
    p = Panel(m, bid, 'S', (64, 17, S), 'Board')
    p.box('Desk', (-25, -8.6, -0.5), (25, 8.6, 2.2), over(enamel('beige', 0.62, frame=True), lambda c: c.bolts(4)))
    load_lamps(p, 0, 0, (14, 0), r=3.8, z=2.2)
    hatch(m, 'S', (8, 17, S), 9)
    hatch(m, 'N', (66, 17, N), 9)
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device(bid, 'Generator', 'Large Water Turbine', 'A power-plant turbine set for three-phase current, up to 500 kW. Water flows in on the left and out on the right; cables join at the generator, front and back. The lamps show its load: green works, amber is near the limit, red is too much. Bursts above 400 m of pressure.',
           models, [(IRON, 40), (COIL, 16), (MAGNET, 8), (PARTS, 8)], size=(7, 3, 3), heavy=True, icon='Normal', params=TIERS[bid],
           looks=turbine_looks('Generator_Large'),
           boxes=[((-16, 0, -15), (208, 93, 79))])


# ==================================================================== sources and drains
DROP, WHITE = (74, 156, 214), (238, 241, 236)


def droplet(x, y, grow=0.0):
    """A drop with its tip up, in a square from -1 to 1."""
    r, cy = 0.56, -0.3                                              # the round part; above it two straight flanks to the tip
    d, tip = np.hypot(x, y - cy), 0.88
    a = math.acos(r / (tip - cy))                                   # where the flanks touch it
    flank = (np.abs(x) * math.sin(a) + (y - cy) * math.cos(a) <= r + grow) & (y > cy + r * math.cos(a) - 0.02)
    return (d <= r + grow) | flank


def bars(*boxes):
    """Upright rectangles (x0, y0, x1, y1)."""
    return lambda x, y: np.any([(x >= a) & (x <= c) & (y >= b) & (y <= d) for a, b, c, d in boxes], 0)


def heads(x, y):
    """Two arrow heads to the right."""
    return np.any([(np.abs(x - x0 + np.abs(y + 0.3)) <= 0.1) & (np.abs(y + 0.3) <= 0.3) for x0 in (0.06, 0.32)], 0)


def rise(x, y):
    """An arrow up."""
    return bars((-0.09, -0.66, 0.09, -0.08))(x, y) | (y <= 0.16 - np.abs(x) * 1.0) & (y >= -0.16) & (np.abs(x) <= 0.32)


SIGNS = {'plus': bars((-0.33, -0.39, 0.33, -0.21), (-0.09, -0.63, 0.09, 0.03)), 'minus': bars((-0.33, -0.39, 0.33, -0.21)), 'rise': rise, 'flow': heads}


def signed(base, sign):
    """A plate with a large drop on it, and in the drop what the block does with the water."""
    def f(c):
        base(c)
        if min(c.w, c.h) >= 12:
            c.sign(lambda x, y: droplet(x, y, 0.1), WHITE).sign(droplet, DROP).sign(SIGNS[sign], WHITE)
    return f


def source_body(m, bid, foot, body, sign):
    """What the sources and the drain have in common, as wide as a large pipe's flange: a foot, a square blue body, and on every side a plate with
    the block's sign, behind which a pipe can join."""
    m.box('Foot', (-15.6, 0, -15.6), (15.6, foot[0], 15.6), foot[1])
    m.box('Body', (-14, foot[0] - 0.2, -14), (14, 25, 14), {'top': None, 'bottom': None, 'all': body})
    y0, y1 = foot[0] + 0.6, 24
    for f in 'WENS':
        lo, hi = out(f, 13.8, 15, 10.4, at=(0, 16, 0))
        m.box('Plate', (lo[0], y0, lo[2]), (hi[0], y1, hi[2]), {FACE[OPP[f]]: None, FACE[f]: signed(smooth('iron', 0.5), sign), 'all': smooth('iron', 0.5)}, key='Plate' + f, dense=2)
        port(bid, f, 'pipe', 12)


def source(bid, sign, foot, body, head, posts=None):
    """An endless source: the common body under a heavy head, whose top carries the sign in large."""
    m = Model(bid[7:], Sheet(bid[7:]))
    source_body(m, bid, foot, body, sign)
    m.box('Head', (-15.2, 24, -15.2), (15.2, 28.6, 15.2), head)
    if posts:
        for x in (-1, 1):
            for z in (-1, 1):
                m.box('Post', (x * 13 - 2.2, foot[0] - 0.3, z * 13 - 2.2), (x * 13 + 2.2, 24.2, z * 13 + 2.2), posts, key=f'Post{x}{z}')
    m.box('Sign', (-12, 28.4, -12), (12, 30, 12), {'bottom': None, 'top': signed(smooth('iron', 0.42), sign), 'all': smooth('iron', 0.5)}, dense=2)
    port(bid, 'U', 'pipe', 12)
    return m


def cross_handle(m, at, r, t=1.5, h=2):
    """A hand wheel for small devices: two crossed bars around a hub, lying flat."""
    x, y, z = at
    for i, (a, b) in enumerate(((r, t), (t, r))):
        m.box('Handle', (x - a, y + 0.1 * i, z - b), (x + a, y + h - 0.1 * i, z + b), over(smooth('valve', 0.54), lambda c: c.touched(c.w / 2, c.h / 2, 5)), key=f'Handle{i}')


def spring():
    """A wellhead: the steel casing on the stone ring of its well."""
    bid = 'HyTech_Spring'

    def well(c):
        masonry('stone', 0.46, 10, 5)(c)
        c.worn = None
    m = source(bid, 'plus', (6, well), plate('iron', 0.55, False), smooth('iron', 0.47))
    looks = ('H3', 'H6', 'H1')
    device(bid, 'Spring', 'Wellhead', 'A drilled well that never runs dry. It pushes water into pipes on any side. Use it to set the pressure: 1, 3 or 6 m.',
           {k: m for k in looks}, [(IRON, 5), (PARTS, 1)], heavy=True, icon='H6', looks={k: {'sound': IDS['SFX_WATER_LOW']} for k in looks})


def pressure_source():
    """The common body held by four corner posts, as something under pressure is."""
    bid = IDS['PRESSURE_SOURCE']
    m = source(bid, 'rise', (5, smooth('char', 0.4)), plate('iron', 0.56, False), smooth('char', 0.46), smooth('char', 0.44))
    device(bid, 'PressureSource', 'Pressure Source', 'Keeps the pressure of the water constant, however much flows. Use it to set any height of water from 0 to 1000 m (10 m are about 1 bar).',
           {k: m for k in ('H10', 'H50', 'H200', 'H2')}, [(IRON, 5), (COPPER, 1), (PARTS, 1)], heavy=True, icon='H50')


def flow_source():
    """A metering pump: the common body under a motor housing in enamel."""
    bid = IDS['FLOW_SOURCE']
    m = source(bid, 'flow', (5, smooth('char', 0.4)), plate('iron', 0.55, False), enamel('beige', 0.62))
    device(bid, 'FlowSource', 'Flow Source', 'Keeps the flow constant: it pushes the same amount of water into the pipes every second, up to a height of 30 m. Use it to set any flow from 0 to 1000 litres per second and to see what really flows.',
           {k: m for k in ('Q5', 'Q20', 'Q50', 'Q1')}, [(IRON, 4), (COPPER, 1), (PARTS, 1)], heavy=True, icon='Q50')


def drain():
    """The counterpart of the sources: the same wide body, open above. A heavy curb around a steel grid over dark water."""
    bid = 'HyTech_Drain'
    m = Model('Drain', Sheet('Drain'))
    source_body(m, bid, (5, smooth('char', 0.4)), plate('iron', 0.55, False), 'minus')

    def grid(c):
        c.fill('water', 0.2).brush(0.05, 9)
        c.worn = None
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        bar = (xx % 6 < 2) | (yy % 6 < 2)
        c.r[bar], c.v[bar] = RAMP_IDS['char'], 0.42
        c.v[(xx % 6 == 0) | (yy % 6 == 0)] += 0.06
    m.box('Grid', (-11.5, 23, -11.5), (11.5, 26, 11.5), {'top': grid, 'all': None})
    for s in (-1, 1):
        m.box('CurbX', (-15.2, 24, s * 13.2 - 2), (15.2, 29.4, s * 13.2 + 2), smooth('char', 0.45), key=f'CurbX{s}')
        m.box('CurbZ', (s * 13.2 - 1.9, 24.1, -11.4), (s * 13.2 + 1.9, 29.2, 11.4), {'front': None, 'back': None, 'all': smooth('char', 0.45)}, key=f'CurbZ{s}')
    port(bid, 'U', 'pipe', 9)
    device(bid, 'Drain', 'Drain', 'Water that reaches it runs off into the ground. Takes pipes of any size on every side and on top.', m, [(IRON, 3)])


# ==================================================================== standing water
def low_flanges(m, n):
    """Flanges on the lowest layer of a machine n x n cells wide."""
    for i in range(n):
        for f, at in (('W', (0, 16, 32 * i)), ('E', (32 * n - 32, 16, 32 * i)), ('N', (32 * i, 16, 0)), ('S', (32 * i, 16, 32 * n - 32))):
            flange(m, f, at=at)


def reservoir():
    """An open basin of steel plates between four heavy posts, a thick coping around the water; over it a gangway with the inlet valve, and the red float that
    works it."""
    bid = 'HyTech_Reservoir'
    s = Sheet('Reservoir', max_width=384)
    models = {}
    wall, inner = over(plate('iron', 0.55, False), lambda c: c.seam(x=c.w // 2, amp=0.12)), smooth('iron', 0.38)
    T, low, high = 54, 13, 47                                       # the upper edge of the walls; the water's surface empty and full

    def ripples(c):
        smooth('water', 0.6, 0.05)(c)
        c.worn = None
        for _ in range(26):
            x, y, n = c.rng.integers(2, c.w - 12), c.rng.integers(2, c.h - 2), c.rng.integers(4, 11)
            c.add(0.07, (x, y, n, 1)).add(0.05, (x + 2, y + 1, n - 3, 1))
    for look, level in (('Full', 0.95), ('Half', 0.5), ('Low', 0.2)):
        m = models[look] = Model('Reservoir_' + look, s)
        m.box('Sole', (-15.2, 0, -15.2), (47.2, 4, 47.2), plate('char', 0.38, False))
        for k, z in (('N', -13.6), ('S', 41.6)):
            m.box('Wall' + k, (-13.6, 3.8, z), (45.6, T, z + 4), {'front' if k == 'N' else 'back': inner, 'all': wall})
        for k, x in (('W', -13.5), ('E', 41.5)):
            m.box('Wall' + k, (x, 3.8, -9.8), (x + 4, T - 0.1, 41.8), {'right' if k == 'W' else 'left': inner, 'front': None, 'back': None, 'all': wall})
        for i, x in enumerate((-15, 42)):
            for j, z in enumerate((-15, 42)):
                m.box('Post', (x, 3.6, z), (x + 5, T, z + 5), smooth('char', 0.44), key=f'Post{i}{j}')
        for i, y in enumerate((30,)):                               # a hoop that holds the walls against the water
            m.box('HoopN', (-10.2, y, -15), (42.2, y + 5, -13), rows(smooth('iron', 0.45), 8, 0.16))
            for x in (-15, 45):
                m.box('HoopX', (x, y, -10.2), (x + 2, y + 5, 42.2), rows(smooth('iron', 0.45), 8, 0.16), key=f'HoopX{x}')
        for i, z in enumerate((-15.7, 40.2)):
            m.box('CopeX', (-15.7, T - 0.6, z), (47.7, T + 4, z + 7.5), smooth('char', 0.46), key=f'CopeX{i}')
        for i, x in enumerate((-15.7, 40.2)):
            m.box('CopeZ', (x, T - 0.5, -8.3), (x + 7.5, T + 3.9, 40.3), {'front': None, 'back': None, 'all': smooth('char', 0.46)}, key=f'CopeZ{i}')
        low_flanges(m, 2)
        y = low + (high - low) * level
        m.box('Water', (-9.9, y - 2, -9.9), (41.9, y, 41.9), {'top': ripples, 'all': None}, key='Water', ao=False)
        # the gangway across the rear, on it the inlet valve; its float lies on the water
        m.box('Gangway', (-9, T + 0.2, -9), (41, T + 3, 5), {'top': grating, 'bottom': smooth('char', 0.2), 'all': hazard_edge})
        m.box('InletPipe', (12, y - 3, -6), (20, T + 1, 2), smooth('iron', 0.56), key='InletPipe' + look)
        m.box('Bonnet', (11, T + 2.8, -7), (21, T + 5, 3), bolted('iron', 0.48))
        cross_handle(m, (16, T + 5, -2), 6.4, 1.3, 1.8)
        m.box('FloatArm', (15, y + 1, 1.6), (17, y + 3, 14), smooth('brass', 0.46), key='FloatArm')
        m.box('Float', (10, y - 1, 12), (22, y + 4.6, 20), over(smooth('valve', 0.54), lambda c: c.add(0.06, (0, 0, c.w, 2))), key='Float')
        level_glass(m, bid, 15.4, 45.6, low, high, int(level * 5))
    device(bid, 'Reservoir', 'Reservoir', 'An open basin whose water level never changes, no matter how much you take out or pour in. Pipes join on every side. Use it to set the level: full, half or low; the scale counts in tenths.',
           models, [(IRON, 12), (PARTS, 1)], size=(2, 2, 2), heavy=True, icon='Full', boxes=[((-15.7, 0, -15.7), (47.7, 60, 47.7))])


def still_water(c):
    """Water behind glass, one even colour: the block's part and the moving float must look the same where they meet."""
    c.fill('water', 0.62)
    c.worn = None


def water_float(block, low, high, half, deep):
    """dials.column without the edge at its lower end: only the surface is lit, so that the float runs on into the water below it."""
    h = (high[1] - low[1]) / 5 + 0.6

    def draw(m):
        m.box('Water', (-2 * half, -2 * h, -deep), (2 * half, 0, deep), {'bottom': None, 'all': over(still_water, lambda c: c.add(0.18, (0, 0, c.w, 1)))}, shade='flat', ao=False)
    name = dials._model(f'Level_{half:g}x{h:.1f}_0'.replace('.', 'p'), draw)
    dials._add(block, type='FLOAT', model=name, at=dials._r(low), to=dials._r(high), side='SOUTH', key='fill', max=1)


def level_glass(m, block, x, z, y0, y1, fifth):
    """A tall sight glass on a south wall with its scale to the right (tenths), between two dark blocks. The block draws whole fifths of the
    water (`fifth`: 0 to 4), the surface is a float that moves with the level; the lower one hides its end when the basin is low."""
    a, half, h = x - 6.2, 2.6, (y1 - y0) / 5
    x0, x1 = a + 0.9, a + 0.9 + 2 * half

    def scale(c):
        c.fill('ceramic', 0.76).edge(0.05, 0.1)
        c.worn = None
        for n in range(1, 10):
            y = round(y1 - (y0 + n / 10 * (y1 - y0)))
            c.fill('char', 0.2, (0, y, 2 if n in (2, 5, 8) else 1, 1))
            if n in (2, 5, 8):
                write(c, str(n), 3, y - 2, 'char', 0.2)
    m.box('SightBack', (a, y0 - 1, z - 1), (x1 + 0.9, y1 + 1, z + 0.5), smooth('char', 0.16), key='SightBack')
    for n, y, q in (('Foot', y0 - h - 1, y0), ('Top', y1, y1 + 3)):
        m.box('Sight' + n, (a - 0.6, y, z - 1), (x1 + 7.4, q, z + 2.2), smooth('char', 0.46), key='Sight' + n)
    m.box('Scale', (x1 + 0.8, y0 - 0.2, z - 1), (x1 + 6.8, y1 + 0.2, z + 1.4), {'front': scale, 'back': None, 'all': smooth('ceramic', 0.6)}, key='Scale', ao=False)
    if fifth:
        m.box('SightWater', (x0 + 0.1, y0 - 0.2, z + 0.4), (x1 - 0.1, y0 + h * fifth, z + 1.7), still_water, key=f'SightWater{fifth}', ao=False)
    mid = (x0 + x1) / 2
    water_float(block, (mid, y0, z + 0.9), (mid, y1, z + 0.9), half - 0.05, 0.9)


def hatch(m, side, at, r):
    """A square manhole cover with a yellow grip."""
    p = Panel(m, '', side, at, 'Hatch')
    p.box('Frame', (-r, -r, -0.5), (r, r, 1.8), bolted('iron', 0.46))
    p.box('Cover', (-r + 3, -r + 3, 1.6), (r - 3, r - 3, 3), over(smooth('iron', 0.62), lambda c: c.inset(2) if c.h > 8 else None))
    p.box('Grip', (-r * 0.45, -1.2, 2.8), (r * 0.45, 1.2, 4.6), smooth('safety', 0.54))


def vat_fittings(m, n, c, hi, cut, top, t):
    """A cock at the foot to empty it; the larger ones also have a manhole in front and an overflow pipe from the lid down their front right corner."""
    x, y = (16, 7) if n == 2 else (48, 8) if n == 3 else (90, 9)    # beside the places where pipes join
    k = 1 + 0.3 * (n - 2)
    m.box('Tap', (x - 1.8 * k, y, hi - 1), (x + 1.8 * k, y + 3.4 * k, hi + 3), smooth('brass', 0.46))
    m.box('TapGrip', (x - 3.4 * k, y + 3.3 * k, hi + 0.4), (x + 3.4 * k, y + 5 * k, hi + 2.6), smooth('valve', 0.54))
    if n == 2:
        return
    y, r = (48, 8.4) if n == 3 else (88, 12)
    for name, a, z0, z1, paint in (('Frame', r, -0.5, 1, smooth('iron', 0.46)), ('Cover', r - 2.4, 0.8, 1.8, over(smooth('iron', 0.62), lambda q: q.inset(2)))):
        m.box('Manhole' + name, (c - a, y - a, hi + z0), (c + a, y + a, hi + z1), {'back': None, 'all': paint})
    m.box('ManholeGrip', (c - r * 0.45, y - 1.3, hi + 1.6), (c + r * 0.45, y + 1.3, hi + 3), smooth('safety', 0.54))
    g = m.group('OverflowAt', (hi - cut / 2 - 0.1, 0, hi - cut / 2 - 0.1), rot=('y', 45))
    w, up = 3 + n, top - 4 - 2 * n                                 # beside the post, up to the edge of the body
    m.box('Overflow', (-t - 1.4 - w, 3.8, -0.6), (-t - 1.4, up + 1, w), smooth('iron', 0.6), parent=g)
    m.box('OverflowBend', (-t - 2 - w, up - 1, -cut * 0.5), (-t - 0.8, up + w * 0.75, w + 0.6), smooth('iron', 0.5), parent=g)


def vat(bid, name, n, cut, burst, recipe, dials_at=None):
    """A closed tank of n x n x n blocks: a body with chamfered corners, two hoops, a low lid. No glass: the two larger ones have a dial for
    how full they are and one for the pressure, low on their front. Pipes join wherever one is laid; the large one has a big flange per side."""
    m = Model(bid[7:], Sheet(bid[7:], BLOCKS + f'Vat/{bid[7:]}_Texture.png', max_width=384))
    lo, hi, c, top = -14, 32 * n - 18, 16 * n - 16, 32 * n
    h, t = 3 + n, 3 + n                                            # height of a hoop, width of a post

    def wall(q):
        plate('iron', 0.56, False)(q)
        for i in range(1, n):                                       # sheets, welded upright
            q.seam(x=q.w * i // n, amp=0.12)
    m.box('Sole', (lo + 1, 0, lo + 1), (hi - 1, 4, hi - 1), smooth('char', 0.36))
    vessel(m, 'Body', (lo, 3, lo), (hi, top - 4 - 2 * n, hi), cut, 'iron', 0.56, wall)
    for i, y in enumerate((8 + 2 * n, top - 12 - 4 * n)):
        vessel(m, 'Hoop', (lo - 1, y, lo - 1), (hi + 1, y + h, hi + 1), cut + 0.3, 'iron', 0.44, rows(smooth('iron', 0.44), 2, 0.12, 2))
    d = cut / 2 + 0.6                                                # a post on every slanted corner, from the floor to above the lid
    for i, (x, z, yaw) in enumerate(((hi - d, hi - d, 45), (hi - d, lo + d, 135), (lo + d, lo + d, 225), (lo + d, hi - d, 315))):
        g = m.group('PostAt', (x, 0, z), rot=('y', yaw))
        m.box('Post', (-t, 0, -t), (t, top - 2 - n, 2.6), smooth('char', 0.44), parent=g, key=f'Post{i}')
    k = lo + cut * 0.55, hi - cut * 0.55                             # the lid in two steps
    m.box('Lid', (k[0], top - 4.1 - 2 * n, k[0]), (k[1], top - 3 - n, k[1]), {'bottom': None, 'all': smooth('iron', 0.6)})
    k = lo + cut * 1.25, hi - cut * 1.25
    m.box('LidTop', (k[0], top - 3.1 - n, k[0]), (k[1], top - 3, k[1]), {'bottom': None, 'top': over(smooth('iron', 0.62), lambda q: q.inset(3)), 'all': smooth('iron', 0.56)})
    r = 4 + 2 * n + 6 * (n == 5)
    m.box('Hatch', (c - r, top - 3.1, c - r), (c + r, top - 1, c + r), {'bottom': None, 'all': over(smooth('char', 0.44), lambda q: q.bolts(2))})
    m.box('HatchGrip', (c - r * 0.6, top - 1.2, c - 1.4), (c + r * 0.6, top + 0.0, c + 1.4), smooth('safety', 0.54))
    vat_fittings(m, n, c, hi, cut, top, t)
    if n == 5:
        steps(m, 'N', (c + 24, 4, lo + 0.8), top - 16, 13, 10)         # at the back, beside the pipe, up to the lid
        for f, at in (('W', (0, 16, c)), ('E', (32 * n - 32, 16, c)), ('N', (c, 16, 0)), ('S', (c, 16, 32 * n - 32))):
            big_flange(m, f, at=at)
    else:
        for i in range(n):
            for y in range(n):
                for f, at, side in (('W', (0, 0, 32 * i), 32 * i), ('E', (32 * n - 32, 0, 32 * i), 32 * i), ('N', (32 * i, 0, 0), 32 * i), ('S', (32 * i, 0, 32 * n - 32), 32 * i)):
                    cornered = max(0, abs(side - c) + 9 - ((hi - lo) / 2 - cut))              # at a chamfered corner the neck reaches farther in
                    port(bid, f, 'pipe', max(3, round(13 - cornered)), (at[0], 32 * y + 16, at[2]))
                port(bid, 'U', 'pipe', 6, (32 * i, 32 * n - 16, 32 * y))
    if dials_at:
        x, y, r = dials_at                                        # each so far from the middle
        p = Panel(m, bid, 'S', (0, 0, hi), 'Gauges')
        p.dial(c - x, y, r, 'fill', 1, '', shown=100)
        p.dial(c + x, y, r, 'pressure', burst * 10, 'bar', shown=0.01, zone=(0.9, 1))
    litres = 1000 * n ** 3
    how = 'One large pipe joins the middle of its foot on every side.' if n == 5 else 'Pipes join on every side.'
    show = ' Of the two dials at its front the left one shows how full it is in percent, the right one the pressure.' if dials_at else ' Use it to see how full it is.'
    device(bid, 'Vat', name, f'A steel tank of {n} by {n} by {n} blocks for {litres} litres. {how}{show} Bursts above {burst} m of pressure.', m, recipe,
           size=(n, n, n), params={'burstHead': float(burst), **(BIG if n == 5 else {})}, heavy=True, boxes=[((-15, 0, -15), (32 * n - 17, 32 * n, 32 * n - 17))])


def vats():
    vat('HyTech_Vat_Small', 'Small Vat', 2, 12, 15, [(IRON, 8)])
    vat('HyTech_Vat_Medium', 'Medium Vat', 3, 26, 25, [(IRON, 18), (PARTS, 1)], (6.8, 27.6, 6))
    vat('HyTech_Vat_Large', 'Large Vat', 5, 46, 40, [(IRON, 60), (PARTS, 4)], (9.6, 44, 8.4))



# ==================================================================== heat
def boiler():
    """An upright boiler: a square firebox with its glowing door and the ash pan, on it the round water vessel with one large thermometer, a square flue
    at the back and the safety valve on top."""
    bid = 'HyTech_Boiler'
    s = Sheet('Boiler')
    models = {}
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = models[look] = Model('Boiler_' + look, s)
        m.box('Base', (-14.4, 0, -14.4), (14.4, 4, 14.4), bolted('char', 0.38))
        m.box('Firebox', (-12, 3.8, -12), (12, 25.6, 12), rows(plate('char', 0.45, False), 5, 0.14))
        flange(m, 'W')
        flange(m, 'E')
        m.box('Collar', (-13.6, 25, -13.6), (13.6, 29, 13.6), bolted('char', 0.48))
        p = Panel(m, bid, 'S', (0, 0, 12), 'Fire')

        def fire(c):
            if not hot:
                return smooth('char', 0.1)(c)
            light('fire', 0.62)(c)
            yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
            c.v += 0.22 * (yy / c.h - 0.5) - 0.12 * np.abs(xx / c.w - 0.5)
        p.box('Door', (-8, 9.6, -0.4), (8, 24, 1.8), over(smooth('char', 0.36), lambda c: c.touched(c.w - 3, c.h / 2, 4)))
        p.box('Glow', (-4.8, 13, 1), (4.8, 21, 2.1), {'back': None, 'all': fire}, shade='fullbright' if hot else 'flat', key='Glow' + look, ao=not hot)
        for x in (-1.7, 1.7):
            p.box('Bar', (x - 0.7, 12.4, 1.6), (x + 0.7, 21.6, 3), smooth('char', 0.44), key='Bar')
        p.box('Grip', (5.6, 13.6, 1.6), (7.6, 20.4, 3.6), smooth('safety', 0.54))
        p.box('Ash', (-7, 4.2, -0.4), (7, 8.6, 1.6), over(smooth('char', 0.5), lambda c: c.fill('char', 0.12, (c.w // 2 - 3, 1, 6, 1))))
        # the vessel
        cylinder(m, 'Vessel', 'y', (0, 0, 0), 12, 28.8, 50, v=0.6, n=8)
        cylinder(m, 'Hoop', 'y', (0, 0, 0), 13, 48, 52, v=0.48, cap=disc('iron', 0.48), n=8)
        m.box('Dome', (-7.6, 51.8, -7.6), (7.6, 54.6, 7.6), bolted('iron', 0.6))
        m.box('ReliefBody', (-2.6, 54.4, -2.6), (2.6, 57.4, 2.6), smooth('steel', 0.5))
        m.box('ReliefCap', (-3.6, 57.2, -3.6), (3.6, 59.4, 3.6), smooth('valve', 0.52))
        m.box('Flue', (-4.4, 28.8, -15.4), (4.4, 60, -9), smooth('char', 0.42))
        m.box('FlueCap', (-5.8, 59.4, -15.9), (5.8, 62.6, -7.6), smooth('char', 0.5))
        # its one instrument
        m.box('Mount', (-6, 33.4, 6), (6, 45.4, 13), smooth('char', 0.42))
        Panel(m, bid, 'S', (0, 0, 12.9), 'Dials').dial(0, 39.4, 8.4, 'temperature', 120, '°C', marks=[0, 20, 40, 60, 80, 100, 120], zone=(100 / 120, 1), deep=2)
    device(bid, 'Boiler', 'Boiler', 'Burns fuel to heat the water that flows through it from side to side. Its dial shows the temperature. Use it to add fuel and to see how much is left. Bursts above 40 m of pressure.',
           models, [(IRON, 8), (COPPER, 2), (PARTS, 1)], size=(1, 2, 1), heavy=True, looks={'On': {'light': '#c62'}}, boxes=[((-16, 0, -16), (16, 63, 16))])


# ==================================================================== the tank that grows
TANK_H = [('H0', '', False), ('H1', 'W', True), ('H2o', 'WE', True), ('H2a', 'WS', True), ('H3', 'WES', True), ('H4', 'WENS', False)]
TANK_V = [('Single', False, False), ('Bottom', True, False), ('Middle', True, True), ('Top', False, True)]  # above, below
# how far the skin lies inside the cell: walls, lid, floor; and how thick the angle irons along the edges are
TANK_WALL, TANK_LID, TANK_FLOOR, TANK_BAR = 1.0, 2.0, 0.5, 4.0


def tank_shapes():
    """(state name, open sides, tank above, tank below, rotatable), as HyTech_Tank_Template.json has always had them."""
    return [(v + h, o, up, down, rot) for v, up, down in TANK_V for h, o, rot in TANK_H]


def pressed(ramp, v, slope, middle=True):
    """A pressed panel of a sectional tank: a bolted flange around it, and four fields that slope from the ribs of its cross to the flange.
    slope: how much lighter or darker the upper, lower, left and right field are."""
    def f(c):
        c.fill(ramp, v)
        c.worn = None
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        x, y = xx / c.w - 0.5, yy / c.h - 0.5
        up, down, left, right = slope
        field = np.where(np.abs(y) > np.abs(x), np.where(y < 0, up, down), np.where(x < 0, left, right))
        d = np.maximum(np.abs(x) * c.w, np.abs(y) * c.h)                    # distance from the middle, a square
        half = c.w / 2
        c.v += np.where(d < half - 3, field, 0)
        c.v[(d >= half - 4) & (d < half - 3)] -= 0.07                       # the step down from the flange
        c.v[d >= half - 3] += 0.045
        c.v[d >= half - 1] -= 0.09                                          # the joint to the next panel
        c.bolts(only=[p for i in range(5) for a in (4 + i * (c.w - 9) // 4,) for p in ((a, 1), (a, c.h - 3), (1, a), (c.w - 3, a))], dv=0.15)
        c.weeps = []
    return f


def tank():
    """A sectional tank like the old municipal ones: square steel plates pressed with a cross and bolted together, angle irons along the edges, manholes
    and vents in the roof. One plate per block.

    A block knows its six neighbours, not the ones across a corner. At an inner corner, where the skins of two neighbours meet beside a third block, both
    would end at the cell's edge while their faces lie inside of it: a slit. So every skin and every angle iron runs on into the open neighbour
    as far as that corner lies inside (`Seal`, `Joint`). Where the tank goes straight on, these ends lie hidden behind the neighbour's own parts: the seals
    a little behind its skin, the joints a little inside its irons, all by different amounts, so that nothing flickers."""
    s = Sheet('Tank')
    models = {}
    pane = pressed('iron', 0.55, (0.05, -0.06, 0.02, -0.02))
    lid, floor = pressed('iron', 0.52, (0.03, -0.03, 0.02, -0.02)), plate('char', 0.36, False)
    flat = lambda ramp, v: lambda c: (c.fill(ramp, v), setattr(c, 'worn', None))
    rib, skin = smooth('iron', 0.6), flat('iron', 0.5)
    R, B = 0.08, TANK_BAR                                           # a seal lies this much behind the skin

    def bar(c):
        flat('char', 0.44)(c)
        long = max(c.w, c.h)
        if long > 8 and min(c.w, c.h) >= 3:
            c.edge(0.06, 0.05)
            k = [4 + round(i * (long - 9) / 4) for i in range(5)]
            c.bolts(only=[(a, 1) if c.w > c.h else (1, a) for a in k], dv=0.16)
            c.weeps = []
    turn = {'S': 0, 'E': 90, 'N': 180, 'W': 270}
    for name, open_, above, below, _ in tank_shapes():
        m = models[name] = Model('Tank_' + name, s)
        walled = [f for f in 'WENS' if f not in open_]

        def seal(g, sides, place, paint, mid=0, kind='Wall'):
            """Strips behind a skin that run on into the open neighbours: along both of its directions, and a lug for each corner between two open sides,
            all painted all around, because at some corners a bit of them stands free. sides: (open below, open above, how far there, how far here) per direction."""
            low = (-16, -mid)
            ends = [[(low[i] + 32 * k, low[i] + 32 * k + (2 * k - 1) * (o[2 + k] + R + 0.07)) for k in (0, 1) if o[k]] for i, o in enumerate(sides)]
            cell = [(low[i] + (-0.04 if o[0] else 0.3), low[i] + (32.04 if o[1] else 31.7)) for i, o in enumerate(sides)]
            for i in (0, 1):
                if ends[i]:
                    long = min([cell[i][0]] + [e for _, e in ends[i]]), max([cell[i][1]] + [e for _, e in ends[i]])
                    m.box('Seal', *place(*((long, cell[1]) if i == 0 else (cell[0], long)), R + 0.04 * i, 1.5 + 0.1 * i), paint, parent=g, key=f'Seal{kind}{i}', ao=False)
            for c, e in ends[0]:
                for c1, e1 in ends[1]:
                    p, q = (sorted((c - 0.07 * np.sign(e - c), e - 0.05 * np.sign(e - c))) for c, e in ((c, e), (c1, e1)))
                    m.box('Lug', *place(p, q, R + 0.08, 1), flat('iron', 0.42), parent=g, key='Lug', ao=False)
        for f in walled:
            g = m.group('Wall' + f, (0, 0, 0), rot=('y', turn[f]) if turn[f] else None)
            z = 16 - TANK_WALL
            # left and right as one sees the wall: these ends differ, so that at a corner always a left one meets a right one
            left, right = {'S': 'WE', 'E': 'SN', 'N': 'EW', 'W': 'NS'}[f]
            i, j = (0.05 if left in walled else 0), (0.05 if right in walled else 0)      # at a post it ends inside of it
            m.box('Pane', (-16 + i, 0 if below else 0.05, z - 2), (16 - j, 32 if above else 31.95, z), {'all': None, 'front': pane}, parent=g, key='Pane', ao=False)
            for i in (0, 1):                                        # the cross pressed into the plate
                m.box('Cross', (-13.4, 14.9, z - 1), (13.4, 17.1, z + 0.45 + 0.08 * i), {'back': None, 'all': rib}, parent=g, rot=('z', 45 + 90 * i), key=f'Cross{i}', ao=False)
            m.box('Boss', (-4, 12, z - 1), (4, 20, z + 0.75), {'back': None, 'all': over(smooth('iron', 0.58), lambda c: c.bolts(1) if min(c.w, c.h) > 5 else None)}, parent=g, key='Boss', ao=False)
            sides = [(left not in walled, right not in walled, TANK_WALL, TANK_WALL), (below, above, TANK_LID, TANK_FLOOR)]
            seal(g, sides, lambda a, b, r, d: ((a[0], b[0], z - d), (a[1], b[1], z - r)), skin)
            for on, y, k in ((not above, 32 - B, 'Top'), (not below, 0, 'Bottom')):
                if on:
                    m.box('Bar' + k, (-16 + (B if left in walled else 0), y, 16 - B), (16 - (B if right in walled else 0), y + B, 16), bar, parent=g, key=f'Bar{int(left in walled)}{int(right in walled)}', ao=False)
                    for side, yes, q in ((-1, left not in walled, 0.05), (1, right not in walled, 0.1)):
                        if yes:
                            x0, x1 = sorted((side * 15.9, side * (16 + B - q)))
                            m.box('Joint', (x0, y + q, 16 - B + q), (x1, y + B - q, 16 - q), flat('char', 0.44), parent=g, key='Joint', ao=False)
        for f, h in ('WN', 'WS', 'EN', 'ES'):
            if f in walled and h in walled:
                x, z = (-16 if f == 'W' else 16 - B), (-16 if h == 'N' else 16 - B)
                m.box('Post', (x, 0, z), (x + B, 32, z + B), bar, key='Post', ao=False)
                for yes, y0, y1, q in ((above, 31.9, 32 + B, 0.15), (below, -B, 0.1, 0.2)):
                    if yes:
                        m.box('PostJoint', (x + q, y0 + (q if y0 < 0 else 0), z + q), (x + B - q, y1 - (q if y1 > 1 else 0), z + B - q), flat('char', 0.44), key='Joint', ao=False)
        for on, y, k, paint in ((not above, 32 - TANK_LID, 'Lid', lid), (not below, TANK_FLOOR, 'Floor', floor)):
            if not on:
                continue
            up = k == 'Lid'
            face = 'top' if up else 'bottom'
            y0, y1 = (y - 1.5, y) if up else (y, y + 1.5)
            i = {d: 0 if d in open_ else 0.05 for d in 'WENS'}
            m.box(k, (-16 + i['W'], y0, -16 + i['N']), (16 - i['E'], y1, 16 - i['S']), {'all': None, face: paint}, key=k, ao=False)
            seal(None, [('W' in open_, 'E' in open_, TANK_WALL, TANK_WALL), ('N' in open_, 'S' in open_, TANK_WALL, TANK_WALL)],
                 lambda a, b, r, d: ((a[0], y - d, b[0]), (a[1], y - r, b[1])) if up else ((a[0], y + r, b[0]), (a[1], y + d, b[1])), skin, 16, 'Flat')
        if not above:
            top = 32 - TANK_LID
            if len(open_) == 0:                                     # alone: a manhole with its wheel
                cylinder(m, 'Hatch', 'y', (0, 0, 0), 8, top - 0.5, top + 1.1, v=0.52, n=8)
                for i in (0, 1):
                    m.box('HatchBar', (-6.4, top + 0.9, -0.9), (6.4, top + 1.9 + 0.07 * i, 0.9), smooth('safety', 0.54), rot=('y', 45 + 90 * i), key='HatchBar', ao=False)
            else:
                for i in (0, 1):
                    m.box('LidCross', (-13.4, top - 0.5, -1.1), (13.4, top + 0.5 + 0.08 * i, 1.1), {'bottom': None, 'all': rib}, rot=('y', 45 + 90 * i), key=f'LidCross{i}', ao=False)
                if len(open_) == 1:                                 # the end of a row: a vent
                    cylinder(m, 'Vent', 'y', (0, 0, 0), 4.6, top - 0.5, top + 1.9, ramp='char', v=0.46, n=8)
                else:
                    cylinder(m, 'Cover', 'y', (0, 0, 0), 4.6, top - 0.5, top + 1.2, v=0.6, n=8)
        if not walled:  # inside a big tank: a tie rod, so that no model is empty
            m.box('Tie_Rod', (-1, 0 if below else 1, -1), (1, 32 if above else 29, 1), smooth('char', 0.4), key=f'Tie_Rod{above}{below}', ao=False)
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
    vats()
    boiler()
    tank()
