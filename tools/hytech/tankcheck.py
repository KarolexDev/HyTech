"""Looks for holes and flicker in the growing tank: python tools/hytech/tankcheck.py [seed]

Puts tanks together from the written models as the game does (rules of HyTech_Tank_Template.json: the first shape whose rules match in
one of its quarter turns): every way in which eight cells around one corner can be tank or air, which are all kinds of corners there are, then
solid blocks, L, T, stairs, frames and cavities, and random heaps. Rays start in the air close to edges, corners and faces of the cells.

- hole: a ray meets the back of a one-sided face before anything that is drawn, or passes through the inside of the tank unseen;
- flicker: at the first face a ray meets, a second one of another colour lies in the same plane.
Prints the first problems; exit code 1 if there is one."""
import itertools
import json
import os
import sys
import time
from concurrent.futures import ProcessPoolExecutor

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech.base import qmat, read_png  # noqa: E402
from hytech.kit import _frame, face_px  # noqa: E402

RES = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), 'src', 'main', 'resources')
BID = 'HyTech_Tank'
QUARTER = np.array([[0, 0, 1], [0, 1, 0], [-1, 0, 0]], float)      # about the vertical: south becomes east
SLACK = 1e-6          # faces that share an edge are closed there
SAME = 0.02           # units between two faces that would flicker
COLOUR = 5.0          # smallest difference of two colours (0..255) that one sees flicker
RAYS = 1000


def load():
    """shape -> (corners, u, v, normals, texture boxes) of the drawn faces; the rules; the texture."""
    item = json.load(open(os.path.join(RES, 'Server', 'Item', 'Items', BID + '.json'), encoding='utf-8'))['BlockType']
    template = json.load(open(os.path.join(RES, 'Server', 'Item', 'CustomConnectedBlockTemplates', BID + '_Template.json'), encoding='utf-8'))['Shapes']
    files = {s: item['CustomModel'] if p == BID else item['State']['Definitions'][p.split('_State_Definitions_')[1]]['CustomModel']
             for s, p in item['ConnectedBlockRuleSet']['TemplateShapeBlockPatterns'].items()}
    shapes = {}
    for s, path in files.items():
        out = []

        def walk(n, R, T):
            o, p, sh = n['orientation'], n['position'], n['shape']
            R, T = R @ qmat([o[k] for k in 'xyzw']), T + R @ np.array([p[k] for k in 'xyz'], float)
            if sh['type'] == 'box':
                px = [sh['settings']['size'][k] for k in 'xyz']
                size = np.array(px, float) * [sh['stretch'][k] for k in 'xyz']
                for f, lay in sh['textureLayout'].items():
                    a, u, v, nn = _frame(size, f)
                    out.append(np.concatenate([T + R @ a, R @ u, R @ v, R @ nn, [lay['offset']['x'], lay['offset']['y'], *face_px(px, f), n['shape']['doubleSided']]]))
            for c in n.get('children', []):
                walk(c, R, T)
        for n in json.load(open(os.path.join(RES, 'Common', path), encoding='utf-8'))['nodes']:
            walk(n, np.eye(3), np.zeros(3))
        shapes[s] = np.array(out)
    rules = []
    for s, t in template.items():
        for p in t['PatternsToMatchAnyOf']:
            turns = 4 if p.get('AllowedPatternTransformations', {}).get('IsCardinallyRotatable') else 1
            for r in range(turns):
                rot = np.rint(np.linalg.matrix_power(QUARTER, r)).astype(int)
                rules.append((s, r, [(tuple((rot @ [q['Position'][k] for k in 'XYZ']).tolist()), q['IncludeOrExclude'] == 'Include') for q in p['RulesToMatch']]))
    tex = read_png(os.path.join(RES, 'Common', item['CustomModelTexture'][0]['Texture']))
    return shapes, rules, tex


def build(cells, shapes, rules, rng):
    """All faces of a tank. Where several turns of a shape match, any of them may stand there."""
    out = []
    for c in cells:
        fit = [(s, r) for s, r, q in rules if all((tuple(a + b for a, b in zip(c, d)) in cells) == yes for d, yes in q)]
        assert fit, f'no shape fits at {c} of {sorted(cells)}'
        fit = [x for x in fit if x[0] == fit[0][0]]
        s, r = fit[rng.integers(len(fit))]
        f, R = shapes[s].copy(), np.linalg.matrix_power(QUARTER, r)
        for k in (0, 3, 6, 9):
            f[:, k:k + 3] = f[:, k:k + 3] @ R.T
        f[:, :3] += np.array(c, float) * 32
        out.append(f)
    return np.concatenate(out)


def aim(cells, rng, n):
    """Rays from the air near the skin: two of three at the edges and corners of cells, the others at their faces."""
    c = np.array(sorted(cells), float)[rng.integers(len(cells), size=n)]
    q = rng.uniform(0, 32, (n, 3))
    snap = rng.random((n, 3)) < 0.75
    snap[np.arange(n), rng.integers(3, size=n)] = True
    q = np.where(snap, rng.integers(2, size=(n, 3)) * 32 + rng.uniform(-4.5, 4.5, (n, 3)), q)
    q += c * 32 + [-16, 0, -16]
    d = rng.normal(size=(n, 3))
    d /= np.linalg.norm(d, axis=1)[:, None]
    p = q - d * rng.choice([5.0, 12.0, 40.0, 150.0], size=n)[:, None]
    air = ~inside(p, cells, 1.4, np.any)                          # clear of the lugs at inner corners, which stand out of the cells
    return p[air], d[air]


def inside(p, cells, reach, how=np.all):
    """Which points lie in the tank's cells, with everything (np.all) or anything (np.any) `reach` around them."""
    out = []
    for s in itertools.product((-1, 1), repeat=3):
        k = np.floor((p + np.array(s) * reach + [16, 0, 16]) / 32).astype(int)
        lo, hi = np.min(list(cells), 0) - 1, np.max(list(cells), 0) + 1
        grid = np.zeros(hi - lo + 1, bool)
        for c in cells:
            grid[tuple(np.array(c) - lo)] = True
        ok = ((k >= lo) & (k <= hi)).all(1)
        hit = np.zeros(len(p), bool)
        hit[ok] = grid[tuple((k[ok] - lo).T)]
        out.append(hit)
    return how(out, axis=0)


def study(job):
    """The problems of one tank: [(what, place)]."""
    cells, seed, n = job
    shapes, rules, tex = study.data = getattr(study, 'data', None) or load()
    rng = np.random.default_rng(seed)
    cells = set(cells)
    F = build(cells, shapes, rules, rng)
    P, D = aim(cells, rng, n)
    A, U, V, N = F[:, :3], F[:, 3:6], F[:, 6:9], F[:, 9:12]
    dn = D @ N.T
    with np.errstate(divide='ignore', invalid='ignore'):
        t = ((A * N).sum(1) - P @ N.T) / dn
    uu, vv = (U * U).sum(1), (V * V).sum(1)
    s = (P @ U.T + t * (D @ U.T) - (A * U).sum(1)) / uu
    w = (P @ V.T + t * (D @ V.T) - (A * V).sum(1)) / vv
    ok = (t > 0) & (np.abs(dn) > 1e-9) & (s > -SLACK) & (s < 1 + SLACK) & (w > -SLACK) & (w < 1 + SLACK)
    two = F[:, 16] > 0
    front, back = np.where(ok & ((dn < 0) | two), t, np.inf), np.where(ok & (dn > 0) & ~two, t, np.inf)
    i, first, behind = front.argmin(1), front.min(1), back.min(1)
    r = np.arange(len(P))
    bad = [('hole', P[k] + D[k] * behind[k]) for k in np.nonzero(behind < first - 1e-4)[0]]
    for k in np.nonzero(np.isinf(first) & np.isinf(behind))[0]:
        way = P[k] + D[k] * np.arange(0, 260, 1.0)[:, None]
        q = inside(way, cells, 2.6)
        if q.any():
            bad.append(('hole right through', way[q][0]))

    def colour(ray, face):
        x = np.clip(np.stack([s[ray, face], w[ray, face]], 1), 0, 1 - 1e-6) * F[face, 14:16]
        return tex[(F[face, 13] + x[:, 1]).astype(int), (F[face, 12] + x[:, 0]).astype(int), :3].astype(float)
    second = front.copy()
    second[r, i] = np.inf
    j = second.argmin(1)
    seen = np.isfinite(first) & np.isfinite(second[r, j]) & (first <= behind)
    k = np.nonzero(seen)[0]
    close = (np.abs((N[i[k]] * N[j[k]]).sum(1)) > 0.9999) & ((second[k, j[k]] - first[k]) * np.abs(dn[k, i[k]]) < SAME)
    k = k[close]
    k = k[(np.abs(s[k, j[k]] - 0.5) < 0.499) & (np.abs(w[k, j[k]] - 0.5) < 0.499)]             # not where two faces only touch
    if len(k):
        differ = np.abs(colour(k, i[k]) - colour(k, j[k])).mean(1) > COLOUR
        bad += [('flicker', P[q] + D[q] * first[q]) for q in k[differ]]
    return sorted(cells), len(P), bad


def tanks(rng):
    """(cells, rays) of everything that is looked at."""
    eight = list(itertools.product((0, 1), repeat=3))
    for k in range(1, 256):
        yield [c for i, c in enumerate(eight) if k >> i & 1], RAYS
    box = lambda x, y, z: list(itertools.product(range(x), range(y), range(z)))
    for size in ((3, 1, 1), (1, 3, 1), (3, 3, 3), (4, 2, 3), (2, 4, 2)):
        yield box(*size), RAYS
    yield [c for c in box(3, 2, 3) if not (c[0] and c[2])], RAYS                       # L
    yield [c for c in box(3, 2, 3) if c[2] == 0 or c[0] == 1], RAYS                    # T
    yield [c for c in box(3, 3, 3) if c.count(1) >= 2], RAYS                           # a cross in all directions
    yield [c for c in box(3, 3, 2) if c[1] <= 2 - c[0]], RAYS                          # stairs
    yield [c for c in box(3, 3, 3) if c[1] <= 2 - max(c[0], c[2])], RAYS               # a stepped corner
    yield [c for c in box(3, 3, 3) if c.count(1) < 2], RAYS                            # a frame one can look through
    yield [c for c in box(3, 3, 3) if c != (1, 1, 1)], RAYS                            # a cavity
    yield [c for c in box(3, 3, 3) if c not in ((1, 1, 1), (1, 2, 1))], RAYS           # a pit
    for _ in range(36):                                                                 # random heaps
        full = rng.uniform(0.35, 0.85)
        yield [c for c in box(*rng.integers(2, 4, 3)) if rng.random() < full] or [(0, 0, 0)], RAYS


def main(argv):
    start, seed = time.time(), int(argv[0]) if argv else 1
    jobs = [(c, seed * 1000 + i, n) for i, (c, n) in enumerate(tanks(np.random.default_rng(seed)))]
    with ProcessPoolExecutor(2) as pool:
        results = list(pool.map(study, jobs, chunksize=8))
    broken = [(c, b) for c, _, b in results if b]
    for cells, b in sorted(broken, key=lambda x: len(x[0]))[:12]:
        kinds = {}
        for what, at in b:
            kinds.setdefault(what, []).append(at)
        print(f'{cells}: ' + '; '.join(f'{len(p)} x {what}, first at {np.round(p[0], 2).tolist()}' for what, p in kinds.items()))
    print(f'{len(jobs)} tanks, {sum(n for _, n, _ in results)} rays, {len(broken)} tanks with problems, {time.time() - start:.0f} s')
    return bool(broken)


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
