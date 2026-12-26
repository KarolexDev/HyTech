"""Looks for holes and wrong paint in the pipes: python tools/hytech/gaps.py [part of a block id ...]

Every shape and texture of the written pipes, whole and torn, the valves, the check valve and the gauge, and the joints
of every pair of neighbours that can occur (all sizes, all looks of the flanges). Exit code 1 if something is wrong.

1. see through: rays from DIRECTIONS sides through the whole cell. No ray may meet the back of a one-sided face before it
   meets something that is drawn: there one would look through the wall. A whole pipe also has no transparent pixels.
2. slit: straight onto the surface right beside every edge of every box: no crack between two boxes that touch.
3. paint: the pixels of every face lie on the texture and are opaque; side faces are not painted upside down; no break
   in the paint where two boxes, or two pipes at a joint without a flange, continue the same surface.
4. joints: every opening ends exactly at the cell's face with the outline of its size, and the edge has the same
   colours for every shape in every rotation, so that both sides of a joint match (pipes and devices).
Torn pipes are checked for 1 only: there the outline and the paint are broken on purpose.
"""
import glob
import json
import os
import re
import sys
from concurrent.futures import ProcessPoolExecutor

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech.base import qmat, read_png  # noqa: E402
from hytech.kit import FACES, _frame, _uv_axes, face_px  # noqa: E402

RES = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), 'src', 'main', 'resources')
DIRECTIONS, TARGETS = 220, 120
AXIS = {'right': (0, 1), 'left': (0, -1), 'top': (1, 1), 'bottom': (1, -1), 'front': (2, 1), 'back': (2, -1)}
CELL = np.array([0, 16.0, 0])
LUMA = np.array([0.3, 0.59, 0.11])
# how much two colours may differ on average (0..255): across a seam in the middle of a surface; along a joint; from the top to the bottom of a side face
SEAM, JOINT, UPSIDE = 16.0, 11.0, 8.0
HALF = {0: (3, 5), 1: (7, 9), 2: (14, 15.5)}   # half the pipe, half the flange, by the parameter size


class Shape:
    """The boxes of a model: size, rotation, centre, face layouts."""

    def __init__(self, path):
        self.name = os.path.basename(path)[:-len('.blockymodel')]
        self.size, self.R, self.T, self.lay, self.label, self.double = [], [], [], [], [], []

        def walk(n, R, T):
            o, p, s = n['orientation'], n['position'], n['shape']
            R, T = R @ qmat([o[k] for k in 'xyzw']), T + R @ np.array([p[k] for k in 'xyz'], float)
            off = np.array([s['offset'][k] for k in 'xyz'], float)
            if s['type'] == 'box' and s.get('visible', True):
                px = s['settings']['size']
                self.size.append([px[k] * abs(s.get('stretch', {}).get(k, 1)) for k in 'xyz'])
                self.double.append(s.get('doubleSided', False))
                self.R.append(R), self.T.append(T + R @ off), self.label.append(n['name'])
                self.lay.append({f: (l, *face_px([px[k] for k in 'xyz'], f)) for f, l in s['textureLayout'].items()})
            for c in n.get('children', []):
                walk(c, R, T + R @ off)
        for n in json.load(open(path, encoding='utf-8'))['nodes']:
            walk(n, np.eye(3), np.zeros(3))
        self.size, self.R, self.T = np.array(self.size, float), np.array(self.R), np.array(self.T)
        self.present = np.array([[f in l for f in FACES] for l in self.lay])
        self.drawn = self.present.copy()
        self.present |= np.array(self.double)[:, None]  # a two-sided box shows its inside where a face is left out

    def hit(self, P, D):
        """First box entered by each ray: distance, box, face, place (0..1, 0..1) on the face; and whether the entry
        face is there. Boxes entered at the same spot count together."""
        n = len(P)
        near, ok = np.full((len(self.size), n), np.inf), np.zeros((len(self.size), n), bool)
        side, place = np.zeros((len(self.size), n), int), np.zeros((len(self.size), n, 2))
        for i in range(len(self.size)):
            p, d, h = (P - self.T[i]) @ self.R[i], D @ self.R[i], self.size[i] / 2
            d = np.where(np.abs(d) < 1e-12, 1e-12, d)
            a, b = (-h - p) / d, (h - p) / d
            lo, hi = np.minimum(a, b), np.maximum(a, b)
            t, k = lo.max(1), lo.argmax(1)
            good = (hi.min(1) > t + 1e-9) & (t > 0)
            q = p + d * t[:, None]
            for f, (ax, sg) in AXIS.items():
                m = good & (k == ax) & (np.sign(-d[np.arange(n), ax]) == sg)
                if m.any():
                    o, u, v, _ = _frame(self.size[i], f)
                    j = FACES.index(f)
                    side[i, m], ok[i, m] = j, self.present[i, j]
                    place[i, m] = np.stack([(q[m] - o) @ u / (u @ u), (q[m] - o) @ v / (v @ v)], 1)
            near[i, good] = t[good]
        first = near.min(0)
        same = near <= first + 1e-4
        pick = np.where(same & ok, near, np.where(same, 1e6 + near, np.inf)).argmin(0)
        r = np.arange(n)
        return first, pick, side[pick, r], place[pick, r], ok[pick, r]

    def add(self, other, at):
        """Puts another model beside this one."""
        self.size, self.R, self.T = np.concatenate([self.size, other.size]), np.concatenate([self.R, other.R]), np.concatenate([self.T, other.T + at])
        self.present, self.drawn = np.concatenate([self.present, other.present]), np.concatenate([self.drawn, other.drawn])
        self.lay, self.label, self.double = self.lay + other.lay, self.label + other.label, self.double + other.double

    def plug(self, d, half):
        """Closes an open end of the pipe with a lid, as the next pipe would."""
        ax, sg = AXIS[d]
        size, T = np.full(3, 2.0 * half), CELL.copy()
        size[ax], T[ax] = 0.2, T[ax] + sg * 16.1
        self.size, self.R, self.T = np.vstack([self.size, size]), np.concatenate([self.R, np.eye(3)[None]]), np.vstack([self.T, T])
        self.present, self.drawn = (np.vstack([a, np.ones(6, bool)]) for a in (self.present, self.drawn))
        self.lay, self.label, self.double = self.lay + [{}], self.label + ['Lid'], self.double + [False]

    def behind(self, P, D, imgs):
        """(box, face) of the one-sided faces that rays meet from behind before anything that is drawn. imgs: the texture of
        every box."""
        n, r = len(P), np.arange(len(P))
        seen, back, who = np.full(n, np.inf), np.full(n, np.inf), np.zeros((n, 2), int)
        for i in range(len(self.size)):
            p, d, h = (P - self.T[i]) @ self.R[i], D @ self.R[i], self.size[i] / 2
            d = np.where(np.abs(d) < 1e-12, 1e-12, d)
            a, b = (-h - p) / d, (h - p) / d
            lo, hi = np.minimum(a, b), np.maximum(a, b)
            hit = hi.min(1) > np.maximum(lo.max(1), 0) + 1e-9
            for t, k, enter in ((lo.max(1), lo.argmax(1), True), (hi.min(1), hi.argmin(1), False)):
                up = (d[r, k] < 0) == enter         # the face it passes: on the positive side of axis k?
                for f, (ax, sg) in AXIS.items():
                    j = FACES.index(f)
                    if not self.drawn[i, j]:
                        continue
                    m = np.nonzero(hit & (k == ax) & (up == (sg > 0)) & (t < np.minimum(seen, 1e6)))[0]
                    if not len(m):
                        continue
                    if f in self.lay[i]:
                        o, u, v, _ = _frame(self.size[i], f)
                        q = p[m] + d[m] * t[m, None] - o
                        uv = self.pixel(np.full(len(m), i), np.full(len(m), j), np.stack([q @ u / (u @ u), q @ v / (v @ v)], 1))
                        m = m[texel(imgs[i], uv)[:, 3] > 128]
                    if enter or self.double[i]:
                        seen[m] = np.minimum(seen[m], t[m])
                    else:
                        m = m[t[m] < back[m]]
                        back[m], who[m] = t[m], (i, j)
        return sorted(set(map(tuple, who[back < seen - 1e-3].tolist())))

    def pixel(self, box, face, st):
        """Texture coordinates of places on faces (arrays)."""
        out = np.zeros((len(box), 2), int)
        for i, f in set(zip(box.tolist(), face.tolist())):
            if FACES[f] not in self.lay[i]:
                continue
            m = (box == i) & (face == f)
            l, w, h = self.lay[i][FACES[f]]
            du, dv = _uv_axes(l)
            s, t = np.clip(st[m, 0], 1e-6, 1 - 1e-6) * w, np.clip(st[m, 1], 1e-6, 1 - 1e-6) * h
            out[m, 0] = np.floor(l['offset']['x'] + s * du[0] + t * dv[0])
            out[m, 1] = np.floor(l['offset']['y'] + s * du[1] + t * dv[1])
        return out


def sphere(n):
    i = np.arange(n) + 0.5
    y, a = 1 - 2 * i / n, i * 2.399963
    r = np.sqrt(1 - y * y)
    return np.stack([r * np.cos(a), y, r * np.sin(a)], 1)


def texel(img, uv):
    """RGBA; pixels outside the texture count as holes."""
    h, w = img.shape[:2]
    inside = (uv >= 0).all(1) & (uv[:, 0] < w) & (uv[:, 1] < h)
    out = np.zeros((len(uv), 4))
    out[inside] = img[uv[inside, 1], uv[inside, 0]]
    return out


def rays(aim, spread, directions=DIRECTIONS, targets=TARGETS):
    D = np.repeat(sphere(directions), targets, 0)
    return aim + np.random.default_rng(5).uniform(-1, 1, (len(D), 3)) * spread - D * 90, D


def open_ends(name):
    """The sides on which a straight pipe goes on without a flange."""
    look = re.search(r'_I(flat|vert)([ABN])$', name)
    if not look:
        return []
    low, high = ('left', 'right') if look.group(1) == 'flat' else ('bottom', 'top')
    return {'A': [high], 'B': [low], 'N': [low, high]}[look.group(2)]


def study_joint(job):
    """Two neighbours: nothing to look through at the joint; without a flange the paint runs on."""
    (a, ta), (b, tb), d, bare = job
    ax, sg = AXIS[d]
    n, at = np.zeros(3), np.zeros(3)
    n[ax], at[ax] = sg, 32 * sg
    s, other = Shape(a), Shape(b)
    for m in (s, other):
        m.imgs = [read_png(ta if m is s else tb)] * len(m.size)
        for e in open_ends(m.name):  # the far ends
            if bare and AXIS[e][1] == (-sg if m is s else sg):
                m.plug(e, bare)
                m.imgs.append(m.imgs[0])
    name = f'{s.name} + {other.name}'
    s.add(other, at)
    imgs = s.imgs + other.imgs
    # only what is near the joint
    P, D = rays(CELL + n * 16, 16.0, 150, 80)
    q = (CELL + n * 16 - P)[:, ax] / np.where(np.abs(D[:, ax]) < 1e-9, 1e-9, D[:, ax])
    near = np.abs((P + D * q[:, None] - CELL - n * 16)).max(1) < 18
    bad = [('see through at the joint', f'{s.label[i]} {FACES[f]}', None) for i, f in s.behind(P[near], D[near], imgs)
           if not re.match(r'Dial.*Face', s.label[i])]   # a disc on a closed case; its square's corners are transparent
    if bare:
        for side, (a2, s2) in AXIS.items():
            if a2 == ax:
                continue
            c = 3 - ax - a2
            q = np.arange(-bare + 0.5, bare)
            edge = []
            for shift in (-0.5, 0.5):
                p, m = np.tile(CELL + n * (16 + shift), (len(q), 1)), np.zeros(3)
                p[:, c] += q
                p[:, a2] += s2 * (bare + 3)
                m[a2] = -s2
                t, bx, fc, pl, there = s.hit(p, np.tile(m, (len(q), 1)))
                if not there.all() or np.abs(t - 3).max() > 0.05:
                    bad.append(('the pipe does not go on', side, None))
                    break
                uv = s.pixel(bx, fc, pl)
                edge.append(np.array([texel(imgs[i], u[None])[0, :3] for i, u in zip(bx, uv)]) @ LUMA)
            if len(edge) == 2 and np.abs(edge[0] - edge[1]).mean() > SEAM / 2:
                bad.append((f'paint breaks at the joint ({np.abs(edge[0] - edge[1]).mean():.0f})', side, None))
    return name, bad, []


def study(job):
    """All checks of one model: (name, problems, joint edges per texture)."""
    if len(job) == 4:
        return study_joint(job)
    path, textures, number = job
    half, wide = HALF[number]
    s = Shape(path)
    imgs = [read_png(t) for t in textures]
    names = [os.path.basename(t)[:-4] for t in textures]
    whole = list(zip(imgs, names))
    bad = []

    def report(what, i, f, tex=None):
        bad.append((what, f'{s.label[i]} {f}', tex))
    bare = open_ends(s.name)
    for d in bare:
        s.plug(d, half)
    # 1. rays from all around
    torn = names[0].endswith('_Torn')
    P, D = rays(CELL, 16.0, 150 if torn else DIRECTIONS)
    for i, f in s.behind(P, D, [imgs[0]] * len(s.size)):
        if re.match(r'Dial.*Face', s.label[i]):
            continue                    # a disc on a closed case; its square's corners are transparent
        report('see through', i, FACES[f])
    if torn:
        return s.name, bad, []
    t, box, face, st, ok = s.hit(P, D)
    seen = np.isfinite(t)
    good = seen & ok & np.array([[f in l for f in FACES] for l in s.lay])[box, face]
    uv = s.pixel(box[good], face[good], st[good])
    for img, name in zip(imgs, names):
        hole = texel(img, uv)[:, 3] < 255
        for i, f in sorted(set(zip(box[good][hole].tolist(), face[good][hole].tolist()))):
            if not re.match(r'Dial.*Face', s.label[i]):
                report('see through: transparent pixel', i, FACES[f], name)
    # 2. slits beside the edges; 3. breaks in the paint there
    edges = []
    for i in range(len(s.size)):
        for f in FACES:
            o, u, v, n = _frame(s.size[i], f)
            for a, b, out in ((o, u, -v), (o + v, u, v), (o, v, -u), (o + u, v, u)):
                k = max(2, int(np.linalg.norm(b)))
                p = a + (np.arange(k) + 0.5)[:, None] / k * b
                R = s.R[i]
                edges.append((np.full(k, i), np.full(k, FACES.index(f)), p @ R.T + s.T[i],
                              np.tile(R @ n, (k, 1)), np.tile(R @ (out / np.linalg.norm(out)), (k, 1))))
    own, of, p, n, out = (np.concatenate(x) for x in zip(*edges))

    def probe(shift):
        return s.hit(p + n * 3 + out * shift, -n)
    inner, beyond = probe(-0.4), probe(0.4)
    level = (np.abs(inner[0] - 3) < 0.2) & (np.abs(beyond[0] - 3) < 0.2)  # the surface goes on past this edge
    near = np.abs(probe(0.04)[0] - 3) < 0.2  # else it is an opening, not a crack
    for w in (0.002, 0.006, 0.011):
        deep = level & near & (probe(w)[0] > 3.3)
        for i, f in sorted(set(zip(own[deep].tolist(), of[deep].tolist()))):
            report('slit beside', i, FACES[f])
    flush = np.array([l.startswith(('Pipe', 'Neck', 'Filler')) for l in s.label])[own] & level & (np.abs(inner[0] - 3) < 0.03) & (np.abs(beyond[0] - 3) < 0.03) & inner[4] & beyond[4] & (inner[1] != beyond[1])
    group = own * 24 + of * 4  # one seam = one edge of a face: split by direction below
    if flush.any():
        c = [s.pixel(x[1][flush], x[2][flush], x[3][flush]) for x in (inner, beyond)]
        key = np.stack([group[flush], np.round(out[flush] * 9) @ (1, 20, 400)], 1)
        for img, name in whole:
            d = np.abs((texel(img, c[0]) - texel(img, c[1]))[:, :3] @ LUMA)
            for g in np.unique(key, axis=0):
                m = (key == g).all(1)
                if d[m].mean() > SEAM:
                    report(f'paint breaks at the edge of ({d[m].mean():.0f})', own[flush][m][0], FACES[of[flush][m][0]], name)
    # 3. every face's own pixels, painted the right way up
    vis = np.zeros((len(s.size), 6), bool)
    vis[box[good], face[good]] = True
    for i, l in enumerate(s.lay):
        for f, (lay, w, h) in l.items():
            y, x = np.mgrid[0:h, 0:w]
            st2 = np.stack([(x.ravel() + 0.5) / w, (y.ravel() + 0.5) / h], 1)
            uv = s.pixel(np.full(w * h, i), np.full(w * h, FACES.index(f)), st2)
            o, u, v, nn = _frame(s.size[i], f)
            world = s.R[i] @ nn
            for img, name in zip(imgs, names):
                c = texel(img, uv)
                if re.match(r'Dial.*Face', s.label[i]):
                    continue
                if vis[i, FACES.index(f)] and (c[:, 3] < 255).any():
                    report('transparent pixels on', i, f, name)
                    continue
                lum = (c[:, :3] @ LUMA).reshape(h, w)
                if vis[i, FACES.index(f)] and abs(world[1]) < 0.3 and h >= 10 and w >= 10 and s.label[i].startswith(('Pipe', 'Part')):
                    fall = (lum[:h // 3].mean() - lum[-(h // 3):].mean()) * np.sign((s.R[i] @ -v)[1])
                    if fall < -UPSIDE:
                        report(f'upside down paint ({fall:.0f})', i, f, name)
    opens = {}
    for d, (ax, sg) in AXIS.items():
        reach = [i for i in range(len(s.size)) if s.label[i] != 'Lid' and abs(((np.abs(s.R[i]) @ s.size[i]) / 2 + sg * (s.T[i] - CELL))[ax] - 16) < 0.05]
        if reach:
            opens[d] = reach
    # 4. the edge at each opening, turned so that the joint looks east (or up)
    joints = []
    for d in opens:
        ax, sg = AXIS[d]
        rest = [k for k in range(3) if k != ax]
        w = half if d in bare else wide
        q = np.arange(int(2 * w)) - (int(2 * w) - 1) / 2
        for a, b in (rest, rest[::-1]):
            for e in (-1, 1):
                if wide > 12 and next(k for k, v in AXIS.items() if v == (b, e)) in opens:
                    continue        # the large flanges cross in the corners
                N = np.zeros((len(q), 3))
                N[:, b] = e
                P0 = np.zeros((len(q), 3))
                P0[:, ax], P0[:, a], P0[:, b] = sg * 15.5, q * (0.99 if w % 1 else 1), e * (w + 10)
                t, bx, fc, pl, there = s.hit(P0 + CELL, -N)
                flat = np.abs(t - 10) < 0.09
                if not flat.all():
                    joints.append((d, None, None, None, 0))
                    continue
                uv = s.pixel(bx, fc, pl)
                joints.append((d, 'xyz'[b] + '+-'[e < 0], [texel(img, uv)[:, :3] for img, _ in whole], [n for _, n in whole], number + (d in bare) * 10))
        slack = [16 - np.max((np.abs(s.R[i]) @ s.size[i])[ax] / 2 + sg * (s.T[i] - CELL)[ax]) for i in opens[d]]
        if max(slack) > 1e-3 or min(slack) < -1e-3:
            report(f'gap of {max(slack):.3f} at the cell face', opens[d][0], d)
    return s.name, bad, joints


def compare(results):
    """4. The colours along the joint: the same for all shapes and quarter turns, per side of the flange."""
    bad, edges = [], {}
    for shape, _, joints in results:
        for d, side, colours, names, size in joints:
            if side is None:
                bad.append(('the opening has a wrong outline', f'{shape} {d}', None))
                continue
            across = 'upright' if d in ('top', 'bottom') else 'level'
            # a level flange has a top, a bottom and two sides; turning the block swaps the sides and flips the top
            where = d if across == 'upright' else 'side' if side[0] != 'y' else side  # a top edge is lit, a bottom edge dark
            for c, name in zip(colours, names):
                metal = re.match(r'Pipe_(?!Large|Thin|Texture)(\w+)', name)
                name = f'{metal.group(1) if metal else "Steel"} {size}'  # the steel devices fit the steel pipes
                flip = across == 'level' and where == 'side'
                edges.setdefault((name, across, where), []).append((f'{shape} {d}', c, flip))
    for (name, across, where), all_ in sorted(edges.items()):
        ref = all_[0][1]
        for who, c, upright in all_:
            d = max(np.abs(c - ref).mean(), 0 if upright else np.abs(c[::-1] - ref).mean())
            if d > JOINT:
                bad.append((f'joint colours differ by {d:.0f}', f'{who} ({across} flange, {where})', name))
    return bad


def written(only=()):
    """The jobs for study: (model, textures, size) for every model, then the pairs of neighbours."""
    models, steel = {}, {}
    c = os.path.join(RES, 'Common')
    for p in sorted(glob.glob(os.path.join(RES, 'Server', 'Item', 'Items', 'HyTech_*.json'))):
        id = os.path.basename(p)[:-5]
        if not re.fullmatch(r'HyTech_(Pipe(_.*)?|Valve(_.*)?|Check_Valve|Gauge)', id) or only and not any(o in id for o in only):
            continue
        bt = json.load(open(p, encoding='utf-8'))['BlockType']
        size = int(next(iter(bt['BlockEntity']['Components'].values())).get('Params', {}).get('size', 1))
        for k, s in [('', bt), *bt.get('State', {}).get('Definitions', {}).items()]:
            tex = os.path.join(c, s.get('CustomModelTexture', bt['CustomModelTexture'])[0]['Texture'])
            model = os.path.join(c, s.get('CustomModel', bt['CustomModel']))
            models.setdefault((model, size), set()).add(tex)
            steel[id[len('HyTech_'):], k] = model, tex
    jobs = [(m, sorted(ts), size) for (m, size), ts in sorted(models.items())]
    sizes = ('_Thin', '', '_Large')
    for d, shape, stub, up in (('right', 'Iflat', 'Lflat', ''), ('top', 'Ivert', 'Stubdown', '_Vertical')):
        ends = [(f'Pipe{z}{e}', k) for z in sizes for e in ('', '_Ruptured') for k in (shape, stub)] + [(f'Valve{z}{up}', '') for z in sizes] + [('Gauge', '')] * (not up)
        first = [e for e in ends if e[1] != stub]
        jobs += [(steel[a], steel[b], d, 0) for a in first for b in ends if a in steel and b in steel and not (b[1] == 'Lflat')]
        for i, z in enumerate(sizes):
            for e in ('', '_Ruptured'):
                name = f'Pipe{z}{e}'
                jobs += [(steel[name, shape + a], steel[name, shape + b], d, HALF[i][0]) for a, b in ('AB', 'AN', 'NB', 'NN') if (name, shape + a) in steel]
    return jobs


def main(argv):
    jobs = written(argv)
    with ProcessPoolExecutor(3) as pool:
        results = list(pool.map(study, jobs, chunksize=4))
    bad = [(what, f'{shape}: {where}', tex) for shape, b, _ in results for what, where, tex in b] + compare(results)
    lines = {}
    for what, where, tex in bad:
        lines.setdefault((what, where), []).append(tex)
    for (what, where), ts in lines.items():
        ts = sorted({t for t in ts if t})
        print(f'{where}: {what}' + (f' [{", ".join(ts[:3])}{" ..." if len(ts) > 3 else ""}]' if ts else ''))
    pairs = sum(len(j) == 4 for j in jobs)
    print(f'{len(jobs) - pairs} models, {pairs} joints, {len(lines)} problems')
    return bool(lines)


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
