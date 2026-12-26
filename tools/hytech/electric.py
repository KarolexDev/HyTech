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
from .letters import centred, width, write
from .paint import RAMP_IDS, enamel, fins, light, over, shell, smooth
from .parts import FACE, OPP, WIRE, Panel, cable_socket, cylinder, disc, flange, hull, out, port, terminal, warning
from .parts import _pins as pins

DIR = 'Blocks/HyTech/'
DC, AC1, AC3 = ('plus', 'minus'), ('L1', 'N'), ('L1', 'L2', 'L3', 'N')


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


def cover(c):
    """The closed cable entry of a small device: a dark plate with a round lid."""
    smooth('char', 0.38)(c)
    c.disc(c.w / 2, c.h / 2, 0.36 * c.w, 'char', 0.3).disc(c.w / 2, c.h / 2, 0.24 * c.w, 'char', 0.14)


def blank(m, side, inner, r=4.6, at=(0, 16, 0)):
    """The cover of an unused entry; a fitting stands on it. inner: where the wall is."""
    m.box('Blank', *out(side, inner - 0.6, inner + 0.9, r, at=at), {FACE[side]: cover, FACE[OPP[side]]: None, 'all': smooth('char', 0.36)}, key='Blank' + side)


def pilot(p, x, y, colour, on=True, z=0, r=1.5):
    """A signal lamp that belongs to a look of the block, lit or dark by the model itself: one lens in one ring, as Panel.lamp."""
    ramp = {'green': 'lime', 'red': 'alarm', 'amber': 'fire'}[colour]
    f = light(ramp, 0.82) if on else smooth(*{'green': ('green', 0.24), 'amber': ('orange', 0.2), 'red': ('valve', 0.2)}[colour])
    k = r + 0.7
    p.box('PilotRing', (x - k, y - k, z - 0.4), (x + k, y + k, z + 0.7), smooth('steel', 0.46), key=f'PilotRing{r}', ao=False)
    p.box('Pilot', (x - r, y - r, z), (x + r, y + r, z + 1.5), f, shade='fullbright' if on else 'flat', key=f'Pilot{r}{colour}{on}', ao=False)


def poles(m, inner=10, back=10, west='minus', east='plus'):
    """The ports of sources: a terminal west and east, a cable socket on the back."""
    terminal(m, 'W', west, inner=inner)
    terminal(m, 'E', east, inner=inner)
    cable_socket(m, 'N', inner=back, colours=DC if west == 'minus' else AC1)


def sole(m, lo, hi, y=3.4, v=0.36):
    """A cast base plate with a bolt in every corner: lo and hi are (x, z)."""
    m.box('Sole', (lo[0], 0, lo[1]), (hi[0], y, hi[1]), {'top': over(smooth('char', v), lambda c: c.bolts(2)), 'all': smooth('char', v)})


def shields(m, x, y, z, w=2.6, ramp='char', v=0.44, z1=None, low=0):
    """The dark ends of a machine, its frame: from x outwards, w thick, y high, z deep."""
    for s in (-1, 1):
        a, b = sorted((s * x, s * (x + w)))
        m.box('Shield', (a, low, -z), (b, y, z if z1 is None else z1), smooth(ramp, v), key=f'Shield{s}')


def signs(words, at=None):
    """A dark board that says in signs what a converter does, west to east: ~ alternating, = direct current."""
    def f(c):
        smooth('bakelite', 0.34)(c)
        c.worn = None
        centred(c, words, (c.h - 5) / 2, 'white', 0.8, at)
    return f


def numbered(p, x, y, r, key, top, label, right, own='', z=0, more=None, **kw):
    """Panel.dial with the numbers of its scale at its two ends: 0 and `right`. dials.py writes them beside the marks, where long
    ones run into the hub; here they stand between the hub and the label. own: what tells this face from another look's; more: a painter for
    what the letters cannot say."""
    p.dial(x, y, r, key, top, label, z=z, numbers=False, **kw)
    g = next(n for n in reversed(p.m.root.children) if n.name.startswith('Dial'))
    n = next(n for n in g.children if 'Face' in n.name)
    under_, wide = n.paint['front'], max(1.2, 0.13 * r)

    def f(c):
        under_(c)
        R = (r - wide) * 2
        e, low = 0.86 * (R - max(2.6, 0.24 * R)) - 2.2, round(c.h / 2 + 0.2 * R)
        write(c, right, round(c.w / 2 + e - width(right)), low, 'char', 0.2)
        write(c, '0', round(c.w / 2 - e), low, 'char', 0.2)
        if more:
            more(c)
    n.paint, n.key = {**n.paint, 'front': f}, n.key + 'N' + right + own


# the room the ports take, for the hitboxes
WIRES, BACK, LINE = ((-16, 12, -4), (16, 20, 4)), ((-5, 11, -16), (5, 21, -7)), ((-16, 11, -5), (16, 21, 5))


# ==================================================================== sources
def source(bid, ac, looks):
    """Laboratory supply: one large instrument between two end plates. Direct current: a beige housing in a dark frame; alternating: a
    dark one in a beige frame. Voltage: a carrying bar on top; current: four thick cooling ribs."""
    name, amps = bid[len('HyTech_'):], 'Current' in bid
    m = Model(name, sheet(name))
    body, frame = (smooth('bakelite', 0.46), ('beige', 0.58)) if ac else (enamel('beige', 0.58), ('char', 0.44))
    vents = over(body, lambda c: c.slots((3, 4, c.w - 6, c.h - 8), 4))
    m.box('Body', (-10.4, 1.6, -8.4), (10.4, 25.6, 7.4), {'top': body if amps else vents, 'back': over(body, lambda c: c.slots((3, 2, c.w - 6, 5), 2)), 'all': body})
    shields(m, 10.2, 30, 9.4, 2.4, *frame, z1=8.8)
    p = Panel(m, bid, 'S', (0, 0, 7.4))
    unit = ('A' if amps else 'V') + ('~' if ac else '')
    numbered(p, 0, 15.6, 9.7, 'current' if amps else 'volts', 100 if amps else 1000, unit if amps else 'k' + unit, '100' if amps else '1', curve=0.5,
             marks=[0, 5, 20, 50, 100] if amps else [0, 50, 200, 500, 1000], deep=1.6)
    p.lamp(-7.4, 4.8, 'green' if not ac else 'amber', 'current', 0.01, r=1.4)
    p.knob(7.2, 4.8, 2.3)
    if amps:
        for i in range(4):
            x = -7.8 + 5.2 * i
            m.box('Fin', (x - 1.4, 25.4, -7.8), (x + 1.4, 30.4, 7), {'bottom': None, 'all': smooth('char', 0.42)}, key=f'Fin{i}')
    else:
        m.box('Bar', (-10.4, 27, -2), (10.4, 29.6, 1.8), {'ends': None, 'all': smooth('bakelite', 0.42)})
    poles(m, 12.2, 8, west='L1' if ac else 'minus', east='N' if ac else 'plus')
    return dict(models={look: m for look, _ in looks}, boxes=hull(((-12.6, 0, -9.6), (12.6, 30.4, 11.5)), WIRES, BACK))


VOLTS = (('V24', '24V'), ('V120', '120V'), ('V230', '230V'), ('V12', '12V'))
AMPS = (('A1', '1A'), ('A5', '5A'), ('A10', '10A'), ('A0p1', '0.1A'))


# ==================================================================== converters
def sheds(c):
    """Porcelain with the sheds from which the rain drips."""
    c.fill('ceramic', 0.68).brush(0.02)
    c.worn = None
    for y in range(c.h):
        c.add((0.1, 0.02, -0.24)[y % 3], (0, y, c.w, 1))


def bushing(m, x, z, y, h, r, colour):
    """An insulator on a lid at height y, h high, with a cap in the colour of its conductor."""
    m.box('Porcelain', (x - r, y - 0.2, z - r), (x + r, y + h, z + r), {'bottom': None, 'top': smooth('ceramic', 0.66), 'all': sheds}, key=f'Porcelain{h}')
    q = r - 0.8
    m.box('Cap', (x - q, y + h - 0.2, z - q), (x + q, y + h + 2.4, z + q), smooth(WIRE[colour], 0.52), key='Cap' + colour)


def transformer(phases):
    """An oil transformer: a beige tank between two dark end plates, held by thick cooling ribs. On its lid the insulators of both
    windings, tall ones for the high voltage (west), low ones for the low voltage (east). The three-phase one has more ribs and the oil
    vessel on top."""
    name = 'Transformer' + ('_3P' if phases == 3 else '')
    bid = 'HyTech_' + name
    m, three = Model(name, sheet(name)), phases == 3
    cols = AC3 if three else AC1
    m.box('Sole', (-14, 0, -10), (46, 4, 10), smooth('char', 0.36))
    m.box('Tank', (-11, 3.8, -8), (43, 20.4, 8), {'ends': None, 'all': enamel('beige', 0.56)})
    m.box('Lid', (-11.6, 20.2, -9.6), (43.6, 23, 9.6), over(smooth('char', 0.46), lambda c: c.bolts(only=[(4 + 6 * i, y) for i in range(c.w // 6) for y in (1, c.h - 3)]) if c.face == 'top' else None))
    for s, a in ((-1, -14.6), (1, 43)):
        m.box('End', (a, 0, -11), (a + 3.6, 26, 11), smooth('char', 0.44), key=f'End{s}')
    xs = [-3.2 + 9.6 * i for i in range(5)] if three else [-1.5, 5.5, 26.5, 33.5]
    for i, x in enumerate(xs):                                      # ribs in which the oil cools, on both sides of the tank
        for q in (-1, 1):
            a, b = sorted((7.8 * q, 12.6 * q))
            m.box('Rib', (x - 1.8, 5.4, a), (x + 1.8, 18.8, b), smooth('char', 0.5), key=f'Rib{i}{q}')
    cable_socket(m, 'W', inner=14, colours=cols)
    cable_socket(m, 'E', at=(32, 16, 0), inner=14, colours=cols)
    r = 2 if three else 2.9
    for z, c in zip((-7.2, -2.4, 2.4, 7.2) if three else (-4.8, 4.8), cols):
        bushing(m, -5.6, z, 23, 6, r, c)
        bushing(m, 37.6, z, 23, 3, r, c)
    if three:                                                       # the oil vessel on two saddles
        drum(m, 'Oil', 'x', (0, 27.2, 0), 4.2, 3.6, 28.4, paint=shell('beige', 0.56), cap=disc('beige', 0.52, (0.6,)))
        for i, x in enumerate((7, 21.4)):
            m.box('Saddle', (x, 22.8, -4.8), (x + 3.6, 27.6, 4.8), smooth('char', 0.42), key=f'Saddle{i}')
    else:                                                           # the hatch with its bar to lift it
        m.box('Hatch', (7, 22.8, -6), (25, 25, 6), over(smooth('char', 0.5), lambda c: c.bolts(1)))
        m.box('Lift', (11, 24.8, -1.4), (21, 27.4, 1.4), smooth('safety', 0.54))
        warning(m, (16, 12.2, 8), 13)
    return dict(models={look: m for look in ('N10', 'N5', 'N2')}, size=(2, 1, 1), heavy=True, boxes=[((-16, 0, -12.6), (48, 31.6, 12.6))])


def valve(m, bid, x, z, y, h, r, key, lo):
    """A large electron valve that glows blue while current flows through it."""
    glass_ = over(shell('glass', 0.12, vertical=True), lambda c: c.add(0.16, (1, 1, 1, c.h - 2)).add(0.05, (0, c.h - 2, c.w, 2)))
    m.box('Tube', (x - r, y - 0.2, z - r), (x + r, y + h, z + r), {'bottom': None, 'top': smooth('glass', 0.2), 'all': glass_}, key='Tube')
    m.box('TubeCap', (x - r + 1.4, y + h - 0.2, z - r + 1.4), (x + r - 1.4, y + h + 2.6, z + r - 1.4), smooth('steel', 0.52), key='TubeCap')
    for side, q in (('S', 1), ('N', -1)):
        dials.lamp(bid, (x, y + h / 2, z + q * r), side, 'blue', 0, key, lo, shape=(r + 0.6, h - 4))


def inverter():
    """A valve inverter: a low beige cabinet between dark ends, on it two large valves that glow while it works."""
    bid = 'HyTech_Inverter'
    m = Model('Inverter', sheet('Inverter'))
    sole(m, (-12, -10), (12, 10))
    m.box('Cabinet', (-10.4, 3.2, -8), (10.4, 15.4, 7.6), {'back': over(enamel('beige', 0.58), lambda c: c.slots((3, 3, c.w - 6, c.h - 6), 3)), 'all': enamel('beige', 0.58)})
    m.box('Deck', (-10.6, 15.2, -8.6), (10.6, 17.6, 8.2), smooth('char', 0.4))
    shields(m, 10.2, 23, 9, 2.8)
    for x in (-5, 5):
        valve(m, bid, x, 0, 17.6, 10.6, 3.6, 'power', 1)
    p = Panel(m, bid, 'S', (0, 9.4, 7.6))
    p.box('Board', (-9.4, -4.4, -0.4), (9.4, 4.4, 1), {'front': signs('= > ~'), 'back': None, 'all': smooth('bakelite', 0.34)})
    cable_socket(m, 'W', inner=12.4, colours=DC)
    cable_socket(m, 'E', inner=12.4, colours=AC1)
    return dict(models=m, heavy=True, boxes=hull(((-13, 0, -10), (13, 30.8, 10)), LINE))


def rectifier(phases):
    """One phase: a selenium stack, five large plates between dark ends. Three phases: a mercury arc rectifier, a glass flask with an arm
    for each phase in an open niche, blue while it works."""
    name = 'Rectifier' + ('_3P' if phases == 3 else '')
    bid = 'HyTech_' + name
    m = Model(name, sheet(name))
    sole(m, (-12, -10.4), (12, 10.4))
    if phases == 3:
        shields(m, 9.6, 29.6, 10, 3.2)
        m.box('Wall', (-9.8, 3.2, -8.8), (9.8, 27.2, -5.6), {'front': smooth('bakelite', 0.26), 'ends': None, 'all': over(enamel('beige', 0.58), lambda c: c.slots((4, 4, c.w - 8, c.h - 10), 5) if c.face == 'back' else None)})
        m.box('Rail', (-9.8, 27, -9.4), (9.8, 30, -5), {'ends': None, 'all': smooth('char', 0.5)})
        m.box('Chest', (-9.8, 3.2, -5.8), (9.8, 11.4, 8.4), {'ends': None, 'back': None, 'all': enamel('beige', 0.6)})
        # the flask: a wide bulb, on it three arms with the colours of the phases
        g = lambda v: over(shell('glass', v, vertical=True), lambda c: c.add(0.12, (0, 0, 1, c.h)))
        drum(m, 'Flask', 'y', (0, 0, 1.8), 5.6, 11.2, 21, paint=g(0.18), cap=disc('glass', 0.24))
        for x, a, c in ((-5.4, 40, 'L1'), (0, 0, 'L2'), (5.4, -40, 'L3')):
            h = m.group('Arm', (x * 0.75, 20.6, 1.8), ('z', a))
            m.box('ArmGlass', (-1.5, -1, -1.5), (1.5, 3.4, 1.5), smooth('glass', 0.34), parent=h, key='ArmGlass')
            m.box('ArmCap', (-2.2, 3.2, -2.2), (2.2, 6.4, 2.2), smooth(WIRE[c], 0.54), parent=h, key='ArmCap' + c)
        dials.lamp(bid, (0, 16.1, 7.4), 'S', 'blue', 0, 'current', 0.01, shape=(4, 7))
        p = Panel(m, bid, 'S', (0, 7.2, 8.4))
        p.box('Board', (-9.2, -3.7, -0.4), (9.2, 3.7, 1), {'front': signs('3~>=', 9.6), 'back': None, 'all': smooth('bakelite', 0.34)})
        cable_socket(m, 'W', inner=12.6, colours=AC3)
        cable_socket(m, 'E', inner=12.6, colours=DC)
        return dict(models=m, heavy=True, looks={}, boxes=hull(((-12.8, 0, -10.4), (12.8, 30, 10.4)), LINE))
    shields(m, 10, 23.6, 6.4, 2.8, z1=5)
    m.box('Core', (-10.2, 13.4, -4), (10.2, 20.6, 2.6), {'ends': None, 'all': smooth('bakelite', 0.34)})
    for i in range(5):
        x = -7.6 + 3.8 * i
        m.box('Plate', (x - 1, 5.4, -9.6), (x + 1, 28.6, 7.6), {'ends': over(smooth('steel', 0.5), lambda c: c.inset(2, 0.1, 0.05)), 'all': smooth('steel', 0.6)}, key=f'Plate{i}')
    p = Panel(m, bid, 'S', (0, 6.8, 9))
    p.box('Board', (-9.4, -4.2, -3), (9.4, 4.2, 1), {'front': signs('~>=', 7.5), 'all': smooth('bakelite', 0.34)})
    p.lamp(6.9, 0, 'green', 'current', 0.01, z=1)
    cable_socket(m, 'W', inner=12.4, colours=AC1)
    cable_socket(m, 'E', inner=12.4, colours=DC)
    return dict(models=m, heavy=True, boxes=hull(((-12.8, 0, -10.4), (12.8, 28.6, 10.4)), LINE))


def splitter():
    """A cable box: the cable goes in on the west side; the red half gives the one wire, the blue half the other. The lid shows the way."""
    m = Model('Cable_Splitter', sheet('Cable_Splitter'))
    sole(m, (-9.4, -9), (9.4, 9))
    m.box('Body', (-10.4, 3.2, -4), (8.4, 24, 4), smooth('char', 0.44))
    for s, c in ((-1, 'L1'), (1, 'N')):
        a, b = sorted((3.8 * s, 11.4 * s))
        m.box('Half' + c, (-8, 6.4, a), (8, 22.4, b), over(smooth(WIRE[c], 0.48), lambda k: k.panel((3, 3, k.w - 6, k.h - 6), depth=0.08) if k.face in ('front', 'back') else None))
        terminal(m, 'S' if s > 0 else 'N', c, inner=11.2)

    def way(c):
        """From the west one line comes in and parts to the red and the blue side."""
        enamel('beige', 0.64)(c)
        x, y = round(c.w * 0.6), c.h // 2
        c.fill('valve', 0.5, (2, y - 2, x, 2)).fill('blue', 0.5, (2, y, x, 2))
        c.fill('valve', 0.5, (x - 1, 3, 3, y - 3)).fill('blue', 0.5, (x - 1, y, 3, c.h - y - 3))
        for i in range(3):
            c.fill('valve', 0.5, (x - 1 - i, 1 + i, 3 + 2 * i, 1)).fill('blue', 0.5, (x - 1 - i, c.h - 2 - i, 3 + 2 * i, 1))
    m.box('Lid', (-9.4, 22.2, -8.4), (7.4, 25.4, 8.4), {'top': way, 'all': enamel('beige', 0.6)})
    cable_socket(m, 'W', inner=10.2)
    return dict(models=m, boxes=[((-16, 0, -16), (9.8, 25.4, 16))])


def distributor():
    """A distribution box: a beige cube in a dark frame, around each branch a large plate in the colour of its phase."""
    m = Model('Distributor', sheet('Distributor'))
    sole(m, (-12.4, -12.4), (12.4, 12.4), 4)
    m.box('Body', (-10.6, 3.8, -10.6), (10.6, 25.4, 10.6), enamel('beige', 0.58))
    for i, (x, z) in enumerate(((-1, -1), (1, -1), (1, 1), (-1, 1))):
        m.box('Post', (min(8.4 * x, 12.2 * x), 3.8, min(8.4 * z, 12.2 * z)), (max(8.4 * x, 12.2 * x), 26, max(8.4 * z, 12.2 * z)), smooth('char', 0.44), key=f'Post{i}')
    m.box('Head', (-12.6, 25.2, -12.6), (12.6, 28, 12.6), smooth('char', 0.46))
    for side, ramp, cols in (('N', WIRE['L1'], ('L1', 'N')), ('S', WIRE['L3'], ('L3', 'N')), ('U', WIRE['L2'], ('L2', 'N')), ('W', 'char', AC3), ('E', 'char', AC3)):
        a, b = (11.4, 13.2) if side == 'U' else (10.4, 12)
        m.box('Plate' + side, *out(side, a, b, 8.2), over(smooth(ramp, 0.4 if ramp == 'char' else 0.5), lambda c: c.bolts(1)), key='Plate' + side)
        cable_socket(m, side, inner=b - 0.2, colours=cols)
    return dict(models=m, boxes=[((-16, 0, -16), (16, 32, 16))])


# ==================================================================== protection and switching
def slot(words):
    """The front of a breaker: a dark slot in the middle for the lever, below it `words`."""
    def f(c):
        enamel('beige', 0.62)(c)
        c.fill('char', 0.1, (c.w // 2 - 2, 3, 4 + c.w % 2, c.h - 12)).add(0.08, (c.w // 2 - 2, c.h - 10, 4 + c.w % 2, 1))
        centred(c, words, c.h - 7, 'char', 0.2)
    return f


def lever(m, at, angle, long, stem, grip, ramp):
    """One big lever: `long` from its pivot, a steel stem and a grip of `grip` = (width, height, length)."""
    g = m.group('Handle', at, ('x', angle))
    m.box('Lever', (-stem, -stem, 0), (stem, stem, long), smooth('steel', 0.5), parent=g, key='Lever')
    w, h, d = grip
    m.box('Grip', (-w / 2, -h / 2, long - 0.4), (w / 2, h / 2, long + d), smooth(ramp, 0.54), parent=g, key='Grip')


def breaker():
    """A moulded breaker: a tall black case, on top the thick louvres its arcs leave by, in front one big red lever, up = closed."""
    bid = 'HyTech_Breaker'
    sh, models = sheet('Breaker'), {}
    for look, on in (('Closed', True), ('Tripped', False)):
        m = models[look] = Model('Breaker_' + look, sh)
        sole(m, (-11, -9), (11, 9))
        m.box('Case', (-10, 3.2, -8), (10, 26, 5), {'back': over(smooth('char', 0.44), lambda c: c.slots((4, 4, c.w - 8, 8), 3)), 'all': smooth('char', 0.44)})
        for i in range(3):
            m.box('Chute', (-7.4 + 5.6 * i, 25.8, -8.6), (-3.8 + 5.6 * i, 30.6, 5.6), {'bottom': None, 'all': smooth('char', 0.5)}, key=f'Chute{i}')
        p = Panel(m, bid, 'S', (0, 15, 5))
        p.box('Front', (-8.5, -10.6, -0.4), (8.5, 10.4, 1.4), {'front': slot('16A'), 'back': None, 'all': smooth('beige', 0.56)})
        pilot(p, -5.6, 7, 'green' if on else 'red', z=1.4)
        lever(m, (0, 17.4, 5.6), -34 if on else 34, 5, 1.5, (8, 4.4, 4.4), 'valve')
        for s in 'WE':
            blank(m, s, 10)
    line_ports(bid)
    return dict(models=models, icon='Closed', boxes=[((-11, 0, -9), (11, 30.6, 13))])


def rcd():
    """The cable runs through the thick wound ring of a current transformer; the beige relay box beside it opens the line."""
    bid = 'HyTech_Rcd'
    sh, models = sheet('Rcd'), {}
    for look, on in (('Closed', True), ('Tripped', False)):
        m = models[look] = Model('Rcd_' + look, sh)
        sole(m, (-13, -9.4), (12, 9.4))
        drum(m, 'Ring', 'x', (0, 16, 0), 11.6, -11.6, -4.4, paint=fins('copper', 0.4, 3, False, 0.14), cap=disc('copper', 0.36, (0.62,)))
        m.box('Core', (-13, 10.4, -5.6), (-3, 21.6, 5.6), {'left': cover, 'all': smooth('char', 0.36)})
        m.box('Box', (-3.4, 3.2, -8.4), (11, 26.4, 6), {'back': over(enamel('beige', 0.58), lambda c: c.slots((3, 4, c.w - 6, 7), 3)), 'all': enamel('beige', 0.58)})
        m.box('Head', (-4, 26.2, -9), (11.6, 29.2, 6.6), {'top': over(smooth('char', 0.48), lambda c: c.slots((3, 3, c.w - 6, c.h - 6), 3)), 'all': smooth('char', 0.44)})
        p = Panel(m, bid, 'S', (3.8, 14.8, 6))
        p.box('Front', (-6, -10.4, -0.4), (6, 10.4, 1.4), {'front': over(smooth('bakelite', 0.36), lambda c: c.fill('char', 0.08, (c.w // 2 - 2, 8, 4, 12))), 'back': None, 'all': smooth('bakelite', 0.36)})
        pilot(p, 0, 7, 'green' if on else 'red', z=1.4)
        p.box('Test', (-2, -9, 1), (2, -5.4, 3), smooth('blue', 0.5))      # the test button
        lever(m, (3.8, 15.2, 6.6), -34 if on else 34, 4, 1.2, (6.4, 3.6, 3.6), 'valve')
        blank(m, 'E', 11)
    port(bid, 'W', 'cable', inner=13)
    port(bid, 'E', 'cable', inner=11)
    return dict(models=models, icon='Closed', boxes=[((-13, 0, -11.6), (12, 29.2, 12.6))])


def switch():
    """A plain dark box with one big lever, a yellow bar as wide as the box on two arms: up = on, down = off. The bar
    hides one sign and leaves the one that is true: the green I below it, or the red O above it."""
    bid = 'HyTech_Switch'
    sh, models = sheet('Switch'), {}

    def face(c):
        enamel('beige', 0.62)(c)
        x = c.w // 2
        y = c.h - 9
        c.fill('green', 0.46, (1, y, c.w - 2, 8)).fill('white', 0.84, (x - 1, y + 2, 2, 5))
        c.fill('valve', 0.48, (1, 1, c.w - 2, 8)).fill('white', 0.84, (x - 2, 2, 4, 5)).fill('valve', 0.48, (x - 1, 3, 2, 3))
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Switch_' + look, sh)
        sole(m, (-11.6, -9), (11.6, 9))
        m.box('Case', (-10.6, 3.2, -8), (10.6, 28, 3), {'back': over(smooth('char', 0.44), lambda c: c.panel((3, 3, c.w - 6, c.h - 6), depth=0.08)), 'top': over(smooth('char', 0.48), lambda c: c.slots((3, 3, c.w - 6, c.h - 6), 2)), 'all': smooth('char', 0.44)})
        p = Panel(m, bid, 'S', (0, 15.8, 3))
        p.box('Front', (-9, -10.6, -0.4), (9, 10.6, 1.4), {'front': face, 'back': None, 'all': smooth('beige', 0.56)})
        p.box('Hub', (-9.6, -2.2, 0.8), (9.6, 2.2, 5.4), smooth('char', 0.4))
        pilot(p, 0, 0, 'green', on, z=5.4)
        g = m.group('Handle', (0, 15.8, 6), ('x', -58 if on else 58))
        for s in (-1, 1):
            m.box('Arm', (8 * s - 1.5, -1.6, -1.2), (8 * s + 1.5, 1.6, 9), smooth('steel', 0.5), parent=g, key=f'Arm{s}')
        m.box('Grip', (-10.6, -2.3, 8), (10.6, 2.3, 12.4), smooth('safety', 0.54), parent=g, key='Grip')
        for s in 'WE':
            blank(m, s, 10.6)
    line_ports(bid)
    return dict(models=models, boxes=[((-11.6, 0, -9), (11.6, 29, 13.8))])


def feet(m, x, ramp='ceramic', v=0.66, y=9, r=3.4, z=5):
    """The two porcelain feet on which a component lies."""
    for s in (-1, 1):
        m.box('Leg', (x * s - r, 3.2, -z), (x * s + r, y, z), {'top': None, 'bottom': None, 'all': sheds if ramp == 'ceramic' else smooth(ramp, v)}, key=f'Leg{s}')


def fuse():
    """A large glass cartridge between brass caps: one sees the silver wire in it. Blown: the glass is black, the wire gone and the red
    marker has jumped out."""
    bid = 'HyTech_Fuse'
    sh, models = sheet('Fuse'), {}

    def clear(c):
        """Glass with the bright silver strip in it, which narrows in the middle, and a shine across."""
        c.fill('glass', 0.24).gradient(0.08, -0.05)
        c.worn = None
        for i in range(c.w):
            n = 1 if abs(i + 0.5 - c.w / 2) < 2 else 2
            c.fill('white', 0.86, (i, c.h // 2 - n, 1, 2 * n))
        for i in range(c.w):
            for j in range(1, c.h - 1):
                if (i + j) % 11 in (3, 4):
                    c.v[j, i] += 0.1
        c.edge(0.14, 0.08)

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
        sole(m, (-13, -8.4), (13, 8.4))
        feet(m, 9)
        for s in (-1, 1):
            a, b = sorted((5.4 * s, 12.6 * s))
            m.box('Cap', (a, 8.8, -7.4), (b, 23.4, 7.4), smooth('brass', 0.46), key=f'Cap{s}')
        m.box('Glass', (-5.6, 10, -6.2), (5.6, 22.2, 6.2), {'ends': None, 'all': clear if whole else soot}, key='Glass' + look, ao=False)
        m.box('Rest', (-5.6, 3.2, -4), (5.6, 10.1, 4), smooth('char', 0.34))
        m.box('Marker', (6.6, 23, -2.4), (11.4, 24.4 if whole else 29, 2.4), smooth('green', 0.44) if whole else smooth('valve', 0.56), key='Marker' + look)
    line_ports(bid, 12.4)
    return dict(models=models, icon='Closed', boxes=[((-13, 0, -8.4), (13, 25, 8.4))])


def wall_plate(name, on, sh):
    """The box of a switch on a wall behind it (north): a dark back, a cream plate with two screws."""
    m = Model(f'{name}_{"On" if on else "Off"}', sh)
    m.box('Back', (-6, 8, -16), (6, 24, -14.2), smooth('bakelite', 0.4))
    m.box('Plate', (-5, 9, -14.4), (5, 23, -13), {'back': None, 'front': over(smooth('ceramic', 0.68), lambda c: c.bolts(only=[(c.w // 2, 1), (c.w // 2, c.h - 3)], dv=-0.3)), 'all': smooth('ceramic', 0.68)})
    return m


def wall_switch():
    """The switch of an old hall: one thick bakelite toggle on a cream plate; up = on, then the small window is green."""
    sh, models = sheet('Wall_Switch'), {}
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = wall_plate('Wall_Switch', on, sh)
        m.box('Rose', (-3, 11.6, -13.4), (3, 18, -12), smooth('bakelite', 0.38))
        g = m.group('Toggle', (0, 14.8, -12.8), ('x', -42 if on else 42))
        m.box('Knob', (-1.8, -1.8, 0), (1.8, 1.8, 5.6), smooth('bakelite', 0.5), parent=g, key='Knob')
        m.box('Mark', (-1.2, 19, -13.4), (1.2, 20.6, -12.6), (lambda c: c.fill('lime', 0.62).light()) if on else smooth('char', 0.36), shade='fullbright' if on else 'flat', key='Mark' + look, ao=False)
    return dict(models=models, looks={'Off': {}, 'On': {}}, icon='On')


def wall_button():
    """A thick yellow button in a bakelite collar."""
    sh, models = sheet('Wall_Button'), {}
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = wall_plate('Wall_Button', on, sh)
        m.box('Collar', (-4, 12, -13.4), (4, 20, -11.8), smooth('bakelite', 0.4))
        m.box('Button', (-2.8, 13.2, -12.2), (2.8, 18.8, -11 if on else -9.4), smooth('safety', 0.54), key='Button' + look)
    return dict(models=models, looks={'Off': {}, 'On': {}}, icon='Off')


# how both hang: like the game's paintings and wall torches, on the full face of the block behind them
ON_WALL = {'Material': 'Empty', 'PlacementSettings': {'RotationMode': 'BlockNormal', 'PlaceInEmptyBlocks': True}, 'Support': {'North': [{'FaceType': 'Full'}]}}


def relay():
    """An open contactor: a thick copper coil lies north to south, above it a yellow armature that closes the contact from west to east."""
    bid = 'HyTech_Relay'
    sh, models = sheet('Relay'), {}
    for look, on in (('Open', False), ('Closed', True)):
        m = models[look] = Model('Relay_' + look, sh)
        sole(m, (-13, -13), (13, 13), 4)
        for s, side in ((-1, 'W'), (1, 'E')):                       # the contact: a thick copper post at each end
            m.box('Contact', (9.8 * s - 2, 3.8, -4), (9.8 * s + 2, 21.6, 4), {'bottom': None, 'top': smooth('steel', 0.62), 'all': smooth('copper', 0.42)}, key='Contact' + side)
        for q, side in ((-1, 'N'), (1, 'S')):                       # the coil in its yoke
            a, b = sorted((8.4 * q, 11.2 * q))
            m.box('Cheek', (-6.6, 3.8, a), (6.6, 20, b), smooth('char', 0.46), key='Cheek' + side)
        m.box('Coil', (-5.6, 5, -8.6), (5.6, 18.4, 8.6), {'front': None, 'back': None, 'ends': fins('copper', 0.42, 3, True, 0.16), 'all': fins('copper', 0.42, 3, False, 0.16)})
        m.box('Core', (-2.8, 18.2, -3), (2.8, 21, 3), smooth('steel', 0.46))
        # the armature turns on the west contact; closed it lies on the core and on the east contact
        g = m.group('Armature', (-9.8, 21.8, 0), None if on else ('z', 16))
        m.box('Bar', (-2.4, 0.2, -3), (21.8, 4, 3), smooth('safety', 0.54), parent=g, key='Bar')
        m.box('Bridge', (15, -0.6, -2.4), (21.4, 0.4, 2.4), smooth('steel', 0.62), parent=g, key='Bridge')
        for s in 'WENS':
            terminal(m, s, None, inner=11)
    return dict(models=models, icon='Open', boxes=[((-13, 0, -13), (13, 29, 13))])


def float_switch():
    """A square float chamber on a pipe flange with a tall window; the float lifts the thick yellow rod out of the dark head."""
    bid = 'HyTech_Float_Switch'
    sh, models = sheet('Float_Switch'), {}
    for look, on in (('Open', False), ('Closed', True)):
        m = models[look] = Model('Float_Switch_' + look, sh)
        flange(m, 'D', neck=0)
        m.box('Chamber', (-7.4, 3.8, -7.4), (7.4, 20.2, 7.4), smooth('iron', 0.5))
        m.box('Head', (-9, 20, -9), (9, 25.4, 9), smooth('char', 0.42))

        def window(c, on=on):
            c.fill('char', 0.14)
            c.worn = None
            y = round(c.h * (0.3 if on else 0.68))
            c.fill('water', 0.56, (0, y, c.w, c.h)).fill('water', 0.74, (0, y, c.w, 1))
            c.fill('safety', 0.58, (1, y - 2, c.w - 2, 4)).fill('safety', 0.72, (1, y - 2, c.w - 2, 1))
        for side in 'SN':
            p = Panel(m, bid, side, (0, 12, 7.4 if side == 'S' else -7.4), 'Sight')
            p.box('Frame', (-4.6, -7, -0.6), (4.6, 7, 1.5), smooth('char', 0.4))
            p.box('Glass', (-3, -5.4, 1.1), (3, 5.4, 1.9), {'front': window, 'back': None, 'all': smooth('char', 0.3)}, key='Window' + look)
        q = Panel(m, bid, 'S', (0, 22.7, 9), 'HeadFront')
        pilot(q, 0, 0, 'green', on, r=1.3)
        m.box('Rod', (-2.2, 25.2, -2.2), (2.2, 31.4 if on else 27, 2.2), smooth('safety', 0.54), key='Rod' + look)    # as far out as the float has risen
    for s in 'WE':
        port(bid, s, 'wire', inner=7.2)
    return dict(models=models, icon='Closed', boxes=[((-10, 0, -10.6), (10, 29, 10.6))])


def diode():
    """The component itself, large, on two porcelain feet: a black body with a white arrow that points where current goes, and the white
    ring at the end where it leaves."""
    m = Model('Diode', sheet('Diode'))
    sole(m, (-13, -8.4), (13, 8.4))
    feet(m, 8.4)

    def sign(c):
        """The triangle whose tip touches a bar, pointing east; from the back east is on the left."""
        smooth('bakelite', 0.4)(c)
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        if c.face == 'back':
            xx = c.w - xx
        y, x = np.abs(yy - c.h / 2), xx - (c.w * 0.4)
        k = (x > -5) & (x < 2.4) & (y < (2.9 - x) * 0.72) | (x >= 2.4) & (x < 4.4) & (y < 5.4)
        c.r[k], c.v[k] = RAMP_IDS['white'], 0.8
    m.box('Body', (-9.6, 8.6, -7.6), (9.6, 24, 7.6), {'ends': smooth('bakelite', 0.4), 'bottom': smooth('bakelite', 0.36), 'all': sign})
    m.box('Band', (4.4, 8.2, -8), (8.4, 24.4, 8), smooth('white', 0.7))
    for s in (-1, 1):
        a, b = sorted((9.2 * s, 12 * s))
        m.box('Cap', (a, 11, -5), (b, 21, 5), smooth('steel', 0.52), key=f'Cap{s}')
    terminal(m, 'W', 'plus', inner=11.8)
    terminal(m, 'E', 'minus', inner=11.8)
    return dict(models=m, boxes=hull(((-13, 0, -8.4), (13, 24.4, 8.4)), WIRES))


def ground():
    """A thick copper rod driven into a plinth that shows the earth sign on every side, on it a heavy steel clamp for the wires."""
    bid = 'HyTech_Ground'
    m = Model('Ground', sheet('Ground'))

    def sign(c):
        smooth('green', 0.42)(c)
        x = c.w // 2
        c.fill('white', 0.84, (x - 1, 1, 2, 2))
        for i, n in enumerate((6, 4, 2)):
            c.fill('white', 0.84, (x - n, 3 + 2 * i, 2 * n, 1))
    m.box('Base', (-12, 0, -12), (12, 3.4, 12), {'top': over(smooth('char', 0.42), lambda c: c.bolts(2)), 'all': smooth('char', 0.42)})
    m.box('Plinth', (-8, 3.2, -8), (8, 12, 8), {'side': sign, 'all': smooth('green', 0.4)})
    m.box('Rod', (-3, 11.8, -3), (3, 26.4, 3), smooth('copper', 0.44))
    m.box('Head', (-4, 25, -4), (4, 28.4, 4), smooth('steel', 0.5))
    m.box('Clamp', (-5.4, 12.6, -5.4), (5.4, 19.4, 5.4), over(smooth('steel', 0.5), lambda c: c.seam(y=c.h // 2) if c.h < 9 else None))
    m.box('ClampX', (-7.2, 13.8, -2.6), (7.2, 18.2, 2.6), smooth('steel', 0.58))
    m.box('ClampZ', (-2.6, 13.9, -7.2), (2.6, 18.1, 7.2), smooth('steel', 0.58))
    for s in 'WENS':
        port(bid, s, 'wire', inner=7)
    port(bid, 'U', 'wire', inner=12)
    return dict(models=m, boxes=[((-12, 0, -12), (12, 28.4, 12))])


def resistor():
    """The component itself, large: a porcelain body, thick at its ends, with the coloured rings of its value; the value in front."""
    bid = 'HyTech_Resistor'
    sh, models = sheet('Resistor'), {}
    code = {'black': ('bakelite', 0.3), 'brown': ('wood', 0.42), 'red': ('valve', 0.52), 'gold': ('gold', 0.56)}
    for look, label, rings in (('R10', '10 Ω', 'brown black black'), ('R100', '100 Ω', 'brown black brown'), ('R1000', '1000 Ω', 'brown black red'), ('R1', '1 Ω', 'brown black gold')):
        m = models[look] = Model('Resistor_' + look, sh)
        sole(m, (-12.4, -9), (12.4, 9))
        m.box('Waist', (-5, 11.6, -5.6), (5, 23, 5.6), smooth('ceramic', 0.62))
        for s in (-1, 1):
            a, b = sorted((9.6 * s, 12.4 * s))
            m.box('Cap', (a, 12, -5), (b, 22, 5), smooth('steel', 0.5), key=f'Cap{s}')
            a, b = sorted((4 * s, 10 * s))
            m.box('Bulge', (a, 9.4, -7.8), (b, 25.2, 7.8), smooth('ceramic', 0.62), key=f'Bulge{s}')
            m.box('Leg', (7 * s - 1.8, 3.2, -4), (7 * s + 1.8, 9.6, 4), smooth('char', 0.44), key=f'Leg{s}')
        for i, ((r, a, b), n) in enumerate(zip(((8.3, -8.4, -5.6), (6.2, -3.3, -0.7), (6.2, 0.7, 3.3)), rings.split())):
            m.box('Ring', (a, 17.3 - r, -r), (b, 17.3 + r, r), smooth(*code[n]), key=f'Ring{n}{i}')

        def value(c, label=label):
            c.fill('white', 0.74).edge(0.08, 0.1)
            c.worn = None
            centred(c, label.replace(' ', ''), (c.h - 5) / 2, 'char', 0.16)
        m.box('Desk', (-12, 3.2, 3.6), (12, 6.4, 8.6), {'bottom': None, 'all': smooth('char', 0.36)})
        g = m.group('Slant', (0, 5.6, 8.4), ('x', -28))
        m.box('Value', (-12, -2.4, -1), (12, 5.6, 0.8), {'front': value, 'all': smooth('char', 0.4)}, parent=g, key='Value' + look)
    for s in 'WE':
        port(bid, s, 'wire', inner=12.2)
    arm(bid, 'N', 'cable', 3.4, 9)
    return dict(models=models, icon='R10', boxes=[((-12.4, 0, -9.2), (12.4, 26, 10))])


# ==================================================================== loads
def siren():
    """A motor siren: a stout motor behind a square red horn that opens in steps; the lamp on top turns while it howls."""
    bid = 'HyTech_Siren'
    sh, models = sheet('Siren'), {}

    def rotor(c):
        """The vanes one sees at the bottom of the horn."""
        c.fill('char', 0.1)
        c.worn = None
        for k in range(2, c.w - 2, 4):
            c.fill('char', 0.3, (k, 2, 2, c.h - 4))
        c.disc(c.w / 2, c.h / 2, 2.6, 'steel', 0.5)
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Siren_' + look, sh)
        sole(m, (-9, -11), (9, 8))
        m.box('Pedestal', (-4.6, 3.2, -7), (4.6, 8, 3), {'top': None, 'all': smooth('char', 0.42)})
        m.box('Motor', (-7, 7.4, -10.6), (7, 21, 0), {'front': None, 'back': over(smooth('char', 0.44), lambda c: c.slots((3, 3, c.w - 6, c.h - 6), 3)), 'all': fins('char', 0.46, 3, False, 0.14)})
        g = m.group('Horn', (0, 14.2, -1))
        m.box('Throat', (-6, -5.8, 0), (6, 5.8, 4), smooth('valve', 0.46), parent=g)
        m.box('Bell', (-8, -7.8, 3.6), (8, 7.8, 8), {'front': rotor, 'all': smooth('valve', 0.5)}, parent=g)
        for i, (lo, hi) in enumerate((((-10.6, 7, 7), (10.6, 10.4, 13)), ((-10.6, -10.4, 7), (10.6, -7, 13)), ((-10.5, -7.2, 7.1), (-7.1, 7.2, 12.9)), ((7.1, -7.2, 7.1), (10.5, 7.2, 12.9)))):
            m.box('Mouth', lo, hi, {'all': smooth('valve', 0.54)} if i < 2 else {'top': None, 'bottom': None, 'all': smooth('valve', 0.54)}, parent=g, key=f'Mouth{i}')
        m.box('Seat', (-5.4, 20.8, -10), (5.4, 23.4, 0.4), smooth('char', 0.42))
        glow = lambda v: lambda c: c.fill('alarm', v).light()
        b = m.group('Beacon', (0, 26, -4.8))
        m.box('Lens', (-3.4, -2.8, -3.4), (3.4, 3, 3.4), {'front': glow(0.8), 'back': glow(0.8), 'all': glow(0.5)} if on else smooth('valve', 0.4), parent=b, shade='fullbright' if on else 'flat', key='Lens' + look)
        m.box('LensCap', (-4.8, 28.8, -9.6), (4.8, 31, 0), smooth('char', 0.44))
    for s in 'WE':
        port(bid, s, 'wire', inner=7)
    port(bid, 'N', 'cable', inner=10.4)
    a = spin('Beacon', 'y', 1, 60)
    keys = [{'time': t, 'delta': {'x': 0, 'y': 0, 'z': 0.3 * (i % 2)}, 'interpolationType': 'smooth'} for i, t in enumerate(range(0, 61, 3))]
    a['nodeAnimations']['Horn'] = {**a['nodeAnimations']['Beacon'], 'orientation': [], 'position': keys}
    anim = Animation(f'{DIR}Siren/Siren_On.blockyanim', a)
    return dict(models=models, looks={'On': {'anim': anim, 'sound': IDS['SFX_SIREN'], 'light': '#d32'}}, boxes=[((-10.6, 0, -11), (10.6, 31, 12.4))])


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
    """The coil of a high-voltage laboratory: a beige supply cabinet in a dark frame, on it the thick copper primary, a tall wound
    column, and high above the great ring of steel from which the lightning strikes."""
    bid = 'HyTech_Tesla_Coil'
    sh = sheet('Tesla_Coil')
    models, flashes = {}, []
    for look, on in (('Off', False), ('On', True)):
        m = models[look] = Model('Tesla_Coil_' + look, sh)
        m.box('Sole', (-13.4, 0, -13.4), (13.4, 4, 13.4), smooth('char', 0.36))
        m.box('Cabinet', (-11, 3.8, -11), (11, 23, 11), enamel('beige', 0.58))
        for i, (x, z) in enumerate(((-1, -1), (1, -1), (1, 1), (-1, 1))):
            m.box('Post', (min(8.6 * x, 12.6 * x), 3.8, min(8.6 * z, 12.6 * z)), (max(8.6 * x, 12.6 * x), 23, max(8.6 * z, 12.6 * z)), smooth('char', 0.44), key=f'Post{i}')
        m.box('Top', (-13.4, 22.8, -13.4), (13.4, 27, 13.4), smooth('char', 0.46))
        warning(m, (0, 13.4, 11), 15)
        for s in 'WEN':
            port(bid, s, 'cable' if s == 'N' else 'wire', inner=11)
        blank(m, 'N', 11, 5.6)
        # the primary: a few thick turns of copper
        drum(m, 'Primary', 'y', (0, 0, 0), 11, 26.8, 38, paint=fins('copper', 0.42, 4, False, 0.2), cap=disc('copper', 0.4, (0.7,)))
        m.box('Foot', (-6.6, 37.6, -6.6), (6.6, 41.4, 6.6), smooth('ceramic', 0.64))
        drum(m, 'Column', 'y', (0, 0, 0), 5, 41, 74, paint=fins('copper', 0.38, 2, False, 0.08), cap=disc('ceramic', 0.6))
        m.box('Neck', (-6.6, 73, -6.6), (6.6, 77.8, 6.6), smooth('ceramic', 0.66))
        drum(m, 'TorusIn', 'y', (0, 0, 0), 11.4, 77.6, 90.4, ramp='steel', v=0.56, cap=disc('steel', 0.6, (0.45,)))
        drum(m, 'Torus', 'y', (0, 0, 0), 15, 80, 88, ramp='steel', v=0.6, cap=disc('steel', 0.62), n=12)
        m.box('Tip', (-1.8, 90.2, -1.8), (1.8, 94, 1.8), smooth('brass', 0.52))
        if on:
            for i, (yaw, pts) in enumerate((
                    (40, [(13.5, 80), (10.5, 71), (13.5, 63), (9.5, 54), (13, 46), (12.4, 37)]),
                    (165, [(13, 80), (15, 70), (10, 62), (13.5, 52), (11, 44), (12.4, 37)]),
                    (280, [(13.5, 80), (10, 71), (12.5, 62), (9, 53), (14, 45), (12.4, 37)]),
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


def lens(stage):
    """The glass of a searchlight: brightest in the middle, with the steps of its lens."""
    base = glass(stage, fall=0)

    def f(c):
        base(c)
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        d = np.maximum(np.abs(xx - c.w / 2), np.abs(yy - c.h / 2))
        lit = 1 <= stage <= 5
        c.v += 0.05 - (0.17 if lit else 0.12) * (d / (c.w / 2)) ** 2
        c.v[(d > 2.5) & (d % 3 < 1)] -= 0.05
    return f


def foot_plate(m, r=10.6, y=4):
    """The square foot of a lamp; what comes out of the floor goes in under it."""
    m.box('Foot', (-r, 0, -r), (r, y, r), {'bottom': under, 'top': over(smooth('char', 0.44), lambda c: c.bolts(2)), 'all': smooth('char', 0.42)})


def bulb(name, tint='white', ramp='glow'):
    """A lamp in its porcelain holder: dark foot, brass thread, a large pear of frosted glass."""
    sh, models = sheet(name, 'Bulb'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model(f'{name}_{stage}', sh)
        foot_plate(m)
        g, rim, top = (glass(s, tint, ramp, dv=v) for v in (0, -0.1, -0.2))
        m.box('Holder', (-5.8, 3.8, -5.8), (5.8, 9, 5.8), smooth('ceramic', 0.64))
        m.box('Thread', (-4, 8.8, -4), (4, 12, 4), fins('brass', 0.5, 2, False, 0.14))
        m.box('Low', (-5.6, 11.8, -5.6), (5.6, 15, 5.6), rim, shade=shade(s), key='Low' + stage)
        drum(m, 'Glass', 'y', (0, 0, 0), 8.4, 14.8, 26, paint=g, cap=top, shade=shade(s), key='Glass' + stage)
        m.box('High', (-5.6, 25.8, -5.6), (5.6, 28.8, 5.6), {'top': g, 'all': rim}, shade=shade(s), key='High' + stage)
    lamp_ports('HyTech_' + name, 4, 10.8)
    return models


BULB_BOXES = [((-11, 0, -11), (11, 29, 11))]


def lamp_mains():
    """The lantern of a turbine hall: a block of light between four dark posts under a wide cream hat."""
    bid = 'HyTech_Lamp_Mains'
    sh, models = sheet('Lamp_Mains'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Lamp_Mains_' + stage, sh)
        foot_plate(m)
        m.box('Seat', (-8.4, 3.8, -8.4), (8.4, 7.4, 8.4), smooth('char', 0.48))
        m.box('Glass', (-6.6, 7.2, -6.6), (6.6, 23.2, 6.6), {'top': None, 'bottom': None, 'all': glass(s)}, shade=shade(s), key='Glass' + stage)
        for i, (x, z) in enumerate(((-1, -1), (1, -1), (1, 1), (-1, 1))):
            m.box('Post', (min(5.4 * x, 7.6 * x), 7.2, min(5.4 * z, 7.6 * z)), (max(5.4 * x, 7.6 * x), 23.2, max(5.4 * z, 7.6 * z)), smooth('char', 0.44), key=f'Post{i}')
        m.box('Hat', (-12.4, 23, -12.4), (12.4, 26.2, 12.4), {'bottom': glass(s, dv=-0.12), 'all': smooth('beige', 0.6)}, key='Hat' + stage)
        m.box('HatTop', (-7.4, 26, -7.4), (7.4, 29.4, 7.4), smooth('char', 0.46))
    lamp_ports(bid, 4, 10.8)
    return dict(lamp_looks(models, (15, 15, 13)), boxes=[((-12.4, 0, -12.4), (12.4, 29.4, 12.4))])


def street_lamp():
    """A square mast on a plain foot, on top a block of light under a flat hat. Four blocks tall."""
    bid = 'HyTech_Street_Lamp'
    sh, models = sheet('Street_Lamp'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Street_Lamp_' + stage, sh)
        m.box('Plate', (-9, 0, -9), (9, 3, 9), {'bottom': under, 'all': over(smooth('char', 0.42), lambda c: c.bolts(2))})
        m.box('Foot', (-6, 2.8, -6), (6, 22, 6), over(smooth('char', 0.48), lambda c: c.panel((3, 3, c.w - 3, c.h - 4), depth=0.08) if c.face == 'front' else None))
        m.box('Mast', (-3, 21.8, -3), (3, 100, 3), smooth('char', 0.46))
        m.box('Tray', (-7, 99, -7), (7, 102, 7), smooth('char', 0.5))
        m.box('Glass', (-6, 101.8, -6), (6, 118.2, 6), glass(s), shade=shade(s), key=f'Glass{stage}')
        m.box('Hat', (-9, 118, -9), (9, 122, 9), {'bottom': glass(s, dv=-0.12), 'all': smooth('char', 0.5)}, key=f'Hat{stage}')
        m.box('HatTop', (-5, 121.8, -5), (5, 124.6, 5), smooth('char', 0.54))
    lamp_ports(bid, 5, 5, '')
    return dict(lamp_looks(models, (15, 15, 13)), size=(1, 4, 1), heavy=True, boxes=[((-9, 0, -9), (9, 124, 9))])


def floodlight():
    """A searchlight: a stout square head with a deep dark rim around its lens, nodding in a thick fork."""
    bid = 'HyTech_Floodlight'
    sh, models = sheet('Floodlight'), {}
    for s, stage in enumerate(STAGES):
        m = models[stage] = Model('Floodlight_' + stage, sh)
        foot_plate(m, 11.4)
        m.box('Fork', (-14.4, 3.8, -4), (14.4, 7.4, 4), smooth('char', 0.46))
        for q in (-1, 1):
            a, b = sorted((11.4 * q, 14.3 * q))
            m.box('Arm', (a, 7.2, -3.4), (b, 21.8, 3.4), smooth('char', 0.46), key=f'Arm{q}')
        g = m.group('Head', (0, 18.4, 0), ('x', -14))
        m.box('Case', (-9, -8.4, -6), (9, 8.4, 6.6), enamel('beige', 0.58), parent=g)
        m.box('Back', (-6.4, -6, -10), (6.4, 6, -5.8), {'front': None, 'all': fins('char', 0.42, 3, False, 0.18)}, parent=g)
        m.box('Lens', (-8, -7.6, 6.4), (8, 7.6, 8), {'back': None, 'all': lens(s)}, parent=g, shade=shade(s), key='Lens' + stage)
        for i, (lo, hi) in enumerate((((-10.6, 7.4, 4.4), (10.6, 10.4, 10.4)), ((-10.6, -10.4, 4.4), (10.6, -7.4, 10.4)), ((-10.5, -7.6, 4.5), (-7.7, 7.6, 10.3)), ((7.7, -7.6, 4.5), (10.5, 7.6, 10.3)))):
            m.box('Rim', lo, hi, smooth('char', 0.42) if i < 2 else {'top': None, 'bottom': None, 'all': smooth('char', 0.42)}, parent=g, key=f'Rim{i}')
        m.box('Pivot', (-15, 16.4, -2), (15, 20.4, 2), smooth('steel', 0.5))
    lamp_ports(bid, 4, 13, 'N')
    return dict(lamp_looks(models, (15, 15, 14)), boxes=[((-15, 0, -11.4), (15, 30, 11.8))])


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
    device('HyTech_Breaker', 'Breaker', 'Circuit Breaker',
           'Opens the circuit when more than 16 amps flow. Its lamp is green while it is closed, red when it has opened. Use it to close it again, or to open it by hand.',
           recipe=[(COPPER, 1), (IRON, 2)], **breaker())
    device('HyTech_Rcd', 'Rcd', 'Residual Current Device',
           'Opens its cable when current leaks away, for example through somebody touching a wire. Its lamp is green while it is closed, red when it has opened. Use it to close or open it.',
           recipe=[(COPPER, 2), (IRON, 1), (COIL, 1)], **rcd())
    device('HyTech_Switch', 'Switch', 'Switch', 'Use it to switch the current on or off. Lever up: on.',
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
