"""Water machines: turbines, pumps, spring, drain, flow source, reservoir, vats, the boiler and the tank. Style: STYLE.md."""
import math
import os

import numpy as np

from . import dials, emit
from .base import write_json, write_png
from .emit import COIL, COPPER, IRON, MAGNET, PARTS, IDS, Animation, device
from .kit import COMMON, SERVER, Model, Sheet, render, spin
from .letters import write
from .paint import RAMP_IDS, enamel, fins, light, over, plate, rows, shell, smooth
from .parts import Panel, big_flange, conduit, cylinder, disc, eye, flange, ladder, out, outlet, port, railing, spinning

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


# ==================================================================== parts of the small sets (two blocks long)
def bolt_ring(m, axis, centre, r, d0, d1, n=6, a=1.0, start=30, ramp='steel', v=0.52):
    """n bolt heads around an axis, from d0 to d1 along it. centre: the axis' other two coordinates, in the order x, y, z."""
    k = 'xyz'.index(axis)
    p, q = [i for i in range(3) if i != k]
    for i in range(n):
        w = math.radians(start + 360 * i / n)
        at = [0, 0, 0]
        at[p], at[q] = centre[0] + r * math.sin(w), centre[1] + r * math.cos(w)
        lo, hi = [c - a for c in at], [c + a for c in at]
        lo[k], hi[k] = d0, d1
        m.box('Bolt', lo, hi, smooth(ramp, v), key=f'Bolt{axis}{a:g}', ao=False)


def small_set(m, x):
    """What the small pumps and the small turbine have in common: a skid with two feet, and behind the motor a blue end casing (from x on), to which
    two pipes lead the water past the motor."""
    m.box('Skid', (-13, 0, -12), (45, 2.6, 12), plate('char', 0.36, False))
    for a in (-6, 25):
        m.box('Foot', (a, 2.4, -7), (a + 6, 8, 7), smooth('char', 0.42), key='Foot')
    cylinder(m, 'End', 'x', (0, 16, 0), 12, x, 43, v=0.56, n=8)
    cylinder(m, 'EndRing', 'x', (0, 16, 0), 13, x + 1.4, x + 3.2, v=0.46, n=8)
    for z in (-10.6, 10.6):
        cylinder(m, 'Bypass', 'x', (0, 6.4, z), 2.4, 4, x + 0.5, v=0.6, n=8)
        for a in (6.4, x - 2.2):
            m.box('Union', (a, 3.6, z - 2.8), (a + 1.8, 9.2, z + 2.8), smooth('iron', 0.44), key='Union')


def small_motor(m, x0, x1, r, louvre):
    """A round motor or generator: enamel between dark end shields, louvres (from, to) where its fan draws the air."""
    cylinder(m, 'Motor', 'x', (0, 16, 0), r, x0 + 1, x1 - 1, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
    for a, b in ((x0, x0 + 2.6), (x1 - 2.6, x1)):
        cylinder(m, 'Shield', 'x', (0, 16, 0), r + 1, a, b, ramp='char', v=0.44, n=12)
    cylinder(m, 'Louvre', 'x', (0, 16, 0), r + 0.5, *louvre, paint=fins('bakelite', 0.4, 2, True, 0.2), cap=smooth('bakelite', 0.38), n=12)


def entry(m, bid, side, colours=('L1', 'N')):
    """The cable entry of a small motor: a flat terminal box on its round housing."""
    m.box('Entry', *out(side, 8.4, 11, 5.8, at=(32, 16, 0)), smooth('char', 0.42), key='Entry' + side)
    outlet(m, bid, side, at=(32, 16, 0), inner=11, colours=colours)


def shaft_guard(m, x):
    """A yellow hoop over the turning coupling, on two legs."""
    cylinder(m, 'Guard', 'x', (0, 16, 0), 9, x, x + 2.6, ramp='safety', v=0.54, cap=smooth('safety', 0.5), n=8)


def signal(p, x, y, colour, key='running', lo=0.5, hi=None, r=1.3, z=0):
    """Panel.lamp with four boxes instead of eight, for machines with many of them."""
    dark = {'green': ('green', 0.24), 'amber': ('orange', 0.2), 'red': ('valve', 0.2), 'white': ('white', 0.4)}[colour]
    for a, z1, paint, name in ((r + 0.7, z + 0.8, smooth('steel', 0.5), 'Ring'), (r, z + 1.4, smooth(*dark), 'Lens' + colour)):
        for i, (u, w) in enumerate(((a, a * 0.7), (a * 0.7, a))):
            p.box(name, (x - u, y - w, z - 0.4), (x + u, y + w, z1 - 0.06 * i), paint, key=f'{name}{r:g}_{i}', ao=False)
    dials.lamp(p.block, p.world(x, y, z + 1.4), p.side, colour, r, key, lo, hi)


def load_lamps(p, places, r=1.3, z=0, key='load'):
    """Green: it works; amber: near its limit; red: over it."""
    for (x, y), colour, lo, hi in zip(places, ('green', 'amber', 'red'), (0.002, 0.8, 0.95), (0.8, 0.95, None)):
        signal(p, x, y, colour, key, lo, hi, r=r, z=z)


# ==================================================================== pumps
def pump():
    """A workshop pump: the round pump casing with its gauge, a motor in enamel with the switch box on its back."""
    bid = 'HyTech_Pump'
    m = Model('Pump', Sheet('Pump'))
    small_set(m, 36)
    flange(m, 'W', neck=4)
    flange(m, 'E', at=(32, 16, 0), neck=2)
    cylinder(m, 'Suction', 'x', (0, 16, 0), 9.6, -10.5, -5, v=0.5, n=12)
    cylinder(m, 'Volute', 'x', (0, 16, 0), 12.4, -7.5, 6, v=0.58, n=12)
    cylinder(m, 'VoluteRing', 'x', (0, 16, 0), 13.2, 3, 5.6, v=0.46, n=12)
    small_motor(m, 6.6, 34.6, 10.4, (11, 17))
    for side, z in (('S', 12.2), ('N', -12.2)):
        p = Panel(m, bid, side, (-2 if side == 'S' else -2, 16.4, z), 'Gauge')
        p.dial(0, 0, 5.4, 'flow', 100, 'L/s', curve=0.5, marks=[0, 5, 20, 50, 100], numbers=False, deep=2.2)
    m.box('Saddle', (14.6, 24.6, -7), (32.4, 27, 7), smooth('char', 0.4))
    m.box('SwitchBox', (15.4, 26.8, -6.2), (31.6, 29.4, 6.2), over(enamel('beige', 0.62), lambda c: c.touched(c.w / 2, c.h / 2, 4)))
    p = Panel(m, bid, 'U', (23.5, 29.4, 0), 'Switch')
    p.lamp(-4.6, 0, 'green', 'running', r=1.7)
    p.box('Plate', (-1, -4, -0.3), (6, 4, 0.4), smooth('bakelite', 0.36))
    p.toggle(2.5, 0, z=0.4)
    device(bid, 'Pump', 'Pump', 'Pushes water from its left side to its right side and lifts it 6 m. Switch it on and off by hand; the dial shows how much flows.',
           {k: m for k in ('Off', 'On')}, [(IRON, 3), (PARTS, 1)], size=(2, 1, 1), heavy=True, looks={'On': {'sound': IDS['SFX_PUMP']}},
           boxes=[((-16, 0, -14), (48, 30, 14))])


def electric_pump():
    """The same pump with a motor for the mains: coupling under a yellow hoop, dials for flow and load, three lamps on its back."""
    bid = 'HyTech_Electric_Pump'
    m = Model('Electric_Pump', Sheet('Electric_Pump'))
    small_set(m, 38)
    flange(m, 'W', neck=4)
    flange(m, 'E', at=(32, 16, 0), neck=2)
    cylinder(m, 'Suction', 'x', (0, 16, 0), 9.6, -10.5, -5, v=0.5, n=12)
    cylinder(m, 'Volute', 'x', (0, 16, 0), 12.4, -7.5, 4.6, v=0.58, n=12)
    cylinder(m, 'VoluteRing', 'x', (0, 16, 0), 13.2, 1.8, 4.2, v=0.46, n=12)
    coupling(m, (9, 16, 0), 6, 4, 14.5)
    shaft_guard(m, 8)
    small_motor(m, 13.6, 37.6, 10.8, (16.6, 25))
    for f in 'NSU':
        entry(m, bid, f)
    for side, z in (('S', 12.2), ('N', -12.2)):
        p = Panel(m, bid, side, (0, 16.4, z), 'Gauge')
        s = 1 if side == 'S' else -1
        p.dial(-2.6 * s, 0, 5.4, 'flow', 100, 'L/s', curve=0.5, marks=[0, 5, 20, 50, 100], numbers=False, deep=2.2)
        p.dial(20.6 * s, 0, 5.4, 'load', 1, 'kW', z=-1.4, zone=(0.9, 1), marks=[0, 0.2, 0.4, 0.6, 0.8, 1], numbers=False)
    m.box('LampBox', (17.4, 25.8, -7), (23.8, 28.4, 7), enamel('beige', 0.62))
    load_lamps(Panel(m, bid, 'U', (20.6, 28.4, 0), 'Lamps'), ((0, 4.4), (0, 0), (0, -4.4)), r=1.4)
    device(bid, 'ElectricPump', 'Electric Pump', 'Pushes water from its left side to its right side as long as its cable gives power. More current lifts the water higher. The lamps show its load: green works, amber is near the limit, red is too much and burns it out.',
           {k: m for k in ('Off', 'On')}, [(IRON, 3), (COIL, 2), (PARTS, 1)], size=(2, 1, 1), heavy=True,
           looks=running('Electric_Pump'), boxes=[((-16, 0, -14), (48, 30, 14))])


def big_pump(electric):
    """The feed pump of a power station: a barrel of four stages held by tie rods, on the deck above it the switch cabinet, the motor and the gear case that
    brings the power down to the pump."""
    name = 'Electric_Pump_Large' if electric else 'Pump_Large'
    bid = 'HyTech_' + name
    m = Model(name, Sheet(name, max_width=384))
    Y = 46.5
    m.box('Sole', (-14, 0, -14), (78, 3, 14), plate('char', 0.36, False))
    big_flange(m, 'W')
    big_flange(m, 'E', at=(64, 16, 0))
    cylinder(m, 'Barrel', 'x', (0, 16, 0), 11.6, -12.2, 76.2, v=0.52, n=12)
    for i, x in enumerate((-7, 9, 25, 41)):                         # four stages, bolted face to face
        cylinder(m, f'Stage{i}', 'x', (0, 16, 0), 13.4, x, x + 11, v=0.6, n=12)
        cylinder(m, f'StageRing{i}', 'x', (0, 16, 0), 14.5, x + 11.4, x + 14, v=0.44, n=12)
    for z in (-12.4, 12.4):                                         # tie rods from the first to the last ring
        for y in (8.6, 23.4):
            cylinder(m, 'Tie', 'x', (0, y, z), 1.1, -9, 57, ramp='steel', v=0.5, n=8)
    for x in (-13, 58):
        m.box('Stand', (x, 2.8, -13), (x + 5, 31, 13), smooth('char', 0.42), key='Stand')
    m.box('Deck', (-13.6, 30.4, -14.4), (77.6, 33.4, 14.4), {'top': plate('char', 0.42, False), 'all': rows(smooth('char', 0.44), 0, 0.12)})
    # the motor
    cylinder(m, 'Motor', 'x', (0, Y, 0), 12, 16, 54, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
    for x in (14, 51.4):
        cylinder(m, 'Shield', 'x', (0, Y, 0), 13.2, x, x + 3.6, ramp='char', v=0.44, n=12)
    for x in (20, 40):
        cylinder(m, f'Louvre{x}', 'x', (0, Y, 0), 12.5, x, x + 8, paint=fins('bakelite', 0.4, 2, True, 0.2), cap=smooth('bakelite', 0.38), n=12)
    for x in (18, 44):
        m.box('Saddle', (x, 33, -10), (x + 7, 39, 10), smooth('char', 0.4), key='Saddle')
    eye(m, (34.5, 58.2, 0))
    # coupling and gear case
    coupling(m, (57.5, Y, 0), 7, 54, 62)
    m.box('GuardFoot', (55.4, 33.2, -9), (60.4, 38, 9), smooth('safety', 0.54))
    m.box('Gear', (61.4, 33, -10.5), (76.4, 55, 10.5), plate('char', 0.45, False))
    m.box('GearTop', (63, 54.8, -8.4), (74.8, 58, 8.4), smooth('char', 0.48))
    for s in (-1, 1):
        a, b = sorted((s * 10.2, s * 12))
        cylinder(m, 'GearCover', 'z', (68.9, Y - 2, 0), 6.6, a, b, ramp='char', v=0.5, n=12)
        a, b = sorted((s * 11.8, s * 13.2))
        cylinder(m, 'GearCap', 'z', (68.9, Y - 2, 0), 2.6, a, b, ramp='safety', v=0.54, n=8)
        for dx in (-5.6, 5.6):
            for dy in (-9, 8.4):
                m.box('Bolt', (68.9 + dx - 0.9, Y - 2 + dy - 0.9, min(s * 10, s * 11.4)), (68.9 + dx + 0.9, Y - 2 + dy + 0.9, max(s * 10, s * 11.4)), smooth('steel', 0.52), key='Bolt', ao=False)
    eye(m, (68.9, 57.8, 0))
    # the switch cabinet, read from both sides
    m.box('Cabinet', (-13, 33, -9), (11, 60, 9), {'top': plate('char', 0.46, True), 'all': enamel('beige', 0.6)})
    m.box('Hood', (-14, 59, -10.4), (12, 61.6, 10.4), smooth('char', 0.44))
    q = Panel(m, bid, 'U', (-1, 61.6, 0), 'Hood')
    q.grille(-8, -5.4, 8, 5.4, vertical=True)
    for side, z in (('S', 9), ('N', -9)):
        p = Panel(m, bid, side, (-1, 46, z), 'Board')
        p.box('Desk', (-11, -12, -0.4), (11, 12.6, 1.4), enamel('beige', 0.64, frame=True))
        p.dial(-5.4, 7, 5, 'head', 300, 'm', z=1.4, marks=[0, 60, 120, 180, 240, 300], zone=(0.9, 1), deep=2.2)
        p.dial(5.4, 7, 5, 'flow', 300, 'L/s', z=1.4, marks=[0, 60, 120, 180, 240, 300], deep=2.2)
        if electric:
            p.dial(-5.4, -2.9, 4.4, 'load', 1, 'kW', z=1.4, zone=(0.9, 1), deep=2)
            load_lamps(p, ((2, -2.9), (5.4, -2.9), (8.8, -2.9)), r=1.1, z=1.4)
        else:
            p.lamp(-5.4, -3.6, 'green', 'running', r=2, z=1.4)
            p.box('Plate', (1.4, -7.4, 1.2), (9.4, 0.4, 1.9), smooth('bakelite', 0.34))
            p.toggle(5.4, -3.6, z=1.9)
        p.text(0, -9.8, '230 m' if electric else '240 m', z=1.4)
    if electric:
        for f in 'NS':
            m.box('Entry', *out(f, 9, 12.4, 6.4, at=(64, 16, 0)), smooth('char', 0.42), key='Entry' + f)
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
    """The smallest turbine set: two stages with a bolted joint, coupling, generator; its board stands before the turbine."""
    bid = 'HyTech_Generator'
    m = Model('Generator', Sheet('Generator'))
    small_set(m, 38)
    flange(m, 'W', neck=2)
    flange(m, 'E', at=(32, 16, 0), neck=2)
    cylinder(m, 'High', 'x', (0, 16, 0), 9.6, -11, -2, v=0.56, n=12)
    cylinder(m, 'Low', 'x', (0, 16, 0), 12.6, -2.4, 7, v=0.62, n=12)
    cylinder(m, 'Rib', 'x', (0, 16, 0), 13.4, 1, 3, v=0.46, n=12)
    m.box('JointLow', (-3.4, 15, -14.8), (8, 17.4, 14.8), smooth('iron', 0.44))
    m.box('JointHigh', (-11, 15.2, -11.8), (-3, 17.2, 11.8), smooth('iron', 0.44))
    for z in (-13.8, 13.8):
        for x in (-1.6, 6):
            m.box('Bolt', (x - 0.9, 17, z - 0.9), (x + 0.9, 18.4, z + 0.9), smooth('steel', 0.52), key='Bolt')
    coupling(m, (10.6, 16, 0), 6, 6.5, 15)
    shaft_guard(m, 9.4)
    small_motor(m, 14, 37.6, 10.8, (17, 25))
    for f in 'NSU':
        entry(m, bid, f, PHASES)
    for side, z in (('S', 12.4), ('N', -12.4)):
        s = 1 if side == 'S' else -1
        p = Panel(m, bid, side, (0, 8.6, z), 'Board')
        p.box('Desk', (-11.6 + 0.4 * s, -5.6, -1.6), (12 + 0.4 * s, 5.8, 0.6), enamel('beige', 0.62))
        p.dial(-6 + 0.4 * s, 0.1, 4.7, 'headIn', 40, 'm', z=0.6, zone=(0.9, 1), deep=1.8)
        p.dial(4 + 0.4 * s, 0.1, 4.7, 'load', 1, 'kW', z=0.6, zone=(0.9, 1), marks=[0, 0.25, 0.5, 0.75, 1], deep=1.8)
        load_lamps(p, ((9.9 + 0.4 * s, 3.4), (9.9 + 0.4 * s, 0.1), (9.9 + 0.4 * s, -3.2)), r=0.9, z=0.6)
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device(bid, 'Generator', 'Small Water Turbine', 'Water flowing through it from left to right makes three-phase current, up to 5 kW. The faster the flow, the higher the voltage. Its dials show the pressure and the load. Bursts above 40 m of pressure.',
           models, [(IRON, 4), (COIL, 2), (MAGNET, 1), (PARTS, 1)], size=(2, 1, 1), heavy=True, icon='Normal', params=TIERS[bid],
           looks=turbine_looks('Generator'), boxes=[((-16, 0, -15), (48, 30, 15))])


def hazard_edge(c):
    """The edge of a walkway: striped where one could step off, dark at its ends."""
    smooth('char', 0.42)(c)
    if c.w > 40:
        hazard(c)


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
            outlet(m, bid, side, at=(x, 16, z), inner=8, colours=PHASES)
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
    """The turbine set of a power station. On the condenser: the slim high-pressure casing, the crossover pipe, the wide low-pressure casing between two
    walkways with railings, a ladder up to them. On its bed: the generator with its exciter. The operators' boards stand on the condenser's long sides."""
    bid = 'HyTech_Generator_Large'
    m = Model('Generator_Large', Sheet('Generator_Large', max_width=512))
    Y, Z, S, N = 54, 32, 75, -11                                    # the shaft; the long sides
    m.box('Sole', (-10, 0, N - 2), (206, 3.2, S + 2), plate('char', 0.34, False))
    m.box('Condenser', (-12, 3, N), (108, 30, S), {'top': plate('iron', 0.5, False), 'right': None, 'all': rows(plate('iron', 0.52, True, False, margin=3), 20)})
    m.box('Bed', (108, 3, N + 1), (204, 30, S - 1), {'left': None, 'all': plate('char', 0.42, True, True, margin=3)})
    big_flange(m, 'W', at=(0, 16, Z))
    big_flange(m, 'E', at=(192, 16, Z))
    # the casings: every one with ribs and a bolted joint
    cylinder(m, 'High', 'x', (0, Y, Z), 16, -9, 24, v=0.56, n=12)
    cylinder(m, 'HighRib', 'x', (0, Y, Z), 17.4, 6, 9, v=0.46, n=12)
    cylinder(m, 'Gland', 'x', (0, Y, Z), 9, 23, 41, ramp='char', v=0.42, n=8)
    cylinder(m, 'LowEnd', 'x', (0, Y, Z), 23, 38, 102, v=0.58, n=12)
    cylinder(m, 'Low', 'x', (0, Y, Z), 28.6, 47, 93, v=0.62, n=12)
    for x in (55, 82):
        cylinder(m, f'LowRib{x}', 'x', (0, Y, Z), 30, x, x + 3.2, v=0.46, n=12)

    def joint(c):
        smooth('iron', 0.45)(c)
        if c.w > c.h:
            c.bolts(only=[(3 + i * (c.w - 7) / (n - 1), c.h // 2 - 1 if c.h < 8 else y) for n in (max(3, round(c.w / 8)),) for i in range(n) for y in ((0,) if c.h < 8 else (2, c.h - 4))], dv=0.22)
    m.box('JointHigh', (-10.5, Y - 1.6, Z - 20), (26, Y + 1.6, Z + 20), joint)
    m.box('JointLow', (36, Y - 1.8, Z - 34), (104, Y + 1.8, Z + 34), joint)
    m.box('Pedestal', (-7, 29, Z - 11), (22, 42, Z + 11), plate('char', 0.4, False))
    # crossover pipe from the high- to the low-pressure casing, its elbows with rings
    cylinder(m, 'Riser', 'y', (15, 0, Z), 6, 66, 84, v=0.6, n=8)
    cylinder(m, 'Crossover', 'x', (0, 86.4, Z), 6.6, 8, 76, v=0.6, n=8)
    cylinder(m, 'Inlet', 'y', (69, 0, Z), 6, 80, 84, v=0.6, n=8)
    for x in (24, 58):
        cylinder(m, 'PipeRing', 'x', (0, 86.4, Z), 7.8, x, x + 2.4, v=0.46, n=8)
    # governor: the valve gear on the high-pressure casing
    m.box('Governor', (-10, 66, Z - 7), (4, 78, Z + 7), plate('char', 0.44, False))
    m.box('GovernorCap', (-8.6, 77.8, Z - 5.4), (2.6, 80, Z + 5.4), smooth('valve', 0.46))
    # walkways left and right of the casings
    for z0, z1, zr in ((61.5, S + 0.8, S - 0.6), (N - 0.8, 2.5, N + 0.6)):
        m.box('Walkway', (-13, 29.4, z0), (106, 31.6, z1), {'top': grating, 'bottom': None, 'all': hazard_edge}, key='Walkway')
        for a, b in ((-11.6, 86), (99, 104.6)) if z0 > Z else ((-11.6, 104.6),):
            railing(m, [(a, zr), (b, zr)], 31, 13)
    ladder(m, 'S', (92.5, 3, S), 41, 9)
    # coupling, generator, exciter
    m.box('Guard', (103, 29, Z - 13), (117, 50, Z + 13), plate('safety', 0.54, True, margin=2))
    coupling(m, (110, Y, Z), 11, 101, 119)
    cylinder(m, 'Stator', 'x', (0, Y, Z), 25, 122, 182, paint=enamel('beige', 0.6), cap=smooth('char', 0.4), n=12)
    for x in (118, 178.6):
        cylinder(m, 'Shield', 'x', (0, Y, Z), 27, x, x + 7, ramp='char', v=0.44, n=12)
    for x in (130, 161):
        cylinder(m, f'Louvre{x}', 'x', (0, Y, Z), 25.6, x, x + 13, paint=fins('bakelite', 0.4, 3, True, 0.2), cap=smooth('bakelite', 0.4), n=12)
    cylinder(m, 'Exciter', 'x', (0, Y, Z), 13, 185, 198, ramp='bakelite', v=0.44, n=8)
    for x in (126, 164):
        m.box('Saddle', (x, 29, Z - 21), (x + 11, 38, Z + 21), plate('char', 0.4, False), key='Saddle')
    eye(m, (152, Y + 24.6, Z))
    for x in (128, 160, 192):
        for side, z in (('S', 64), ('N', 0)):
            outlet(m, bid, side, at=(x, 16, z), inner=10, colours=PHASES)
    # the air cooler of the generator on its bed
    p = Panel(m, bid, 'U', (194, 30, Z), 'Cooler')
    p.grille(-6, -28, 7, -15, vertical=True)
    p.grille(-6, 15, 7, 28, vertical=True)
    # the boards
    p = Panel(m, bid, 'S', (32, 16.5, S), 'Boards')
    for x, dials_ in ((-22, (('headIn', 400, 'm', None), ('flow', 300, 'L/s', None))), (22, (('volts', 300, 'V', None), ('load', 1, 'kW', [0, 0.2, 0.4, 0.6, 0.8, 1])))):
        p.box('Desk', (x - 21, -11.4, -0.5), (x + 21, 11.4, 1.6), enamel('beige', 0.62, frame=True), key='Desk')
        for i, (key, top, unit, marks) in enumerate(dials_):
            p.dial(x - 12 + 14.4 * i, 2, 6.7, key, top, unit, z=1.6, zone=(0.9, 1) if key in ('headIn', 'load') else None, marks=marks, numbers=False, deep=2)
    load_lamps(p, ((-5.6, 6.6), (-5.6, 1.8), (-5.6, -3)), r=1.6, z=1.6)
    signal(p, 38.6, 6.6, 'white', 'running', r=1.6, z=1.6)
    p.text(-24.6, -8, 'TURBINE', z=1.6)
    p.text(19.4, -8, '500 kW', z=1.6)
    p = Panel(m, bid, 'N', (30, 16.5, N), 'Boards')
    p.box('Desk', (-21, -11.4, -0.5), (21, 11.4, 1.6), enamel('beige', 0.62, frame=True))
    for x, key, top, unit in ((-8, 'headOut', 400, 'm'), (8, 'frequency', 100, 'Hz')):
        p.dial(x, 2, 6.7, key, top, unit, z=1.6, numbers=False, deep=2)
    p.text(0, -8, '500 kW', z=1.6)
    hatch(m, 'z', (82, 16.5, N), 9, -1)
    models = {k: m for k in ('Off', 'Slow', 'Normal', 'Fast')}
    device(bid, 'Generator', 'Large Water Turbine', 'A power-plant turbine set for three-phase current, up to 500 kW. Water flows in on the left and out on the right; cables join at the generator, front and back. Bursts above 400 m of pressure.',
           models, [(IRON, 40), (COIL, 16), (MAGNET, 8), (PARTS, 8)], size=(7, 3, 3), heavy=True, icon='Normal', params=TIERS[bid],
           looks=turbine_looks('Generator_Large'),
           boxes=[((-16, 0, -15), (208, 93, 79))])


# ==================================================================== sources and drains
def source(bid):
    """The common body of the small devices that give or take water: the same foot, a round body, and an instrument in front and behind."""
    name = bid[len('HyTech_'):]
    s = Sheet(name)
    m = Model(name, s)
    m.box('Base', (-13.5, 0, -13.5), (13.5, 3.5, 13.5), over(plate('char', 0.4, False), lambda c: c.bolts(3)))
    for f in 'WENSU':
        port(bid, f, 'pipe', 9 if f != 'U' else 11)
    return m


def mounted_dial(m, bid, z, key, top, unit, sign, **kw):
    """A round instrument over a brass sign, on a dark strip in front and behind."""
    for side in 'SN':
        p = Panel(m, bid, side, (0, 15, z), 'Dial')
        p.box('Mount', (-4, -9.5, -0.6), (4, 8, 1.2), smooth('char', 0.36))
        p.dial(0, 1.5, 6.6, key, top, unit, z=0.8, numbers=False, deep=2, **kw)
        p.text(0, -7.6, sign, z=1.2, w=9)


def spring():
    """A wellhead: the bore's casing with two bolted flanges, on opposite corners the red wheels of its valves, its pressure on the dials."""
    bid = 'HyTech_Spring'
    m = source(bid)
    cylinder(m, 'Foot', 'y', (0, 0, 0), 12.4, 3.2, 6.4, v=0.44, n=12)
    bolt_ring(m, 'y', (0, 0), 11, 6, 7.6, 8, 0.9, 22.5)
    cylinder(m, 'Casing', 'y', (0, 0, 0), 9.4, 6, 22, v=0.56, n=12)
    for i, y in enumerate((19.4, 22.2)):                             # the pair of flanges below the cap
        cylinder(m, f'Pair{i}', 'y', (0, 0, 0), 12 - 0.3 * i, y, y + 2.4, v=0.46 + 0.05 * i, n=12)
    bolt_ring(m, 'y', (0, 0), 10.2, 24, 26, 8, 0.9, 22.5)
    cylinder(m, 'Cap', 'y', (0, 0, 0), 7.6, 24, 27, v=0.58, cap=disc('iron', 0.58, (0.55,)), n=12)
    for yaw in (45, 225):
        p = Panel(m, bid, yaw, (0, 13, 0), f'Valve{yaw}')
        p.round('Bonnet', 0, 0, 3, 8.6, 12, 'iron', 0.46)
        p.round('Stem', 0, 0, 1, 11.8, 16, 'steel', 0.6)
        for a in (0, 1):                                              # the hand wheel: two spokes in a ring of eight bars
            p.box('Spoke', (-4 if a else -0.7, -0.7 if a else -4, 13.6 + 0.06 * a), (4 if a else 0.7, 0.7 if a else 4, 14.7 + 0.06 * a), smooth('valve', 0.46), key=f'Spoke{a}')
        p.box('Rim', (-2.3, 3.2, 13.4), (2.3, 4.8, 15), smooth('valve', 0.54), key='Rim')
        p.box('RimLow', (-2.3, -4.8, 13.4), (2.3, -3.2, 15), smooth('valve', 0.5), key='RimLow')
        for s in (-1, 1):
            p.box('RimSide', (s * 4 - 0.8, -2.3, 13.4), (s * 4 + 0.8, 2.3, 15), smooth('valve', 0.52), key='RimSide')
            for t in (-1, 1):
                p.box('RimCorner', (s * 3.2 - 1.5, t * 3.2 - 0.8, 13.45), (s * 3.2 + 1.5, t * 3.2 + 0.8, 14.95), smooth('valve', 0.52), rot=('z', -45 * s * t), key='RimCorner')
    mounted_dial(m, bid, 11.4, 'head', 10, 'm', 'H=', marks=[0, 2, 4, 6, 8, 10])
    looks = ('H3', 'H6', 'H1')
    device(bid, 'Spring', 'Wellhead', 'A drilled well that never runs dry. It pushes water into pipes on any side. Use it to set the pressure: 1, 3 or 6 m; the needle shows it.',
           {k: m for k in looks}, [(IRON, 5), (PARTS, 1)], heavy=True, icon='H6', looks={k: {'sound': IDS['SFX_WATER_LOW']} for k in looks})


def drain():
    """A gully: a sump under a steel grid, and in its middle the pipe through which the water falls; the dials show how much."""
    bid = 'HyTech_Drain'
    m = Model('Drain', Sheet('Drain'))

    def grid(c):
        c.fill('char', 0.07)
        c.worn = None
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        c.v[(xx % 4 == 1) | (yy % 4 == 1)] = 0.4
        c.edge(0.08, 0.05)
    m.box('Sump', (-14, 0, -14), (14, 6.6, 14), {'top': grid, 'all': plate('char', 0.38, False)})
    for s in (-1, 1):                                                 # the curb around the grid
        m.box('CurbX', (-15, 0.1, s * 13.6 - 1.4), (15, 8, s * 13.6 + 1.4), smooth('char', 0.46), key=f'CurbX{s}')
        m.box('CurbZ', (s * 13.6 - 1.4, 0.1, -12.2), (s * 13.6 + 1.4, 7.96, 12.2), smooth('char', 0.46), key=f'CurbZ{s}')
        for t in (-1, 1):
            m.box('CurbBolt', (s * 13.6 - 0.9, 7.6, t * 13.6 - 0.9), (s * 13.6 + 0.9, 9, t * 13.6 + 0.9), smooth('steel', 0.52), key='CurbBolt')
    for f in 'WENSU':
        port(bid, f, 'pipe', 6 if f != 'U' else 11)
    cylinder(m, 'Collar', 'y', (0, 0, 0), 9, 6.4, 8.8, v=0.44, n=12)
    cylinder(m, 'Pipe', 'y', (0, 0, 0), 7.2, 8.6, 21, v=0.54, n=12)
    cylinder(m, 'Head', 'y', (0, 0, 0), 10, 20, 23.4, v=0.46, n=12)
    bolt_ring(m, 'y', (0, 0), 8.4, 23, 24.8, 6, 0.9, 0)
    cylinder(m, 'Cap', 'y', (0, 0, 0), 6, 23, 26, v=0.56, cap=disc('iron', 0.58), n=8)
    for side in 'SN':
        p = Panel(m, bid, side, (0, 16, 7), 'Dial')
        p.box('Arm', (-3, -5, -0.6), (3, 4, 2.4), smooth('char', 0.36))
        p.dial(0, 0, 6, 'flow', 100, 'L/s', z=2, curve=0.5, marks=[0, 5, 20, 50, 100], numbers=False, deep=2)
    device(bid, 'Drain', 'Drain', 'Water that reaches it runs off into the ground; the needle shows how much. Takes pipes on every side and on top.', m, [(IRON, 3)])


def pressure_source():
    """A pressure vessel with hoops, a riveted dome and a relief valve: it keeps what the round gauge shows."""
    bid = IDS['PRESSURE_SOURCE']
    m = source(bid)
    cylinder(m, 'Vessel', 'y', (0, 0, 0), 12, 5, 24, v=0.52, n=12)
    for y in (3.4, 21.5):
        cylinder(m, f'Hoop{y}', 'y', (0, 0, 0), 12.9, y, y + 2.8, v=0.44, n=12)
    bolt_ring(m, 'y', (0, 0), 11.2, 24, 25.6, 8, 0.9, 0)
    cylinder(m, 'Dome', 'y', (0, 0, 0), 9.5, 23, 27, v=0.54, cap=disc('iron', 0.54), n=12)
    cylinder(m, 'Crown', 'y', (0, 0, 0), 6, 26, 28.6, v=0.58, cap=disc('iron', 0.6), n=8)
    mounted_dial(m, bid, 12, 'head', 200, 'm', 'P=', zone=(0.88, 1), curve=0.5, marks=[0, 10, 50, 100, 200])
    for yaw in (45, 225):                                           # the relief valve: seat, spring between two washers, cap
        p = Panel(m, bid, yaw, (0, 0, 0), f'Relief{yaw}')
        p.box('Seat', (-2.2, 13, 10), (2.2, 17.6, 15), smooth('steel', 0.46))
        p.box('Outlet', (-1.2, 14, 14.8), (1.2, 16.4, 16.6), smooth('steel', 0.36))
        p.box('Spring', (-1.3, 17.6, 12), (1.3, 23.4, 14.4), fins('steel', 0.62, 2, False, 0.26))
        p.box('Cap', (-1.9, 23, 11.4), (1.9, 25.4, 15), smooth('valve', 0.5))
    device(bid, 'PressureSource', 'Pressure Source', 'Keeps the pressure of the water constant, however much flows. Use it to set any height of water from 0 to 1000 m (10 m are about 1 bar); the needle shows it.',
           {k: m for k in ('H10', 'H50', 'H200', 'H2')}, [(IRON, 5), (COPPER, 1), (PARTS, 1)], heavy=True, icon='H50')


def flow_source():
    """A metering pump: a motor in enamel under a blue pump head. It keeps the flow that the round gauge shows; a green lamp burns while water flows."""
    bid = IDS['FLOW_SOURCE']
    m = source(bid)
    cylinder(m, 'Motor', 'y', (0, 0, 0), 11.4, 3.4, 15, paint=enamel('beige', 0.6), cap=smooth('char', 0.42), n=12)
    cylinder(m, 'Louvre', 'y', (0, 0, 0), 11.9, 5, 10.6, paint=fins('bakelite', 0.4, 2, False, 0.2), cap=smooth('bakelite', 0.4), n=12)
    cylinder(m, 'Shield', 'y', (0, 0, 0), 12.6, 14, 16.4, ramp='char', v=0.44, n=12)
    cylinder(m, 'Head', 'y', (0, 0, 0), 12, 16.2, 25.5, v=0.54, n=12)
    cylinder(m, 'Lid', 'y', (0, 0, 0), 8.6, 25, 28, v=0.48, cap=disc('iron', 0.52), n=12)
    bolt_ring(m, 'y', (0, 0), 10.3, 25, 26.8, 8, 0.9, 22.5)
    mounted_dial(m, bid, 11.8, 'flow', 100, 'L/s', 'Q=', curve=0.5, marks=[0, 5, 20, 50, 100])
    for yaw in (45, 225):                                           # the stroke setting: a bakelite wheel
        p = Panel(m, bid, yaw, (0, 20.6, 0), f'Stroke{yaw}')
        p.round('Wheel', 0, 0, 3.8, 11.4, 14, 'bakelite', 0.42)
        p.round('Axle', 0, 0, 1.3, 13.6, 15, 'steel', 0.6)
        p.box('Mark', (-0.4, 1.6, 13.4), (0.4, 3.6, 14.3), smooth('white', 0.8))
    for yaw in (135, 315):
        signal(Panel(m, bid, yaw, (0, 20.6, 0), f'Lamp{yaw}'), 0, 0, 'green', 'flow', 0.01, r=1.7, z=12)
    device(bid, 'FlowSource', 'Flow Source', 'Keeps the flow constant: it pushes the same amount of water into the pipes every second, up to a height of 30 m. Use it to set any flow from 0 to 1000 litres per second; the needle shows what really flows.',
           {k: m for k in ('Q5', 'Q20', 'Q50', 'Q1')}, [(IRON, 4), (COPPER, 1), (PARTS, 1)], heavy=True, icon='Q50')


# ==================================================================== standing water
def low_flanges(m, n):
    """Flanges on the lowest layer of a machine n x n cells wide."""
    for i in range(n):
        for f, at in (('W', (0, 16, 32 * i)), ('E', (32 * n - 32, 16, 32 * i)), ('N', (32 * i, 16, 0)), ('S', (32 * i, 16, 32 * n - 32))):
            flange(m, f, at=at)


def reservoir():
    """An open basin of riveted steel: on its coping a railing and a gangway with the inlet valve, in the water the float that works it, and a ladder."""
    bid = 'HyTech_Reservoir'
    s = Sheet('Reservoir', max_width=384)
    models = {}
    wall, inner = plate('iron', 0.53, False), smooth('iron', 0.38)

    def ripples(c):
        smooth('water', 0.6, 0.05)(c)
        c.worn = None
        for _ in range(26):
            x, y, n = c.rng.integers(2, c.w - 12), c.rng.integers(2, c.h - 2), c.rng.integers(4, 11)
            c.add(0.07, (x, y, n, 1)).add(0.05, (x + 2, y + 1, n - 3, 1))
    for look, level in (('Full', 0.95), ('Half', 0.5), ('Low', 0.2)):
        m = models[look] = Model('Reservoir_' + look, s)
        T = 50                                                      # the upper edge of the walls
        m.box('Sole', (-15, 0, -15), (47, 3.4, 47), plate('char', 0.38, False))
        for k, z in (('N', -14.5), ('S', 41)):
            m.box('Wall' + k, (-14.5, 3, z), (46.5, T, z + 4), {'front' if k == 'N' else 'back': inner, 'all': wall})
        for k, x in (('W', -14.4), ('E', 42.5)):
            m.box('Wall' + k, (x, 3, -10.5), (x + 3.9, T - 0.1, 41.2), {'right' if k == 'W' else 'left': inner, 'front': None, 'back': None, 'all': wall})
        for i, y in enumerate((29, 40)):                            # ribs that hold the walls against the water
            for z in (-15.3, 44.2):
                for a, b in ((-15.4, 47.4),) if z < 0 else ((-15.4, 9.4), (22.6, 47.4)):     # in front the level glass stands between them
                    m.box('RibX', (a, y, z), (b, y + 2.6, z + 1.6), smooth('iron', 0.44), key=f'RibX{i}{a}{z}')
            for x in (-15.3, 45.7):
                m.box('RibZ', (x, y + 0.05, -14), (x + 1.6, y + 2.55, 45), smooth('iron', 0.44), key=f'RibZ{i}')
        cope = lambda c: (smooth('char', 0.44)(c), c.bolts(only=[(3 + i * (c.w - 7) // 7, c.h // 2) for i in range(8)] if c.w > c.h else [(c.w // 2, 3 + i * (c.h - 7) // 7) for i in range(8)], dv=0.2) if min(c.w, c.h) > 4 else None)
        for z in (-15.6, 40.4):
            m.box('CopeX', (-15.6, T - 0.6, z), (47.6, T + 2, z + 6), cope, key='CopeX')
        for x in (-15.6, 41.6):
            m.box('CopeZ', (x, T - 0.5, -9.7), (x + 6, T + 1.95, 40.5), {'front': None, 'back': None, 'all': cope}, key='CopeZ')
        for i, pts in enumerate(([(-14, 44.6), (-14, -13.9), (45.9, -13.9), (45.9, 44.6)], )):
            railing(m, pts, T + 1.8, 10.6)
        low_flanges(m, 2)
        y = 4 + round((T - 6) * level)
        m.box('Water', (-10.6, y - 2, -10.6), (42.6, y, 41.1), {'top': ripples, 'all': None}, key='Water', ao=False)
        # the gangway over the rear part, on it the inlet valve; its float lies on the water
        m.box('Gangway', (-10, T + 0.2, -9), (42, T + 1.7, 3), {'top': grating, 'bottom': smooth('char', 0.2), 'all': over(smooth('char', 0.42), hazard)})
        cylinder(m, 'InletPipe', 'y', (16, 0, -3), 3.4, y - 3, T + 5, v=0.58, n=8)
        cylinder(m, 'InletBonnet', 'y', (16, 0, -3), 4.6, T + 1.4, T + 4, v=0.46, n=8)
        cylinder(m, 'InletStem', 'y', (16, 0, -3), 1, T + 4, T + 8, ramp='steel', v=0.56, n=8)
        for i in (0, 1):
            m.box('InletWheel', (16 - 5, T + 7 + 0.06 * i, -3.9), (16 + 5, T + 8.4 + 0.06 * i, -2.1), smooth('valve', 0.52), rot=('y', 45 + 90 * i), key='InletWheel')
        m.box('FloatArm', (15.2, y + 1.2, -1), (16.8, y + 2.6, 14), smooth('brass', 0.46), key='FloatArm')
        cylinder(m, 'Float', 'x', (0, y + 0.6, 17), 4, 11, 21, ramp='valve', v=0.56, n=8)
        p = Panel(m, bid, 'E', (-10.5, 4, 30), 'Ladder')            # rungs down the west wall
        for q in range(8):
            if 6 + 5 * q + 4 > y - 2:
                p.box('Rung', (-4, 2 + 5 * q, -0.2), (4, 3.2 + 5 * q, 1.4), smooth('steel', 0.52), key=f'Rung{q}')
        level_gauge(m, bid, (16, 45), 0, 13, 46, int(level * 5), (2, 5, 8), 10, half=2.5)
    device(bid, 'Reservoir', 'Reservoir', 'An open basin whose water level never changes, no matter how much you take out or pour in. Pipes join on every side. Use it to set the level: full, half or low; the scale counts in tenths.',
           models, [(IRON, 12), (PARTS, 1)], size=(2, 2, 2), heavy=True, icon='Full', boxes=[((-15.6, 0, -15.6), (47.6, 62, 47.6))])


def vats(name):
    s = Sheet(name, BLOCKS + f'Vat/{name}_Texture.png', max_width=384)
    for i in range(5):
        yield i, Model(f'{name}_Fill{i}', s)


def still_water(c):
    """Water behind glass, one even colour: the block's part and the moving float must look the same where they meet."""
    c.fill('water', 0.62)
    c.worn = None


def water_float(block, low, high, yaw, half, deep):
    """dials.column without the edge at its lower end: only the surface is lit, so that the float runs on into the water below it."""
    h = (high[1] - low[1]) / 5 + 0.6

    def draw(m):
        g = m.group('Turn', (0, 0, 0), ('y', yaw) if yaw else None)
        m.box('Water', (-2 * half, -2 * h, -deep), (2 * half, 0, deep), {'bottom': None, 'all': over(still_water, lambda c: c.add(0.18, (0, 0, c.w, 1)))}, parent=g, shade='flat', ao=False)
    name = dials._model(f'Level_{half:g}x{h:.1f}_{yaw:g}'.replace('.', 'p'), draw)
    dials._add(block, type='FLOAT', model=name, at=dials._r(low), to=dials._r(high), side='SOUTH', key='fill', max=1)


def level_gauge(m, block, at, yaw, y0, y1, fifth, marks, full, half=2, digits=1, ticks=(), margin=1, deep=2):
    """A sight glass with its scale to the right, on a wall: `at` = (x, z) of the middle on the wall. marks: the numbers, ticks: lines
    without one (digits=0: a narrow scale with lines only); `full` is the number at y1. The block draws whole fifths of the water (`fifth`: 0 to 4), the surface is a float that
    moves with the level (water_float); below the glass a dark foot as high as a fifth hides its lower end, with the drain cock on it."""
    wide = 4 * digits + 1 + margin                                        # a line, digits
    g = m.group('Sight', (at[0], 0, at[1]), rot=('y', yaw) if yaw else None)
    a = -(2 * half + 2 + wide) / 2                              # left edge
    x0, x1, h = a + 1, a + 1 + 2 * half, (y1 - y0) / 5
    mid = (x0 + x1) / 2

    def scale(c):
        c.fill('ceramic', 0.76).edge(0.05, 0.1)
        c.worn = None
        for n in sorted({*marks, *ticks}):
            y = round((y1 + 1.5) - (y0 + n / full * (y1 - y0)))  # rows below the plate's top
            c.fill('char', 0.2, (0, y, 1 if n in marks else 2, 1))
            if n in marks:
                write(c, str(n), 2, y - 2, 'char', 0.2)
    m.box('SightBack', (a, y0 - h, -deep), (x1 + 1, y1 + 1.5, 0.3), smooth('char', 0.16), parent=g, key='SightBack')
    for x in (a + 0.2, x1):
        m.box('SightRod', (x, y0 - 0.5, 0), (x + 0.8, y1 + 1.5, 2.3), smooth('steel', 0.5), parent=g, key='SightRod')
    m.box('SightFoot', (a, y0 - h - 0.4, -deep), (x1 + 1, y0, 2.6), smooth('char', 0.4), parent=g, key='SightFoot')
    nut = 1.6 if half >= 2 else 1
    for n, y in (('Top', y1 + 1), ('Nut', y0 + 1 - nut)):           # brass only where the glass is held
        m.box('Sight' + n, (a - 0.3, y, -deep), (x1 + 1.3, y + nut, 2.6), smooth('brass', 0.46), parent=g, key='SightNut')
    m.box('SightTap', (mid - 1.8, y0 - h * 0.62, 2.4), (mid + 1.8, y0 - h * 0.62 + 1.2, 3.3), smooth('valve', 0.5), parent=g, key='SightTap')
    m.box('Scale', (x1 + 1, y0 - 1.5, -deep), (x1 + 1 + wide, y1 + 1.5, 1), {'front': scale, 'back': None, 'left': None, 'all': smooth('ceramic', 0.6)}, parent=g, key='Scale', ao=False)
    if fifth:
        m.box('SightWater', (x0 + 0.1, y0, 0.2), (x1 - 0.1, y0 + h * fifth, 1.9), still_water, parent=g, key=f'SightWater{fifth}', ao=False)
    w = math.radians(yaw or 0)
    place = lambda y: (at[0] + mid * math.cos(w) + 1.06 * math.sin(w), y, at[1] - mid * math.sin(w) + 1.06 * math.cos(w))
    water_float(block, place(y0), place(y1), yaw or 0, half - 0.05, 0.9)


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
    """A round keg of a tank: rolled rims, a domed lid with its bolts and filler cap, and between the pipes four slim level glasses."""
    bid, models = 'HyTech_Vat_Small', {}
    for f in 'WENSU':
        port(bid, f, 'pipe', 11)
    for fifth, m in vats('Vat_Small'):
        models[f'Fill{fifth}'] = m
        m.box('Base', (-12.5, 0, -12.5), (12.5, 3, 12.5), over(plate('char', 0.4, False), lambda c: c.bolts(3)))
        cylinder(m, 'Body', 'y', (0, 0, 0), 13, 3, 24, v=0.57, n=12)
        for i, y in enumerate((2.6, 21.4)):                      # rolled rims
            cylinder(m, f'Rim{i}', 'y', (0, 0, 0), 14, y, y + 2.8, v=0.47, n=12)
        bolt_ring(m, 'y', (0, 0), 12.3, 24, 25.5, 8, 0.9, 0)
        cylinder(m, 'Lid', 'y', (0, 0, 0), 10.6, 23.8, 26, v=0.55, cap=disc('iron', 0.56), n=12)
        cylinder(m, 'Crown', 'y', (0, 0, 0), 7.7, 25.8, 27.8, v=0.6, cap=disc('iron', 0.6), n=12)
        cylinder(m, 'Filler', 'y', (0, 0, 0), 2.6, 27.6, 29.4, ramp='brass', v=0.44, n=8)
        for yaw in (45, 135, 225, 315):
            a = math.radians(yaw)
            level_gauge(m, bid, (14.9 * math.sin(a), 14.9 * math.cos(a)), yaw, 8.6, 19.6, fifth, (), 4, half=1.5, digits=0, ticks=(0, 1, 2, 3, 4), deep=2.4)
    device(bid, 'Vat', 'Small Vat', 'A steel tank for 1000 litres. Pipes join on every side. The glasses between them show how full it is, the lines are quarters. Bursts above 15 m of pressure.', models,
           [(IRON, 4)], params={'burstHead': 15.0}, icon='Fill3')


def hoops(m, lo, hi, cut, ys, h=2.4):
    """Steel hoops around a vessel, at these heights."""
    for y in ys:
        vessel(m, 'Hoop', (lo - 0.9, y, lo - 0.9), (hi + 0.9, y + h, hi + 0.9), cut, 'iron', 0.47)


def vat_medium():
    """The workshop's tank: welded plates between hoops, a vaulted lid with manhole, relief valve and vent, rungs to climb up, a pressure gauge."""
    bid, models = 'HyTech_Vat_Medium', {}
    for fifth, m in vats('Vat_Medium'):
        models[f'Fill{fifth}'] = m
        m.box('Sole', (-14, 0, -14), (46, 3.2, 46), plate('char', 0.38, False))
        vessel(m, 'Body', (-13, 3, -13), (45, 49, 45), 9, 'iron', 0.56, over(plate('iron', 0.56, False), lambda c: c.seam(x=c.w // 2, amp=0.1)))
        hoops(m, -13, 45, 9.2, (3.2, 28), 2.4)
        vessel(m, 'Rim', (-14.4, 46.4, -14.4), (46.4, 50, 46.4), 9.8, 'char', 0.44, rows(smooth('char', 0.44), 0, 0.14))   # the bolted joint of the lid
        low_flanges(m, 2)
        y = dome(m, -11, 43, 9, 49.8, ((0, 2.8), (4.4, 2.6), (10, 2)))
        hatch(m, 'y', (16, y, 16), 9, 1)
        relief_valve(m, (-1, 54.6, 16), 7.6)
        cylinder(m, 'Vent', 'y', (33.6, 0, 16), 2, 54, 59.6, ramp='steel', v=0.46)
        cylinder(m, 'VentCap', 'y', (33.6, 0, 16), 3.6, 59.4, 61.4, ramp='char', v=0.42)
        for z in (-3.2, 35.2):
            eye(m, (16, 55, z))
        ladder(m, 'E', (45, 27, 16), 23, 9)
        level_gauge(m, bid, (16, 45.2), 0, 14, 44, fifth, (2, 4, 6), 8, half=2.5, ticks=(1, 3, 5, 7))
        for side, x, z in (('S', 33.4, 45.2), ('N', 16, -13.2)):
            p = Panel(m, bid, side, (x, 37.6, z), 'Gauge')
            p.dial(0, 0, 5.4, 'pressure', 250, 'bar', shown=0.01, zone=(0.9, 1), marks=[0, 0.5, 1, 1.5, 2, 2.5], numbers=False, deep=2.2)
    device(bid, 'Vat', 'Medium Vat', 'A steel tank of 2 by 2 by 2 blocks for 8000 litres. Pipes join on every side. The glass at its front shows how full it is, in thousands of litres, the round dial the pressure. Bursts above 25 m of pressure.',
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
    """An upright boiler: the firebox with its chequered door and ash pan, on it the riveted water vessel with thermometer, fuel and pressure dials, and a flue
    with a damper that comes out at the back."""
    bid = 'HyTech_Boiler'
    s = Sheet('Boiler')
    models = {}

    def chequer(c):
        smooth('char', 0.5)(c)
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        k = (slice(2, c.h - 2), slice(2, c.w - 2))
        c.v[k] += np.where((xx + yy) % 4 == 0, 0.13, np.where((xx + yy) % 4 == 1, -0.07, 0))[k]
        c.touched(c.w - 3, c.h / 2, 3)
    for look in ('Off', 'On'):
        hot = look == 'On'
        m = models[look] = Model('Boiler_' + look, s)
        m.box('Base', (-13, 0, -13), (13, 3, 13), plate('char', 0.38, False))
        m.box('Firebox', (-11.4, 3, -11.4), (11.4, 26, 11.4), rows(plate('char', 0.44, False), 4, 0.14))
        flange(m, 'W', neck=1)
        flange(m, 'E', neck=1)
        # the door on two hinges, its window with bars, the latch; below it the ash pan
        p = Panel(m, bid, 'S', (0, 0, 11.4), 'Fire')
        p.box('Frame', (-8.4, 9, -0.6), (8.4, 25, 0.8), smooth('char', 0.36))
        p.box('Door', (-7.2, 10, 0), (7.2, 24, 2), chequer)
        p.box('Glow', (-4.4, 14.4, 1.4), (4.4, 21, 2.3), {'back': None, 'all': light('fire', 0.62) if hot else smooth('char', 0.1)}, shade='fullbright' if hot else 'flat', key='Glow' + look, ao=not hot)
        for x in (-2.4, 0, 2.4):
            p.box('Bar', (x - 0.5, 14, 1.8), (x + 0.5, 21.4, 3), smooth('char', 0.4), key='Bar')
        for y in (12.2, 21.6):
            p.box('Hinge', (-9, y - 1, 0.4), (-5.4, y + 1, 2.8), smooth('steel', 0.46), key='Hinge')
        p.handle(6, 17.6, 5, z=1.8, ramp='safety', v=0.54, upright=True)
        p.box('Ash', (-7, 3.8, -0.4), (7, 8, 1.4), smooth('char', 0.5))
        p.handle(0, 6, 6, z=1.2, ramp='steel', v=0.5)
        # the vessel
        cylinder(m, 'Collar', 'y', (0, 0, 0), 12.9, 25.6, 28.6, ramp='char', v=0.44, n=12)
        cylinder(m, 'Vessel', 'y', (0, 0, 0), 12, 28.4, 50, v=0.57, n=12)
        cylinder(m, 'Hoop', 'y', (0, 0, 0), 12.8, 47.6, 50.4, v=0.46, n=12)
        bolt_ring(m, 'y', (0, 0), 11.3, 50.2, 51.8, 8, 0.9, 22.5)
        cylinder(m, 'Dome', 'y', (0, 0, 0), 9.6, 50, 53.4, v=0.58, cap=disc('iron', 0.58), n=12)
        relief_valve(m, (0, 53, 5.2), 7.4)
        # the flue: out of the firebox at the back, up beside the vessel, with a rain cap
        m.box('FlueBox', (-5, 17, -14.6), (5, 27, -11), smooth('char', 0.4))
        cylinder(m, 'Flue', 'y', (0, 0, -11.4), 3.8, 26, 58.6, ramp='char', v=0.44, n=8)
        for y in (30, 45):
            cylinder(m, 'FlueRing', 'y', (0, 0, -11.4), 4.5, y, y + 2, ramp='char', v=0.52, n=8)
        for x in (-3, 3):
            m.box('CapPost', (x - 0.5, 58, -11.9), (x + 0.5, 61, -10.9), smooth('steel', 0.46), key='CapPost')
        cylinder(m, 'RainCap', 'y', (0, 0, -11.4), 4.55, 60.4, 62.4, ramp='char', v=0.5, n=8)
        # the instruments: thermometer in front, fuel and pressure beside it
        p = Panel(m, bid, 'S', (0, 38.4, 11.6), 'Dials')
        p.dial(0, 0.6, 6.4, 'temperature', 120, '°C', marks=[0, 20, 40, 60, 80, 100, 120], zone=(100 / 120, 1), numbers=False, deep=2.2)
        for yaw, key, top, label, kw in ((60, 'fuel', 1, 'F', dict(marks=[0, 0.25, 0.5, 0.75, 1], zone=(0, 0.12))), (-60, 'pressure', 400, 'bar', dict(shown=0.01, marks=[0, 1, 2, 3, 4], zone=(0.9, 1)))):
            Panel(m, bid, yaw, (0, 39, 0), key).dial(0, 0, 4.6, key, top, label, z=11.8, deep=1.8, **kw)
    device(bid, 'Boiler', 'Boiler', 'Burns fuel to heat the water that flows through it from side to side. Use it to add fuel. Its dials show the temperature, the fuel that is left and the pressure. Bursts above 40 m of pressure.',
           models, [(IRON, 8), (COPPER, 2), (PARTS, 1)], size=(1, 2, 1), heavy=True, looks={'On': {'light': '#c62'}}, boxes=[((-16, 0, -16), (16, 60, 15))])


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
    lid, floor = pressed('iron', 0.57, (0.03, -0.03, 0.02, -0.02)), plate('char', 0.36, False)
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
                cylinder(m, 'Hatch', 'y', (0, 0, 0), 8, top - 0.5, top + 1.1, v=0.62, n=8)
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
    vat_small()
    vat_medium()
    vat_large()
    boiler()
    tank()
