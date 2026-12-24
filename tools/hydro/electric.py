"""Electric devices: laboratory sources, converters, protection and switches, loads and lamps.

Shared marks of the family:
  wire port     brass screw block on a coloured collar: red = plus, blue = minus, ceramic = no polarity
  cable port    dark rubber socket on a square plate: copper = DC, blue enamel = AC, iron = either
  DC / AC       wood and copper with a straight line / blue enamel and steel with a sine wave
Frame: see kit.py (west = -x, east = +x, south = +z = front, port height 16)."""
import math

from .emit import (IDS, IRON, COPPER, GOLD, SILVER, BRONZE, PLANKS, ROCK, SAP, CHARCOAL, COIL, MAGNET, PARTS, CIRCUIT,
                   Animation, device)
from .kit import Model, Sheet, animation, bob, spin
from .paint import (RAMP_IDS, ceramic, light, log_end, masonry, metal, over, rod, rubber, stone, wood)

DIR = 'Blocks/Hydrodynamics/'
CLICK = IDS['SFX_CLICK']


def sheet(name, folder=None):
    return Sheet(name, f'{DIR}{folder or name}/{name}_Texture.png')


# ==================================================================== painters
FONT = {'0': '###|#.#|#.#|#.#|###', '1': '.#.|##.|.#.|.#.|###', '2': '###|..#|###|#..|###', '3': '###|..#|.##|..#|###',
        '4': '#.#|#.#|###|..#|..#', '5': '###|#..|###|..#|###', '.': '.|.|.|.|#', 'V': '#.#|#.#|#.#|#.#|.#.',
        'A': '.#.|#.#|###|#.#|#.#', ':': '.|#|.|#|.', 'I': '###|.#.|.#.|.#.|###', 'O': '###|#.#|#.#|#.#|###',
        'T': '###|.#.|.#.|.#.|.#.', '-': '...|...|###|...|...', '+': '...|.#.|###|.#.|...'}


def text_width(s):
    return sum(len(FONT[ch].split('|')[0]) + 1 for ch in s) - 1


def text(s, x=None, y=None, ramp='dark', v=0.2):
    """Writes with the 3x5 font; x, y default to the middle of the face."""
    def f(c):
        i = (c.w - text_width(s)) // 2 if x is None else x
        j = (c.h - 5) // 2 if y is None else y
        for ch in s:
            rows = FONT[ch].split('|')
            for dy, row in enumerate(rows):
                for dx, q in enumerate(row):
                    if q == '#':
                        c.px(i + dx, j + dy, v=v, ramp=ramp)
            i += len(rows[0]) + 1
    return f


def bound(base, ramp='brass', w=2, v=0.52, rivets=True, sides='tblr'):
    """The base material with metal strips along the edges, standing proud: they throw a shadow inwards."""
    def f(c):
        base(c)
        W, H = c.w, c.h
        strips = {'t': (0, 0, W, w), 'b': (0, H - w, W, w), 'l': (0, 0, w, H), 'r': (W - w, 0, w, H)}
        if 't' in sides:
            c.add(-0.15, (0, w, W, 1))
        if 'l' in sides:
            c.add(-0.1, (w, 0, 1, H))
        if 'r' in sides:
            c.add(-0.07, (W - w - 1, 0, 1, H))
        for k in 'lrbt':
            if k in sides:
                x, y, a, b = strips[k]
                c.fill(ramp, v, strips[k]).blotch(0.07, 3, strips[k])
                if k in 'tb':
                    c.add(0.17, (x, y, a, 1)).add(-0.13, (x, y + b - 1, a, 1))
                else:
                    c.add(0.12, (x, y, 1, b)).add(-0.1, (x + a - 1, y, 1, b))
        if rivets and w >= 2 and min(W, H) >= 9:
            for x in ((0, W - w) if 'l' in sides or 't' in sides else ()):
                for y in (0, H - w):
                    c.px(x, y, v=v + 0.36).px(x + 1, y, v=v + 0.12).px(x, y + 1, v=v + 0.05).px(x + 1, y + 1, v=v - 0.24)
        c.wear(0.18, 0.12)
    return f


def emblem(kind, ramp, x=None, y=None, scale=1, v=0.72):
    """DC: a bar over dashes; AC: one sine wave. Drawn with a dark groove under it, like an inlay."""
    art = {'dc': ['###########', '###########', '...........', '...........', '###..###..#'.replace('..#', '...')],
           'ac': ['..###......', '.##.##.....', '##...##...#', '#.....##.##', '.......###.']}[kind]

    def f(c):
        w, h = 11 * scale, 5 * scale
        i, j = (c.w - w) // 2 if x is None else x, (c.h - h) // 2 if y is None else y
        for dv, off in ((-0.28, 1), (None, 0)):
            for dy, row in enumerate(art):
                for dx, q in enumerate(row):
                    if q == '#':
                        for a in range(scale):
                            for b in range(scale):
                                px, py = i + dx * scale + a, j + dy * scale + b + off
                                c.px(px, py, dv=dv) if off else c.px(px, py, v=v - 0.05 * dy, ramp=ramp)
    return f


def screw(c):
    """Brass screw head filling a terminal's end face."""
    metal('brass', 0.5)(c)
    c.disc(c.w / 2, c.h / 2, 2.6, 'brass', 0.66, rim=0.3)
    for i in range(-1, 2):
        c.px(c.w // 2 + i, c.h // 2 - i, v=0.14)


def turns(axis_vertical, ramp='copper', pitch=2, v=0.5):
    """Wire wound around a round body, with light from above."""
    def f(c):
        if c.face in ('top', 'bottom') and axis_vertical:
            metal(ramp, v)(c)
            n = min(c.w, c.h) // 2
            for i in range(0, n, 2):
                c.bevel(0.16, 0.12, box=(i, i, c.w - 2 * i, c.h - 2 * i))
            return
        along = axis_vertical if c.face in ('front', 'back', 'left', 'right') else False
        n, L = (c.h, c.w) if along else (c.w, c.h)
        c.windings(along, ramp, pitch, v)
        for i in range(0, n, pitch):  # every turn a little different, one slipped
            b = (0, i, L, pitch) if along else (i, 0, pitch, L)
            c.add(c.rng.uniform(-0.07, 0.07), b)
        c.round_(0.15, along, 0.4).blotch(0.05, 3)
        for _ in range(max(2, c.w * c.h // 60)):
            c.px(c.rng.integers(0, c.w), c.rng.integers(0, c.h), dv=0.14)
        if along:
            c.add(-0.12, (0, 0, 1, c.h)).add(-0.14, (c.w - 1, 0, 1, c.h))
    return f


def laminated(v=0.45, vertical=True):
    """Stacked iron sheets."""
    def f(c):
        metal('dark', v + 0.1, worn=0.2)(c)
        for i in range(1, (c.w if vertical else c.h) - 1, 2):
            c.add(-0.13, (i, 1, 1, c.h - 2) if vertical else (1, i, c.w - 2, 1))
    return f


def ribbed(v=0.72, pitch=3):
    """A stack of ceramic insulator rings, axis up."""
    def f(c):
        c.fill('ceramic', v).round_(0.14, True).blotch(0.04, 4)
        for y in range(c.h):
            c.add((0.12, 0, -0.26)[y % pitch] if pitch == 3 else (0.1, -0.2)[y % pitch], (0, y, c.w, 1))
    return f


def trace(c, ys, ramp, v=0.88, x0=0):
    """A lit line through one height per column, without gaps."""
    last = ys[0]
    for i, y in enumerate(ys):
        lo, hi = sorted((last + (y > last) - (y < last), y))
        for k in range(lo, hi + 1):
            c.px(x0 + i, k, v=v - (0.12 if k != y else 0), ramp=ramp)
        last = y


def screen(ramp):
    """Lit instrument glass of the inverter: a straight line that turns into a wave."""
    def f(c):
        c.fill('dark', 0.12).fill(ramp, 0.08).gradient(0.07, 0)
        mid = (c.h - 1) / 2
        c.fill(ramp, 0.2, (4, 0, 1, c.h)).fill(ramp, 0.2, (9, 0, 1, c.h)).fill(ramp, 0.2, (0, int(mid), c.w, 1))
        ys = [round(mid) if x < 4 else round(mid - (mid - 1) * math.sin(2 * math.pi * (x - 3.5) / 7)) for x in range(c.w)]
        trace(c, [y + 1 for y in ys], ramp, 0.42)
        trace(c, ys, ramp, 0.9)
        c.light()
    return f


def dome_glass(ramp, v=0.55):
    def f(c):
        c.fill(ramp, v).round_(0.12, True).gradient(0.12, -0.16).glint(amp=0.2).bevel(0.1, 0.14)
    return f


def plate(ramp):
    return over(metal(ramp, 0.52), lambda c: c.rivets(1, size=1, v=0.78) if min(c.w, c.h) > 8 else None)


IRON_P, STEEL, DARK, BRASS, COPPER_P = metal('iron'), metal('steel'), metal('dark', 0.55), metal('brass', 0.52), metal('copper')
SLATE = stone('slate', 0.5)


# ==================================================================== shared parts
def along(side, d0, d1, hw, hh, cy=16, ox=0):
    """Corners of a box reaching from distance d0 to d1 towards a side; hw, hh = half width and half height."""
    if side == 'U':
        return (-hw, d0, -hh), (hw, d1, hh)
    k = {'W': (-1, 0), 'E': (1, 0), 'N': (0, -1), 'S': (0, 1)}[side]
    lo, hi = [], []
    for s in k:
        a, b = (-hw, hw) if s == 0 else sorted((s * d0, s * d1))
        lo.append(a)
        hi.append(b)
    ex = ox if side == 'E' else 0
    return (lo[0] + ex, cy - hh, lo[1]), (hi[0] + ex, cy + hh, hi[1])


FACE_OF = {'W': 'left', 'E': 'right', 'N': 'back', 'S': 'front', 'U': 'top'}


def terminal(m, side, mark='ceramic', inner=11):
    """Wire port: brass screw block at the cell face on a collar, joined to a body that starts at `inner`."""
    top = 32 if side == 'U' else 16
    m.box('Terminal' + side, *along(side, top - 3.5, top, 3, 3), {FACE_OF[side]: screw, 'all': BRASS})
    if inner < top - 3.5:
        ring = min(2.5, top - 3.5 - inner)
        ink = {'red': 0.5, 'blue': 0.5}.get(mark, 0.7)
        m.box('Collar' + side, *along(side, top - 3.5 - ring, top - 3.5, 4.5, 4.5), ceramic(mark, ink))
        if inner < top - 6.5:
            m.box('Stub' + side, *along(side, inner, top - 6, 3, 3), COPPER_P)


def socket(m, side, ramp='iron', inner=11, ox=0):
    """Cable port: rubber collar with two copper sockets at the cell face, on a square plate."""
    def mouth(c):
        rubber(v=0.5)(c)
        c.bevel(0.2, 0.2).panel((2, 2, c.w - 4, c.h - 4), 'dark', 0.12)
        for x, r in ((c.w // 2 - 3, 'copper'), (c.w // 2 + 1, 'copper')):
            c.fill(r, 0.62, (x, c.h // 2 - 1, 2, 3)).px(x, c.h // 2 - 1, v=0.92)
    band = over(rubber(v=0.5, vertical=False), lambda c: c.bevel(0.12, 0.12))
    m.box('Socket' + side, *along(side, 12.8, 16, 6, 6, ox=ox), {FACE_OF[side]: mouth, 'all': band})
    if inner < 12.8:
        m.box('SocketPlate' + side, *along(side, inner, 12.8, 7.5, 7.5, ox=ox), plate(ramp))


def posts(m, marks=('ceramic', 'ceramic'), y0=4):
    """Two insulator posts carrying the west and east terminals of an open device on a board."""
    for side, x in (('W', -12.5), ('E', 12.5)):
        m.box('Post' + side, (x - 3.5, y0, -3.5), (x + 3.5, 13, 3.5), {'side': ribbed(), 'all': ceramic()})
        m.box('Terminal' + side, (x - 3.5, 13, -3), (x + 3.5, 19, 3),
              {FACE_OF[side]: screw, 'top': over(BRASS, lambda c: c.disc(c.w / 2, c.h / 2, 1.6, 'brass', 0.75, 0.3)), 'all': BRASS})


def board(m, h=4, material=None, x=16, z=10):
    """A plank or slab the open devices stand on."""
    m.box('Board', (-x, 0, -z), (x, h, z), {'all': material or wood('wood', 0.5), 'ends': material or log_end()})


def slabs(m, name, axis, centre, r, d0, d1, paint, cut=0.62):
    """A round body (drum, coil, disc) of two crossing boxes; axis x, y or z from d0 to d1 (absolute)."""
    k = r * cut
    out = []
    for i, (a, b) in enumerate(((r, k), (k, r))):
        e = 0.12 * i
        cx, cy = centre
        box = {'x': ((d0 + e, cx - a, cy - b), (d1 - e, cx + a, cy + b)),
               'y': ((cx - a, d0 + e, cy - b), (cx + a, d1 - e, cy + b)),
               'z': ((cx - a, cy - b, d0 + e), (cx + a, cy + b, d1 - e))}[axis]
        out.append(m.box(f'{name}{"AB"[i]}', *box, paint))
    return out


# ==================================================================== sources
def cabinet_style(kind):
    if kind == 'dc':
        return dict(body=wood('wood', 0.52, plank=7), trim='copper', enamel='copper', ink='copper', glow='glow', roof=wood('darkwood', 0.55))
    return dict(body=metal('blue', 0.44, worn=0.5), trim='steel', enamel='blue', ink='white', glow='spark', roof=metal('steel', 0.5))


def big_dial(kind, rank, r):
    """Voltmeter face: scale, the DC or AC sign and the needle at one of four places."""
    def f(c):
        cx, cy = c.w / 2, c.h / 2
        c.fill('ceramic', 0.8).disc(cx, cy, r, 'ceramic', 0.8)
        c.gradient(0.0, -0.08)
        c.add(-0.2, (0, 0, c.w, 2)).add(-0.1, (0, 2, c.w, 1)).add(-0.1, (0, 0, 1, c.h))
        for i in range(13):  # scale
            a = math.radians(-120 + 20 * i)
            for q in ((r - 1.2, r - 2.2) if i % 4 == 0 else (r - 1.2,)):
                c.px(cx + math.sin(a) * q, cy - math.cos(a) * q, v=0.22 if i < 10 else 0.5, ramp='dark' if i < 10 else 'red')
        s = {'dc': ('#####', '.....', '#.#.#'), 'ac': ('.#...', '#.#.#', '...#.')}[kind]
        for y, row in enumerate(s):
            for x, q in enumerate(row):
                if q == '#':
                    c.px(cx - 2.5 + x, cy + r * 0.42 + y, v=0.4, ramp='copper' if kind == 'dc' else 'blue')
        a = math.radians((-105, -45, 25, 95)[rank])
        for k in range(int(r * 2) - 3):
            x, y = cx + math.sin(a) * k / 2, cy - math.cos(a) * k / 2
            c.px(x, y + 1, dv=-0.12)
        for k in range(int(r * 2) - 3):
            c.px(cx + math.sin(a) * k / 2, cy - math.cos(a) * k / 2, v=0.5, ramp='red')
        c.disc(cx, cy, 1.6, 'brass', 0.6, 0.3)
        for y in range(c.h):  # round it off
            for x in range(c.w):
                if math.hypot(x + 0.5 - cx, y + 0.5 - cy) > r + 0.4:
                    c.a[y, x] = 0
    return f


def digits(label, ramp, sign=None):
    """Lit display: the value, and above it (sign) the course of the current: a line or a wave."""
    def f(c):
        c.fill('dark', 0.1).add(0.05, (0, 0, c.w, 1))
        text(label, y=c.h - 5 if sign else None, ramp=ramp, v=0.88)(c)
        if sign:
            trace(c, [2] * (c.w - 2) if sign == 'dc' else ([3, 2, 1, 1, 2, 3, 3, 2, 1] * 2)[:c.w - 2], ramp, 0.7, 1)
        c.light()
    return f


def voltage_sources():
    out = {}
    for kind in ('dc', 'ac'):
        st = cabinet_style(kind)
        name = 'Voltage_Source' if kind == 'dc' else 'Ac_Voltage_Source'
        sh = sheet(name)
        looks = {}
        for look, label, rank in (('V24', '24V', 1), ('V120', '120V', 2), ('V230', '230V', 3), ('V12', '12V', 0)):
            m = looks[look] = Model(f'{name}_{look}', sh)
            for i, x in enumerate((-9.5, 9.5)):
                m.box('Runner', (x - 2.5, 0, -11), (x + 2.5, 3, 11), wood('darkwood', 0.5), key=f'Runner{i}')
            body = bound(st['body'], st['trim'])
            m.box('Body', (-11, 3, -10), (11, 22, 7),
                  {'back': over(body, lambda c: c.vents((5, 11, c.w - 10, 5), 2), emblem(kind, st['ink'], y=4)), 'all': body})
            m.box('Lid', (-12.5, 22, -11.5), (12.5, 25, 8), over(st['roof'], lambda c: c.rivets(1, 'brass', every=8) if c.face == 'top' else None))
            terminal(m, 'W', 'blue' if kind == 'dc' else 'ceramic')
            terminal(m, 'E', 'red' if kind == 'dc' else 'ceramic')
            slabs(m, 'Drum', 'z', (0, 21), 10.5, 2, 11.5, metal('brass', 0.5) if kind == 'dc' else metal('steel', 0.5))
            m.box('Dial', (-9, 12, 11.5), (9, 30, 12), {'front': big_dial(kind, rank, 8.4), 'all': None}, key='Dial_' + look)
            m.box('Display', (-9, 3, 7), (9, 10, 10), {'front': over(metal('dark', 0.5)), 'all': metal('dark', 0.5)})
            m.box('Digits', (-7.5, 3.8, 10), (7.5, 9.2 + 0.0, 10.3), {'front': digits(label, st['glow']), 'all': None}, shade='fullbright', key='Digits_' + look)
            m.box('Handle', (-7, 27, -6), (7, 29.5, -3), over(rod('leather', 0.5, False)))
            for i, x in enumerate((-7, 5)):
                m.box('HandleFoot', (x, 25, -5.6), (x + 2, 27.6, -3.4), BRASS, key=f'HandleFoot{i}')
        out[kind] = looks
    return out


def fan_meter(kind, rank):
    """Ammeter: a fan scale with the needle pivoting at the bottom."""
    def f(c):
        c.fill('ceramic', 0.8).gradient(0, -0.1).bevel(-0.25, -0.05)
        cx, cy, r = c.w / 2, c.h - 1.5, c.h - 3.5
        for i in range(9):
            a = math.radians(-64 + 16 * i)
            c.px(cx + math.sin(a) * r * 1.05, cy - math.cos(a) * r, v=0.2 if i < 7 else 0.5, ramp='dark' if i < 7 else 'red')
        a = math.radians((-56, -20, 16, 52)[rank])
        for k in range(int(2 * r) - 1):
            c.px(cx + math.sin(a) * k / 2, cy - math.cos(a) * k / 2, v=0.45, ramp='red')
        c.disc(cx, c.h - 1, 2.2, 'brass', 0.6, 0.3)
    return f


def current_sources():
    out = {}
    for kind in ('dc', 'ac'):
        st = cabinet_style(kind)
        name = 'Current_Source' if kind == 'dc' else 'Ac_Current_Source'
        sh = sheet(name)
        looks = {}
        for look, label, rank in (('A1', '1A', 1), ('A5', '5A', 2), ('A10', '10A', 3), ('A0p1', '0.1A', 0)):
            m = looks[look] = Model(f'{name}_{look}', sh)
            for i, x in enumerate((-9.5, 9.5)):
                m.box('Runner', (x - 2.5, 0, -11), (x + 2.5, 3, 11), wood('darkwood', 0.5), key=f'Runner{i}')
            body = bound(st['body'], st['trim'])
            m.box('Body', (-11, 3, -10), (11, 19, 9),
                  {'back': over(body, lambda c: c.vents((5, 10, c.w - 10, 3), 1), emblem(kind, st['ink'], y=3)), 'all': body})
            terminal(m, 'W', 'blue' if kind == 'dc' else 'ceramic')
            terminal(m, 'E', 'red' if kind == 'dc' else 'ceramic')
            # the coil that makes the current: the mark of the current sources
            slabs(m, 'Coil', 'x', (25, -1), 6, -7, 7, turns(False, 'copper', 2 if kind == 'dc' else 3, 0.52))
            for i, x in enumerate((-9.5, 7)):
                m.box('CoilEnd', (x, 18.5, -8), (x + 2.5, 32, 6), {'ends': over(metal(st['trim'] if kind == 'ac' else 'brass', 0.5), lambda c: c.disc(7, 7, 3, 'dark', 0.3, -0.2)),
                                                                'all': metal(st['trim'] if kind == 'ac' else 'brass', 0.5)}, key=f'CoilEnd{i}')
            if kind == 'ac':
                slabs(m, 'Wrap', 'x', (25, -1), 6.5, -2.5, 2.5, over(metal('blue', 0.5), lambda c: c.seam(x=1).seam(x=3)))
            m.box('MeterFrame', (-10.5, 4.5, 9), (0, 17.5, 11), metal('brass' if kind == 'dc' else 'steel', 0.52))
            m.box('Meter', (-9.7, 5.5, 11), (-0.8, 16.5, 11.3), {'front': fan_meter(kind, rank), 'all': None}, key='Meter_' + look)
            m.box('Display', (0, 4.5, 9), (11.5, 16.5, 10.5), over(metal('dark', 0.5), lambda c: c.rivets(0, 'brass', 1) if c.face == 'front' else None))
            m.box('Digits', (0.8, 5.3, 10.5), (10.7, 15.6, 10.8), {'front': digits(label.rstrip('A') if len(label) > 2 else label, st['glow'], kind), 'all': None},
                  shade='fullbright', key='Digits_' + look)
        out[kind] = looks
    return out


# ==================================================================== converters
def transformer():
    sh = sheet('Transformer')
    looks = {}
    for look, n, rank in (('N10', '10', 2), ('N5', '5', 1), ('N2', '2', 0)):
        m = looks[look] = Model('Transformer_' + look, sh)
        for i, z in enumerate((-9, 9)):
            m.box('Sleeper', (-12, 0, z - 3), (44, 4, z + 3), {'all': wood('darkwood', 0.52), 'ends': log_end()}, key=f'Sleeper{i}')
        yoke = over(laminated(vertical=False), lambda c: c.rivets(1, 'brass', every=14) if c.h > 4 and c.w > 20 else None)
        m.box('YokeLow', (-6, 3, -6), (38, 9.5, 6), {'all': yoke, 'ends': laminated()})
        m.box('YokeTop', (-5, 25, -6), (37, 31, 6), {'all': yoke, 'top': laminated(vertical=False), 'ends': laminated()})
        for i, x in enumerate((0, 24)):
            m.box('Leg', (x, 9.5, -5), (x + 8, 25, 5), laminated(), key=f'Leg{i}')
        # primary: many turns of thin wire; secondary: thicker and fewer, the bigger the smaller the ratio
        for name, x, r, pitch in (('Primary', 4, 9.8, 2), ('Secondary', 28, {'10': 6.6, '5': 8.4, '2': 9.8}[n], 4)):
            pair = slabs(m, name, 'y', (x, 0), r, 10.6, 23.9, turns(True, 'copper', pitch, 0.5 if pitch == 2 else 0.58), cut=0.72)
            for b in pair:
                b.key = f'{b.name}_{r}'
            for j, y in enumerate((9.5, 23.8)):
                q = r + 0.4
                m.box('Flange' + name, (x - q, y, -q * 0.86), (x + q, y + 1.2, q * 0.86), metal('ceramic', 0.7), key=f'Flange{name}{j}_{r}')
        for side, x in (('W', -12), ('E', 38)):
            m.box('Case' + side, (x, 4, -7), (x + 6, 25.5, 7), bound(metal('iron', 0.5), 'brass', 2))
            for i, z in enumerate((-3.5, 3.5)):  # insulators
                m.box('Insulator' + side, (x + 1, 25.5, z - 2), (x + 5, 30, z + 2), {'side': ribbed(), 'all': ceramic()}, key=f'Insulator{side}{i}')
                m.box('Ball' + side, (x + 1.5, 30, z - 1.5), (x + 4.5, 32, z + 1.5), BRASS, key=f'Ball{side}{i}')
            socket(m, side, 'blue', 11.8, ox=32)
        # tap plate
        m.box('TapPlate', (3, 1.8, 11), (29, 11.8, 13), {'front': over(ceramic(v=0.76), text('10', 3, 4, 'dark', 0.25), text('5', 14, 4, 'dark', 0.25), text('2', 21, 4, 'dark', 0.25), lambda c: c.bevel(0.1, 0.2)),
                                                        'all': metal('brass', 0.5)}, ao=False)
        m.box('TapFoot', (6, 3.5, 6), (26, 9, 11), DARK)
        x = {'10': 9.5, '5': 18.5, '2': 25.5}[n]
        m.box('TapFrame', (x - 5 if n == '10' else x - 3, 2.6, 13), (x + 4 if n == '10' else x + 3, 11.4, 13.4),
              {'front': lambda c: c.fill('red', 0.6).bevel(0.2, 0.2).hole((1, 1, c.w - 2, c.h - 2)), 'all': None}, key='TapFrame_' + n)
        m.box('TapKnob', (x - 2.5, 10.5, 11.5), (x + 2.5, 14.5, 15), metal('red', 0.55), key='TapKnob')
    return looks


def converter_frame(m, west, east):
    m.box('Base', (-11.5, 0, -11), (11.5, 3, 11), wood('darkwood', 0.52))
    socket(m, 'W', west)
    socket(m, 'E', east)


def inverter():
    sh = sheet('Inverter')
    m = Model('Inverter', sh)
    converter_frame(m, 'copper', 'blue')
    m.box('BodyW', (-11, 3, -9.5), (0, 24, 9), {'right': None, 'all': bound(wood('wood', 0.52, plank=7), 'copper', sides='tbl'),
                                              'left': bound(wood('wood', 0.52, plank=7), 'copper'), 'back': bound(wood('wood', 0.52, plank=7), 'copper', sides='tbr')})
    m.box('BodyE', (0, 3, -9.5), (11, 24, 9), {'left': None, 'all': bound(metal('blue', 0.44), 'steel', sides='tbr'),
                                             'right': bound(metal('blue', 0.44), 'steel'), 'back': bound(metal('blue', 0.44), 'steel', sides='tbl')})
    m.box('Seam', (-1.5, 2.6, -10), (1.5, 24.6, 9.5), over(BRASS, lambda c: [c.rivet(1, y, size=1) for y in range(2, c.h, 5)] and None))
    m.box('ScreenFrame', (-9, 7, 8.5), (9, 21, 11.5), over(metal('brass', 0.52), lambda c: c.rivets(0, size=2) if c.face == 'front' else None))
    m.box('Screen', (-7, 9, 11.5), (7, 19, 11.9), {'front': screen('lime'), 'all': None}, shade='fullbright')
    m.box('FinBase', (-9.5, 24, -7.5), (9.5, 26, 7.5), DARK)
    for i in range(5):
        x = -9 + i * 4
        m.box('Fin', (x, 26, -7), (x + 2, 31.5, 7), {'all': metal('steel', 0.5), 'top': metal('steel', 0.65)}, key=f'Fin{i}')
    return m


def arc_glass(c):
    """Mercury arc behind glass: violet light, brightest over the pool."""
    c.fill('purple', 0.42).glow(c.w / 2, c.h - 3, c.h * 1.05, 'violet', 0.98, 0.62)
    if c.face in ('front', 'back', 'left', 'right'):
        for y in range(c.h - 3):  # the arc itself, wandering
            x = c.w / 2 + 1.6 * math.sin(y * 0.8) - 0.5
            c.px(x, y, v=0.97, ramp='spark').px(x + 1, y, v=0.86, ramp='spark')
        c.add(-0.16, (0, 0, 1, c.h)).add(-0.2, (c.w - 1, 0, 1, c.h))
        for y in range(2, min(8, c.h)):
            c.px(2, y, dv=0.2)
    c.light()


def rectifier():
    sh = sheet('Rectifier')
    m = Model('Rectifier', sh)
    converter_frame(m, 'blue', 'copper')
    m.box('ColumnW', (-11, 3, -9), (-7.5, 26, 9), bound(metal('blue', 0.44), 'steel'))
    m.box('ColumnE', (7.5, 3, -9), (11, 26, 9), bound(wood('wood', 0.52, plank=7), 'copper'))
    m.box('Floor', (-7.5, 3, -9), (7.5, 7.5, 9), {'ends': None, 'all': over(IRON_P, lambda c: c.rivets(1, every=6))})
    m.box('Cup', (-4, 7.5, -4), (4, 10, 4), BRASS)

    def lid(c):
        metal('iron', 0.5)(c)
        c.rivets(2)
        if c.face == 'top':
            for (x, w), s, r in zip(((2, 6), (15, 6)), ('ac', 'dc'), ('spark', 'copper')):
                art = {'ac': ['.##...', '#..#.#', '....#.'], 'dc': ['######', '......', '##..##']}[s]
                for j, row in enumerate(art):
                    for i, q in enumerate(row):
                        if q == '#':
                            c.px(x + i, c.h // 2 - 1 + j, v=0.8, ramp=r).px(x + i, c.h // 2 + j, dv=0)
            for i in range(4):
                c.px(9 + i, c.h // 2, v=0.85, ramp='brass')
            c.px(11, c.h // 2 - 1, v=0.85, ramp='brass').px(11, c.h // 2 + 1, v=0.85, ramp='brass')
        elif c.face in ('front', 'back'):
            c.gradient(0.05, -0.05)
    m.box('Lid', (-11.5, 26, -9.5), (11.5, 30, 9.5), lid)
    slabs(m, 'Glass', 'y', (0, 0), 6, 10, 21, arc_glass, cut=0.7)
    for n in m.root.children[-2:]:
        n.shade = 'fullbright'
    m.box('GlassTop', (-3, 21, -3), (3, 24, 3), light('violet', 0.6), shade='fullbright')
    m.box('Cap', (-4, 24, -4), (4, 26, 4), BRASS)
    for i, x in enumerate((-7.5, 5.8)):  # anode arms
        m.box('Anode', (x, 15, -1.5), (x + 1.7, 18, 1.5), COPPER_P, key=f'Anode{i}')
    return m


def splitter():
    sh = sheet('Cable_Splitter')
    m = Model('Cable_Splitter', sh)
    m.box('Foot', (-8, 0, -8), (8, 4, 8), stone('stone', 0.5))
    m.box('Neck', (-5, 4, -5), (5, 8, 5), DARK)
    m.box('Body', (-9, 8, -9), (9, 24, 9), bound(wood('wood', 0.52, plank=8), 'brass'))

    def cover(c):
        ceramic(v=0.72)(c)
        if c.face != 'top':
            return
        # the inlaid fork: one cable in from the west, wire a to the north, b to the south
        for x in range(0, 8):
            c.px(x, 6, v=0.6, ramp='red').px(x, 7, v=0.34, ramp='red').px(x, 8, v=0.6, ramp='blue').px(x, 9, v=0.34, ramp='blue')
        for y in range(0, 8):
            c.px(8, y, v=0.6, ramp='red').px(9, y, v=0.4, ramp='red')
            c.px(8, c.h - 1 - y, v=0.6, ramp='blue').px(9, c.h - 1 - y, v=0.4, ramp='blue')
    m.box('Cover', (-7.5, 24, -7.5), (7.5, 27, 7.5), cover)
    socket(m, 'W', 'iron', 9)
    terminal(m, 'N', 'red', 9)
    terminal(m, 'S', 'blue', 9)
    m.box('Cap', (9, 11, -5), (11, 21, 5), over(BRASS, lambda c: c.rivets(1)))
    return m


# ==================================================================== protection and switching
def lever_slot(c):
    """Front plate of the breakers: a long slot, I above, O below."""
    ceramic(v=0.74)(c)
    c.fill('dark', 0.1, (c.w // 2 - 2, 2, 4, c.h - 4))
    c.add(0.1, (c.w // 2 + 2, 2, 1, c.h - 4))


def lever(m, on, pivot, name='Lever', knob='red', length=9, state=''):
    """A chunky handle on a front plate: up = closed, down = open."""
    g = m.group(name, pivot, ('x', -52 if on else 58))
    m.box(name + 'Stem', (-1.5, -1.5, 0), (1.5, 1.5, length), metal('steel', 0.55), parent=g, key=name + 'Stem' + state)
    m.box(name + 'Grip', (-4, -2.5, length), (4, 2.5, length + 5), metal(knob, 0.55), parent=g, key=name + 'Grip' + state)
    return g


def flag(on):
    """The indicator window: green = closed, red = tripped."""
    return light('lime' if on else 'alarm', 0.62)


def breaker():
    sh = sheet('Breaker')
    looks = {}
    for look, on in (('Closed', True), ('Tripped', False)):
        m = looks[look] = Model('Breaker_' + look, sh)
        m.box('Foot', (-10, 0, -9), (10, 3, 9), wood('darkwood', 0.52))
        m.box('Body', (-9, 3, -8), (9, 27, 5), {'all': bound(metal('dark', 0.55), 'brass'),
                                              'back': over(bound(metal('dark', 0.55), 'brass'), lambda c: c.vents((5, 7, c.w - 10, 10), 4))})
        m.box('Crown', (-6.5, 27, -6), (6.5, 30, 3), bound(metal('dark', 0.55), 'brass', 1))
        m.box('Plate', (-6, 5, 5), (6, 21, 6.5), {'front': lever_slot, 'all': ceramic()})
        lever(m, on, (0, 13, 5.5), length=5, state=look)
        m.box('FlagFrame', (-6, 22, 5), (6, 26, 6), metal('brass', 0.5))
        m.box('Flag', (-5, 22.6, 6), (5, 25.6, 6.3), {'front': flag(on), 'all': None}, shade='fullbright', key='Flag' + look)
        terminal(m, 'W', 'ceramic', 9)
        terminal(m, 'E', 'ceramic', 9)
    return looks


def rcd():
    sh = sheet('Rcd')
    looks = {}
    for look, on in (('Closed', True), ('Tripped', False)):
        m = looks[look] = Model('Rcd_' + look, sh)
        m.box('Foot', (-11, 0, -10), (11, 3, 10), wood('darkwood', 0.52))
        m.box('Body', (-11, 3, -9), (11, 28, 4), {'all': bound(metal('iron', 0.5), 'brass'),
                                                 'back': over(bound(metal('iron', 0.5), 'brass'), lambda c: c.vents((5, 7, c.w - 10, 11), 5))})
        m.box('Roof', (-12, 28, -10), (12, 31, 5), over(metal('copper', 0.48), lambda c: c.rivets(1, 'brass', every=8) if c.face == 'top' else None))
        socket(m, 'W')
        socket(m, 'E')
        # the summation coil that compares the two currents
        ring = turns(False, 'copper', 2, 0.52)
        x, y = -4, 15
        m.box('RingT', (x - 4, y + 4, 4), (x + 4, y + 7, 8), ring)
        m.box('RingB', (x - 4, y - 7, 4), (x + 4, y - 4, 8), ring)
        m.box('RingL', (x - 7, y - 4, 4), (x - 4, y + 4, 8), turns(True, 'copper', 2, 0.52))
        m.box('RingR', (x + 4, y - 4, 4), (x + 7, y + 4, 8), turns(True, 'copper', 2, 0.52))
        for i, (sx, sy) in enumerate(((-1, 1), (1, 1), (-1, -1), (1, -1))):
            m.box('RingC', (x + sx * 4.6 - 1.7, y + sy * 4.6 - 1.7, 4), (x + sx * 4.6 + 1.7, y + sy * 4.6 + 1.7, 7.6), metal('copper', 0.42), key=f'RingC{i}')
        m.box('Test', (x - 2.5, y - 2.5, 4), (x + 2.5, y + 2.5, 7), {'front': over(metal('yellow', 0.6), text('T')), 'all': metal('yellow', 0.5)})
        m.box('Plate', (4.5, 6, 4), (10, 21, 5.2), {'front': lever_slot, 'all': ceramic()})
        g = m.group('Lever', (7.2, 13.5, 4.5), ('x', -48 if on else 52))
        m.box('LeverStem', (-1, -1, 0), (1, 1, 4.5), metal('steel', 0.55), parent=g, key='Stem' + look)
        m.box('LeverGrip', (-2.5, -2, 4.5), (2.5, 2, 9), metal('red', 0.55), parent=g, key='Grip' + look)
        m.box('FlagFrame', (4, 22, 4), (10.4, 26, 5), metal('brass', 0.5))
        m.box('Flag', (4.8, 22.6, 5), (9.6, 25.4, 5.3), {'front': flag(on), 'all': None}, shade='fullbright', key='Flag' + look)
    return looks


def knife_switch():
    sh = sheet('Switch')
    looks = {}
    for look, on in (('Off', False), ('On', True)):
        m = looks[look] = Model('Switch_' + look, sh)
        board(m, 4, bound(stone('slate', 0.52), 'brass', 1, rivets=False), x=15.5, z=9)
        posts(m)
        m.box('Label', (-7, 4, 1), (7, 5, 8), {'top': over(ceramic(v=0.76), text('O', 2, 1, 'red', 0.4), text('I', 9, 1, 'green', 0.4)), 'all': ceramic()}, ao=False)
        for i, z in enumerate((-3.2, 1.4)):
            m.box('Hinge', (-10, 13.5, z), (-4.5, 20, z + 1.8), COPPER_P, key=f'Hinge{i}')
            m.box('Jaw', (5, 13.5, z), (10, 20.5, z + 1.8), COPPER_P, key=f'Jaw{i}')
        g = m.group('Blade', (-7, 16.5, 0), None if on else ('z', 46))
        m.box('BladeBar', (-1.5, -2, -1.2), (15.8, 2, 1.2), over(metal('copper', 0.6), lambda c: c.scratches(3)), parent=g, key='Bar' + look)
        m.box('GripStem', (8, 2, -1.4), (11, 3.5, 1.4), BRASS, parent=g, key='GripStem' + look)
        m.box('Grip', (7, 3.5, -7), (12, 8, 7), {'all': metal('red', 0.52), 'side': over(metal('red', 0.52), lambda c: c.fill('brass', 0.6, (0, 0, 2, c.h)).fill('brass', 0.5, (c.w - 2, 0, 2, c.h)) if c.w > 9 else None)},
              parent=g, key='Grip' + look)
    return looks


def fuse():
    sh = sheet('Fuse')
    looks = {}
    for look, whole in (('Closed', True), ('Blown', False)):
        m = looks[look] = Model('Fuse_' + look, sh)
        board(m, 4, x=15.5, z=8)
        posts(m)

        def tube(c, whole=whole):
            c.fill('glass', 0.62 if whole else 0.42).round_(0.14, False, 0.3).blotch(0.03, 5).bevel(0.12, 0.12)
            y = c.h // 2
            if whole:  # a copper strip with a narrow neck that melts first
                for x in range(c.w):
                    n = 1 if abs(x + 0.5 - c.w / 2) < 2 else 2
                    for d in range(-n, n + 1):
                        c.px(x, y + d, v=0.78 if d == -n else 0.6 if d < n else 0.36, ramp='copper')
                c.glint(amp=0.14)
            else:
                c.stain('dark', 0.55, 5, v=0.26).disc(c.w / 2, y + 0.5, 4, 'dark', 0.1)
                for x in range(c.w):
                    k = abs(x + 0.5 - c.w / 2)
                    if k > 2.5:
                        for d in range(-2 if k > 4 else 0, 3):
                            c.px(x, y + d, v=0.5 - 0.09 * d if k > 3.5 else 0.6, ramp='copper' if k > 3.5 else 'fire')
        slabs(m, 'Tube', 'x', (19, 0), 7, -6, 6, tube, cut=0.75)
        for n in m.root.children[-2:]:
            n.key = n.name + look
        cap = over(metal('brass', 0.54), lambda c: c.rivets(1, size=1) if c.w > 5 else c.seam(x=c.w - 1))
        for i, x in enumerate((-10.5, 5.5)):
            slabs(m, f'Cap{i}', 'x', (19, 0), 7.8, x, x + 5, cap, cut=0.75)
    return looks


def relay():
    sh = sheet('Relay')
    looks = {}
    for look, on in (('Open', False), ('Closed', True)):
        m = looks[look] = Model('Relay_' + look, sh)
        m.box('Board', (-15, 0, -15), (15, 4, 15), {'all': bound(wood('darkwood', 0.55, plank=8), 'brass', 1, rivets=False), 'top': bound(wood('darkwood', 0.55, plank=8), 'brass', 2)})
        for side, x, z, mark in (('W', -12.5, 0, 0), ('E', 12.5, 0, 0), ('N', 0, -12.5, 1), ('S', 0, 12.5, 1)):
            m.box('Post' + side, (x - 3, 4, z - 3), (x + 3, 13, z + 3), {'side': ribbed(), 'all': ceramic()} if not mark else {'side': rod('copper', 0.45), 'all': COPPER_P})
            m.box('Terminal' + side, (x - 3.5 if x else -3, 13, z - 3.5 if z else -3), (x + 3.5 if x else 3, 19, z + 3.5 if z else 3), {FACE_OF[side]: screw, 'all': BRASS})
        slabs(m, 'Coil', 'y', (0, 0), 7, 5.5, 18.5, turns(True, 'copper', 2, 0.52), cut=0.75)
        for i, y in enumerate((4, 18.4)):
            m.box('Bobbin', (-7.6, y, -7.6), (7.6, y + 1.6, 7.6), metal('dark', 0.55), key=f'Bobbin{i}')
        m.box('Core', (-3.5, 20, -3.5), (3.5, 21.6, 3.5), STEEL)
        m.box('Hinge', (-14, 19, -3), (-10, 24, 3), IRON_P)
        m.box('Contact', (10, 19, -2), (14, 21.6, 2), metal('zinc', 0.7))
        g = m.group('Armature', (-12, 23.2, 0), None if on else ('z', 14))
        m.box('ArmatureBar', (0, -1.6, -4), (26, 1.6, 4), over(metal('red', 0.52), lambda c: c.fill('brass', 0.6, (c.w - 6, 0, 1, c.h)).rivets(1, 'brass', 2) if c.face == 'top' else None), parent=g, key='Bar' + look)
        m.box('ArmatureTip', (22.5, 1.6, -2.5), (26, 3.2, 2.5), COPPER_P, parent=g, key='Tip' + look)
        if on:
            m.box('Spark', (13.6, 20.6, -1), (15, 21.8, 1), light('spark', 0.8), shade='fullbright')
    return looks


def float_switch():
    sh = sheet('Float_Switch')
    looks = {}
    for look, on in (('Open', False), ('Closed', True)):
        m = looks[look] = Model('Float_Switch_' + look, sh)

        def under(c):
            metal('iron', 0.5)(c)
            c.opening(rad=6).rivets(1)
        m.box('Flange', (-9, 0, -9), (9, 4, 9), {'all': IRON_P, 'bottom': under})
        # copper basin, open at the top; the water rises in it
        for i, (a, b) in enumerate((((-12, 4, 11), (12, 13, 13.5)), ((-12, 4, -11), (12, 13, -8.5)), ((-12, 4, -8.5), (-9.5, 13, 11)), ((9.5, 4, -8.5), (12, 13, 11)))):
            m.box('Wall', a, b, over(metal('copper', 0.5), lambda c: c.rivets(1, 'brass', 1, every=5) if min(c.w, c.h) > 7 else None), key=f'Wall{i}')
        m.box('Bottom', (-9.5, 3.8, -8.5), (9.5, 4.8, 11), {'top': metal('patina', 0.4), 'all': None})
        y = 11 if on else 6.5

        def water(c):
            c.fill('water', 0.5).blotch(0.14, 4).bevel(0.2, 0.1)
            for _ in range(5):
                x, yy = c.rng.integers(1, c.w - 4), c.rng.integers(1, c.h - 1)
                c.px(x, yy, v=0.85).px(x + 1, yy, v=0.9).px(x + 2, yy, v=0.78)
        m.box('Water', (-9.5, y - 1.5, -8.5), (9.5, y, 11), {'top': water, 'all': None}, key='Water' + look)
        # switch box bridging the back
        m.box('Box', (-10.5, 12, -9), (10.5, 25, 3.2), {'all': bound(metal('iron', 0.5), 'brass')})
        m.box('BoxLid', (-11.5, 25, -10), (11.5, 28, 4), over(metal('brass', 0.5), lambda c: c.rivets(1, every=9) if c.face == 'top' else None))
        terminal(m, 'W', 'ceramic', 10.5)
        terminal(m, 'E', 'ceramic', 10.5)
        m.box('Lamp', (-9, 19, 3.2), (-4, 23, 4.4), light('lime' if on else 'alarm', 0.6), shade='fullbright', key='Lamp' + look)
        # float on its arm
        g = m.group('Arm', (3, 20, 3.2), ('x', 40 if on else 66))
        m.box('ArmBar', (-1, -1, -1), (1, 1, 8 if on else 10), BRASS, parent=g, key='Arm' + look)
        cy = 13 if on else 9.6
        for i, (a, b) in enumerate(((5, 3.6), (3.6, 5))):
            m.box('Float', (2.5 - a, cy - 4.4 + 0.1 * i, 7 - b - 0.7), (2.5 + a, cy + 4 - 0.1 * i, 7 + b - 0.7),
                  over(metal('red', 0.54), lambda c: c.fill('ceramic', 0.74, (0, c.h // 2, c.w, 2)) if c.face not in ('top', 'bottom') else c.disc(c.w / 2, c.h / 2, 2, 'brass', 0.6, 0.3)), key=f'Float{i}{look}')
        m.box('Bracket', (0.5, 18, 3.2), (5.5, 22, 5), DARK)
    return looks


def diode():
    sh = sheet('Diode')
    m = Model('Diode', sh)
    m.box('Foot', (-11, 0, -8), (11, 4, 8), {'all': wood('darkwood', 0.52), 'ends': log_end()})

    def sign(c):
        ceramic(v=0.76)(c)
        for x in range(2, c.w - 2):  # an arrow from west to east
            h = 0.6 if x < c.w - 7 else (c.w - 2 - x) * 0.62 + 0.4
            for y in range(c.h):
                if abs(y + 0.5 - c.h / 2) <= h + 0.1:
                    c.px(x, y, v=0.5, ramp='red')
    for i, z in enumerate((8, -9.5)):
        m.box('Sign', (-8, 0.6, z), (8, 7.6, z + 1.5), {'front': sign, 'back': lambda c: (sign(c), c.r.__setitem__(slice(None), c.r[:, ::-1].copy()), c.v.__setitem__(slice(None), c.v[:, ::-1].copy())), 'all': BRASS}, key=f'Sign{i}', ao=False)
    for i, x in enumerate((-7.5, 5.5)):
        m.box('Cradle', (x, 4, -5), (x + 3, 9, 5), IRON_P, key=f'Cradle{i}')
    # the symbol itself: a copper arrow running into a bar
    for i, r in enumerate((11, 8.7, 6.4, 4.1)):
        x = -10 + 4 * i
        m.box('Arrow', (x, 16 - r, -r), (x + 4, 16 + r, r), over(metal('copper', 0.54), lambda c: c.fill('brass', 0.6, (0, 0, 1, c.h)) if c.face in ('front', 'top') and c.w < 6 else None), key=f'Arrow{i}')
    m.box('Tip', (6, 14, -2), (8, 18, 2), COPPER_P)
    m.box('Bar', (7, 5, -11), (10.5, 27, 11), over(ceramic(v=0.72), lambda c: c.rivets(2, 'brass') if c.w > 8 and c.h > 8 else None))
    terminal(m, 'W', 'red', 10)
    terminal(m, 'E', 'blue', 10.5)
    return m


def ground():
    sh = sheet('Ground')
    m = Model('Ground', sh)
    m.box('Soil', (-9, 0, -9), (9, 2, 9), stone('stone', 0.42))
    m.box('Rod', (-2, 2, -2), (2, 28.5, 2), over(rod('copper', 0.52), lambda c: c.stain('patina', 0.18, 4, (0, c.h - 14, c.w, 14))))
    for i, (r, y) in enumerate(((4.5, 2.5), (8, 5.5), (12, 8.5))):  # the earth sign, in copper plates
        m.box('Plate', (-r, y, -r), (r, y + 2, r), over(metal('copper', 0.52), lambda c: c.stain('patina', 0.3, 4)), key=f'Plate{i}')
    m.box('Clamp', (-5, 11, -5), (5, 21, 5), bound(metal('brass', 0.5), 'brass', 1, 0.6, rivets=False))
    for s in 'WENS':
        terminal(m, s, 'green', 5)
    m.box('TerminalU', (-3, 28.5, -3), (3, 32, 3), {'top': screw, 'all': BRASS})
    return m


def resistor():
    sh = sheet('Resistor')
    looks = {}
    for look, pos, ink in (('R10', 1, 'red'), ('R100', 2, 'red'), ('R1000', 3, 'red'), ('R1', 0, 'red')):
        m = looks[look] = Model('Resistor_' + look, sh)
        for i, x in enumerate((-10, 10)):
            m.box('Foot', (x - 3, 0, -9), (x + 3, 3, 9), {'all': wood('darkwood', 0.52), 'front': log_end(), 'back': log_end()}, key=f'Foot{i}')
            m.box('Stand', (x - 1.5, 3, -8), (x + 1.5, 25.5, 8), over(metal('iron', 0.5), lambda c: c.rivets(2) if c.w > 8 else None), key=f'Stand{i}')
        # wire wound ceramic tube; the slider picks how much of the wire is used
        slabs(m, 'Tube', 'x', (14, 0), 8.5, -8.5, 8.5, turns(False, 'copper', 2, 0.5), cut=0.66)
        for i, x in enumerate((-8.5, 6)):
            slabs(m, f'End{i}', 'x', (14, 0), 9.2, x, x + 2.5, ceramic(v=0.72), cut=0.66)
        m.box('Rail', (-8.5, 25.6 - 1.6, -1.5), (8.5, 27.6 - 1.6, 1.5), rod('steel', 0.6, False), key='Rail' + look)
        x = (-5.2, -1.7, 1.8, 5.3)[pos]
        m.box('Slider', (x - 2.5, 22, -3.5), (x + 2.5, 28, 3.5), BRASS, key='Slider')
        m.box('Knob', (x - 2, 28, -2), (x + 2, 31.5, 2), metal(ink, 0.55), key='Knob')
        label = {'R10': '10', 'R100': '100', 'R1000': '1000', 'R1': '1'}[look]
        m.box('Tag', (-8, 0.5, 8), (8, 7.5, 9.5), {'front': over(ceramic(v=0.76), text(label, ramp='red', v=0.38)), 'all': BRASS}, key='Tag' + look)
        terminal(m, 'W', 'ceramic', 11.5)
        terminal(m, 'E', 'ceramic', 11.5)
    return looks


# ==================================================================== loads
def siren():
    sh = sheet('Siren')
    looks = {}
    for look, on in (('Off', False), ('On', True)):
        m = looks[look] = Model('Siren_' + look, sh)
        m.box('Foot', (-10, 0, -11), (10, 3, 8), wood('darkwood', 0.52))
        m.box('Body', (-9, 3, -10), (9, 20, 4), {'all': bound(metal('red', 0.46), 'brass'), 'back': over(bound(metal('red', 0.46), 'brass'), lambda c: c.vents((4, 5, c.w - 8, 7), 3))})
        terminal(m, 'W', 'ceramic', 9)
        terminal(m, 'E', 'ceramic', 9)
        g = m.group('Horn', (0, 19, 4))
        brass = metal('brass', 0.54)
        m.box('Throat', (-4, -4, -0.5), (4, 4, 2), metal('dark', 0.55), parent=g)
        m.box('Flare', (-6, -6, 2), (6, 6, 4.5), metal('brass', 0.48), parent=g)

        def inside(c):
            c.fill('red', 0.44).blotch(0.05)
            for i in range(5):  # rings running down into the throat
                c.add(-0.07, (2 * i, 2 * i, c.w - 4 * i, c.h - 4 * i)).add(0.05, (2 * i, c.h - 1 - 2 * i, c.w - 4 * i, 1))
        m.box('Mid', (-9, -9, 4.5), (9, 9, 7), {'front': inside, 'all': brass}, parent=g)
        lip = over(brass, lambda c: c.fill('brass', 0.76, (0, 0, c.w, 1)) if c.face == 'front' else None)
        for i, (x, y) in enumerate(((0, 1), (0, -1), (-1, 0), (1, 0))):
            hx, hy = (8, 1.6) if y else (1.6, 8)
            m.box('Bell', (x * 9.9 - hx, y * 9.9 - hy, 6.5), (x * 9.9 + hx, y * 9.9 + hy, 12), lip, parent=g, key=f'Bell{i}')
        for i, (x, y) in enumerate(((-1, 1), (1, 1), (-1, -1), (1, -1))):
            m.box('Corner', (x * 8.2 - 1.6, y * 8.2 - 1.6, 6.7), (x * 8.2 + 1.6, y * 8.2 + 1.6, 11.7), brass, parent=g, key=f'Corner{i}')
        m.box('Bullet', (-2.5, -2.5, 7), (2.5, 2.5, 10.5), brass, parent=g)
        m.box('BeaconBase', (-6, 20, -9), (6, 22, 1), BRASS)
        if on:
            b = m.group('Beacon', (0, 26, -4))

            def lamp(c):
                bright = c.face in ('front', 'back')
                c.glow(c.w / 2, c.h / 2, 7, 'alarm', 1.0 if bright else 0.62, 0.3)
            m.box('BeaconGlass', (-4, -4, -4), (4, 4, 4), {'all': lamp}, parent=b, shade='fullbright', key='GlassOn')
        else:
            m.box('BeaconGlass', (-4, 22, -8), (4, 30, 0), dome_glass('red', 0.42), key='GlassOff')
        m.box('BeaconCap', (-2.5, 30, -6.5), (2.5, 31.5, -1.5), BRASS)
    a = spin('Beacon', 'y', 1, 60)
    a['nodeAnimations'].update(bob('Horn', 'z', 0.5, 6)['nodeAnimations'])
    keys = [{'time': t, 'delta': {'x': 0, 'y': 0, 'z': 0.5 * (i % 2)}, 'interpolationType': 'smooth'} for i, t in enumerate(range(0, 61, 3))]
    a['nodeAnimations']['Horn']['position'] = keys
    return looks, Animation(f'{DIR}Siren/Siren_On.blockyanim', a)


def bolt(m, name, yaw, pts, thick=1.4, ramp='spark'):
    """Lightning: a chain of bright bars through (r, y) points in the half plane turned by yaw. Returns the node names."""
    g = m.group(name, (0, 0, 0), ('y', yaw))
    names = []
    for i, ((x0, y0), (x1, y1)) in enumerate(zip(pts, pts[1:])):
        L = math.hypot(x1 - x0, y1 - y0) + thick * 0.6
        a = math.degrees(math.atan2(-(x1 - x0), y1 - y0))
        cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
        L = max(1.0, round(L))
        n = m.box(name + 'Bar', (cx - thick / 2, cy - L / 2, -thick / 2), (cx + thick / 2, cy + L / 2, thick / 2), light(ramp, 0.85),
                  parent=g, rot=('z', a), shade='fullbright', key=f'Bolt{int(L)}')
        names.append(n.name)
    return names


def tesla():
    sh = sheet('Tesla_Coil')
    looks, flashes = {}, []
    for look, on in (('Off', False), ('On', True)):
        m = looks[look] = Model('Tesla_Coil_' + look, sh)
        m.box('Base', (-14, 0, -14), (14, 6, 14), masonry('stone', 0.5, 10, 6))
        m.box('Cabinet', (-10.5, 6, -10.5), (10.5, 22, 10.5), {'all': bound(wood('wood', 0.52, plank=7), 'brass'), 'front': over(bound(wood('wood', 0.52, plank=7), 'brass'), lambda c: c.panel((5, 4, 11, 8), 'yellow', 0.6, True).glyph('bolt', 8, 5, 'dark', 0.2))})
        terminal(m, 'W', 'ceramic', 10.5)
        terminal(m, 'E', 'ceramic', 10.5)
        # primary: few thick turns, spreading outwards
        m.box('PrimaryLow', (-12.5, 22, -12.5), (12.5, 25.5, 12.5), turns(True, 'copper', 3, 0.5))
        m.box('PrimaryTop', (-10, 25.5, -10), (10, 28.5, 10), turns(True, 'copper', 3, 0.54))
        m.box('Foot', (-7, 28.5, -7), (7, 32, 7), {'side': ribbed(), 'all': ceramic()})
        slabs(m, 'Tower', 'y', (0, 0), 6, 32, 70, turns(True, 'copper', 2, 0.52), cut=0.7)
        for i, y in enumerate((44, 57)):
            m.box('Band', (-6.6, y, -6.6), (6.6, y + 2, 6.6), BRASS, key=f'Band{i}')
        m.box('Neck', (-6.5, 70, -6.5), (6.5, 73, 6.5), {'side': ribbed(), 'all': ceramic()})

        def torus(c):
            metal('steel', 0.6, worn=0.15)(c)
            if c.face in ('top', 'bottom'):
                c.bevel(0.12, 0.12, 2)
            else:
                c.round_(0.16, False, 0.3)
        m.box('TorusA', (-15, 75.5, -9), (15, 83, 9), torus)
        m.box('TorusB', (-9, 75.6, -15), (9, 82.9, 15), torus)
        m.box('TorusC', (-12.4, 75.3, -12.4), (12.4, 83.2, 12.4), torus)
        m.box('TorusD', (-11, 73, -11), (11, 85.4, 11), torus)
        m.box('Ball', (-4, 85.4, -4), (4, 91, 4), over(metal('brass', 0.56), lambda c: c.glint(amp=0.12)))
        m.box('Spike', (-1.2, 91, -1.2), (1.2, 95, 1.2), metal('brass', 0.62))
        if on:
            for i, (yaw, pts) in enumerate((
                    (40, [(13.5, 74), (10.5, 67), (13.5, 61), (9.5, 53), (13, 45), (10, 38), (12, 29)]),
                    (165, [(13, 74), (15, 66), (10, 60), (13.5, 51), (10, 44), (14, 36), (11.5, 27)]),
                    (280, [(13.5, 74), (10, 68), (12.5, 59), (9, 52), (14, 42), (11, 36), (12, 27)]),
                    (100, [(13.5, 76), (10, 66), (12, 62), (7, 58)]), (335, [(13.5, 75), (15, 69), (10.5, 64), (6.8, 46 + 6)]),
                    (225, [(2.5, 90), (7, 92), (9, 87.5), (13, 84)]), (15, [(2.5, 89), (8, 93), (10, 88), (13.5, 83.5)]))):
                flashes.append(bolt(m, f'Arc{i + 1}', yaw, pts, 1.6 if i < 3 else 1.3))
    # every arc strikes at its own moments; two or three are always there
    frames, nodes = 48, {}
    on_at = [((0, 9), (26, 33)), ((10, 19), (36, 44)), ((20, 30), (4, 8)), ((6, 12), (31, 37)), ((15, 21), (42, 48)), ((0, 5), (22, 28)), ((12, 17), (38, 43))]
    for names, spans in zip(flashes, on_at):
        keys = [{'time': t, 'delta': any(a <= t < b for a, b in spans)} for t in sorted({0, frames} | {t for s in spans for t in s})]
        keys[-1]['delta'] = keys[0]['delta']
        for n in names:
            nodes[n] = {'shapeVisible': keys}
    return looks, Animation(f'{DIR}Tesla_Coil/Tesla_Coil_On.blockyanim', animation(nodes, frames))


# ==================================================================== lamps
STAGES = ['Off'] + ['Glow%d' % i for i in range(1, 6)] + ['Burnt']
STAGE_OF = {n: 1 if n <= 2 else 2 if n <= 5 else 3 if n <= 8 else 4 if n <= 12 else 5 for n in range(1, 16)}


def glow_glass(stage, tint='glass', lamp='glow', wire=True, rays=1.0):
    """Lamp glass at one stage of brightness, with the filament behind it. Stage 0 off, 1..5 glowing, 6 burnt."""
    def f(c):
        w, h = c.w, c.h
        up = c.face in ('top', 'bottom')
        cx, cy = w / 2, h / 2 if up else h * 0.46
        if stage in (0, 6):
            c.fill(tint, 0.5 if tint == 'glass' else 0.4).round_(0.1, True).gradient(0.14, -0.16)
            if stage == 0:
                c.glint((1, 1, w - 2, h - 2), 0.2).bevel(0.14, 0.14)
            else:
                c.stain('dark', 0.62, 5, v=0.3).glow(cx, cy, min(w, h) * 0.36, 'dark', 0.12, -0.12).bevel(0.1, 0.12)
                c.lit[:] = 0
                for i, (x, y) in enumerate(((1, 2), (2, 3), (3, 3), (4, 4), (4, 5), (5, 6))):
                    c.px(w - 1 - x, y, v=0.85, ramp='glass')
        else:
            core = (0, 0.42, 0.6, 0.78, 0.92, 1.0)[stage]
            rim = (0, 0.02, 0.17, 0.36, 0.58, 0.78)[stage]
            if lamp != 'glow':  # coloured light keeps its colour: white only at the filament
                core, rim = core * 0.84, rim * 0.62
            c.fill(lamp, rim).glow(cx, cy, math.hypot(w, h) * 0.5 * rays, lamp, core, core - rim)
            c.light()
            for x in range(w):
                c.px(x, 0, dv=0.05).px(x, h - 1, dv=-0.1)
            for y in range(1, h - 1):
                c.px(0, y, dv=-0.05).px(w - 1, y, dv=-0.09)
            if stage < 5:
                for y in range(2, max(3, h // 2)):
                    c.px(2, y, dv=0.14)
        if wire and not up and w >= 8:  # two posts and a coiled filament
            x0, x1, y = int(cx) - 3, int(cx) + 2, int(cy)
            hot = stage in (1, 2, 3, 4, 5)
            post = ('dark', 0.3) if stage < 3 or stage == 6 else (lamp, 0.42 + 0.06 * stage)
            for yy in range(y + 1, h):
                for x in (x0, x1):
                    c.px(x, yy, v=post[1], ramp=post[0])
            for i, x in enumerate(range(x0, x1 + 1)):
                if stage == 6 and i in (2, 3):
                    continue
                c.px(x, y - (i % 2) + (stage == 6 and i in (1, 4)), v=(0.35, 0.86, 0.94, 1, 1, 1, 0.4)[stage], ramp=lamp if hot else 'copper')
    return f


def lit(stage):
    return 'fullbright' if 1 <= stage <= 5 else 'flat'


def lamp_looks(models, hue):
    """The 17 looks: models by stage name, and light levels: look L<n> shines at level n in the lamp's hue (r, g, b of 15)."""
    ms = {'Off': models['Off']}
    looks = {'Off': {}}
    for n in range(1, 16):
        ms[f'L{n}'] = models[f'Glow{STAGE_OF[n]}']
        rgb = ''.join('%x' % round(n * h / 15) for h in hue)
        looks[f'L{n}'] = {'light': '#' + rgb}
        if n >= 13:
            looks[f'L{n}']['sound'] = IDS['SFX_BUZZ']
    ms['Burnt'] = models['Burnt']
    return ms, looks


def bulb(name, tint, lamp, trim='brass'):
    sh = sheet(name, 'Bulb')
    out = {}
    for s, stage in enumerate(STAGES):
        m = out[stage] = Model(f'{name}_{stage}', sh)
        m.box('Board', (-15.5, 0, -7), (15.5, 3.5, 7), {'all': wood('wood', 0.52, plank=7), 'ends': log_end()})
        posts(m, y0=3.5)
        for i, x in enumerate((-9, 5)):  # leads
            m.box('Lead', (x, 4.5, -1), (x + 4, 6.5, 1), rod('copper', 0.55, False), key=f'Lead{i}')
        m.box('Base', (-6, 3.5, -6), (6, 6.5, 6), metal('dark', 0.55))

        def thread(c):
            metal(trim, 0.54)(c)
            if c.face not in ('top', 'bottom'):
                for y in range(1, c.h, 2):
                    c.add(-0.2, (0, y, c.w, 1))
                c.round_(0.12, True)
        m.box('Thread', (-4.5, 6.5, -4.5), (4.5, 12, 4.5), thread)
        g = lambda **k: glow_glass(s, tint, lamp, **k)
        m.box('GlassNeck', (-5.5, 12, -5.5), (5.5, 15.5, 5.5), g(wire=False), shade=lit(s), key='Neck' + stage)
        for b in slabs(m, 'Glass', 'y', (0, 0), 8.5, 15, 28.5, g(), cut=0.66):
            b.shade, b.key = lit(s), b.name + stage
        m.box('GlassTop', (-5, 28.5, -5), (5, 31.2, 5), g(wire=False), shade=lit(s), key='Top' + stage)
    return out


def cage(bars, ramp='dark', w=2, cross=False):
    """An openwork iron cage: a frame, uprights and a hoop; the rest is cut out."""
    def f(c):
        c.fill(ramp, 0.5).blotch(0.08, 3)
        keep = c.v * 0
        W, H = c.w, c.h
        keep[:w, :] = keep[-w:, :] = keep[:, :w] = keep[:, -w:] = 1
        for i in range(1, bars + 1):
            x = round(i * W / (bars + 1))
            keep[:, x - 1:x + 1] = 1
            c.add(0.16, (x - 1, 0, 1, H))
        if cross:
            for y in range(H):
                x = round(y * (W - 1) / (H - 1))
                for q in (x, x - 1, W - 1 - x, W - x):
                    if 0 <= q < W:
                        keep[y, q] = 1
        else:
            keep[H // 2 - 1:H // 2 + 1, :] = 1
            c.add(0.14, (0, H // 2 - 1, W, 1))
        c.bevel(0.2, 0.15)
        c.a[keep == 0] = 0
    return f


def lamp_mains():
    sh = sheet('Lamp_Mains')
    out = {}
    for s, stage in enumerate(STAGES):
        m = out[stage] = Model('Lamp_Mains_' + stage, sh)
        m.box('Base', (-11, 0, -11), (11, 5, 11), {'all': stone('stone', 0.5), 'top': stone('stone', 0.5)})
        m.box('BaseRing', (-10, 5, -10), (10, 7.5, 10), over(BRASS, lambda c: c.rivets(0, size=2, every=8) if c.h < 4 else None))
        for side, x in (('W', -10.5), ('E', 8.5)):
            m.box('Side' + side, (x, 7.5, -5), (x + 2, 24, 5), over(metal('iron', 0.5), lambda c: c.rivets(1) if c.w > 5 else None))
        terminal(m, 'W', 'ceramic', 10.5)
        terminal(m, 'E', 'ceramic', 10.5)
        m.box('Glass', (-6.5, 7.5, -6.5), (6.5, 24, 6.5), glow_glass(s, 'glass', 'glow'), shade=lit(s), key='Glass' + stage, ao=False)
        n = m.box('Cage', (-8.5, 7.5, -8.5), (8.5, 24, 8.5), {'all': cage(2), 'top': None, 'bottom': None})
        n.double = True
        m.box('Roof', (-11, 24, -11), (11, 27, 11), over(metal('iron', 0.5), lambda c: c.rivets(1, 'brass', every=7) if c.h > 4 else None))
        m.box('RoofTop', (-7, 27, -7), (7, 30, 7), metal('iron', 0.55))
        m.box('Finial', (-2.5, 30, -2.5), (2.5, 32, 2.5), BRASS)
    return out


def street_lamp():
    sh = sheet('Street_Lamp')
    out = {}
    for s, stage in enumerate(STAGES):
        m = out[stage] = Model('Street_Lamp_' + stage, sh)
        m.box('Plinth', (-10, 0, -10), (10, 6, 10), masonry('stone', 0.5, 9, 6))
        m.box('Foot', (-7, 6, -7), (7, 22, 7), {'all': bound(metal('iron', 0.5), 'brass'), 'front': over(bound(metal('iron', 0.5), 'brass'), lambda c: c.panel((4, 3, 6, 10), 'yellow', 0.6, True).glyph('bolt', 5, 5, 'dark', 0.2))})
        terminal(m, 'W', 'ceramic', 7)
        terminal(m, 'E', 'ceramic', 7)
        m.box('FootTop', (-5, 22, -5), (5, 25, 5), BRASS)
        m.box('Post', (-3, 25, -3), (3, 62, 3), over(rod('iron', 0.5), lambda c: c.add(-0.12, (c.w // 2, 0, 1, c.h))))
        for i, y in enumerate((33, 54)):
            m.box('Ring', (-4, y, -4), (4, y + 2.5, 4), BRASS, key=f'Ring{i}')
        m.box('Bar', (-9, 57.5, -1.2), (9, 60, 1.2), rod('iron', 0.55, False))
        for i, x in enumerate((-11, 8.5)):
            m.box('BarEnd', (x, 57, -1.8), (x + 2.5, 60.5, 1.8), BRASS, key=f'BarEnd{i}')
        m.box('Cup', (-5, 62, -5), (5, 65, 5), metal('iron', 0.55))
        m.box('CupTop', (-7.5, 65, -7.5), (7.5, 67, 7.5), BRASS)
        m.box('GlassLow', (-6, 67, -6), (6, 72, 6), glow_glass(s, 'glass', 'glow', wire=False), shade=lit(s), key='Low' + stage, ao=False)
        m.box('Glass', (-7.5, 72, -7.5), (7.5, 84, 7.5), glow_glass(s, 'glass', 'glow'), shade=lit(s), key='Glass' + stage, ao=False)
        for nm, r, y0, y1 in (('CageLow', 7.2, 67, 72), ('Cage', 9, 72, 84)):
            n = m.box(nm, (-r, y0, -r), (r, y1, r), {'all': cage(1, cross=nm == 'Cage', w=2 if nm == 'Cage' else 1), 'top': None, 'bottom': None if nm == 'CageLow' else (lambda c: c.fill('dark', 0.5).bevel().hole((3, 3, c.w - 6, c.h - 6)))})
            n.double = True
        m.box('Roof', (-11, 84, -11), (11, 87, 11), over(metal('iron', 0.5), lambda c: c.rivets(1, 'brass', every=7) if c.h > 4 else None))
        m.box('RoofMid', (-8, 87, -8), (8, 90, 8), metal('iron', 0.52))
        m.box('RoofTop', (-4.5, 90, -4.5), (4.5, 92.5, 4.5), metal('iron', 0.55))
        m.box('Finial', (-1.8, 92.5, -1.8), (1.8, 96, 1.8), BRASS)
    return out


def floodlight():
    sh = sheet('Floodlight')
    out = {}
    for s, stage in enumerate(STAGES):
        m = out[stage] = Model('Floodlight_' + stage, sh)
        m.box('Base', (-13, 0, -9), (13, 4, 9), {'all': wood('darkwood', 0.52), 'ends': log_end()})
        m.box('Plate', (-9, 4, -6), (9, 6, 6), IRON_P)
        for side, x in (('W', -13), ('E', 11)):
            m.box('Arm' + side, (x, 4, -4.5), (x + 2, 23, 4.5), over(metal('iron', 0.5), lambda c: c.rivets(1) if c.w > 5 else None))
        terminal(m, 'W', 'ceramic', 13)
        terminal(m, 'E', 'ceramic', 13)
        g = m.group('Head', (0, 17.5, 0), ('x', -12))
        slabs(m, 'Drum', 'z', (0, 0), 10.8, -4, 5, metal('brass', 0.5), cut=0.78)
        for n in m.root.children[-2:]:
            m.root.children.remove(n)
            g.children.append(n)
        m.box('Back', (-7, -7, -8.5), (7, 7, -4), over(metal('dark', 0.55), lambda c: c.vents((3, 3, c.w - 6, c.h - 6), 4) if c.face == 'back' else None), parent=g)

        def lens(c, s=s):
            glow_glass(s, 'glass', 'glow', wire=False, rays=0.9)(c)
            for x in range(3, c.w, 4):  # ribs of the lens
                c.add(-0.07 if s else -0.1, (x, 1, 1, c.h - 2)).add(0.05, (x + 1, 1, 1, c.h - 2))
            for y in range(c.h):
                for x in range(c.w):
                    if abs(x + 0.5 - c.w / 2) + abs(y + 0.5 - c.h / 2) > (c.w + c.h) / 2 - 3.4:
                        c.px(x, y, v=0.45, ramp='brass')
        m.box('Rim', (-9.6, -9.6, 4.5), (9.6, 9.6, 7), metal('brass', 0.58), parent=g)
        m.box('Lens', (-8, -8, 7), (8, 8, 8), {'front': lens, 'all': metal('brass', 0.5)}, parent=g, shade=lit(s), key='Lens' + stage)
        m.box('Hood', (-9.6, 9.6, 3), (9.6, 11.4, 12.5), metal('iron', 0.5), parent=g)
        for i, x in enumerate((-9.9, 8.6)):
            m.box('HoodSide', (x, 3, 6.9), (x + 1.3, 9.8, 11.5), metal('iron', 0.5), parent=g, key=f'HoodSide{i}')
    return out


# ==================================================================== specs
def define():
    v, a = voltage_sources(), current_sources()
    full = [((-16, 0, -12), (16, 32, 12))]
    device('Hydro_Voltage_Source', 'VoltageSource', 'DC Voltage Source',
           'Holds a steady direct voltage between its two terminals: minus west, plus east. Use it to choose 24, 120, 230 or 12 volts.',
           v['dc'], [(COPPER, 3), (IRON, 2), (PLANKS, 2)], boxes=full, sound=CLICK)
    device('Hydro_Ac_Voltage_Source', 'AcVoltageSource', 'AC Voltage Source',
           'Holds a steady alternating voltage (50 Hz) between its two terminals. Use it to choose 24, 120, 230 or 12 volts.',
           v['ac'], [(COPPER, 2), (IRON, 3), (COIL, 1)], boxes=full, sound=CLICK)
    device('Hydro_Current_Source', 'CurrentSource', 'DC Current Source',
           'Pushes a steady direct current out of its east terminal, up to 250 volts. Use it to choose 1, 5, 10 or 0.1 amps.',
           a['dc'], [(COIL, 1), (IRON, 1), (PLANKS, 2)], boxes=full, sound=CLICK)
    device('Hydro_Ac_Current_Source', 'AcCurrentSource', 'AC Current Source',
           'Pushes a steady alternating current (50 Hz) through its circuit, up to 250 volts. Use it to choose 1, 5, 10 or 0.1 amps.',
           a['ac'], [(COIL, 2), (IRON, 2)], boxes=full, sound=CLICK)

    device('Hydro_Transformer', 'Transformer', 'Transformer',
           'Changes alternating voltage: the west cable has 10, 5 or 2 times the voltage of the east cable. Use it to choose. Direct current does not pass.',
           transformer(), [(IRON, 4), (COIL, 2), (PLANKS, 1)], size=(2, 1, 1), boxes=[((-16, 0, -12), (48, 32, 13))], heavy=True, sound=CLICK)
    device('Hydro_Inverter', 'Inverter', 'Inverter',
           'Turns direct current from the west cable into alternating current on the east cable, at 10 times the voltage.',
           inverter(), [(IRON, 2), (COIL, 1), (CIRCUIT, 1)], boxes=[((-16, 0, -11), (16, 32, 12))], heavy=True)
    device('Hydro_Rectifier', 'Rectifier', 'Rectifier',
           'A mercury arc tube that turns alternating current from the west cable into direct current on the east cable.',
           rectifier(), [(COPPER, 2), (IRON, 2), (SAP, 1)], boxes=[((-16, 0, -11), (16, 30, 11))], heavy=True,
           looks={'default': {'light': '#314'}})
    device('Hydro_Cable_Splitter', 'Splitter', 'Cable Splitter',
           'Splits the cable on its west side into two bare wires: a to the north (red) and b to the south (blue).',
           splitter(), [(COPPER, 1), (PLANKS, 1), (SAP, 1)], out=2, boxes=[((-16, 0, -16), (11, 27, 16))])

    device('Hydro_Breaker', 'Breaker', 'Circuit Breaker',
           'Opens the circuit when more than 16 amps flow. Use it to close it again, or to open it by hand.',
           breaker(), [(COPPER, 1), (IRON, 1), (ROCK, 1)], boxes=[((-16, 0, -9), (16, 30, 12))], sound=CLICK, icon='Closed')
    device('Hydro_Rcd', 'Rcd', 'Residual Current Device',
           'Opens its cable when current leaks away, for example through somebody touching a wire. Use it to close or open it.',
           rcd(), [(COPPER, 2), (IRON, 1), (COIL, 1)], boxes=[((-16, 0, -10), (16, 31, 12))], sound=CLICK, icon='Closed')
    device('Hydro_Switch', 'Switch', 'Knife Switch', 'Use it to switch the current on or off.',
           knife_switch(), [(COPPER, 1), (PLANKS, 1), (ROCK, 1)], boxes=[((-16, 0, -9), (16, 25, 9))], sound=CLICK)
    device('Hydro_Fuse', 'Fuse', 'Fuse', 'Melts when more than 10 amps flow and protects the rest of the circuit. Use it with a wire in your hand to mend it.',
           fuse(), [(COPPER, 1), (PLANKS, 1), (SAP, 1)], out=2, boxes=[((-16, 0, -8), (16, 27, 8))], icon='Closed')
    device('Hydro_Relay', 'Relay', 'Relay',
           'A switch worked by current: a small current through its coil (north to south) closes the contact between west and east.',
           relay(), [(COIL, 1), (IRON, 1), (PLANKS, 1)], boxes=[((-16, 0, -16), (16, 27, 16))], icon='Open')
    device('Hydro_Float_Switch', 'FloatSwitch', 'Float Switch',
           'Put it on top of a tank or an open pipe end: the wire contact closes when the water below rises to it.',
           float_switch(), [(COPPER, 2), (IRON, 1), (PLANKS, 1)], boxes=[((-16, 0, -11), (16, 28, 14))], icon='Closed')
    device('Hydro_Diode', 'Diode', 'Diode', 'Lets current pass from west to east only, the way its arrow points.',
           diode(), [(COPPER, 1), (IRON, 1), (CHARCOAL, 1)], boxes=[((-16, 0, -11), (16, 27, 11))])
    device('Hydro_Ground', 'Ground', 'Grounding Rod', 'Connects every wire that touches it to the earth.',
           ground(), [(COPPER, 2), (ROCK, 1)], boxes=[((-16, 0, -16), (16, 32, 16))])
    device('Hydro_Resistor', 'Resistor', 'Slide Resistor',
           'Limits the current. Use it to move the slider to 10, 100, 1000 or 1 ohms. Explodes above 100 watts.',
           resistor(), [(COPPER, 1), (ROCK, 1), (CHARCOAL, 1)], boxes=[((-16, 0, -10), (16, 31, 10))], sound=CLICK, icon='R10')

    m, anim = siren()
    device('Hydro_Siren', 'Siren', 'Siren', 'Howls and flashes as long as it gets enough power (about 12 volts).',
           m, [(COPPER, 2), (IRON, 1), (MAGNET, 1)], boxes=[((-16, 0, -11), (16, 32, 16))],
           looks={'On': {'anim': anim, 'sound': IDS['SFX_SIREN'], 'light': '#d32'}})
    m, anim = tesla()
    device('Hydro_Tesla_Coil', 'TeslaCoil', 'Tesla Coil',
           'Throws lightning at every creature near it while it gets enough power (230 volts). Keep your distance.',
           m, [(COIL, 4), (IRON, 3), (ROCK, 4), (CIRCUIT, 1)], size=(1, 3, 1), heavy=True,
           boxes=[((-16, 0, -14), (16, 28, 14)), ((-7, 28, -7), (7, 73, 7)), ((-15, 73, -15), (15, 96, 15))],
           looks={'On': {'anim': anim, 'sound': IDS['SFX_TESLA'], 'light': '#79e'}})

    box = [((-16, 0, -8), (16, 31, 8))]
    lamps = 'Shines the brighter, the more power it gets: full light at 12 volts. Too much power burns it out.'
    ms, looks = lamp_looks(bulb('Bulb', 'glass', 'glow'), (15, 15, 13))
    device('Hydro_Bulb', 'Bulb', 'Light Bulb', lamps, ms, [(COPPER, 1), (SAP, 1), (CHARCOAL, 1)], out=2, boxes=box, looks=looks, icon='L10')
    for name, tint, lamp, hue, dye in (('Red', 'red', 'alarm', (15, 3, 2), COPPER), ('Green', 'green', 'lime', (4, 15, 3), SAP), ('Blue', 'blue', 'spark', (4, 7, 15), SILVER),
                                       ('Amber', 'orange', 'fire', (15, 9, 2), GOLD), ('Purple', 'purple', 'violet', (11, 4, 15), BRONZE)):
        ms, looks = lamp_looks(bulb('Bulb_' + name, tint, lamp), hue)
        device('Hydro_Bulb_' + name, 'Bulb', name + ' Light Bulb', lamps, ms, [('Hydro_Bulb', 4), (dye, 1)], out=4, boxes=box, looks=looks, icon='L10')
    ms, looks = lamp_looks(lamp_mains(), (15, 15, 13))
    device('Hydro_Lamp_Mains', 'Bulb', 'Mains Lantern', 'A caged lamp for 230 volts. Shines the brighter, the more power it gets.',
           ms, [(COPPER, 1), (IRON, 2), (SAP, 1)], out=2, params={'ohms': 880, 'ratedPower': 60, 'maxPower': 150},
           boxes=[((-16, 0, -11), (16, 32, 11))], looks=looks, icon='L10')
    ms, looks = lamp_looks(street_lamp(), (15, 15, 13))
    device('Hydro_Street_Lamp', 'Bulb', 'Street Lamp', 'A tall lamp for 230 volts, wired at its foot. Shines the brighter, the more power it gets.',
           ms, [(IRON, 4), (COPPER, 2), (ROCK, 2)], params={'ohms': 440, 'ratedPower': 120, 'maxPower': 300}, size=(1, 3, 1), heavy=True,
           boxes=[((-16, 0, -10), (16, 24, 10)), ((-4, 24, -4), (4, 62, 4)), ((-11, 62, -11), (11, 96, 11))], looks=looks, icon='L10')
    ms, looks = lamp_looks(floodlight(), (15, 15, 14))
    device('Hydro_Floodlight', 'Bulb', 'Floodlight', 'A strong lamp for 24 volts. Shines the brighter, the more power it gets.',
           ms, [(IRON, 2), (COPPER, 2), (SAP, 1)], params={'ohms': 10, 'ratedPower': 58, 'maxPower': 150},
           boxes=[((-16, 0, -10), (16, 32, 14))], looks=looks, icon='L10')
