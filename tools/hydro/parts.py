"""Shared parts of the new look (see STYLE.md): pipe flanges, cable sockets, wire terminals, cylinders, frames."""
import math

from .paint import fins, mouth, over, plate, screen, shell, smooth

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
        lo[k], hi[k] = d0 + 0.02 * i, d1 - 0.02 * i
        paints = {f: None for f in ('front', 'back', 'left', 'right', 'top', 'bottom')}
        paints.update({faces[0]: paint, faces[1]: paint, faces[2]: cap, faces[3]: cap})
        # double: the ends lie one behind the other by 0.02, and beside each step one would look into the next slab
        m.box(name, lo, hi, paints, rot=(axis, 360 / n * i), parent=parent, key=f'{name}_{i}').double = True


def lamp(m, lo, hi, ramp, on=True, parent=None):
    """The one status light of a machine."""
    from .paint import light
    m.box('Status', lo, hi, light(ramp, 0.8) if on else smooth('char', 0.35), shade='fullbright' if on else 'flat', key='Status_' + (ramp if on else 'off'), parent=parent)
