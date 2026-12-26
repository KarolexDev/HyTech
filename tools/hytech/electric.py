"""Electric devices: laboratory sources, converters, protection and switches, loads and lamps. See STYLE.md.

Ports, as in emit.PORTS. Where the sides mean different things they are always there: direct sources have a wire terminal west (minus,
blue) and east (plus, red), alternating ones west (L1, red) and east (N, blue), all of them a cable socket on the back; converters,
splitter, distributor, diode and relay likewise. Where all sides do the same (lamps, resistor, siren, switches, ground, oscilloscope)
the connections are fittings that show only while something is connected: parts.port, line_ports, and arm for low devices.
Frame: see kit.py (west = -x, east = +x, front = +z)."""
import math

import numpy as np

from . import dials
from .emit import CHARCOAL, CIRCUIT, COIL, COPPER, IDS, IRON, MAGNET, SAP, SILVER, GOLD, BRONZE, Animation, device
from .dials import fitting
from .kit import Model, Sheet, animation, spin
from .letters import centred
from .paint import RAMP_IDS, enamel, fins, light, over, plate, shell, smooth
from .parts import WIRE, Panel, cable_socket, conduit, cylinder, disc, eye, flange, hull, out, port, terminal, warning
from .parts import _pins as pins

DIR = 'Blocks/HyTech/'
DC, AC1, AC3 = ('plus', 'minus'), ('L1', 'N'), ('L1', 'L2', 'L3', 'N')
WINDING = 'brick'  # copper under varnish: calmer than bare copper


def sheet(name, folder=None):
    return Sheet(name, f'{DIR}{folder or name}/{name}_Texture.png')


# ==================================================================== painters
DENSE = 2        # texture pixels per unit on displays


def trace(ys, x0=0, ramp='lime', v=0.8):
    """A thin, soft line on a display through one height per unit of its width."""
    def f(c):
        yy, xx = (np.mgrid[0:c.h, 0:c.w] + 0.5) / DENSE - 0.5
        near = np.full(xx.shape, np.inf)
        for i, (a, b) in enumerate(zip(ys, ys[1:])):
            t = np.clip(((xx - x0 - i) + (yy - a) * (b - a)) / (1 + (b - a) ** 2), 0, 1)
            near = np.minimum(near, np.hypot(xx - x0 - i - t, yy - a - t * (b - a)))
        k = np.clip(1.5 - near * 2, 0, 1)
        c.r[k > 0], c.v[k > 0] = RAMP_IDS[ramp], (0.12 + (v - 0.12) * k)[k > 0]
    return f


# ==================================================================== parts of this family
def drum(m, name, *a, shade='flat', key=None, parent=None, **kw):
    """parts.cylinder with a shade and a key of its own."""
    kids = (parent or m.root).children
    first = len(kids)
    cylinder(m, name, *a, parent=parent, **kw)
    for i, n in enumerate(kids[first:]):
        n.shade, n.key = shade, f'{key or name}_{i}'


def line_ports(block, inner=10, colours=AC1):
    """The two ends of a device in the line as fittings: they show only while a wire or a cable is connected there."""
    for s in 'WE':
        port(block, s, 'wire', inner=inner)
        port(block, s, 'cable', inner=inner, colours=colours)


def arm(block, side, kind, foot, inner=11):
    """A fitting for devices that are low at the height of the wires: a tube rises from the base (its top at y = foot) and carries the
    insulator of a wire or the socket of a cable at the middle of the cell's face."""
    cable = kind == 'cable'

    def draw(m):
        a = 3.4 if cable else 2.6
        m.box('Tube', (-a, 2 * (foot - 16) - 1, 2 * inner), (a, -4, 2 * inner + 2 * a), {'top': None, 'bottom': None, 'all': shell('steel', 0.46, vertical=True)}, ao=False)
        m.box('Nut', (-a - 1.6, 2 * (foot - 16) - 1, 2 * inner - 1.6), (a + 1.6, 2 * (foot - 16) + 3, 2 * inner + 2 * a + 1.6), smooth('char', 0.36), ao=False)
        if cable:
            m.box('Socket', (-10, -10, 2 * inner - 3), (10, 10, 32), {'front': pins(AC1), 'all': smooth('char', 0.42)}, dense=0.5, ao=False)
        else:
            m.box('Insulator', (-6.4, -6.4, 2 * inner - 3), (6.4, 6.4, 28), smooth('char', 0.42), ao=False)
            m.box('Stud', (-3.4, -3.4, 28), (3.4, 3.4, 32), smooth('steel', 0.6), ao=False)
    fitting(block, side, (0, 16, 0), f'{kind}_arm_{foot:g}_{inner:g}'.replace('.', 'p'), draw)


def lamp_ports(block, foot, inner=11, arms='WEN'):
    """The connections of a lamp: a wire on the west and east, a cable on the back, both from below. arms: sides where they stand on
    the foot; on the others they reach the body, `inner` from the middle."""
    for s in 'WEN':
        kind = 'cable' if s == 'N' else 'wire'
        arm(block, s, kind, foot) if s in arms else port(block, s, kind, inner=inner)
    port(block, 'D', 'wire', inner=13)
    port(block, 'D', 'cable', inner=13)


def under(c):
    """The bottom of a foot: the gland that a wire or cable from below goes into."""
    smooth('char', 0.36)(c)
    c.disc(c.w / 2, c.h / 2, 5.4, 'steel', 0.4).disc(c.w / 2, c.h / 2, 4, 'char', 0.1)


def foot_plate(m, r=10.5, y=5, ramp='char', v=0.42):
    """A round cast foot on four pads; what comes out of the floor goes in under it."""
    for i in range(4):
        a = math.radians(45 + 90 * i)
        x, z = r * 0.72 * math.sin(a), r * 0.72 * math.cos(a)
        m.box('Pad', (x - 1.6, 0, z - 1.6), (x + 1.6, 2, z + 1.6), smooth('bakelite', 0.34), key='Pad')
    m.box('Under', (-6, 1.8, -6), (6, 2.6, 6), {'bottom': under, 'top': None, 'all': smooth('char', 0.36)}, key='Under')
    drum(m, 'Foot', 'y', (0, 0, 0), r, 2, y, paint=smooth(ramp, v), cap=disc(ramp, v + 0.02), n=12)
    for i in range(4):
        a = math.radians(45 + 90 * i)
        x, z = (r - 1.9) * math.sin(a), (r - 1.9) * math.cos(a)
        m.box('Screw', (x - 0.8, y - 0.4, z - 0.8), (x + 0.8, y + 0.6, z + 0.8), smooth('steel', 0.52), key='Screw', ao=False)


def pilot(p, x, y, colour, on, z=0, r=1.4):
    """A signal lamp that belongs to a look of the block: lit or dark by the model itself."""
    p.round(f'Ring{r}', x, y, r + 0.7, z - 0.4, z + 0.8, 'steel', 0.5)
    ramp = {'green': 'lime', 'red': 'alarm', 'amber': 'fire'}[colour]
    f = light(ramp, 0.82) if on else smooth(*{'green': ('green', 0.24), 'amber': ('orange', 0.2), 'red': ('valve', 0.2)}[colour])
    for i, (a, b) in enumerate(((r, r * 0.72), (r * 0.72, r))):
        p.box('Pilot', (x - a, y - b, z), (x + a, y + b, z + 1.5 + 0.05 * i), f, shade='fullbright' if on else 'flat', key=f'Pilot{i}{colour}{on}', ao=not on)


def poles(m, inner=10, back=10, west='minus', east='plus'):
    """The ports of sources: a terminal west and east, a cable socket on the back."""
    terminal(m, 'W', west, inner=inner)
    terminal(m, 'E', east, inner=inner)
    cable_socket(m, 'N', inner=back, colours=DC if west == 'minus' else AC1)


# the room the ports take, for the hitboxes
WIRES, BACK, LINE = ((-16, 12, -4), (16, 20, 4)), ((-5, 11, -16), (5, 21, -7)), ((-16, 11, -5), (16, 21, 5))


# ==================================================================== sources
def source(bid, ac, looks):
    """Laboratory supply: an enamelled cabinet with one large instrument that shows any value it is set to. Direct current: beige
    with a black front; alternating: black with a beige front. Voltage: a lid with a handle; current: a finned heat sink on top."""
    name, amps = bid[len('HyTech_'):], 'Current' in bid
    m = Model(name, sheet(name))
    body, front = (smooth('bakelite', 0.36), enamel('beige', 0.62)) if ac else (enamel('beige', 0.58), smooth('bakelite', 0.34))
    for x in (-8.5, 5.5):
        for z in (-7.5, 4.5):
            m.box('Foot', (x, 0, z), (x + 3, 2.4, z + 3), smooth('char', 0.3), key='Foot')
    m.box('Body', (-11, 2, -9), (11, 26, 8), body)
    p = Panel(m, bid, 'S', (0, 14, 8))
    p.box('Front', (-10, -11, -0.5), (10, 11, 1.2), front)
    p.bolts(-8.8, -9.8, 8.8, 9.8, z=1.2, r=0.6)
    p.dial(0, 2.6, 7.4, 'current' if amps else 'volts', 100 if amps else 1000, ('A' if amps else 'V') + ('~' if ac else ''), z=1.2, curve=0.5,
           marks=[0, 5, 20, 50, 100] if amps else [0, 50, 200, 500, 1000], numbers=False, deep=1.6)
    p.lamp(-7, -7.2, 'green' if not ac else 'amber', 'current', 0.01, r=1.1, z=1.2)
    p.knob(0, -7.4, 2.5, z=1.2)
    p.toggle(7, -7.2, z=1.2)
    for s in (-1, 1):                                               # cooling slots
        q = Panel(m, bid, 'E' if s > 0 else 'W', (11 * s, 21.6, 0), 'Vent')
        q.grille(-6, -1.8, 6, 1.8, ramp='char')
    if amps:
        m.box('Sink', (-9.6, 25.8, -8), (9.6, 31, 7), {'bottom': None, 'top': fins('char', 0.46, 3), 'front': fins('char', 0.42, 3), 'back': fins('char', 0.42, 3), 'all': smooth('char', 0.4)})
    else:
        m.box('Lid', (-11.5, 25.8, -9.5), (11.5, 27.6, 8.5), smooth('bakelite' if not ac else 'char', 0.4))
        t = Panel(m, bid, 'U', (0, 27.6, 0), 'Carry')
        t.handle(0, 0, 11)
    poles(m, back=9, west='L1' if ac else 'minus', east='N' if ac else 'plus')
    return dict(models={look: m for look, _ in looks}, boxes=hull(((-11.5, 0, -9.6), (11.5, 31, 11.5)), WIRES, BACK))


VOLTS = (('V24', '24V'), ('V120', '120V'), ('V230', '230V'), ('V12', '12V'))
AMPS = (('A1', '1A'), ('A5', '5A'), ('A10', '10A'), ('A0p1', '0.1A'))


# ==================================================================== converters
def bushing(m, x, z, y, h, r, colour, tall):
    """A porcelain bushing on a lid at height y, h high: a steel collar, one or two sheds, a sleeve in the colour of its conductor."""
    m.box('Collar', (x - r - 0.6, y - 0.4, z - r - 0.6), (x + r + 0.6, y + 0.8, z + r + 0.6), smooth('steel', 0.46), key=f'Collar{r}')
    drum(m, 'Porcelain', 'y', (x, 0, z), r * 0.72, y + 0.6, y + h, ramp='ceramic', v=0.6, cap=disc('ceramic', 0.6), key=f'Porcelain{tall}')
    for i in range(2 if tall else 1):
        a = y + 1.4 + 2.7 * i
        drum(m, 'Shed', 'y', (x, 0, z), r, a, a + 1.4, ramp='ceramic', v=0.68, cap=disc('ceramic', 0.7), key=f'Shed{tall}')
    m.box('Sleeve', (x - 1.4, y + h - 1.4, z - 1.4), (x + 1.4, y + h + 1.2, z + 1.4), smooth(WIRE[colour], 0.52), key='Sleeve' + colour)


def transformer(phases):
    """An oil transformer: a black tank with cooling ribs, on its lid the bushings of both windings with copper bars to the terminal boxes at
    the ends, tall ones for the high voltage (west), low ones for the low voltage (east). The three-phase one has an oil vessel on top."""
    name = 'Transformer' + ('_3P' if phases == 3 else '')
    bid = 'HyTech_' + name
    sh = sheet(name)
    models = {}
    cols = AC3 if phases == 3 else AC1
    rows_z = (-7.2, -2.4, 2.4, 7.2) if phases == 3 else (-4, 4)

    def ratio_plate(ratio):
        def f(c):
            c.fill('white', 0.74).edge(0.1, 0.12)
            c.worn = None
            centred(c, ratio, (c.h - 5) / 2, 'char', 0.16)
        return f
    for look, ratio in (('N10', '10:1'), ('N5', '5:1'), ('N2', '2:1')):
        m = models[look] = Model(f'{name}_{look}', sh)
        for z in (-8.6, 5.4):                                       # skids
            m.box('Skid', (-14.6, 0, z), (46.6, 3, z + 3.2), {'bottom': None, 'all': smooth('char', 0.36)}, key='Skid')
        m.box('Tank', (-7, 2.8, -7.6), (39, 20.6, 7.6), {'ends': None, 'all': plate('char', 0.5, False)})
        for z, xs in ((7.4, [-5.4 + 3 * i for i in range(4)] + [27 + 3 * i for i in range(4)]), (-11.8, [-5.4 + 3.2 * i for i in range(14)])):
            for i, x in enumerate(xs):                              # ribs in which the oil cools
                m.box('Rib', (x, 5, z), (x + 1.4, 18.6, z + 4.4), smooth('char', 0.58), key=f'Rib{i % 3}')
        for y in (6.6, 15.8):
            m.box('Tie', (-5.8, y, -12.2), (38, y + 1.2, -11.6), smooth('char', 0.42), key='Tie')
        m.box('Lid', (-7.8, 20.4, -9.4), (39.8, 22.4, 9.4), over(plate('char', 0.46, False), lambda c: c.bolts(only=[(3 + 6 * i, y) for i in range(c.w // 6) for y in (1, c.h - 3)]) if c.face == 'top' else None))
        for side, x, s in (('W', -14.4, 1), ('E', 38.6, -1)):       # terminal boxes
            m.box('Box', (x, 2.9, -9.8), (x + 7.8, 21.6, 9.8), enamel('beige', 0.58), key='Box' + side)
            m.box('BoxLid', (x - 0.4, 21.4, -10.4), (x + 8.2, 23, 10.4), smooth('char', 0.42), key='BoxLid')
        cable_socket(m, 'W', inner=13, colours=cols)
        cable_socket(m, 'E', at=(32, 16, 0), inner=13, colours=cols)
        r = 2.2 if phases == 3 else 2.8
        for z, c in zip(rows_z, cols):
            bushing(m, -1.6, z, 22.4, 7, r, c, True)
            m.box('BarHigh', (-10.6, 29.2, z - 0.6), (-2.8, 30.3, z + 0.6), smooth('copper', 0.42), key='BarHigh')
            m.box('DropHigh', (-10.8, 22.8, z - 0.7), (-9.4, 30.4, z + 0.7), smooth('copper', 0.42), key='DropHigh')
            bushing(m, 33.6, z, 22.4, 4, r, c, False)
            m.box('BarLow', (34.8, 25.8, z - 1.2), (42.6, 27.2, z + 1.2), smooth('copper', 0.42), key='BarLow')
            m.box('DropLow', (41.2, 22.8, z - 1.3), (42.8, 27.3, z + 1.3), smooth('copper', 0.42), key='DropLow')
        if phases == 3:                                             # the oil vessel on its saddles, with a pipe down to the tank
            drum(m, 'Oil', 'x', (0, 27.4, 0), 4, 5.4, 26.6, ramp='char', v=0.52, cap=disc('char', 0.5, (0.6,)))
            for x in (8, 21.6):
                m.box('Saddle', (x, 22.2, -3.4), (x + 2.4, 26, 3.4), smooth('char', 0.42), key='Saddle')
                drum(m, 'Strap', 'x', (0, 27.4, 0), 4.3, x + 0.4, x + 2, ramp='steel', v=0.46, cap=smooth('steel', 0.46), key='Strap')
            drum(m, 'Filler', 'y', (16, 0, 0), 1.6, 30.8, 32, ramp='brass', v=0.5, cap=disc('brass', 0.55))
            conduit(m, [(14, 24, 3), (14, 24, 7), (14, 21.6, 7)], 1, 'steel', 0.44, 'OilPipe')
        else:
            m.box('Hatch', (9, 22.2, -5), (23, 23.6, 5), plate('char', 0.5, True))
            drum(m, 'Filler', 'y', (16, 0, 0), 2, 23.4, 26, ramp='brass', v=0.5, cap=disc('brass', 0.55))
            for x in (9.6, 22.4):
                eye(m, (x, 22.4, 6.8))
                eye(m, (x, 22.4, -6.8))
        p = Panel(m, bid, 'S', (16.4, 11.8, 7.6))
        p.box('Board', (-10.4, -7.6, -0.4), (10.4, 7.8, 5), enamel('beige', 0.62))
        p.dial(-6.7, 3, 3.9, 'primaryVolts', 1000, 'V', z=5, curve=0.5, marks=[0, 50, 200, 500, 1000], numbers=False, deep=1.4)
        p.dial(0, 3, 2.8, 'strain', 1, '%', z=5, zone=(0.85, 1), marks=[0, 0.25, 0.5, 0.75, 1], deep=1.4)
        p.dial(6.7, 3, 3.9, 'volts', 500, 'V', z=5, curve=0.5, marks=[0, 25, 100, 250, 500], numbers=False, deep=1.4)
        p.box('Ratio', (-8, -6.8, 4.8), (8, -1.4, 5.5), {'front': ratio_plate(ratio), 'back': None, 'all': smooth('white', 0.6)}, key='Ratio_' + look, ao=False)
    return dict(models=models, size=(2, 1, 1), heavy=True, boxes=[((-16, 0, -12.2), (48, 31.4, 14))])


def tube(m, x, z, y, bid, key):
    """A valve that glows blue while current flows through it: bakelite socket, glass, a steel cap."""
    drum(m, 'Base', 'y', (x, 0, z), 3.4, y, y + 1.8, ramp='bakelite', v=0.42, cap=disc('bakelite', 0.42), key='TubeBase')
    drum(m, 'Tube', 'y', (x, 0, z), 2.9, y + 1.6, y + 6.4, paint=over(shell('glass', 0.1, vertical=True), lambda c: c.add(0.14, (0, 1, 1, c.h - 2))), cap=disc('glass', 0.16), key='Tube')
    drum(m, 'Cap', 'y', (x, 0, z), 1.7, y + 6.2, y + 8, ramp='steel', v=0.56, cap=disc('steel', 0.6), key='TubeCap')
    for side, q in (('S', 1), ('N', -1)):
        dials.lamp(bid, (x, y + 4, z + q * 2.9), side, 'blue', 0, key, 1, shape=(1.7, 3.6))


def inverter():
    """A valve inverter: a beige cabinet with a black board, on its deck two tubes behind a guard that glow while it works."""
    bid = 'HyTech_Inverter'
    m = Model('Inverter', sheet('Inverter'))
    sole(m, (-12, -11), (12, 10.6))
    m.box('Cabinet', (-11, 2.8, -9.4), (11, 20.6, 7.4), enamel('beige', 0.58))
    m.box('Deck', (-11.8, 20.4, -10.2), (11.8, 22.4, 8.2), smooth('char', 0.42))
    for x in (-5.4, 5.4):
        tube(m, x, 1.4, 22.2, bid, 'power')
    m.box('Coil', (-8, 22.2, -8.6), (8, 27, -3.6), {'bottom': None, 'all': fins('char', 0.42, 3, True, 0.18)})
    for x in (-10.6, 9.4):                                          # the guard
        for z in (-9, 5.8):
            m.box('Post', (x, 22.2, z), (x + 1.2, 30.4, z + 1.2), smooth('steel', 0.46), key='Post')
        m.box('RailZ', (x, 29.2, -8), (x + 1.2, 30.3, 6), smooth('steel', 0.5), key='RailZ')
    for z in (-9, 5.8):
        m.box('RailX', (-10.8, 29.3, z), (10.8, 30.4, z + 1.2), smooth('steel', 0.5), key='RailX')
    p = Panel(m, bid, 'S', (0, 11.6, 7.4))
    p.box('Board', (-10, -8, -0.4), (10, 8.2, 1.4), smooth('bakelite', 0.36))
    p.bolts(-8.9, -6.9, 8.9, 7.1, z=1.4, r=0.6)
    p.dial(-5, 2.8, 4.6, 'dcVolts', 50, 'V=', z=1.4, marks=[0, 10, 20, 30, 40, 50], numbers=False)
    p.dial(5, 2.8, 4.6, 'volts', 500, 'V~', z=1.4, marks=[0, 100, 200, 300, 400, 500], numbers=False)
    p.lamp(-7.6, -4.8, 'green', 'power', 1, r=1, z=1.4)
    p.text(0, -5, '50 Hz', z=1.4, w=11.5)
    p.knob(7.6, -4.8, 1.4, z=1.4)
    q = Panel(m, bid, 'N', (0, 11.6, -9.4), 'Rear')
    q.grille(-8, -5, 8, 5)
    for s, x in (('W', -11), ('E', 11)):
        m.box('Entry', (min(x, x * 1.06), 9.4, -6.4), (max(x, x * 1.06), 22.4 - 2.2, 6.4), smooth('char', 0.36), key='Entry')
    cable_socket(m, 'W', inner=10, colours=DC)
    cable_socket(m, 'E', inner=10, colours=AC1)
    return dict(models=m, heavy=True, boxes=hull(((-12, 0, -11), (12, 31, 11)), LINE))


def rectifier(phases):
    """One phase: a selenium stack, square plates on a bolt, with copper links and two meters. Three phases: a mercury arc rectifier, a
    glass flask with an arm for each phase in a cabinet, blue while it works."""
    name = 'Rectifier' + ('_3P' if phases == 3 else '')
    bid = 'HyTech_' + name
    m = Model(name, sheet(name))
    if phases == 3:
        sole(m, (-12, -11), (12, 11))
        m.box('Cabinet', (-11, 2.8, -10), (11, 29, 2), enamel('beige', 0.58))
        m.box('Roof', (-11.8, 28.8, -10.8), (11.8, 31, 9.6), smooth('char', 0.42))
        u = Panel(m, bid, 'U', (0, 31, -1), 'Roof')
        u.grille(-8, -6, 8, 6, vertical=True)
        for s in (-1, 1):
            m.box('Post', (10.9 * s if s < 0 else 7.6, 2.9, 1.8), (-7.6 if s < 0 else 10.9, 28.9, 9), enamel('beige', 0.6), key=f'Post{s}')
        m.box('Lintel', (-7.8, 26, 1.8), (7.8, 28.9, 8.9), smooth('beige', 0.58))
        m.box('Cell', (-7.8, 12.6, 1.6), (7.8, 26.2, 2.4), {'back': None, 'all': smooth('bakelite', 0.3)})
        p = Panel(m, bid, 'S', (0, 8, 9))
        p.box('Board', (-10.2, -5.1, -7.2), (10.2, 5.2, 1), smooth('bakelite', 0.36))
        p.dial(-5.6, 0, 4.4, 'current', 30, 'A', z=1, zone=(0.9, 1), marks=[0, 5, 10, 15, 20, 25, 30], numbers=False)
        p.dial(5.6, 0, 4.4, 'power', 10000, 'kW', z=1, curve=0.5, shown=0.001, marks=[0, 0.5, 2, 5, 10], numbers=False)
        p.lamp(0, 2, 'green', 'current', 0.01, r=0.9, z=1)
        p.toggle(0, -2.4, z=1)
        # the flask: pool, bulb, three arms with the colours of the phases
        g = lambda v: over(shell('glass', v, vertical=True), lambda c: c.add(0.12, (0, 0, 1, c.h)))
        drum(m, 'Pool', 'y', (0, 0, 5.4), 2.2, 13, 15, ramp='steel', v=0.64, cap=disc('steel', 0.6))
        for i, (r, a, b, v) in enumerate(((2.8, 14.8, 16.6, 0.14), (4, 16.4, 21.6, 0.18), (2.9, 21.4, 23.4, 0.22))):
            drum(m, f'Flask{i}', 'y', (0, 0, 5.4 if i != 1 else 5), r, a, b, paint=g(v), cap=disc('glass', v + 0.04))
        for x, y, a, c in ((-5, 20.6, 50, 'L1'), (5, 20.6, -50, 'L3'), (0, 24, 0, 'L2')):
            h = m.group('Arm', (x, y, 5), ('z', a))
            m.box('ArmGlass', (-1.1, -2.2, -1.1), (1.1, 1.2, 1.1), smooth('glass', 0.34), parent=h, key='ArmGlass')
            m.box('ArmCap', (-1.4, 1, -1.4), (1.4, 2.6, 1.4), smooth(WIRE[c], 0.54), parent=h, key='ArmCap' + c)
        dials.lamp(bid, (0, 19, 9), 'S', 'blue', 0, 'current', 0.01, shape=(2.8, 4.4))
        q = Panel(m, bid, 'N', (0, 16, -10), 'Rear')
        q.grille(-8, -9, 8, 8)
        for s in 'WE':
            m.box('Entry', *((-11.9, 9.6, -6.4), (-10.8, 22.4, 6.4)) if s == 'W' else ((10.8, 9.6, -6.4), (11.9, 22.4, 6.4)), smooth('char', 0.36), key='Entry')
        cable_socket(m, 'W', inner=11, colours=AC3)
        cable_socket(m, 'E', inner=11, colours=DC)
        return dict(models=m, heavy=True, looks={}, boxes=hull(((-12, 0, -11), (12, 31, 12)), LINE))
    sole(m, (-12, -11), (12, 11))
    for s in 'WE':
        x = -11 if s == 'W' else 8.4
        m.box('End', (x, 2.8, -7), (x + 2.6, 24, 5), smooth('char', 0.44), key='End' + s)
    drum(m, 'Bolt', 'x', (0, 18.6, -1), 1.8, -12, 12, ramp='steel', v=0.56, cap=disc('steel', 0.58))
    for x in (-11.8, 10.6):
        drum(m, 'Nut', 'x', (0, 18.6, -1), 3, x, x + 1.2, ramp='steel', v=0.48, cap=disc('steel', 0.5), key='Nut')
    for i in range(7):                                              # selenium plates, a copper link over every second gap
        x = -7 + 2.2 * i
        m.box('Plate', (x - 0.1, 10.6 if i % 2 else 11, -9.8), (x + 1, 28.4 if i % 2 else 28, 7.6), {'ends': over(smooth('steel', 0.52), lambda c: c.inset(2, 0.08, 0.04)), 'all': smooth('steel', 0.58)}, key='Plate')
    m.box('Spacer', (-8.6, 15.6, -4), (8.6, 21.6, 2), {'ends': None, 'all': smooth('bakelite', 0.36)})
    for i, (x, c) in enumerate(((-6.9, 'valve'), (-2.5, 'copper'), (1.9, 'copper'), (5.2, 'blue'))):
        m.box('Link', (x, 28, -3), (x + (2.2 if i == 3 else 3.3), 29.2, 1), smooth(c, 0.44), key=f'Link{i}')
    p = Panel(m, bid, 'S', (0, 6.6, 7.8))
    p.box('Board', (-10, -3.9, -1.4), (10, 5, 1.2), enamel('beige', 0.62))
    p.dial(-5.6, 0.6, 3.9, 'current', 30, 'A', z=1.2, zone=(0.9, 1), marks=[0, 5, 10, 15, 20, 25, 30])
    p.dial(5.6, 0.6, 3.9, 'power', 10000, 'kW', z=1.2, curve=0.5, shown=0.001, marks=[0, 0.5, 2, 5, 10])
    p.lamp(0, 0.6, 'green', 'current', 0.01, r=1, z=1.2)
    cable_socket(m, 'W', inner=10, colours=AC1)
    cable_socket(m, 'E', inner=10, colours=DC)
    return dict(models=m, heavy=True, boxes=hull(((-12, 0, -11), (12, 29, 11)), LINE))


def splitter():
    """A cable box: the cable goes in on one side, on the two others a bare wire leaves from porcelain in the colour of its conductor. The
    lid shows the way."""
    m = Model('Cable_Splitter', sheet('Cable_Splitter'))
    sole(m, (-10, -9), (9, 9))
    m.box('Foot', (-5, 2.8, -5), (4, 8, 5), {'top': None, 'all': smooth('char', 0.42)})
    m.box('Body', (-10, 7.6, -8.6), (9, 22.4, 8.6), smooth('bakelite', 0.42))

    def way(c):
        enamel('beige', 0.64)(c)
        x, y = round(c.w * 0.6), c.h // 2
        c.fill('char', 0.26, (3, y - 2, x - 2, 4))
        c.fill('valve', 0.5, (x - 1, 3, 3, y - 4)).fill('blue', 0.5, (x - 1, y + 2, 3, c.h - y - 5))
        c.fill('valve', 0.5, (4, y - 2, x - 3, 2)).fill('blue', 0.5, (4, y, x - 3, 2)).fill('valve', 0.5, (x - 1, y - 4, 3, 4)).fill('blue', 0.5, (x - 1, y, 3, 4))
        for i in range(3):                                          # arrow heads
            c.fill('valve', 0.5, (x - 1 - i, 3 + i, 3 + 2 * i, 1)).fill('blue', 0.5, (x - 1 - i, c.h - 4 - i, 3 + 2 * i, 1))
    m.box('Lid', (-10.8, 22.2, -9.4), (9.8, 24.6, 9.4), {'top': way, 'all': enamel('beige', 0.6)})
    for x in (-9.2, 8.2):
        for z in (-7.8, 7.8):
            m.box('Screw', (x - 0.8, 24.2, z - 0.8), (x + 0.8, 25.4, z + 0.8), smooth('steel', 0.52), key='LidScrew', ao=False)
    for s, c, q in (('N', 'L1', -1), ('S', 'N', 1)):
        drum(m, 'Porcelain', 'z', (0, 16, 0), 5.6, min(8.4 * q, 10 * q), max(8.4 * q, 10 * q), ramp='ceramic', v=0.64, cap=disc('ceramic', 0.64), key='Porcelain')
        drum(m, 'Mark' + c, 'z', (0, 16, 0), 4.8, min(9.8 * q, 11.4 * q), max(9.8 * q, 11.4 * q), ramp=WIRE[c], v=0.5, cap=disc(WIRE[c], 0.5))
        terminal(m, s, c, inner=11)
    m.box('Gland', (-11.6, 10.2, -5.8), (-9.8, 21.8, 5.8), smooth('char', 0.36))
    cable_socket(m, 'W', inner=11)
    return dict(models=m, boxes=[((-16, 0, -16), (9.8, 25, 16))])


def distributor():
    """A distribution box: four screw fuses on the corners of its lid, a plate in the colour of the phase around each branch."""
    bid = 'HyTech_Distributor'
    m = Model('Distributor', sheet('Distributor'))
    sole(m, (-12, -12), (12, 12))
    m.box('Body', (-11, 2.8, -11), (11, 24.4, 11), enamel('beige', 0.6))
    m.box('Lid', (-11.8, 24.2, -11.8), (11.8, 26.6, 11.8), smooth('char', 0.42))
    for side, c, words in (('N', 'L1', 'L1'), ('S', 'L3', 'L3')):
        p = Panel(m, bid, side, (0, 16, 11 if side == 'S' else -11))
        p.box('Plate' + c, (-7.4, -7.4, -0.4), (7.4, 7.4, 1), plate(WIRE[c], 0.48, False))
        p.bolts(-6.2, -6.2, 6.2, 6.2, z=1, r=0.7)
        p.text(0, -10.1, words, z=0, w=8)
        cable_socket(m, side, inner=11, colours=(c, 'N'))
    for side, x in (('W', -11), ('E', 11)):
        p = Panel(m, bid, side, (x, 16, 0))
        p.box('PlateAll', (-7.4, -7.4, -0.4), (7.4, 7.4, 1), smooth('char', 0.42))
        p.bolts(-6.2, -6.2, 6.2, 6.2, z=1, r=0.7)
        cable_socket(m, side, inner=11, colours=AC3)
    m.box('PlateL2', (-6.6, 26.4, -6.6), (6.6, 27.6, 6.6), plate(WIRE['L2'], 0.5, False))
    cable_socket(m, 'U', inner=11, colours=('L2', 'N'))
    for (x, z), c in zip(((-8.6, -8.6), (8.6, -8.6), (8.6, 8.6), (-8.6, 8.6)), AC3):   # screw fuses: porcelain heads with a coloured eye
        drum(m, 'Fuse', 'y', (x, 0, z), 2.7, 26.4, 28.6, ramp='ceramic', v=0.66, cap=disc('ceramic', 0.68), key='Fuse')
        m.box('Eye', (x - 1.1, 28.4, z - 1.1), (x + 1.1, 29.2, z + 1.1), smooth(WIRE[c], 0.54), key='Eye' + c, ao=False)
    return dict(models=m, boxes=[((-16, 0, -16), (16, 32, 16))])


def oscilloscope():
    """A laboratory oscilloscope: a round green tube with its scale in a deep black ring, beside and below it the knobs."""
    bid = 'HyTech_Oscilloscope'
    m = Model('Oscilloscope', sheet('Oscilloscope'))
    for x in (-9.6, 6.6):
        for z in (-8, 4):
            m.box('Foot', (x, 0, z), (x + 3, 2.6, z + 3), smooth('bakelite', 0.34), key='Foot')
    m.box('Case', (-11, 2.4, -9.6), (11, 26.4, 5.6), smooth('char', 0.46))
    m.box('Neck', (-7.6, 9.6, -12), (1.4, 22, -9.4), fins('char', 0.4, 3, False, 0.16))
    for s in (-1, 1):
        q = Panel(m, bid, 'E' if s > 0 else 'W', (11 * s, 23.6, -2), 'Vent')
        q.grille(-6, -1.8, 6, 1.4)
        blank(m, 'E' if s > 0 else 'W', 11, 5.2)
    m.box('Front', (-11.8, 1.8, 5.4), (11.8, 27, 7.6), enamel('beige', 0.62))
    p = Panel(m, bid, 'S', (0, 0, 7.6))
    p.round('Ring', -3.2, 17.6, 8, -0.4, 2.6, 'bakelite', 0.4, n=12)
    p.round('RingIn', -3.2, 17.6, 7, 2.4, 3.4, 'bakelite', 0.46, n=12)

    def tube_face(c):
        """The lit screen: a scale of eight fields, on it one calm wave."""
        c.fill('green', 0.1)
        c.worn = None
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        cx = c.w / 2
        d = np.hypot(xx - cx, yy - cx)
        c.v += 0.07 * (1 - (d / cx) ** 2)
        for k in range(-3, 4):
            for v in (c.v[:, int(cx + k * c.w / 7.4)], c.v[int(cx + k * c.w / 7.4), :]):
                v += 0.1 if k == 0 else 0.05
        trace([c.h / 4 - 0.5 - 2.9 * math.sin(2 * math.pi * i / (c.w / 4)) for i in range(c.w // 2 + 1)], v=0.86)(c)
        c.a[d > cx - 0.1] = 0
        c.light()
    p.box('Screen', (-9.4, 11.4, 3), (3, 23.8, 3.7), {'front': tube_face, 'all': None}, shade='fullbright', dense=DENSE, ao=False)
    for i, (y, a) in enumerate(((22.6, -40), (17.6, 30), (12.6, -90))):
        p.knob(8.2, y, 2, angle=a)
    for x, a in ((-8.6, 60), (-3.9, -20)):
        p.knob(x, 5.6, 1.7, angle=a)
    p.lamp(8.2, 7.9, 'green', 'current', 0.001, r=0.9)
    p.toggle(8.2, 4.4)
    p.round('Jack', 1.4, 5.6, 1.7, -0.3, 1, 'brass', 0.5)            # the socket of the probe
    p.round('JackHole', 1.4, 5.6, 0.8, 0.8, 1.5, 'char', 0.2)
    t = Panel(m, bid, 'U', (0, 26.4, -1.6), 'Carry')
    t.handle(0, 0, 14, ramp='leather', v=0.42)
    for s in 'WE':
        port(bid, s, 'cable', inner=11, colours=AC3)
    return dict(models=m, boxes=[((-11.8, 0, -12), (11.8, 29.4, 11))])


# ==================================================================== protection and switching
def breaker():
    """A moulded breaker: a tall black case with arc louvres on top, on its beige front an ammeter whose red zone begins where it trips and
    a big handle in a slot, up = closed."""
    bid = 'HyTech_Breaker'
    sh, models = sheet('Breaker'), {}

    def slot(c):
        c.fill('char', 0.1).edge(0.05, 0.05)
        c.worn = None
    for look, on in (('Closed', True), ('Tripped', False)):
        m = models[look] = Model('Breaker_' + look, sh)
        sole(m, (-11, -9), (11, 9))
        m.box('Case', (-10, 2.8, -7.6), (10, 29, 4), smooth('char', 0.44))
        for s in (-1, 1):                                           # ribs that hold the two halves of the case together
            m.box('Rib', (7.4 * s - 1.2, 2.9, -8.6), (7.4 * s + 1.2, 28.4, -7.4), smooth('char', 0.5), key='Rib')
        m.box('Chute', (-8.6, 28.8, -6.4), (8.6, 31, 2.8), {'bottom': None, 'top': fins('char', 0.42, 3, True, 0.24), 'front': fins('char', 0.4, 3, True, 0.24), 'back': fins('char', 0.4, 3, True, 0.24), 'all': smooth('char', 0.4)})
        q = Panel(m, bid, 'N', (0, 16, -7.6), 'Rear')
        q.text(0, 6, '16 A', w=11)
        q.grille(-5, -8, 5, 1)
        p = Panel(m, bid, 'S', (0, 16, 4))
        p.box('Front', (-9, -12, -0.5), (9, 12.2, 1.4), enamel('beige', 0.62))
        p.dial(-3.9, 6.8, 4.6, 'current', 20, 'A', z=1.4, zone=(0.8, 1), marks=[0, 4, 8, 12, 16, 20], numbers=False)
        pilot(p, 5.4, 9, 'green', on, z=1.4, r=1.3)
        pilot(p, 5.4, 4.4, 'red', not on, z=1.4, r=1.3)
        p.box('Slot', (-4, -11, 1.2), (4, 1, 2.2), {'front': slot, 'back': None, 'all': smooth('char', 0.3)})
        g = m.group('Handle', (0, 11, 4.6), ('x', -32 if on else 32))
        m.box('Lever', (-1.4, -1.4, 0), (1.4, 1.4, 6), smooth('steel', 0.5), parent=g, key='Lever')
        m.box('Grip', (-3.4, -2, 5), (3.4, 2, 9.2), smooth('safety', 0.54), parent=g, key='Grip')
        for y, k in ((-1.4, 'I'), (-9, 'O')):
            p.text(6.6, y, k, z=1.4, w=3.6, plate_ramp='white')
        for s in 'WE':
            blank(m, s, 10, 5)
    line_ports(bid)
    return dict(models=models, icon='Closed', boxes=[((-11, 0, -9), (11, 31, 12))])


def rcd():
    """The cable runs through the wound ring of a current transformer; the beige relay box beside it shows what is missing on the way
    back and opens the line."""
    bid = 'HyTech_Rcd'
    sh, models = sheet('Rcd'), {}
    for look, on in (('Closed', True), ('Tripped', False)):
        m = models[look] = Model('Rcd_' + look, sh)
        sole(m, (-13, -9), (12, 9))
        drum(m, 'Ring', 'x', (0, 16, 0), 10.6, -11, -4.6, paint=fins(WINDING, 0.42, 2, False, 0.14), cap=disc(WINDING, 0.42, (0.62,)), n=12)
        for i in range(3):                                          # linen bands around the winding
            g = m.group('Band', (-7.8, 16, 0), ('x', 30 + 120 * i))
            m.box('BandBar', (-3.7, 4.6, -1.5), (3.7, 11.2, 1.5), smooth('ceramic', 0.56), parent=g, key='BandBar')
        m.box('Saddle', (-10, 2.8, -6), (-5.6, 7.6, 6), smooth('char', 0.42))
        drum(m, 'Core', 'x', (0, 16, 0), 4.6, -13, -2, ramp='char', v=0.36, cap=disc('char', 0.4, (0.5,)))
        m.box('Box', (-3, 2.8, -7.6), (11, 29, 5), enamel('beige', 0.58))
        m.box('Lid', (-3.6, 28.8, -8.2), (11.6, 30.4, 5.6), smooth('char', 0.42))
        p = Panel(m, bid, 'S', (4, 16, 5))
        p.box('Front', (-6.2, -11.6, -0.5), (6.2, 12, 1.2), smooth('bakelite', 0.36))
        p.dial(-1.2, 7.2, 4.2, 'imbalance', 0.05, 'mA', z=1.2, zone=(0.6, 1), shown=1000, marks=[0, 10, 20, 30, 40, 50], numbers=False)
        pilot(p, 4.6, 10, 'green', on, z=1.2, r=0.9)
        pilot(p, 4.6, 4.6, 'red', not on, z=1.2, r=0.9)
        p.box('Slot', (-4.4, -7.6, 1), (2.6, 1.6, 1.9), {'front': lambda c: c.fill('char', 0.1), 'back': None, 'all': smooth('char', 0.3)})
        g = m.group('Handle', (3.1, 13.4, 5), ('x', -30 if on else 22))
        m.box('Lever', (-1, -1.1, 0), (1, 1.1, 5), smooth('steel', 0.5), parent=g, key='Lever')
        m.box('Grip', (-2.6, -1.6, 4), (2.6, 1.6, 7.6), smooth('safety', 0.54), parent=g, key='Grip')
        p.round('TestRing', 4.4, -4.4, 1.6, 0.8, 1.9, 'steel', 0.5)     # the test button
        p.round('Test', 4.4, -4.4, 1.1, 1.6, 2.8, 'blue', 0.55)
        p.text(0, -9.6, 'TEST', z=1.2, w=9)
        blank(m, 'E', 11, 5)
        q = Panel(m, bid, 'N', (4, 16, -7.6), 'Rear')
        q.grille(-5, 3, 5, 9)
    port(bid, 'W', 'cable', inner=13)
    port(bid, 'E', 'cable', inner=11)
    return dict(models=models, icon='Closed', boxes=[((-13, 0, -10.6), (12, 30, 11.6))])


def switch():
    """A round cast load switch: handle upright on I = on, level on O = off."""
    bid = 'HyTech_Switch'
    sh, models = sheet('Switch'), {}

    def face(c):
        """The beige dial with I on top and O to the right."""
        disc('beige', 0.64)(c)
        cx, cy = c.w / 2, c.h / 2
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        c.a[np.hypot(xx - cx, yy - cy) > cx - 0.2] = 0
        for a in range(0, 360, 90):
            for u in np.arange(cx - 3.2, cx - 1, 0.5):
                c.px(cx + u * math.sin(math.radians(a)), cy - u * math.cos(math.radians(a)), v=0.4, ramp='char')
        c.fill('green', 0.42, (round(cx) - 1, 4, 2, 5))
        x, y = c.w - 9, round(cy) - 3
        c.fill('valve', 0.46, (x, y, 5, 6)).fill('beige', 0.66, (x + 2, y + 2, 1, 2))
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Switch_' + look, sh)
        sole(m, (-11, -9), (11, 8))
        m.box('Bracket', (-6, 2.8, -7), (6, 9, 4), {'top': None, 'all': smooth('char', 0.42)})
        drum(m, 'Case', 'z', (0, 16.6, 0), 11.2, -7.6, 3.4, ramp='char', v=0.46, cap=disc('char', 0.44, (0.55,)), n=12)
        drum(m, 'Flange', 'z', (0, 16.6, 0), 12.4, 1.2, 4, ramp='char', v=0.5, cap=smooth('char', 0.48), n=12)
        for i in range(6):
            a = math.radians(30 + 60 * i)
            x, y = 11.2 * math.sin(a), 16.6 + 11.2 * math.cos(a)
            m.box('Bolt', (x - 1, y - 1, 3.6), (x + 1, y + 1, 5), smooth('steel', 0.54), key='Bolt', ao=False)
        drum(m, 'Plinth', 'z', (0, 16.6, 0), 9.6, 3.8, 5, ramp='beige', v=0.5, cap=smooth('beige', 0.5), n=12)
        m.box('Dial', (-9.4, 7.2, 4.6), (9.4, 26, 5.2), {'front': face, 'all': None}, dense=2)
        g = m.group('Handle', (0, 16.6, 5), None if on else ('z', -90))
        drum(m, 'Hub', 'z', (0, 0, 0), 3.6, 0, 3, ramp='char', v=0.4, cap=disc('char', 0.42), parent=g)
        m.box('Grip', (-1.9, -5, 2), (1.9, 7.6, 7), smooth('safety', 0.54), parent=g, key='Grip')
        m.box('Pointer', (-0.5, 4, 6.8), (0.5, 7, 7.5), smooth('white', 0.8), parent=g, key='Pointer')
        q = Panel(m, bid, 'S', (0, 5.4, 4), 'Low')
        pilot(q, 0, 0, 'green', on, r=1.3, z=0.2)
        for s in 'WE':
            blank(m, s, 11, 5)
        eye(m, (0, 27.4, -2.4), 'steel')
    line_ports(bid)
    return dict(models=models, boxes=[((-12.4, 0, -9), (12.4, 31, 12))])


def fuse():
    """A glass cartridge in two copper clips on porcelain: one sees the silver wire in it. Blown: the glass is black, the wire gone and the
    red marker has jumped out."""
    bid = 'HyTech_Fuse'
    sh, models = sheet('Fuse'), {}

    def clear(c):
        """Clean glass: nothing but its shine."""
        c.fill('glass', 0.62).hole()
        c.worn = None
        c.a[:1] = 1
        for i in range(c.w):
            for j in range(1, c.h):
                if c.face == 'top' and i + j in (4, 5, 6):
                    c.a[j, i], c.v[j, i] = 1, 0.8

    def soot(c):
        """Burnt glass: brown-black, clearer at the ends."""
        c.fill('char', 0.16).brush(0.05)
        c.worn = None
        xx = np.abs(np.arange(c.w) + 0.5 - c.w / 2) / (c.w / 2)
        ragged = c.rng.uniform(-0.12, 0.12, c.w)
        for i in np.nonzero(xx + ragged > 0.86)[0]:
            c.fill('glass', 0.4, (i, 0, 1, c.h))
    for look, whole in (('Closed', True), ('Blown', False)):
        m = models[look] = Model('Fuse_' + look, sh)
        sole(m, (-13, -8), (13, 8))
        for s in (-1, 1):
            drum(m, 'Insulator', 'y', (9.2 * s, 0, 0), 4.6, 2.8, 5.2, ramp='ceramic', v=0.62, cap=disc('ceramic', 0.62), key='InsulatorA')
            drum(m, 'Insulator', 'y', (9.2 * s, 0, 0), 3.6, 5, 8, ramp='ceramic', v=0.68, cap=disc('ceramic', 0.68), key='InsulatorB')
            m.box('Clip', (9.2 * s - 2, 7.8, -6.6), (9.2 * s + 2, 10.4, 6.6), smooth('copper', 0.42), key='Clip')
            for z in (-7.6, 6):
                m.box('Jaw', (9.2 * s - 1.8, 7.9, z), (9.2 * s + 1.8, 20.6, z + 1.6), smooth('copper', 0.44), key='Jaw')
            drum(m, 'Cap', 'x', (0, 16, 0), 6.7, min(6.4 * s, 12 * s), max(6.4 * s, 12 * s), ramp='brass', v=0.48, cap=disc('brass', 0.5, (0.55,)), key='Cap')
            drum(m, 'Bead', 'x', (0, 16, 0), 7, min(6 * s, 7.4 * s), max(6 * s, 7.4 * s), ramp='brass', v=0.56, cap=smooth('brass', 0.5), key='Bead')
        drum(m, 'Glass', 'x', (0, 16, 0), 5.8, -6.4, 6.4, paint=clear if whole else soot, cap=smooth('brass', 0.4), key='Glass' + look)
        if whole:
            m.box('Wire', (-6.4, 15.3, -0.7), (6.4, 16.7, 0.7), smooth('steel', 0.76))
            for x in (-3, 0, 3):
                m.box('Bead', (x - 0.9, 14.6, -1.4), (x + 0.9, 17.4, 1.4), smooth('steel', 0.68), key='WireBead')
        q = Panel(m, bid, 'S', (0, 4.6, 8), 'Label')
        q.box('Edge', (-6.4, -1.9, -3), (6.4, 2.6, -0.4), smooth('char', 0.42))
        q.text(0, 0.3, '10 A', z=-0.4, w=9.4)
        drum(m, 'Marker', 'y', (9.2, 0, 0), 1.4, 21, 23.4 if whole else 27.6, ramp='green' if whole else 'valve', v=0.44 if whole else 0.56, key='Marker' + look)
        m.box('MarkerSeat', (7, 20.4, -2.4), (11.4, 22.4, 2.4), smooth('brass', 0.46))
    line_ports(bid, 12)
    return dict(models=models, icon='Closed', boxes=[((-13, 0, -8), (13, 25, 8))])


def wall_plate(name, on, sh):
    """The box of a switch on a wall behind it (north): a black back, a cream plate with two screws."""
    m = Model(f'{name}_{"On" if on else "Off"}', sh)
    m.box('Back', (-5.5, 8.5, -16), (5.5, 23.5, -14.4), smooth('bakelite', 0.4))
    m.box('Plate', (-5, 9, -14.6), (5, 23, -13.4), {'back': None, 'all': smooth('ceramic', 0.68)})
    for y in (10.4, 21.6):
        m.box('Screw', (-0.7, y - 0.7, -13.6), (0.7, y + 0.7, -13), smooth('brass', 0.5), key='Screw', ao=False)
    return m


def wall_switch():
    """The tumbler switch of an old hall: round porcelain, a bakelite toggle; up = on, then the small window is green."""
    sh, models = sheet('Wall_Switch'), {}
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = wall_plate('Wall_Switch', on, sh)
        drum(m, 'Rose', 'z', (0, 15.6, 0), 4.4, -13.6, -12.6, ramp='bakelite', v=0.4, cap=disc('bakelite', 0.42))
        drum(m, 'Nut', 'z', (0, 15.6, 0), 2.6, -12.8, -11.8, ramp='brass', v=0.5, cap=disc('brass', 0.52))
        g = m.group('Toggle', (0, 15.6, -12.8), ('x', -48 if on else 48))
        m.box('Stem', (-1, -1, 0), (1, 1, 4), smooth('bakelite', 0.44), parent=g, key='Stem')
        m.box('Knob', (-1.6, -1.6, 3), (1.6, 1.6, 6.4), smooth('bakelite', 0.5), parent=g, key='Knob')
        m.box('Mark', (2.4, 19.8, -13.6), (4, 21.4, -12.9), (lambda c: c.fill('lime', 0.62).light()) if on else smooth('char', 0.36), shade='fullbright' if on else 'flat', key='Mark' + look, ao=False)
    return dict(models=models, looks={'Off': {}, 'On': {}}, icon='On')


def wall_button():
    """A yellow mushroom button in a bakelite collar."""
    sh, models = sheet('Wall_Button'), {}
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = wall_plate('Wall_Button', on, sh)
        drum(m, 'Collar', 'z', (0, 16, 0), 4.3, -13.6, -12.2, ramp='bakelite', v=0.42, cap=disc('bakelite', 0.42))
        drum(m, 'Stem', 'z', (0, 16, 0), 2.4, -12.4, -11.6 if on else -10.4, ramp='steel', v=0.5, key='Stem' + look)
        a = -11.8 if on else -10.6
        drum(m, 'Button', 'z', (0, 16, 0), 3.6, a, a + 1.6, ramp='safety', v=0.52, key='Button')
        drum(m, 'Crown', 'z', (0, 16, 0), 2.4, a + 1.4, a + 2.2, ramp='safety', v=0.58, cap=disc('safety', 0.6), key='Crown')
    return dict(models=models, looks={'Off': {}, 'On': {}}, icon='Off')


# how both hang: like the game's paintings and wall torches, on the full face of the block behind them
ON_WALL = {'Material': 'Empty', 'PlacementSettings': {'RotationMode': 'BlockNormal', 'PlaceInEmptyBlocks': True}, 'Support': {'North': [{'FaceType': 'Full'}]}}


def relay():
    """An open contactor on a bakelite board: the coil lies north to south, above it a yellow armature that closes the copper contact
    from west to east."""
    bid = 'HyTech_Relay'
    sh, models = sheet('Relay'), {}
    for look, on in (('Open', False), ('Closed', True)):
        m = models[look] = Model('Relay_' + look, sh)
        sole(m, (-13, -13), (13, 13), 4)
        # the contact: a copper angle on porcelain at each end
        for s in (-1, 1):
            drum(m, 'Insulator', 'y', (9.6 * s, 0, 0), 3.6, 3.8, 6.8, ramp='ceramic', v=0.64, cap=disc('ceramic', 0.64), key='Insulator')
            m.box('Angle', (9.6 * s - 1.8, 6.6, -3.4), (9.6 * s + 1.8, 21, 3.4), smooth('copper', 0.42), key='Angle')
            m.box('Tip', (9.6 * s - 2, 20.8, -2.4), (9.6 * s + 2, 22.6, 2.4), smooth('steel', 0.72), key='Tip')
        # the coil in its yoke
        for side, z in (('N', -11), ('S', 8.4)):
            m.box('Cheek', (-5.4, 3.8, z), (5.4, 19.6, z + 2.6), smooth('char', 0.46), key='Cheek' + side)
        drum(m, 'Coil', 'z', (0, 12.4, 0), 6.4, -8.6, 8.6, paint=fins(WINDING, 0.46, 2, True, 0.1), cap=smooth('char', 0.4))
        for z in (-6.6, 5):
            drum(m, 'Tape', 'z', (0, 12.4, 0), 6.7, z, z + 1.6, ramp='ceramic', v=0.56, cap=smooth('ceramic', 0.5), key='Tape')
        m.box('Core', (-2.6, 17.6, -3), (2.6, 20.4, 3), smooth('steel', 0.46))
        # the armature turns on the west contact; closed it lies on the core and on both tips
        g = m.group('Armature', (-9.6, 22.8, 0), None if on else ('z', 15))
        m.box('Bar', (-2, 0, -2.8), (21.2, 2.6, 2.8), smooth('safety', 0.54), parent=g, key='Bar')
        m.box('Bridge', (-1.8, -0.4, -2), (21, 0.4, 2), smooth('copper', 0.46), parent=g, key='Bridge')
        m.box('Weight', (7.4, 2.4, -2), (11.8, 4.4, 2), smooth('steel', 0.5), parent=g, key='Weight')
        m.box('Hinge', (-11.4, 22, -4.4), (-7.8, 24.6, -2.9), smooth('steel', 0.5), key='Hinge')
        m.box('Hinge', (-11.4, 22, 2.9), (-7.8, 24.6, 4.4), smooth('steel', 0.5), key='Hinge')
        for s in 'WENS':
            terminal(m, s, None, inner=10.6)
    return dict(models=models, icon='Open', boxes=[((-13, 0, -13), (13, 29, 13))])


def float_switch():
    """A float chamber on a pipe flange with a sight glass; the float lifts a rod that works the contact in the bakelite head."""
    bid = 'HyTech_Float_Switch'
    sh, models = sheet('Float_Switch'), {}
    for look, on in (('Open', False), ('Closed', True)):
        m = models[look] = Model('Float_Switch_' + look, sh)
        flange(m, 'D', neck=0)
        drum(m, 'Neck', 'y', (0, 0, 0), 6.6, 3.8, 6, ramp='iron', v=0.48, cap=disc('iron', 0.5))
        drum(m, 'Chamber', 'y', (0, 0, 0), 8.6, 5.6, 20.4, ramp='iron', v=0.54, cap=disc('iron', 0.54), n=12)
        drum(m, 'Joint', 'y', (0, 0, 0), 10, 19.4, 22, ramp='iron', v=0.46, cap=disc('iron', 0.48), n=12)
        drum(m, 'Head', 'y', (0, 0, 0), 7.6, 21.8, 27, ramp='bakelite', v=0.42, cap=disc('bakelite', 0.44, (0.75,)))
        for i in range(6):
            a = math.radians(60 * i)
            x, z = 8.8 * math.sin(a), 8.8 * math.cos(a)
            m.box('Bolt', (x - 0.8, 21.8, z - 0.8), (x + 0.8, 23, z + 0.8), smooth('steel', 0.52), key='Bolt', ao=False)

        def window(c, on=on):
            c.fill('char', 0.14)
            c.worn = None
            y = round(c.h * (0.24 if on else 0.68))
            c.fill('water', 0.56, (0, y, c.w, c.h)).fill('water', 0.74, (0, y, c.w, 1))
            c.fill('safety', 0.58, (1, y - 2, c.w - 2, 4)).fill('safety', 0.72, (1, y - 2, c.w - 2, 1))
        for side in 'SN':
            p = Panel(m, bid, side, (0, 12.6, 8.6 if side == 'S' else -8.6), 'Sight')
            p.box('Frame', (-3.4, -6, -0.6), (3.4, 6, 1.6), smooth('brass', 0.44))
            p.box('Glass', (-2, -4.8, 1.2), (2, 4.8, 1.9), {'front': window, 'back': None, 'all': smooth('char', 0.3)}, key='Window' + look, dense=1)
        q = Panel(m, bid, 'S', (0, 24.4, 7.6), 'HeadFront')
        pilot(q, 0, 0, 'green', on, r=1.2, z=0)
        top = 31.4 if on else 28.6                                      # the rod stands out as far as the float has risen
        drum(m, 'Gland', 'y', (0, 0, 0), 2.6, 26.8, 28, ramp='brass', v=0.5, cap=disc('brass', 0.52))
        if on:
            m.box('Rod', (-0.8, 27.8, -0.8), (0.8, 30, 0.8), smooth('steel', 0.62), key='Rod')
        drum(m, 'Button', 'y', (0, 0, 0), 1.8, top - 1.6, top, ramp='safety', v=0.54, key='Button')
    for s in 'WE':
        port(bid, s, 'wire', inner=8)
    return dict(models=models, icon='Closed', boxes=[((-10, 0, -10.6), (10, 29, 10.6))])


def diode():
    """The component itself, large, in two clips: a dark body with its sign (the arrow points where current goes) and a white ring at the
    end where it leaves."""
    m = Model('Diode', sheet('Diode'))
    sole(m, (-13, -8.5), (13, 8.5))
    for s in (-1, 1):                                               # porcelain feet with a copper clip
        drum(m, 'Insulator', 'y', (9.4 * s, 0, 0), 4.4, 2.8, 5, ramp='ceramic', v=0.62, cap=disc('ceramic', 0.62), key='InsulatorA')
        drum(m, 'Insulator', 'y', (9.4 * s, 0, 0), 3.4, 4.8, 7.4, ramp='ceramic', v=0.68, cap=disc('ceramic', 0.68), key='InsulatorB')
        m.box('Clip', (9.4 * s - 1.7, 7.2, -5), (9.4 * s + 1.7, 12, 5), smooth('copper', 0.42), key='Clip')
        for z in (-5.6, 4):
            m.box('Jaw', (9.4 * s - 1.5, 7.3, z), (9.4 * s + 1.5, 20, z + 1.6), smooth('copper', 0.44), key='Jaw')
        drum(m, 'Cap', 'x', (0, 16, 0), 4.6, min(7.6 * s, 11.6 * s), max(7.6 * s, 11.6 * s), ramp='steel', v=0.52, cap=disc('steel', 0.55), key='Cap')

    drum(m, 'Body', 'x', (0, 16, 0), 8.4, -8.4, 8.4, ramp='bakelite', v=0.42, cap=disc('bakelite', 0.42, (0.7,)), n=8)
    for a in range(0, 360, 90):                                     # the sign on a plate, on the four sides that one sees
        g = m.group('Sign', (0, 16, 0), ('x', a))
        m.box('SignPlate', (-7.6, -5.4, 5), (3.4, 5.4, 8.7), {'front': diode_sign, 'back': None, 'all': smooth('bakelite', 0.3)}, parent=g, key='SignPlate')
    drum(m, 'Band', 'x', (0, 16, 0), 8.9, 4.4, 7.4, ramp='white', v=0.7, cap=smooth('white', 0.6))
    terminal(m, 'W', 'plus', inner=11)
    terminal(m, 'E', 'minus', inner=11)
    return dict(models=m, boxes=hull(((-13, 0, -9), (13, 25, 9)), WIRES))


def sole(m, lo, hi, y=3, v=0.36):
    """A cast base plate with a screw in every corner: lo and hi are (x, z)."""
    m.box('Sole', (lo[0], 0, lo[1]), (hi[0], y, hi[1]), smooth('char', v))
    for x in (lo[0] + 1.8, hi[0] - 1.8):
        for z in (lo[1] + 1.8, hi[1] - 1.8):
            m.box('Screw', (x - 0.8, y - 0.4, z - 0.8), (x + 0.8, y + 0.6, z + 0.8), smooth('steel', 0.52), key='Screw', ao=False)


def blank(m, side, inner, r=4.2, at=(0, 16, 0)):
    """The round cover of an unused cable entry; a fitting stands on it. inner: where the wall is."""
    x, y, z = at
    s = 1 if side in 'ES' else -1
    d = sorted((s * (inner - 0.6), s * (inner + 0.9)))
    if side in 'WE':
        drum(m, 'Blank', 'x', (0, y, z), r, x + d[0], x + d[1], ramp='char', v=0.34, cap=disc('char', 0.4, (0.45,)), key='Blank')
    else:
        drum(m, 'Blank', 'z', (x, y, 0), r, z + d[0], z + d[1], ramp='char', v=0.34, cap=disc('char', 0.4, (0.45,)), key='Blank')


def ground():
    """A copper rod driven through an inspection pit, with a steel clamp for the wires and the earth sign on a plate."""
    bid = 'HyTech_Ground'
    m = Model('Ground', sheet('Ground'))

    def lid(c):
        c.fill('char', 0.4)
        c.worn = None
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        c.v[(xx + yy) % 4 == 0] += 0.09
        c.v[(xx - yy) % 4 == 0] += 0.05
    m.box('Frame', (-12, 0, -12), (12, 3, 12), plate('char', 0.5, False))
    m.box('Lid', (-10, 2.8, -10), (10, 3.8, 10), {'top': lid, 'bottom': None, 'all': smooth('char', 0.3)})
    for x in (-10.8, 10.8):
        for z in (-10.8, 10.8):
            m.box('Screw', (x - 0.8, 2.6, z - 0.8), (x + 0.8, 3.8, z + 0.8), smooth('steel', 0.52), key='Screw', ao=False)
    drum(m, 'Seal', 'y', (0, 0, 0), 5.6, 3.6, 5.4, ramp='char', v=0.34, cap=disc('char', 0.36))
    drum(m, 'Rod', 'y', (0, 0, 0), 3, 5, 26, ramp='copper', v=0.44, cap=disc('copper', 0.46))
    drum(m, 'Head', 'y', (0, 0, 0), 4, 25.4, 28.4, ramp='steel', v=0.52, cap=disc('steel', 0.56))
    # the clamp: two rings, between them a block with a bolt on every side
    for y in (11.4, 18.8):
        drum(m, 'Ring', 'y', (0, 0, 0), 4.9, y, y + 1.8, ramp='steel', v=0.48, cap=disc('steel', 0.5), key='Ring')
    m.box('Clamp', (-4.4, 12.9, -4.4), (4.4, 19.1, 4.4), smooth('steel', 0.5))
    for s in 'WENS':
        m.box('Jaw' + s, *out(s, 4, 6.4, 2.8), smooth('steel', 0.56), key='Jaw')
        m.box('Bolt' + s, *out(s, 6.2, 7.6, 1.5), smooth('brass', 0.5), key='Bolt')
        port(bid, s, 'wire', inner=6)
    port(bid, 'U', 'wire', inner=11)

    def sign(c):
        c.fill('green', 0.42).edge(0.1, 0.1)
        x, w = c.w // 2, lambda y, n: c.fill('white', 0.86, (c.w / 2 - n, y, 2 * n, 1))
        c.fill('white', 0.86, (x - 1, 2, 2, c.h // 2 - 2))
        for i, n in enumerate((6, 4, 2)):
            w(c.h // 2 + 3 * i, n)
            w(c.h // 2 + 3 * i + 1, n)
    for q in (-1, 1):                                               # the sign leans on two stakes on the pit's frame
        m.box('Stake', (9.4 * q - 0.7, 3, 9.8), (9.4 * q + 0.7, 5, 11.2), smooth('steel', 0.46), key='Stake')
    g = m.group('Sign', (6.6, 3.6, 10.4), ('x', -14))
    m.box('Plate', (-4.6, 0, -0.5), (4.6, 9, 0.6), {'front': sign, 'back': sign, 'all': smooth('green', 0.36)}, parent=g, dense=2)
    return dict(models=m, boxes=[((-12, 0, -12), (12, 28, 12))])


def diode_sign(c):
    """The sign of a diode: a triangle whose tip touches a bar, pointing east (right)."""
    c.fill('bakelite', 0.4)
    c.worn = None
    mid = c.h / 2
    yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
    k = (xx > 1.5) & (xx < 7.6) & (np.abs(yy - mid) < (7.8 - xx) * 0.72 + 0.3) | (np.abs(yy - mid) < 1) | (xx > 7.6) & (xx < 9.2) & (np.abs(yy - mid) < 4.6)
    c.r[k], c.v[k] = RAMP_IDS['white'], 0.8


def resistor():
    """The component itself, large: a porcelain body with the colour rings of its value, over a desk with its plate and a wattmeter."""
    bid = 'HyTech_Resistor'
    sh, models = sheet('Resistor'), {}
    code = {'black': ('bakelite', 0.3), 'brown': ('wood', 0.42), 'red': ('valve', 0.52), 'gold': ('gold', 0.56)}
    for look, label, rings in (('R10', '10 Ω', 'brown black black'), ('R100', '100 Ω', 'brown black brown'), ('R1000', '1000 Ω', 'brown black red'), ('R1', '1 Ω', 'brown black gold')):
        m = models[look] = Model('Resistor_' + look, sh)
        sole(m, (-12, -9), (12, 9.6))
        for s in (-1, 1):
            m.box('Bracket', (8.6 * s - 1.4, 2.8, -4), (8.6 * s + 1.4, 12, 4), smooth('char', 0.44), key='Bracket')
            drum(m, 'Bulge', 'x', (0, 18, 0), 8.8, min(5 * s, 10 * s), max(5 * s, 10 * s), ramp='ceramic', v=0.6, cap=disc('ceramic', 0.6), key='Bulge')
            drum(m, 'Cap', 'x', (0, 18, 0), 5, min(9.6 * s, 12 * s), max(9.6 * s, 12 * s), ramp='steel', v=0.5, cap=disc('steel', 0.52, (0.5,)), key='Cap')
        drum(m, 'Waist', 'x', (0, 18, 0), 7.4, -5.4, 5.4, ramp='ceramic', v=0.62, cap=smooth('ceramic', 0.6))
        for (r, a, b), name in zip(((9.2, -9, -6.2), (7.8, -4, -1.4), (7.8, 0.4, 3)), rings.split()):
            drum(m, 'Ring', 'x', (0, 18, 0), r, a, b, ramp=code[name][0], v=code[name][1], cap=smooth(*code[name]), key=f'Ring{name}{r}')
        g = m.group('Desk', (0, 2.8, 4.6), ('x', -24))
        m.box('Board', (-11, 0, 0), (11, 9, 3), enamel('beige', 0.62), parent=g)
        p = Panel(m, bid, 'S', (0, 0, 0), 'Desk')
        p.g = g                                                         # on the slant: the plate only
        p.text(-3.7, 4.6, label, z=3, w=14)
        q = Panel(m, bid, 'S', (7.6, 7.2, 5.4), 'Meter')
        q.dial(0, 0, 3.6, 'power', 100, 'W', z=0.6, zone=(0.8, 1), marks=[0, 25, 50, 75, 100])
    for s in 'WE':
        port(bid, s, 'wire', inner=11)
    arm(bid, 'N', 'cable', 3, 9.6)
    return dict(models=models, icon='R10', boxes=[((-12, 0, -9.2), (12, 27, 10))])


# ==================================================================== loads
def siren():
    """A motor siren: a finned motor drives the slotted rotor behind a red horn; the lamp on top turns while it howls."""
    bid = 'HyTech_Siren'
    sh, models = sheet('Siren'), {}

    def throat(c):
        c.fill('char', 0.12)
        c.worn = None
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        d = np.hypot(xx - c.w / 2, yy - c.h / 2) / (max(c.w, c.h) / 2)
        c.v[(d * 9 % 3 < 1.1) & (d > 0.3)] = 0.3
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Siren_' + look, sh)
        sole(m, (-9, -10), (9, 9))
        m.box('Pedestal', (-5, 2.8, -6), (5, 9, 4), {'top': None, 'all': smooth('char', 0.42)})
        drum(m, 'Motor', 'z', (0, 14.6, 0), 7, -9.6, -1.4, paint=fins('char', 0.44, 2, True, 0.16), cap=disc('char', 0.42, (0.5, 0.8)))
        drum(m, 'Bearing', 'z', (0, 14.6, 0), 2.6, -11, -9.4, ramp='steel', v=0.48, cap=disc('steel', 0.5))
        g = m.group('Horn', (0, 14.6, -1))
        drum(m, 'Rotor', 'z', (0, 0, 0), 8, -0.6, 4, paint=over(shell('valve', 0.5), lambda c: c.slots((1, 1, 3, c.h - 2), 1, True, 0.1)), cap=smooth('valve', 0.46), parent=g)
        for i, (r, a, b) in enumerate(((6.4, 3.8, 6.6), (8, 6.4, 9), (9.8, 8.8, 11.6))):
            drum(m, f'Flare{i}', 'z', (0, 0, 0), r, a, b, ramp='valve', v=0.5 + 0.02 * i, cap=smooth('valve', 0.5), n=12 if i == 2 else 8, parent=g)
        drum(m, 'Lip', 'z', (0, 0, 0), 10.4, 11.4, 12.6, ramp='valve', v=0.56, cap=smooth('valve', 0.56), n=12, parent=g)
        drum(m, 'Throat', 'z', (0, 0, 0), 9, 11.8, 12.9, paint=smooth('char', 0.12), cap=throat, n=12, parent=g)
        drum(m, 'Nose', 'z', (0, 0, 0), 2.4, 12, 14, ramp='steel', v=0.52, cap=disc('steel', 0.58), parent=g)
        # the lamp: a socket on the rotor's housing, a cage of two hoops
        m.box('Neck', (-3, 20.8, -8.4), (3, 23.4, -2.4), smooth('char', 0.4))
        drum(m, 'Seat', 'y', (0, 0, -5.4), 5, 22.8, 24.4, ramp='char', v=0.42, cap=disc('char', 0.42))
        if on:
            b = m.group('Beacon', (0, 27, -5.4))
            glow = lambda v: lambda c: c.fill('alarm', v).light()
            drum(m, 'Lens', 'y', (0, 0, 0), 3.8, -2.8, 3, paint=glow(0.48), cap=glow(0.55), parent=b, shade='fullbright', key='LensOn')
            for k in b.children[:2]:
                v = glow(0.8 if k is b.children[0] else 0.62)
                k.paint, k.key = {**k.paint, 'front': v, 'back': v}, k.key + 'b'
        else:
            drum(m, 'Lens', 'y', (0, 0, -5.4), 3.8, 24.2, 30, ramp='valve', v=0.4, cap=disc('valve', 0.44), key='LensOff')
        for a in (45, 135):
            h = m.group('Cage', (0, 0, -5.4), ('y', a))
            for q in (-1, 1):
                m.box('CageBar', (4.4 * q - 0.45, 24, -0.45), (4.4 * q + 0.45, 31, 0.45), smooth('steel', 0.46), parent=h, key='CageBar')
            m.box('CageTop', (-4.8, 30.6, -0.45), (4.8, 31.4 + 0.1 * (a > 90), 0.45), smooth('steel', 0.48), parent=h, key='CageTop')
    for s in 'WE':
        port(bid, s, 'wire', inner=7)
    port(bid, 'N', 'cable', inner=10)
    a = spin('Beacon', 'y', 1, 60)
    keys = [{'time': t, 'delta': {'x': 0, 'y': 0, 'z': 0.3 * (i % 2)}, 'interpolationType': 'smooth'} for i, t in enumerate(range(0, 61, 3))]
    a['nodeAnimations']['Horn'] = {**a['nodeAnimations']['Beacon'], 'orientation': [], 'position': keys}
    anim = Animation(f'{DIR}Siren/Siren_On.blockyanim', a)
    return dict(models=models, looks={'On': {'anim': anim, 'sound': IDS['SFX_SIREN'], 'light': '#d32'}}, boxes=[((-10.4, 0, -11), (10.4, 31, 12.6))])


def bolt(m, name, yaw, pts, thick=1.4):
    """Lightning: a chain of bright bars through (r, y) points in the half plane turned by yaw. Returns the node names."""
    g = m.group(name, (0, 0, 0), ('y', yaw))
    names = []
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        L = max(1.0, round(math.hypot(x1 - x0, y1 - y0) + thick * 0.6))
        a = math.degrees(math.atan2(-(x1 - x0), y1 - y0))
        cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
        names.append(m.box(name + 'Bar', (cx - thick / 2, cy - L / 2, -thick / 2), (cx + thick / 2, cy + L / 2, thick / 2), light('spark', 0.85),
                           parent=g, rot=('z', a), shade='fullbright', key=f'Bolt{int(L)}').name)
    return names


def tesla():
    """The coil of a high-voltage laboratory: a beige supply cabinet, the primary as four copper turns between combs, a tall
    secondary between porcelain rings, on top a spun ring of steel."""
    bid = 'HyTech_Tesla_Coil'
    sh = sheet('Tesla_Coil')
    models, flashes = {}, []
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Tesla_Coil_' + look, sh)
        m.box('Sole', (-13, 0, -13), (13, 3, 13), smooth('char', 0.36))
        m.box('Cabinet', (-11.6, 2.8, -11.6), (11.6, 25, 11.6), enamel('beige', 0.58))
        m.box('Top', (-12.8, 24.8, -12.8), (12.8, 27.4, 12.8), smooth('char', 0.42))
        p = Panel(m, bid, 'S', (0, 14, 11.6))
        p.box('Board', (-10.4, 0.6, -0.4), (10.4, 10.2, 1), smooth('bakelite', 0.34))
        p.dial(-5.6, 5.4, 4.2, 'volts', 300, 'V', z=1, marks=[0, 100, 200, 300], numbers=False)
        p.dial(3.8, 5.4, 4.2, 'power', 2500, 'kW', z=1, zone=(0.8, 1), marks=[0, 0.5, 1, 1.5, 2, 2.5], shown=0.001, numbers=False)
        p.lamp(8.8, 7.4, 'amber', 'power', 250, r=0.9, z=1)
        p.knob(8.8, 3.4, 1.3, z=1)
        warning(m, (0, 8.6, 11.6), 10)
        for s in 'WE':
            q = Panel(m, bid, s, (-11.6 if s == 'W' else 11.6, 8, 0), 'Vent')
            q.grille(-7, -3, 7, 2.4)
            blank(m, s, 11.6)
            port(bid, s, 'wire', inner=11)
        blank(m, 'N', 11.6, 5)
        port(bid, 'N', 'cable', inner=11)
        # the primary: open turns in four combs of bakelite
        for i in range(4):
            y = 29.2 + 2.9 * i
            drum(m, 'Turn', 'y', (0, 0, 0), 11.2, y, y + 1.5, ramp='copper', v=0.44, cap=disc('copper', 0.42), n=12, key='Turn')
        for i in range(4):
            g = m.group('Comb', (0, 0, 0), ('y', 45 + 90 * i))
            m.box('CombBar', (-1.1, 27.2, 9.6), (1.1, 41.2, 12.6), smooth('bakelite', 0.42), parent=g, key='CombBar')
        drum(m, 'Drum', 'y', (0, 0, 0), 8.6, 27, 40, ramp='bakelite', v=0.36, cap=disc('bakelite', 0.4))
        # the secondary
        drum(m, 'Foot', 'y', (0, 0, 0), 7, 39.8, 43, ramp='ceramic', v=0.62, cap=disc('ceramic', 0.64))
        drum(m, 'Column', 'y', (0, 0, 0), 5, 42.8, 73, paint=fins('copper', 0.4, 2, False, 0.06), cap=disc('ceramic', 0.6))
        drum(m, 'Middle', 'y', (0, 0, 0), 5.4, 57, 58.6, ramp='ceramic', v=0.6, cap=disc('ceramic', 0.6))
        for r, y0, y1 in ((6.6, 72, 74), (5.4, 73.8, 76), (6.6, 75.8, 77.6)):
            drum(m, 'Neck', 'y', (0, 0, 0), r, y0, y1, ramp='ceramic', v=0.64, cap=disc('ceramic', 0.64), key=f'Neck{r}')
        for i, (r, y0, y1) in enumerate(((11, 77.4, 90), (13.5, 79, 88.4), (15, 81.4, 86))):  # the ring, rounded in steps
            drum(m, f'Torus{i}', 'y', (0, 0, 0), r, y0, y1, ramp='steel', v=0.58, cap=disc('steel', 0.6), n=12)
        drum(m, 'Dimple', 'y', (0, 0, 0), 5, 89.8, 90.6, ramp='steel', v=0.46, cap=disc('steel', 0.42))
        drum(m, 'Tip', 'y', (0, 0, 0), 1.6, 90.4, 94, ramp='brass', v=0.52, cap=disc('brass', 0.6))
        if on:
            for i, (yaw, pts) in enumerate((
                    (40, [(13.5, 80), (10.5, 71), (13.5, 64), (9.5, 56), (13, 48), (11, 41), (13, 30)]),
                    (165, [(13, 80), (15, 70), (10, 63), (13.5, 54), (10, 47), (14, 39), (12.6, 29)]),
                    (280, [(13.5, 80), (10, 71), (12.5, 62), (9, 55), (14, 45), (12, 39), (13, 29)]),
                    (100, [(13.5, 80), (10, 69), (12, 64), (6, 60)]), (335, [(13.5, 80), (15, 72), (10.5, 66), (5.5, 55)]),
                    (225, [(1, 93), (6, 95), (9, 91.5), (13, 88)]), (15, [(1, 93), (7, 95), (10, 91.5), (13, 88)]))):
                flashes.append(bolt(m, f'Arc{i + 1}', yaw, pts, 1.6 if i < 3 else 1.3))
    # every arc strikes at its own moments; two or three are always there
    frames, nodes = 48, {}
    on_at = [((0, 9), (26, 33)), ((10, 19), (36, 44)), ((20, 30), (4, 8)), ((6, 12), (31, 37)), ((15, 21), (42, 48)), ((0, 5), (22, 28)), ((12, 17), (38, 43))]
    for names, spans in zip(flashes, on_at):
        keys = [{'time': t, 'delta': any(a <= t < b for a, b in spans)} for t in sorted({0, frames} | {t for s in spans for t in s})]
        keys[-1]['delta'] = keys[0]['delta']
        for n in names:
            nodes[n] = {'shapeVisible': keys}
    anim = Animation(f'{DIR}Tesla_Coil/Tesla_Coil_On.blockyanim', animation(nodes, frames))
    return dict(models=models, size=(1, 3, 1), heavy=True, looks={'On': {'anim': anim, 'sound': IDS['SFX_TESLA'], 'light': '#79e'}},
                boxes=[((-13, 0, -13), (13, 92, 13))])


# ==================================================================== lamps
STAGES = ['Off'] + ['Glow%d' % i for i in range(1, 6)] + ['Burnt']
STAGE_OF = {n: 1 if n <= 2 else 2 if n <= 5 else 3 if n <= 8 else 4 if n <= 12 else 5 for n in range(1, 16)}


# coloured light stays coloured: the upper end of these ramps is white
TOP = {'alarm': 0.68, 'lime': 0.7, 'spark': 0.6, 'fire': 0.7, 'violet': 0.66}


def glass(stage, tint='white', ramp='glow', fall=0.16, dv=0.0):
    """Frosted lamp glass at a stage: 0 off, 1..5 brighter and brighter, 6 burnt. Brightest in the middle of its height.
    dv: a part that shines a little less, to show the shape."""
    def f(c):
        if stage == 0:
            c.fill(tint, 0.62 if tint == 'white' else 0.42).brush(0.02).gradient(0.04, -0.04)
        elif stage == 6:
            c.fill('char', 0.24).brush(0.04).gradient(-0.08, 0.1)
        else:
            c.fill(ramp, (0.16, 0.36, 0.55, 0.74, 0.92)[stage - 1] * TOP.get(ramp, 1) + dv)
            if c.face not in ('top', 'bottom') and c.h > 4:
                for y in range(c.h):
                    c.add(-fall * (2 * abs(y + 0.5 - c.h / 2) / c.h) ** 2, (0, y, c.w, 1))
            c.light()
    return f


def shade(stage):
    return 'fullbright' if 1 <= stage <= 5 else 'flat'


def lamp_looks(models, hue):
    """The 17 looks: models by stage name, and light levels: look L<n> shines at level n in the lamp's hue (r, g, b of 15)."""
    ms, looks = {'Off': models['Off']}, {'Off': {}}
    for n in range(1, 16):
        ms[f'L{n}'] = models[f'Glow{STAGE_OF[n]}']
        looks[f'L{n}'] = {'light': '#' + ''.join('%x' % round(n * h / 15) for h in hue)}
        if n >= 13:
            looks[f'L{n}']['sound'] = IDS['SFX_BUZZ']
    ms['Burnt'] = models['Burnt']
    return dict(models=ms, looks=looks, icon='L10')


def round_glass(stage, r):
    """The lens of a projector: brightness by the distance from its middle, with the rings of a stepped lens."""
    base = glass(stage, fall=0)

    def f(c):
        base(c)
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        d = np.hypot(xx - c.w / 2, yy - c.h / 2) / (max(c.w, c.h) / 2) * r
        lit = 1 <= stage <= 5
        c.v += (0.05 if lit else 0.06) - (0.17 if lit else 0.12) * (d / r) ** 2
        c.v[(d > 2.8) & (d % 2.6 < 1)] -= 0.05
    return f


def bulb(name, tint='white', ramp='glow'):
    """A lamp in its porcelain holder: round iron foot, brass thread, a pear of frosted glass."""
    sh, models = sheet(name, 'Bulb'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model(f'{name}_{stage}', sh)
        foot_plate(m, 11, 4.6)
        g, rim = glass(s, tint, ramp), glass(s, tint, ramp, dv=-0.09)
        drum(m, 'Holder', 'y', (0, 0, 0), 6.6, 4.4, 8, ramp='ceramic', v=0.6, cap=disc('ceramic', 0.62))
        drum(m, 'Collar', 'y', (0, 0, 0), 5.4, 7.8, 10.4, ramp='ceramic', v=0.66, cap=disc('ceramic', 0.66))
        drum(m, 'Thread', 'y', (0, 0, 0), 4.2, 10, 13, paint=fins('brass', 0.5, 2, False, 0.12), cap=smooth('brass', 0.5))
        for part, r, a, b in (('Neck', 4.9, 12.6, 15), ('Low', 6.9, 15, 17.6), ('Glass', 8.4, 17.6, 25.4), ('High', 6.9, 25.4, 28.6), ('Top', 4.2, 28.6, 30.4)):
            drum(m, part, 'y', (0, 0, 0), r, a, b, paint=g if part == 'Glass' else rim, cap=rim if part in ('Glass', 'Low') else g, shade=shade(s), key=part + stage)
    lamp_ports('HyTech_' + name, 4.6)
    return models


BULB_BOXES = [((-11, 0, -11), (11, 30, 11))]


def lamp_mains():
    """The lamp of a turbine hall: thick glass in a wire cage under a wide enamelled hat, with a ring to hang it up."""
    bid = 'HyTech_Lamp_Mains'
    sh, models = sheet('Lamp_Mains'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Lamp_Mains_' + stage, sh)
        foot_plate(m, 10.5, 4.6)
        drum(m, 'Seat', 'y', (0, 0, 0), 8.4, 4.4, 7.4, ramp='char', v=0.38, cap=disc('char', 0.4))
        g = glass(s)
        drum(m, 'Glass', 'y', (0, 0, 0), 6.6, 7.2, 21, paint=g, cap=g, shade=shade(s), key='Glass' + stage)
        for i in range(8):                                              # the cage: eight wires and two hoops
            a = math.radians(22.5 + 45 * i)
            x, z = 7.7 * math.sin(a), 7.7 * math.cos(a)
            m.box('Wire', (x - 0.5, 7, z - 0.5), (x + 0.5, 21.6, z + 0.5), {'top': None, 'bottom': None, 'all': smooth('steel', 0.46)}, key='Wire')
            h = m.group('Hoop', (0, 0, 0), ('y', 45 * i))
            for y in (11, 16.4):
                m.box('HoopBar', (-3.3, y, 7), (3.3, y + 1, 8), {'ends': None, 'all': smooth('steel', 0.46)}, parent=h, key='HoopBar')
        drum(m, 'Skirt', 'y', (0, 0, 0), 13.4, 20.8, 22.8, ramp='beige', v=0.6, cap=disc('beige', 0.68), n=12)
        drum(m, 'Hat', 'y', (0, 0, 0), 10.4, 22.6, 25, ramp='beige', v=0.58, cap=disc('beige', 0.62), n=12)
        drum(m, 'Dome', 'y', (0, 0, 0), 6.6, 24.8, 27.6, ramp='char', v=0.4, cap=disc('char', 0.42))
        m.box('RingLow', (-3, 27.4, -0.8), (3, 29, 0.8), smooth('steel', 0.52))
        for q in (-1, 1):
            m.box('RingSide', (2.2 * q - 0.8, 28.6, -0.7), (2.2 * q + 0.8, 31, 0.7), smooth('steel', 0.52), key='RingSide')
        m.box('RingTop', (-2.2, 30.2, -0.6), (2.2, 31.7, 0.6), smooth('steel', 0.54))
    lamp_ports(bid, 4.6)
    return dict(lamp_looks(models, (15, 15, 13)), boxes=[((-13, 0, -13), (13, 31, 13))])


def street_lamp():
    """Cast foot with a little door, a mast in two thicknesses, on top a cone of opal glass under a wide hat."""
    bid = 'HyTech_Street_Lamp'
    sh, models = sheet('Street_Lamp'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Street_Lamp_' + stage, sh)
        foot_plate(m, 11.5, 5)
        drum(m, 'Socle', 'y', (0, 0, 0), 9, 4.8, 8.4, ramp='char', v=0.52, cap=disc('char', 0.52))
        drum(m, 'Case', 'y', (0, 0, 0), 7, 8.2, 25, ramp='char', v=0.49, cap=disc('char', 0.52))
        drum(m, 'Crown', 'y', (0, 0, 0), 8, 24.4, 27, ramp='char', v=0.54, cap=disc('char', 0.54))
        p = Panel(m, bid, 'S', (0, 16, 7), 'Door')
        p.box('Leaf', (-2.7, -6.4, -0.3), (2.7, 6.4, 0.6), smooth('char', 0.6))
        p.round('Lock', 1.2, 0, 0.9, 0.3, 1.3, 'brass', 0.5)
        for y in (-4.6, 4.6):
            p.box('Hinge', (-3.1, y - 0.8, 0), (-1.9, y + 0.8, 1.2), smooth('steel', 0.46), key='Hinge')
        drum(m, 'Mast', 'y', (0, 0, 0), 4, 26.8, 44, ramp='char', v=0.49, cap=disc('char', 0.52), key='MastA')
        drum(m, 'Mast', 'y', (0, 0, 0), 3, 43, 64, ramp='char', v=0.49, cap=disc('char', 0.52), key='MastB')
        for r, y in ((4.9, 42.4), (4.1, 61)):
            drum(m, 'Joint', 'y', (0, 0, 0), r, y, y + 2, ramp='char', v=0.56, cap=disc('char', 0.48), key=f'Joint{y}')
        drum(m, 'Number', 'y', (0, 0, 0), 4.3, 34, 38, ramp='beige', v=0.62, cap=smooth('beige', 0.6))
        drum(m, 'Cup', 'y', (0, 0, 0), 6.2, 63.4, 67.2, ramp='char', v=0.52, cap=disc('char', 0.52))
        g, rim = glass(s), glass(s, dv=-0.06)
        for i, (r, a, b) in enumerate(((7.4, 67, 73), (9.2, 73, 79), (11, 79, 85.4))):
            drum(m, f'Glass{i}', 'y', (0, 0, 0), r, a, b, paint=g if i else rim, cap=rim, shade=shade(s), key=f'Glass{i}{stage}')
        for i in range(4):                                              # stays that carry the hat
            h = m.group('Stay', (0, 0, 0), ('y', 45 + 90 * i))
            m.box('StayBar', (-0.8, 65, 11.8), (0.8, 86, 13.4), smooth('char', 0.52), parent=h, key='StayBar')
            m.box('StayFoot', (-0.8, 65, 4), (0.8, 66.6, 12), smooth('char', 0.52), parent=h, key='StayFoot')
        drum(m, 'Brim', 'y', (0, 0, 0), 15.6, 85, 87.2, ramp='beige', v=0.6, cap=disc('beige', 0.66), n=12)
        drum(m, 'Hat', 'y', (0, 0, 0), 11, 87, 89.4, ramp='char', v=0.49, cap=disc('char', 0.52), n=12)
        drum(m, 'HatTop', 'y', (0, 0, 0), 6, 89.2, 91.6, ramp='char', v=0.52, cap=disc('char', 0.54))
        drum(m, 'Knob', 'y', (0, 0, 0), 1.9, 91.4, 94.4, ramp='brass', v=0.5, cap=disc('brass', 0.55))
    lamp_ports(bid, 5, 7, '')
    return dict(lamp_looks(models, (15, 15, 13)), size=(1, 3, 1), heavy=True, boxes=[((-11, 0, -11), (11, 94, 11))])


def floodlight():
    """A searchlight: a drum with a ribbed lens, cooling slots on its back, in a fork that lets it nod."""
    bid = 'HyTech_Floodlight'
    sh, models = sheet('Floodlight'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Floodlight_' + stage, sh)
        foot_plate(m, 11.5, 4.4)
        drum(m, 'Swivel', 'y', (0, 0, 0), 5, 4.2, 6, ramp='steel', v=0.46, cap=disc('steel', 0.48))
        m.box('Fork', (-14, 5.4, -3), (14, 7.6, 3), smooth('char', 0.44))
        for side, x in (('W', -14), ('E', 11.8)):
            m.box('Arm', (x, 7.4, -2.9), (x + 2.2, 21.4, 2.9), smooth('char', 0.44), key='Arm' + side)
        g = m.group('Head', (0, 18.4, 0), ('x', -14))
        drum(m, 'Case', 'z', (0, 0, 0), 9.6, -7, 5.6, ramp='beige', v=0.58, n=12, parent=g)
        for z in (-5, -1.4):
            drum(m, 'Rib', 'z', (0, 0, 0), 10.1, z, z + 1.4, ramp='char', v=0.4, cap=smooth('char', 0.38), n=12, parent=g, key='Rib')
        drum(m, 'Back', 'z', (0, 0, 0), 7, -10, -6.8, paint=fins('char', 0.4, 2, True, 0.16), cap=disc('char', 0.4, (0.6,)), parent=g)
        drum(m, 'Rim', 'z', (0, 0, 0), 10.8, 5.4, 8.4, ramp='char', v=0.42, cap=smooth('char', 0.4), n=12, parent=g)
        drum(m, 'Lens', 'z', (0, 0, 0), 9.2, 7.6, 9.1, paint=glass(s), cap=round_glass(s, 9.2), n=12, parent=g, shade=shade(s), key='Lens' + stage)
        for i in range(3):                                              # clamps of the lens
            a = math.radians(120 * i)
            x, y = 10 * math.sin(a), 10 * math.cos(a)
            m.box('Clamp', (x - 1.1, y - 1.1, 6), (x + 1.1, y + 1.1, 9.9), smooth('steel', 0.52), parent=g, key='Clamp')
        m.box('Hood', (-3, 9, -4), (3, 11.6, 3), {'bottom': None, 'top': fins('char', 0.42, 2, False, 0.2), 'all': smooth('char', 0.4)}, parent=g)
        for q in (-1, 1):
            drum(m, 'Pivot', 'x', (0, 18.4, 0), 2, min(9 * q, 14.8 * q), max(9 * q, 14.8 * q), ramp='steel', v=0.5, key='Pivot')
    lamp_ports(bid, 4.4, 13, 'N')
    return dict(lamp_looks(models, (15, 15, 14)), boxes=[((-14.8, 0, -11.5), (14.8, 30, 11.5))])


# ==================================================================== specs
def define():
    device('HyTech_Voltage_Source', 'VoltageSource', 'DC Voltage Source',
           'Holds a steady direct voltage: minus west, plus east, or both by cable at the back. Use it to choose 24, 120, 230 or 12 volts.',
           recipe=[(COPPER, 3), (IRON, 3)], **source('HyTech_Voltage_Source', False, VOLTS))
    device('HyTech_Ac_Voltage_Source', 'AcVoltageSource', 'AC Voltage Source',
           'Holds a steady alternating voltage (50 Hz) between its two terminals, or on a cable at the back. Use it to choose 24, 120, 230 or 12 volts.',
           recipe=[(COPPER, 2), (IRON, 3), (COIL, 1)], **source('HyTech_Ac_Voltage_Source', True, VOLTS))
    device('HyTech_Current_Source', 'CurrentSource', 'DC Current Source',
           'Pushes a steady direct current out of its plus side (east), up to 250 volts. Use it to choose 1, 5, 10 or 0.1 amps.',
           recipe=[(COIL, 1), (IRON, 2)], **source('HyTech_Current_Source', False, AMPS))
    device('HyTech_Ac_Current_Source', 'AcCurrentSource', 'AC Current Source',
           'Pushes a steady alternating current (50 Hz) through its circuit, up to 250 volts. Use it to choose 1, 5, 10 or 0.1 amps.',
           recipe=[(COIL, 2), (IRON, 2)], **source('HyTech_Ac_Current_Source', True, AMPS))

    device('HyTech_Transformer', 'Transformer', 'Transformer',
           'Changes alternating voltage: the west cable has 10, 5 or 2 times the voltage of the east cable. Use it to choose. Direct current does not pass.',
           recipe=[(IRON, 4), (COIL, 2)], **transformer(1))
    device('HyTech_Transformer_3P', 'Transformer', 'Three-Phase Transformer',
           'Changes the voltage of all three phases: the west cable has 10, 5 or 2 times the voltage of the east cable. Use it to choose.',
           recipe=[(IRON, 6), (COIL, 3)], params={'phases': 3}, **transformer(3))
    device('HyTech_Inverter', 'Inverter', 'Inverter',
           'Turns direct current from the west cable into alternating current on the east cable, at 10 times the voltage.',
           recipe=[(IRON, 2), (COIL, 1), (CIRCUIT, 1)], **inverter())
    device('HyTech_Rectifier', 'Rectifier', 'Rectifier',
           'Turns alternating current from the west cable into direct current on the east cable.',
           recipe=[(COPPER, 2), (IRON, 2), (SAP, 1)], **rectifier(1))
    device('HyTech_Rectifier_3P', 'Rectifier', 'Three-Phase Rectifier',
           'Turns three-phase current from the west cable into direct current on the east cable.',
           recipe=[(COPPER, 3), (IRON, 3), (SAP, 1)], params={'phases': 3}, **rectifier(3))
    device('HyTech_Cable_Splitter', 'Splitter', 'Cable Splitter',
           'Splits the cable on its west side into two bare wires: the red conductor (plus, L1) leaves at the red side, the blue one (minus, N) at the blue side.',
           recipe=[(COPPER, 1), (SAP, 1)], out=2, **splitter())
    device('HyTech_Distributor', 'Distributor', 'Distribution Box',
           'Splits a three-phase cable (west and east) into one cable per phase, each with neutral: L1 at the red side, L2 on top (yellow), L3 at the green side.',
           recipe=[(COPPER, 2), (IRON, 2), (SAP, 1)], **distributor())
    device('HyTech_Oscilloscope', 'Oscilloscope', 'Oscilloscope',
           'Put it in a cable and use it to see the voltage and current of every conductor over time.',
           recipe=[(IRON, 2), (COPPER, 1), (CIRCUIT, 1)], **oscilloscope())

    device('HyTech_Breaker', 'Breaker', 'Circuit Breaker',
           'Opens the circuit when more than 16 amps flow. Its meter shows the current, the red part begins where it opens. Use it to close it again, or to open it by hand.',
           recipe=[(COPPER, 1), (IRON, 2)], **breaker())
    device('HyTech_Rcd', 'Rcd', 'Residual Current Device',
           'Opens its cable when current leaks away, for example through somebody touching a wire; its meter shows how much. Use it to close or open it.',
           recipe=[(COPPER, 2), (IRON, 1), (COIL, 1)], **rcd())
    device('HyTech_Switch', 'Switch', 'Switch', 'Use it to switch the current on or off. Handle upright on the green mark: on.',
           recipe=[(COPPER, 1), (IRON, 1)], **switch())
    for id, kind_name, params, build, text in (
            (IDS['WALL_SWITCH'], 'Wall Switch', None, wall_switch, 'Put it on the side of a block with a wire or cable inside: it switches that wire. Use it to switch on or off.'),
            (IDS['WALL_BUTTON'], 'Push Button', {'button': 1.0}, wall_button, 'Put it on the side of a block with a wire or cable inside: it closes that wire for a moment when you press it.')):
        device(id, 'WallSwitch', kind_name, text, recipe=[(COPPER, 1), (IRON, 1), (SAP, 1)], params=params, block=ON_WALL,
               boxes=[((-5.5, 8.5, -16), (5.5, 23.5, -12.8))], **build())
    device('HyTech_Fuse', 'Fuse', 'Fuse', 'Melts when more than 10 amps flow and protects the rest of the circuit. One sees the wire in its glass; when it has blown, the glass is black and a red marker stands out. Use it with a wire in your hand to mend it.',
           recipe=[(COPPER, 1), (IRON, 1), (SAP, 1)], out=2, **fuse())
    device('HyTech_Relay', 'Relay', 'Relay',
           'A switch worked by current: a small current through its coil (north to south) closes the contact between west and east.',
           recipe=[(COIL, 1), (IRON, 1)], **relay())
    device('HyTech_Float_Switch', 'FloatSwitch', 'Float Switch',
           'Put it on top of a tank or an open pipe end: the wire contact closes when the water below rises to it.',
           recipe=[(COPPER, 2), (IRON, 1)], **float_switch())
    device('HyTech_Diode', 'Diode', 'Diode', 'Lets current pass from west to east only, the way its arrow points.',
           recipe=[(COPPER, 1), (IRON, 1), (CHARCOAL, 1)], **diode())
    device('HyTech_Ground', 'Ground', 'Grounding Rod', 'Connects every wire that touches it to the earth.',
           recipe=[(COPPER, 2)], **ground())
    device('HyTech_Resistor', 'Resistor', 'Resistor',
           'Limits the current. Use it to choose 10, 100, 1000 or 1 ohms. Explodes above 100 watts.',
           recipe=[(COPPER, 1), (IRON, 1), (CHARCOAL, 1)], **resistor())

    device('HyTech_Siren', 'Siren', 'Siren', 'Howls and flashes as long as it gets enough power (about 12 volts).',
           recipe=[(COPPER, 2), (IRON, 1), (MAGNET, 1)], **siren())
    device('HyTech_Tesla_Coil', 'TeslaCoil', 'Tesla Coil',
           'Throws lightning at every creature near it while it gets enough power (230 volts). Keep your distance.',
           recipe=[(COIL, 4), (IRON, 5), (CIRCUIT, 1)], **tesla())

    lamps = 'Shines the brighter, the more power it gets: full light at 12 volts. Too much power burns it out. Takes wires at its sides, a cable at the back or from below.'
    device('HyTech_Bulb', 'Bulb', 'Light Bulb', lamps, recipe=[(COPPER, 1), (SAP, 1), (CHARCOAL, 1)], out=2, boxes=BULB_BOXES,
           **lamp_looks(bulb('Bulb'), (15, 15, 13)))
    for name, tint, ramp, hue, dye in (('Red', 'red', 'alarm', (15, 3, 2), COPPER), ('Green', 'green', 'lime', (4, 15, 3), SAP), ('Blue', 'blue', 'spark', (4, 7, 15), SILVER),
                                       ('Amber', 'orange', 'fire', (15, 9, 2), GOLD), ('Purple', 'purple', 'violet', (11, 4, 15), BRONZE)):
        device('HyTech_Bulb_' + name, 'Bulb', name + ' Light Bulb', lamps, recipe=[('HyTech_Bulb', 4), (dye, 1)], out=4, boxes=BULB_BOXES,
               **lamp_looks(bulb('Bulb_' + name, tint, ramp), hue))
    device('HyTech_Lamp_Mains', 'Bulb', 'Mains Lantern', 'A lantern for 230 volts. Shines the brighter, the more power it gets.',
           recipe=[(COPPER, 1), (IRON, 2), (SAP, 1)], out=2, params={'ohms': 880, 'ratedPower': 60, 'maxPower': 150}, **lamp_mains())
    device('HyTech_Street_Lamp', 'Bulb', 'Street Lamp', 'A tall lamp for 230 volts, wired at its foot. Shines the brighter, the more power it gets.',
           recipe=[(IRON, 5), (COPPER, 2)], params={'ohms': 440, 'ratedPower': 120, 'maxPower': 300}, **street_lamp())
    device('HyTech_Floodlight', 'Bulb', 'Floodlight', 'A strong lamp for 24 volts. Shines the brighter, the more power it gets.',
           recipe=[(IRON, 2), (COPPER, 2), (SAP, 1)], params={'ohms': 10, 'ratedPower': 58, 'maxPower': 150}, **floodlight())
