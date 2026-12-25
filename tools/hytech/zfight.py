"""Finds faces that would flicker: two faces in the same plane (closer than EPS), seen from the same side, overlapping
and not hidden inside something else.

    python tools/hytech/zfight.py [part of a block id ...]

Checks every written model of our items and blocks, in their rest pose and, for turning parts, in a turned one, then the
joints of typical neighbours. Rotated boxes count too. kit.Model.settle uses the same search while the models are built."""
import glob
import json
import os
import sys
from concurrent.futures import ProcessPoolExecutor

import numpy as np

if __package__:
    from .base import qmat, quat, read_png
else:
    sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    from hytech.base import qmat, quat, read_png

EPS = 0.03         # model units; 1/32 of that is the distance in blocks
AREA = 0.15        # smaller overlaps can't be seen
ORDER = ('front', 'back', 'right', 'left', 'top', 'bottom')
NORMAL = np.array([(0, 0, 1), (0, 0, -1), (1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0)], float)
RIGHT = np.array([(1, 0, 0), (-1, 0, 0), (0, 0, -1), (0, 0, 1), (1, 0, 0), (1, 0, 0)], float)
DOWN = np.array([(0, -1, 0), (0, -1, 0), (0, -1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)], float)


def clip(poly, corners):
    """The part of a polygon inside a convex one (both lists of 2D points)."""
    turn = np.sign(sum(a[0] * b[1] - a[1] * b[0] for a, b in zip(corners, corners[1:] + corners[:1])))
    for a, b in zip(corners, corners[1:] + corners[:1]):
        side = [turn * ((b[0] - a[0]) * (p[1] - a[1]) - (b[1] - a[1]) * (p[0] - a[0])) for p in poly]
        out = []
        for i, p in enumerate(poly):
            q, s, t = poly[i - 1], side[i - 1], side[i]
            if (s < 0) != (t < 0):
                k = s / (s - t)
                out.append((q[0] + (p[0] - q[0]) * k, q[1] + (p[1] - q[1]) * k))
            if t >= 0:
                out.append(p)
        poly = out
        if len(poly) < 3:
            return []
    return poly


def fights(boxes, solid=None):
    """boxes: [(half size, rotation matrix, centre, faces drawn, two-sided)]. solid(box, face, u, v): is the texture opaque
    there (u, v in 0..1)? Returns [(box, face, box, face, area)]."""
    if not boxes:
        return []
    half, R, T = (np.array([b[i] for b in boxes], float) for i in range(3))
    own, face, flip = [], [], []
    for i, b in enumerate(boxes):
        for f in b[3]:
            for s in (1, -1) if b[4] else (1,):
                own.append(i), face.append(ORDER.index(f)), flip.append(s)
    own, face, flip = np.array(own, int), np.array(face, int), np.array(flip, float)
    if not len(own):
        return []
    n = np.einsum('kij,kj->ki', R[own], NORMAL[face])
    c = T[own] + n * np.abs(half[own] * NORMAL[face]).sum(1)[:, None]
    hu, hv = np.abs(half[own] * RIGHT[face]).sum(1), np.abs(half[own] * DOWN[face]).sum(1)
    u, v = np.einsum('kij,kj->ki', R[own], RIGHT[face]), np.einsum('kij,kj->ki', R[own], DOWN[face])
    n = n * flip[:, None]
    d, reach = (n * c).sum(1), np.hypot(hu, hv)
    solids = np.array([len(b[3]) >= 3 for b in boxes])
    found = []
    for i in range(len(own)):
        j = np.nonzero((np.abs(d[i + 1:] - d[i]) < EPS + 0.4) & (n[i + 1:] @ n[i] > 1 - 1e-5) & (own[i + 1:] != own[i]))[0] + i + 1
        for j in j[((c[j] - c[i]) ** 2).sum(1) < (reach[j] + reach[i]) ** 2]:
            me = [(hu[i] * a, hv[i] * b) for a, b in ((-1, -1), (1, -1), (1, 1), (-1, 1))]
            other = [c[j] - c[i] + u[j] * hu[j] * a + v[j] * hv[j] * b for a, b in ((-1, -1), (1, -1), (1, 1), (-1, 1))]
            poly = clip([(p @ u[i], p @ v[i]) for p in other], me)
            if len(poly) < 3:
                continue
            area = abs(sum(p[0] * q[1] - p[1] * q[0] for p, q in zip(poly, poly[1:] + poly[:1]))) / 2
            mid = np.mean(poly, 0)
            spots = np.array([mid] + [mid + (np.array(p) - mid) * k for p in poly for k in (0.5, 0.93)])
            at = c[i] + spots[:, :1] * u[i] + spots[:, 1:] * v[i]
            if area < AREA or abs((at[0] - c[j]) @ n[i]) >= EPS:
                continue
            free = np.ones(len(at), bool)
            for k in np.nonzero(solids)[0]:
                q = np.abs((at + n[i] * 0.06 - T[k]) @ R[k]) - half[k]
                free &= q.max(1) > -1e-6
            if solid is not None:
                for k in (i, j):
                    w = at - c[k]
                    free &= [solid(own[k], ORDER[face[k]], a, b) for a, b in zip((w @ u[k] / hu[k] + 1) / 2, (w @ v[k] / hv[k] + 1) / 2)]
            if free.any():
                found.append((own[i], ORDER[face[i]], own[j], ORDER[face[j]], area))
    return found


# ==================================================================== written models
def load(model, texture, root, turn=None, at=(0, 0, 0), yaw=0):
    """The boxes of a .blockymodel for fights(), their names, and the test for holes. turn: {node: quaternion}."""
    boxes, names, lay = [], [], []
    img = read_png(os.path.join(root, texture)) if texture else None
    alpha = img[..., 3] if img is not None and (img[..., 3] == 0).any() else None

    def walk(node, R, T):
        o, p, s = node['orientation'], node['position'], node['shape']
        q = qmat((o['x'], o['y'], o['z'], o['w']))
        if turn and node['name'] in turn:
            q = q @ qmat(turn[node['name']])
        R, T = R @ q, T + R @ np.array([p[k] for k in 'xyz'], float)
        off = np.array([s['offset'][k] for k in 'xyz'], float)
        if s['type'] == 'box' and s.get('visible', True):
            half = np.array([s['settings']['size'][k] * abs(s.get('stretch', {}).get(k, 1)) for k in 'xyz']) / 2
            boxes.append((half, R, T + R @ off, list(s['textureLayout']), s.get('doubleSided', False)))
            names.append(node['name']), lay.append((s['settings']['size'], s['textureLayout']))
        for c in node.get('children', []):
            walk(c, R, T + R @ off)
    for node in json.load(open(os.path.join(root, model), encoding='utf-8'))['nodes']:
        walk(node, qmat(quat('y', 90 * yaw)), np.array(at, float) * 32)

    def solid(box, face, u, v):
        size, layout = lay[box]
        l = layout[face]
        if alpha is None or l.get('angle') or l['mirror']['x'] or l['mirror']['y']:
            return True
        w, h = {'front': 'xy', 'back': 'xy', 'right': 'zy', 'left': 'zy', 'top': 'xz', 'bottom': 'xz'}[face]
        x, y = int(l['offset']['x'] + min(u, 0.999) * size[w]), int(l['offset']['y'] + min(v, 0.999) * size[h])
        return bool(alpha[min(max(y, 0), alpha.shape[0] - 1), min(max(x, 0), alpha.shape[1] - 1)])
    return boxes, names, solid


def poses(anim, root):
    """The rest pose, and one a little into the animation."""
    out = [None]
    if anim:
        nodes = json.load(open(os.path.join(root, anim), encoding='utf-8'))['nodeAnimations']
        q = {k: tuple(v['orientation'][1]['delta'][a] for a in 'xyzw') for k, v in nodes.items() if len(v.get('orientation', [])) > 1}
        if q:
            out.append(q)
    return out


def one(job):
    """The report lines of a model or of several models side by side: (name, [(model, texture, animation, cell, yaw)])."""
    name, parts, root = job
    out = []
    for pose in range(2 if len(parts) == 1 and parts[0][2] else 1):
        boxes, names, tests, owner = [], [], [], []
        for i, (model, texture, anim, at, yaw) in enumerate(parts):
            turns = poses(anim, root)
            if pose >= len(turns):
                return out
            b, n, solid = load(model, texture, root, turns[pose], at, yaw)
            tests += [(solid, k) for k in range(len(b))]
            boxes += b
            names += n
            owner += [i] * len(b)
        for a, fa, b, fb, area in fights(boxes, lambda k, f, u, v: tests[k][0](tests[k][1], f, u, v)):
            if len(parts) == 1 or owner[a] != owner[b]:
                line = f'{name}: {names[a]} {fa} and {names[b]} {fb}, {area:.1f} square units'
                if line not in out:
                    out.append(line)
    return out


def written(res):
    """{block or item id: {look: (model, texture, animation)}}"""
    out = {}
    for p in sorted(glob.glob(os.path.join(res, 'Server', 'Item', 'Items', 'HyTech_*.json'))):
        j, looks = json.load(open(p, encoding='utf-8')), {}
        if 'Model' in j:
            looks['item'] = (j['Model'], j['Texture'], None)
        bt = j.get('BlockType')
        if bt:
            for k, s in [('', bt)] + list(bt.get('State', {}).get('Definitions', {}).items()):
                looks[k] = (s.get('CustomModel', bt['CustomModel']), s.get('CustomModelTexture', bt['CustomModelTexture'])[0]['Texture'], s.get('CustomModelAnimation'))
        out[os.path.basename(p)[:-5]] = looks
    return out


# block A, look, block B, look, cell of B, quarter turns of B: joints as players build them
NEIGHBOURS = [
    ('HyTech_Pipe', 'Iflat', 'HyTech_Pipe', 'Iflat', (1, 0, 0), 0), ('HyTech_Pipe', 'Ivert', 'HyTech_Pipe', 'Ivert', (0, 1, 0), 0),
    ('HyTech_Pipe', 'Iflat', 'HyTech_Pump', '', (1, 0, 0), 0), ('HyTech_Pipe', 'Iflat', 'HyTech_Generator', '', (1, 0, 0), 0),
    ('HyTech_Pipe', 'Iflat', 'HyTech_Valve', '', (1, 0, 0), 0), ('HyTech_Pipe', 'Iflat', 'HyTech_Vat_Small', '', (1, 0, 0), 0),
    ('HyTech_Pipe', 'Iflat', 'HyTech_Pipe_Large', 'Iflat', (1, 0, 0), 0), ('HyTech_Pipe_Thin', 'Iflat', 'HyTech_Pipe', 'Iflat', (1, 0, 0), 0),
    ('HyTech_Pipe_Large', 'Iflat', 'HyTech_Pump_Large', '', (1, 0, 0), 0), ('HyTech_Pipe_Large', 'Iflat', 'HyTech_Vat_Large', 'Fill3', (1, 0, -1), 0),
    ('HyTech_Pipe_Large', 'Iflat', 'HyTech_Generator_Large', '', (1, 0, -1), 0), ('HyTech_Pipe_Thin', 'Iflat', 'HyTech_Pipe_Large', 'Iflat', (1, 0, 0), 0),
    ('HyTech_Cable', 'Iflat', 'HyTech_Cable', 'Iflat', (1, 0, 0), 0), ('HyTech_Cable_3P', 'Iflat', 'HyTech_Cable_3P', 'Iflat', (1, 0, 0), 0),
    ('HyTech_Cable', 'Iflat', 'HyTech_Breaker', '', (1, 0, 0), 0), ('HyTech_Cable_3P', 'Iflat', 'HyTech_Transformer_3P', '', (1, 0, 0), 0),
    ('HyTech_Wire', 'Iflat', 'HyTech_Battery', '', (1, 0, 0), 0), ('HyTech_Wire', 'Iflat', 'HyTech_Wire', 'Iflat', (1, 0, 0), 0),
    ('HyTech_Battery', '', 'HyTech_Battery', '', (1, 0, 0), 0), ('HyTech_Battery_Large', '', 'HyTech_Battery_Large', '', (2, 0, 0), 0),
    ('HyTech_Battery_Large', '', 'HyTech_Battery_Large', '', (0, 2, 0), 0), ('HyTech_Vat_Medium', '', 'HyTech_Vat_Medium', '', (2, 0, 0), 0),
    ('HyTech_Vat_Small', '', 'HyTech_Vat_Small', '', (0, 1, 0), 0), ('HyTech_Solar_Panel', '', 'HyTech_Solar_Panel', '', (1, 0, 0), 0),
    ('HyTech_Solar_Panel_Roof', '', 'HyTech_Solar_Panel_Roof', '', (0, 1, -1), 0), ('HyTech_Solar_Panel_Roof', '', 'HyTech_Solar_Panel_Roof', '', (1, 0, 0), 0),
    ('HyTech_Tank', '', 'HyTech_Tank', '', (1, 0, 0), 0), ('HyTech_Boiler', '', 'HyTech_Boiler', '', (1, 0, 0), 0)]


def main(argv):
    res = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), 'src', 'main', 'resources')
    root, items = os.path.join(res, 'Common'), written(res)
    jobs, seen = [], set()
    for id, looks in items.items():
        if argv and not any(a in id for a in argv):
            continue
        for k, x in looks.items():
            key = (x[0], x[2], x[1] if 'uptured' in id else '')
            if key not in seen:
                seen.add(key)
                jobs.append((f'{id} {k}'.strip(), [(*x, (0, 0, 0), 0)], root))
    for a, la, b, lb, at, yaw in NEIGHBOURS:
        if a in items and b in items and la in items[a] and lb in items[b] and (not argv or any(x in a + ' ' + b for x in argv)):
            jobs.append((f'{a} {la} + {b} {lb}', [(*items[a][la], (0, 0, 0), 0), (*items[b][lb], at, yaw)], root))
    with ProcessPoolExecutor(4) as pool:
        bad = [line for lines in pool.map(one, jobs, chunksize=8) for line in lines]
    print('\n'.join(bad))
    print(f'{len(jobs)} models and joints, {len(bad)} pairs of faces that flicker')
    return bool(bad)


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
