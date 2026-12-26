"""Held tools, the line reel, the rubber gloves and the ingredients, in the style of the machines (STYLE.md).

Held things hang on the hand by a piece node called R-Attachment (the player's bone of that name): the origin is
the middle of the fist, +y points up, -z back at the player, +x to the player's left. So faces to read (dials,
screens) are 'back' faces, and flat tools (wrench, cutters) lie in the y-z plane like the vanilla ones. The
position of the piece only counts when the item lies on the ground. 64 units per block."""
import math
import os

import numpy as np

from .base import write_json, write_png
from .cables import tube, skin
from .emit import CELL, CHARCOAL, CIRCUIT, COIL, COPPER, FIBRE, IDS, IRON, LEATHER, MAGNET, PARTS, ROCK, SAP, item
from .kit import COMMON, SERVER, Model, Sheet, rotation
from .paint import Canvas, enamel, fins, over, plate, screen, shell, smooth
from .parts import WIRE, cylinder, disc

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
    return Sheet(name, f'Items/HyTech/{name}/{name}_Texture.png')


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
FONT = {'V': ['#...#', '#...#', '#...#', '.#.#.', '..#..'], 'A': ['.###.', '#...#', '#####', '#...#', '#...#'], 'H': ['#...#', '#...#', '#####', '#...#', '#...#'],
        'z': ['....', '####', '..#.', '.#..', '####'], 'O': ['.###.', '#...#', '#...#', '.#.#.', '##.##'], 'D': ['####.', '#...#', '#...#', '#...#', '####.'],
        'C': ['.####', '#....', '#....', '#....', '.####'], 'm': ['.....', '##.#.', '#.#.#', '#.#.#', '#.#.#'], 'k': ['#..#', '#.#.', '##..', '#.#.', '#..#'],
        'M': ['#...#', '##.##', '#.#.#', '#...#', '#...#'], '=': ['#######', '.......', '##.#.##'], '~': ['.##...#', '#..#..#', '#...##.']}   # O is the ohm sign


def write(c, text, x, y, ramp='char', v=0.12):
    """Small letters from (x, y) on; returns where the next one goes."""
    for k in text:
        for j, row in enumerate(FONT[k]):
            for i, s in enumerate(row):
                if s == '#':
                    c.px(x + i, y + j, v=v, ramp=ramp)
        x += len(FONT[k][0]) + 1
    return x


# the dial's positions, as in GridEdit.MeterMode: name, letters at the dial, the sign below them, letters on the display (current, unit)
MODES = [('DC_VOLTS', 'V', '=', 'DC', 'V'), ('AC_VOLTS', 'V', '~', 'AC', 'V'), ('DC_AMPS', 'A', '=', 'DC', 'A'), ('AC_AMPS', 'A', '~', 'AC', 'A'),
         ('HERTZ', 'Hz', '', '', 'Hz'), ('OHMS', 'O', '', '', 'O')]
TURN = [-125 + 50 * i for i in range(6)]
LCD = (-11.5, 20.5, 11.5, 33.5)                 # the display on the meter's body, two pixels per unit
DIGITS = [(6 + 10 * i, 3, 7, 13) for i in range(4)]      # on the display, in pixels: x, y, width, height
SEGMENTS = {'0': 'abcdef', '1': 'bc', '2': 'abged', '3': 'abgcd', '4': 'fgbc', '5': 'afgcd', '6': 'afgedc', '7': 'abc', '8': 'abcdefg', '9': 'gfabcd',
            'L': 'fed', 'F': 'afge', 'U': 'fedcb', 'E': 'afged', '-': 'g'}


def digit(c, k, x=0, y=0, ramp='char', v=0.1):
    """A digit of seven bars, 7 x 13 pixels."""
    for s, box in {'a': (1, 0, 5, 2), 'g': (1, 6, 5, 1), 'd': (1, 11, 5, 2), 'f': (0, 1, 2, 5), 'b': (5, 1, 2, 5), 'e': (0, 7, 2, 5), 'c': (5, 7, 2, 5)}.items():
        if s in SEGMENTS[k]:
            c.fill(ramp, v, (x + box[0], y + box[1]) + box[2:])


def body(m):
    """The hand and the meter's body in it: the fist holds the lower end between the two sockets."""
    return m.group('Body', (0, 3, 0), None, m.piece(HAND, (0, 10, 0)))


# which pins the meter still holds: the end of the item state -> (black, red), as in Multimeters.java
HELD = {'': (True, True), '_Red': (False, True), '_Black': (True, False), '_None': (False, False)}


def multimeter():
    s = sheet('Multimeter')
    models = {MODES[i][0] + end: meter(s, i, *pins) for i in range(len(MODES)) for end, pins in HELD.items()}
    first = MODES[0][0]
    path = lambda k: {'Model': models[k].path, 'Texture': s.path}
    item(IDS['MULTIMETER'], 'Multimeter', 'Left click puts the black pin on a wire, a cable or a terminal, right click the red one. '
         'Crouch and right click turns the dial, crouch and left click takes the pins off.',
         Icon(models[first], 155, 18, -8), [(COPPER, 1), (SAP, 1), (IRON, 1)], secondary=IDS['PROBE'], tool=True,
         extra={**path(first), 'Interactions': {'Primary': IDS['PROBE'], 'Secondary': IDS['PROBE']},
                'State': {k: {'Variant': True, 'Recipe': None, **path(k)} for k in models if k != first}})


def meter(s, mode, black, red):
    """A field instrument of about 1960: beige face in a worn yellow holster, bakelite dial, carrying strap, and a pin clipped to
    each side as long as it is not in use."""
    end = next(k for k, v in HELD.items() if v == (black, red))
    m = Held('Multimeter' + ('' if mode == 0 and not end else f'_{MODES[mode][0]}{end}'), s)
    h = body(m)
    m.box('Holster', (-13.5, -10, -4), (13.5, 35.5, 5), smooth('safety', 0.48), h)
    m.box('Stand', (-9, 0, 5), (9, 29, 6), plate('char', 0.42, False), h)
    for x in (-14.4, 11.6):                                      # rubber corners, black from use
        for y in (-10.8, 29.6):
            m.box('Corner', (x, y, -5.6), (x + 2.8, y + 6.8, 5.6), smooth('bakelite', 0.3), h, key=f'corner{x > 0}{y > 0}')
    for x in (-8, 6):                                            # the strap
        m.box('StrapEnd', (x, 34, -1.5), (x + 2, 38.6, 1.5), smooth('leather', 0.5), h, key='strapend')
        m.box('Buckle', (x - 0.4, 35, -1.9), (x + 2.4, 36.6, 1.9), smooth('steel', 0.6), h, key='buckle')
    m.box('Strap', (-8, 37.6, -1.4), (8, 39.4, 1.4), smooth('leather', 0.54), h)

    def front(c):
        enamel('beige', 0.7)(c)
        for x in range(2, c.w - 2):                              # engraved line between dial and sockets
            c.px(x, 73, dv=-0.12)
        cx, cy = 24, 52
        for a, (_, letters, sign, _, _) in zip(TURN, MODES):
            x, y = cx + 18.6 * math.sin(math.radians(a)), cy - 18.6 * math.cos(math.radians(a))
            w = sum(len(FONT[k][0]) + 1 for k in letters) - 1
            top = round(y - (4.5 if sign else 2.5))
            on = a == TURN[mode]
            write(c, letters, round(x - w / 2), top, *(('valve', 0.36) if on else ('char', 0.14)))
            if sign:
                write(c, sign, round(x - 3.5), top + 6, *(('valve', 0.36) if on else ('char', 0.14)))
            for r in (13, 14):                                   # a tick towards the dial
                c.px(cx + r * math.sin(math.radians(a)), cy - r * math.cos(math.radians(a)), v=0.16, ramp='char')
        for x, k in ((14, 'minus'), (29, 'plus')):               # beside the sockets
            c.glyph(k, x, 77, 'char', 0.14)
        c.worn = None
    m.box('Front', (-12, -9, -5), (12, 34.5, -4), {'back': front, 'all': smooth('beige', 0.5)}, h, dense=2)
    m.box('Bezel', (-12.6, 19.2, -5.7), (12.6, 34.8, -4.8), smooth('bakelite', 0.3), h)

    def lcd(c):
        c.fill('patina', 0.86)
        _, _, _, current, unit = MODES[mode]
        write(c, current, 3, 19)
        write(c, unit, 34, 19)
        c.light()
    x0, y0, x1, y1 = LCD
    m.box('Display', (x0, y0, -6), (x1, y1, -5.4), {'back': lcd, 'all': smooth('char', 0.2)}, h, shade='fullbright', ao=False, dense=2, key=f'display{mode}')
    at = (0, 8.5, 0)
    cylinder(m, 'Dial', 'z', at, 6, -6.4, -4.8, paint=smooth('bakelite', 0.34), cap=smooth('bakelite', 0.38), n=12, parent=h)
    g = m.group('Turn', at, ('z', TURN[mode]), h)
    m.box('Knob', (-1.7, -5.8, -8.4), (1.7, 5.8, -6.2), smooth('bakelite', 0.52), g)
    m.box('Mark', (-0.6, 1.2, -8.7), (0.6, 5.4, -8.2), smooth('white', 0.86), g)
    for sx, ramp, v, there in ((1, 'char', 0.12, black), (-1, 'valve', 0.55, red)):   # minus on the player's left, plus on the right
        x, rubber = sx * 9, smooth(ramp, v)
        cylinder(m, f'Ring{ramp}', 'z', (x, -4.5, 0), 2.7, -5.8, -4.8, paint=smooth('steel', 0.5), cap=smooth(ramp, 0.55 if sx < 0 else 0.3), parent=h)
        m.box('Plug', (x - 1.5, -6, -9), (x + 1.5, -3, -5.4), rubber, h, key=f'plug{ramp}')
        span = lambda p, q: sorted((sx * p, sx * q))
        a, b = span(13, 18.6)
        m.box('Clip', (a, 8, -2.6), (b, 11, 3.4), smooth('steel', 0.46), h, key=f'clip{ramp}')
        if there:                                                # out to the side, back, and up to the pin in its clip
            a, b = span(9, 17)
            m.box('Lead', (a, -5.5, -8.8), (b, -3.5, -6.8), rubber, h, key=f'lead{ramp}')
            a, b = span(15.1, 17.1)
            m.box('Turnback', (a + 0.1, -5.65, -8.9), (b + 0.1, -3.65, 1.4), rubber, h, key=f'turn{ramp}')
            m.box('Rise', (a, -5.5, -0.6), (b, 5, 1.3), rubber, h, key=f'rise{ramp}')
            at = (sx * 16.1, 0, 0.4)
            cylinder(m, f'Pin{ramp}', 'y', at, 2.1, 4.5, 19, paint=shell(ramp, v + 0.05, vertical=True), cap=rubber, parent=h)
            cylinder(m, f'Guard{ramp}', 'y', at, 2.9, 18, 19.6, paint=rubber, cap=rubber, parent=h)
            m.box('Tip', (at[0] - 0.7, 19, -0.3), (at[0] + 0.7, 27, 1.1), smooth('steel', 0.7), h, key='tip')
        else:                                                    # its lead hangs down into the hand
            m.box('Lead', (x - 1, -11.5, -8.6), (x + 1, -5, -6.6), rubber, h, key=f'leaddown{ramp}')
    return m


# An effect's model hangs this much lower on the hand than the held item itself (seen in the game).
LOWER = 10


def plate_on(m, box, paint):
    """A thin plate over the display, `box` in its pixels."""
    x, y, w, h = box
    m.box('Glyph', (LCD[2] - (x + w) / 2, LCD[3] - (y + h) / 2 + LOWER, -6.35), (LCD[2] - x / 2, LCD[3] - y / 2 + LOWER, -6.1),
              {'back': paint, 'all': None}, body(m), shade='fullbright', ao=False, dense=2)


def display_signs():
    """What stands on the display: name of each sign -> (its box in the display's pixels, how it is painted)."""
    signs = {}
    for i, box in enumerate(DIGITS):
        for k in '0123456789-' + ('F', 'U', 'L', 'E')[i]:
            signs[f'{i}_' + ('Dash' if k == '-' else k)] = (box, lambda c, k=k: digit(c.hole(), k))
        if i < 3:
            signs[f'Point{i}'] = ((box[0] + 7.5, 14.5, 2, 2), lambda c: c.fill('char', 0.1))
    signs['Minus'] = ((1, 9, 4, 1), lambda c: c.fill('char', 0.1))
    for k in 'mkM':
        w = len(FONT[k][0])
        signs['Prefix_' + {'m': 'Milli', 'k': 'Kilo', 'M': 'Mega'}[k]] = ((27, 19, w, 5), lambda c, k=k: write(c.hole(), k, 0, 0))

    def lit(paint):
        def f(c):
            paint(c)
            c.a[c.v < 0.4] = 1                                   # what was painted dark is there
            c.light()
        return f
    return {name: (box, lit(paint)) for name, (box, paint) in signs.items()}


def readings():
    """One entity effect per sign and place, each attaching a plate to the hand (MeterFace.java)."""
    out = {}
    for name, (box, lit) in display_signs().items():
        s = Sheet('Meter_' + name, f'Items/HyTech/Multimeter/Reading/{name}.png')
        m = Held(name, s)
        plate_on(m, box, lit)
        out[name] = m
    return out


def particles():
    """The same signs as particles, for effects that attach no model and so do not make the client build the player anew. Each is a
    square picture of the whole display with only that sign on it, fixed to the node Display of the held meter."""
    one = lambda v: {'Min': v, 'Max': v}
    size = 0.25                                                  # 64 pixels are half of 64 units, 32 pixels at scale 1 a block
    for name, (box, paint) in display_signs().items():
        c = Canvas(round(box[2]), round(box[3]), 'back', 0)
        c.v[:] = 0.9
        paint(c)
        img = np.zeros((64, 64, 4), np.uint8)
        x, y = 9 + round(box[0]), 19 + round(box[1])
        img[y:y + c.h, x:x + c.w] = np.clip(np.round(c.rgba(np.ones((c.h, c.w)))), 0, 255)
        id, folder = 'HyTech_Meter_P_' + name, os.path.join(SERVER, 'Particles', 'HyTech')
        write_png(os.path.join(COMMON, 'Particles', 'Textures', 'HyTech', id + '.png'), img)
        write_json(os.path.join(folder, id + '_Sign.particlespawner'), {
            'RenderMode': 'BlendLinear', 'ParticleRotationInfluence': 'None', 'LinearFiltering': False, 'LightInfluence': 0,
            'ParticleRotateWithSpawner': True, 'MaxConcurrentParticles': 1, 'TotalParticles': {'Min': 1, 'Max': 1}, 'SpawnBurst': True, 'SpawnRate': one(1.0),
            'ParticleLifeSpan': one(100000.0), 'TrailSpawnerPositionMultiplier': 1.0, 'TrailSpawnerRotationMultiplier': 1.0,
            'Particle': {'Texture': f'Particles/Textures/HyTech/{id}.png', 'ScaleRatioConstraint': 'OneToOne', 'SoftParticles': 'Disable',
                         'Animation': {k: {'Opacity': 1.0} for k in ('0', '100')},
                         'InitialAnimationFrame': {'Opacity': 1.0, 'Scale': {'X': one(size), 'Y': one(size)}}}})
        write_json(os.path.join(folder, id + '.particlesystem'), {'Spawners': [{'SpawnerId': id + '_Sign'}], 'CullDistance': 20.0, 'IsImportant': True})
        there = [{'SystemId': id, 'TargetEntityPart': 'PrimaryItem', 'TargetNodeName': 'Display', 'PositionOffset': {'X': 0, 'Y': 0, 'Z': -0.02},
                  'RotationOffset': {'Yaw': 180, 'Pitch': 0, 'Roll': 0}, 'ClearParticlesOnRemove': True}]
        write_json(os.path.join(SERVER, 'Entity', 'Effects', 'HyTech', id + '.json'),
                   {'Infinite': True, 'Debuff': False, 'ApplicationEffects': {'Particles': there, 'FirstPersonParticles': there}})


def pins():
    """A test pin, its tip at the origin, the handle along +z; the leads end in it."""
    out = []
    for name, ramp, v in (('Black', 'char', 0.12), ('Red', 'valve', 0.55)):
        s = sheet('Meter_Pin_' + name)
        m = Model('Meter_Pin_' + name, s)
        m.box('Tip', (-0.6, -0.6, -1), (0.6, 0.6, 5), smooth('steel', 0.7))
        cylinder(m, 'Guard', 'z', (0, 0, 0), 2.4, 4.6, 6, paint=smooth(ramp, v), cap=smooth(ramp, v))
        cylinder(m, 'Handle', 'z', (0, 0, 0), 1.7, 5.8, 16, paint=shell(ramp, v + 0.05), cap=smooth(ramp, v))
        out.append(m)
    return out


def finish(dry=False):
    """Everything around the multimeter that is no item. No names."""
    if dry:
        return []
    for name, m in readings().items():
        m.sheet.build().save()
        write_json(os.path.join(SERVER, 'Entity', 'Effects', 'HyTech', f'HyTech_Meter_{name}.json'),
                   {'Infinite': True, 'Debuff': False, 'ModelAttachments': [{'Model': m.path, 'Texture': m.sheet.path}]})
    particles()
    for m in pins():
        m.sheet.build().save()
        write_json(os.path.join(SERVER, 'Models', 'HyTech', f'HyTech_{m.name}.json'), {
            'Model': m.path, 'Texture': m.sheet.path, 'MinScale': 1, 'MaxScale': 1,
            'HitBox': {'Max': {'X': 0.04, 'Y': 0.04, 'Z': 0.25}, 'Min': {'X': -0.04, 'Y': -0.04, 'Z': 0}}})
    for name, rgb in (('Black', (34, 34, 38)), ('Red', (178, 52, 50))):      # the leads: a band an eighth of the beam wide
        img = np.zeros((32, 32, 4), np.uint8)
        img[..., :3] = rgb
        img[14:18, :, 3] = 255
        img[14, :, :3] = [min(255, c + 34) for c in rgb]
        img[17, :, :3] = [int(c * 0.7) for c in rgb]
        write_png(os.path.join(COMMON, 'Trails', f'HyTech_Lead_{name}.png'), img)
        write_json(os.path.join(SERVER, 'Entity', 'Beams', f'HyTech_Lead_{name}.json'), {'TexturePath': f'Trails/HyTech_Lead_{name}.png'})
    interactions = os.path.join(SERVER, 'Item', 'Interactions')
    write_json(os.path.join(interactions, IDS['PROBE'] + '.json'), {'Type': IDS['PROBE'], 'Failed': {'Type': IDS['PROBE_AIR']}})
    return []


def grip(m, h, y0, y1, r=4.2):
    """A turned bakelite handle: grooves for the fingers, a steel ferrule above, a brass rivet at the end."""
    cylinder(m, 'Grip', 'y', (0, 0, 0), r, y0, y1, paint=fins('bakelite', 0.44, 5, False, 0.1), cap=smooth('bakelite', 0.4), parent=h)
    cylinder(m, 'GripEnd', 'y', (0, 0, 0), r + 0.7, y0 - 2, y0 + 1.4, paint=smooth('bakelite', 0.4), cap=disc('bakelite', 0.42), parent=h)
    cylinder(m, 'GripRivet', 'y', (0, 0, 0), 1.4, y0 - 2.6, y0 - 1, paint=smooth('brass', 0.5), cap=smooth('brass', 0.56), parent=h)
    cylinder(m, 'Ferrule', 'y', (0, 0, 0), r + 0.3, y1 - 2.4, y1 + 0.8, paint=smooth('steel', 0.52), cap=disc('steel', 0.5), parent=h)


def wrench():
    s = sheet('Wrench')
    m = Held('Wrench', s)
    h = m.piece(HAND, (0, 20, 0))
    h = m.group('Turn', (0, 0, 0), ('y', 28), h)    # the jaws look past the fist, not straight ahead
    steel, bright = smooth('steel', 0.46), smooth('steel', 0.62)
    grip(m, h, -16, 9)

    def shank(c):                                                   # forged: a sunken field between two ribs
        steel(c)
        if c.w > 5:
            c.fill('char', 0.42, (2, 2, c.w - 4, c.h - 3))
            c.add(-0.08, (2, 2, c.w - 4, 1))
    m.box('Shaft', (-2, 8, -3.5), (2, 28, 3.5), shank, h)
    head = m.group('Head', (0, 30, 0), ('x', 20), h)              # the jaws open aslant, as on every adjustable wrench
    m.box('Body', (-3, -5, -9), (3, 6, 8), steel, head)
    m.box('Shoulder', (-2.8, -3, -11), (2.8, 9, -3), steel, head)
    cylinder(m, 'Eye', 'x', (0, 0.6, -5.6), 1.7, -3.5, 3.5, paint=smooth('char', 0.3), cap=smooth('char', 0.2), parent=head)
    m.box('Jaw', (-3.2, 5, -11.5), (3.2, 20, -4.5), steel, head)
    m.box('JawFace', (-2.7, 9, -5), (2.7, 20.4, -3.9), {'front': fins('steel', 0.66, 2, False), 'all': bright}, head)
    m.box('JawTip', (-3, 18, -9.5), (3, 22, -4.7), steel, head)
    m.box('Slide', (-2.6, 3, 2), (2.6, 9, 8.8), bright, head)
    m.box('Moving', (-3.1, 7, 3.4), (3.1, 18, 9), steel, head)
    m.box('MovingFace', (-2.6, 9, 2.7), (2.6, 18.3, 4), {'back': fins('steel', 0.66, 2, False), 'all': bright}, head)
    cylinder(m, 'Worm', 'z', (0, 1.5, 0), 3.9, 0, 6, paint=fins('brass', 0.46, 2, False, 0.16), cap=smooth('brass', 0.42), parent=head)
    item(IDS['WRENCH'], 'Wrench', 'Use it to turn a block, to pick the phase of a cable face or to mend a torn pipe. Crouch and use it to pick the block up.',
         Icon(m, 68, 16, -42), [(IRON, 2), (SAP, 1)], secondary=IDS['WRENCH_USE'], tool=True,
         extra={'DroppedItemAnimation': 'Items/Animations/Dropped/Dropped_Diagonal_Left.blockyanim'})


def cutters():
    """Lineman's pliers: drop-forged jaws, handles in thick red rubber with a guard that keeps the hand from the metal."""
    s = sheet('Wire_Cutters')
    m = Held('Wire_Cutters', s)
    h = m.piece(HAND, (0, 15, 0))
    h = m.group('Turn', (0, 0, 0), ('y', 28), h)
    steel = smooth('steel', 0.46)
    for i, sz in enumerate((1, -1)):
        g = m.group(f'Half{i}', (0, 16, 0), ('x', -sz * 13), h)   # turns the lower end towards sz * z
        z = lambda a, b: tuple(sorted((sz * a, sz * b)))
        x = 2.6 if i else 2.9
        a, b = z(-3, 3.4)
        m.box(f'Handle{i}', (-3, -27, a), (3, -5, b), fins('valve', 0.46, 4, False, 0.07), g)
        a, b = z(-3.4, 3.8)
        m.box(f'End{i}', (-3.4, -30, a), (3.4, -25.6, b), smooth('valve', 0.4), g)
        a, b = z(-3.2, 5.8)
        m.box(f'Stop{i}', (-3.8, -8, a), (3.8, -5, b), smooth('valve', 0.38), g)
        a, b = z(-3.1, 3.0)
        m.box(f'Neck{i}', (-x, -6, a), (x, 5, b), steel, g)
        j = m.group(f'Jaw{i}', (0, 2, 0), ('x', sz * 6), g)       # a little open: the two edges make a V
        a, b = z(-0.4, -8)
        m.box(f'Cheek{i}', (-x - 0.5, 0, a), (x + 0.5, 11, b), steel, j)
        a, b = z(-1, -6.4)
        m.box(f'Blade{i}', (-x, 10, a), (x, 18, b), smooth('steel', 0.5), j)
        a, b = z(-1, -4.6)
        m.box(f'Nose{i}', (-x + 0.5, 17.4, a), (x - 0.5, 22, b), smooth('steel', 0.52), j)
        a, b = z(0.5, -1.6)
        m.box(f'Edge{i}', (-1.3, 4, a), (1.3, 20, b), smooth('steel', 0.8), j)
    cylinder(m, 'Pivot', 'x', (0, 16, 0), 4.2, -4.4, 4.4, paint=smooth('char', 0.4), cap=disc('char', 0.44), parent=h)
    cylinder(m, 'Bolt', 'x', (0, 16, 0), 2, -4.9, 4.9, paint=smooth('brass', 0.5), cap=smooth('brass', 0.56), parent=h)
    item(IDS['WIRE_CUTTERS'], 'Wire Cutters', 'Use them on a wire or cable to cut it.',
         Icon(m, 68, 16, -42), [(IRON, 1), (SAP, 1)], secondary=IDS['CUT'], tool=True,
         extra={'DroppedItemAnimation': 'Items/Animations/Dropped/Dropped_Diagonal_Left.blockyanim'})


def analyzer():
    """The multimeter's big brother: the same worn yellow holster with rubber corners and a beige face, a round-cornered tube with the
    three phases, two bakelite knobs and a key; on top the four test sockets and a leather strap."""
    s = sheet('Analyzer')
    m = Held('Analyzer', s)
    h = m.piece(HAND, (0, 1, 0))
    h = m.group('Lift', (0, 3, 0), None, h)
    m.box('Holster', (-18, 0, -4), (18, 25, 5), smooth('safety', 0.48), h)
    m.box('Stand', (-12, 3, 5), (12, 22, 6), plate('char', 0.42, False), h)
    for x in (-19, 16):                                          # rubber corners
        for y in (-0.9, 19.9):
            m.box('Corner', (x, y, -5.6), (x + 3, y + 6, 6.2), smooth('bakelite', 0.3), h, key=f'corner{x > 0}{y > 0}')

    def front(c):
        enamel('beige', 0.7)(c)
        cx = 2 * (16.4 + 11.8)                                   # ticks around the two knobs
        for y in (17, 10.4):
            for a in range(-120, 121, 40):
                for r in (6.6, 7.4):
                    c.px(cx + r * math.sin(math.radians(a)), 2 * (23.6 - y) - r * math.cos(math.radians(a)), v=0.16, ramp='char')
        c.worn = None
    m.box('Front', (-16.4, 1.4, -5), (16.4, 23.6, -4), {'back': front, 'all': smooth('beige', 0.5)}, h, dense=2)

    def waves(c):
        screen()(c)
        n = 5
        for x in range(c.w // 2 % (2 * n), c.w, 2 * n):
            c.add(0.07, (x, 0, 1, c.h))
        for y in range(c.h // 2 % (2 * n), c.h, 2 * n):
            c.add(0.07, (0, y, c.w, 1))
        for p, ramp in ((2, 'green'), (1, 'yellow'), (0, 'valve')):
            ys = [round(c.h / 2 - 0.5 - (c.h / 2 - 6) * math.sin(2 * math.pi * (x / 38 - p / 3))) for x in range(-1, c.w)]
            for x, (a, b) in enumerate(zip(ys, ys[1:])):         # a line without gaps
                for y in range(min(a, b), max(a, b) + 1):
                    c.px(x, y, v=0.72, ramp=ramp).px(x, y + 1, v=0.6, ramp=ramp)
        c.light()
        for k, w in enumerate((3, 2, 1)):                        # the round corners of the tube
            for y in (k, c.h - 1 - k):
                for x in (*range(w), *range(c.w - w, c.w)):
                    c.px(x, y, v=0.2, ramp='bakelite')
    # the screen sits on the player's left, the hand covers the other side
    m.box('Bezel', (-7, 3.4, -5.8), (14, 21.8, -4.6), smooth('bakelite', 0.32), h)
    m.box('Screen', (-6, 4.4, -6.2), (13, 20.8, -5.4), {'back': waves, 'all': smooth('char', 0.2)}, h, shade='fullbright', ao=False, dense=2)
    m.box('Hood', (-7.6, 20.8, -7.6), (14.6, 22.4, -4.8), smooth('bakelite', 0.36), h)
    for i, (y, turn) in enumerate(((17, 30), (10.4, -50))):
        cylinder(m, f'Dial{i}', 'z', (-11.8, y, 0), 2.9, -6.2, -4.8, paint=smooth('bakelite', 0.32), cap=smooth('bakelite', 0.36), parent=h)
        g = m.group(f'Knob{i}', (-11.8, y, 0), ('z', turn), h)
        m.box('Bar', (-1, -2.7, -8), (1, 2.7, -6), smooth('bakelite', 0.52), g, key='Bar')
        m.box('Mark', (-0.4, 0.4, -8.3), (0.4, 2.5, -7.8), smooth('white', 0.86), g, key='Mark')
    m.box('Key', (-13.6, 4, -6.2), (-10, 6.2, -4.8), smooth('valve', 0.5), h)
    for i, k in enumerate(('N', 'L3', 'L2', 'L1')):               # the test sockets on top
        x = -9.6 + 6.4 * i
        cylinder(m, f'SocketRing{i}', 'y', (x, 0, 0.5), 2.7, 24.6, 26, paint=smooth('steel', 0.5), cap=smooth('steel', 0.5), parent=h)
        cylinder(m, f'Socket{i}', 'y', (x, 0, 0.5), 2.1, 25, 28, paint=smooth(WIRE[k], 0.55), cap=over(smooth(WIRE[k], 0.58), dot('char', 0.1, 1.2)), parent=h)
    for x in (-15.4, 13):                                         # the strap
        m.box('Lug', (x, 24.4, -1), (x + 2.4, 31.4, 2), smooth('leather', 0.5), h, key='lug')
        m.box('Buckle', (x - 0.4, 26.4, -1.4), (x + 2.8, 28, 2.4), smooth('steel', 0.6), h, key='buckle')
    m.box('Strap', (-15.4, 30.4, -0.9), (15.4, 32.2, 1.9), smooth('leather', 0.54), h)
    item(IDS['ANALYZER'], 'Grid Analyzer', 'Use it on any block to see a drawing of its whole network, with values.',
         Icon(m, 150, 28), [(CIRCUIT, 1), (COIL, 1), (IRON, 1), (SAP, 2)], secondary=IDS['ANALYZE'], tool=True)


def reel():
    """A drum of line in a steel fork with a bakelite handle; a crank on the side winds it up."""
    s = sheet('Line_Reel')
    m = Held('Line_Reel', s)
    h = m.piece(HAND, (0, 16, 0))
    w = 7.0                                                       # half the width inside the drum
    at = (0, 27, 0)
    grip(m, h, -13, 7)
    m.box('Yoke', (-w - 5, 8, -3), (w + 5, 11.5, 3), smooth('char', 0.46), h)
    for x in (-w - 5, w + 2.5):
        m.box('Arm', (x - (0.12 if x < 0 else 0), 8.2, -2.8), (x + 2.5 + (0.12 if x > 0 else 0), 30, 2.8), over(smooth('char', 0.5), lambda c: c.bolts(1)), h, key=f'arm{x > 0}')
    cylinder(m, 'Axle', 'x', at, 2, -w - 6, w + 6, paint=smooth('steel', 0.5), cap=smooth('steel', 0.62), parent=h)
    for x in (-w - 2, w):
        cylinder(m, 'Flange', 'x', at, 14, x, x + 2, ramp='safety', v=0.5, cap=disc('safety', 0.48), n=12, parent=h)
    for i, k in enumerate(('L1', 'N')):
        x = -w + 7 * i
        tube(m, f'Coil{k}', 'E', x, x + 7, 10.5, skin('steel', 0.5, 'E', x, x + 7, ribs=2), None, h, at=at)
        a = x + 5.4 if k == 'N' else x
        tube(m, f'Mark{k}', 'E', a, a + 1.6, 11.2, smooth(WIRE[k], 0.6), smooth(WIRE[k], 0.55), h, at=at)
    c = m.group('Crank', (-w - 6, 27, 0), ('x', 35), h)             # on the player's right
    m.box('CrankArm', (-1.6, -1.8, -1.6), (0.2, 9, 1.6), smooth('steel', 0.54), c)
    cylinder(m, 'CrankGrip', 'x', (0, 7.2, 0), 1.8, -7, -1.4, paint=smooth('bakelite', 0.46), cap=smooth('bakelite', 0.5), parent=c)
    item(IDS['LINE_REEL'], 'Line Reel', 'Hangs overhead lines. Use it on a pole, then on the next one, at most 32 blocks away: the line gets as many phases as the poles have. '
         'It costs 1 Light Cable per 2 blocks, twice that for three phases; the reel stays. Crouch and use it to take the lines of a pole down and get the cable back.',
         Icon(m, 160, 16), [(IDS['CABLE'], 8), (IRON, 1)], secondary=IDS['HANG_LINE'], stack=20, extra={'Tags': {'Type': ['Tool']}})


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
        m.box('Back', (-sx * 6 - 0.7, -5.4, -5.6), (-sx * 6 + 0.7, 0.4, 5.6), over(gum(0.44), lambda c: c.inset(1, 0.1, 0.05)), hand, key=f'back{side}')
        m.box('Cuff', (-5.4, -7, -7.4), (5.4, 4, 7.4), gum(0.46), arm, key=f'cuff{side}')
        m.box('Band', (-5.8, -3.6, -7.8), (5.8, -1.6, 7.8), smooth('leather', 0.44), arm, key=f'band{side}')
        m.box('Clasp', (-6.3 if sx < 0 else 5.2, -4.2, -2), (-5.2 if sx < 0 else 6.3, -1, 2), smooth('brass', 0.5), arm, key=f'clasp{side}')
        m.box('Rim', (-6.6, 3.5, -8.6), (6.6, 7.5, 8.6), rim, arm, key=f'rim{side}')
    armor = {'ArmorSlot': 'Hands', 'BaseDamageResistance': 0, 'CosmeticsToHide': ['Gloves'],
             'DamageResistance': {'Physical': [{'Amount': 0.01, 'CalculationType': 'Percent'}]}}
    # for the icon the left glove moves next to the right one
    beside = {n: (d * -11, 0, d * 13) for d, side in ((1, 'L'), (-1, 'R')) for n in (f'{side}-Hand', f'{side}-Forearm')}
    equip = {'Interactions': [{'Type': 'EquipItem'}]}
    item(IDS['RUBBER_GLOVES'], 'Rubber Gloves', 'Wear them to touch live wires and terminals without a shock.',
         Icon(m, 62, -14, 176, beside), [(SAP, 4), (LEATHER, 1), (FIBRE, 4)], tool=True,
         extra={'PlayerAnimationsId': 'Block', 'ItemSoundSetId': 'ISS_Armor_Leather',
                'Interactions': {'Primary': equip, 'Secondary': equip}, 'Armor': armor,
                'Tags': {'Type': ['Armor'], 'Family': ['HyTech']}})


# ==================================================================== ingredients
def coil():
    s = sheet('Copper_Coil')
    m = Model('Copper_Coil', s)
    for name, y in (('Low', 0), ('High', 18)):
        cylinder(m, name, 'y', (0, 0, 0), 11, y, y + 3, ramp='bakelite', v=0.48, cap=disc('bakelite', 0.5), n=12)
    cylinder(m, 'Collar', 'y', (0, 0, 0), 4.4, 20, 21.6, ramp='brass', v=0.46, cap=disc('brass', 0.52))
    cylinder(m, 'Bore', 'y', (0, 0, 0), 3, 20.5, 21.8, paint=smooth('char', 0.1), cap=lambda c: c.fill('char', 0.06))
    tube(m, 'Winding', 'U', 3, 18, 9.4, skin('copper', 0.46, 'U', 3, 18, ribs=3), at=(0, 0, 0))
    m.box('Tape', (-3, 2.9, 8.9), (3, 18.1, 10), smooth('ceramic', 0.5))         # a cotton tape holds the layers
    for i, x in enumerate((-5.4, 3.8)):                             # its ends go to two terminals on the upper flange
        m.box('End', (x, 13, 8.6), (x + 1.6, 14.6, 13), smooth('copper', 0.52), key=f'end{i}')
        m.box('Rise', (x + 0.1, 13.1, 11.5), (x + 1.5, 21, 13.1), smooth('copper', 0.56), key=f'rise{i}')
        m.box('Lug', (x + 0.05, 20.6, 6.6), (x + 1.55, 21.8, 13), smooth('copper', 0.56), key=f'lug{i}')
        cylinder(m, f'Screw{i}', 'y', (x + 0.8, 0, 7.4), 1.8, 20.8, 23, paint=smooth(WIRE['L1' if i else 'N'], 0.5), cap=smooth(WIRE['L1' if i else 'N'], 0.55))
    item(COIL, 'Copper Coil', 'Copper wire on a spool. Part of motors, generators and transformers.', m, [(COPPER, 1), (SAP, 1)], out=2)


LETTERS = {'N': ('#...#', '##..#', '#.#.#', '#..##', '#...#', '#...#'), 'S': ('.####', '#....', '.###.', '....#', '....#', '####.')}     # the poles


def magnet():
    s = sheet('Magnet')
    m = Model('Magnet', s)
    red = smooth('valve', 0.46)
    for i, sx in enumerate((-1, 1)):
        x = -13 if i == 0 else 5
        m.box('Arm', (x, 8, -4), (x + 8, 20, 4), red, key=f'arm{i}')

        def tip(c, k='N' if i == 0 else 'S'):
            smooth('steel', 0.6)(c)
            if c.face in ('front', 'back'):
                x, y = c.w // 2 - 2, c.h // 2 - 3
                for j, row in enumerate(LETTERS[k]):
                    for i, on in enumerate(row):
                        if on == '#':
                            c.px(x + i, y + j, v=0.2, ramp='char')
        m.box('Tip', (x - 0.3, 19.5, -4.3), (x + 8.3, 27, 4.3), tip, key=f'tip{i}', dense=2)
        m.box('Bend', (sx * 6.67 - 5, 2.33, -3.9), (sx * 6.67 + 5, 10.33, 3.9), red, rot=('z', sx * 45), key=f'bend{i}', ao=False)
    m.box('Bow', (-6, 0, -4.1), (6, 8, 4.1), red)
    m.box('Plate', (-3.6, 2.6, -4.6), (3.6, 5.6, 4.6), smooth('brass', 0.5))
    item(MAGNET, 'Magnet', 'A strong horseshoe magnet. Part of motors, generators and relays.', Icon(m, -25, 20), [(IRON, 1), (CHARCOAL, 1)])


def solar_cell():
    s = sheet('Solar_Cell')
    m, h = carried('Solar_Cell', s, 9, 38)

    def cells(c):                                                   # four round-cornered wafers of a satellite, silver fingers and bars
        c.fill('ceramic', 0.62)
        n = c.w // 2
        for x, y in ((0, 0), (n, 0), (0, n), (n, n)):
            c.fill('cell', 0.36, (x + 1, y + 1, n - 2, n - 2))
            for i in range(4, n - 3, 4):
                c.add(0.08, (x + i, y + 1, 1, n - 2))
            c.fill('steel', 0.68, (x + 1, y + n // 2 - 1, n - 2, 2))
            for i in range(3):
                for j in range(3 - i):
                    for a, e in ((x + 1 + i, y + 1 + j), (x + n - 2 - i, y + 1 + j), (x + 1 + i, y + n - 2 - j), (x + n - 2 - i, y + n - 2 - j)):
                        c.px(a, e, v=0.62, ramp='ceramic')
        c.glaze(0.12).brush(0.04)
        c.worn = None
    m.box('Frame', (-13, 0, -13), (13, 3, 13), {'top': plate('steel', 0.5, False), 'bottom': plate('bakelite', 0.4), 'all': smooth('steel', 0.48)}, parent=h)
    m.box('Wafer', (-11, 2.6, -11), (11, 3.6, 11), {'all': smooth('cell', 0.4), 'top': cells, 'bottom': None}, parent=h, dense=2)
    for x in (-13.3, 10.3):
        for z in (-13.3, 10.3):
            m.box('Corner', (x, -0.3, z), (x + 3, 4, z + 3), over(smooth('char', 0.42), lambda c: c.fill('steel', 0.62, (1, 1, 1, 1)) if c.face == 'top' else None), parent=h, key='corner')
    for i, (x, k) in enumerate(((-6, 'plus'), (3, 'minus'))):
        m.box('Tab', (x, 0.6, 12.5), (x + 3, 2.4, 17), smooth(WIRE[k], 0.5), key=f'tab{i}', parent=h)
        m.box('Eyelet', (x + 0.8, 0.4, 14.4), (x + 2.2, 2.6, 15.8), smooth('brass', 0.56), key='eyelet', parent=h)
    item(CELL, 'Solar Cell', 'A thin blue plate that turns sunlight into power. Part of solar panels.', Icon(m, 148, 14), [(COPPER, 1), (CHARCOAL, 1), (ROCK, 2)], out=2)


def parts():
    s = sheet('Machine_Parts')
    m, h = carried('Machine_Parts', s, 6, 0)
    g = m.group('Bearing', (-1, 13, -4), ('x', -12), h)
    cylinder(m, 'Outer', 'z', (0, 0, 0), 13, -4, 4, paint=shell('steel', 0.48, vertical=True), cap=disc('steel', 0.54), n=12, parent=g)
    cylinder(m, 'Balls', 'z', (0, 0, 0), 9.8, -4.3, 4.3, paint=smooth('char', 0.2), cap=lambda c: c.fill('char', 0.16), n=12, parent=g)
    cylinder(m, 'Cage', 'z', (0, 0, 0), 8.6, -4.5, 4.5, paint=smooth('brass', 0.4), cap=lambda c: c.fill('brass', 0.42), n=12, parent=g)
    for i in range(8):
        a = math.pi * (i + 0.5) / 4
        x, y = 7.8 * math.cos(a), 7.8 * math.sin(a)
        m.box('Ball', (x - 1.5, y - 1.5, -5), (x + 1.5, y + 1.5, 5), smooth('steel', 0.72), g, rot=('z', 45 * i + 22.5), key='ball')
    cylinder(m, 'Inner', 'z', (0, 0, 0), 6, -5.2, 5.2, paint=shell('steel', 0.5, vertical=True), cap=disc('steel', 0.56), n=12, parent=g)
    cylinder(m, 'Hole', 'z', (0, 0, 0), 3.6, -5.4, 5.4, paint=smooth('char', 0.1), cap=lambda c: c.fill('char', 0.05), parent=g)
    b = m.group('Bolt', (-7, 4.4, 9), ('y', -24), h)
    tube(m, 'Thread', 'E', -2, 13, 2.6, skin('steel', 0.52, 'E', -2, 13, ribs=2), smooth('steel', 0.6), b, at=(0, 0, 0))
    hexagon(m, 'Head', 'x', (0, 0, 0), 4.4, -6, -2, smooth('steel', 0.46), smooth('steel', 0.54), b)
    n = m.group('Nut', (12, 2.2, 5), ('y', 15), h)
    hexagon(m, 'Nut', 'y', (0, 0, 0), 4.4, -2, 2, smooth('brass', 0.44), smooth('brass', 0.52), n)
    cylinder(m, 'NutHole', 'y', (0, 0, 0), 2.2, -2.4, 2.4, paint=smooth('char', 0.1), cap=lambda c: c.fill('char', 0.06), parent=n)
    item(PARTS, 'Machine Parts', 'A bearing and bolts for everything that turns.', m, [(IRON, 1), (COPPER, 1)], out=2)


def circuit():
    """A board of its time: brown laminate with tinned tracks, a radio valve, two transistors in cans, striped resistors, a relay."""
    s = sheet('Circuit')
    m, h = carried('Circuit', s, 9, 38)

    def traces(c):
        c.fill('leather', 0.36).glaze(0.05).edge(0.06, 0.06)
        c.worn = None

        def line(pts):
            for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
                n = max(abs(x1 - x0), abs(y1 - y0), 1)
                for i in range(n + 1):
                    for d in (0, 1):
                        c.px(round(x0 + (x1 - x0) * i / n) + d, round(y0 + (y1 - y0) * i / n), v=0.56, ramp='copper')
        for i in range(4):
            x = 8 + 9 * i
            line([(x + 4, 34), (x + 4, 27), (x + 1, 24), (x + 1, 14 + 2 * (i % 2)), (x + 6, 9), (x + 6, 4)])
            c.fill('steel', 0.62, (x, 23, 3, 3))
        line([(6, 20), (50, 20)])
        for x, y in ((3, 3), (c.w - 5, 3), (3, c.h - 5), (c.w - 5, c.h - 5)):
            c.fill('steel', 0.62, (x - 1, y - 1, 4, 4))
            c.fill('char', 0.2, (x, y, 2, 2))
    m.box('Board', (-14, 0, -10), (14, 2, 10), {'all': smooth('leather', 0.3), 'top': traces}, parent=h, dense=2)
    # the valve: socket, glass with the dark anode in it, a silvered top
    cylinder(m, 'ValveSocket', 'y', (-8, 0, -4), 3.8, 2, 4.2, paint=smooth('bakelite', 0.4), cap=smooth('bakelite', 0.44), parent=h)
    cylinder(m, 'Glass', 'y', (-8, 0, -4), 3, 4, 10.6, paint=over(smooth('glass', 0.42), lambda c: c.fill('char', 0.36, (0, 2, c.w, c.h - 3))), cap=smooth('glass', 0.6), parent=h)
    cylinder(m, 'Getter', 'y', (-8, 0, -4), 2.4, 10.4, 12.4, paint=smooth('steel', 0.62), cap=smooth('steel', 0.7), parent=h)
    for x in (0.4, 6):
        cylinder(m, 'Transistor', 'y', (x, 0, -6), 2.2, 2, 6.4, paint=smooth('steel', 0.52), cap=disc('steel', 0.62), parent=h)
        cylinder(m, 'Rim', 'y', (x, 0, -6), 2.7, 2.2, 3.2, paint=smooth('steel', 0.46), cap=smooth('steel', 0.5), parent=h)
    m.box('Relay', (9.2, 2, -8.4), (13, 7.4, -1), smooth('beige', 0.6), parent=h)
    for i, (x, z, bands) in enumerate(((-2.6, -1.6, ('valve', 'safety', 'green')), (-2.6, 1.6, ('blue', 'valve', 'safety')))):
        def stripes(c, bands=bands):
            smooth('ceramic', 0.56)(c)
            for j, k in enumerate(bands):
                c.fill(k, 0.5, (3 + 4 * j, 0, 2, c.h))
        m.box('Resistor', (x, 2.6, z), (x + 9, 4.6, z + 2), {'ends': smooth('ceramic', 0.5), 'all': stripes}, key=f'resistor{i}', parent=h, dense=2)
        m.box('Leg', (x - 1.6, 2, z + 0.6), (x + 10.6, 3.2, z + 1.4), smooth('steel', 0.62), key='leg', parent=h)
    m.box('Terminals', (-7, 2, 5), (12, 6, 9.4), smooth('bakelite', 0.42), parent=h)
    for i, k in enumerate(('L1', 'L2', 'L3', 'N')):
        m.box('Screw', (-5.6 + 4.4 * i, 5.6, 6), (-3.2 + 4.4 * i, 6.6, 8.4), smooth(WIRE[k], 0.55), key=f'screw{k}', parent=h)
    item(CIRCUIT, 'Circuit', 'A board with a valve, transistors and a relay. Part of everything that switches or measures.', Icon(m, 140, 14), [(COPPER, 1), (FIBRE, 1), (SAP, 1)], out=2)


def define():
    for f in (multimeter, wrench, cutters, analyzer, reel, gloves, coil, magnet, solar_cell, parts, circuit):
        f()
