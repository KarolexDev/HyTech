"""Checks the written assets: every reference exists, every texture rectangle lies on its sheet, every kind has
its block, and lists our files that nothing uses. python tools/hytech/check.py [Assets.zip list as text file]"""
import glob
import json
import math
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech.base import read_png  # noqa: E402
from hytech.emit import COMMON, IDS, JAVA_API, ROOT, SERVER, PORTS, DIRS, TAGS, ports_of  # noqa: E402
from hytech.kit import face_px  # noqa: E402

bad, used, sizes = [], set(), {}
vanilla = set(l.strip() for l in open(sys.argv[1], encoding='utf-8')) if len(sys.argv) > 1 else None


def load(p):
    return json.load(open(p, encoding='utf-8'))


def exists(path, by):
    used.add(path)
    if os.path.exists(os.path.join(COMMON, path)):
        return True
    if vanilla is not None and 'Common/' + path not in vanilla:
        bad.append(f'{by}: missing {path}')
    return False


def server_ids(folder):
    out = {os.path.basename(p)[:-5] for p in glob.glob(os.path.join(SERVER, folder, '**', '*.json'), recursive=True)}
    return out | ({v.split('/')[-1][:-5] for v in vanilla if v.startswith('Server/' + folder) and v.endswith('.json')} if vanilla else set())


items, sounds, hit = server_ids('Item/Items'), server_ids('Audio/SoundEvents'), server_ids('Item/Block/Hitboxes')
hit.add('Full')  # built into the server
resources = server_ids('Item/ResourceTypes')
roots, templates = server_ids('Item/RootInteractions'), server_ids('Item/CustomConnectedBlockTemplates')
lang = open(os.path.join(SERVER, 'Languages', 'en-US', 'server.lang'), encoding='utf-8').read()
models = {}


def pair(model, texture, by):
    ok = exists(texture, by) and exists(model, by)
    exists(model, by), exists(texture, by)
    if not ok:
        return
    if texture not in sizes:
        im = read_png(os.path.join(COMMON, texture))
        sizes[texture] = im.shape[1], im.shape[0]
        if im.shape[0] % 32 or im.shape[1] % 32:
            bad.append(f'{texture}: size {im.shape[1]}x{im.shape[0]} is not a multiple of 32')
    if (model, texture) in models:
        return
    W, H = sizes[texture]
    count = 0

    def walk(n):
        nonlocal count
        count += 1
        s = n['shape']
        if s['type'] == 'box':
            z = s['settings']['size']
            for f, l in s['textureLayout'].items():
                w, h = face_px((z['x'], z['y'], z['z']), f)
                x, y = l['offset']['x'], l['offset']['y']
                if not l.get('angle') and not l['mirror']['x'] and not l['mirror']['y'] and (x < 0 or y < 0 or x + w > W or y + h > H):
                    bad.append(f'{model}: {n["name"]} {f} leaves the texture')
        for c in n.get('children', []):
            walk(c)
    for n in load(os.path.join(COMMON, model))['nodes']:
        walk(n)
    models[model, texture] = count
    if count > 255:
        bad.append(f'{model}: {count} nodes')


def names(model):
    out = set()

    def walk(n):
        out.add(n['name'])
        for c in n.get('children', []):
            walk(c)
    for n in load(os.path.join(COMMON, model))['nodes']:
        walk(n)
    return out


def climbable(bid, boxes):
    """A player must be able to climb onto a machine's outline without falling: one box, or two stacked without gap or overhang."""
    b = sorted(([c[k] for k in 'XYZ'], [d[k] for k in 'XYZ']) for c, d in ((x['Min'], x['Max']) for x in boxes))
    b.sort(key=lambda x: x[0][1])
    if len(b) == 1:
        return
    (lo, hi), (lo2, hi2) = b[0], b[-1]
    beside = lo[1] == lo2[1] and (hi[2] == lo2[2] or hi2[2] == lo[2])     # the two halves of a slope
    stacked = hi[1] == lo2[1] and all(lo[i] <= lo2[i] and hi2[i] <= hi[i] for i in (0, 2))
    if len(b) > 2 or not (beside or stacked):
        bad.append(f'{bid}: hitbox has ledges: {len(b)} boxes')


def voxels(path):
    """Boxes of a block's model without its gauges, which players read from near."""
    def walk(n, dial=False):
        dial = dial or n['name'].startswith('Dial')
        return (n['shape']['type'] != 'none' and not dial) + sum(walk(c, dial) for c in n.get('children', []))
    return sum(walk(n) for n in load(os.path.join(COMMON, path))['nodes'])


LIMITS = ((1, 24), (2, 40), (8, 60), (27, 90), (10 ** 9, 130))     # cells of a block, boxes of its model: about what Hytale's largest have
kinds, much, total = set(), [], 0
for path in sorted(glob.glob(os.path.join(SERVER, 'Item', 'Items', 'HyTech_*.json'))):
    j = load(path)
    bid = os.path.basename(path)[:-5]
    for k in ('name', 'description'):
        if f'items.{bid}.{k} = ' not in lang:
            bad.append(f'{bid}: no {k}')
    exists(j['Icon'], bid)
    if 'Model' in j:
        pair(j['Model'], j['Texture'], bid)
    for look, s in j.get('State', {}).items():
        pair(s.get('Model', j.get('Model')), s.get('Texture', j.get('Texture')), f'{bid} {look}')
    for i in j.get('Recipe', {}).get('Input', []):
        if 'ItemId' in i and i['ItemId'] not in items:
            bad.append(f'{bid}: recipe needs unknown {i["ItemId"]}')
        if 'ResourceTypeId' in i and vanilla and i['ResourceTypeId'] not in resources:
            bad.append(f'{bid}: recipe needs unknown resource {i["ResourceTypeId"]}')
    for r in j.get('Interactions', {}).values():
        if isinstance(r, str) and r not in roots and vanilla:
            bad.append(f'{bid}: unknown interaction {r}')
    bt = j.get('BlockType')
    if not bt:
        continue
    comp = bt['BlockEntity']['Components'][IDS['COMPONENT']] if 'BlockEntity' in bt else {'Kind': 'Panel'}
    kind = comp['Kind']
    kinds.add(kind)
    params = comp.get('Params', {})
    mine = os.path.join(SERVER, 'Item', 'Block', 'Hitboxes', bt['HitboxType'] + '.json')
    if bt['HitboxType'] == bid and os.path.exists(mine) and kind not in ('Valve', 'CheckValve', 'Gauge'):
        climbable(bid, load(mine)['Boxes'])
    if kind not in ('Pipe', 'Wire', 'Cable', 'Tank') and 'CustomModel' in bt:
        b = [(x['Min'], x['Max']) for x in load(mine)['Boxes']] if os.path.exists(mine) else []
        span = [max(1, math.ceil(max(q[1][k] for q in b) - 0.02) - math.floor(min(q[0][k] for q in b) + 0.02)) if b else 1 for k in 'XYZ']
        cells = span[0] * span[1] * span[2]
        boxes, most = max(voxels(p) for p in {bt['CustomModel'], *(s['CustomModel'] for s in bt.get('State', {}).get('Definitions', {}).values() if 'CustomModel' in s)}), next(v for c, v in LIMITS if cells <= c)
        total += boxes
        if boxes > most:
            much.append(f'{bid}: {boxes} boxes, {most} for {cells} cells')
    if bool(params.get('bigPort')) != (bid in ('HyTech_Generator_Large', 'HyTech_Pump_Large', 'HyTech_Electric_Pump_Large', 'HyTech_Vat_Large')) or params.get('bigPort') and params.get('size') != 2:
        bad.append(f'{bid}: large water port (bigPort, size) wrong')
    if bt['Material'] == 'Empty' and 'Support' not in bt:
        bad.append(f'{bid}: falls off without ground under it')
    if (bt['Material'] == 'Empty') != (kind in ('Wire', 'Cable', 'WallSwitch')):
        bad.append(f'{bid}: only wires, cables and wall switches can be walked through')
    if kind == 'WallSwitch' and 'North' not in bt.get('Support', {}):
        bad.append(f'{bid}: does not hang on a wall')
    if vanilla and bt['HitboxType'] not in hit:
        bad.append(f'{bid}: unknown hitbox {bt["HitboxType"]}')
    t = bt['ConnectedBlockRuleSet']['TemplateShapeAssetId']
    if t not in templates:
        bad.append(f'{bid}: unknown template {t}')
    if t.startswith('HyTech_Ports_') and t in templates:
        have = load(os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates', t + '.json'))['Shapes']['Ports']['FaceTags']
        want = ports_of(kind, params, t.endswith('_Long'))
        if have != {DIRS[f][0]: [TAGS[c] for c in cs] for f, cs in want.items()}:
            bad.append(f'{bid}: template {t} does not fit its ports')
    states = bt.get('State', {}).get('Definitions', {})
    if 'Fast' in states:        # one model and one animation for every speed, so that nothing jumps
        one = {(s.get('CustomModel', bt['CustomModel']), s.get('CustomModelAnimation', bt.get('CustomModelAnimation'))) for s in [bt, *states.values()]}
        if len(one) != 1 or bt.get('CustomModelAnimationSpeed') != 0 or any(s.get('CustomModelAnimationSpeed') != (k != 'Off') for k, s in states.items()):
            bad.append(f'{bid}: its speeds do not share one model and animation')
    for look, s in [('', bt)] + list(states.items()):
        by = f'{bid} {look}'
        model = s.get('CustomModel', bt['CustomModel'])
        pair(model, s.get('CustomModelTexture', bt['CustomModelTexture'])[0]['Texture'], by)
        if s.get('CustomModelAnimation') and exists(s['CustomModelAnimation'], by):
            for n in load(os.path.join(COMMON, s['CustomModelAnimation']))['nodeAnimations']:
                if n not in names(model):
                    bad.append(f'{by}: animation moves unknown node {n}')
        if vanilla and s.get('HitboxType', 'Full') not in hit:
            bad.append(f'{by}: unknown hitbox {s["HitboxType"]}')
        for k in ('AmbientSoundEventId', 'InteractionSoundEventId'):
            if s.get(k) and s[k] not in sounds:
                bad.append(f'{by}: unknown sound {s[k]}')
    for v in bt['ConnectedBlockRuleSet']['TemplateShapeBlockPatterns'].values():
        for b in v.split(','):
            m = re.fullmatch(r'\*' + bid + r'_State_Definitions_(\w+)', b)
            if b != bid and not (m and m.group(1) in states):
                bad.append(f'{bid}: template names unknown {b}')

src = open(os.path.join(JAVA_API, 'ElementKind.java'), encoding='utf-8').read()
for kid, block in re.findall(r'^ {4}[A-Z_]+\("(\w+)", Domain\.\w+, Ids\.(\w+)', src, re.M):
    if IDS[block] not in items:
        bad.append(f'kind {kid}: no block {IDS[block]}')
for p in glob.glob(os.path.join(SERVER, 'BlockTypeList', 'HyTech_*.json')):
    for b in load(p)['Blocks']:
        if b.lstrip('*').split('_State_')[0] not in items:
            bad.append(f'{os.path.basename(p)}: unknown {b}')

for p in glob.glob(os.path.join(SERVER, 'Entity', 'Effects', 'HyTech', '*.json')):
    for a in load(p).get('ModelAttachments', []):
        pair(a['Model'], a['Texture'], os.path.basename(p))
for p in glob.glob(os.path.join(SERVER, 'Models', 'HyTech', '*.json')):
    pair(load(p)['Model'], load(p)['Texture'], os.path.basename(p))
for b, faces in load(os.path.join(ROOT, 'src', 'main', 'resources', 'hytech', 'dials.json')).items():
    for m in {f['model'] for f in faces}:
        if not os.path.exists(os.path.join(SERVER, 'Models', 'HyTech', m + '.json')):
            bad.append(f'{b}: its needle, lamp or fitting {m} is not written')
for p in glob.glob(os.path.join(SERVER, 'Entity', 'Beams', 'HyTech_*.json')):
    if not exists(load(p)['TexturePath'], os.path.basename(p)):
        bad.append(f'{os.path.basename(p)}: no texture')

unused = []
for d in ('Blocks/HyTech', 'Items/HyTech', 'Icons/ItemsGenerated'):
    for p in glob.glob(os.path.join(COMMON, d, '**', '*.*'), recursive=True):
        r = os.path.relpath(p, COMMON).replace(os.sep, '/')
        if r not in used and 'Debug_' not in r:
            unused.append(r)
have = {t for p in glob.glob(os.path.join(SERVER, 'Item', 'Items', '*.json')) for t in re.findall(r'"TemplateShapeAssetId": "(\w+)"', open(p, encoding='utf-8').read())}
unused += ['template ' + t for t in templates if t.startswith('HyTech_') and t not in have]
print('\n'.join(bad))
print('\n'.join('unused ' + u for u in unused))
print('\n'.join('too many boxes ' + m for m in much))
print(f'{total} boxes in all machines, {len(much)} machines over their limit')
print(f'{len(models)} models, {len(sizes)} textures, {len(kinds)} kinds, {len(bad)} problems, {len(unused)} unused files')
sys.exit(bool(bad))
