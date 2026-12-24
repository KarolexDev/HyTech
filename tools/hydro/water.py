"""Every water device: valves, gauge, pumps, turbine, spring, drain, flow source, reservoir, vats and the tank."""
import math
import os

import numpy as np

from . import emit
from .base import write_json, write_png
from .emit import (BRONZE, COIL, COPPER, IRON, MAGNET, PARTS, PLANKS, ROCK, IDS, Animation, device)
from .kit import COMMON, SERVER, Model, Sheet, animation, bob, render, spin
from .paint import RAMP_IDS, light, log_end, masonry, metal, over, rod, rubber, stone, wood

BLOCKS = 'Blocks/Hydrodynamics/'
FAMILY = {}  # the tank's sheet and models, for finish()


# ==================================================================== paint of our own
def RIM(c):
    """Red paint of the hand wheels: lit along the long edges only, chipped here and there."""
    c.fill('red', 0.55).blotch(0.05, 5)
    if c.h >= 3:
        c.add(0.16, (0, 0, c.w, 1)).add(-0.15, (0, c.h - 1, c.w, 1))
    for _ in range(max(1, c.w * c.h // 26)):
        c.px(c.rng.integers(0, c.w), c.rng.integers(0, c.h), dv=0.13)


def vignette(c, amp=0.10, reach=5.0):
    """Soft darker rim, as on the friend's pipes."""
    y, x = np.mgrid[0:c.h, 0:c.w]
    d = np.minimum(np.minimum(x, c.w - 1 - x), np.minimum(y, c.h - 1 - y))
    c.v -= amp * np.clip(1 - d / min(reach, max(1.0, min(c.w, c.h) / 2)), 0, 1)
    return c


def shine(c, cx=0.32, cy=0.24, amp=0.13, rx=0.42, ry=0.3):
    """A soft light pool."""
    y, x = np.mgrid[0:c.h, 0:c.w]
    d = np.hypot(((x + .5) / c.w - cx) / rx, ((y + .5) / c.h - cy) / ry)
    c.v += amp * np.clip(1 - d, 0, 1)
    return c


def plate(ramp='iron', v=0.47, frame=True, worn=0.22, rust=0.0):
    """Cast or rolled metal: quiet, large soft tones, a lit rim and a thin groove inside it."""
    def f(c):
        c.fill(ramp, v).blotch(0.045, 8).streaks(0.02, True, 14).gradient(0.09, -0.12)
        if min(c.w, c.h) >= 8:
            vignette(c)
            shine(c)
        if rust:
            c.stain('rust', rust, 5)
        if min(c.w, c.h) >= 3:
            c.bevel(0.17, 0.15).wear(worn, 0.12)
        if frame and min(c.w, c.h) >= 14:
            for b in ((2, 2, c.w - 4, 1), (2, 2, 1, c.h - 4)):
                c.add(-0.09, b)
            for b in ((2, c.h - 3, c.w - 4, 1), (c.w - 3, 2, 1, c.h - 4)):
                c.add(0.07, b)
    return f


def band(ramp='brass', v=0.52, every=7):
    """A strap with rivets along its middle."""
    def f(c):
        c.fill(ramp, v).blotch(0.05, 6).gradient(0.08, -0.1)
        if min(c.w, c.h) >= 3:
            c.bevel(0.2, 0.18)
        if min(c.w, c.h) >= 4:
            n = max(1, round(max(c.w, c.h) / every))
            for i in range(n):
                p = (i + .5) * max(c.w, c.h) / n - 1
                a, b = (p, c.h / 2 - 1) if c.w >= c.h else (c.w / 2 - 1, p)
                c.rivet(a, b, v=v + 0.18)
        c.wear(0.2, 0.1)
    return f


def staves(ramp='wood', v=0.46, plank=6):
    """Barrel staves: upright planks, darker at both ends."""
    w = wood(ramp, v, True, plank)

    def f(c):
        w(c)
        if c.face not in ('top', 'bottom'):
            c.round_(0.10, True, 0.42)
    return f


def water_top(c, v=0.56, rings=True):
    """Open water seen from above: deep middle, bright broken reflections."""
    c.fill('water', v).blotch(0.09, 6)
    y, x = np.mgrid[0:c.h, 0:c.w]
    s = np.sin(x * 0.62 + 1.9 * np.sin(y * 0.33 + 0.7)) + np.sin(y * 0.71 + 1.7 * np.sin(x * 0.29 + 2.1))
    c.v += np.where(s > 1.55, 0.26, np.where(s > 1.15, 0.10, np.where(s < -1.5, -0.08, 0)))
    vignette(c, 0.16, 5)
    return c


def water_fill(c, level, box=None, x=None, scale=None):
    """A window on water: air above the surface, bright surface line, darker towards the bottom."""
    bx, by, bw, bh = box or (0, 0, c.w, c.h)
    top = by + min(bh - 1, max(0, round(bh * (1 - level))))
    if top > by:
        c.fill('slate', 0.33, (bx, by, bw, top - by)).gradient(-0.10, 0.10, (bx, by, bw, top - by))
    n = by + bh - top
    c.fill('water', 0.55, (bx, top, bw, n)).gradient(0.12, -0.2, (bx, top, bw, n))
    c.fill('water', 0.93, (bx, top, bw, 1))
    if n > 2:
        c.fill('water', 0.76, (bx, top + 1, bw, 1))
    for i in range(max(1, bw * n // 70)):  # bubbles
        if n > 6:
            c.px(bx + c.rng.integers(1, max(2, bw - 1)), top + 3 + c.rng.integers(0, n - 4), dv=0.24)
    c.add(-0.16, (bx, by, bw, 1)).add(-0.10, (bx, by, 1, bh))
    for y in range(by + 1, by + bh - 1):  # reflection
        c.px(bx + 1 + (1 if bw > 7 else 0), y, dv=0.17 if (y // 3) % 5 else 0.05)
        if bw > 7:
            c.px(bx + bw - 3, y, dv=0.06)
    return c


def mouth(c, rad=5.6):
    """Flange face: four bolts and the dark way in."""
    x, y = c.w / 2, c.h / 2
    c.disc(x, y, rad + 2.0, v=0.42).opening(x, y, rad)
    return c.rivets(1, size=2, v=0.6)


def cap(c, x=None, y=None, size=18, ramp=None):
    """Blind cover: bolts round a raised disc. Painted at (x, y) = its top left corner."""
    x, y = 0 if x is None else x, 0 if y is None else y
    cx, cy = x + size / 2, y + size / 2
    c.disc(cx, cy, 6.6, ramp, 0.34)
    c.disc(cx, cy, 5.6, ramp, 0.56, rim=0.24)
    c.disc(cx - 1, cy - 1, 2.6, ramp, 0.63)
    for a, b in ((1, 1), (size - 3, 1), (1, size - 3), (size - 3, size - 3)):
        c.rivet(x + a, y + b, v=0.62)
    return c


def arrow(c, x, y, w, h, right=True, ramp='ceramic', v=0.8):
    """A big painted arrow in the box (x, y, w, h), with a cut edge below it."""
    head = max(3, round(h * 0.62))
    cy = y + h / 2
    pts = set()
    for i in range(w):
        half = h * 0.2 if i < w - head else h / 2 * (w - i) / head
        for j in range(y, y + h):
            if abs(j + 0.5 - cy) <= half:
                pts.add((x + (i if right else w - 1 - i), j))
    for a, b in pts:
        c.px(a, b + 1, dv=-0.2)
    for a, b in pts:
        c.px(a, b, v=v - 0.18 * (b - y) / h + (0.1 if (a, b - 1) not in pts else 0) + c.rng.uniform(-.03, .03), ramp=ramp)
    return c


DIGITS = {'0': ['###', '#.#', '#.#', '#.#', '###'], '1': ['.#.', '##.', '.#.', '.#.', '###'], '2': ['###', '..#', '###', '#..', '###'],
          '5': ['###', '#..', '###', '..#', '###']}


def text(c, s, x, y, ramp='dark', v=0.14):
    for ch in s:
        for j, row in enumerate(DIGITS[ch]):
            for i, k in enumerate(row):
                if k == '#':
                    c.px(x + i, y + j + 1, dv=0.12).px(x + i, y + j, v=v, ramp=ramp)
        x += 4
    return c


def face_dial(c, r, zones=(('green', -120, 20), ('yellow', 20, 75), ('red', 75, 121)), ticks=9):
    """Cream dial with coloured arc and ticks, in the middle of the face."""
    cx, cy = c.w / 2, c.h / 2
    c.fill('brass', 0.35)
    c.disc(cx, cy, r, 'ceramic', 0.80)
    y, x = np.mgrid[0:c.h, 0:c.w]
    d = np.hypot(x + .5 - cx, y + .5 - cy)
    a = np.degrees(np.arctan2(x + .5 - cx, cy - y - .5))
    for ramp, lo, hi in zones:
        m = (d <= r - 0.6) & (d > r - 2.6) & (a >= lo) & (a < hi)
        c.r[m], c.v[m] = RAMP_IDS[ramp], 0.62
    for i in range(ticks):
        t = math.radians(-120 + 240 * i / (ticks - 1))
        for k in ((r - 3.2, r - 4.2, r - 5) if i % 2 == 0 else (r - 3.2,)):
            c.px(cx + math.sin(t) * k, cy - math.cos(t) * k, v=0.22, ramp='dark')
    c.v[(d <= r) & (y < cy - r * 0.62)] -= 0.13
    c.v[(d <= r) & (x < cx - r * 0.72)] -= 0.07
    return c


# ==================================================================== parts of our own
def oriented(side, u0, y0, d0, u1, y1, d1, at=(0, 0, 0)):
    """Corners of a box on a side of cell `at`: u along the face, y up, d = depth from the cell face inwards."""
    ox, oy, oz = (32 * k for k in at)
    if side in 'WE':
        x = sorted((16 - d0, 16 - d1)) if side == 'E' else sorted((-16 + d0, -16 + d1))
        lo, hi = (x[0], y0, u0), (x[1], y1, u1)
    elif side in 'NS':
        z = sorted((16 - d0, 16 - d1)) if side == 'S' else sorted((-16 + d0, -16 + d1))
        lo, hi = (u0, y0, z[0]), (u1, y1, z[1])
    else:  # u and y (minus 16) span the plane
        y = sorted((32 - d0, 32 - d1)) if side == 'U' else sorted((d0, d1))
        lo, hi = (u0, y[0], y0 - 16), (u1, y[1], y1 - 16)
    o = (ox, oy, oz)
    return tuple(a + b for a, b in zip(lo, o)), tuple(a + b for a, b in zip(hi, o))


TURN = {'S': None, 'E': ('y', 90), 'N': ('y', 180), 'W': ('y', -90), 'U': ('x', -90), 'D': ('x', 90)}


def on_side(m, name, side, half, d0, d1, at, paint, key):
    """A square box round the middle of a cell face, authored as a south face and turned: all sides share its pixels."""
    lo, hi = oriented(side, -half, 16 - half, d0, half, 16 + half, d1, at)
    c = [(a + b) / 2 for a, b in zip(lo, hi)]
    h = (half, half, abs(d1 - d0) / 2)
    m.box(name, [a - b for a, b in zip(c, h)], [a + b for a, b in zip(c, h)], paint, rot=TURN[side], key=key)


def flange(m, side, at=(0, 0, 0), open=True, depth=4, ramp='iron', face=None, key=None, v=0.46):
    """The 18 x 18 pipe flange at the middle of a cell face; open: with the mouth, else a blind cover."""
    base = plate(ramp, v, frame=False)
    f = face or over(base, mouth if open else cap)
    on_side(m, 'Flange', side, 9, 0, depth, at, {'front': f, 'all': base, 'back': None}, key or f'Flange{int(open)}{depth}{ramp}')


def socket(m, side, at=(0, 0, 0), depth=6):
    """Rubber cable collar on a brass plate; its throat goes `depth` deep into the block."""
    def hole(c):
        rubber('rubber', 0.5)(c)
        c.bevel(0.2, 0.15)
        c.disc(6, 6, 4.4, 'rubber', 0.34, rim=-0.2).disc(6, 6, 3.3, 'dark', 0.1)
        for x in (3, 7):
            c.fill('brass', 0.72, (x, 5, 2, 2)).px(x, 5, v=0.95)
    on_side(m, 'Socket', side, 6, 0, 3, at, {'front': hole, 'all': over(rubber(), lambda c: c.bevel(0.14, 0.12))}, 'Socket')
    on_side(m, 'SocketPlate', side, 7.5, 3, depth, at, over(metal('brass', 0.5), lambda c: c.rivets(1, size=1) if min(c.w, c.h) > 9 else None), 'SocketPlate%g' % depth)


def ring(m, name, centre, r1, r0, z0, z1, paint, parent=None, n=8, keys=1, ao=True):
    """An n-sided ring in the xy plane from z0 to z1; neighbours differ a little in depth (no z-fighting)."""
    g = m.group(name, centre, parent=parent)
    ln = 2 * r1 * math.tan(math.pi / n)
    for i in range(n):
        a = 360 * i / n
        t, r, e = math.radians(a), (r0 + r1) / 2, 0.25 * (i % 2)
        x, y = -math.sin(t) * r, math.cos(t) * r
        m.box(name + 'Seg', (x - ln / 2, y - (r1 - r0) / 2, z0 + e), (x + ln / 2, y + (r1 - r0) / 2, z1 - e), paint, parent=g,
              rot=('z', a), key=f'{name}Seg{i % keys}', ao=ao)
    return g


def octagon(m, name, r, z0, z1, paint, parent=None, step=0.3, keys=None):
    """A solid eight-sided drum about the z axis of its parent: four crossed boxes."""
    h = r * math.tan(math.pi / 8)
    for i in range(4):
        m.box(name, (-r, -h, z0 + step * i), (r, h, z1 - step * i), paint, parent=parent, rot=('z', 45 * i) if i else None,
              key=f'{name}{i if keys is None else i % keys}')


def tower(m, name, lo, hi, cut, paint, top):
    """An upright eight-sided body on a square plan: two crossed slabs and four corner plates."""
    (x0, y0, z0), (x1, y1, z1) = lo, hi
    cx, cz, r = (x0 + x1) / 2, (z0 + z1) / 2, (x1 - x0) / 2
    for i in range(2):
        m.box(name, (cx - r + cut, y0, cz - r), (cx + r - cut, y1 - 0.3 * i, cz + r), {'front': paint, 'back': paint, 'top': top, 'bottom': None, 'ends': None},
              rot=('y', 90 * i) if i else None, key=name)
    corners(m, name + 'Corner', cx, cz, r, cut, y0, y1 - 0.15, 4, paint, top)


def corners(m, name, cx, cz, r, cut, y0, y1, d, paint, top):
    """The four chamfer plates, d deep, of a square of half width r."""
    w = cut / math.sqrt(2)
    q = (r - cut / 2) - d / 2 / math.sqrt(2)
    for a in (45, 135, 225, 315):
        s, c = math.copysign(1, math.sin(math.radians(a))), math.copysign(1, math.cos(math.radians(a)))
        x, z = cx + s * q, cz + c * q
        m.box(name, (x - w, y0, z - d / 2), (x + w, y1, z + d / 2), {'front': paint, 'top': top, 'bottom': None, 'ends': None, 'back': None}, rot=('y', a), key=name)


def hoop(m, name, cx, cz, r, cut, y0, y1, paint, top):
    """A band round a tower."""
    for i in range(4):
        a = math.radians(90 * i)
        x, z = cx + math.sin(a) * (r - 1.5), cz + math.cos(a) * (r - 1.5)
        w = r - cut
        m.box(name, (x - w, y0, z - 1.5), (x + w, y1, z + 1.5), {'front': paint, 'top': top, 'bottom': top, 'ends': None, 'back': None}, rot=('y', 90 * i) if i else None, key=name if i else name + 'South')
    corners(m, name + 'Corner', cx, cz, r, cut, y0, y1, 3, paint, top)


def spin_all(nodes, turns, axis='z', frames=60, extra=None):
    """Several groups turning at once: {name: turns}."""
    out = {}
    for n, t in (nodes.items() if isinstance(nodes, dict) else ((n, turns) for n in nodes)):
        out.update({n: spin(n, axis, t, frames)['nodeAnimations'][n]})
    out.update(extra or {})
    return animation(out, frames)


def skids(m, x0, x1, z=10, w=6, h=4):
    p = {'all': wood('darkwood', 0.5), 'ends': log_end('wood', 'darkwood')}
    m.box('SkidS', (x0, 0, z - w / 2), (x1, h, z + w / 2), p, key='Skid')
    m.box('SkidN', (x0, 0, -z - w / 2), (x1, h, -z + w / 2), p, key='Skid')


# ==================================================================== inline pieces
def valve():
    s = Sheet('Valve')
    red = RIM
    models = {}
    for look, wheel_z, turn, point, col in (('Open', 13.4, 0, 0, 'lime'), ('Half', 12.9, 67.5, 45, 'yellow'), ('Closed', 12.4, 135, 90, 'alarm')):
        m = models[look] = Model('Valve_' + look, s)
        for f in 'WE':
            flange(m, f)
        m.box('Pipe', (-12, 9, -7), (12, 23, 7), {'all': plate('iron', 0.44, False), 'ends': None})
        m.box('Body', (-8.5, 6, -9), (8.5, 24.5, 9), over(plate('iron', 0.5), lambda c: c.rivets(1)))
        m.box('Bonnet', (-5.5, 10.5, 9), (5.5, 21.5, 11), over(metal('brass', 0.5), lambda c: c.rivets(1) if c.w > 8 and c.h > 8 else None))
        m.box('Stem', (-1.5, 14.5, 11), (1.5, 17.5, wheel_z), metal('steel', 0.6), key='Stem' + look)
        g = m.group('Wheel', (0, 16, wheel_z), rot=('z', -turn))
        ring(m, 'Rim', (0, 0, 0), 13, 9.6, -1.4, 1.6, red, parent=g, keys=2, ao=False)
        for i in range(2):
            m.box('Spoke', (-10, -1.5, -0.8 + 0.3 * i), (10, 1.5, 0.8 - 0.3 * i), metal('red', 0.46), parent=g, rot=('z', 90 * i), key='Spoke')
        m.box('Knob', (-1.8, 9.6, 1.3), (1.8, 13.1, 15.9 - wheel_z), metal('brass', 0.62), parent=g, key='Knob%d' % (wheel_z * 10))
        m.box('Hub', (-3, -3, -1.2), (3, 3, 2.2), over(metal('brass', 0.58), lambda c: c.disc(3, 3, 1.5, 'dark', 0.3) if c.face == 'front' else None), parent=g)

        def lamp(c, col=col, look=look):
            metal('brass', 0.5)(c)
            if c.face in ('front', 'back'):
                c.fill('dark', 0.15, (2, 1, c.w - 4, 3)).fill(col, 0.62, (3, 1, c.w - 6, 3)).fill(col, 0.85, (3, 1, c.w - 6, 1))
        m.box('Sign', (-7, 24.5, -7), (7, 29.5, 7), {'all': lamp, 'top': over(metal('brass', 0.5), lambda c: c.disc(7, 7, 6, 'ceramic', 0.7),
              lambda c: c.fill('green', 0.55, (1, 6, 2, 2)), lambda c: c.fill('green', 0.55, (11, 6, 2, 2)), lambda c: c.fill('red', 0.55, (6, 1, 2, 2)),
              lambda c: c.fill('red', 0.55, (6, 11, 2, 2)))}, key='Sign' + look)
        p = m.group('Pointer', (0, 30.4, 0), rot=('y', point))
        m.box('Needle', (-6.5, -1, -1.5), (6.5, 1.2, 1.5), metal('red', 0.55), parent=p)
    device('Hydro_Valve', 'Valve', 'Valve', 'Lets water through a pipe or stops it. Use it to turn the wheel: open, half open, closed. The bar on top points along the pipe when it is open.',
           models, [(IRON, 1), (COPPER, 1)], sound=IDS['SFX_VALVE'], icon='Open')


def check_valve():
    s = Sheet('Check_Valve')
    m = Model('Check_Valve', s)
    bronze = plate('copper', 0.47)

    def body(c):
        bronze(c)
        if c.face in ('front', 'back'):
            arrow(c, 2, 4, c.w - 4, 11, c.face == 'front')
    for f in 'WE':
        flange(m, f)
    m.box('Pipe', (-12, 9, -7), (12, 23, 7), {'all': plate('iron', 0.44, False), 'ends': None})
    m.box('Body', (-10.5, 4.5, -10), (10.5, 23, 10), body)
    m.box('Foot', (-7, 2.5, -7), (7, 4.5, 7), metal('copper', 0.36))
    g = m.group('Bonnet', (-9, 23, 0), rot=('z', 11))
    m.box('Lid', (0, -1.5, -8.5), (19, 2.5, 8.5), over(plate('copper', 0.52, False), lambda c: c.rivets(1) if c.face == 'top' else None,
          lambda c: arrow(c, 3, 4, 13, 9) if c.face == 'top' else None), parent=g)
    m.box('Knob', (15, 2.5, -2.5), (18, 4.5, 2.5), metal('brass', 0.55), parent=g)
    m.box('Hinge', (-11.5, 21.5, -11), (-7, 26, 11), {'all': rod('brass', 0.55, False), 'ends': rod('brass', 0.5, False),
          'front': metal('brass', 0.6), 'back': metal('brass', 0.6)})
    m.box('Pin', (-10.2, 22.8, -12), (-8.2, 24.8, 12), metal('steel', 0.6))
    device('Hydro_Check_Valve', 'CheckValve', 'Check Valve', 'Lets water pass only in the direction of the arrow. Its flap shuts when the water tries to run back.',
           m, [(BRONZE, 1), (IRON, 1)])


def gauge():
    s = Sheet('Gauge')
    m = Model('Gauge', s)
    for f in 'WE':
        flange(m, f)
    m.box('Pipe', (-12, 9, -7), (12, 23, 7), {'all': plate('iron', 0.46, False), 'ends': None})
    m.box('Saddle', (-6, 8, -8), (6, 24, 8), band('copper', 0.5, 6))
    m.box('Neck', (-5, 11, 8), (5, 22, 9.2), metal('brass', 0.42))
    m.box('Case', (-8.8, 7.7, 9), (8.8, 25.3, 10), {'all': metal('brass', 0.45), 'front': None})
    ring(m, 'Rim', (0, 16.5, 0), 14, 10, 9, 15, over(metal('brass', 0.56, edge=0.22), lambda c: c.add(-0.12, (0, c.h - 1, c.w, 1))), keys=2)
    m.box('Face', (-10, 6.5, 10), (10, 26.5, 12), {'all': metal('brass', 0.3), 'front': lambda c: face_dial(c, 9.2), 'back': None})
    g = m.group('Needle', (0, 16.5, 12.6), rot=('z', 48))
    m.box('Hand', (-0.9, -3, -0.4), (0.9, 8.4, 0.4), metal('red', 0.5), parent=g)
    m.box('Hub', (-2, 14.5, 12.4), (2, 18.5, 14), metal('brass', 0.6))
    m.box('Valve', (-2, 28.8, 10.5), (2, 31.6, 13.5), metal('red', 0.55))
    device('Hydro_Gauge', 'Gauge', 'Pressure Gauge', 'A piece of pipe with a pressure dial. Use it to read the pressure of the water.', m, [(IRON, 1), (COPPER, 1)])


# ==================================================================== pumps
def pump():
    s = Sheet('Pump')
    models = {}
    cop = plate('copper', 0.48)
    for look in ('Off', 'On'):
        m = models[look] = Model('Pump_' + look, s)
        on = look == 'On'
        skids(m, -14, 46, z=7)
        m.box('Cross', (-10, 3, -8), (6, 5.5, 8), wood('darkwood', 0.42))
        for f, at in (('W', (0, 0, 0)), ('E', (1, 0, 0))):
            flange(m, f, at)
        # the copper kettle
        m.box('Kettle', (-11, 5, -10), (11, 25, 10), over(cop, lambda c: c.streaks(0.04, True)))
        m.box('Shoulder', (-9, 25, -8), (9, 28, 8), plate('copper', 0.54, False))
        m.box('Cap', (-4.5, 28, -4.5), (4.5, 31.5, 4.5), metal('brass', 0.55))
        for y in (6.5, 20.5):
            m.box('Hoop', (-11.7, y, -10.7), (11.7, y + 3, 10.7), band('brass', 0.5, 6), key='Hoop%d' % y)
        m.box('InPipe', (-12, 9, -7), (-11, 23, 7), plate('iron', 0.4, False))
        # outlet pipe and the bearing block
        m.box('OutPipe', (11, 9, -7), (44, 23, 7), {'all': plate('iron', 0.46, False), 'ends': None})
        m.box('Bearing', (24, 4, -10), (36, 24.5, 9), over(plate('iron', 0.5), lambda c: c.rivets(1)))
        m.box('Cylinder', (25.5, 24.5, -5.5), (34.5, 28, 5.5), band('brass', 0.5, 5))
        p = m.group('Piston', (30, 28, 0))
        m.box('PistonHead', (-3, -3, -3.5), (3, 1.4, 3.5), metal('steel', 0.62), parent=p)
        # flywheel in front
        w = m.group('Flywheel', (30, 16, 12.2))
        ring(m, 'Rim', (0, 0, 0), 14.2, 10.6, -1.6, 1.6, RIM, parent=w, keys=2, ao=False)
        for i in range(3):
            m.box('Spoke', (-11, -1.5, -0.9 + 0.2 * i), (11, 1.5, 0.9 - 0.2 * i), metal('red', 0.45), parent=w, rot=('z', 60 * i), key='Spoke')
        m.box('Hub', (-3.2, -3.2, -2.4), (3.2, 3.2, 2.6), over(metal('brass', 0.58), lambda c: c.disc(3, 3, 1.4, 'dark', 0.3) if c.face == 'front' else None), parent=w)
        # the hand lever
        m.box('LeverPlate', (-4, 10, 10), (4, 19, 11.4), over(metal('dark', 0.5), lambda c: c.fill('dark', 0.1, (2, 1, 4, 5)) if c.face == 'front' else None))
        g = m.group('Lever', (0, 12, 12.2), rot=('z', -35 if on else 35))
        m.box('Arm', (-1, -1, -0.8), (1, 8, 0.8), metal('steel', 0.6), parent=g)
        m.box('Grip', (-2, 7, -1.8), (2, 11, 1.8), metal('red', 0.6), parent=g)
    turn = spin_all(['Flywheel'], -1, extra=bob('Piston', 'y', 2.6, 60)['nodeAnimations'])
    device('Hydro_Pump', 'Pump', 'Pump', 'Pushes water from its left side to its right side and lifts it 6 m. Use it to switch it on or off.', models,
           [(IRON, 3), (COPPER, 2), (PLANKS, 2)], size=(2, 1, 1), heavy=True, sound=IDS['SFX_CLICK'],
           looks={'On': {'anim': Animation(BLOCKS + 'Pump/Pump_On.blockyanim', turn), 'speed': 1.0, 'sound': IDS['SFX_PUMP']}})


def coil_drum(m, x0, x1, r, name='Coil', y=16):
    """Copper windings about the x axis, eight sides."""
    g = m.group(name + 'Axis', ((x0 + x1) / 2, y, 0), rot=('y', 90))
    L = (x1 - x0) / 2

    def wind(c):
        horizontal = c.face in ('left', 'right')  # there the axis runs along the width
        c.windings(not horizontal, 'copper', 3, 0.52)
        c.blotch(0.05, 5).round_(0.10, not horizontal, 0.4)
        if horizontal:
            c.gradient(0.1, -0.1)
    octagon(m, name, r, -L, L, {'all': wind, 'front': None, 'back': None}, parent=g, step=0.0, keys=1)
    return g


def shield(m, name, x0, x1, r, ramp='iron', y=16, v=0.48):
    """An eight-sided end plate about the x axis."""
    g = m.group(name + 'Axis', ((x0 + x1) / 2, y, 0), rot=('y', 90))
    L = (x1 - x0) / 2
    octagon(m, name, r, -L, L, metal(ramp, v, edge=0.12), parent=g, step=0.2, keys=1)
    return g


def electric_pump():
    s = Sheet('Electric_Pump')
    models = {}
    for look in ('Off', 'On'):
        m = models[look] = Model('Electric_Pump_' + look, s)
        on = look == 'On'
        m.box('Bed', (-12, 0, -12), (44, 3, 12), {'all': plate('dark', 0.5, False), 'top': over(plate('dark', 0.5), lambda c: c.rivets(3))})
        for f, at in (('W', (0, 0, 0)), ('E', (1, 0, 0))):
            flange(m, f, at)
        m.box('Pipe', (-12, 9, -7), (44, 23, 7), {'all': plate('iron', 0.42, False), 'ends': None})
        # impeller house, and a coupling drum that spins on the shaft
        m.box('House', (-11, 3, -11.5), (2, 27.5, 11.5), over(plate('iron', 0.5), lambda c: c.rivets(1)))
        m.box('HouseRib', (-6.5, 2.8, -12.3), (-2.5, 28.3, 12.3), band('brass', 0.52, 6))
        r = m.group('Rotor', (5, 16, 0))
        g = m.group('RotorTurn', (0, 0, 0), rot=('y', 90), parent=r)
        h = 11.5 * math.tan(math.pi / 8)
        for i in range(4):
            m.box('Drum', (-11.5, -h, -2.6 + 0.15 * i), (11.5, h, 2.6 - 0.15 * i), metal(('red', 'ceramic')[i % 2], 0.55, edge=0.12), parent=g, rot=('z', 45 * i), key='Drum%d' % (i % 2))
        # the motor: copper windings between an iron shield and the terminal block
        shield(m, 'Shield', 8, 11.5, 12.8)
        coil_drum(m, 11.5, 23, 11.8)
        m.box('Saddle', (9, 3, -8), (24, 6, 8), metal('dark', 0.42))
        m.box('Block', (23, 3, -11), (41, 27.5, 11), over(plate('iron', 0.52), lambda c: c.rivets(1)))
        m.box('Fins', (41, 6, -8.6), (43, 25.5, 8.6), metal('brass', 0.5))

        def lamp(c, on=on):
            light('lime', 0.8)(c) if on else c.fill('green', 0.28).bevel(0.15, 0.1)
        m.box('LampFoot', (-1.5, 27.4, -3), (1.5, 28.6, 3), metal('brass', 0.5))
        m.box('Lamp', (-1, 28.6, -2), (1, 31.6, 2), lamp, key='Lamp' + look, shade='fullbright' if on else 'flat', ao=not on)
        at = (1, 0, 0)
        for f in 'NS':
            socket(m, f, at, depth=5.2)
        socket(m, 'U', at, depth=4.7)
    # a fan that turns about x
    fan = Animation(BLOCKS + 'Electric_Pump/Electric_Pump_On.blockyanim', spin_all(['Rotor'], -2, 'x', 60))
    device('Hydro_Electric_Pump', 'ElectricPump', 'Electric Pump', 'Pushes water from its left side to its right side as long as its cable gives power. More current lifts the water higher. Too much power burns it out.',
           models, [(IRON, 3), (COIL, 2), (PARTS, 1)], size=(2, 1, 1), heavy=True,
           looks={'On': {'anim': fan, 'speed': 1.0, 'sound': IDS['SFX_PUMP']}})


# ==================================================================== turbine
def generator():
    s = Sheet('Generator')
    models = {}
    CX, CY, GX, GY = 12, 37, 62, 43
    needles = {'Off': (-115, 'dark'), 'Slow': (-50, 'yellow'), 'Normal': (10, 'lime'), 'Fast': (95, 'alarm')}
    iron = plate('iron', 0.5, False)
    for look, (needle, col) in needles.items():
        m = models[look] = Model('Generator_' + look, s)
        # stone foundation, timber bearers
        m.box('Plinth', (-15, 0, -14), (79, 4, 14), {'all': masonry('stone', 0.5, 12, 4), 'top': stone('stone', 0.5), 'bottom': None})
        flange(m, 'W')
        flange(m, 'E', (2, 0, 0))
        m.box('Inlet', (-12, 9, -7), (10, 23, 7), {'all': plate('iron', 0.46, False), 'ends': None})
        m.box('Outlet', (20, 9, -7), (76, 23, 7), {'all': plate('iron', 0.46, False), 'ends': None})
        for x in (-8, 24):
            m.box('Cradle', (x, 4, -11.5), (x + 8, 11, 11.5), wood('darkwood', 0.5), key='Cradle')
        # the snail: ten plates round the runner, each thinner than the one before
        n, inner = 12, 11.6
        for i in range(n):
            a = 180 + 360 * (i + 0.15) / n   # starts below, runs up on the east side
            k = 1 - i / n
            thick, dep = 7 + 11.4 * k, 7.6 + 4.6 * k
            t, rm = math.radians(a), inner + thick / 2
            x, y = -math.sin(t) * rm, math.cos(t) * rm
            ln = 2 * (inner + thick) * math.tan(math.pi / n) * 0.97
            m.box('Snail', (CX + x - ln / 2, CY + y - thick / 2, -dep), (CX + x + ln / 2, CY + y + thick / 2, dep),
                  over(iron, lambda c: [c.rivet(1, yy, v=0.62) for yy in range(2, c.h - 3, 5)] and c.add(-0.12, (0, 0, 1, c.h)) if c.face in ('front', 'back', 'top') else None),
                  rot=('z', a), key='Snail%d' % i)
        m.box('Well', (CX - 11, CY - 11, -8.5), (CX + 11, CY + 11, 1), {'all': metal('dark', 0.4),
              'front': lambda c: c.fill('dark', 0.24).disc(11, 11, 10.5, 'water', 0.22).disc(11, 11, 6, 'dark', 0.12),
              'back': over(iron, lambda c: c.disc(11, 11, 8, 'brass', 0.5, rim=0.3), lambda c: c.disc(11, 11, 4, 'iron', 0.45, rim=0.3))})
        ring(m, 'Collar', (CX, CY, 0), 13.4, 10.4, 6, 14, band('brass', 0.54, 5), keys=2)
        r = m.group('Runner', (CX, CY, 5))
        for i in range(4):
            m.box('Vane', (-10.1, -1.8, -3.4 + 0.2 * i), (10.1, 1.8, 3.4 - 0.2 * i), over(metal('copper', 0.72, edge=0.22), lambda c: c.add(-0.12, (c.w // 2, 0, c.w, c.h)) if c.face == 'front' else None),
                  parent=r, rot=('z', 45 * i), key='Vane', ao=False)
        m.box('RunnerHub', (-3.6, -3.6, -3), (3.6, 3.6, 6), over(metal('brass', 0.6), lambda c: c.disc(c.w / 2, c.h / 2, 1.8, 'dark', 0.3) if c.face == 'front' else None), parent=r)
        # shaft housing between the two
        m.box('Beam', (30, CY - 3, -6), (48, CY + 8, -1), plate('iron', 0.42, False))
        # generator: copper windings between two shields, its rotor in front
        g = m.group('Drum', (GX, GY, 0))

        def wind(c):
            side = c.face in ('left', 'right')
            c.windings(not side, 'copper', 3, 0.54).blotch(0.05, 5)
        octagon(m, 'Coil', 15, -8, 8, {'all': wind, 'front': None, 'back': None}, parent=g, step=0.0, keys=1)
        octagon(m, 'BackShield', 16.8, -12, -8, metal('iron', 0.46, edge=0.1), parent=g, step=0.2, keys=1)
        ring(m, 'Stator', (0, 0, 0), 16.8, 11.4, 8, 12.4, metal('iron', 0.52), parent=g, keys=2)
        m.box('StatorBack', (-11.5, -11.5, 7), (11.5, 11.5, 8.4), {'all': metal('dark', 0.3), 'back': None, 'front': lambda c: (c.fill('copper', 0.4), [c.fill('copper', 0.62, (x, 0, 1, c.h)) for x in range(0, c.w, 3)], c.disc(11.5, 11.5, 7.5, 'dark', 0.14))}, parent=g)
        q = m.group('Rotor', (0, 0, 10), parent=g)
        for i in range(2):
            m.box('Pole', (-10, -2.8, -1.3 + 0.3 * i), (10, 2.8, 1.8 - 0.3 * i), over(metal('steel', 0.56), lambda c: c.fill('red', 0.55, (0, 0, 5, c.h)).fill('blue', 0.55, (c.w - 5, 0, 5, c.h)).bevel(0.15, 0.15) if c.face == 'front' else None),
                  parent=q, rot=('z', 90 * i), key='Pole')
        m.box('RotorHub', (-3, -3, -1), (3, 3, 3.4), metal('brass', 0.6), parent=q)
        # pedestal and terminal box on the outlet pipe
        m.box('Pedestal', (50, 21, -9), (74, 29, 9), over(plate('dark', 0.5), lambda c: c.rivets(1)))
        m.box('PedestalFoot', (54, 4, -9.5), (74, 21, 9.5), plate('iron', 0.42))
        at = (2, 0, 0)
        for f in 'NS':
            socket(m, f, at, depth=7)
        m.box('Chimney', (58, 57, -4), (70, 60, 4), metal('dark', 0.45))
        socket(m, 'U', (2, 1, 0), depth=5)
        # frequency dial and lamp between snail and generator
        m.box('DialPost', (36, 23, 3), (42, 26, 8), metal('brass', 0.45))
        m.box('Dial', (32, 9.5, 7), (46, 23.5, 11), {'all': metal('brass', 0.5), 'front': lambda c, needle=needle: c.fill('brass', 0.5).bevel(0.2, 0.2).dial(7, 7, 6.6, needle, 7, zone=1)}, key='Dial' + look)

        def lamp(c, col=col):
            c.fill('dark', 0.35).bevel(0.15, 0.1) if col == 'dark' else light(col, 0.75)(c)
        m.box('Lamp', (37, 26, 3.5), (41, 29.5, 7.5), lamp, key='Lamp' + look, shade='flat' if look == 'Off' else 'fullbright', ao=look == 'Off')
    anim = Animation(BLOCKS + 'Generator/Generator_Spin.blockyanim', spin_all({'Runner': 1, 'Rotor': 2}, 1, 'z', 60))
    device('Hydro_Generator', 'Generator', 'Water Turbine', 'Water flowing through it turns the wheel and makes alternating current for the cables at its front, back and top. The faster the flow, the higher the voltage.',
           models, [(IRON, 4), (COIL, 2), (MAGNET, 1), (PARTS, 1), (ROCK, 2)], size=(3, 2, 1), heavy=True, icon='Normal',
           looks={'Slow': {'anim': anim, 'speed': 0.5, 'sound': IDS['SFX_GENERATOR_SLOW']}, 'Normal': {'anim': anim, 'speed': 1.2, 'sound': IDS['SFX_GENERATOR_NORMAL']},
                  'Fast': {'anim': anim, 'speed': 2.5, 'sound': IDS['SFX_GENERATOR_FAST']}})


# ==================================================================== sources and drains
def spring():
    s = Sheet('Spring')
    models = {}
    rock = masonry('stone', 0.5, 11, 7)
    for look, drops, jet in (('H3', 2, 3.5), ('H6', 3, 6), ('H1', 1, 1.5)):
        m = models[look] = Model('Spring_' + look, s)
        m.box('Foot', (-15.5, 0, -15.5), (15.5, 5, 15.5), {'all': masonry('slate', 0.5, 9, 5), 'top': stone('slate', 0.5)})
        m.box('Shaft', (-13, 5, -13), (13, 24, 13), {'all': rock, 'top': None, 'bottom': None})
        for f in 'WENS':
            flange(m, f, depth=3.5)
        # rim of four blocks round the pool, drops on the front stone tell the pressure
        for f in 'NS':
            lo, hi = oriented(f, -15, 25, 1, 15, 30, 7)

            def lip(c, drops=drops):
                masonry('stone', 0.58, 10, 6)(c)
                if c.face in ('front', 'back') and c.h >= 5:
                    c.fill('slate', 0.2, (5, 0, 20, 5)).fill('brass', 0.62, (4, 0, 1, 5)).fill('brass', 0.5, (25, 0, 1, 5))
                    for k in range(drops):
                        x0 = 15 - (6 * drops - 1) // 2 + 6 * k
                        c.glyph('drop', x0, 0, 'water', 0.74).px(x0 + 1, 2, v=0.98).px(x0 + 3, 4, dv=-0.2).px(x0 + 4, 3, dv=-0.15)
            m.box('Rim' + f, lo, hi, lip, key='Rim' + f + look)
        for f in 'WE':
            lo, hi = oriented(f, -9, 25, 1, 9, 30, 7)
            m.box('Rim' + f, lo, hi, masonry('stone', 0.58, 9, 5))
        m.box('Pool', (-9, 24, -9), (9, 27.5, 9), {'all': None, 'top': lambda c: water_top(c, 0.62)})
        g = m.group('Jet', (0, 27.5, 0))
        foam = lambda c: c.fill('water', 0.8).blotch(0.12, 2.5).bevel(0.12, 0.1)
        m.box('Bulge', (-4.5, -1, -4.5), (4.5, min(1.2, jet * 0.4), 4.5), foam, parent=g, key='Bulge' + look)
        if jet > 2:
            m.box('Column', (-2.6, 0, -2.6), (2.6, min(jet, 4.2), 2.6), lambda c: c.fill('water', 0.9).blotch(0.1, 2), parent=g, key='Column' + look)
        if jet > 4:
            for i, (a, b) in enumerate(((-7, 0), (6, 4), (3, -7))):
                m.box('Splash', (a - 1, 1.5 + i * 0.6, b - 1), (a + 1, 3.2 + i * 0.6, b + 1), lambda c: c.fill('water', 0.92), parent=g, key='Splash')
    anims = {k: Animation(BLOCKS + f'Spring/Spring_{k}.blockyanim', bob('Jet', 'y', d, 40)) for k, d in (('H1', -0.5), ('H3', -1.2), ('H6', -1.8))}
    device('Hydro_Spring', 'Spring', 'Spring', 'A well that never runs dry. It pushes water into pipes on any side. Use it to set the pressure: 1, 3 or 6 m, shown by one to three drops.',
           models, [(ROCK, 4), (IRON, 2)], heavy=True, sound=IDS['SFX_VALVE'], icon='H6', group='Stone',
           looks={k: {'anim': a, 'speed': 1.0, 'sound': IDS['SFX_WATER_LOW']} for k, a in anims.items()})


def drain():
    s = Sheet('Drain')
    m = Model('Drain', s)

    def base(c):
        masonry('slate', 0.48, 10, 6)(c)
        for x in (4, c.w - 7):  # weep holes with wet streaks
            c.fill('dark', 0.08, (x, 1, 3, 2)).fill('water', 0.4, (x + 1, 3, 1, 3))
    m.box('Foot', (-15.5, 0, -15.5), (15.5, 6, 15.5), {'all': base, 'top': stone('slate', 0.5)})
    m.box('Shaft', (-12.5, 6, -12.5), (12.5, 25, 12.5), {'all': over(masonry('slate', 0.44, 9, 6), lambda c: c.drips('patina', 7, 12, 0, -0.02)), 'top': None})
    for f in 'WENS':
        flange(m, f, depth=4)
    m.box('Pit', (-11, 24, -11), (11, 27, 11), {'all': None, 'top': lambda c: water_top(c, 0.2).opening(rad=6.5)})
    for f in 'NS':
        lo, hi = oriented(f, -15.5, 25, 0.5, 15.5, 31.5, 5.5)
        m.box('Curb', lo, hi, over(plate('iron', 0.5, False), lambda c: c.rivets(1) if min(c.w, c.h) > 4 else None), key='Curb' + f)
    for f in 'WE':
        lo, hi = oriented(f, -10.5, 25, 0.5, 10.5, 31.5, 5.5)
        m.box('Curb', lo, hi, plate('iron', 0.5, False), key='Curb' + f)
    for i in range(4):
        x = -8 + 5.33 * i
        m.box('Bar', (x - 1.4, 28, -10.5), (x + 1.4, 31, 10.5), metal('dark', 0.62, edge=0.22), key='Bar')
    m.box('CrossBar', (-10.5, 28.4, -1.5), (10.5, 30.4, 1.5), metal('dark', 0.55), key='CrossBar')
    device('Hydro_Drain', 'Drain', 'Drain', 'Water that reaches it runs off into the ground. Takes pipes on every side and on top.', m, [(IRON, 2), (ROCK, 2)], group='Stone')


def flow_source():
    s = Sheet('Flow_Source')
    models = {}
    for look, num, level in (('Q5', '5', 0.45), ('Q20', '20', 0.68), ('Q50', '50', 0.97), ('Q1', '1', 0.26)):
        m = models[look] = Model('Flow_Source_' + look, s)
        m.box('Base', (-15.5, 0, -15.5), (15.5, 4, 15.5), {'all': band('dark', 0.52, 9), 'top': over(plate('dark', 0.5, False), lambda c: c.rivets(2))})
        m.box('CoreX', (-12, 5, -8), (12, 27, 8), {'all': plate('iron', 0.44, False)})
        m.box('CoreZ', (-8, 5.2, -12), (8, 26.8, 12), {'all': plate('iron', 0.44, False)})
        for f in 'WENS':
            flange(m, f, depth=4)
        flange(m, 'U', depth=4)
        for i, (x, z) in enumerate(((-12, 12), (12, 12), (-12, -12), (12, -12))):
            m.box('Tube', (x - 2.6, 5, z - 2.6), (x + 2.6, 28, z + 2.6), {'all': lambda c, level=level: water_fill(c, level), 'top': None, 'bottom': None}, key='Tube' + look, ao=False)
            for k, y in enumerate((4, 26.5)):
                m.box('Ferrule', (x - 3.4, y, z - 3.4), (x + 3.4, y + 3.5, z + 3.4), metal('brass', 0.55, edge=0.22), key='Ferrule%d' % k)

        def sign(c, num=num):
            metal('brass', 0.6)(c)
            if c.h < 9:
                text(c, num, (c.w - 4 * len(num) + 1) // 2, 1)
        m.box('SignZ', (-6, 25, -13.5), (6, 32 - 0.3, 13.5), {'all': metal('brass', 0.5), 'front': sign, 'back': sign}, key='SignZ' + look)
        m.box('SignX', (-13.5, 25, -6), (13.5, 32 - 0.6, 6), {'all': metal('brass', 0.5), 'ends': sign}, key='SignX' + look)
    device('Hydro_Flow_Source', 'FlowSource', 'Metering Pump', 'Pushes the same amount of water into the pipes every second. Use it to choose 1, 5, 20 or 50 litres per second; the number and the glass tubes show the setting.',
           models, [(IRON, 3), (COPPER, 2), (PARTS, 1)], heavy=True, sound=IDS['SFX_CLICK'], icon='Q50')


# ==================================================================== standing water
def sight(m, x0, x1, y0, y1, z, level, key, ramp='brass', out=2.0, floater=False):
    """A tall gauge glass on a south face at depth z: glass, frame, scale marks; floater: a red float in it."""
    m.box('Glass', (x0 + 2, y0 + 2, z - 0.5), (x1 - 2, y1 - 2, z + out - 1), {'all': None, 'front': lambda c: water_fill(c, level)}, key='Glass' + key, ao=False)

    def rail(c):
        metal(ramp, 0.56, edge=0.2)(c)
        if c.face == 'front':
            for y in range(4, c.h - 3, 6):
                c.fill('dark', 0.3, (0, y, c.w, 1))
    m.box('RailW', (x0, y0, z - 0.5), (x0 + 2.4, y1, z + out), rail)
    m.box('RailE', (x1 - 2.4, y0, z - 0.5), (x1, y1, z + out), rail)
    for i, y in enumerate((y0 - 1, y1 - 3)):
        m.box('Clamp', (x0 - 1, y, z - 0.5), (x1 + 1, y + 4, z + out + 0.0), over(metal(ramp, 0.5, edge=0.22), lambda c: c.rivet(1, 1), lambda c: c.rivet(c.w - 3, 1)), key='Clamp%d' % i)
    if floater:
        y = y0 + 3 + (y1 - y0 - 8) * level
        m.box('Float', ((x0 + x1) / 2 - 2.5, y - 2, z), ((x0 + x1) / 2 + 2.5, y + 3, z + out - 0.1), over(metal('red', 0.6, edge=0.2), lambda c: c.fill('ceramic', 0.8, (0, c.h // 2, c.w, 1))), key='Float')


def cells(nx, ny, nz):
    """(side, cell) of every outside face but top and bottom."""
    for y in range(ny):
        for z in range(nz):
            yield 'W', (0, y, z)
            yield 'E', (nx - 1, y, z)
        for x in range(nx):
            yield 'N', (x, y, 0)
            yield 'S', (x, y, nz - 1)


def reservoir():
    s = Sheet('Reservoir')
    models = {}
    rock = masonry('stone', 0.57, 13, 8)

    def inner(c):
        masonry('slate', 0.36, 13, 8)(c)
        c.gradient(0.1, -0.12)
    for look, level in (('Full', 0.95), ('Half', 0.5), ('Low', 0.2)):
        m = models[look] = Model('Reservoir_' + look, s)
        m.box('Plinth', (-15.5, 0, -15.5), (47.5, 5, 47.5), {'all': masonry('slate', 0.48, 12, 5), 'top': stone('slate', 0.42)})
        m.box('WallN', (-14, 5, -14), (46, 58, -9), {'all': rock, 'front': inner}, key='WallN')
        m.box('WallS', (-14, 5, 41), (46, 58, 46), {'all': rock, 'back': inner}, key='WallS')
        m.box('WallW', (-14, 5, -9), (-9, 58, 41), {'all': rock, 'right': inner, 'front': None, 'back': None})
        m.box('WallE', (41, 5, -9), (46, 58, 41), {'all': rock, 'left': inner, 'front': None, 'back': None})
        # timber crown with iron corners
        beam = {'all': wood('wood', 0.52), 'ends': log_end()}
        for f, z in (('N', -15.6), ('S', 40)):
            m.box('Beam' + f, (-15.6, 57.5, z), (47.6, 63, z + 7.6), beam, key='BeamX')
        for f, x in (('W', -15.5), ('E', 40.1)):
            m.box('Beam' + f, (x, 57.7, -8), (x + 7.4, 62.7, 40), {'all': wood('wood', 0.5, plank=7), 'top': wood('wood', 0.5, True, 7), 'front': None, 'back': None}, key='BeamZ')
        for x in (-12, 44):
            for z in (-12, 44):
                m.box('Strap', (x - 4, 55.5, z - 4), (x + 4, 63.7, z + 4), band('iron', 0.5, 6))
        for x in (-13, 45):
            for z in (-13, 45):
                m.box('Quoin', (x - 2.6, 5, z - 2.6), (x + 2.6, 55.5, z + 2.6), {'all': masonry('stone', 0.62, 20, 7), 'top': None, 'bottom': None})
        for f, at in cells(2, 2, 2):
            flange(m, f, at, open=at[1] == 0, depth=2.2)
        y = 4 + 56 * level
        m.box('Water', (-9, y - 3, -9), (41, y, 41), {'all': None, 'top': lambda c: water_top(c, 0.6)}, key='Water', ao=False)
        sight(m, 10, 22, 7, 55, 46, level, look, floater=True, out=1.9)
    device('Hydro_Reservoir', 'Reservoir', 'Reservoir', 'Its water level never changes, no matter how much you take out or pour in. Pipes join on every side. Use it to set the level: full, half or low.',
           models, [(ROCK, 12), (PLANKS, 6), (IRON, 4)], size=(2, 2, 2), heavy=True, sound=IDS['SFX_VALVE'], icon='Full', group='Stone')


FILLS = (0.07, 0.3, 0.5, 0.72, 0.95)


def vat_small():
    s = Sheet('Vat_Small', BLOCKS + 'Vat/Vat_Small_Texture.png')
    models = {}
    for i, level in enumerate(FILLS):
        m = models[f'Fill{i}'] = Model(f'Vat_Small_Fill{i}', s)
        m.box('Ends', (-12, 0, -12), (12, 30, 12), {'all': staves('wood', 0.44), 'top': over(wood('wood', 0.5, True, 6)), 'bottom': None})
        m.box('Belly', (-14, 5, -14), (14, 26, 14), {'all': staves('wood', 0.5), 'top': wood('darkwood', 0.45, True, 5), 'bottom': wood('darkwood', 0.3, True, 5)})
        for k, y in enumerate((1.5, 26)):
            m.box('Hoop', (-13, y, -13), (13, y + 3.4, 13), band('iron', 0.5, 9), key='Hoop%d' % k)
        for k, y in enumerate((6, 21.4)):
            m.box('BellyHoop', (-14.7, y, -14.7), (14.7, y + 3, 14.7), band('iron', 0.54, 8), key='BellyHoop%d' % k)

        def port(c, level=level):
            plate('brass', 0.5, False)(c)
            c.rivets(1, v=0.62)
            c.disc(9, 9, 7, v=0.3)
            c.disc(9, 9, 6, 'water', 0.5)
            keep = np.hypot(*(np.mgrid[0:18, 0:18] + 0.5 - 9)) <= 6
            r, v = c.r.copy(), c.v.copy()
            water_fill(c, level, (3, 3, 12, 12))
            c.r[~keep], c.v[~keep] = r[~keep], v[~keep]
        for f in 'WENS':
            flange(m, f, depth=2.4, ramp='brass', face=port, key=f'Port{f}{i}')
        flange(m, 'U', open=False, depth=2.2, ramp='brass')
    device('Hydro_Vat_Small', 'Vat', 'Small Vat', 'A barrel that holds 1000 litres. Pipes join on every side. The round windows show how full it is.', models,
           [(PLANKS, 4), (IRON, 1)], params={'burstHead': 15.0}, icon='Fill3', group='Wood')


def big_vat(size, name, id, title, desc, ramp, trim, recipe, burst, cut):
    s = Sheet(name, BLOCKS + f'Vat/{name}_Texture.png')
    n, hi = size, 32 * size - 16
    H = 32 * size
    models = {}

    def skin(c):
        plate(ramp, 0.49, False)(c)
        for y in range(H // 3 - 3, c.h - 4, H // 3):  # plate seams
            c.seam(y=y)
        for x in range(c.w // 2, c.w - 8, c.w):
            c.seam(x=x)
        if c.w > 20:
            c.drips('patina' if ramp == 'copper' else 'rust', c.w // 7, 13, 0, -0.03)

    for i, level in enumerate(FILLS):
        m = models[f'Fill{i}'] = Model(f'{name}_Fill{i}', s)
        mid = (hi - 16) / 2
        top = plate(ramp, 0.5, False)
        for x in (-7, hi - 9):
            for z in (-7, hi - 9):
                m.box('Foot', (x - 6, 0, z - 6), (x + 6, 6, z + 6), {'all': masonry('stone', 0.5, 9, 4), 'top': None, 'bottom': None}, key='Foot')
        tower(m, 'Body', (-13.4, 4, -13.4), (hi - 2.6, H - 6.5, hi - 2.6), cut, skin, top)
        for k in range(1, n):
            hoop(m, f'Hoop{k}', mid, mid, mid + 14, cut, 32 * k - 4, 32 * k + 4, band(trim, 0.52, 8), metal(trim, 0.5))
        m.box('Shoulder', (-9.6, H - 6.5, -9.6), (hi - 6.4, H - 3.6, hi - 6.4), {'all': top, 'bottom': None})
        for f, at in cells(n, n, n):
            flange(m, f, at, open=False, depth=5, ramp=ramp, v=0.42)
        for x in range(n):
            for z in range(n):
                flange(m, 'U', (x, n - 1, z), open=False, depth=5, ramp=ramp, v=0.42)
        if n == 2:
            m.box('Relief', (12, H - 4, 12), (20, H - 1.6, 20), metal('brass', 0.5))
            m.box('ReliefCap', (13.8, H - 1.6, 13.8), (18.2, H - 0.1, 18.2), metal('red', 0.56))
        sx = 32 * (n - 2) + 16
        sight(m, sx - 6, sx + 6, 8, H - 8, hi - 2.6, level, str(i), 'brass', out=2.6)
        if n == 3:  # a ladder on the other gap
            def rungs(c):
                metal('wood', 0.5)(c)
                c.fill('wood', 0.55).streaks(0.08, True)
                for y in range(1, c.h - 4, 6):
                    c.hole((2, y, c.w - 4, 4))
                    c.add(0.14, (2, y + 4, c.w - 4, 1)).add(-0.16, (2, y + 5, c.w - 4, 1))
                c.add(0.12, (0, 0, 1, c.h)).add(-0.14, (1, 0, 1, c.h)).add(0.08, (c.w - 2, 0, 1, c.h)).add(-0.16, (c.w - 1, 0, 1, c.h))
            m.box('Ladder', (11, 0, hi - 1), (21, H - 1, hi - 0.4), {'all': None, 'front': rungs}, key='Ladder')
    device(id, 'Vat', title, desc, models, recipe, size=(n, n, n), params={'burstHead': burst}, heavy=True, icon='Fill3')


# ==================================================================== the tank that grows
TANK_H = [('H0', '', False), ('H1', 'W', True), ('H2o', 'WE', True), ('H2a', 'WS', True), ('H3', 'WES', True), ('H4', 'WENS', False)]
TANK_V = [('Single', False, False), ('Bottom', True, False), ('Middle', True, True), ('Top', False, True)]  # above, below


def tank_shapes():
    """(state name, open sides, tank above, tank below, rotatable), as Hydro_Tank_Template.json has always had them."""
    return [(v + h, o, up, down, rot) for v, up, down in TANK_V for h, o, rot in TANK_H]


def periodic(seed, amp, n=32, waves=5):
    """Soft pattern that repeats every 32 pixels both ways."""
    rng = np.random.default_rng(seed)
    y, x = np.mgrid[0:n, 0:n] * 2 * math.pi / n
    out = np.zeros((n, n))
    for _ in range(waves):
        a, b = rng.integers(-3, 4), rng.integers(-2, 3)
        out += np.sin(a * x + b * y + rng.uniform(0, 6.3))
    return amp * out / math.sqrt(waves)


def tank():
    s = Sheet('Tank')
    models = {}

    def pane(kind):
        lo, hi = {'Single': (0.70, 0.40), 'Top': (0.70, 0.54), 'Middle': (0.54, 0.54), 'Bottom': (0.54, 0.40)}[kind]

        def f(c):
            c.fill('water', 0.5)
            c.v = np.linspace(lo, hi, c.h)[:, None] + periodic(4, 0.035)[:c.h, :c.w]
            y, x = np.mgrid[0:c.h, 0:c.w]
            k = periodic(11, 1.0, waves=6)[:c.h, :c.w]
            c.v += np.where(np.abs(k) < 0.09, 0.07, 0)  # caustics
            d = (x + y) % 32  # reflections that run on from block to block
            c.v += np.where((d >= 5) & (d < 9), 0.055, np.where((d >= 11) & (d < 12), 0.045, 0))
            for a, b in ((7, 9), (8, 23), (22, 15), (25, 28), (17, 4)):
                c.px(a, b, dv=0.22).px(a, b + 1, dv=-0.05)
        return f

    def bar(c):
        c.fill('iron', 0.5)
        n = max(c.w, c.h)
        t = np.arange(n) % 32
        w = 0.03 * np.sin(t * 2 * math.pi / 32 * 3) + 0.02 * np.sin(t * 2 * math.pi / 32 * 7 + 1)
        c.v += w[None, :] if c.w >= c.h else w[:, None]
        if c.w >= c.h:  # only the long edges, so that neighbours join without a line
            c.add(0.17, (0, 0, c.w, 1)).add(-0.15, (0, c.h - 1, c.w, 1))
            for x in range(3, c.w, 8):
                c.rivet(x, c.h // 2 - 1, v=0.68)
        else:
            c.add(0.13, (0, 0, 1, c.h)).add(-0.15, (c.w - 1, 0, 1, c.h))
            for y in range(3, c.h, 8):
                c.rivet(c.w // 2 - 1, y, v=0.68)

    def lid(c):
        c.fill('iron', 0.56)
        c.v += periodic(21, 0.045)
        for a, b in ((8, 8), (24, 8), (8, 24), (24, 24)):  # chequer plate, repeats every 16
            for i in range(-3, 4):
                c.px(a + i, b + (i if a == b else -i), dv=0.13).px(a + i, b + (i if a == b else -i) + 1, dv=-0.1)
        c.v[:, 0] -= 0.13
        c.v[:, 1] += 0.06
        c.v[0, :] -= 0.13
        c.v[1, :] += 0.06

    def floor(c):
        c.fill('dark', 0.4)
        c.v += periodic(5, 0.04)
    turn = {'S': 0, 'E': 90, 'N': 180, 'W': 270}
    for name, open_, above, below, _ in tank_shapes():
        m = models[name] = Model('Tank_' + name, s)
        kind = name.split('H')[0]
        walled = [f for f in 'WENS' if f not in open_]
        for f in walled:
            g = m.group('Wall' + f, (0, 0, 0), rot=('y', turn[f]) if turn[f] else None)
            m.box('Pane', (-16, 0, 13), (16, 32, 15), {'all': None, 'front': pane(kind)}, parent=g, key='Pane' + kind, ao=False)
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
                m.box('Post', (x, 0, z), (x + 4, 32, z + 4), {'side': bar, 'top': plate('iron', 0.55, False), 'bottom': plate('dark', 0.4, False)}, key='Post', ao=False)
        if not above:
            m.box('Lid', (-16, 29, -16), (16, 31, 16), {'all': None, 'top': lid}, ao=False)
            if not open_:
                m.box('Hatch', (-7, 30.9, -7), (7, 32, 7), {'all': plate('brass', 0.5, False), 'top': over(plate('brass', 0.5, False), lambda c: c.rivets(1), lambda c: c.disc(7, 7, 4.4, 'iron', 0.5, rim=0.25))})
        if not below:
            m.box('Floor', (-16, 0.5, -16), (16, 2, 16), {'all': None, 'bottom': floor}, ao=False)
        if not walled:  # inside a big tank: a tie rod, so that no model is empty
            m.box('Tie_Rod', (-1, 0, -1), (1, 32, 1), rod('dark', 0.4), ao=False)
    FAMILY.update(sheet=s, models=models)


def tank_template():
    def rule(side, include):
        n, (x, y, z) = emit.DIRS[side]
        return {'Position': {'X': x, 'Y': y, 'Z': z}, 'IncludeOrExclude': 'Include' if include else 'Exclude',
                'FaceTags': {emit.DIRS[emit.OPPOSITE[side]][0]: ['HydroTank']}}
    tags = {emit.DIRS[d][0]: ['PipeConnection', 'HydroTank'] for d in 'EWSNUD'}
    return {'ConnectsToOtherMaterials': True, 'DefaultShape': 'SingleH0', 'Shapes': {
        name: {'FaceTags': tags, 'PatternsToMatchAnyOf': [
            {'Type': 'Custom', 'AllowedPatternTransformations': {'IsCardinallyRotatable': rot},
             'RulesToMatch': [rule(d, d in open_) for d in 'WENS'] + [rule('U', above), rule('D', below)]}]}
        for name, open_, above, below, rot in tank_shapes()}}


def finish(dry=False):
    """Writes the tank (not a device: its looks are the shapes of its own template). Returns its language lines."""
    s, models, bid = FAMILY['sheet'], FAMILY['models'], 'Hydro_Tank'
    if s.image is None:
        s.build()
    spec = dict(id=bid, kind='Tank', group='Metal', heavy=True, params={}, category=['Blocks.Metal'], recipe=[(IRON, 4)], out=1, size=(1, 1, 1))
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
            f'items.{bid}.description = Stores water. Tanks next to each other or on top of each other grow into one big tank. Pipes join on every side.']


def define():
    valve()
    check_valve()
    gauge()
    pump()
    electric_pump()
    generator()
    spring()
    drain()
    flow_source()
    reservoir()
    vat_small()
    big_vat(2, 'Vat_Medium', 'Hydro_Vat_Medium', 'Copper Vat', 'A copper boiler, 2 by 2 by 2 blocks, for 8000 litres. Pipes join on every side. The glass at its front shows how full it is.',
            'copper', 'iron', [(COPPER, 8), (IRON, 3), (ROCK, 2)], 25.0, 7)
    big_vat(3, 'Vat_Large', 'Hydro_Vat_Large', 'Large Vat', 'A riveted iron boiler, 3 by 3 by 3 blocks, for 27000 litres. Pipes join on every side. The glass at its front shows how full it is.',
            'iron', 'brass', [(IRON, 16), (BRONZE, 6), (ROCK, 4)], 40.0, 8)
    tank()
