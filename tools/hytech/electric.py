"""Electric devices: laboratory sources, converters, protection and switches, loads and lamps. See STYLE.md.

Ports, as in emit.PORTS: direct sources have a wire terminal west (minus, blue) and east (plus, red), loads and
alternating sources west (L1, red) and east (N, blue), all of them a cable socket on the back; converters have cable sockets at both ends; a device in the line has `line_port` at both
ends, a cable socket with a wire stud in its middle. Frame: see kit.py (west = -x, east = +x, front = +z)."""
import math

import numpy as np

from .emit import CHARCOAL, CIRCUIT, COIL, COPPER, IDS, IRON, MAGNET, SAP, SILVER, GOLD, BRONZE, Animation, device
from .kit import Model, Sheet, animation, spin
from .paint import RAMP_IDS, enamel, fins, light, over, plate, screen, shell, smooth
from .parts import FACE, OPP, WIRE, Panel, cable_socket, cylinder, flange, hull, out, terminal, warning

DIR = 'Blocks/HyTech/'
DC, AC1, AC3 = ('plus', 'minus'), ('L1', 'N'), ('L1', 'L2', 'L3', 'N')
FEET = plate('char', 0.42, False)
WINDING = 'brick'  # copper under varnish: calmer than bare copper


def sheet(name, folder=None):
    return Sheet(name, f'{DIR}{folder or name}/{name}_Texture.png')


# ==================================================================== painters
DENSE = 2        # texture pixels per unit on displays
FONT = {'0': '###|#.#|#.#|#.#|###', '1': '.#.|##.|.#.|.#.|###', '2': '###|..#|###|#..|###', '3': '###|..#|.##|..#|###',
        '4': '#.#|#.#|###|..#|..#', '5': '###|#..|###|..#|###', '.': '.|.|.|.|#', 'V': '#.#|#.#|#.#|#.#|.#.',
        'A': '.#.|#.#|###|#.#|#.#', ':': '.|#|.|#|.', 'T': '###|.#.|.#.|.#.|.#.', 'k': '#..|#.#|##.|#.#|#.#',
        'Ω': '.###.|#...#|#...#|.#.#.|##.##', ' ': '.|.|.|.|.'}


def text(s, y=None, ramp='lime', v=0.85):
    """Writes with the 3x5 font in the middle of a display (y: another top edge), in units."""
    def f(c):
        i = (c.w // DENSE - sum(len(FONT[ch].split('|')[0]) + 1 for ch in s) + 1) // 2
        j = (c.h // DENSE - 5) // 2 if y is None else y
        for ch in s:
            rows = FONT[ch].split('|')
            for dy, row in enumerate(rows):
                for dx, q in enumerate(row):
                    if q == '#':
                        c.fill(ramp, v, ((i + dx) * DENSE, (j + dy) * DENSE, DENSE, DENSE))
            i += len(rows[0]) + 1
    return f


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


def wave(n, mid, amp, period, phase=0.0):
    return [mid - amp * math.sin(2 * math.pi * (i + 0.5) / period + phase) for i in range(n)]


def display(m, name, lo, hi, *details, key=None, parent=None):
    """A dark lit screen on a front plate, `details` drawn on it."""
    m.box(name, lo, hi, {'front': over(screen(), *details, lambda c: c.light()), 'back': None, 'all': smooth('char', 0.25)},
          shade='fullbright', key=key or name, parent=parent, dense=DENSE)


# ==================================================================== parts of this family
def drum(m, name, *a, marks=None, shade='flat', key=None, parent=None, **kw):
    """parts.cylinder with a shade and a key of its own; marks: {degrees from the first facet: painter} for single facets."""
    kids = (parent or m.root).children
    first = len(kids)
    cylinder(m, name, *a, parent=parent, **kw)
    for i, n in enumerate(kids[first:]):
        n.shade, n.key = shade, f'{key or name}_{i}'
        step = 180 / (len(kids) - first)
        for deg, p in (marks or {}).items():
            for f, base in (('top', 0), ('bottom', 180)):
                if abs(deg - base - i * step) < 1:
                    n.paint[f] = p


def status(m, lo, hi, ramp, on=True):
    """The one status light: even, without a hot spot."""
    m.box('Status', lo, hi, (lambda c: c.fill(ramp, 0.62).light()) if on else smooth('char', 0.35), shade='fullbright' if on else 'flat',
          key='Status_' + (ramp if on else 'off'))


def line_port(m, side, inner=10, at=(0, 16, 0)):
    """The end of a device in the line, for a cable or a wire: a cable socket with a wire stud between its pins."""
    def face(c):
        smooth('char', 0.45)(c)
        c.fill('char', 0.08, (1, 2, c.w - 2, c.h - 4))
        c.fill(WIRE['L1'], 0.62, (1, 4, 2, 2)).fill(WIRE['N'], 0.62, (7, 4, 2, 2))
    m.box('Port_' + side, *out(side, inner, 15.6, 5, at=at), {FACE[side]: face, FACE[OPP[side]]: None, 'all': smooth('char', 0.42)}, key=f'Port_{side}_{inner}')
    m.box('Stud_' + side, *out(side, 14, 16, 1.5, at=at), smooth('steel', 0.6), key='Stud_' + side)


def poles(m, inner=10, back=10, west='minus', east='plus'):
    """The ports of sources and loads: a terminal west and east, a cable socket on the back."""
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
def transformer(phases):
    """Dry transformer: a core with visible windings between two terminal cabinets, the ratio on a display."""
    name = 'Transformer' + ('_3P' if phases == 3 else '')
    sh = sheet(name)
    models = {}
    cols = AC3 if phases == 3 else AC1
    for look, ratio in (('N10', '10:1'), ('N5', '5:1'), ('N2', '2:1')):
        m = models[look] = Model(f'{name}_{look}', sh)
        m.box('Base', (-14, 0, -11), (46, 4, 11), FEET)
        for side, x in (('W', -12), ('E', 37)):
            m.box('Cabinet', (x, 4, -9), (x + 7, 28, 9), plate('iron', 0.52, margin=2), key='Cabinet' + side)
        cable_socket(m, 'W', inner=12, colours=cols)
        cable_socket(m, 'E', at=(32, 16, 0), inner=12, colours=cols)
        for y0, y1 in ((4, 8), (26, 30.5)):
            m.box('Yoke', (-5, y0, -5), (37, y1, 5), {'ends': None, 'all': plate('char', 0.5, False)}, key=f'Yoke{y0}')
        ring = smooth('white', 0.5)
        if phases == 3:
            for x, c in ((1.4, 'L1'), (16, 'L2'), (30.6, 'L3')):
                drum(m, 'Coil' + c, 'y', (x, 0, 0), 6.7, 8, 26, paint=fins(WINDING, 0.5, 3, False, 0.06), cap=ring, key='Coil')
                drum(m, 'Mark' + c, 'y', (x, 0, 0), 7.1, 21, 24, ramp=WIRE[c], v=0.55)
        else:
            for x, side, pitch in ((5, 'Primary', 3), (27, 'Secondary', 6)):
                drum(m, side, 'y', (x, 0, 0), 8.6, 9.5, 24.5, paint=fins(WINDING, 0.5, pitch, False, 0.06))
                for y in (8, 24.5):
                    drum(m, 'End', 'y', (x, 0, 0), 9.2, y, y + 1.5, paint=ring, cap=ring)
        m.box('Plate', (7, 24.6, 5), (25, 32, 7.8), plate('char', 0.42, False))
        display(m, 'Ratio', (8, 25.6, 7.8), (24, 30.9, 8.3), text(ratio), key='Ratio_' + look)
    return dict(models=models, size=(2, 1, 1), heavy=True, boxes=hull(((-14, 0, -11), (46, 32, 11)), ((-16, 11, -5), (48, 21, 5))))


def inverter():
    m = Model('Inverter', sheet('Inverter'))
    m.box('Base', (-9, 0, -8), (9, 3, 7), FEET)
    m.box('Body', (-10, 3, -9), (10, 24, 8), plate('iron', 0.52))
    m.box('Sink', (-9, 24, -8), (9, 30, 7), {'bottom': None, 'left': smooth('char', 0.4), 'right': smooth('char', 0.4), 'all': fins('char', 0.42, 3)})
    m.box('Panel', (-8, 9, 8), (8, 21, 9), {'back': None, 'all': smooth('char', 0.42)})
    display(m, 'Screen', (-7, 10, 9), (7, 20, 9.5), trace([5] * 4 + wave(8, 4.5, 3, 8), 1))
    m.box('Stripe', (-8, 5, 8), (8, 7, 8.6), {'back': None, 'all': smooth('safety', 0.55)})
    cable_socket(m, 'W', colours=DC)
    cable_socket(m, 'E', colours=AC1)
    return dict(models=m, heavy=True, boxes=hull(((-10, 0, -9), (10, 30, 9.5)), LINE))


def rectifier(phases):
    """A stack of diodes in a heat sink between two end plates; three-phase: one module per phase on top."""
    name = 'Rectifier' + ('_3P' if phases == 3 else '')
    m = Model(name, sheet(name))
    m.box('Base', (-9, 0, -8), (9, 3, 7), FEET)
    for side, x in (('W', -10), ('E', 6)):
        m.box('End', (x, 3, -9), (x + 4, 27, 8), plate('iron', 0.52, False), key='End' + side)
    m.box('Sink', (-6, 3, -8), (6, 24, 7), {'ends': None, 'all': fins('char', 0.42, 3), 'top': smooth('char', 0.42)})
    m.box('Panel', (-6, 9.5, 7), (6, 20.5, 8.6), {'back': None, 'all': smooth('char', 0.42)})
    display(m, 'Screen', (-6, 10, 8.6), (6, 20, 9.1), trace(wave(7, 4.5, 3, 7) + [5] * 4, 0))
    if phases == 3:
        for i, c in enumerate(('L1', 'L2', 'L3')):
            m.box('Module' + c, (-5, 24, -6.5 + 4.5 * i), (5, 26, -3.5 + 4.5 * i), smooth(WIRE[c], 0.55))
    else:
        m.box('Module', (-5, 24, -5), (5, 26, 4), smooth('safety', 0.55))
    status(m, (-3, 21.5, 7), (3, 23, 7.6), 'violet')
    cable_socket(m, 'W', colours=AC3 if phases == 3 else AC1)
    cable_socket(m, 'E', colours=DC)
    return dict(models=m, heavy=True, looks={'default': {'light': '#314'}}, boxes=hull(((-10, 0, -9), (10, 27, 9)), LINE))


def splitter():
    """Each side a wire leaves from, and the lid above it, has the colour of its conductor."""
    m = Model('Cable_Splitter', sheet('Cable_Splitter'))
    m.box('Base', (-7, 0, -7), (7, 3, 7), FEET)
    m.box('Foot', (-4, 3, -4), (4, 9, 4), smooth('char', 0.42))
    m.box('Body', (-9, 9, -9), (8, 23, 9), plate('iron', 0.52, False))
    for side, c, z in (('N', 'L1', -7.5), ('S', 'N', 1.5)):
        paint = plate(WIRE[c], 0.52, False)
        m.box('Side' + c, *out(side, 9, 11, 6.5), {FACE[OPP[side]]: None, 'all': paint})
        m.box('Lid' + c, (-7.5, 23, z), (6.5, 24.5, z + 6), {'bottom': None, 'all': paint})
    cable_socket(m, 'W', inner=8)
    terminal(m, 'N', 'L1')
    terminal(m, 'S', 'N')
    return dict(models=m, boxes=hull(((-9, 0, -11), (8, 24.5, 11)), ((-16, 11, -5), (-8, 21, 5)), ((-4, 12, -16), (4, 20, 16))))


def distributor():
    m = Model('Distributor', sheet('Distributor'))
    m.box('Base', (-9, 0, -8), (9, 3, 8), FEET)
    m.box('Body', (-10, 3, -9), (10, 25, 9), plate('iron', 0.52, False))
    for side, c in (('N', 'L1'), ('U', 'L2'), ('S', 'L3')):
        m.box('Side' + c, *out(side, 9, 11, 8), {FACE[OPP[side]]: None, 'all': plate(WIRE[c], 0.52, False)})
        cable_socket(m, side, inner=11, colours=(c, 'N'))
    cable_socket(m, 'W', colours=AC3)
    cable_socket(m, 'E', colours=AC3)
    return dict(models=m, boxes=hull(((-10, 0, -11), (10, 27, 11)), LINE, ((-5, 11, -16), (5, 21, 16)), ((-5, 20, -5), (5, 32, 5))))


def oscilloscope():
    m = Model('Oscilloscope', sheet('Oscilloscope'))
    for i, x in enumerate((-9, 5)):
        m.box('Foot', (x, 0, -7), (x + 4, 3, 7), FEET, key='Foot')
    m.box('Body', (-11, 3, -8), (11, 26, 7), plate('iron', 0.52))
    m.box('Panel', (-11.5, 2.5, 7), (11.5, 26.5, 9), plate('char', 0.45, False))

    def grid(c):
        for x in range(3 * DENSE, c.w, 4 * DENSE):
            c.add(0.09, (x, 0, 1, c.h))
        for y in range(4 * DENSE, c.h, 4 * DENSE):
            c.add(0.09, (0, y, c.w, 1))
    display(m, 'Screen', (-10, 8, 9), (6, 24, 9.5), grid, trace(wave(16, 7.5, 5, 16), 0))
    drum(m, 'Knob', 'z', (8.6, 21, 0), 1.9, 9, 11, ramp='safety', v=0.58)
    for i, y in enumerate((15, 11.5, 8)):
        m.box('Button', (7.3, y, 9), (9.9, y + 2, 9.7), smooth('steel', 0.5), key='Button')
    cable_socket(m, 'W', inner=11, colours=AC3)
    cable_socket(m, 'E', inner=11, colours=AC3)
    return dict(models=m, boxes=hull(((-11.5, 0, -8), (11.5, 26.5, 11)), LINE))


# ==================================================================== protection and switching
def toggle(m, on, pivot, look, w=3, length=8):
    """A handle in a front plate: up = closed, down = open."""
    g = m.group('Toggle', pivot, ('x', -40 if on else 40))
    m.box('Handle', (-w, -1.75, -2), (w, 1.75, length), smooth('safety', 0.56), parent=g, key='Handle')


def slot(c):
    plate('iron', 0.52, False)(c)
    c.fill('char', 0.1, (3, 3, c.w - 6, c.h - 6))


def breaker():
    sh, models = sheet('Breaker'), {}
    for look, on in (('Closed', True), ('Tripped', False)):
        m = models[look] = Model('Breaker_' + look, sh)
        m.box('Base', (-9, 0, -8), (9, 3, 6), FEET)
        m.box('Body', (-10, 3, -7), (10, 28, 5), plate('char', 0.46, False))
        m.box('Front', (-6, 6, 5), (6, 25, 8), {'back': None, 'front': slot, 'all': plate('iron', 0.52, False)})
        toggle(m, on, (0, 15.5, 6), look)
        status(m, (-3, 28, -3), (3, 29, 1), 'lime' if on else 'alarm')
        line_port(m, 'W')
        line_port(m, 'E')
    return dict(models=models, icon='Closed', boxes=hull(((-10, 0, -8), (10, 29, 8)), ((-3, 9, 8), (3, 22, 12.5)), LINE))


def rcd():
    """The cable runs through the ring of a current transformer, which works the switch beside it."""
    sh, models = sheet('Rcd'), {}
    for look, on in (('Closed', True), ('Tripped', False)):
        m = models[look] = Model('Rcd_' + look, sh)
        m.box('Base', (-10, 0, -8), (11, 3, 7), FEET)
        m.box('Core', (-12, 11.5, -4.5), (-2, 20.5, 4.5), {'right': None, 'all': smooth('char', 0.42)})
        drum(m, 'Ring', 'x', (0, 16, 0), 11, -9, -3, ramp='char', v=0.48)
        m.box('Stand', (-8, 3, -5), (-4, 6, 5), smooth('char', 0.4))
        m.box('Body', (-2, 3, -8), (11, 28, 6), plate('iron', 0.52, False))
        m.box('Front', (-0.5, 11, 6), (9.5, 26, 7.5), {'back': None, 'front': slot, 'all': smooth('iron', 0.5)})
        toggle(m, on, (4.5, 18.5, 5.5), look, w=1.8, length=6.5)
        m.box('Test', (2, 5, 6), (7, 9, 7.2), {'back': None, 'all': smooth('steel', 0.55)})
        status(m, (2, 28, -3), (7, 29, 1), 'lime' if on else 'alarm')
        cable_socket(m, 'W', inner=11)
        cable_socket(m, 'E', inner=11)
    return dict(models=models, icon='Closed', boxes=hull(((-10, 0, -11), (-2, 27, 11)), ((-2, 0, -8), (11, 29, 7.5)), ((2.5, 13, 7), (6.5, 24, 11)), LINE))


def switch():
    """Rotary load switch: handle upright = on, level = off."""
    sh, models = sheet('Switch'), {}
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Switch_' + look, sh)
        m.box('Base', (-9, 0, -8), (9, 3, 6), FEET)
        m.box('Body', (-10, 3, -7), (10, 27, 5), plate('iron', 0.52, False))
        drum(m, 'Dial', 'z', (0, 15, 0), 8.5, 5, 7, ramp='char', v=0.42)
        g = m.group('Handle', (0, 15, 7), None if on else ('z', 90))
        m.box('Grip', (-2, -7, -0.5), (2, 7, 4), smooth('safety', 0.56), parent=g, key='Grip')
        status(m, (-3, 27, -3), (3, 28, 1), 'lime', on)
        line_port(m, 'W')
        line_port(m, 'E')
    return dict(models=models, boxes=hull(((-10, 0, -8), (10, 28, 7)), ((-7, 8, 7), (7, 22, 11)), LINE))


def fuse():
    """A ceramic cartridge in two steel clips; blown: burst open in the middle."""
    sh, models = sheet('Fuse'), {}
    ends = smooth('white', 0.62)
    for look, whole in (('Closed', True), ('Blown', False)):
        m = models[look] = Model('Fuse_' + look, sh)
        m.box('Base', (-11, 0, -7), (11, 4, 7), FEET)
        for side, x in (('W', -11), ('E', 7)):
            m.box('Holder', (x, 4, -5.5), (x + 4, 21.5, 5.5), plate('char', 0.45, False), key='Holder' + side)
        if whole:
            drum(m, 'Tube', 'x', (0, 16, 0), 6.5, -5, 5, ramp='white', v=0.6, cap=ends)
        else:
            for side, a, b in (('W', -5, -2), ('E', 2, 5)):
                drum(m, 'Half' + side, 'x', (0, 16, 0), 6.5, a, b, ramp='white', v=0.42, cap=smooth('char', 0.15))
            drum(m, 'Burnt', 'x', (0, 16, 0), 3, -2, 2, ramp='char', v=0.15)
        for side, a, b in (('W', -7, -4.6), ('E', 4.6, 7)):
            drum(m, 'Cap' + side, 'x', (0, 16, 0), 7.2, a, b, ramp='steel', v=0.52)
        status(m, (-3, 4, 3), (3, 5, 6), 'lime' if whole else 'alarm')
        line_port(m, 'W', 11)
        line_port(m, 'E', 11)
    return dict(models=models, icon='Closed', boxes=hull(((-11, 0, -7.2), (11, 23.2, 7.2)), LINE))


def wall_plate(name, on, sh):
    """The plate of a switch on a wall behind it (north)."""
    m = Model(f'{name}_{"On" if on else "Off"}', sh)
    m.box('Back', (-5.5, 8.5, -16), (5.5, 23.5, -15.2), smooth('char', 0.42))
    m.box('Plate', (-5, 9, -15.4), (5, 23, -14.2), {'back': None, 'all': smooth('white', 0.62)})
    return m


def wall_switch():
    sh, models = sheet('Wall_Switch'), {}
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = wall_plate('Wall_Switch', on, sh)
        m.box('Well', (-3.2, 11, -14.6), (3.2, 21, -13.9), {'back': None, 'all': smooth('char', 0.3)})
        g = m.group('Rocker', (0, 16, -14), ('x', -9 if on else 9))          # the pressed end lies deeper
        m.box('Rocker', (-2.6, -4.4, -0.8), (2.6, 4.4, 1), {'back': None, 'all': smooth('white', 0.7)}, parent=g, key='Rocker')
        m.box('Mark', (-1, 1.6, 0.8), (1, 3, 1.2), (lambda c: c.fill('lime', 0.62).light()) if on else smooth('char', 0.4), parent=g, shade='fullbright' if on else 'flat', key='Mark' + look)
    return dict(models=models, looks={'Off': {}, 'On': {}}, icon='On')


def wall_button():
    sh, models = sheet('Wall_Button'), {}
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = wall_plate('Wall_Button', on, sh)
        drum(m, 'Ring', 'z', (0, 16, 0), 4.2, -14.4, -13.2, ramp='char', v=0.42)
        drum(m, 'Button', 'z', (0, 16, 0), 3, -13.6, -12.8 if on else -11.4, ramp='safety', v=0.58, key='Button' + look)
    return dict(models=models, looks={'Off': {}, 'On': {}}, icon='Off')


# how both hang: like the game's paintings and wall torches, on the full face of the block behind them
ON_WALL = {'Material': 'Empty', 'PlacementSettings': {'RotationMode': 'BlockNormal', 'PlaceInEmptyBlocks': True}, 'Support': {'North': [{'FaceType': 'Full'}]}}


def relay():
    """Coil from north to south, over it the contact bar from west to east."""
    sh, models = sheet('Relay'), {}
    for look, on in (('Open', False), ('Closed', True)):
        m = models[look] = Model('Relay_' + look, sh)
        m.box('Base', (-12, 0, -12), (12, 4, 12), FEET)
        for side, x in (('W', -11), ('E', 7)):
            m.box('Post', (x, 4, -4), (x + 4, 23.5, 4), plate('iron', 0.52, False), key='Post' + side)
        for side, z in (('N', -11), ('S', 8)):
            m.box('Cheek', (-5, 4, z), (5, 23, z + 3), plate('char', 0.45, False), key='Cheek' + side)
        drum(m, 'Coil', 'z', (0, 15.5, 0), 6, -8, 8, paint=fins(WINDING, 0.5, 3, True, 0.06), cap=smooth('char', 0.4))
        g = m.group('Armature', (-9, 25, 0), None if on else ('z', 14))
        m.box('Bar', (-1.5, -1.5, -3), (19.5, 1.5, 3), smooth('safety', 0.56), parent=g, key='Bar')
        for s in 'WENS':
            terminal(m, s, None, inner=11)
    return dict(models=models, icon='Open', boxes=hull(((-12, 0, -12), (12, 25, 12)), ((-11, 25, -4), (11, 31.5, 4)), WIRES, ((-4, 12, -16), (4, 20, 16))))


def float_switch():
    """A float chamber on a pipe flange; the yellow float in its window rises with the water."""
    sh, models = sheet('Float_Switch'), {}
    for look, on in (('Open', False), ('Closed', True)):
        m = models[look] = Model('Float_Switch_' + look, sh)
        flange(m, 'D', neck=0)
        drum(m, 'Chamber', 'y', (0, 0, 0), 9, 4, 23, ramp='iron', v=0.52)
        drum(m, 'Head', 'y', (0, 0, 0), 10, 23, 28, ramp='char', v=0.46)
        m.box('Frame', (-4.5, 5, 8), (4.5, 22, 10), {'back': None, 'all': smooth('char', 0.42)})

        def window(c, on=on):
            c.fill('char', 0.12)
            y = 4 if on else 10
            c.fill('water', 0.5, (0, y + 1, c.w, c.h)).fill('safety', 0.6, (1, y - 1, c.w - 2, 3))
        m.box('Window', (-3.5, 6, 10), (3.5, 21, 10.4), {'front': window, 'back': None, 'all': smooth('char', 0.3)}, key='Window' + look)
        status(m, (-3, 28, -2), (3, 29, 2), 'lime', on)
        terminal(m, 'W', None, inner=9)
        terminal(m, 'E', None, inner=9)
    return dict(models=models, icon='Closed', boxes=hull(((-10, 0, -10), (10, 29, 10.4)), WIRES))


def arrow(c):
    """A white arrow pointing right (east), on the free part of the diode's body."""
    mid = c.h // 2
    c.fill('white', 0.6, (2, mid - 1, 8, 2))
    for i in range(4):
        c.fill('white', 0.4, (10 + i, mid - 4 + i, 1, 8 - 2 * i)).fill('white', 0.6, (10 + i, mid - 3 + i, 1, 6 - 2 * i))


def diode():
    """The component itself, large: a dark body, the band at the end where current leaves."""
    m = Model('Diode', sheet('Diode'))
    for i, x in enumerate((-8, 3)):
        m.box('Foot', (x, 0, -7), (x + 5, 8, 7), FEET, key='Foot')
    marked = over(shell('char', 0.46), arrow)
    drum(m, 'Body', 'x', (0, 16, 0), 9.5, -10, 10, ramp='char', v=0.46, marks={0: marked, 90: marked, 270: marked})
    drum(m, 'Band', 'x', (0, 16, 0), 10, 6, 9, ramp='white', v=0.5)
    terminal(m, 'W', 'plus', inner=10)
    terminal(m, 'E', 'minus', inner=10)
    return dict(models=m, boxes=hull(((-10, 0, -10), (10, 26, 10)), WIRES))


def ground():
    m = Model('Ground', sheet('Ground'))
    m.box('Cover', (-10, 0, -10), (10, 3, 10), plate('iron', 0.5))
    drum(m, 'Collar', 'y', (0, 0, 0), 6, 3, 5, ramp='safety', v=0.55)
    drum(m, 'Rod', 'y', (0, 0, 0), 3.5, 5, 28, ramp=WINDING, v=0.56)
    drum(m, 'Clamp', 'y', (0, 0, 0), 5, 13, 19, ramp='steel', v=0.5)
    for s in 'WENS':
        m.box('Bar' + s, *out(s, 4, 13, 2), smooth('steel', 0.52))
    for s in 'WENSU':
        terminal(m, s, None, inner=11)
    return dict(models=m, boxes=[((-10, 0, -10), (10, 30, 10))])


def resistor():
    sh, models = sheet('Resistor'), {}
    for look, label in (('R10', '10Ω'), ('R100', '100Ω'), ('R1000', '1kΩ'), ('R1', '1Ω')):
        m = models[look] = Model('Resistor_' + look, sh)
        for i, x in enumerate((-9.5, 5.5)):
            m.box('Foot', (x, 0, -8), (x + 4, 7, 8), FEET, key='Foot')
        drum(m, 'Body', 'x', (0, 16, 0), 9.5, -7, 7, paint=fins('char', 0.44, 4))
        for side, a, b in (('W', -10, -6.5), ('E', 6.5, 10)):
            drum(m, 'End' + side, 'x', (0, 16, 0), 10.5, a, b, ramp='iron', v=0.52)
        m.box('Panel', (-10, 5, 9), (10, 14, 11.5), plate('iron', 0.52, False))
        display(m, 'Ohms', (-9, 6, 11.5), (9, 13, 12), text(label), key='Ohms_' + look)
        poles(m, west='L1', east='N', back=9)
    return dict(models=models, icon='R10', boxes=hull(((-10.5, 0, -10.5), (10.5, 26.5, 12)), WIRES, BACK))


# ==================================================================== loads
def siren():
    sh, models = sheet('Siren'), {}

    def grille(c):
        smooth('char', 0.42)(c)
        c.slots((2, 1, c.w - 4, c.h - 1), 4, depth=0.1)
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Siren_' + look, sh)
        m.box('Base', (-9, 0, -8), (9, 3, 6), FEET)
        m.box('Body', (-10, 3, -9), (10, 21, 5), plate('iron', 0.52, False))
        g = m.group('Horn', (0, 12, 5))
        drum(m, 'Sounder', 'z', (0, 0, 0), 8, 0, 4, ramp='char', v=0.46, parent=g)
        m.box('Grille', (-6, -6, 4), (6, 6, 4.6), {'front': grille, 'back': None, 'all': smooth('char', 0.4)}, parent=g)
        drum(m, 'Collar', 'y', (0, 0, -2), 6.5, 21, 23, ramp='char', v=0.45)
        if on:
            b = m.group('Beacon', (0, 27, -2))
            glow = lambda v: lambda c: c.fill('alarm', v).light()
            drum(m, 'Lens', 'y', (0, 0, 0), 5.5, -4, 4, paint=glow(0.48), cap=glow(0.55), parent=b, shade='fullbright', key='LensOn')
            for n in b.children[:2]:
                n.paint, n.key = {**n.paint, 'front': glow(0.78 if n is b.children[0] else 0.62), 'back': glow(0.78 if n is b.children[0] else 0.62)}, n.key + 'b'
        else:
            drum(m, 'Lens', 'y', (0, 0, -2), 5.5, 23, 31, ramp='valve', v=0.45, key='LensOff')
        poles(m, west='L1', east='N', back=9)
    a = spin('Beacon', 'y', 1, 60)
    keys = [{'time': t, 'delta': {'x': 0, 'y': 0, 'z': 0.3 * (i % 2)}, 'interpolationType': 'smooth'} for i, t in enumerate(range(0, 61, 3))]
    a['nodeAnimations']['Horn'] = {**a['nodeAnimations']['Beacon'], 'orientation': [], 'position': keys}
    anim = Animation(f'{DIR}Siren/Siren_On.blockyanim', a)
    return dict(models=models, looks={'On': {'anim': anim, 'sound': IDS['SFX_SIREN'], 'light': '#d32'}},
                boxes=hull(((-10, 0, -9), (10, 21, 9.6)), ((-6.5, 21, -8.5), (6.5, 31, 4.5)), WIRES, BACK))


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
    sh = sheet('Tesla_Coil')
    models, flashes = {}, []
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Tesla_Coil_' + look, sh)
        m.box('Base', (-13, 0, -13), (13, 4, 13), FEET)
        m.box('Cabinet', (-11, 4, -11), (11, 24, 11), plate('iron', 0.52))
        warning(m, (0, 13.5, 11), 15)
        poles(m, west='L1', east='N', inner=11, back=11)
        drum(m, 'Primary', 'y', (0, 0, 0), 10.5, 24, 31, paint=fins(WINDING, 0.52, 3, False, 0.08), n=12, cap=smooth('char', 0.4))
        drum(m, 'Column', 'y', (0, 0, 0), 5, 31, 73, paint=fins(WINDING, 0.48, 3, False, 0.04), cap=smooth('char', 0.4))
        for y in (31, 71):
            drum(m, 'Ring', 'y', (0, 0, 0), 6, y, y + 3, ramp='white', v=0.55, key=f'Ring{y}')
        for i, (r, y0, y1) in enumerate(((11, 74, 88), (13.5, 76, 86), (15, 78.5, 83.5))):  # the toroid, rounded in steps
            drum(m, f'Torus{i}', 'y', (0, 0, 0), r, y0, y1, ramp='steel', v=0.56, n=12)
        if on:
            for i, (yaw, pts) in enumerate((
                    (40, [(13.5, 77), (10.5, 69), (13.5, 62), (9.5, 54), (13, 46), (10, 39), (12, 30)]),
                    (165, [(13, 77), (15, 68), (10, 61), (13.5, 52), (10, 45), (14, 37), (11.5, 28)]),
                    (280, [(13.5, 77), (10, 69), (12.5, 60), (9, 53), (14, 43), (11, 37), (12, 28)]),
                    (100, [(13.5, 77), (10, 67), (12, 62), (6, 58)]), (335, [(13.5, 77), (15, 70), (10.5, 64), (5.5, 53)]),
                    (225, [(4, 88), (7, 93), (9, 89.5), (13, 86)]), (15, [(4, 88), (8, 94), (10, 89.5), (13, 86)]))):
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
                boxes=[((-12, 0, -12), (12, 88, 12))])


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


def cradle(m, r=10):
    """A base with three uprights that carry the terminals and the cable socket."""
    m.box('Base', (-r - 1, 0, -r - 1), (r + 1, 4, r + 1), FEET)
    for side, x in (('W', -r), ('E', r - 2)):
        m.box('Upright', (x, 4, -4), (x + 2, 20.5, 4), smooth('char', 0.45), key='Upright' + side)
    m.box('UprightN', (-5, 4, -r), (5, 21.5, 2 - r), smooth('char', 0.45))
    poles(m, west='L1', east='N', inner=r, back=r)


def bulb(name, tint='white', ramp='glow'):
    sh, models = sheet(name, 'Bulb'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model(f'{name}_{stage}', sh)
        cradle(m)
        g, rim = glass(s, tint, ramp), glass(s, tint, ramp, dv=-0.09)
        drum(m, 'Holder', 'y', (0, 0, 0), 5, 4, 10, ramp='steel', v=0.5)
        for part, r, a, b in (('Low', 5.5, 10, 13), ('Glass', 7.6, 13, 26), ('Top', 5.5, 26, 29)):
            drum(m, part, 'y', (0, 0, 0), r, a, b, paint=g if part == 'Glass' else rim, cap=rim if part == 'Glass' else g, shade=shade(s), key=part + stage)
    return models


BULB_BOXES = hull(((-11, 0, -11), (11, 29, 11)), WIRES, BACK)


def lamp_mains():
    sh, models = sheet('Lamp_Mains'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Lamp_Mains_' + stage, sh)
        cradle(m)
        m.box('Foot', (-7.5, 4, -7.5), (7.5, 8, 7.5), smooth('iron', 0.5))
        g = glass(s)
        m.box('Glass', (-6.5, 8, -6.5), (6.5, 26, 6.5), {'side': g, 'all': None}, shade=shade(s), key='Glass' + stage)
        for i, (x, z) in enumerate(((-7.5, -7.5), (5.5, -7.5), (-7.5, 5.5), (5.5, 5.5))):
            m.box('Bar', (x, 8, z), (x + 2, 26, z + 2), smooth('char', 0.45), key=f'Bar{i}')
        m.box('Cap', (-9.5, 26, -9.5), (9.5, 29, 9.5), plate('iron', 0.54, False))
    return dict(lamp_looks(models, (15, 15, 13)), boxes=hull(((-11, 0, -11), (11, 4, 11)), ((-10, 4, -10), (10, 29, 9.5)), WIRES, BACK))


def street_lamp():
    sh, models = sheet('Street_Lamp'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Street_Lamp_' + stage, sh)
        m.box('Base', (-10, 0, -10), (10, 3, 10), FEET)
        m.box('Foot', (-7, 3, -7), (7, 25, 7), plate('iron', 0.52))
        poles(m, west='L1', east='N', inner=7, back=7)
        drum(m, 'Mast', 'y', (0, 0, 0), 3, 25, 70, ramp='iron', v=0.5)
        drum(m, 'Band', 'y', (0, 0, 0), 3.6, 28, 32, ramp='safety', v=0.55)
        drum(m, 'Dish', 'y', (0, 0, 0), 8, 70, 73, ramp='char', v=0.45)
        g = glass(s)
        drum(m, 'Glass', 'y', (0, 0, 0), 7, 73, 87, paint=g, cap=g, shade=shade(s), key='Glass' + stage)
        drum(m, 'Cap', 'y', (0, 0, 0), 12, 87, 90, ramp='char', v=0.48)
    return dict(lamp_looks(models, (15, 15, 13)), size=(1, 3, 1), heavy=True,
                boxes=[((-7, 0, -7), (7, 90, 7))])


def floodlight():
    sh, models = sheet('Floodlight'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Floodlight_' + stage, sh)
        m.box('Base', (-12, 0, -9), (12, 4, 8), FEET)
        for side, x in (('W', -12), ('E', 10)):
            m.box('Arm', (x, 4, -4), (x + 2, 21, 4), smooth('safety', 0.52), key='Arm' + side)
        m.box('Spine', (-5, 4, -11), (5, 21.5, -8), {'all': smooth('char', 0.42)})
        poles(m, west='L1', east='N', inner=12, back=11)
        g = m.group('Head', (0, 17, 0), ('x', -12))
        m.box('Sink', (-8, -8, -6.5), (8, 9, -1), {'front': None, 'all': fins('char', 0.42, 4)}, parent=g)
        m.box('Case', (-9.5, -10, -1), (9.5, 11, 5), plate('iron', 0.52, False), parent=g)
        m.box('Lens', (-8, -8.5, 5), (8, 9.5, 5.6), {'back': None, 'all': glass(s, fall=0.1)}, parent=g, shade=shade(s), key='Lens' + stage)
    return dict(lamp_looks(models, (15, 15, 14)), boxes=hull(((-12, 0, -11), (12, 21, 8)), ((-9.5, 20, -8), (9.5, 29, 8)), WIRES, BACK))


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
           'Opens the circuit when more than 16 amps flow. Use it to close it again, or to open it by hand.',
           recipe=[(COPPER, 1), (IRON, 2)], **breaker())
    device('HyTech_Rcd', 'Rcd', 'Residual Current Device',
           'Opens its cable when current leaks away, for example through somebody touching a wire. Use it to close or open it.',
           recipe=[(COPPER, 2), (IRON, 1), (COIL, 1)], **rcd())
    device('HyTech_Switch', 'Switch', 'Switch', 'Use it to switch the current on or off. Handle upright: on.',
           recipe=[(COPPER, 1), (IRON, 1)], **switch())
    for id, kind_name, params, build, text in (
            (IDS['WALL_SWITCH'], 'Wall Switch', None, wall_switch, 'Put it on the side of a block with a wire or cable inside: it switches that wire. Use it to switch on or off.'),
            (IDS['WALL_BUTTON'], 'Push Button', {'button': 1.0}, wall_button, 'Put it on the side of a block with a wire or cable inside: it closes that wire for a moment when you press it.')):
        device(id, 'WallSwitch', kind_name, text, recipe=[(COPPER, 1), (IRON, 1), (SAP, 1)], params=params, block=ON_WALL,
               boxes=[((-5.5, 8.5, -16), (5.5, 23.5, -12.8))], **build())
    device('HyTech_Fuse', 'Fuse', 'Fuse', 'Melts when more than 10 amps flow and protects the rest of the circuit. Use it with a wire in your hand to mend it.',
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

    lamps = 'Shines the brighter, the more power it gets: full light at 12 volts. Too much power burns it out.'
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
