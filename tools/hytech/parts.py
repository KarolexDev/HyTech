"""Shared parts of the look (see STYLE.md): pipe flanges, cable sockets, wire terminals, cylinders, and everything on an
operating place (Panel): dials, signal lamps, switches, knobs, name plates, grilles."""
import math

import numpy as np

from . import dials
from .emit import Animation
from .kit import spin
from .letters import centred, width
from .paint import RAMP_IDS, enamel, fins, over, plate, shell, smooth

VEC = {'W': (-1, 0, 0), 'E': (1, 0, 0), 'N': (0, 0, -1), 'S': (0, 0, 1), 'U': (0, 1, 0), 'D': (0, -1, 0)}
FACE = {'W': 'left', 'E': 'right', 'N': 'back', 'S': 'front', 'U': 'top', 'D': 'bottom'}
OPP = {'W': 'E', 'E': 'W', 'N': 'S', 'S': 'N', 'U': 'D', 'D': 'U'}
AXIS = {'W': 0, 'E': 0, 'U': 1, 'D': 1, 'N': 2, 'S': 2}
# conductor colours, the same everywhere: plus / L1, L2, L3, minus / neutral
WIRE = {'L1': 'valve', 'L2': 'yellow', 'L3': 'green', 'N': 'blue', 'plus': 'valve', 'minus': 'blue'}
# the pins on the 10 x 10 face of a cable socket, per number of conductors: left and top pixel (cables.py mirrors them)
PINS = {1: [(4, 4)], 2: [(3, 4), (6, 4)], 3: [(3, 3), (6, 3), (4, 6)], 4: [(3, 3), (6, 3), (3, 6), (6, 6)]}


def out(side, d0, d1, a, b=None, at=(0, 16, 0)):
    """Corners of a box that spans d0..d1 outwards from `at` along `side`, a (and b) half as wide across."""
    b = a if b is None else b
    k, s = AXIS[side], 1 if VEC[side][AXIS[side]] > 0 else -1
    half = [a, b, a] if k != 1 else [a, 0, b]
    lo, hi = [], []
    for i in range(3):
        if i == k:
            p, q = sorted((at[i] + s * d0, at[i] + s * d1))
        else:
            p, q = at[i] - half[i], at[i] + half[i]
        lo.append(p)
        hi.append(q)
    return tuple(lo), tuple(hi)


def _his(d, w, h, face=None, large=False):
    """A painter with the friend's own texels: a face of the flange on side d."""
    def f(c):
        from . import pipes
        n = face or c.face
        c.worn = None
        c.picture(pipes.mouth(pipes.kind_of(n)) if large else pipes.his_flange(d, c.w, c.h, n))
    return f


def _flange(m, side, at, half, large, key):
    paint = {f: _his(side, 0, 0, large=large and f in (FACE[side], FACE[OPP[side]])) for f in ('front', 'back', 'left', 'right', 'top', 'bottom')}
    m.box(f'Flange_{side}', *out(side, 12, 16, half, at=at), paint, key=key + side)


def big_flange(m, side, at=(0, 16, 0)):
    """The water port of a large machine: 31 x 31 x 4 like the large pipe's (28 thick), at the cell centred at `at`."""
    _flange(m, side, at, 15.5, True, 'BigFlange_')


def flange(m, side, at=(0, 16, 0), neck=0, thin=False):
    """A water port at the cell centred at `at`: the friend's flange, 18 x 18 x 4, plus a 14 x 14 neck `neck` long inwards."""
    _flange(m, side, at, 9, False, 'Flange_')
    if neck:
        def skin(c):
            from . import pipes
            along = side in 'WE' or c.face in ('left', 'right') and side in 'NS'
            strip = pipes.STRIPS[pipes.kind_of(c.face)][0 if along else 1]
            c.picture(pipes.fit(strip, c.w, c.h))
        m.box(f'Neck_{side}', *out(side, 12 - neck, 12, 7, at=at), {FACE[side]: None, FACE[OPP[side]]: None, 'all': skin}, key=f'Neck_{side}_{neck}')


def port(block, side, kind, inner=11, at=(0, 16, 0), colours=('L1', 'N'), pole=None):
    """A connection that shows only while something is connected on this side of the cell centred at `at`: kind 'pipe' (flange and
    neck), 'cable' (socket) or 'wire' (insulator and stud). It reaches from `inner` to the cell's face. For small devices; machines
    whose sides mean different things keep their flanges and sockets."""
    name = f'{kind}_{inner:g}_' + ('_'.join(colours) if kind == 'cable' else pole or '')

    def draw(m):
        def box(n, z0, z1, a, front, sides, dense=0.5):
            m.box(n, (-2 * a, -2 * a, 2 * z0), (2 * a, 2 * a, 2 * z1), {'front': front, 'back': None, 'all': sides}, shade='flat', dense=dense, ao=False)
        if kind == 'pipe':
            def skin(c):
                from . import pipes
                c.picture(pipes.fit(pipes.STRIPS[pipes.kind_of(c.face)][0 if c.face in ('left', 'right') else 1], c.w, c.h))
            m.box('Flange', (-18, -18, 24), (18, 18, 32), {f: _his('U' if side == 'U' else 'S', 0, 0, {'front': 'top', 'back': 'bottom', 'top': 'back', 'bottom': 'front'}.get(f, f) if side == 'U' else f) for f in FACE.values()}, dense=0.5, ao=False)
            if inner < 12:
                box('Neck', inner, 12, 7, None, skin)
        elif kind == 'cable':
            box('Socket', inner, 16, 5, _pins(colours), smooth('char', 0.42))
        else:
            box('Insulator', inner, 14, 3.4, smooth(WIRE.get(pole, 'char'), 0.55), smooth(WIRE.get(pole, 'char'), 0.5), 1)
            box('Stud', 14, 16, 1.8, smooth('steel', 0.66), smooth('steel', 0.6), 1)
    dials.fitting(block, side, at, name.rstrip('_') + ('_Up' if side == 'U' and kind == 'pipe' else ''), draw)


def lead(block, side, kind, name, path, at=(0, 16, 0), pole=None, colours=('L1', 'N')):
    """A loose cable that shows only while a 'wire' or 'cable' is connected on this side of the cell centred at `at`: it runs through the
    points of `path` (block units) and ends in a plug at the cell's face. pole: the colour of a wire. name: one per block and place."""
    d = np.array(VEC[side], float)
    a = math.atan2(d[0], d[2])
    turn = np.array([[math.cos(a), 0, -math.sin(a)], [0, 1, 0], [math.sin(a), 0, math.cos(a)]])        # block to model: +z leads out of the block
    r, plug = (1.4, 2.6) if kind == 'wire' else (2, 5)
    pts = [2 * turn @ (np.array(p, float) - at) for p in [*path, np.array(at) + 13.6 * d]]
    ramp = WIRE.get(pole, 'char')

    def draw(m):
        for i, (p, q) in enumerate(zip(pts, pts[1:])):
            v = q - p
            n, w = np.linalg.norm(v), 2 * r - 0.08 * i                      # all differ a little, so that no two faces share a plane
            c, half = (p + q) / 2, n / 2 + 2 * r + 0.12 + 0.08 * i
            m.box('Lead', c - (w, w, half), c + (w, w, half), smooth(ramp, 0.5 if pole else 0.34), rot=[('x', -math.degrees(math.asin(v[1] / n))), ('y', math.degrees(math.atan2(v[0], v[2])))],
                  key=f'Lead{i}', dense=0.5, ao=False)
        k = 2 * plug
        m.box('Plug', (-k, -k, 26), (k, k, 32), {'front': _pins(colours) if kind == 'cable' else smooth('steel', 0.6), 'all': smooth('char', 0.42)}, dense=0.5, ao=False)
    dials.fitting(block, side, at, f'{kind}_Lead_{name}', draw)


def _pins(colours):
    def face(c):
        smooth('char', 0.45)(c)
        c.fill('char', 0.08, (2, 2, c.w - 4, c.h - 4))
        n = len(colours)
        for (x, y), k in zip(PINS[n], colours):
            c.fill(WIRE[k], 0.62, (x, y, 2 if n < 3 else 1, 2 if n < 3 else 1))
    return face


def cable_socket(m, side, at=(0, 16, 0), inner=10, colours=('L1', 'N')):
    """A cable port: dark collar with a ring of coloured pins, one per conductor. It reaches from `inner` to the cell's face."""
    m.box(f'Socket_{side}', *out(side, inner, 16, 5, at=at), {FACE[side]: _pins(colours), FACE[OPP[side]]: None, 'all': smooth('char', 0.42)},
          key='Socket_' + side + '_'.join(colours) + str(inner))


def outlet(m, block, side, at=(0, 16, 0), inner=10, colours=('L1', 'N')):
    """A cable entry of a machine with several equal ones: a small cover plate on the wall, `inner` from the middle of the cell; its
    socket appears only while a cable is connected there."""
    m.box(f'Cover_{side}', *out(side, inner - 1, inner + 0.7, 5.6, at=at), {FACE[side]: over(smooth('char', 0.42), lambda c: c.disc(c.w / 2, c.h / 2, 0.33 * c.w, 'char', 0.3).disc(c.w / 2, c.h / 2, 0.24 * c.w, 'char', 0.12)), FACE[OPP[side]]: None,
          'all': smooth('char', 0.36)}, key='Cover', dense=2)
    port(block, side, 'cable', inner, at, colours)


def terminal(m, side, pole, at=(0, 16, 0), inner=11):
    """A wire port: a steel stud in an insulator of the pole's colour ('plus', 'minus', 'L1', ... or None: grey)."""
    m.box(f'Insulator_{side}', *out(side, inner, 14, 4, at=at), smooth(WIRE.get(pole, 'char'), 0.55), key=f'Insulator_{side}_{pole}_{inner}')
    m.box(f'Stud_{side}', *out(side, 14, 16, 2, at=at), smooth('steel', 0.6), key='Stud_' + side)


def disc(ramp='iron', v=0.5, rings=(), rivets=0, dish=0.05):
    """The end of a cylinder. Its facets lie across each other, so everything on it depends only on the distance to the middle:
    a rubbed rim, a soft dish, seams at `rings` (parts of the radius)."""
    def f(c):
        c.fill(ramp, v)
        c.worn = None
        long = max(c.w, c.h) / 2
        yy, xx = np.mgrid[0:c.h, 0:c.w] + 0.5
        d = np.hypot(xx - c.w / 2, yy - c.h / 2) / long
        c.v += dish * (0.5 - d)
        c.v[d > 1 - 1.2 / long] += 0.07
        for q in rings:
            c.v[np.abs(d - q) < 0.55 / long] -= 0.13
            c.v[np.abs(d - q - 1.05 / long) < 0.55 / long] += 0.06
    return f


def cylinder(m, name, axis, centre, r, d0, d1, paint=None, cap=None, n=8, parent=None, ramp='iron', v=0.5):
    """A round body with n = 8 or 12 facets along axis 'x', 'y' or 'z', from d0 to d1 (absolute on that axis).
    r is the distance to the flat facets. paint: facet material (default shell, running along the axis); cap: the ends."""
    w = r * math.tan(math.pi / n)
    k = 'xyz'.index(axis)
    vertical = axis == 'y'
    paint = paint or shell(ramp, v, vertical=vertical)
    cap = cap or disc(ramp, v)
    half = {'x': (0, r, w), 'y': (w, 0, r), 'z': (w, r, 0)}[axis]
    faces = {'x': ('top', 'bottom', 'left', 'right'), 'y': ('front', 'back', 'top', 'bottom'), 'z': ('top', 'bottom', 'front', 'back')}[axis]
    for i in range(n // 2):
        lo, hi = [c - h for c, h in zip(centre, half)], [c + h for c, h in zip(centre, half)]
        lo[k], hi[k] = d0 + 0.04 * i, d1 - 0.04 * i
        paints = {f: None for f in ('front', 'back', 'left', 'right', 'top', 'bottom')}
        paints.update({faces[0]: paint, faces[1]: paint, faces[2]: cap, faces[3]: cap})
        # double: the ends lie one behind the other by 0.04, and beside each step one would look into the next slab
        m.box(name, lo, hi, paints, rot=(axis, 360 / n * i), parent=parent, key=f'{name}_{i}').double = True


def lamp(m, lo, hi, ramp, on=True, parent=None):
    """The one status light of a machine."""
    from .paint import light
    m.box('Status', lo, hi, light(ramp, 0.8) if on else smooth('char', 0.35), shade='fullbright' if on else 'flat', key='Status_' + (ramp if on else 'off'), parent=parent)


def spinning(path, node, axis, turns=1, sounds=None):
    """The looks of a machine whose speed the server sets: all with one model and one animation, a turn per second at speed 1.
    Off is the same animation standing still, so that nothing jumps when it starts or stops."""
    a = Animation(path, spin(node, axis, turns))
    return {'Off': {'anim': a, 'speed': 0.0}, **{k: {'anim': a, 'speed': 1.0, **({'sound': (sounds or {}).get(k)} if sounds else {})} for k in ('Slow', 'Normal', 'Fast')}}


def warning(m, at, size, side='front'):
    """The high-voltage sign: a yellow triangle with a dark rim and a bolt. at: the middle of its back, on a south wall."""
    h = round(size * 0.88)
    bolt = [(0.59, 0.27), (0.36, 0.63), (0.48, 0.63), (0.41, 0.89), (0.65, 0.53), (0.53, 0.53), (0.64, 0.27)]  # in the triangle's box

    def f(c):
        c.fill('safety', 0.62)
        n = 4                                                       # samples per pixel and direction, for soft slanted edges
        yy, xx = (np.mgrid[0:c.h * n, 0:c.w * n] + 0.5) / n
        d = (yy - np.abs(xx - c.w / 2) * 2 * c.h / c.w) * 0.49      # distance from the slanted sides
        inside = np.zeros(d.shape, bool)
        for (x0, y0), (x1, y1) in zip(bolt, bolt[1:] + bolt[:1]):
            px, py = xx / c.w, yy / c.h
            inside ^= ((y0 > py) != (y1 > py)) & (px < x0 + (py - y0) * (x1 - x0) / ((y1 - y0) or 1))
        dark = ((d < 2.2) | (yy > c.h - 2) | inside).reshape(c.h, n, c.w, n).mean((1, 3))
        c.r[dark > 0.5], c.v[dark > 0.5] = RAMP_IDS['char'], 0.16
        c.v[dark <= 0.5] -= 0.3 * dark[dark <= 0.5]
        c.a[(d < 0).reshape(c.h, n, c.w, n).mean((1, 3)) > 0.5] = 0
    x, y, z = at
    m.box('Warning', (x - size / 2, y - h / 2, z), (x + size / 2, y + h / 2, z + 0.6), {side: f, 'all': None}, key=f'Warning{size}', dense=2).double = True


def hull(*boxes):
    """One hitbox around all of these. A machine has one box, or two stacked ones without a gap: the game lets a player
    climb onto the outline of all boxes together, so every ledge below that outline is one to fall onto."""
    return [(tuple(min(b[0][i] for b in boxes) for i in range(3)), tuple(max(b[1][i] for b in boxes) for i in range(3)))]


# ==================================================================== operating places
class Panel:
    """What stands on one wall. Coordinates are those of someone who looks at it: x to the right, y up, z towards them, from
    `at` (in the block's units) on. side: W E N S U or an angle, see dials.facing. dial() and lamp() move by themselves: `block` is the id their values come from.

        p = Panel(m, 'HyTech_Battery_Large', 'S', (0, 40, 15))
        p.box('Desk', (-12, -6, 0), (12, 6, 2), enamel())
        p.dial(-6, 1, 4, 'volts', 60, 'V', z=2)
        p.lamp(6, 2, 'green', 'running', z=2)
        p.text(0, -4, 'BATTERY', z=2)"""

    def __init__(self, m, block, side, at, name='Panel'):
        self.m, self.block, self.side, self.at, self.name = m, block, side, tuple(at), f'{name}_{side}'
        self.g = m.group(self.name, at, rot=dials.facing(side)[0])

    def world(self, x, y, z):
        a, b, c = self.at
        if self.side == 'U':
            return a + x, b + z, c - y
        w = math.radians(dials.facing(self.side)[2] or 0)
        return a + x * math.cos(w) + z * math.sin(w), b + y, c - x * math.sin(w) + z * math.cos(w)

    def box(self, name, lo, hi, paint, **kw):
        return self.m.box(f'{self.name}_{name}', lo, hi, paint, parent=self.g, **kw)

    def round(self, name, x, y, r, z0, z1, ramp='char', v=0.4, cap=None, n=8):
        cylinder(self.m, f'{self.name}_{name}', 'z', (x, y, 0), r, z0, z1, paint=smooth(ramp, v), cap=cap or smooth(ramp, v + 0.04), n=n, parent=self.g)

    def dial(self, x, y, r, key, top, label='', z=0, **kw):
        """A round instrument whose needle shows `key`; see dials.instrument."""
        dials.instrument(self.m, self.block, self.world(x, y, z), self.side, r, key, top, label, **kw)

    def lamp(self, x, y, colour, key='running', lo=0.5, hi=None, r=1.4, z=0):
        """A signal lamp in a chrome ring; it lights while the value is at least `lo` and below `hi`."""
        dark = {'green': ('green', 0.24), 'amber': ('orange', 0.2), 'red': ('valve', 0.2), 'blue': ('blue', 0.24), 'white': ('white', 0.4)}[colour]
        k = r + (0.7 if r < 3 else 1.6)
        self.box('LampRing', (x - k, y - k, z - 0.4), (x + k, y + k, z + 0.7), smooth('steel', 0.46), key=f'LampRing{r}', ao=False)
        self.box('LampLens', (x - r, y - r, z), (x + r, y + r, z + 1.4), smooth(*dark), key=f'LampLens{r}{colour}', ao=False)
        dials.lamp(self.block, self.world(x, y, z + 1.4), self.side, colour, r, key, lo, hi)

    def bar(self, x, y, w, h, colour, key, lo, z=0):
        """A flat light of a level display, w x h, lit from `lo` on."""
        self.box(f'Bar{w}', (x - w / 2, y - h / 2, z - 0.3), (x + w / 2, y + h / 2, z + 0.4), smooth('char', 0.16), key=f'{self.name}Bar{w}x{h}', ao=False)
        dials.lamp(self.block, self.world(x, y, z + 0.4), self.side, colour, 0, key, lo, shape=(w - 0.5, h - 0.5))

    def toggle(self, x, y, up=True, z=0, ramp='steel'):
        """A tumbler switch."""
        self.box('Nut', (x - 1.4, y - 1.4, z - 0.3), (x + 1.4, y + 1.4, z + 0.7), smooth('steel', 0.48))
        self.box('Toggle', (x - 0.55, y + (0 if up else -2.6), z + 0.6), (x + 0.55, y + (2.6 if up else 0), z + 1.8), smooth(ramp, 0.62), rot=('x', -28 if up else 28))

    def knob(self, x, y, r=2.2, angle=-40, z=0):
        """A rotary switch: skirt, knob with a white line."""
        a = math.radians(angle)

        def top(c):
            smooth('bakelite', 0.42)(c)
            c.worn = None
            for t in np.arange(0, c.w * 0.62, 0.5):                 # the white line
                c.px(c.w / 2 + t * math.sin(a), c.h / 2 - t * math.cos(a), v=0.85, ramp='white')
        self.box('Skirt', (x - r, y - r, z - 0.3), (x + r, y + r, z + 0.8), smooth('char', 0.3), key=f'Skirt{r}')
        self.box('Knob', (x - r * 0.7, y - r * 0.7, z), (x + r * 0.7, y + r * 0.7, z + 2.4), {'front': top, 'all': smooth('bakelite', 0.4)}, key=f'Knob{r}{angle}', dense=2)

    def text(self, x, y, words, z=0, ramp='char', v=0.16, plate_ramp='brass', w=None):
        """A name plate with raised letters (letters.py): 2 units per letter, 4.5 high."""
        w = w or (width(words) + 6) / 2

        def f(c):
            c.fill(plate_ramp, 0.5 if plate_ramp == 'brass' else 0.72).glaze(0.05).edge(0.12, 0.12)
            centred(c, words, (c.h - 5) / 2, ramp, v)
            for q in ((1, c.h // 2), (c.w - 2, c.h // 2)) if c.w > width(words) + 7 else ():
                c.px(*q, v=0.25)
        self.box('Plate', (x - w / 2, y - 2.25, z - 0.3), (x + w / 2, y + 2.25, z + 0.35), {'front': f, 'back': None, 'all': smooth(plate_ramp, 0.42)}, dense=2, ao=False,
                 key=f'{self.name}Plate{words}{plate_ramp}')

    def grille(self, x0, y0, x1, y1, z=0, vertical=False, ramp='char', v=0.3):
        """Louvres over something hot."""
        def f(c):
            fins(ramp, v, 3, vertical, 0.2)(c)
            c.edge(0.1, 0.1)
        self.box('Grille', (x0, y0, z - 0.4), (x1, y1, z + 0.5), {'front': f, 'back': None, 'all': smooth(ramp, v)})

    def bolts(self, x0, y0, x1, y1, nx=2, ny=2, r=0.8, z=0, ramp='steel', v=0.5):
        """Bolt heads on the border of a rectangle."""
        for i in range(nx):
            for j in range(ny):
                if i in (0, nx - 1) or j in (0, ny - 1):
                    x, y = x0 + (x1 - x0) * i / max(1, nx - 1), y0 + (y1 - y0) * j / max(1, ny - 1)
                    self.box('Bolt', (x - r, y - r, z - 0.3), (x + r, y + r, z + 0.7), smooth(ramp, v), key=self.name + f'Bolt{r}', ao=False)

    def handle(self, x, y, w=7, z=0, ramp='bakelite', v=0.36, upright=False):
        """A door or lifting handle on two posts."""
        a, b = ((w / 2, 0.8) if not upright else (0.8, w / 2))
        self.box('Grip', (x - a, y - b, z + 1.6), (x + a, y + b, z + 3), smooth(ramp, v))
        for s in (-1, 1):
            px, py = (x + s * (w / 2 - 0.9), y) if not upright else (x, y + s * (w / 2 - 0.9))
            self.box('Post', (px - 0.7, py - 0.7, z - 0.3), (px + 0.7, py + 0.7, z + 2), smooth('steel', 0.5))


def conduit(m, points, r=1.3, ramp='steel', v=0.42, name='Conduit'):
    """A cable tube along straight pieces between points (x, y, z), with a clamp at every bend."""
    for i, (a, b) in enumerate(zip(points, points[1:])):
        k = next(j for j in range(3) if abs(a[j] - b[j]) > 1e-6)
        lo, hi = [min(p, q) - r for p, q in zip(a, b)], [max(p, q) + r for p, q in zip(a, b)]
        m.box(f'{name}{"xyz"[k]}', [p + 0.08 * i for p in lo], [p + 0.08 * i for p in hi], shell(ramp, v, vertical=k == 1), key=f'{name}{i}')


def eye(m, at, ramp='safety'):
    """A lifting eye on top of something heavy: its two posts and the bar, along x."""
    x, y, z = at
    for s in (-1, 1):
        m.box('EyePost', (x + s * 2 - 0.8, y - 0.5, z - 0.9), (x + s * 2 + 0.8, y + 3, z + 0.9), smooth(ramp, 0.5), key='EyePost')
    m.box('EyeBar', (x - 2.9, y + 2.4, z - 1), (x + 2.9, y + 4.2, z + 1), smooth(ramp, 0.54), key='EyeBar')


def railing(m, points, y, h=9, ramp='safety', v=0.52, closed=False):
    """A handrail with posts along the corner points (x, z), from height y on."""
    pts = list(points) + ([points[0]] if closed else [])
    for i, ((x0, z0), (x1, z1)) in enumerate(zip(pts, pts[1:])):
        lo, hi = (min(x0, x1), min(z0, z1)), (max(x0, x1), max(z0, z1))
        for j, k in enumerate((0.55, 1)):
            m.box('Rail', (lo[0] - 0.6, y + h * k - 1.2 + 0.03 * i, lo[1] - 0.6), (hi[0] + 0.6, y + h * k + 0.03 * i, hi[1] + 0.6), smooth(ramp, v), key=f'Rail{i}{j}')
        n = max(1, round(math.hypot(x1 - x0, z1 - z0) / 16))
        for j in range(n + (i == len(pts) - 2 and not closed)):
            x, z = x0 + (x1 - x0) * j / n, z0 + (z1 - z0) * j / n
            m.box('RailPost', (x - 0.75, y, z - 0.75), (x + 0.75, y + h - 0.6, z + 0.75), smooth(ramp, v - 0.05), key='RailPost')


def ladder(m, side, at, h, w=9):
    """Rungs and two stiles on a wall; at: the middle of its foot on the wall."""
    p = Panel(m, '', side, at, 'Ladder')
    for s in (-1, 1):
        p.box('Stile', (s * w / 2 - 0.7, 0, 1.6), (s * w / 2 + 0.7, h, 3), smooth('steel', 0.46), key='Stile')
    for i in range(int(h // 5)):
        p.box('Rung', (-w / 2, 2.5 + 5 * i, 1.8), (w / 2, 3.7 + 5 * i, 2.8), {'ends': None, 'all': smooth('steel', 0.56)}, key='Rung')
    for y in (3, h - 4):
        p.box('Hold', (-w / 2 - 0.5, y, -0.4), (w / 2 + 0.5, y + 1.4, 1.8), smooth('char', 0.4), key='Hold')
