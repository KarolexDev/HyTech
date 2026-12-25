"""Shared parts of the new look (see STYLE.md): pipe flanges, cable sockets, wire terminals, cylinders, frames."""
import math

import numpy as np

from .emit import Animation
from .kit import spin
from .paint import RAMP_IDS, mouth, plate, shell, smooth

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


def big_flange(m, side, at=(0, 16, 0), ramp='iron', v=0.5):
    """The water port of a large machine: 31 x 31 x 4 like the large pipe's (28 thick), at the cell centred at `at`."""
    m.box(f'Flange_{side}', *out(side, 12, 16, 15.5, at=at), {FACE[side]: mouth(ramp, v, 10.5), 'all': plate(ramp, v, False)}, key='BigFlange_' + side)


def flange(m, side, at=(0, 16, 0), ramp='iron', neck=0, v=0.5):
    """A water port at the cell centred at `at`: 18 x 18 x 4 like the pipes', plus a 14 x 14 neck `neck` long inwards."""
    m.box(f'Flange_{side}', *out(side, 12, 16, 9, at=at), {FACE[side]: mouth(ramp, v), 'all': plate(ramp, v, False)}, key='Flange_' + side)
    if neck:
        m.box(f'Neck_{side}', *out(side, 12 - neck, 12, 7, at=at), {FACE[side]: None, FACE[OPP[side]]: None, 'all': smooth(ramp, v)}, key=f'Neck_{side}_{neck}')


def cable_socket(m, side, at=(0, 16, 0), inner=10, colours=('L1', 'N')):
    """A cable port: dark collar with a ring of coloured pins, one per conductor. It reaches from `inner` to the cell's face."""
    def face(c):
        smooth('char', 0.45)(c)
        c.fill('char', 0.08, (2, 2, c.w - 4, c.h - 4))
        n = len(colours)
        for (x, y), k in zip(PINS[n], colours):
            c.fill(WIRE[k], 0.62, (x, y, 2 if n < 3 else 1, 2 if n < 3 else 1))
    m.box(f'Socket_{side}', *out(side, inner, 16, 5, at=at), {FACE[side]: face, FACE[OPP[side]]: None, 'all': smooth('char', 0.42)},
          key='Socket_' + side + '_'.join(colours) + str(inner))


def terminal(m, side, pole, at=(0, 16, 0), inner=11):
    """A wire port: a steel stud in an insulator of the pole's colour ('plus', 'minus', 'L1', ... or None: grey)."""
    m.box(f'Insulator_{side}', *out(side, inner, 14, 4, at=at), smooth(WIRE.get(pole, 'char'), 0.55), key=f'Insulator_{side}_{pole}_{inner}')
    m.box(f'Stud_{side}', *out(side, 14, 16, 2, at=at), smooth('steel', 0.6), key='Stud_' + side)


def cylinder(m, name, axis, centre, r, d0, d1, paint=None, cap=None, n=8, parent=None, ramp='iron', v=0.5):
    """A round body with n = 8 or 12 facets along axis 'x', 'y' or 'z', from d0 to d1 (absolute on that axis).
    r is the distance to the flat facets. paint: facet material (default shell, running along the axis); cap: the ends."""
    w = r * math.tan(math.pi / n)
    k = 'xyz'.index(axis)
    vertical = axis == 'y'
    paint = paint or shell(ramp, v, vertical=vertical)
    cap = cap or smooth(ramp, v)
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
