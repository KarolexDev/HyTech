"""Held tools, the rubber gloves and the ingredients.

Held things hang on the hand by a piece node called R-Attachment (the player's bone of that name): the origin is
the middle of the fist, +y points up, -z back at the player, +x to the player's left. So faces to read (dials,
screens) are 'back' faces, and flat tools (wrench, cutters) lie in the y-z plane like the vanilla ones. The
position of the piece only counts when the item lies on the ground. 64 units per block."""
import math

from .emit import (item, IRON, COPPER, PLANKS, ROCK, SAP, FIBRE, CHARCOAL, LEATHER, COIL, MAGNET, CELL, PARTS,
                   CIRCUIT)
from .kit import Sheet, Model, rotation
from .paint import metal, wood, log_end, rubber, ceramic, leather, light, over, rod

HAND = 'R-Attachment'


class Held(Model):
    """A model with nodes that snap to the player's bones: `pieces` maps their names to the bone's own offset."""

    def __init__(self, name, sheet, pieces=None):
        super().__init__(name, sheet)
        self.pieces = pieces or {}

    def piece(self, name, pos, offset=(0, 0, 0)):
        self.pieces[name] = offset
        return self.group(name, pos)

    def to_json(self):
        j = super().to_json()

        def walk(n):
            off = self.pieces.get(n['name'])
            if off is not None:
                n['shape']['settings']['isPiece'] = True
                n['shape']['offset'] = dict(zip('xyz', off))
                for c in n.get('children', []):
                    c['position'] = {k: round(c['position'][k] - o, 5) for k, o in zip('xyz', off)}
            for c in n.get('children', []):
                walk(c)
        for n in j['nodes']:
            walk(n)
        return j


class Icon(Model):
    """The same model turned for its icon (icons and previews are drawn from one fixed corner). Never written."""

    def __init__(self, model, yaw=-45, pitch=30, roll=0, move=None):
        """The view to show: yaw, pitch as in kit.render (yaw -45 = from the front right), then a roll in the picture.
        move: {name: (x, y, z)} shifts nodes for the picture."""
        self.move = move or {}
        self.name, self.sheet, self.path, self.model = model.name, model.sheet, model.path, model
        self.turn = rotation([('y', yaw), ('x', pitch), ('z', roll), ('x', -30), ('y', 45)])

    def to_json(self):
        j = self.model.to_json()
        root = j['nodes'][0]
        for n in root.get('children', []):
            for k, d in zip('xyz', self.move.get(n['name'], (0, 0, 0))):
                n['position'][k] += d
        root['orientation'] = dict(zip('xyzw', self.turn))
        return j


def carried(name, s, lift, tilt=0.0):
    """An ingredient that rests on the fist instead of running through it, its top turned towards the player.
    Returns the model and the group to build in; on the ground it stands as built, only tilted."""
    m = Held(name, s)
    return m, m.group('Lift', (0, lift, 0), ('x', -tilt), m.piece(HAND, (0, 13 * math.sin(math.radians(tilt)) - lift, 0)))


def sheet(name):
    return Sheet(name, f'Items/Hydrodynamics/{name}/{name}_Texture.png')


# ==================================================================== small painters
def eight(m, name, x, y, z, paint, parent=None, axis='z', cut=0.3, step=0.12, **kw):
    """An eight-sided disc: two crossed boxes, painted from their common centre so the picture runs on over both.
    x, y, z: (lo, hi) pairs; cut: how much of the corners is missing."""
    r = {'x': x, 'y': y, 'z': z}
    a, b = [k for k in 'xyz' if k != axis]
    for i, (short, long) in enumerate(((a, b), (b, a))):
        q = dict(r)
        lo, hi = r[short]
        d = round((hi - lo) * cut / 2)
        q[short] = (lo + d, hi - d)
        if i:
            q[axis] = (r[axis][0] - step, r[axis][1] + step)
        m.box(name, [q[k][0] for k in 'xyz'], [q[k][1] for k in 'xyz'], paint, parent=parent, key=f'{name}{i}', **kw)


def wheel(m, name, x, y, z, paint, parent=None, axis='y', step=0.1, **kw):
    """A rounder disc than eight(): three crossed boxes."""
    r = {'x': x, 'y': y, 'z': z}
    a, b = [k for k in 'xyz' if k != axis]
    for i, (ka, kb) in enumerate(((1, 0.5), (0.84, 0.84), (0.5, 1))):
        q = {axis: (r[axis][0] - step * i, r[axis][1] + step * i)}
        for k, f in ((a, ka), (b, kb)):
            c, d = sum(r[k]) / 2, round((r[k][1] - r[k][0]) * f / 2)
            q[k] = (c - d, c + d)
        m.box(name, [q[k][0] for k in 'xyz'], [q[k][1] for k in 'xyz'], paint, parent=parent, key=f'{name}{i}', **kw)


def rings(ramp='wood', v=0.54):
    """Turned wood: rings around the centre."""
    def f(c):
        c.fill(ramp, v).blotch(0.05, 5)
        for y in range(c.h):
            for x in range(c.w):
                d = math.hypot(x + 0.5 - c.w / 2, y + 0.5 - c.h / 2)
                c.v[y, x] += 0.05 if int(d) % 3 == 0 else -0.05 if int(d) % 3 == 1 else 0
        c.bevel(0.13, 0.13)
    return f


def wrap(ramp='leather', v=0.46, pitch=4):
    """Leather strap wound around a handle: slanted turns."""
    def f(c):
        c.fill(ramp, v).round_(0.13).blotch(0.05, 3)
        for y in range(c.h):
            for x in range(c.w):
                k = (y + x // 2) % pitch
                c.v[y, x] += 0.13 if k == 0 else -0.19 if k == pitch - 1 else 0
        c.gradient(0.04, -0.06)
    return f


def knurl(ramp='brass', v=0.52):
    """Milled nut."""
    def f(c):
        c.fill(ramp, v).round_(0.1)
        for x in range(c.w):
            c.v[:, x] += 0.14 if x % 2 == 0 else -0.13
        c.bevel(0.12, 0.16)
    return f


def screw(ramp='brass', v=0.62):
    def f(c):
        c.fill(ramp, v).blotch(0.04, 3).bevel(0.15, 0.17)
        n = min(c.w, c.h)
        for i in range(1, n - 1):
            c.px(c.w // 2 - n // 2 + i, c.h // 2 - n // 2 + i, dv=-0.33)
    return f


def studs(ramp='brass', margin=1, **kw):
    return lambda c: c.rivets(margin, ramp, **kw)


# ==================================================================== tools
def multimeter():
    s = sheet('Multimeter')
    m = Held('Multimeter', s)
    h = m.piece(HAND, (0, 14, 0))
    brass = metal('brass', 0.52)
    m.box('Pommel', (-4.5, -14, -4.5), (4.5, -10, 4.5), over(brass, lambda c: c.seam(y=2, amp=0.1)), h)
    m.box('Grip', (-3.5, -10, -3.5), (3.5, 7, 3.5), wrap(), h)
    m.box('Collar', (-6, 5, -4.5), (6, 9, 4.5), brass, h)
    case = over(leather('leather', 0.48), lambda c: c.rivets(3, 'brass'))
    m.box('Case', (-12, 9, -5), (12, 31, 5), case, h)
    band = over(brass, lambda c: c.rivets(1, size=1, every=7))
    m.box('BandLow', (-13, 8, -6), (13, 12, 6), band, h)
    m.box('BandTop', (-13, 28, -6), (13, 32, 6), band, h)

    def face(c):
        brass(c)
        c.disc(c.w / 2, c.h / 2, 10.6, 'brass', 0.55, rim=0.34)
        c.dial(c.w / 2, c.h / 2, 9.4, -38, ticks=9, zone=1)
        c.disc(c.w / 2, c.h / 2, 1.5, 'brass', 0.62)
        for x in range(-3, 4):   # small printed window under the needle
            c.px(c.w / 2 + x, c.h / 2 + 4, v=0.36, ramp='blue')
            c.px(c.w / 2 + x, c.h / 2 + 5, v=0.5, ramp='blue')
    eight(m, 'Dial', (-11, 11), (9, 31), (-8.5, -4.5), {'all': brass, 'back': face}, h, step=0.15)
    m.box('Knob', (-3, 32, -3), (3, 36, 3), {'all': knurl('red', 0.52), 'top': over(metal('red', 0.6), lambda c: c.fill('ceramic', 0.8, (2, 0, 2, 3)))}, h)
    for sx, ramp, sign in ((1, 'red', 'plus'), (-1, 'blue', 'minus')):
        g = m.group('Probe' + sign.title(), (sx * 16, 12, 0), ('z', -sx * 12), h)
        m.box('Handle' + sign, (-3, -3, -3), (3, 14, 3), over(rubber(ramp, 0.52, amp=0.16), lambda c: c.seam(y=4, amp=0.16), lambda c: c.seam(y=7, amp=0.16)), g)
        m.box('Guard' + sign, (-4, 13, -4), (4, 16, 4), metal('brass', 0.56), g)
        m.box('Tip' + sign, (-1.5, 16, -1.5), (1.5, 25, 1.5), {'all': over(rod('copper', 0.6), lambda c: c.fill('copper', 0.92, (0, 0, c.w, 2)))}, g)
        x = sorted((sx * 5, sx * 16))
        m.box('Lead' + sign, (x[0], 5, -1.5), (x[1], 8, 1.5), rubber(ramp, 0.36, False), h)
        x = sorted((sx * 14, sx * 17))
        m.box('Bend' + sign, (x[0], 5.2, -1.4), (x[1], 10, 1.4), rubber(ramp, 0.36), h)
        x = sorted((sx * 11, sx * 20.4))
        m.box('Loop' + sign, (x[0], 18, -4), (x[1], 22, 4), leather('leather', 0.4, False), h)
    item('Hydro_Multimeter', 'Multimeter', 'Use it on a block to read its voltage, current, pressure or flow.',
         Icon(m, 155, 18, -10), [(COPPER, 1), (LEATHER, 1), (PLANKS, 1)], secondary='Hydro_Probe', tool=True)


def wrench():
    s = sheet('Wrench')
    m = Held('Wrench', s)
    h = m.piece(HAND, (0, 20, 0))
    iron, steel, brass = metal('iron', 0.5), metal('steel', 0.56, worn=0.5), metal('brass', 0.52)
    h = m.group('Turn', (0, 0, 0), ('y', 28), h)    # the jaws look past the fist, not straight ahead
    m.box('Pommel', (-4, -20, -5.5), (4, -14, 5.5), over(iron, lambda c: c.disc(c.w / 2, c.h / 2, 1.8, 'dark', 0.1) if c.face in ('left', 'right') else None), h)
    m.box('Grip', (-3.5, -14, -4.5), (3.5, 9, 4.5), wrap('leather', 0.46, 5), h)
    m.box('GripRing', (-4, 8, -5), (4, 11, 5), brass, h)
    m.box('Shaft', (-2.5, 11, -4), (2.5, 41, 4), over(iron, lambda c: [c.px(1 if c.w > 5 else 0, y, dv=-0.2) for y in range(2, c.h - 12, 2)]), h)
    eight(m, 'Nut', (-6, 6), (14, 20), (-7, 7), knurl(), h, axis='y', cut=0.34)
    head = m.group('Head', (0, 27, 0), None, h)
    red = metal('red', 0.52, worn=0.45)
    m.box('Slider', (-4.5, -7, -6.5), (4.5, 2, 7), over(red, lambda c: c.rivet(c.w // 2 - 1, c.h // 2 - 1, 'brass', 3) if c.face in ('left', 'right') else None), head)
    m.box('LowJaw', (-4, -4, 7), (4, 3, 17), red, head)
    teeth = {'all': steel, 'top': over(steel, lambda c: [c.add(-0.25, (0, y, c.w, 1)) for y in range(1, c.h, 3)]),
             'bottom': over(steel, lambda c: [c.add(-0.25, (0, y, c.w, 1)) for y in range(1, c.h, 3)])}
    m.box('LowTeeth', (-3.5, 3, 4), (3.5, 5, 16.5), teeth, head)
    m.box('TopTeeth', (-3.5, 11, 4), (3.5, 13, 16.5), teeth, head)
    big = metal('iron', 0.54, worn=0.5)
    m.box('TopJaw', (-5, 13, -7), (5, 22, 12), over(big, lambda c: c.panel((3, 3, c.w - 6, c.h - 6), depth=0.12) if c.face in ('left', 'right') else None), head)
    m.box('Beak', (-4.5, 13.2, 12), (4.5, 19, 18.5), big, head)
    m.box('Crown', (-4, 22, -5), (4, 24.5, 7), big, head)
    item('Hydro_Wrench', 'Wrench', 'Use it to turn a block. Crouch and use it to pick the block up.',
         Icon(m, 68, 16, -42), [(IRON, 2), (LEATHER, 1)], secondary='Hydro_Wrench_Use', tool=True,
         extra={'DroppedItemAnimation': 'Items/Animations/Dropped/Dropped_Diagonal_Left.blockyanim'})


def cutters():
    s = sheet('Wire_Cutters')
    m = Held('Wire_Cutters', s)
    h = m.piece(HAND, (0, 15, 0))
    h = m.group('Turn', (0, 0, 0), ('y', 28), h)
    steel = metal('steel', 0.56, worn=0.5)
    for i, sz in enumerate((1, -1)):
        g = m.group(f'Half{i}', (0, 16, 0), ('x', -sz * 13), h)   # turns the lower end towards sz * z
        z = lambda a, b: tuple(sorted((sz * a, sz * b)))
        a, b = z(-3.5, 4)
        m.box(f'Handle{i}', (-3.5, -26, a), (3.5, -4, b), over(rubber('red', 0.54, amp=0.17), lambda c: c.streaks(0.03), lambda c: [c.seam(y=y, amp=0.13) for y in (13, 16, 19)], lambda c: c.gradient(0.05, -0.1)), g)
        a, b = z(-3.5, 6.5)
        m.box(f'Stop{i}', (-4.2, -7, a), (4.2, -3, b), over(metal('red', 0.6), lambda c: c.bevel(0.06, 0.08)), g)
        a, b = z(-4, 5)
        m.box(f'End{i}', (-4, -30, a), (4, -26, b), over(rubber('red', 0.42), lambda c: c.bevel(0.12, 0.14)), g)
        a, b = z(-4, 4)
        x = (-3, 3) if i else (-3.3, 3.3)
        m.box(f'Neck{i}', (x[0], -4, a), (x[1], 5, b), steel, g)
        j = m.group(f'Jaw{i}', (0, 2, 0), ('x', sz * 6), g)      # a little open: the two edges make a V
        a, b = z(-0.2, -9)
        m.box(f'Cheek{i}', (x[0] - 1, 0, a), (x[1] + 1, 11, b), over(steel, lambda c: c.seam(y=c.h - 2, amp=0.1) if c.face in ('left', 'right') else None), j)
        a, b = z(-1, -7)
        m.box(f'Blade{i}', (x[0], 11, a), (x[1], 21, b), over(steel, lambda c: c.gradient(0.1, 0)), j)
        a, b = z(0.6, -2)
        m.box(f'Edge{i}', (-1.5, 4, a), (1.5, 20, b), over(metal('steel', 0.8, worn=0.6), lambda c: c.add(0.1)), j)
    eight(m, 'Pivot', (-5.5, 5.5), (12, 21), (-4.5, 4.5), {'all': metal('brass', 0.5), 'ends': screw()}, h, axis='x', cut=0.4)
    item('Hydro_Wire_Cutters', 'Wire Cutters', 'Use them on a wire or cable to cut it.',
         Icon(m, 68, 16, -42), [(IRON, 1), (SAP, 1)], secondary='Hydro_Cut', tool=True,
         extra={'DroppedItemAnimation': 'Items/Animations/Dropped/Dropped_Diagonal_Left.blockyanim'})


def analyzer():
    s = sheet('Analyzer')
    m = Held('Analyzer', s)
    h = m.piece(HAND, (0, 1, 0))
    h = m.group('Lift', (0, 3, 0), None, h)
    hide, brass = leather('leather', 0.46), metal('brass', 0.52)
    board = wood('darkwood', 0.52, plank=30)
    m.box('Case', (-17, 0, -6), (17, 25, 8), {'all': hide, 'back': board}, h)
    corner = over(brass, lambda c: c.rivet(c.w // 2 - 1, c.h // 2 - 1, size=2))
    for x in (-18, 13):
        for y in (-1, 21):
            m.box('Corner', (x, y, -7), (x + 5, y + 5, 9), corner, h, key='corner')
    m.box('Belt', (-17.6, 10, -5), (17.6, 14, 8.7), {'all': leather('leather', 0.34), 'back': None}, h)
    m.box('Buckle', (-4, 8.5, 8), (4, 15.5, 10), over(brass, lambda c: c.panel((2, 2, 4, 3), 'dark', 0.15) if c.w > 4 and c.h > 4 else None), h)

    def screen(c):
        c.fill('lime', 0.1).blotch(0.02, 5)
        for x in range(1, c.w, 4):
            c.add(0.07, (x, 0, 1, c.h))
        for y in range(1, c.h, 4):
            c.add(0.07, (0, y, c.w, 1))
        prev = None
        for x in range(c.w):
            y = round(c.h / 2 - 0.5 - (c.h / 2 - 2.5) * math.sin(2 * math.pi * x / c.w * 1.5 + 0.3))
            for q in range(min(y, prev if prev is not None else y), max(y, prev if prev is not None else y) + 1):
                c.px(x, q, v=0.92)
                for d in (-1, 1):
                    if 0 <= q + d < c.h and c.v[q + d, x] < 0.4:
                        c.v[q + d, x] = 0.36
            prev = y
        c.light()
    # the screen sits on the player's left, the hand covers the other side
    m.box('Bezel', (-6, 4, -8), (15, 23, -5.5), {'all': brass, 'back': over(brass, lambda c: c.panel((2, 2, c.w - 4, c.h - 4), 'dark', 0.12), studs('brass', 0, size=1))}, h)
    m.box('Screen', (-3.5, 6.5, -8.6), (12.5, 20.5, -7), screen, h, shade='fullbright', ao=False)
    m.box('Hood', (-7, 22, -12), (16, 24.5, -6), brass, h)
    m.box('HoodL', (15, 13, -11), (17, 24, -6), brass, h)
    m.box('HoodR', (-8, 13, -11), (-6, 24, -6), brass, h)
    for i, y in enumerate((5, 12)):
        eight(m, f'Knob{i}', (-15, -9), (y - 1, y + 5), (-9.5, -6), {'all': knurl('brass' if i else 'red'), 'back': over(metal('brass' if i else 'red', 0.62), lambda c: c.fill('dark', 0.2, (c.w // 2, 0, 1, c.h // 2)))}, h, cut=0.36)
    m.box('Lamp', (-14, 19, -8), (-10, 22, -6), light('alarm', 0.8), h, shade='fullbright', ao=False)
    # terminals and the sensing coil on top
    m.box('PostA', (8, 25, -2), (13, 28, 3), brass, h)
    m.box('PostB', (-13, 25, -2), (-8, 28, 3), brass, h)
    m.box('Core', (-9, 28, -1), (9, 32, 3), {'all': over(ceramic('ceramic', 0.62), lambda c: c.windings(box=(3, 0, 12, c.h), pitch=3) if c.w > 8 else None)}, h)
    m.box('CapA', (8, 27, -2.5), (12, 34, 4.5), brass, h)
    m.box('CapB', (-12, 27, -2.5), (-8, 34, 4.5), brass, h)
    item('Hydro_Analyzer', 'Grid Analyzer', 'Use it on any block to see a report of its whole network.',
         Icon(m, 150, 28), [(CIRCUIT, 1), (COIL, 1), (LEATHER, 2), (PLANKS, 2)], secondary='Hydro_Analyze', tool=True)


def gloves():
    s = sheet('Rubber_Gloves')
    m = Held('Rubber_Gloves', s)

    def gum(v=0.5):
        return lambda c: c.fill('orange', v + 0.07).blotch(0.05, 6).round_(0.1, True, 0.4).gradient(0.07, -0.12).bevel(0.1, 0.14)

    def palm(c):
        gum(0.5)(c)
        c.px(2, 5, dv=0.26).px(3, 5, dv=0.26).px(2, 6, dv=0.2)   # wet rubber shine

    def finger(c):
        gum(0.52)(c)
        if c.face in ('left', 'right'):
            c.seam(y=1, amp=0.12).px(1, 3, dv=0.2)

    def cuff(c):
        gum(0.44)(c)
        for y in range(3, c.h - 1, 3):
            c.seam(y=y, amp=0.12)
        c.px(2, 1, dv=0.2).px(3, 1, dv=0.2)
    rim = over(gum(0.62), lambda c: c.seam(y=c.h - 1, amp=0.14) if c.face in ('front', 'back', 'left', 'right') else c.fill('orange', 0.12, (2, 2, c.w - 4, c.h - 4)) if c.face == 'top' else None)
    for side, sx in (('R', -1), ('L', 1)):
        arm = m.piece(f'{side}-Forearm', (sx * 11, 20, 0))
        hand = m.piece(f'{side}-Hand', (sx * 11, 12, 0), (0, -5, 0))
        # hand box of the player: 10 x 12 x 14, forearm 8 x 16 x 12
        m.box('Palm', (-6, -7, -8), (6, 1, 8), palm, hand, key=f'palm{side}')
        for i, (za, zb, y, w) in enumerate(((-8.4, -3, -12.4, 5.7), (-2.8, 2.8, -13.6, 6.3), (3, 8.4, -12.8, 5.9))):
            m.box('Finger', (-w, y, za), (w, -6.5, zb), finger, hand, key=f'finger{side}{i}')
        t = m.group('Thumb', (-sx * 2, -2, 8), [('x', -44)], hand)
        m.box('ThumbBox', (-3, -9, -2), (3, 1, 4), over(gum(0.55), lambda c: c.px(1, 5, dv=0.2)), t, key=f'thumb{side}')
        m.box('Strap', (-6.6, -1, -8.6), (6.6, 2.3, 8.6), over(leather('leather', 0.44, False), lambda c: c.rivet(c.w // 2 - 1, 0, 'brass', 2) if c.face in ('left', 'right') else None), hand, key=f'strap{side}')
        m.box('Cuff', (-5.4, -7, -7.4), (5.4, 4, 7.4), cuff, arm, key=f'cuff{side}')
        m.box('Rim', (-7, 3.5, -9), (7, 7.5, 9), rim, arm, key=f'rim{side}')
    armor = {'ArmorSlot': 'Hands', 'BaseDamageResistance': 0, 'CosmeticsToHide': ['Gloves'],
             'DamageResistance': {'Physical': [{'Amount': 0.01, 'CalculationType': 'Percent'}]}}
    # for the icon the left glove moves next to the right one
    beside = {n: (d * -11, 0, d * 13) for d, side in ((1, 'L'), (-1, 'R')) for n in (f'{side}-Hand', f'{side}-Forearm')}
    equip = {'Interactions': [{'Type': 'EquipItem'}]}
    item('Hydro_Rubber_Gloves', 'Rubber Gloves', 'Wear them to touch live wires and terminals without a shock.',
         Icon(m, 62, -14, 176, beside), [(SAP, 4), (LEATHER, 1), (FIBRE, 4)], tool=True,
         extra={'Categories': ['Items.Armors'], 'PlayerAnimationsId': 'Block', 'ItemSoundSetId': 'ISS_Armor_Leather',
                'Interactions': {'Primary': equip, 'Secondary': equip}, 'Armor': armor,
                'Tags': {'Type': ['Armor'], 'Family': ['Hydrodynamics']}})


# ==================================================================== ingredients
def coil():
    s = sheet('Copper_Coil')
    m = Model('Copper_Coil', s)
    end = {'all': wood('darkwood', 0.56, plank=20), 'bottom': rings('darkwood', 0.4),
           'top': over(rings('darkwood', 0.56), lambda c: c.disc(c.w / 2, c.h / 2, 3.4, 'brass', 0.6, rim=0.3), lambda c: c.disc(c.w / 2, c.h / 2, 2.1, 'dark', 0.1))}
    wheel(m, 'Low', (-11, 11), (0, 4), (-11, 11), end)
    wheel(m, 'High', (-11, 11), (17, 21), (-11, 11), end)

    def turns(c):
        c.windings(True, 'copper', 3, 0.68)
        c.round_(0.12, True, 0.38).blotch(0.03, 5)
    wheel(m, 'Winding', (-10, 10), (4, 17), (-10, 10), turns)
    m.box('EndA', (3, 12, 8.5), (5, 14, 15), rod('copper', 0.62, False))
    m.box('EndB', (3.1, 13, 13), (4.9, 20, 15.1), rod('copper', 0.66))
    item(COIL, 'Copper Coil', 'Copper wire on a wooden spool. Part of motors, generators and transformers.', m,
         [(COPPER, 1), (PLANKS, 1)], out=2)


def magnet():
    s = sheet('Magnet')
    m = Model('Magnet', s)
    red = metal('red', 0.54, worn=0.4)
    tip = over(metal('steel', 0.62, worn=0.5), lambda c: c.seam(y=c.h - 1, amp=0.15))
    for i, sx in enumerate((-1, 1)):
        x = -13 if i == 0 else 5
        m.box('Arm', (x, 7, -4), (x + 8, 20, 4), red, key=f'arm{i}')
        m.box('Tip', (x - 0.5, 19, -4.5), (x + 8.5, 26, 4.5), {'all': tip, 'top': metal('steel', 0.68)}, key=f'tip{i}')
        m.box('Bend', (sx * 6.67 - 5, 2.33, -3.9), (sx * 6.67 + 5, 10.33, 3.9), metal('red', 0.5, edge=0.1, worn=0.1), rot=('z', sx * 45), key=f'bend{i}', ao=False)
    m.box('Bow', (-6, 0, -4.1), (6, 8, 4.1), over(red, lambda c: c.glyph('bolt', c.w // 2 - 2, 1, 'ceramic', 0.8) if c.face in ('front', 'back') else None))
    item(MAGNET, 'Magnet', 'A strong horseshoe magnet. Part of motors, generators and relays.', Icon(m, -25, 20),
         [(IRON, 1), (CHARCOAL, 1)])


def solar_cell():
    s = sheet('Solar_Cell')
    m, h = carried('Solar_Cell', s, 9, 38)

    def cells(c):
        c.fill('cell', 0.44).gradient(0.12, -0.1).blotch(0.05, 5)
        n = c.w // 2
        for x, y in ((0, 0), (n, 0), (0, n), (n, n)):
            c.bevel(0.13, 0.14, box=(x, y, n, n))
            for a, b in ((x, y), (x + n - 1, y), (x, y + n - 1), (x + n - 1, y + n - 1)):   # clipped wafer corners
                c.px(a, b, v=0.62, ramp='copper')
        for y in range(3, c.h, 5):
            c.add(0.12, (0, y, c.w, 1))
        c.fill('copper', 0.66, (n - 1, 0, 2, c.h)).bevel(0.08, 0.1, box=(n - 1, 0, 2, c.h))
        c.glint(amp=0.2)
    m.box('Board', (-12, 0, -12), (12, 3, 12), wood('wood', 0.5, plank=30), parent=h)
    m.box('Wafer', (-10, 3, -10), (10, 4.4, 10), {'all': metal('cell', 0.5), 'top': cells, 'bottom': None}, parent=h)
    brass = metal('brass', 0.55)
    for i, (a, b) in enumerate((((-13, -13), (13, -10)), ((-13, 10), (13, 13)))):
        m.box('Rail', (a[0], -0.5, a[1]), (b[0], 5.5, b[1]), over(brass, studs(margin=1, size=1, every=8)), key=f'rail{i}', parent=h)
    for i, x in enumerate((-13, 10)):
        m.box('Side', (x, -0.3, -10), (x + 3, 5.2, 10), brass, key=f'side{i}', parent=h)
        m.box('Tab', (x * 0.45 - 1, 1, 13), (x * 0.45 + 3, 3.5, 17), metal('copper', 0.62), key=f'tab{i}', parent=h)
    item(CELL, 'Solar Cell', 'A thin blue plate that turns sunlight into power. Part of solar panels.',
         Icon(m, 148, 14), [(COPPER, 1), (CHARCOAL, 1), (ROCK, 2)], out=2)


def gear(m, name, at, r, th, paint, rot=None, hub='steel', teeth=4, width=5, parent=None):
    """A gear lying in its own x-z plane: `teeth` crossed bars make twice as many teeth."""
    g = m.group(name, at, rot, parent)
    for i in range(teeth):
        d = 0.15 * i
        m.box(name + 'Tooth', (-r, -th / 2 + d, -width / 2), (r, th / 2 - d, width / 2), paint, g, ('y', 180 / teeth * i), key=f'{name}t')
    q = r - 3

    def disc(c):
        paint(c)
        if c.face in ('top', 'bottom'):
            c.disc(c.w / 2, c.h / 2, q * 0.72, v=0.4, rim=-0.3)
            c.disc(c.w / 2, c.h / 2, q * 0.42, v=0.56, rim=0.2)
    eight(m, name + 'Disc', (-q, q), (-th / 2 - 0.8, th / 2 + 0.8), (-q, q), disc, g, axis='y', cut=0.42)
    m.box(name + 'Hub', (-2.5, -th / 2 - 2, -2.5), (2.5, th / 2 + 2, 2.5), {'all': metal(hub, 0.56), 'top': over(metal(hub, 0.6), lambda c: c.disc(c.w / 2, c.h / 2, 1.3, 'dark', 0.1))}, g)
    return g


def parts():
    s = sheet('Machine_Parts')
    m, h = carried('Machine_Parts', s, 6, 0)
    gear(m, 'Big', (-2, 12.5, -3), 13, 5, metal('brass', 0.52, worn=0.4), ('x', 68), parent=h)
    gear(m, 'Small', (6, 3.3, 10), 9, 3, metal('iron', 0.56, worn=0.4), ('y', 20), 'copper', 4, 4, parent=h)
    b = m.group('Bolt', (-9, 3.5, 9), ('y', -28), h)

    def thread(c):
        rod('steel', 0.56, False)(c)
        c.v[:, ::2] -= 0.2
    m.box('Thread', (-2, -2, -2), (9, 2, 2), {'all': thread, 'ends': metal('steel', 0.6)}, b)
    eight(m, 'Head', (-6, -2), (-3.5, 3.5), (-3.5, 3.5), {'all': metal('steel', 0.56), 'left': screw('steel', 0.62)}, b, axis='x', cut=0.4)
    item(PARTS, 'Machine Parts', 'Gears and bolts for everything that turns.', m, [(IRON, 1), (COPPER, 1)], out=2)


def circuit():
    s = sheet('Circuit')
    m, h = carried('Circuit', s, 9, 38)

    def traces(c):
        wood('darkwood', 0.4, plank=11)(c)
        def line(pts):
            for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
                n = max(abs(x1 - x0), abs(y1 - y0), 1)
                for i in range(n + 1):
                    x, y = round(x0 + (x1 - x0) * i / n), round(y0 + (y1 - y0) * i / n)
                    for d in (0, 1):
                        c.px(x + d * (y0 != y1), y + d * (y0 == y1), v=0.86 - 0.2 * d, ramp='copper')
        line([(2, 3), (9, 3), (9, 8)])
        line([(2, 9), (5, 9), (5, 16), (13, 16)])
        line([(15, 3), (25, 3), (25, 9)])
        line([(20, 16), (25, 16), (25, 12)])
        line([(12, 12), (19, 12)])
        for x, y in ((2, 3), (2, 9), (25, 3), (25, 16), (12, 12)):
            c.disc(x + 0.5, y + 0.5, 1.7, 'copper', 0.76, rim=0.2)
            c.px(x, y, v=0.15, ramp='dark')
    m.box('Board', (-14, 0, -10), (14, 4, 10), {'all': wood('darkwood', 0.46, plank=30), 'top': traces, 'ends': log_end()}, parent=h)
    brass = metal('brass', 0.56)
    for i, (x, z) in enumerate(((-14.5, -10.5), (11, -10.5), (-14.5, 7), (11, 7))):
        m.box('Corner', (x, -0.5, z), (x + 3.5, 5, z + 3.5), {'all': brass, 'top': screw()}, key='corner', parent=h)

    def stripes(c):
        ceramic('ceramic', 0.7)(c)
        if c.w > 9:
            for x, r in ((3, 'red'), (6, 'blue'), (9, 'brass')):
                c.fill(r, 0.52, (x, 0, 2, c.h))
            c.round_(0.12, False)
    m.box('Resistor', (-5, 4.5, -7.5), (7, 9.5, -2.5), stripes, parent=h)
    m.box('CapL', (-7, 4, -8), (-4, 10, -2), brass, parent=h)
    m.box('CapR', (6, 4, -8), (9, 10, -2), brass, parent=h)
    eight(m, 'Can', (-9, -3), (4, 11), (1.5, 7.5), {'all': over(metal('copper', 0.54), lambda c: c.seam(y=2)), 'top': over(metal('copper', 0.64), lambda c: c.disc(c.w / 2, c.h / 2, 1.5, 'dark', 0.2))}, axis='y', cut=0.4, parent=h)
    m.box('Chip', (3, 4, 2), (9, 6.5, 6), over(metal('dark', 0.48), lambda c: c.px(1, 1, v=0.8, ramp='brass')), parent=h)
    item(CIRCUIT, 'Circuit', 'Copper traces on a wooden board. Part of everything that switches or measures.', Icon(m, 140, 14),
         [(COPPER, 1), (PLANKS, 1), (SAP, 1)], out=2)


def define():
    multimeter()
    wrench()
    cutters()
    analyzer()
    gloves()
    coil()
    magnet()
    solar_cell()
    parts()
    circuit()
