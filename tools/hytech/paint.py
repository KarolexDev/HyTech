"""The painter: a Canvas is one face of a box. It holds a brightness value per pixel (0 dark .. 1 light) and
which colour ramp each pixel uses; the ramps carry the hue shift (cool, purplish shadows, warm highlights).
Ambient occlusion from the model's geometry lowers the values later, so shadows slide down the same ramps.
All coordinates are pixels, (0, 0) = top left as seen from outside. 32 pixels = 1 block."""
import math

import numpy as np

from .base import hexc

# dark .. light. Never pure black or white; shadows lean blue-purple, lights lean warm.
RAMPS = {
    # the friend's pipes, texel by texel: medians of his texture at eight brightnesses. A wall painted at 0.5 is as bright as his
    'iron':     ['#11181d', '#1b252b', '#222f36', '#2d3d45', '#43565e', '#5b6d75', '#71848c', '#92a5ac'],
    # enamel of electrical cabinets, control panels and generator housings: warm grey-yellow, a little aged
    'beige':    ['#2b2627', '#473f3b', '#6a5e51', '#8d7d67', '#ac9a7d', '#c5b393', '#dacaaa', '#ece1c6'],
    'bakelite': ['#0c0b0c', '#151313', '#1e1b1a', '#2a2523', '#3a3230', '#4f4541', '#6d605a', '#958880'],  # knobs, handles, plugs
    'char':     ['#151418', '#201f24', '#2b2a30', '#38363d', '#47454c', '#5a585f', '#737177', '#97959a'],  # charcoal housings
    'safety':   ['#4f2a12', '#85491a', '#b86d22', '#dc922c', '#f0b03a', '#f9c650', '#ffdc78', '#ffefb0'],  # safety yellow, the accent
    'valve':    ['#33131a', '#551e25', '#772b30', '#93383b', '#a94648', '#bd5f5e', '#d28380', '#e8b3ae'],  # valves and emergency parts
    'steel':    ['#2a2c37', '#3c404d', '#525764', '#6a707c', '#858c96', '#a2a9b0', '#c0c6ca', '#dee2e0'],
    'dark':     ['#121219', '#1b1b25', '#262733', '#333542', '#434654', '#565a69', '#6f7483', '#9095a1'],  # blackened iron
    'copper':   ['#3a1520', '#5a2222', '#7e3322', '#a34a27', '#c2652f', '#d98442', '#eda862', '#f9d192'],
    'brass':    ['#3b2418', '#5a3a1d', '#7d5524', '#a1752c', '#c1953a', '#d9b34f', '#edd077', '#fae9ab'],
    'gold':     ['#4a2a12', '#744413', '#a06516', '#c9891d', '#e6ab2d', '#f7c94c', '#fee27e', '#fff3bd'],
    'zinc':     ['#2b3238', '#3f494f', '#566267', '#6f7c80', '#8a9899', '#a6b3b1', '#c2ccc7', '#dfe5de'],
    'patina':   ['#16302f', '#1f4a45', '#2d665c', '#418373', '#5aa08a', '#79bba0', '#a0d3b8', '#c9e8d2'],  # green copper
    'rust':     ['#2c1318', '#47201b', '#66301f', '#874425', '#a45c30', '#bf7842', '#d6985d', '#e8bb86'],
    'wood':     ['#28151a', '#3e211d', '#573023', '#71422b', '#8b5735', '#a56f45', '#bf8b5c', '#d8ac7c'],
    'darkwood': ['#1c1016', '#2b181b', '#3c2320', '#4f3026', '#633f2f', '#79513b', '#90674c', '#aa8264'],
    'stone':    ['#23242e', '#34353f', '#474851', '#5b5c62', '#717173', '#898886', '#a3a19b', '#c0bdb3'],
    'slate':    ['#171b27', '#222838', '#2f374a', '#3e485d', '#505b70', '#667285', '#828d9b', '#a5aeb6'],
    'brick':    ['#31161c', '#4a2220', '#673126', '#83432e', '#9c573a', '#b36e4b', '#c98a65', '#dda987'],
    'clay':     ['#46251f', '#663a2a', '#875338', '#a56d49', '#be885d', '#d2a477', '#e3c097', '#f1dbbb'],
    'ceramic':  ['#5b4a4d', '#7d6a65', '#9d8b80', '#baa997', '#d0c1ac', '#e2d6c0', '#efe7d4', '#f9f4e6'],
    'leather':  ['#2a1518', '#43231d', '#5e3423', '#7a482c', '#945e38', '#ae7848', '#c6955f', '#dcb581'],
    'cloth':    ['#4e4038', '#6d5b4b', '#8c7860', '#a89376', '#c0ac8c', '#d4c3a3', '#e5d8bc', '#f2ead5'],
    'rubber':   ['#14131b', '#1d1c26', '#282731', '#34333e', '#42414c', '#52525d', '#676773', '#83838d'],
    'glass':    ['#2b4a5c', '#3b6478', '#508194', '#6b9fae', '#8abcc5', '#abd4d8', '#cde9e8', '#ecfaf5'],
    'cell':     ['#0d1230', '#131b45', '#1a285e', '#22387a', '#2c4c98', '#3b67b5', '#5a8bd0', '#91b9e8'],  # solar cells
    'water':    ['#12264a', '#183b69', '#20548a', '#2b70a8', '#3d8ec2', '#5cabd6', '#8bcbe6', '#c2e8f3'],
    'red':      ['#330d1b', '#521420', '#751d24', '#982a2a', '#b83d33', '#d05843', '#e47d5f', '#f3aa88'],
    'orange':   ['#43180f', '#6c2913', '#983f17', '#c1591c', '#dd7626', '#ef963b', '#f9b75f', '#ffd996'],
    'yellow':   ['#4a2c13', '#724a16', '#9c6d1b', '#c49223', '#dfb033', '#f0c94f', '#f9df7d', '#fef2b6'],
    'green':    ['#13281f', '#1c3f27', '#29592e', '#3a7537', '#529143', '#70ab56', '#97c475', '#c4dda1'],
    'cyan':     ['#0f2a33', '#15434d', '#1e606a', '#2b7f87', '#3f9ea2', '#60b9b8', '#8fd3cd', '#c3ebe2'],
    'blue':     ['#141a3e', '#1c285d', '#263b80', '#3351a2', '#476cbd', '#658bd1', '#8fafe2', '#c1d5f1'],
    'purple':   ['#231338', '#381f55', '#503074', '#6b4593', '#875eae', '#a47dc5', '#c2a2d9', '#dfcaec'],
    'white':    ['#4c4a5a', '#6d6b78', '#8d8b94', '#acaaae', '#c6c4c3', '#dbd9d4', '#ebe9e2', '#f7f5ee'],
    # light sources (use on faces of fullbright boxes)
    'fire':     ['#4a1410', '#8a2412', '#c83f14', '#ec6a1c', '#fb962f', '#ffbf4e', '#ffe083', '#fff6c9'],
    'glow':     ['#7a4a1c', '#a86c26', '#d29436', '#eebb52', '#fad777', '#ffe99f', '#fff4c5', '#fffbe6'],  # lamp light
    'spark':    ['#2a2a78', '#3f48a8', '#5a70d0', '#7d9cec', '#a4c4fa', '#c8e0ff', '#e3f2ff', '#f6fcff'],  # electric arc
    'lime':     ['#1c4a1c', '#2c7a22', '#46a82c', '#6ccd3c', '#97e358', '#bef381', '#dcfbb0', '#f3ffdc'],  # display, LED
    'alarm':    ['#4c0c16', '#86121b', '#c01d20', '#e83a2c', '#f9644a', '#ff9474', '#ffc3a8', '#ffe8dc'],
    'violet':   ['#4a1670', '#6f22a4', '#9636d2', '#b955ec', '#d17df8', '#e4a8fc', '#f2d0fe', '#fcf0ff'],
}
RAMP_RGB = {k: np.array([hexc(c) for c in v], float) for k, v in RAMPS.items()}
RAMP_IDS = {k: i for i, k in enumerate(RAMPS)}
RAMP_TABLE = np.stack([RAMP_RGB[k] for k in RAMPS])
# how much each coat is rubbed: where hands, boots and the weather wear it, a yellowish grey shines through (Canvas.rub)
RUBBED = {RAMP_IDS[k]: v for k, v in {'safety': 1.0, 'valve': 0.8, 'beige': 0.9, 'blue': 0.8, 'green': 0.8, 'yellow': 1.0, 'iron': 0.4, 'char': 0.5}.items()}
RUB_TONE = np.array((1.06, 1.0, 0.8))      # that grey at brightness 1
WORN = [RAMP_IDS[k] for k in ('iron', 'char', 'safety', 'valve', 'steel', 'beige')]  # painted or bare metal: these show wear

GLYPHS = {
    'plus': ['..#..', '..#..', '#####', '..#..', '..#..'],
    'minus': ['.....', '.....', '#####', '.....', '.....'],
    'bolt': ['...##', '..##.', '.####', '..##.', '.##..', '.#...'],
    'drop': ['..#..', '.###.', '#####', '#####', '.###.'],
    'wave': ['.##....', '#..#..#', '....##.'],
    'dc': ['#######', '.......', '#.#.#.#'],
    'sun': ['#..#..#', '.#...#.', '..###..', '#.###.#', '..###..', '.#...#.', '#..#..#'],
    'flame': ['..#..', '.##..', '.###.', '#####', '##.##', '.###.'],
    'gear': ['.#.#.', '#####', '.#.#.', '#####', '.#.#.'],
    'arrow_r': ['..#..', '...#.', '#####', '...#.', '..#..'],
    'arrow_u': ['..#..', '.###.', '#.#.#', '..#..', '..#..'],
    'skull': ['.###.', '#####', '#.#.#', '.###.', '.#.#.'],
    'note': ['..##', '..#.', '..#.', '###.', '##..'],
}


def _soft(rng, h, w, cx, cy):
    """Smooth noise in -1..1 with patches about cx by cy pixels: no visible grid, no single pixels."""
    gh, gw = int(math.ceil(h / cy)) + 3, int(math.ceil(w / cx)) + 3
    g = rng.random((gh, gw)) * 2 - 1
    y, x = np.arange(h) / cy + rng.random(), np.arange(w) / cx + rng.random()
    y0, x0 = y.astype(int), x.astype(int)
    fy, fx = (y - y0)[:, None], (x - x0)[None, :]
    fy, fx = fy * fy * (3 - 2 * fy), fx * fx * (3 - 2 * fx)
    a = g[y0][:, x0] * (1 - fx) + g[y0][:, x0 + 1] * fx
    b = g[y0 + 1][:, x0] * (1 - fx) + g[y0 + 1][:, x0 + 1] * fx
    return a * (1 - fy) + b * fy


def _smooth_noise(rng, h, w, cell):
    gh, gw = max(2, int(math.ceil(h / cell)) + 2), max(2, int(math.ceil(w / cell)) + 2)
    g = rng.random((gh, gw))
    y, x = np.arange(h) / cell, np.arange(w) / cell
    y0, x0 = y.astype(int), x.astype(int)
    fy, fx = (y - y0)[:, None], (x - x0)[None, :]
    a = g[y0][:, x0] * (1 - fx) + g[y0][:, x0 + 1] * fx
    b = g[y0 + 1][:, x0] * (1 - fx) + g[y0 + 1][:, x0 + 1] * fx
    return (a * (1 - fy) + b * fy) * 2 - 1


class Canvas:
    """One face. `face` is front/back/right/left/top/bottom. Every method returns the canvas."""

    def __init__(self, w, h, face, seed, ramp='iron'):
        self.w, self.h, self.face = w, h, face
        self.rng = np.random.default_rng(seed)
        self.v = np.full((h, w), 0.5)
        self.r = np.full((h, w), RAMP_IDS[ramp])
        self.a = np.ones((h, w))       # 0 = hole (fully transparent)
        self.lit = np.zeros((h, w))    # 1 = ignores occlusion (light sources, glints)
        self.worn = None               # which borders show wear: 'x' (left and right), 'y', 'xy'; None: a clean face
        self.low = None                # a wall's lower edge above the floor in units (kit sets it); None: no wall
        self.weeps = []                # (x, y) below which rust water has run: bolts, vents, rims
        self.hot = []                  # (x, y, r): what hands and tools touch often
        self.sky = None                # how much the face looks up (1: a top, 0: a wall, -1: an underside); kit sets it
        self.bare = np.zeros((h, w))   # 0..1: how far the coat is rubbed down, see rub()
        self.signs = []                # (how opaque each texel is, colour): signs painted over everything, with soft edges
        self.raw = None                # colours that are drawn as they are, without ramps and shadows (the friend's texels)

    # ------------------------------------------------------------ basics
    def _box(self, box):
        if box is None:
            return slice(0, self.h), slice(0, self.w)
        x, y, w, h = box
        x0, y0 = max(0, int(x)), max(0, int(y))
        return slice(y0, max(y0, min(self.h, int(y + h)))), slice(x0, max(x0, min(self.w, int(x + w))))

    def fill(self, ramp, v=0.5, box=None):
        """Flat material: ramp name and brightness."""
        s = self._box(box)
        self.r[s] = RAMP_IDS[ramp]
        self.v[s] = v
        self.lit[s] = 0
        self.a[s] = 1
        return self

    def add(self, dv, box=None):
        self.v[self._box(box)] += dv
        return self

    def px(self, x, y, v=None, ramp=None, dv=0):
        x, y = int(x), int(y)
        if 0 <= x < self.w and 0 <= y < self.h:
            if ramp:
                self.r[y, x] = RAMP_IDS[ramp]
            self.v[y, x] = (self.v[y, x] if v is None else v) + dv
        return self

    def light(self, box=None):
        """Mark as light source: no occlusion (put it on a box with shade='fullbright')."""
        self.lit[self._box(box)] = 1
        return self

    def hole(self, box=None):
        """Cut a see-through hole."""
        self.a[self._box(box)] = 0
        return self

    # ------------------------------------------------------------ surface
    def brush(self, amp=0.05, size=9, slant=0.8, box=None):
        """Broad diagonal brush strokes, soft at the edges. slant: 0 = level, 1 = 45 degrees."""
        s = self._box(box)
        n = max(self.h, self.w) * 2 + 8
        big = _soft(self.rng, n, n, size * 1.9, size * 0.55)
        yy, xx = np.mgrid[0:self.h, 0:self.w]
        t = (yy + slant * xx)
        y0 = np.clip(t.astype(int), 0, n - 2)
        f = t - y0
        st = big[y0, xx] * (1 - f) + big[y0 + 1, xx] * f
        self.v[s] += (amp * (0.7 * st + 0.5 * _soft(self.rng, self.h, self.w, size * 1.4, size * 1.4)))[s]
        return self

    def glaze(self, amp=0.05, cx=0.42, cy=0.34, box=None):
        """A soft bright area towards the upper left, darker to the edges."""
        ys, xs = self._box(box)
        h, w = ys.stop - ys.start, xs.stop - xs.start
        if h > 0 and w > 0:
            y, x = (np.arange(h) + 0.5) / h - cy, (np.arange(w) + 0.5) / w - cx
            self.v[ys, xs] += amp * (1 - 2.6 * (x[None, :] ** 2 + y[:, None] ** 2))
        return self

    def edge(self, light=0.09, dark=0.07, box=None):
        """A thin soft edge: lit on top, a little on the left, darker below. The only outline a part needs."""
        ys, xs = self._box(box)
        if ys.stop - ys.start < 3 or xs.stop - xs.start < 3:
            return self
        self.v[ys.start, xs] += light
        self.v[ys.start + 1:ys.stop - 1, xs.start] += light * 0.45
        self.v[ys.start + 1:ys.stop - 1, xs.stop - 1] -= dark * 0.35
        self.v[ys.stop - 1, xs] -= dark
        return self

    def inset(self, margin=2, dark=0.12, light=0.06, box=None):
        """One thin line around a panel, `margin` pixels inside, with a faint lit lip below it."""
        ys, xs = self._box(box)
        x0, x1, y0, y1 = xs.start + margin, xs.stop - 1 - margin, ys.start + margin, ys.stop - 1 - margin
        if x1 - x0 < 4 or y1 - y0 < 4:
            return self
        self.v[y0, x0:x1 + 1] -= dark
        self.v[y1, x0:x1 + 1] -= dark * 0.75
        self.v[y0 + 1:y1, x0] -= dark * 0.9
        self.v[y0 + 1:y1, x1] -= dark * 0.75
        self.v[y0 + 1, x0 + 1:x1] += light
        self.v[y1 + 1 if y1 + 1 < self.h else y1, x0:x1 + 1] += light * 0.5
        return self

    def bolts(self, margin=3, dv=0.12, only=None):
        """One quiet pixel per corner, with its shadow. only: a list of (x, y) instead."""
        a, b = self.w - 1 - margin, self.h - 1 - margin
        if only is None and (a - margin < 4 or b - margin < 4):
            return self
        for x, y in only or ((margin, margin), (a, margin), (margin, b), (a, b)):
            self.px(x, y, dv=dv).px(x, y + 1, dv=-dv * 0.7)
            self.weeps.append((x, y + 2))
        return self

    def touched(self, x, y, r=5):
        """Hands or tools work here: more scratches."""
        self.hot.append((x, y, r))
        return self

    def picture(self, rgb):
        """Texels as they are, w x h."""
        self.raw = np.asarray(rgb, float)
        assert self.raw.shape[:2] == (self.h, self.w), (self.raw.shape, self.w, self.h)
        return self

    def slots(self, box, n=3, vertical=False, depth=0.05):
        """Cooling slots: dark, soft, one lit lip."""
        x, y, w, h = box
        for i in range(n):
            b = (round(x + (i + 0.25) * w / n), y, max(1, round(w / n * 0.45)), h) if vertical else \
                (x, round(y + (i + 0.25) * h / n), w, max(1, round(h / n * 0.45)))
            self.fill('char', depth, b)
            self.add(0.07, (b[0] + b[2], b[1], 1, b[3]) if vertical else (b[0], b[1] + b[3], b[2], 1))
        return self

    def blotch(self, amp=0.07, cell=5, box=None):
        """Soft hand-painted patches."""
        s = self._box(box)
        n = _smooth_noise(self.rng, self.h, self.w, cell) + 0.5 * _smooth_noise(self.rng, self.h, self.w, max(1.6, cell / 2.4))
        self.v[s] += (amp * n)[s]
        return self

    def streaks(self, amp=0.05, vertical=True, length=9, box=None):
        """Brushed or run-down streaks."""
        s = self._box(box)
        big = _smooth_noise(self.rng, max(self.h, self.w) * 8, max(self.h, self.w) * 8, 1)
        h, w = self.h, self.w
        n = np.zeros((h, w))
        for i in range(w if vertical else h):
            line = np.interp(np.arange(h if vertical else w) / length, np.arange(60), self.rng.random(60) * 2 - 1)
            if vertical:
                n[:, i] = line
            else:
                n[i, :] = line
        self.v[s] += (amp * n)[s]
        return self

    def gradient(self, top=0.07, bottom=-0.09, box=None):
        """Light from above, painted in."""
        s = self._box(box)
        n = s[0].stop - s[0].start
        if n > 0:
            self.v[s] += np.linspace(top, bottom, n)[:, None]
        return self

    def round_(self, amp=0.16, vertical=True, centre=0.36, box=None):
        """Makes a flat face read as a cylinder (vertical: the axis runs up-down)."""
        s = self._box(box)
        n = (s[1].stop - s[1].start) if vertical else (s[0].stop - s[0].start)
        t = (np.arange(n) + 0.5) / max(n, 1)
        g = amp * (1 - ((t - centre) / max(centre, 1 - centre)) ** 2 * 2.1)
        self.v[s] += g[None, :] if vertical else g[:, None]
        return self

    def bevel(self, light=0.17, dark=0.16, width=1, box=None):
        """Raised edge: light on the top and left, dark at the bottom and right. Negative values: sunken."""
        ys, xs = self._box(box)
        for i in range(width):
            k = 1 - i / (width + 0.5)
            y0, y1, x0, x1 = ys.start + i, ys.stop - 1 - i, xs.start + i, xs.stop - 1 - i
            if y1 <= y0 or x1 <= x0:
                break
            self.v[y0, x0:x1 + 1] += light * k
            self.v[y0 + 1:y1, x0] += light * 0.55 * k
            self.v[y1, x0:x1 + 1] -= dark * k
            self.v[y0 + 1:y1, x1] -= dark * 0.55 * k
        return self

    def wear(self, amount=0.35, amp=0.16):
        """Chipped light pixels along the edges."""
        h, w = self.h, self.w
        for x in range(w):
            for y in ((0, h - 1) if h > 3 else (0,)):
                if self.rng.random() < amount * (1 if y == 0 else 0.4):
                    self.v[y, x] += amp * (0.5 + self.rng.random() * 0.7)
        for y in range(h):
            for x in ((0, w - 1) if w > 3 else ()):
                if self.rng.random() < amount * 0.5:
                    self.v[y, x] += amp * (0.4 + self.rng.random() * 0.6)
        return self

    def scratches(self, n=3, amp=0.12):
        for _ in range(n):
            x, y = self.rng.integers(0, max(1, self.w - 2)), self.rng.integers(0, max(1, self.h - 1))
            ln, dy = int(self.rng.integers(2, 6)), int(self.rng.integers(-1, 2))
            for i in range(ln):
                self.px(x + i, y + (i * dy) // 2, dv=amp)
        return self

    def stain(self, ramp='rust', amount=0.4, cell=4, box=None, v=None):
        """Patches of another ramp (rust, patina, soot); amount 0..1 = how much is covered."""
        s = self._box(box)
        n = _smooth_noise(self.rng, self.h, self.w, cell) + 0.35 * (self.rng.random((self.h, self.w)) * 2 - 1)
        m = np.zeros((self.h, self.w), bool)
        m[s] = (n > 1 - 1.75 * amount)[s]
        self.r[m] = RAMP_IDS[ramp]
        if v is not None:
            self.v[m] = v + (n[m] - 0.5) * 0.12
        return self

    def drips(self, ramp='rust', n=3, length=7, top=0, dv=-0.05):
        for _ in range(n):
            x = int(self.rng.integers(1, max(2, self.w - 1)))
            for y in range(top, min(self.h, top + int(self.rng.integers(2, length + 1)))):
                self.px(x, y, ramp=ramp, dv=dv)
        return self

    # ------------------------------------------------------------ parts painted on
    def panel(self, box, ramp=None, v=None, raised=False, depth=0.16):
        """A sunken (or raised) panel with its own edge."""
        s = self._box(box)
        if ramp:
            self.r[s] = RAMP_IDS[ramp]
        if v is not None:
            self.v[s] = v
        if raised:
            self.bevel(depth, depth, box=box)
            x, y, w, h = box
            self.add(-depth * 0.7, (x, y + h, w, 1))
        else:
            self.bevel(-depth * 1.25, -depth * 0.75, box=box)
        return self

    def seam(self, x=None, y=None, box=None, amp=0.2):
        """A groove between two plates, with a lit lip."""
        ys, xs = self._box(box)
        if x is not None and 0 <= x < self.w:
            self.v[ys, x] -= amp
            if x + 1 < self.w:
                self.v[ys, x + 1] += amp * 0.45
        if y is not None and 0 <= y < self.h:
            self.v[y, xs] -= amp
            if y + 1 < self.h:
                self.v[y + 1, xs] += amp * 0.45
        return self

    def rivet(self, x, y, ramp=None, size=2, v=0.66):
        x, y = int(x), int(y)
        for j in range(size):
            for i in range(size):
                self.px(x + i, y + j, v=v - 0.13 * (i + j) / max(1, size - 1) if size > 1 else v, ramp=ramp)
        self.px(x, y, v=v + 0.18)
        for i in range(size):
            self.px(x + i, y + size, dv=-0.17)
        self.px(x + size, y + size - 1, dv=-0.1)
        return self

    def rivets(self, margin=2, ramp=None, size=2, every=None, v=0.66):
        """Rivets in the corners, or along all edges every `every` pixels."""
        xs, ys = [margin, self.w - margin - size], [margin, self.h - margin - size]
        pts = {(x, y) for x in xs for y in ys}
        if every:
            nx, ny = max(1, round((xs[1] - xs[0]) / every)), max(1, round((ys[1] - ys[0]) / every))
            pts |= {(round(xs[0] + (xs[1] - xs[0]) * i / nx), y) for i in range(nx + 1) for y in ys}
            pts |= {(x, round(ys[0] + (ys[1] - ys[0]) * i / ny)) for i in range(ny + 1) for x in xs}
        for x, y in sorted(pts):
            self.rivet(x, y, ramp, size, v)
        return self

    def disc(self, cx, cy, rad, ramp=None, v=None, rim=0.0):
        """Filled circle; rim > 0: lit upper left edge, dark lower right edge."""
        yy, xx = np.mgrid[0:self.h, 0:self.w]
        d = np.hypot(xx + 0.5 - cx, yy + 0.5 - cy)
        m = d <= rad
        if ramp:
            self.r[m] = RAMP_IDS[ramp]
        if v is not None:
            self.v[m] = v
        if rim:
            e = m & (d > rad - 1.15)
            ang = (-(xx + 0.5 - cx) * 0.6 - (yy + 0.5 - cy)) / max(rad, 1)
            self.v[e] += (rim * ang)[e]
        return self

    def opening(self, cx=None, cy=None, rad=6, square=True):
        """A dark opening into the inside (pipe mouth), softened towards its edge."""
        cx = self.w / 2 if cx is None else cx
        cy = self.h / 2 if cy is None else cy
        yy, xx = np.mgrid[0:self.h, 0:self.w]
        dx, dy = np.abs(xx + 0.5 - cx), np.abs(yy + 0.5 - cy)
        d = np.maximum(np.maximum(dx, dy), (dx + dy) * 0.72) if square else np.hypot(dx, dy)
        m = d <= rad
        self.r[m] = RAMP_IDS['dark']
        self.v[m] = 0.02 + 0.26 * np.clip((d[m] - rad * 0.45) / (rad * 0.55), 0, 1) ** 1.6
        up = m & (yy < cy) & (d > rad - 1.2)
        self.v[up] -= 0.1
        ring = (d > rad) & (d <= rad + 1)
        self.v[ring] += np.where(yy[ring] > cy, 0.13, -0.1)
        return self

    def dial(self, cx, cy, rad, needle=None, ticks=7, face='ceramic', rim='brass', zone=None):
        """A gauge face. needle: angle in degrees, 0 = up, clockwise (None: no needle). zone: ramp of the end sector."""
        self.disc(cx, cy, rad, rim, 0.55, rim=0.3)
        self.disc(cx, cy, rad - 1.2, face, 0.72)
        yy, xx = np.mgrid[0:self.h, 0:self.w]
        d = np.hypot(xx + 0.5 - cx, yy + 0.5 - cy)
        top = (d <= rad - 1.2) & (yy + 0.5 < cy - rad * 0.45)
        self.v[top] -= 0.09  # shadow of the rim
        for i in range(ticks):
            a = math.radians(-120 + 240 * i / (ticks - 1))
            r = rad - 2.3
            x, y = cx + math.sin(a) * r, cy - math.cos(a) * r
            self.px(x, y, v=0.3, ramp='red' if zone and i >= ticks - 2 else 'dark')
        if needle is not None:
            a = math.radians(needle)
            for i in np.arange(0, rad - 2, 0.5):
                self.px(cx + math.sin(a) * i, cy - math.cos(a) * i, v=0.4, ramp='red')
        self.px(cx, cy, v=0.4, ramp='brass')
        return self

    def vents(self, box, n=3, vertical=False):
        """Cooling slots."""
        x, y, w, h = box
        for i in range(n):
            if vertical:
                b = (round(x + i * w / n), y, max(1, round(w / n / 2)), h)
            else:
                b = (x, round(y + i * h / n), w, max(1, round(h / n / 2)))
            s = self._box(b)
            self.r[s] = RAMP_IDS['dark']
            self.v[s] = 0.08
            self.add(0.16, (b[0], b[1] + b[3], b[2], 1) if not vertical else (b[0] + b[2], b[1], 1, b[3]))
        return self

    def hazard(self, box, a='yellow', b='dark', width=3):
        """Diagonal warning stripes."""
        ys, xs = self._box(box)
        yy, xx = np.mgrid[ys, xs]
        m = ((xx + yy) // width) % 2 == 0
        self.r[ys, xs] = np.where(m, RAMP_IDS[a], RAMP_IDS[b])
        self.v[ys, xs] = np.where(m, 0.6, 0.3)
        return self

    def glyph(self, name, x, y, ramp='dark', v=0.25, scale=1):
        for j, row in enumerate(GLYPHS[name]):
            for i, c in enumerate(row):
                if c == '#':
                    for sy in range(scale):
                        for sx in range(scale):
                            self.px(x + i * scale + sx, y + j * scale + sy, v=v, ramp=ramp)
        return self

    def windings(self, vertical_axis=False, ramp='copper', pitch=2, v=0.52, box=None):
        """Wire wound around the box: bands across its axis."""
        ys, xs = self._box(box)
        self.r[ys, xs] = RAMP_IDS[ramp]
        n = (ys.stop - ys.start) if vertical_axis else (xs.stop - xs.start)
        band = np.array([v + (0.13 if i % pitch == 0 else -0.17 if i % pitch == pitch - 1 else 0) for i in range(n)])
        self.v[ys, xs] = band[:, None] if vertical_axis else band[None, :]
        return self

    def glint(self, box=None, amp=0.22, slant=1):
        """Diagonal reflection on glass."""
        ys, xs = self._box(box)
        yy, xx = np.mgrid[0:ys.stop - ys.start, 0:xs.stop - xs.start]
        n = max(yy.shape) if yy.size else 1
        k = (xx + slant * yy)
        m = ((k >= n * 0.35) & (k < n * 0.35 + 2)) | ((k >= n * 0.35 + 4) & (k < n * 0.35 + 5))
        self.v[ys, xs] += amp * m
        return self

    def glow(self, cx, cy, rad, ramp, v=0.95, falloff=0.55):
        """Painted light pool: bright centre, darker rings."""
        yy, xx = np.mgrid[0:self.h, 0:self.w]
        d = np.hypot(xx + 0.5 - cx, yy + 0.5 - cy) / rad
        m = d <= 1
        self.r[m] = RAMP_IDS[ramp]
        self.v[m] = v - falloff * d[m]
        self.lit[m] = 1
        return self

    # ------------------------------------------------------------ wear
    def scuff(self):
        """The last coat, wear with a reason. Scratches: few on calm areas, most near the floor (boots, trolleys), along edges and
        around what hands touch (`touched`). Dents: as large as the sheet allows, broad and shallow on large ones, none on small ones.
        Below bolts water has run down; the foot of a wall is dusty. Only on faces painted with plate, smooth, shell or enamel, and
        only on metal: no lights, dials, labels, glass or insulators."""
        if self.worn is None or min(self.w, self.h) < 8 or self.raw is not None:
            return self
        rng, (h, w) = np.random.default_rng(self.rng.integers(1 << 32)), self.v.shape
        yy, xx = np.mgrid[0:h, 0:w] + 0.5
        d, small = np.zeros((h, w)), min(w, h)
        wall = self.low is not None
        up = (h - yy) + self.low if wall else np.full((h, w), 40.0)          # units above the floor
        side = np.minimum(np.minimum(xx, w - xx) if 'x' in self.worn else 99, np.minimum(yy, h - yy) if 'y' in self.worn else 99)
        risk = 0.28 + 1.5 * np.exp(-up / 7) + 0.75 * np.exp(-side / 2.5)
        if self.face == 'bottom':
            risk *= 0.2
        for x, y, r in self.hot:
            risk += 2.2 * np.exp(-((xx - x) ** 2 + (yy - y) ** 2) / (2 * r * r))
        flat = np.cumsum(risk.ravel())
        metal = (self.r == RAMP_IDS['iron']).mean() > 0.5                    # paint shows less of it: fewer, broader, fainter
        rare, wide, strong = (620, 1.45, 1.0) if metal else (1500, 2.6, 0.5)
        for _ in range(rng.poisson(min(flat[-1] / rare, 26))):               # a cluster of two or three nearly parallel strokes
            k = int(np.searchsorted(flat, rng.uniform(0, flat[-1])))
            x, y = k % w + 0.5, k // w + 0.5
            a = math.radians(rng.choice([-1, 1]) * rng.uniform(4, 26 if up[int(y), int(x)] < 14 else 50))
            for _ in range(rng.integers(2, 4)):
                x0, y0, t, n = x + rng.normal(0, 3), y + rng.normal(0, 2), a + rng.normal(0, 0.25), rng.uniform(3, min(14, 4 + small / 3))
                u, q = (xx - x0) * math.cos(t) + (yy - y0) * math.sin(t), (yy - y0) * math.cos(t) - (xx - x0) * math.sin(t)
                d += strong * rng.uniform(0.05, 0.11) * np.clip(1 - np.abs(q) / wide, 0, 1) * np.clip((n / 2 + 0.5 - np.abs(u)) / 1.5, 0, 1)
        if small >= 12:                                                      # dents: a shallow bowl, its upper side in shadow
            big = np.clip((small - 14) / 18, 0, 1)                           # on a large sheet a few, up to a third of it wide
            for _ in range(min(4, rng.poisson(0.45 + w * h / (small * small) * 0.4))):
                rx, ry = small * rng.uniform(0.1, 0.15 + 0.07 * big), small * rng.uniform(0.08, 0.12 + 0.05 * big)
                x, y = rng.uniform(rx, w - rx), rng.uniform(ry, h - ry)
                if wall and rng.random() < 0.6:                              # most stand where something can hit
                    y = max(y, rng.uniform(ry, h - ry))
                t = rng.uniform(-0.5, 0.5)
                p, q = ((xx - x) * math.cos(t) + (yy - y) * math.sin(t)) / rx, ((yy - y) * math.cos(t) - (xx - x) * math.sin(t)) / ry
                g = np.exp(-(p * p + q * q) ** 1.3 * 0.9)                    # a flat ground with a clear rim
                d += 0.17 * (0.75 * q + 0.25 * p) * g - 0.02 * g
        for x, y in self.weeps:                                              # runs below bolts
            if wall and rng.random() < 0.55:
                n = rng.uniform(4, 5 + h * 0.3)
                d -= 0.055 * np.clip(1.3 - np.abs(xx - x - 0.5), 0, 1) * np.clip((n - (yy - y)) / n, 0, 1) * (yy > y)
        if wall:
            d += (-0.055 * np.exp(-up / 3.5) + 0.02 * np.exp(-np.maximum(up - 4, 0) / 5)) * (h > 10)
        rim = np.zeros((h, w))
        for across, n, dist, along in (('y', w, (yy, h - yy), xx), ('x', h, (xx, w - xx), yy)):
            for edge in dist if across in self.worn else ():                 # rubbed edges
                for _ in range(rng.poisson(n / 26)):
                    c, k = rng.uniform(0, n), rng.uniform(2, 5)
                    rim = np.maximum(rim, (0.085 if metal else 0.035) * np.clip(1.6 - edge, 0, 1) * np.clip((k - np.abs(along - c)) / 2, 0, 1))
        self.v += (d + rim) * (np.isin(self.r, WORN) & (self.lit == 0) & (self.v > 0.24))
        return self

    def rub(self):
        """Worn paint without a hard pixel: along the edges, at the foot of a wall and where hands work the coat is thin and a
        yellowish grey shines through, in soft spots; large sheets also have a few wide faded patches. Same faces as scuff()."""
        if self.worn is None or self.raw is not None or min(self.w, self.h) < 3:
            return self
        rng, (h, w) = np.random.default_rng(self.rng.integers(1 << 32)), self.v.shape
        coat = np.zeros((h, w))
        for k, much in RUBBED.items():
            coat[self.r == k] = much
        coat[(self.lit > 0) | (self.v < 0.2) | (self.a == 0)] = 0
        if not coat.any():
            return self
        small = min(w, h)
        yy, xx = np.mgrid[0:h, 0:w] + 0.5
        side = np.minimum(np.minimum(xx, w - xx) if 'x' in self.worn else 99, np.minimum(yy, h - yy) if 'y' in self.worn else 99)
        up = (h - yy) + self.low if self.low is not None else np.full((h, w), 40.0)
        calm = np.clip((_soft(rng, h, w, 9, 9) + 0.25) / 0.9, 0, 1)                  # not every edge, and none evenly
        reach = 1.0 + min(small, 48) / 48
        g = 0.72 * calm * np.exp(-((side - 0.5) / reach) ** 2) + 0.26 * calm * np.exp(-up / 5)
        for x, y, r in self.hot:
            g = np.maximum(g, 0.3 * np.exp(-((xx - x) ** 2 + (yy - y) ** 2) / (2 * r * r)))
        if small >= 12:                                                              # faded patches: wide and irregular
            for _ in range(min(5, rng.poisson(0.35 if small < 34 else w * h / 1500))):
                r = rng.uniform(2.2, 3.2) if small < 34 else rng.uniform(3, 0.13 * small)
                x, y, k = rng.uniform(0, w), h * (1 - rng.random() ** 1.4), rng.uniform(1, 2.2)
                q = np.hypot((xx - x) / (r * k), (yy - y) / r) + 0.45 * _soft(rng, h, w, r * 1.2, r * 1.2)
                g = np.maximum(g, rng.uniform(0.22, 0.4) * np.clip(1.5 - q, 0, 1))
        if self.face == 'bottom':
            g = g * 0.3
        self.bare = np.clip(g, 0, 0.72) * coat
        return self

    def sign(self, inside, colour):
        """Paints a shape over everything: inside(x, y) says for points from -1 to 1 (y up) of the largest square in the middle
        whether they belong to it. 6 x 6 samples per texel give it smooth edges."""
        n, r = 6, min(self.w, self.h) / 2
        yy, xx = (np.mgrid[0:self.h * n, 0:self.w * n] + 0.5) / n
        m = inside((xx - self.w / 2) / r, (self.h / 2 - yy) / r)
        self.signs.append((m.reshape(self.h, n, self.w, n).mean((1, 3)), colour))
        return self

    # ------------------------------------------------------------ output
    def rgba(self, ao):
        if self.raw is not None:
            return np.concatenate([self.raw, np.where(self.a > 0, 255, 0)[..., None]], 2)
        lit = np.maximum(self.lit, 0)
        v = np.clip(self.v, 0.0, 1.0)
        k = ao * (1 - lit) + lit
        v = np.clip(v * (0.52 + 0.48 * k), 0, 1)
        t = v * (RAMP_TABLE.shape[1] - 1)
        i = np.minimum(t.astype(int), RAMP_TABLE.shape[1] - 2)
        f = (t - i)[..., None]
        rgb = RAMP_TABLE[self.r, i] * (1 - f) + RAMP_TABLE[self.r, i + 1] * f
        blue = self.r == RAMP_IDS['iron']
        if blue.sum() > 6:                                                   # the pipes' steel: the friend's own texels, as bright as painted here
            from .pipes import steel
            rgb = np.where(blue[..., None], steel(self, rgb), rgb)
        if self.bare.any():                                                  # little brighter than the coat, much greyer
            tone = (rgb @ (0.3, 0.59, 0.11) * 1.1 + 16)[..., None] * RUB_TONE
            rgb = rgb + self.bare[..., None] * (np.minimum(tone, 214) - rgb)
        for m, colour in self.signs:
            m = m[..., None]
            rgb = rgb * (1 - m) + m * np.array(colour, float) * (0.8 + 0.2 * k[..., None])
        return np.concatenate([rgb, np.where(self.a > 0, 255, 0)[..., None]], 2)


# ==================================================================== materials
# A material is a function(canvas) painting the whole face. Use them as they are, or call one inside your own
# painter and add details on top.
def metal(ramp='iron', v=0.5, edge=0.17, grime=0.05, worn=0.3, vertical=True):
    def f(c):
        c.fill(ramp, v).blotch(0.06 + grime, 5).streaks(0.035, vertical).gradient(0.06, -0.08)
        if min(c.w, c.h) >= 3:
            c.bevel(edge, edge * 0.95).wear(worn)
    return f


def rusty(ramp='iron', v=0.48, amount=0.25):
    m = metal(ramp, v)

    def f(c):
        m(c)
        c.stain('rust', amount)
    return f


def rod(ramp='iron', v=0.48, vertical=True, amp=0.2):
    """A round bar or pipe seen from the side; vertical: its axis runs up-down on this face."""
    def f(c):
        c.fill(ramp, v).blotch(0.05, 4).round_(amp, vertical).streaks(0.03, vertical)
    return f


def wood(ramp='wood', v=0.5, vertical=False, plank=8):
    """Planks; vertical: they run up-down."""
    def f(c):
        c.fill(ramp, v).blotch(0.05, 6).streaks(0.11, vertical, 12).streaks(0.05, vertical, 4)
        n = c.w if vertical else c.h
        k = max(1, round(n / plank))
        for i in range(k):
            a, b = round(i * n / k), round((i + 1) * n / k)
            box = (a, 0, b - a, c.h) if vertical else (0, a, c.w, b - a)
            c.add(c.rng.uniform(-0.06, 0.06), box)
            if b - a >= 3:
                c.bevel(0.12, 0.16, box=box)
        for _ in range(max(1, c.w * c.h // 260)):  # knots
            x, y = c.rng.integers(1, max(2, c.w - 2)), c.rng.integers(1, max(2, c.h - 2))
            c.px(x, y, dv=-0.2).px(x + (0 if vertical else 1), y + (1 if vertical else 0), dv=-0.12)
        c.gradient(0.04, -0.06)
    return f


def log_end(ramp='wood', bark='darkwood'):
    """Sawn end of a beam, with rings."""
    def f(c):
        c.fill(ramp, 0.62).blotch(0.05, 3)
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        d = np.maximum(np.abs(xx + 0.5 - c.w / 2), np.abs(yy + 0.5 - c.h / 2))
        c.v += np.where(d.astype(int) % 2 == 0, 0.05, -0.07)
        if min(c.w, c.h) >= 5:
            e = (xx == 0) | (yy == 0) | (xx == c.w - 1) | (yy == c.h - 1)
            c.r[e] = RAMP_IDS[bark]
            c.v[e] = 0.45
    return f


def stone(ramp='stone', v=0.48):
    def f(c):
        c.fill(ramp, v).blotch(0.13, 5).blotch(0.05, 2).gradient(0.06, -0.08).bevel(0.15, 0.16).wear(0.4, 0.1)
        for _ in range(max(1, c.w * c.h // 200)):  # cracks
            x, y = c.rng.integers(0, c.w), c.rng.integers(0, c.h)
            for _ in range(int(c.rng.integers(2, 6))):
                c.px(x, y, dv=-0.16).px(x, y + 1, dv=0.05)
                x, y = x + c.rng.integers(-1, 2), y + c.rng.integers(0, 2)
    return f


def masonry(ramp='stone', v=0.5, bw=10, bh=6, mortar=0.2):
    """Cut stones or bricks in running bond."""
    def f(c):
        c.fill(ramp, v)
        for j, y in enumerate(range(0, c.h, bh)):
            for x in range(-(bw // 2) * (j % 2), c.w, bw):
                b = (x, y, bw - 1, bh - 1)
                c.add(c.rng.uniform(-0.09, 0.09), (max(x, 0), y, bw - 1 + min(x, 0), bh - 1))
                c.bevel(0.12, 0.13, box=(max(x, 0), y, bw - 1 + min(x, 0), bh - 1))
                c.fill(ramp, mortar, (x + bw - 1, y, 1, bh))
            c.fill(ramp, mortar, (0, y + bh - 1, c.w, 1))
        c.blotch(0.07, 4).gradient(0.05, -0.08)
    return f


def rubber(ramp='rubber', v=0.42, vertical=True, amp=0.13):
    """Round insulated cable or hose."""
    def f(c):
        c.fill(ramp, v).round_(amp, vertical).blotch(0.03, 5)
    return f


def ceramic(ramp='ceramic', v=0.68):
    def f(c):
        c.fill(ramp, v).blotch(0.04, 6).gradient(0.07, -0.12).bevel(0.12, 0.17)
    return f


def leather(ramp='leather', v=0.46, stitch=True):
    def f(c):
        c.fill(ramp, v).blotch(0.09, 4).blotch(0.05, 2).gradient(0.05, -0.08).bevel(0.12, 0.14)
        if stitch and min(c.w, c.h) >= 7:
            for x in range(2, c.w - 2, 2):
                c.px(x, 1, dv=0.16).px(x, c.h - 2, dv=0.12)
    return f


def glass(ramp='glass', v=0.55, frame=None):
    def f(c):
        c.fill(ramp, v).gradient(0.12, -0.12).blotch(0.03, 6).glint()
        if frame:
            for b in ((0, 0, c.w, 1), (0, c.h - 1, c.w, 1), (0, 0, 1, c.h), (c.w - 1, 0, 1, c.h)):
                c.fill(frame, 0.55, b)
        else:
            c.bevel(0.12, 0.12)
    return f


def light(ramp='glow', v=0.85):
    """The face of a lit box (shade='fullbright')."""
    def f(c):
        c.glow(c.w / 2, c.h / 2, math.hypot(c.w, c.h) / 2 + 0.6, ramp, min(1.0, v + 0.12), 0.32)
    return f


def solar(cell=7, frame='steel', v=0.42):
    """Solar cells with silver grid lines and a metal frame."""
    def f(c):
        c.fill('cell', v).gradient(0.1, -0.1)
        nx, ny = max(1, round((c.w - 2) / cell)), max(1, round((c.h - 2) / cell))
        for j in range(ny):
            for i in range(nx):
                x0, x1 = 1 + round(i * (c.w - 2) / nx), 1 + round((i + 1) * (c.w - 2) / nx)
                y0, y1 = 1 + round(j * (c.h - 2) / ny), 1 + round((j + 1) * (c.h - 2) / ny)
                b = (x0, y0, x1 - x0, y1 - y0)
                c.add(c.rng.uniform(-0.05, 0.05), b).bevel(0.1, 0.12, box=b)
                c.px(x0 + 1, y0 + 1, dv=0.18)
                if i:
                    c.fill('steel', 0.52, (x0, y0, 1, y1 - y0))
            if j:
                c.fill('steel', 0.52, (1, 1 + round(j * (c.h - 2) / ny), c.w - 2, 1))
        c.glint(amp=0.13)
        for b in ((0, 0, c.w, 1), (0, c.h - 1, c.w, 1), (0, 0, 1, c.h), (c.w - 1, 0, 1, c.h)):
            c.fill(frame, 0.6, b)
        c.bevel(0.15, 0.2)
    return f


def over(base, *details):
    """A material with details on top: over(metal('iron'), lambda c: c.rivets(2), lambda c: c.seam(y=8))."""
    def f(c):
        base(c)
        for d in details:
            d(c)
    return f


# ==================================================================== the style of the mod: smooth, calm, industrial
# See STYLE.md. Use these for every new block; the materials above remain for special cases.
def plate(ramp='iron', v=0.5, frame=True, bolts=False, margin=2, brush=0.05):
    """A painted steel plate: soft strokes, one thin edge, optionally one inset line and four quiet bolts."""
    def f(c):
        c.fill(ramp, v)
        c.brush(brush).glaze(0.055)
        c.edge()
        c.worn = 'xy'
        if frame and min(c.w, c.h) >= 10:
            c.add(0.035).add(-0.035, (margin, margin, c.w - 2 * margin, c.h - 2 * margin)).inset(margin)
        if bolts:
            c.bolts(margin + 2 if frame else 2)
    return f


def smooth(ramp='iron', v=0.5, brush=0.035):
    """A plain part: no lines at all, only soft strokes and an edge."""
    def f(c):
        c.fill(ramp, v).brush(brush).glaze(0.04).edge(0.1, 0.06)
        c.worn = 'xy'
    return f


def shell(ramp='iron', v=0.5, vertical=False, ends=0.05):
    """One facet of a cylinder: no edge along the seams to its neighbours, only at its two ends."""
    def f(c):
        c.fill(ramp, v).brush(0.03)
        c.worn = 'y' if vertical else 'x'
        n = c.h if vertical else c.w
        if n >= 6:
            for i, k in ((0, 1.0), (n - 1, -1.0)):
                c.add(ends * k, (0, i, c.w, 1) if vertical else (i, 0, 1, c.h))
    return f


def enamel(ramp='beige', v=0.56, seams=(), frame=False):
    """Sheet metal with a thick glossy coat: a soft shine from above, dark gaps between its sheets (`seams`: parts of the width)."""
    def f(c):
        c.fill(ramp, v).brush(0.03, 13).gradient(0.05, -0.05).glaze(0.05, 0.35, 0.2).edge(0.09, 0.08)
        c.worn = 'xy'
        if frame and min(c.w, c.h) >= 14:
            c.inset(2, 0.09, 0.05)
        for s in seams:
            c.seam(x=round(s * c.w), amp=0.17)
    return f


def rows(base, n=3, dv=0.1, size=1):
    """A material with a row of n rivets along its upper and lower edge (n = 0: about one per 6 pixels)."""
    def f(c):
        base(c)
        k = n or max(2, round(c.w / 6))
        c.bolts(only=[(round(1.5 + i * (c.w - 4) / (k - 1)), y) for i in range(k) for y in (1, c.h - 3)], dv=dv)
    return f


def fins(ramp='char', v=0.42, pitch=3, vertical=True, depth=0.13):
    """Cooling fins as soft ribs. vertical: the ribs run up-down."""
    def f(c):
        c.fill(ramp, v).brush(0.025)
        i = np.arange(c.w if vertical else c.h)
        band = np.where(i % pitch == pitch - 1, -depth, np.where(i % pitch == 0, depth * 0.45, 0))
        c.v += band[None, :] if vertical else band[:, None]
    return f


def mouth(ramp='iron', v=0.5, rad=5.0):
    """The face of a pipe flange like the friend's: opening in the middle, one bolt per corner."""
    def f(c):
        plate(ramp, v, frame=False)(c)
        c.bolts(2, 0.14)
        yy, xx = np.mgrid[0:c.h, 0:c.w]
        dx, dy = np.abs(xx + 0.5 - c.w / 2), np.abs(yy + 0.5 - c.h / 2)
        d = np.maximum(np.maximum(dx, dy), (dx + dy) * 0.70)
        k = np.clip((rad + 0.6 - d) / 1.8, 0, 1)
        c.v = c.v * (1 - k) + 0.03 * k
        c.r[k > 0.8] = RAMP_IDS['char']
    return f


def screen(ramp='lime', v=0.10):
    """A dark display; draw on it with glyph() or px() in `ramp`, then light()."""
    def f(c):
        c.fill('char', v).glaze(0.03).light()
        c.worn = None
    return f
