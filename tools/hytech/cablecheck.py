"""Checks the written wires and cables: python tools/hytech/cablecheck.py. Exit code 1 if something is wrong.

1. no hole: rays from all sides never enter a box where its face is missing, and there is no crack beside an edge (gaps.py);
2. hitbox: every shape has its own, and the model lies inside it (pins, collars and joints of cables may reach out by 1);
3. ends: every opening ends at the cell's face;
4. colours: every pin at a cable's end lies on the pin of the same colour of the device socket it touches, in all four
   rotations, on every device face for cables with as many conductors;
5. phases: blocks with another number of phases share no face tag and no block type list."""
import glob
import json
import os
import re
import sys
from concurrent.futures import ProcessPoolExecutor

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech.base import read_png  # noqa: E402
from hytech.emit import COMMON, DIRS, IDS, OPEN, SERVER, SHAPES, shape_state  # noqa: E402
from hytech import gaps  # noqa: E402
from hytech.gaps import CELL, FACES, Shape, study, texel  # noqa: E402
from hytech.paint import RAMP_RGB  # noqa: E402
from hytech.parts import FACE, OPP, PINS, WIRE  # noqa: E402

VEC = {k: np.array(v, float) for k, (_, v) in DIRS.items()}
COLOURS = {k: RAMP_RGB[r][4] / np.linalg.norm(RAMP_RGB[r][4]) for k, r in WIRE.items() if k in ('L1', 'L2', 'L3', 'N')}


def load(*p):
    return json.load(open(os.path.join(*p), encoding='utf-8'))


def turn(k):
    """k quarter turns about the vertical axis."""
    return np.linalg.matrix_power(np.array([[0, 0, 1], [0, 1, 0], [-1, 0, 0]], float), k % 4)


def seen(shape, img, points, d):
    """The colours of the surface at world points on the cell's face d, looking at it from outside."""
    _, box, face, st, ok = shape.hit(points + VEC[d] * 4, np.tile(-VEC[d], (len(points), 1)))
    return texel(img, shape.pixel(box, face, st))[:, :3], ok


def name(rgb):
    """The conductor whose colour this is, or None for dark and grey pixels."""
    if rgb.max() < 60 or rgb.max() - rgb.min() < 40:
        return None
    q = rgb / np.linalg.norm(rgb)
    return max(COLOURS, key=lambda k: q @ COLOURS[k])


def grid(d):
    """The centres of the inner 6 x 6 pixels of a socket (all its pins) on the cell's face d."""
    a, b = [np.eye(3)[i] for i in range(3) if abs(VEC[d][i]) < 0.5]
    return np.array([CELL + VEC[d] * 16 + a * (i - 2.5) + b * (j - 2.5) for i in range(6) for j in range(6)])


def look(bt, state=None):
    s = {**bt, **(bt['State']['Definitions'][state] if state else {})}
    return s['CustomModel'], s['CustomModelTexture'][0]['Texture'], s['HitboxType']


def holes(job):
    gaps.DIRECTIONS = 80  # rays enough for these simple shapes
    return study(job)


def main():
    bad, jobs, ends = [], {}, {}
    items = {os.path.basename(p)[:-5]: load(p)['BlockType'] for p in glob.glob(os.path.join(SERVER, 'Item', 'Items', 'HyTech_*.json')) if 'BlockType' in load(p)}
    comp = lambda bt: bt.get('BlockEntity', {'Components': {IDS['COMPONENT']: {'Kind': 'Panel'}}})['Components'][IDS['COMPONENT']]
    chains = {k: b for k, b in items.items() if comp(b)['Kind'] in ('Wire', 'Cable')}
    for bid, bt in sorted(chains.items()):
        for s in SHAPES:
            model, tex, hit = look(bt, None if s == 'Disconnected' else shape_state(s))
            jobs.setdefault(model, (set(), s, hit, comp(bt)))[0].add(tex)
    # ------------------------------------------------------------ 1. holes, 2. hitboxes, 3. ends
    todo = [(os.path.join(COMMON, m), [os.path.join(COMMON, sorted(j[0])[0])], 0) for m, j in jobs.items()]
    with ProcessPoolExecutor(3) as pool:
        studied = list(pool.map(holes, todo))
    for (model, (texs, s, hit, c)), (path, _, _), (_, problems, _) in zip(jobs.items(), todo, studied):
        for what, where, _ in problems:
            if what.startswith(('see through', 'slit', 'transparent')):
                bad.append(f'{model}: {what} {where}')
        shape = Shape(path)
        half = np.einsum('nij,nj->ni', np.abs(shape.R), shape.size) / 2
        lo, hi = shape.T - half, shape.T + half
        boxes = [[np.array([b[k][a] for a in 'XYZ']) * 32 - (16, 0, 16) for k in ('Min', 'Max')] for b in load(SERVER, 'Item', 'Block', 'Hitboxes', hit + '.json')['Boxes']]
        if not hit.endswith('_' + s):
            bad.append(f'{model}: hitbox {hit} is not of this shape')
        tight = 0.02 if c['Kind'] == 'Wire' else 1.0
        for i in range(len(lo)):
            if s != 'Disconnected' and not any((lo[i] >= a - tight).all() and (hi[i] <= b + tight).all() for a, b in boxes) and not shape.label[i].startswith(('Elbow', 'Pin', 'Core')):
                bad.append(f'{model}: {shape.label[i]} lies outside the hitbox')
        for d in 'WENSUD':
            k = int(np.argmax(np.abs(VEC[d])))
            reach = max((h if VEC[d][k] > 0 else -l)[k] - VEC[d][k] * CELL[k] for l, h in zip(lo, hi))
            opens = s != 'Disconnected' and d in OPEN[s]
            if opens and abs(reach - 16) > 0.02 or not opens and reach > 15:
                bad.append(f'{model}: reaches to {reach:.2f} on side {d}')
    # ------------------------------------------------------------ 4. colours
    pictures = {}

    def picture(t):
        return pictures.setdefault(t, read_png(os.path.join(COMMON, t))) if t not in pictures else pictures[t]
    for model, (texs, s, _, c) in jobs.items():
        if c['Kind'] == 'Cable':
            n = int(c.get('Params', {}).get('phases', 1)) + 1
            shape = Shape(os.path.join(COMMON, model))
            for t in texs:
                for d in '' if s == 'Disconnected' else OPEN[s]:
                    rgb, _ = seen(shape, picture(t), grid(d), d)
                    ends.setdefault((n, d), {}).setdefault(tuple(name(x) for x in rgb), []).append(f'{os.path.basename(model)} {os.path.basename(t)}')
    devices = {}
    for bid, bt in sorted(items.items()):
        if bid in chains:
            continue
        model, tex, _ = look(bt)
        shape = Shape(os.path.join(COMMON, model))
        for i, label in enumerate(shape.label):
            m = re.fullmatch(r'Socket_([WENSUD])(_\d+)?', label)
            if not m:
                continue
            d = m.group(1)
            centre = shape.T[i] + VEC[d] * shape.size[i] / 2
            rgb, _ = seen(shape, picture(tex), grid(d) - CELL - VEC[d] * 16 + centre, d)
            cols = [name(x) for x in rgb]
            size = {2: 4, 3: 1, 4: 1}.get(len({x for x in cols if x}), 0)
            for k in {x for x in cols if x}:
                if cols.count(k) != size:
                    bad.append(f'{bid}: {cols.count(k)} pixels of pin {k} on side {d}')
            devices.setdefault((len({x for x in cols if x}), d), []).append((bid, cols))
    pairs = level = skipped = 0
    for (n, d), socks in devices.items():
        for bid, cols in socks:
            for k in range(4):                       # the device turned by k quarter turns
                R = turn(k)
                world = next(e for e, v in VEC.items() if v @ (R @ VEC[d]) > 0.9)
                if world in 'UD' and k:
                    skipped += 1                     # the cable below or above does not turn along
                    continue
                spots = {tuple(np.round((R @ (p - CELL - VEC[d] * 16)), 2)): x for p, x in zip(grid(d), cols)}
                for c in (range(4) if world not in 'UD' else [0]):   # any shape, turned by c, whose opening faces it
                    Q = turn(c)
                    own = next(e for e, v in VEC.items() if (Q @ v) @ VEC[OPP[world]] > 0.9)
                    for pins, who in ends.get((n, own), {}).items():   # ends that look alike count together
                        mine = {tuple(np.round((Q @ (p - CELL - VEC[own] * 16)), 2)): x for p, x in zip(grid(own), pins)}
                        pairs += len(who)
                        level += len(who) * (world not in 'UD')
                        # the one phase of a 1-phase cable is red, whichever phase the device puts on it
                        wrong = [q for q in spots if spots[q] != mine[q] and not (n == 2 and spots[q] in ('L2', 'L3') and mine[q] == 'L1')]
                        if wrong:
                            bad.append(f'{bid} side {d} turned {k}: {spots[wrong[0]]} meets {mine[wrong[0]]} of {who[0]} and {len(who) - 1} more')
    # ------------------------------------------------------------ 5. phases
    tags = {}
    for bid, bt in chains.items():
        c = comp(bt)
        if c['Kind'] != 'Cable':
            continue
        n = int(c.get('Params', {}).get('phases', 1))
        t = load(SERVER, 'Item', 'CustomConnectedBlockTemplates', bid + '_Template.json')
        offer = {x for v in t['Shapes'].values() for l in v['FaceTags'].values() for x in l}
        joins = {x for v in t['Shapes'].values() for p in v.get('PatternsToMatchAnyOf', []) for r in p['RulesToMatch'] for l in r.get('FaceTags', {}).values() for x in l}
        blocks = {b.lstrip('*').split('_State_')[0] for b in load(SERVER, 'BlockTypeList', bid + '_Joins.json')['Blocks']}
        tags[bid] = n, offer, joins, blocks
    for a, (n, offer, _, _) in tags.items():
        for b, (k, _, joins, blocks) in tags.items():
            meet = bool(offer & joins), a in blocks
            if n != k and any(meet) or n == k and len(set(meet)) > 1:
                bad.append(f'{b} ({k} phases) and {a} ({n} phases): tag joins {meet[0]}, list joins {meet[1]}')
    for b in bad:
        print(b)
    print(f'{len(jobs)} models, {len(chains)} blocks; {pairs} pairs of a socket and a cable end compared ({level} level, '
          f'{pairs - level} up or down; {skipped} turned sockets on top or below cannot match); {len(tags)} cables\' tags; {len(bad)} problems')
    return bool(bad)


if __name__ == '__main__':
    sys.exit(main())
