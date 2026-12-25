"""Looks for holes and wrong paint in the pipes: python tools/hytech/gaps.py [FOLDER TEXTURE.png [TEXTURE.png ...]]

Without arguments: every shape and texture of the written HyTech_Pipe* items, and the valve, check valve and gauge.
With arguments: every .blockymodel of a folder with these textures. Exit code 1 if something is wrong.

1. see through: rays from DIRECTIONS sides through the whole cell. Where a ray enters a box, that face must exist and
   its pixel must be opaque.
2. slit: straight onto the surface right beside every edge of every box: no crack between two boxes that touch.
3. paint: the pixels of every face lie on the texture and are opaque; side faces are not painted upside down; no break
   in the paint where two boxes continue the same surface; the inner side of a flange shows no cut-off bolts or mouth.
4. joints: every opening ends exactly at the cell's face with the same 18 x 18 outline, and the edge has the same
   colours for every shape in every rotation, so that both sides of a joint match (pipes and devices).
The torn textures (*_Torn) need only be free of holes: a split breaks the paint on purpose.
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
DIRECTIONS, TARGETS = 300, 160
AXIS = {'right': (0, 1), 'left': (0, -1), 'top': (1, 1), 'bottom': (1, -1), 'front': (2, 1), 'back': (2, -1)}
CELL = np.array([0, 16.0, 0])
LUMA = np.array([0.3, 0.59, 0.11])
# how much two colours may differ (0..255): across a seam in the middle of a surface, on average; at a joint,
# anywhere; from the top to the bottom of a side face; a spot on the back of a flange
SEAM, JOINT, UPSIDE, INNER = 16.0, 6.0, 8.0, 14.0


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


def study(job):
    """All checks of one model: (name, problems, joint edges per texture)."""
    path, textures = job
    s = Shape(path)
    imgs = [read_png(t) for t in textures]
    names = [os.path.basename(t)[:-4] for t in textures]
    whole = [(img, n) for img, n in zip(imgs, names) if not n.endswith('_Torn')]  # a split may break the paint
    bad = []

    def report(what, i, f, tex=None):
        bad.append((what, f'{s.label[i]} {f}', tex))
    # 1. rays from all around
    rng = np.random.default_rng(5)
    D = np.repeat(sphere(DIRECTIONS), TARGETS, 0)
    P = CELL + rng.uniform(-16, 16, (len(D), 3)) - D * 80
    t, box, face, st, ok = s.hit(P, D)
    seen = np.isfinite(t)
    for i, f in sorted(set(zip(box[seen & ~ok].tolist(), face[seen & ~ok].tolist()))):
        report('see through: missing face', i, FACES[f])
    good = seen & ok & np.array([[f in l for f in FACES] for l in s.lay])[box, face]
    uv = s.pixel(box[good], face[good], st[good])
    for img, name in zip(imgs, names):
        hole = texel(img, uv)[:, 3] < 255
        for i, f in sorted(set(zip(box[good][hole].tolist(), face[good][hole].tolist()))):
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
    flush = level & (np.abs(inner[0] - 3) < 0.03) & (np.abs(beyond[0] - 3) < 0.03) & inner[4] & beyond[4] & (inner[1] != beyond[1])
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
                if vis[i, FACES.index(f)] and (c[:, 3] < 255).any():
                    report('transparent pixels on', i, f, name)
                    continue
                lum = (c[:, :3] @ LUMA).reshape(h, w)
                if not name.endswith('_Torn') and vis[i, FACES.index(f)] and abs(world[1]) < 0.3 and h >= 10 and w >= 10 and s.label[i].startswith(('Pipe', 'Part')):
                    fall = (lum[:h // 3].mean() - lum[-(h // 3):].mean()) * np.sign((s.R[i] @ -v)[1])
                    if fall < -UPSIDE:
                        report(f'upside down paint ({fall:.0f})', i, f, name)
    # the back of a flange: only the ring outside the pipe can be seen
    opens = {}
    for d, (ax, sg) in AXIS.items():
        reach = [i for i in range(len(s.size)) if abs(((np.abs(s.R[i]) @ s.size[i]) / 2 + sg * (s.T[i] - CELL))[ax] - 16) < 0.05]
        if reach:
            opens[d] = reach
        for i in reach:
            back = [f for f, (a2, s2) in AXIS.items() if (s.R[i] @ np.eye(3)[a2] * s2)[ax] * sg < -0.9][0]
            k = [j for j in range(3) if j != ax]
            for r in (7.5, 8.5):  # once around the pipe, on the back of the flange
                q = np.arange(-r, r)
                ring = np.concatenate([np.stack(x, 1) for x in ((q, 0 * q - r), (0 * q + r, q), (-q, 0 * q + r), (0 * q - r, -q))])
                p0, n0 = np.zeros((len(ring), 3)), np.zeros(3)
                p0[:, k], p0[:, ax], n0[ax] = ring, sg * 11.9, sg
                _, bx, fc, pl, there = s.hit(p0 + CELL, np.tile(n0, (len(ring), 1)))
                if not (there & (bx == i)).all():
                    continue  # one quarter of a flange made of four boxes, or a wide block behind it
                uv = s.pixel(bx, fc, pl)
                for img, name in whole:
                    lum = texel(img, uv)[:, :3] @ LUMA
                    x, y = lum - np.roll(lum, 2), lum - np.roll(lum, -2)
                    spot = np.where(x * y > 0, np.minimum(np.abs(x), np.abs(y)), 0).max()
                    if spot > INNER:
                        report(f'bolts or mouth cut off on the inner flange side ({spot:.0f})', i, back, name)
    # 4. the edge at each opening, turned so that the joint looks east (or up)
    joints = []
    for d in opens:
        ax, sg = AXIS[d]
        rest = [k for k in range(3) if k != ax]
        q = np.arange(18) - 8.5
        for a, b in (rest, rest[::-1]):
            for e in (-1, 1):
                N = np.zeros((18, 3))
                N[:, b] = e
                P0 = np.zeros((18, 3))
                P0[:, ax], P0[:, a], P0[:, b] = sg * 15.5, q, e * 19
                t, bx, fc, pl, there = s.hit(P0 + CELL, -N)
                flat = np.abs(t - 10) < 0.05
                if not flat.all():
                    joints.append((d, None, None, None))
                    continue
                uv = s.pixel(bx, fc, pl)
                joints.append((d, 'xyz'[b] + '+-'[e < 0], [texel(img, uv)[:, :3] for img, _ in whole], [n for _, n in whole]))
        slack = [16 - np.max((np.abs(s.R[i]) @ s.size[i])[ax] / 2 + sg * (s.T[i] - CELL)[ax]) for i in opens[d]]
        if max(slack) > 1e-3 or min(slack) < -1e-3:
            report(f'gap of {max(slack):.3f} at the cell face', opens[d][0], d)
    return s.name, bad, joints


def compare(results):
    """4. The colours along the joint: the same for all shapes and quarter turns, per side of the flange."""
    bad, edges = [], {}
    for shape, _, joints in results:
        for d, side, colours, names in joints:
            if side is None:
                bad.append((f'the opening is not 18 x 18', f'{shape} {d}', None))
                continue
            across = 'upright' if d in ('top', 'bottom') else 'level'
            # a level flange has a top, a bottom and two sides; turning the block swaps the sides and flips the top
            where = 'side' if across == 'upright' or side[0] != 'y' else side
            for c, name in zip(colours, names):
                flip = across == 'level' and where == 'side'
                edges.setdefault((name, across, where), []).append((f'{shape} {d}', c, flip))
    for (name, across, where), all_ in sorted(edges.items()):
        ref = all_[0][1]
        for who, c, upright in all_:
            d = max(np.abs(c - ref).max(), 0 if upright else np.abs(c[::-1] - ref).max())
            if d > JOINT:
                bad.append((f'joint colours differ by {d:.0f}', f'{who} ({across} flange, {where})', name))
    return bad


def written():
    """(model path, texture paths) of our items, one entry per model."""
    jobs = {}
    for p in glob.glob(os.path.join(RES, 'Server', 'Item', 'Items', 'HyTech_*.json')):
        if not re.fullmatch(r'HyTech_(Pipe(_.*)?|Valve(_Vertical)?|Check_Valve|Gauge)\.json', os.path.basename(p)):
            continue
        bt = json.load(open(p, encoding='utf-8'))['BlockType']
        for s in [bt, *bt.get('State', {}).get('Definitions', {}).values()]:
            tex = s.get('CustomModelTexture', bt['CustomModelTexture'])[0]['Texture']
            jobs.setdefault(s.get('CustomModel', bt['CustomModel']), set()).add(tex)
    c = os.path.join(RES, 'Common')
    return [(os.path.join(c, m), [os.path.join(c, t) for t in sorted(ts)]) for m, ts in sorted(jobs.items())]


def main(argv):
    jobs = [(m, argv[1:]) for m in sorted(glob.glob(os.path.join(argv[0], '*.blockymodel')))] if argv else written()
    with ProcessPoolExecutor(3) as pool:
        results = list(pool.map(study, jobs))
    bad = [(what, f'{shape}: {where}', tex) for shape, b, _ in results for what, where, tex in b] + compare(results)
    lines = {}
    for what, where, tex in bad:
        lines.setdefault((what, where), []).append(tex)
    for (what, where), ts in lines.items():
        ts = sorted({t for t in ts if t})
        print(f'{where}: {what}' + (f' [{", ".join(ts[:3])}{" ..." if len(ts) > 3 else ""}]' if ts else ''))
    print(f'{len(jobs)} models, {len({t for _, ts in jobs for t in ts})} textures, {len(jobs) * DIRECTIONS * TARGETS} rays, {len(lines)} problems')
    return bool(lines)


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
