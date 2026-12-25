"""Held tools, the line reels, the rubber gloves and the ingredients, in the style of the machines (STYLE.md).

Held things hang on the hand by a piece node called R-Attachment (the player's bone of that name): the origin is
the middle of the fist, +y points up, -z back at the player, +x to the player's left. So faces to read (dials,
screens) are 'back' faces, and flat tools (wrench, cutters) lie in the y-z plane like the vanilla ones. The
position of the piece only counts when the item lies on the ground. 64 units per block."""
import math

from .cables import tube, skin
from .emit import CELL, CHARCOAL, CIRCUIT, COIL, COPPER, FIBRE, IDS, IRON, LEATHER, MAGNET, PARTS, ROCK, SAP, item
from .kit import Model, Sheet, rotation
from .paint import fins, over, plate, screen, shell, smooth
from .parts import WIRE, cylinder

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
def dot(ramp, v, r):
    """A round spot in the middle (a hole, a screw head)."""
    return lambda c: c.disc(c.w / 2, c.h / 2, r, ramp, v)


def hexagon(m, name, axis, centre, r, d0, d1, paint, cap, parent=None):
    """A nut or a bolt head: six sides, r to the flats."""
    w, k = r * math.tan(math.pi / 6), 'xyz'.index(axis)
    half = {'x': (0, r, w), 'y': (w, 0, r), 'z': (w, r, 0)}[axis]
    long = {'x': ('top', 'bottom'), 'y': ('front', 'back'), 'z': ('top', 'bottom')}[axis]
    ends = {'x': 'ends', 'y': ('top', 'bottom'), 'z': ('front', 'back')}[axis]
    ends = ('left', 'right') if ends == 'ends' else ends
    for i in range(3):
        lo, hi = [c - h for c, h in zip(centre, half)], [c + h for c, h in zip(centre, half)]
        lo[k], hi[k] = d0 + 0.03 * i, d1 - 0.03 * i
        m.box(name, lo, hi, {**{f: paint for f in long}, **{f: cap for f in ends}, 'all': None}, rot=(axis, 60 * i), parent=parent, key=f'{name}{i}').double = True


# ==================================================================== tools
def multimeter():
    s = sheet('Multimeter')
    m = Held('Multimeter', s)
    h = m.group('Body', (0, 7, 0), None, m.piece(HAND, (0, 4, 0)))   # the fist holds its lower end, the dial stays free
    yellow = smooth('safety', 0.5)
    m.box('Holster', (-11, -9, -4), (11, 33, 5), yellow, h)
    m.box('Stand', (-7, 2, 5), (7, 28, 6), plate('char', 0.42, False), h)

    def front(c):
        plate('char', 0.42, False)(c)
        for i in range(9):                                      # the scale around the dial
            a = math.radians(-120 + 30 * i)
            c.px(round(9 + 7.6 * math.sin(a) - 0.5), round(22.5 - 7.6 * math.cos(a) - 0.5), v=0.72, ramp='safety' if i == 4 else 'white')
    m.box('Front', (-9, -7, -5), (9, 31, -4), {'back': front, 'all': smooth('char', 0.4)}, h)
    for x in (-11.6, 8.8):                                      # rubber corners
        for y in (-9.6, 27):
            m.box('Corner', (x, y, -5.8), (x + 2.8, y + 6.6, 5.6), smooth('safety', 0.56), h, key=f'corner{x > 0}{y > 0}')

    m.box('Bezel', (-8, 18.5, -5.6), (8, 30, -4.8), smooth('char', 0.26), h)
    m.box('Display', (-7, 19.5, -6), (7, 29.5, -5.4), {'back': lambda c: lcd(c, '230'), 'all': smooth('char', 0.2)}, h, shade='fullbright', ao=False)
    cylinder(m, 'Dial', 'z', (0, 8, 0), 6, -7.2, -4.8, paint=shell('iron', 0.42), cap=smooth('iron', 0.4), parent=h)
    m.box('Knob', (-1.6, 2.6, -8.6), (1.6, 13.4, -7), smooth('iron', 0.54), h, rot=('z', -30))
    g = m.group('MarkTurn', (0, 8, 0), ('z', -30), h)
    m.box('Mark', (-0.6, 1.5, -8.9), (0.6, 5, -8.4), smooth('white', 0.8), g)
    for sx, ramp in ((-1, 'valve'), (1, 'black')):
        ramp, v = ('valve', 0.55) if ramp == 'valve' else ('char', 0.12)
        cylinder(m, 'Ring', 'z', (sx * 5.5, -3, 0), 2.6, -5.8, -4.8, paint=smooth('steel', 0.5), cap=smooth('steel', 0.55), parent=h)
        rubber = smooth(ramp, v)
        x = lambda a, b: sorted((sx * a, sx * b))
        m.box('Plug', (sx * 5.5 - 1.6, -4.6, -9), (sx * 5.5 + 1.6, -1.4, -5.4), rubber, h, key=f'plug{ramp}')
        a, b = x(5.5, 14.6)
        m.box('Lead', (a, -4.0, -8.8), (b, -2.0, -6.8), rubber, h, key=f'lead{ramp}')     # out to the side,
        a, b = x(12.8, 14.8)
        m.box('Turn', (a + 0.1, -4.15, -8.9), (b + 0.1, -2.15, 1.6), rubber, h, key=f'turn{ramp}')        # back,
        m.box('Rise', (a, -4.0, -0.4), (b, 6, 1.5), rubber, h, key=f'rise{ramp}')           # and up to the probe
        at = (sx * 13.8, 0, 0.5)
        cylinder(m, f'Probe{ramp}', 'y', at, 2.2, 5, 20, paint=shell(ramp, v + 0.05, vertical=True), cap=rubber, parent=h)
        cylinder(m, f'Guard{ramp}', 'y', at, 3, 19, 20.6, paint=rubber, cap=rubber, parent=h)
        m.box('Tip', (at[0] - 0.7, 20, -0.2), (at[0] + 0.7, 27, 1.2), smooth('steel', 0.7), h, key='tip')
        a, b = x(10.5, 16.6)
        m.box('Clip', (a, 11, -2.4), (b, 14, 3.4), yellow, h, key=f'clip{sx}')
    item(IDS['MULTIMETER'], 'Multimeter', 'Use it on a block to read its voltage, current, pressure or flow.',
         Icon(m, 155, 18, -8), [(COPPER, 1), (SAP, 1), (IRON, 1)], secondary=IDS['PROBE'], tool=True)


def lcd(c, number):
    """A liquid crystal display: dark digits, 3 x 6 pixels, on pale green."""
    c.fill('patina', 0.86).glaze(0.04)
    segments = {'0': 'abcdef', '1': 'bc', '2': 'abged', '3': 'abgcd', '4': 'fgbc', '5': 'afgcd', '6': 'afgedc', '7': 'abc', '8': 'abcdefg', '9': 'gfabcd'}
    x0, y0 = (c.w - 4 * len(number) + 1) // 2, (c.h - 7) // 2
    for i, d in enumerate(number):
        x = x0 + 4 * i
        for k, b in {'a': (0, 0, 3, 1), 'g': (0, 3, 3, 1), 'd': (0, 6, 3, 1), 'f': (0, 0, 1, 4), 'b': (2, 0, 1, 4), 'e': (0, 3, 1, 4), 'c': (2, 3, 1, 4)}.items():
            if k in segments[d]:
                c.fill('char', 0.12, (x + b[0], y0 + b[1], b[2], b[3]))
    c.light()


def grip(m, h, y0, y1, r=4.2):
    """The rubber handle of a tool, with one yellow band."""
    cylinder(m, 'Grip', 'y', (0, 0, 0), r, y0, y1, paint=smooth('char', 0.4), cap=smooth('char', 0.34), parent=h)
    cylinder(m, 'GripEnd', 'y', (0, 0, 0), r + 0.7, y0 - 2, y0 + 1, paint=smooth('char', 0.34), cap=smooth('char', 0.3), parent=h)
    cylinder(m, 'GripBand', 'y', (0, 0, 0), r + 0.5, y1 - 3, y1 + 0.5, paint=smooth('safety', 0.52), cap=smooth('safety', 0.5), parent=h)


def wrench():
    s = sheet('Wrench')
    m = Held('Wrench', s)
    h = m.piece(HAND, (0, 20, 0))
    h = m.group('Turn', (0, 0, 0), ('y', 28), h)    # the jaws look past the fist, not straight ahead
    steel, bright = smooth('steel', 0.5), smooth('steel', 0.62)
    grip(m, h, -16, 9)
    m.box('Shaft', (-2, 8, -3.5), (2, 28, 3.5), over(steel, lambda c: c.inset(2, 0.1, 0.05) if c.w > 5 else None), h)
    head = m.group('Head', (0, 30, 0), ('x', 20), h)              # the jaws open aslant, as on every adjustable wrench
    m.box('Body', (-3, -5, -9), (3, 6, 8), steel, head)
    m.box('Shoulder', (-2.8, -3, -11), (2.8, 9, -3), steel, head)
    m.box('Jaw', (-3.2, 5, -11.5), (3.2, 20, -4.5), bright, head)
    m.box('JawTip', (-3, 18, -9.5), (3, 22, -4.7), bright, head)
    m.box('Slide', (-2.6, 3, 2), (2.6, 9, 8.8), bright, head)
    m.box('Moving', (-3.1, 7, 3.4), (3.1, 18, 9), bright, head)
    cylinder(m, 'Worm', 'z', (0, 1.5, 0), 3.8, 0, 6, paint=fins('char', 0.5, 2, False, 0.16), cap=smooth('char', 0.4), parent=head)
    item(IDS['WRENCH'], 'Wrench', 'Use it to turn a block, to pick the phase of a cable face or to mend a torn pipe. Crouch and use it to pick the block up.',
         Icon(m, 68, 16, -42), [(IRON, 2), (SAP, 1)], secondary=IDS['WRENCH_USE'], tool=True,
         extra={'DroppedItemAnimation': 'Items/Animations/Dropped/Dropped_Diagonal_Left.blockyanim'})


def cutters():
    s = sheet('Wire_Cutters')
    m = Held('Wire_Cutters', s)
    h = m.piece(HAND, (0, 15, 0))
    h = m.group('Turn', (0, 0, 0), ('y', 28), h)
    steel = smooth('steel', 0.5)
    for i, sz in enumerate((1, -1)):
        g = m.group(f'Half{i}', (0, 16, 0), ('x', -sz * 13), h)   # turns the lower end towards sz * z
        z = lambda a, b: tuple(sorted((sz * a, sz * b)))
        x = 2.6 if i else 2.9
        a, b = z(-3, 3.4)
        m.box(f'Handle{i}', (-3, -27, a), (3, -5, b), smooth('safety', 0.5), g)
        a, b = z(-3.4, 3.8)
        m.box(f'End{i}', (-3.4, -30, a), (3.4, -25, b), smooth('char', 0.36), g)
        a, b = z(-3.2, 5.6)
        m.box(f'Stop{i}', (-3.6, -8, a), (3.6, -4.8, b), smooth('char', 0.4), g)
        a, b = z(-3.1, 3.0)
        m.box(f'Neck{i}', (-x, -6, a), (x, 5, b), steel, g)
        j = m.group(f'Jaw{i}', (0, 2, 0), ('x', sz * 6), g)       # a little open: the two edges make a V
        a, b = z(-0.4, -8)
        m.box(f'Cheek{i}', (-x - 0.5, 0, a), (x + 0.5, 11, b), steel, j)
        a, b = z(-1, -6)
        m.box(f'Blade{i}', (-x, 10, a), (x, 20, b), smooth('steel', 0.54), j)
        a, b = z(0.5, -1.6)
        m.box(f'Edge{i}', (-1.3, 4, a), (1.3, 19, b), smooth('steel', 0.8), j)
    cylinder(m, 'Pivot', 'x', (0, 16, 0), 4, -4.4, 4.4, paint=smooth('char', 0.4), cap=smooth('char', 0.44), parent=h)
    cylinder(m, 'Bolt', 'x', (0, 16, 0), 2, -4.9, 4.9, paint=smooth('steel', 0.6), cap=smooth('steel', 0.66), parent=h)
    item(IDS['WIRE_CUTTERS'], 'Wire Cutters', 'Use them on a wire or cable to cut it.',
         Icon(m, 68, 16, -42), [(IRON, 1), (SAP, 1)], secondary=IDS['CUT'], tool=True,
         extra={'DroppedItemAnimation': 'Items/Animations/Dropped/Dropped_Diagonal_Left.blockyanim'})


def analyzer():
    s = sheet('Analyzer')
    m = Held('Analyzer', s)
    h = m.piece(HAND, (0, 1, 0))
    h = m.group('Lift', (0, 3, 0), None, h)
    m.box('Case', (-18, 0, -4), (18, 25, 5), {'back': plate('iron', 0.42, False), 'front': plate('iron', 0.44), 'all': smooth('iron', 0.46)}, h)
    for x in (-19, 14):                                          # rubber ends
        m.box('End', (x, -1, -5), (x + 5, 26, 6), smooth('char', 0.38), h, key=f'end{x > 0}')

    def waves(c):
        screen()(c)
        for x in range(4, c.w, 5):
            c.add(0.05, (x, 0, 1, c.h))
        c.add(0.05, (0, c.h // 2, c.w, 1))
        for p, ramp in ((2, 'green'), (1, 'yellow'), (0, 'valve')):
            ys = [round(c.h / 2 - 0.5 - (c.h / 2 - 3) * math.sin(2 * math.pi * (x / 19 - p / 3))) for x in range(-1, c.w)]
            for x, (a, b) in enumerate(zip(ys, ys[1:])):         # a line without gaps
                step = 1 if b > a else -1
                for y in range(a + step, b, step) if a != b else ():
                    c.px(x, y, v=0.72, ramp=ramp)
                c.px(x, b, v=0.72, ramp=ramp)
        c.light()
    # the screen sits on the player's left, the hand covers the other side
    m.box('Bezel', (-8, 4, -5), (13, 23, -3.8), smooth('char', 0.28), h)
    m.box('Screen', (-7, 5, -5.4), (12, 22, -4.4), {'back': waves, 'all': smooth('char', 0.2)}, h, shade='fullbright', ao=False)
    for i, y in enumerate((18, 12.5, 7)):
        m.box('Key', (-13, y, -5.6), (-9.6, y + 3.4, -3.8), smooth('safety' if i == 0 else 'steel', 0.54 if i == 0 else 0.46), h, key=f'key{i}')
    for i, k in enumerate(('N', 'L3', 'L2', 'L1')):               # the test sockets on top
        cylinder(m, f'Socket{i}', 'y', (-9.6 + 6.4 * i, 0, 0.5), 2.2, 24.5, 28, paint=smooth(WIRE[k], 0.55), cap=over(smooth(WIRE[k], 0.58), dot('char', 0.1, 1.2)), parent=h)
    item(IDS['ANALYZER'], 'Grid Analyzer', 'Use it on any block to see a report of its whole network.',
         Icon(m, 150, 28), [(CIRCUIT, 1), (COIL, 1), (IRON, 1), (SAP, 2)], secondary=IDS['ANALYZE'], tool=True)


def reels():
    """A steel drum of line in a fork with a handle, one coil per conductor."""
    for id, name, phases, what in ((IDS['LINE_REEL'], 'Line_Reel', ('L1', 'N'), 'one phase and neutral'),
                                   (IDS['LINE_REEL_3P'], 'Line_Reel_3P', ('L1', 'L2', 'L3', 'N'), 'three phases and neutral')):
        s = sheet(name)
        m = Held(name, s)
        h = m.piece(HAND, (0, 16, 0))
        w = 5.0 * len(phases) / 2 + 2                             # half the width inside the drum
        at = (0, 27, 0)
        grip(m, h, -13, 7)
        m.box('Yoke', (-w - 5, 8, -3), (w + 5, 11.5, 3), smooth('iron', 0.5), h)
        for x in (-w - 5, w + 2.5):
            m.box('Arm', (x - (0.12 if x < 0 else 0), 8.2, -2.8), (x + 2.5 + (0.12 if x > 0 else 0), 30, 2.8), smooth('iron', 0.52), h, key=f'arm{x > 0}')
        cylinder(m, 'Axle', 'x', at, 2, -w - 6, w + 6, paint=smooth('steel', 0.5), cap=smooth('steel', 0.62), parent=h)
        disc = lambda c: c.fill('iron', 0.54)
        for x in (-w - 2, w):
            cylinder(m, 'Flange', 'x', at, 14, x, x + 2, ramp='iron', v=0.58, cap=disc, parent=h)
        for i, k in enumerate(phases):
            x = -w + 2 + 5 * i
            if len(phases) == 2:
                x = -w + 7 * i
            b = x + (7 if len(phases) == 2 else 5)
            tube(m, f'Coil{k}', 'E', x, b, 10.5, skin('steel', 0.5, 'E', x, b, ribs=2), None, h, at=at)
            tube(m, f'Mark{k}', 'E', b - 1.6 if k == 'N' else x, b if k == 'N' else x + 1.6, 11.2, smooth(WIRE[k], 0.6), smooth(WIRE[k], 0.55), h, at=at)
        item(id, 'Line Reel' if len(phases) == 2 else '3-Phase Line Reel',
             f'Overhead line for {what}. Use it on a pole, then on the next one, at most 32 blocks away. Crouch and use it to take the lines of a pole down.',
             Icon(m, 160, 16), [(IDS['CABLE'] if len(phases) == 2 else IDS['CABLE_3P'], 8), (IRON, 1)], secondary=IDS['HANG_LINE'], stack=20,
             extra={'Categories': ['Items.Tools'], 'Tags': {'Type': ['Tool']}})


def gloves():
    s = sheet('Rubber_Gloves')
    m = Held('Rubber_Gloves', s)
    gum, dark = lambda v: smooth('orange', v), smooth('char', 0.4)
    rim = over(dark, lambda c: c.fill('char', 0.08, (2, 2, c.w - 4, c.h - 4)) if c.face == 'top' else None)
    for side, sx in (('R', -1), ('L', 1)):
        arm = m.piece(f'{side}-Forearm', (sx * 11, 20, 0))
        hand = m.piece(f'{side}-Hand', (sx * 11, 12, 0), (0, -5, 0))
        # hand box of the player: 10 x 12 x 14, forearm 8 x 16 x 12
        m.box('Palm', (-6, -7, -8), (6, 2, 8), gum(0.5), hand, key=f'palm{side}')
        for i, (za, zb, y, w) in enumerate(((-8.4, -3, -12.4, 5.7), (-2.8, 2.8, -13.6, 6.3), (3, 8.4, -12.8, 5.9))):
            m.box('Finger', (-w, y, za), (w, -6.5, zb), gum(0.53), hand, key=f'finger{side}{i}')
        t = m.group('Thumb', (-sx * 2, -2, 8), [('x', -44)], hand)
        m.box('ThumbBox', (-3, -9, -2), (3, 1, 4), gum(0.55), t, key=f'thumb{side}')
        m.box('Cuff', (-5.4, -7, -7.4), (5.4, 4, 7.4), gum(0.46), arm, key=f'cuff{side}')
        m.box('Rim', (-6.6, 3.5, -8.6), (6.6, 7.5, 8.6), rim, arm, key=f'rim{side}')
    armor = {'ArmorSlot': 'Hands', 'BaseDamageResistance': 0, 'CosmeticsToHide': ['Gloves'],
             'DamageResistance': {'Physical': [{'Amount': 0.01, 'CalculationType': 'Percent'}]}}
    # for the icon the left glove moves next to the right one
    beside = {n: (d * -11, 0, d * 13) for d, side in ((1, 'L'), (-1, 'R')) for n in (f'{side}-Hand', f'{side}-Forearm')}
    equip = {'Interactions': [{'Type': 'EquipItem'}]}
    item(IDS['RUBBER_GLOVES'], 'Rubber Gloves', 'Wear them to touch live wires and terminals without a shock.',
         Icon(m, 62, -14, 176, beside), [(SAP, 4), (LEATHER, 1), (FIBRE, 4)], tool=True,
         extra={'Categories': ['Items.Armors'], 'PlayerAnimationsId': 'Block', 'ItemSoundSetId': 'ISS_Armor_Leather',
                'Interactions': {'Primary': equip, 'Secondary': equip}, 'Armor': armor,
                'Tags': {'Type': ['Armor'], 'Family': ['Hydrodynamics']}})


# ==================================================================== ingredients
def coil():
    s = sheet('Copper_Coil')
    m = Model('Copper_Coil', s)
    for name, y in (('Low', 0), ('High', 18)):
        cylinder(m, name, 'y', (0, 0, 0), 11, y, y + 3, ramp='char', v=0.44,
                 cap=lambda c: c.fill('char', 0.46), parent=None)
    cylinder(m, 'Collar', 'y', (0, 0, 0), 4.4, 20, 21.6, ramp='steel', v=0.5, cap=lambda c: c.fill('steel', 0.55))
    cylinder(m, 'Bore', 'y', (0, 0, 0), 3, 20.5, 21.8, paint=smooth('char', 0.1), cap=lambda c: c.fill('char', 0.06))
    tube(m, 'Winding', 'U', 3, 18, 9.4, skin('copper', 0.56, 'U', 3, 18, ribs=3), at=(0, 0, 0))
    for i, x in enumerate((-4, 2)):
        m.box('End', (x, 13, 8.6), (x + 1.6, 14.6, 14), smooth('copper', 0.62), key=f'end{i}')
        m.box('Rise', (x + 0.1, 13.1, 12.5), (x + 1.5, 19, 14.1), smooth('copper', 0.66), key=f'rise{i}')
    item(COIL, 'Copper Coil', 'Copper wire on a spool. Part of motors, generators and transformers.', m, [(COPPER, 1), (SAP, 1)], out=2)


def magnet():
    s = sheet('Magnet')
    m = Model('Magnet', s)
    red = smooth('valve', 0.52)
    for i, sx in enumerate((-1, 1)):
        x = -13 if i == 0 else 5
        m.box('Arm', (x, 8, -4), (x + 8, 20, 4), red, key=f'arm{i}')
        m.box('Tip', (x - 0.3, 19.5, -4.3), (x + 8.3, 26, 4.3), smooth('steel', 0.62), key=f'tip{i}')
        m.box('Bend', (sx * 6.67 - 5, 2.33, -3.9), (sx * 6.67 + 5, 10.33, 3.9), red, rot=('z', sx * 45), key=f'bend{i}', ao=False)
    m.box('Bow', (-6, 0, -4.1), (6, 8, 4.1), red)
    item(MAGNET, 'Magnet', 'A strong horseshoe magnet. Part of motors, generators and relays.', Icon(m, -25, 20), [(IRON, 1), (CHARCOAL, 1)])


def solar_cell():
    s = sheet('Solar_Cell')
    m, h = carried('Solar_Cell', s, 9, 38)

    def cells(c):
        c.fill('white', 0.5)
        n = c.w // 2
        for x, y in ((0, 0), (n, 0), (0, n), (n, n)):
            b = (x + 0, y + 0, n - (x == 0), n - (y == 0))
            c.fill('cell', 0.42, b)
            for a, e in ((b[0], b[1]), (b[0] + b[2] - 1, b[1]), (b[0], b[1] + b[3] - 1), (b[0] + b[2] - 1, b[1] + b[3] - 1)):
                c.px(a, e, v=0.5, ramp='white')                  # clipped wafer corners
            c.fill('steel', 0.55, (x + n // 2 - (x == 0), y, 1, n - (y == 0)))
        c.glaze(0.1).brush(0.05)
    m.box('Frame', (-13, 0, -13), (13, 3, 13), {'top': plate('steel', 0.52, False), 'bottom': plate('char', 0.4), 'all': smooth('steel', 0.5)}, parent=h)
    m.box('Wafer', (-11, 2.6, -11), (11, 3.6, 11), {'all': smooth('cell', 0.4), 'top': cells, 'bottom': None}, parent=h)
    for i, (x, k) in enumerate(((-6, 'plus'), (3, 'minus'))):
        m.box('Tab', (x, 0.6, 12.5), (x + 3, 2.4, 17), smooth(WIRE[k], 0.55), key=f'tab{i}', parent=h)
    item(CELL, 'Solar Cell', 'A thin blue plate that turns sunlight into power. Part of solar panels.', Icon(m, 148, 14), [(COPPER, 1), (CHARCOAL, 1), (ROCK, 2)], out=2)


def parts():
    s = sheet('Machine_Parts')
    m, h = carried('Machine_Parts', s, 6, 0)
    g = m.group('Bearing', (-1, 13, -4), ('x', -12), h)

    def face(c):                                                 # drawn from the common centre, so that it runs over all four slabs
        c.fill('steel', 0.58)
    cylinder(m, 'Outer', 'z', (0, 0, 0), 13, -4, 4, paint=shell('steel', 0.52, vertical=True), cap=face, parent=g)
    cylinder(m, 'Balls', 'z', (0, 0, 0), 9.6, -4.3, 4.3, paint=smooth('char', 0.2), cap=lambda c: c.fill('char', 0.16), parent=g)
    for i in range(8):
        a = math.pi * (i + 0.5) / 4
        x, y = 7.7 * math.cos(a), 7.7 * math.sin(a)
        m.box('Ball', (x - 1.5, y - 1.5, -4.9), (x + 1.5, y + 1.5, 4.9), smooth('steel', 0.7), g, key='ball')
    cylinder(m, 'Inner', 'z', (0, 0, 0), 6, -5, 5, paint=shell('steel', 0.5, vertical=True), cap=face, parent=g)
    cylinder(m, 'Hole', 'z', (0, 0, 0), 3.6, -5.2, 5.2, paint=smooth('char', 0.1), cap=lambda c: c.fill('char', 0.05), parent=g)
    b = m.group('Bolt', (-7, 4.4, 9), ('y', -24), h)
    tube(m, 'Thread', 'E', -2, 13, 2.6, skin('steel', 0.52, 'E', -2, 13, ribs=2), smooth('steel', 0.6), b, at=(0, 0, 0))
    hexagon(m, 'Head', 'x', (0, 0, 0), 4.4, -6, -2, smooth('steel', 0.5), smooth('steel', 0.58), b)
    n = m.group('Nut', (12, 2.2, 5), ('y', 15), h)
    hexagon(m, 'Nut', 'y', (0, 0, 0), 4.4, -2, 2, smooth('iron', 0.5), smooth('iron', 0.6), n)
    cylinder(m, 'NutHole', 'y', (0, 0, 0), 2.2, -2.2, 2.2, paint=smooth('char', 0.1), cap=lambda c: c.fill('char', 0.06), parent=n)
    item(PARTS, 'Machine Parts', 'A bearing and bolts for everything that turns.', m, [(IRON, 1), (COPPER, 1)], out=2)


def circuit():
    s = sheet('Circuit')
    m, h = carried('Circuit', s, 9, 38)

    def traces(c):
        c.fill('green', 0.28).glaze(0.04)

        def line(pts):
            for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
                n = max(abs(x1 - x0), abs(y1 - y0), 1)
                for i in range(n + 1):
                    c.px(round(x0 + (x1 - x0) * i / n), round(y0 + (y1 - y0) * i / n), v=0.44, ramp='green')
        for i in range(4):
            line([(3 + 2 * i, 17), (3 + 2 * i, 12 - i), (9, 6 + i)])
            line([(16, 6 + 2 * i), (20, 6 + 2 * i), (22 + i, 8 + 2 * i), (22 + i, 17)])
        for x, y in ((2, 2), (c.w - 3, 2), (2, c.h - 3), (c.w - 3, c.h - 3)):
            c.fill('steel', 0.6, (x - 1, y - 1, 2, 2))
    m.box('Board', (-14, 0, -10), (14, 2.4, 10), {'all': smooth('green', 0.24), 'top': traces}, parent=h)
    m.box('Chip', (-5, 2.4, -6), (3, 5, 2), smooth('char', 0.34), parent=h)
    m.box('Pins', (-6, 2.3, -5), (4, 3.4, 1), smooth('steel', 0.62), parent=h)
    cylinder(m, 'Can', 'y', (9, 0, -5), 3.2, 2.4, 10, paint=smooth('iron', 0.5), cap=smooth('steel', 0.62), parent=h)
    m.box('Relay', (-12, 2.4, -7), (-8, 7, 0), smooth('safety', 0.5), parent=h)
    m.box('Terminals', (-6, 2.4, 5), (12, 7, 9.4), smooth('char', 0.42), parent=h)
    for i, k in enumerate(('L1', 'L2', 'L3', 'N')):
        m.box('Screw', (-4.6 + 4.4 * i, 6.6, 6), (-2.2 + 4.4 * i, 7.5, 8.4), smooth(WIRE[k], 0.6), key=f'screw{k}', parent=h)
    item(CIRCUIT, 'Circuit', 'A printed board. Part of everything that switches or measures.', Icon(m, 140, 14), [(COPPER, 1), (FIBRE, 1), (SAP, 1)], out=2)


def define():
    for f in (multimeter, wrench, cutters, analyzer, reels, gloves, coil, magnet, solar_cell, parts, circuit):
        f()
