"""Specs -> item JSON, hitboxes, connection templates, language, icons, previews. See build.py for the driver."""
import json
import os
import re
import shutil

import numpy as np

from .base import read_png, write_png, write_json, write_text
from .kit import COMMON, SERVER, ROOT, Model, render, contact_sheet

JAVA_API = os.path.join(ROOT, 'src', 'main', 'java', 'com', 'karolex', 'hytech', 'grid', 'api')
IDS = dict(re.findall(r'public static final String (\w+) = "([^"]*)";',
                      open(os.path.join(JAVA_API, 'Ids.java'), encoding='utf-8').read()))
DIRS = {'W': ('West', (-1, 0, 0)), 'E': ('East', (1, 0, 0)), 'N': ('North', (0, 0, -1)), 'S': ('South', (0, 0, 1)),
        'U': ('Up', (0, 1, 0)), 'D': ('Down', (0, -1, 0))}
OPPOSITE = {'W': 'E', 'E': 'W', 'N': 'S', 'S': 'N', 'U': 'D', 'D': 'U'}
TAGS = {'water': 'PipeConnection', 'wire': 'WireConnection', 'cable': 'CableConnection'}
# kind id -> ports in the model's frame, as in PortLayout.java: 'side letters:conductor' (check.py compares them)
_LOAD = 'WE:wire N:cable'              # two poles: a wire on each, or one cable with both on the back
_SERIES = 'WE:wire+cable'              # in the line: wire or cable on both ends
PORTS = {
    'Valve': 'WE:water', 'Pump': 'WE:water', 'CheckValve': 'WE:water', 'Gauge': 'WE:water',
    'Spring': 'WENSUD:water', 'Vat': 'WENSUD:water', 'Reservoir': 'WENSUD:water',
    'Drain': 'WENSU:water', 'FlowSource': 'WENSU:water', 'PressureSource': 'WENSU:water',
    'Generator': 'WE:water NSU:cable', 'ElectricPump': 'WE:water NSU:cable',
    'Switch': _SERIES, 'Breaker': _SERIES, 'Fuse': _SERIES, 'Diode': 'WE:wire',
    'FloatSwitch': 'WE:wire D:water', 'Splitter': 'W:cable NS:wire', 'Rectifier': 'WE:cable', 'Rcd': 'WE:cable',
    'Transformer': 'WE:cable', 'Inverter': 'WE:cable', 'WindTurbine': 'WENS:cable', 'CombustionGenerator': 'WENS:cable',
    'WaterWheel': 'NS:cable', 'Ground': 'WENSU:wire', 'Relay': 'WENS:wire',
    'Bulb': 'WE:wire N:cable D:wire+cable', 'Boiler': 'WE:water', 'WallSwitch': '', 'Panel': '', 'Oscilloscope': 'N:cable', 'Instrument': 'N:cable', 'WaterInstrument': 'N:water', 'Distributor': 'WENSU:cable', 'Pole': 'WENS:cable',
}  # every other device: _LOAD
SPECS = []

# recipe inputs
IRON, COPPER, GOLD, SILVER = 'Ingredient_Bar_Iron', 'Ingredient_Bar_Copper', 'Ingredient_Bar_Gold', 'Ingredient_Bar_Silver'
BRONZE = 'Ingredient_Bar_Bronze'
PLANKS, ROCK = 'Wood_Planks', 'Rock'  # resource types
SAP, FIBRE, CHARCOAL, LEATHER = 'Ingredient_Tree_Sap', 'Ingredient_Fibre', 'Ingredient_Charcoal', 'Ingredient_Leather_Light'
COIL, MAGNET, CELL, PARTS, CIRCUIT = ('HyTech_Copper_Coil', 'HyTech_Magnet', 'HyTech_Solar_Cell', 'HyTech_Machine_Parts',
                                      'HyTech_Circuit')  # ours, from items.py


def recipe(inputs, out=1):
    if not inputs:
        return None
    r = {'TimeSeconds': 1,
         'Input': [{'ResourceTypeId' if i in (PLANKS, ROCK) else 'ItemId': i, 'Quantity': q} for i, q in inputs],
         'BenchRequirement': [{'Id': 'Workbench', 'Type': 'Crafting', 'Categories': ['Workbench_Tinkering']}]}
    if out != 1:
        r['OutputQuantity'] = out
    return r


def device(id, kind, name, desc, models, recipe, out=1, size=(1, 1, 1), boxes=None, params=None, looks=None,
           heavy=False, category=None, icon=None, group='Metal', yaw=0, block=None):
    """A block that is one device.

    id        block id (Ids.java, or a variant's own id); kind = ElementKind's id string, e.g. 'Battery'.
    models    a Model, or {look name: Model} with exactly the kind's looks in ElementKind.java (first = base state).
    recipe    [(ingredient, quantity)...]; out = how many it makes.
    size      cells (x, y, z) the block covers from its origin to east, up and SOUTH (+x, +y, +z). The model of
              a block 2 cells long in x spans x in [-16, 48].
    boxes     hitboxes ((x0, y0, z0), (x1, y1, z1)) in MODEL units; default: the full cells. Their hull decides
              the cells the block covers, so it must reach into every cell of `size` and not beyond.
    params    overrides of the kind's default params (variants).
    looks     {look: {'anim': Animation or None, 'speed': 1.0, 'loop': True, 'sound': sound event id, 'light': '#rgb'}}, all optional.
              Light: each hex digit 0..15 is the level of red, green, blue.
    icon      the look to draw as icon (default: the most lively, i.e. the last not in Burnt/Blown).
    block     more fields for the BlockType, e.g. how a wall-mounted block is placed."""
    for m in models.values() if isinstance(models, dict) else [models]:
        m.sheet.settled = True
    SPECS.append(dict(type='device', id=id, kind=kind, name=name, desc=desc, models=models, recipe=recipe, out=out,
                      size=size, boxes=boxes, params=params or {}, looks=looks or {}, heavy=heavy,
                      category=category, icon=icon, group=group, yaw=yaw, block=block or {}))


def chain(id, kind, name, desc, shapes, texture, recipe, out=1, params=None, tag=None, joins=None, family=None, box=None,
          heavy=False, category=None, icon='IFlat', group='Metal', torn=None):
    """A pipe, wire or cable: `shapes` maps each connected shape (SHAPES) to a Model or a model path (relative to
    Common); texture is a Sheet or a path. tag: the face tag this block offers; joins: the face tags it joins
    (devices offer TAGS[...]); family: ids of all chain blocks it joins, itself included. box: half the
    thickness of the hitbox in model units: every shape gets boxes along its open directions. torn: (shapes, texture)
    of the pipe torn open: also makes the ruptured block (id + '_Ruptured', no recipe). Put the ruptured ids into
    `family` too. A straight shape may have further looks, see FLANGED: 'IFlatA' and so on in `shapes`."""
    SPECS.append(dict(type='chain', id=id, kind=kind, name=name, desc=desc, shapes=shapes, texture=texture, recipe=recipe,
                      out=out, params=params or {}, tag=tag, joins=joins, family=family, box=box, heavy=heavy,
                      category=category, icon=icon, group=group))
    if torn:
        SPECS.append({**SPECS[-1], 'id': id + '_Ruptured', 'name': 'Ruptured ' + name, 'shapes': torn[0], 'texture': torn[1], 'recipe': None,
                      'desc': 'Torn open by too much pressure: water pours out. Use a wrench to mend it.',
                      'params': {**(params or {}), 'ruptured': 1.0}, 'drop': id})


def shape_boxes(shape, h):
    """The hitboxes of a connected shape: one box per axis with an opening, else a cube; h = half the thickness."""
    lo, hi = {a: -h for a in 'xyz'}, {a: h for a in 'xyz'}
    out, op = [], '' if shape == 'Disconnected' else OPEN[shape]  # a lone block offers all sides, but reaches to none
    for a, (neg, pos) in {'x': 'WE', 'y': 'DU', 'z': 'NS'}.items():
        if neg in op or pos in op:
            l, u = dict(lo), dict(hi)
            l[a], u[a] = (-16 if neg in op else -h), (16 if pos in op else h)
            out.append((l, u))
    out = out or [(lo, hi)]
    return [((l['x'], l['y'] + 16, l['z']), (u['x'], u['y'] + 16, u['z'])) for l, u in out]


def chain_hitbox(shape, h):
    """The hitbox asset of a connected shape: all chains of the same thickness share one set."""
    return f'HyTech_Chain_{h:g}_{shape}'.replace('.', 'p')


def item(id, name, desc, model, recipe, out=1, secondary=None, stack=100, tool=False, extra=None):
    """A held item or ingredient; `extra` is merged into the item JSON."""
    model.sheet.settled = True
    SPECS.append(dict(type='item', id=id, name=name, desc=desc, model=model, recipe=recipe, out=out,
                      secondary=secondary, stack=stack, tool=tool, extra=extra or {}))


class Animation:
    """A .blockyanim (see kit.spin, sway, bob); path relative to Common."""

    def __init__(self, path, data):
        self.path, self.data = path, data


# ==================================================================== connected shapes
PIPE_TEMPLATE = json.load(open(os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates', 'PipeConnectedBlockTemplate.json'),
                               encoding='utf-8'))
SHAPES = list(PIPE_TEMPLATE['Shapes'])  # Disconnected, StubUp, ..., in matching order
# directions each shape opens to, in its unrotated frame
OPEN = {s: ''.join(k for k, (n, _) in DIRS.items() if n in PIPE_TEMPLATE['Shapes'][s]['FaceTags']) for s in SHAPES}


# further looks of the straight shapes, the same shape for the templates: a flange only at the low end of the model's axis
# (west or bottom), only at the high end, at none
FLANGED = {'IFlat': 'ABN', 'IVert': 'ABN'}


def shape_state(shape):
    if shape[:-1] in FLANGED:
        return shape_state(shape[:-1]) + shape[-1]
    return 'XT' + shape[2:].lower() if shape.startswith('XT') else shape[0] + shape[1:].lower()


def variants(id, shapes=SHAPES):
    return [id] + [f'*{id}_State_Definitions_{shape_state(s)}' for s in shapes if s != 'Disconnected']


def chain_template(offer, joins, blocklist):
    """The pipe template with other tags. Every rule also matches the blocks of the family whatever shape they have
    now: with face tags alone, a block placed between a device and an open chain end becomes a stub towards the
    device, and the chain end, seeing no tag towards it, never joins it."""
    t = json.loads(json.dumps(PIPE_TEMPLATE))
    for shape in t['Shapes'].values():
        shape['FaceTags'] = {k: [offer] for k in shape['FaceTags']}
        for pattern in shape.get('PatternsToMatchAnyOf', []):
            for rule in pattern.get('RulesToMatch', []):
                if rule.get('FaceTags'):
                    rule['FaceTags'] = {k: list(joins) for k in rule['FaceTags']}
                    rule['BlockTypeLists'] = [blocklist]
    return t


def ports_of(kind, params=None, long=False):
    """side letter -> conductors. long: a machine of more than two cells has no cable port on top, one for large pipes
    (bigPort) no water port above or below."""
    out = {}
    layout = 'DU:water' if (params or {}).get('vertical') else PORTS.get(kind, _LOAD)
    for part in layout.split():
        sides, c = part.split(':')
        for s in sides:
            if not (long and s == 'U' and c == 'cable' or (params or {}).get('bigPort') and s in 'UD' and c == 'water'):
                out.setdefault(s, []).extend(c.split('+'))
    return out


# ==================================================================== json
def _colour(img):
    px = img[img[..., 3] > 0][:, :3].astype(float)
    return '#%02x%02x%02x' % tuple(int(v) for v in np.median(px, 0))


def _image(texture):
    return texture.image if hasattr(texture, 'image') else read_png(os.path.join(COMMON, texture))


def _path(x):
    return x.path if hasattr(x, 'path') else x


def _block_item(s, model, texture, hitbox, rotation, extra, states, rule_set):
    colour = _colour(_image(texture))
    bid = s['id']
    bt = {'Material': 'Empty' if s['kind'] in ('Wire', 'Cable') else 'Solid', 'DrawType': 'Model', 'Opacity': 'Transparent', 'CustomModel': _path(model),
          'CustomModelTexture': [{'Texture': _path(texture), 'Weight': 1}], 'HitboxType': hitbox}
    if bt['Material'] == 'Empty':
        bt['Support'] = {}                                          # without this the server wants ground under them, as under plants
    if rotation:
        bt['VariantRotation'] = rotation
    g = s['group']
    bt.update({'Group': g, 'Flags': {},
               'Gathering': {'Breaking': {'GatherType': 'Rocks', 'ItemId': s.get('drop', bid)}} if s['heavy'] else {'Soft': {'ItemId': s.get('drop', bid)}},
               'BlockParticleSetId': g, 'ParticleColor': colour, 'BlockSoundSetId': g, 'PhysicalMaterialId': g,
               'Interactions': {'Use': IDS['USE'], **({'Secondary': IDS['EMBED']} if s['kind'] in ('Wire', 'Cable') else {})}})
    bt.update(extra)
    comp = {'Kind': s['kind']}
    if s['params']:
        comp['Params'] = s['params']
    if s['kind'] == 'Panel':                                        # nothing but a block
        del bt['Interactions']['Use']
    else:
        bt['BlockEntity'] = {'Components': {IDS['COMPONENT']: comp}}
    bt['ConnectedBlockRuleSet'] = rule_set
    if states:
        bt['State'] = {'Definitions': states}
    bt['TextureComputedColor'] = colour
    return {'TranslationProperties': {'Name': f'server.items.{bid}.name', 'Description': f'server.items.{bid}.description'},
            'ItemLevel': 10, 'MaxStack': 64 if s['heavy'] else 100, 'Icon': f'Icons/ItemsGenerated/{bid}.png',
            'Categories': [tab(s)], 'PlayerAnimationsId': 'Block',
            # HyTech_Place is Block_Secondary without asking the clicked block first: wires answer a right click themselves
            'Interactions': {'Primary': 'Block_Primary', 'Secondary': 'HyTech_Place', **({'Use': 'HyTech_Wire_Use'} if s['kind'] in ('Wire', 'Cable') else {})},
            **({'Recipe': recipe(s['recipe'], s['out'])} if s['recipe'] else {}), 'BlockType': bt,
            'Tags': {'Type': ['Metal'], 'Family': ['HyTech']},
            'IconProperties': {'Scale': round(0.8 / max(s.get('size', (1,))), 3), 'Rotation': [22.5, 45, 22.5], 'Translation': [0, -13.5]},
            'ItemSoundSetId': 'ISS_Items_Metal'}


def _hitbox(boxes):
    """Boxes in model units -> hitbox asset (block units, corner at 0)."""
    def pt(p):
        return {'X': round((p[0] + 16) / 32, 4), 'Y': round(p[1] / 32, 4), 'Z': round((p[2] + 16) / 32, 4)}
    return {'Boxes': [{'Min': pt(a), 'Max': pt(b)} for a, b in boxes]}


def names(s):
    return [f'items.{s["id"]}.name = {s["name"]}', f'items.{s["id"]}.description = {s["desc"]}']


def emit(specs):
    """Writes everything for these specs (sheets must be built). Returns the language lines."""
    lang = []
    items = os.path.join(SERVER, 'Item', 'Items')
    templates = os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates')
    hit = os.path.join(SERVER, 'Item', 'Block', 'Hitboxes')
    for s in specs:
        bid = s['id']
        lang += names(s)
        if s['type'] == 'device':
            models = s['models'] if isinstance(s['models'], dict) else {'default': s['models']}
            looks = [k for k in models if k != 'default']
            base = next(iter(models))
            sheet = models[base].sheet

            def fields(look):
                e = s['looks'].get(look, {})
                d = {}
                if e.get('anim'):
                    write_json(os.path.join(COMMON, e['anim'].path), e['anim'].data)
                    d.update({'CustomModelAnimation': e['anim'].path, 'CustomModelAnimationSpeed': e.get('speed', 1.0), 'Looping': e.get('loop', True)})
                if e.get('sound'):
                    d['AmbientSoundEventId'] = e['sound']
                if any('light' in x for x in s['looks'].values()):
                    d['Light'] = {'Color': e['light'], 'Radius': 0} if e.get('light') else None
                return d
            extra = {k: v for k, v in fields(base).items() if v is not None}
            extra.update(s['block'])
            states = {k: {'CustomModel': models[k].path, 'CustomModelTexture': [{'Texture': models[k].sheet.path, 'Weight': 1}], **fields(k)}
                      for k in looks} or None
            long = s['size'][0] > 2 and s['kind'] in ('Generator', 'ElectricPump')
            faces = ports_of(s['kind'], s['params'], long)
            tid = 'HyTech_Ports_' + s['kind'] + ('_Vertical' if s['params'].get('vertical') else '_Long' if long else '_Big' if s['params'].get('bigPort') else '')
            write_json(os.path.join(templates, tid + '.json'), {'ConnectsToOtherMaterials': True, 'Shapes': {'Ports': {
                'FaceTags': {DIRS[f][0]: [TAGS[c] for c in cs] for f, cs in faces.items()}, 'PatternsToMatchAnyOf': []}}})
            rule = {'Type': 'CustomTemplate', 'TemplateShapeAssetId': tid, 'TemplateShapeBlockPatterns': {
                'Ports': ','.join([bid] + [f'*{bid}_State_Definitions_{k}' for k in looks])}}
            x, y, z = s['size']
            boxes = s['boxes'] or (None if s['size'] == (1, 1, 1) else [((-16, 0, -16), (32 * x - 16, 32 * y, 32 * z - 16))])
            if boxes:
                write_json(os.path.join(hit, bid + '.json'), _hitbox(boxes))
            write_json(os.path.join(items, bid + '.json'),
                       _block_item(s, models[base], sheet, bid if boxes else 'Full', 'NESW', extra, states, rule))
        elif s['type'] == 'chain':
            write_json(os.path.join(SERVER, 'BlockTypeList', bid + '_Joins.json'),
                       {'Blocks': [v for f in s['family'] or [bid] for v in variants(f, s['shapes'])]})
            tid = bid + '_Template'
            write_json(os.path.join(templates, tid + '.json'), chain_template(s['tag'], s['joins'], bid + '_Joins'))
            tex = [{'Texture': _path(s['texture']), 'Weight': 1}]
            states = {shape_state(k): {'CustomModel': _path(s['shapes'][k]), 'CustomModelTexture': tex,
                                       **({'HitboxType': chain_hitbox(k[:-1] if k[:-1] in FLANGED else k, s['box'])} if s['box'] else {})}
                      for k in s['shapes'] if k != 'Disconnected'}
            rule = {'Type': 'CustomTemplate', 'TemplateShapeAssetId': tid,
                    'TemplateShapeBlockPatterns': {k: ','.join(variants(bid, [x for x in s['shapes'] if x == k or x[:-1] == k and k in FLANGED])[1:]) or bid for k in SHAPES}}
            if s['box']:
                for k in SHAPES:
                    write_json(os.path.join(hit, chain_hitbox(k, s['box']) + '.json'), _hitbox(shape_boxes(k, s['box'])))
            write_json(os.path.join(items, bid + '.json'),
                       _block_item(s, s['shapes']['Disconnected'], s['texture'], chain_hitbox('Disconnected', s['box']) if s['box'] else 'Full', None, {}, states, rule))
        elif s['type'] == 'item':
            j = {'TranslationProperties': {'Name': f'server.items.{bid}.name', 'Description': f'server.items.{bid}.description'},
                 'Categories': [tab(s)], 'ItemLevel': 10,
                 'Icon': f'Icons/ItemsGenerated/{bid}.png', 'Model': s['model'].path, 'Texture': s['model'].sheet.path,
                 'PlayerAnimationsId': 'Item', 'MaxStack': 1 if s['tool'] else s['stack'],
                 'Tags': {'Type': ['Tool' if s['tool'] else 'Ingredient']}, 'ItemSoundSetId': 'ISS_Items_Metal',
                 'Recipe': recipe(s['recipe'], s['out']),
                 'IconProperties': {'Scale': 0.6, 'Rotation': [22.5, 45, 22.5], 'Translation': [0, -10]}}
            if s['secondary']:
                j['Interactions'] = {'Secondary': s['secondary']}
            j.update(s['extra'])
            write_json(os.path.join(items, bid + '.json'), j)
        write_png(os.path.join(COMMON, 'Icons', 'ItemsGenerated', bid + '.png'), render(parts(s), 64, ss=4))
    return lang


# ==================================================================== creative tab
# section -> (name, block or item drawn as its icon)
TABS = {'Pipes': ('Pipes and Valves', 'HyTech_Valve'), 'Water': ('Water Machines', 'HyTech_Pump'), 'Generators': ('Generators', 'HyTech_Generator'),
        'Cables': ('Wires and Cables', 'HyTech_Cable_Red'), 'Devices': ('Electric Devices', 'HyTech_Bulb'), 'Wall': ('Measuring Wall', 'HyTech_Voltmeter'), 'Tools': ('Tools', 'HyTech_Multimeter'),
        'Parts': ('Parts', 'HyTech_Copper_Coil')}
TAB_KINDS = {'Pipes': 'Pipe Valve CheckValve Gauge', 'Water': 'Tank Vat Reservoir Pump ElectricPump Spring PressureSource FlowSource Drain FloatSwitch Boiler',
             'Generators': 'Generator SolarPanel ThermalGenerator WindTurbine WaterWheel HandCrank CombustionGenerator Battery VoltageSource '
                           'CurrentSource AcVoltageSource AcCurrentSource',
             'Wall': 'Instrument WaterInstrument Oscilloscope Panel',
             'Cables': 'Wire Cable Splitter CableSplitter Distributor Pole'}


def tab(s):
    """The section of the creative tab a spec is listed in."""
    if s.get('type') == 'item':
        return 'HyTech.' + (s.get('category') or ('Tools' if s['tool'] or s['secondary'] else 'Parts'))
    return 'HyTech.' + (s.get('category') or next((t for t, kinds in TAB_KINDS.items() if s['kind'] in kinds.split()), 'Devices'))


def write_tab():
    """The tab itself, after the icons of its blocks and items are drawn."""
    icons = os.path.join(COMMON, 'Icons', 'ItemCategories')
    os.makedirs(icons, exist_ok=True)

    def icon(name, block):
        shutil.copyfile(os.path.join(COMMON, 'Icons', 'ItemsGenerated', block + '.png'), os.path.join(icons, f'HyTech{name}.png'))
        return f'Icons/ItemCategories/HyTech{name}.png'
    children = [{'Id': t, 'Name': f'server.ui.itemcategory.hytech_{t.lower()}', 'Icon': icon('-' + t, block), 'Order': i + 1}
                for i, (t, (_, block)) in enumerate(TABS.items())]
    icon('Active', 'HyTech_Generator_Medium')
    write_json(os.path.join(SERVER, 'Item', 'Category', 'CreativeLibrary', 'HyTech.json'),
               {'Icon': icon('', 'HyTech_Generator_Medium'), 'Order': 5, 'Children': children})
    return ['', '# creative tab', 'ui.itemcategory.hytech = HyTech'] + [f'ui.itemcategory.hytech_{t.lower()} = {name}' for t, (name, _) in TABS.items()]


def parts(s, look=None, sides=''):
    """What to render for a spec; sides: where something is connected (parts.port shows only there)."""
    if s['type'] == 'item':
        return [(s['model'], s['model'].sheet.image, (0, 0, 0), 0)]
    if s['type'] == 'chain':
        m = s['shapes'][look or s['icon']]
        m = m if isinstance(m, Model) else json.load(open(os.path.join(COMMON, m), encoding='utf-8'))
        return [(m, _image(s['texture']), (0, 0, 0), 0)]
    ms = s['models'] if isinstance(s['models'], dict) else {'default': s['models']}
    look = look or s['icon'] or [k for k in ms if k not in ('Burnt', 'Blown', 'Low')][-1]
    from .dials import shown
    return [(ms[look], ms[look].sheet.image, (0, 0, 0), s['yaw'])] + [(j, tex, (0, 0, 0), s['yaw']) for j, tex in shown(s['id'], 0 if look in ('Off', 'Fill0') else 0.62, sides)]


def check(s):
    """Problems of a spec, as text lines."""
    bad = []
    if s['type'] != 'device' or s['kind'] == 'Panel':
        return bad
    kinds = open(os.path.join(JAVA_API, 'ElementKind.java'), encoding='utf-8').read()
    m = re.search(r'^ {4}[A-Z_]+\("' + s['kind'] + r'",.*?(?=^ {4}/\*\*|;\n)', kinds, re.M | re.S)
    if not m:
        return [f'{s["id"]}: no kind {s["kind"]}']
    lists = re.findall(r'List\.of\(([^)]*)\)', m.group(0))
    want = re.findall(r'"([^"]*)"', lists[-1]) if lists else []
    have = [k for k in s['models'] if not (k.endswith('Up') and k[:-2] in s['models'])] if isinstance(s['models'], dict) else []
    if want != have:
        bad.append(f'{s["id"]}: looks {have}, the kind has {want}')
    x, y, z = s['size']
    lo, hi = np.array([-16, 0, -16]), np.array([32 * x - 16, 32 * y, 32 * z - 16])
    if s['boxes']:
        a = np.min([b[0] for b in s['boxes']], 0)
        b = np.max([b[1] for b in s['boxes']], 0)
        if (a < lo).any() or (b > hi).any() or (a >= lo + 32).any() or (b <= hi - 32).any():
            bad.append(f'{s["id"]}: hitbox {a}..{b} does not cover exactly {s["size"]} cells')
    for k, mdl in (s['models'].items() if isinstance(s['models'], dict) else [('', s['models'])]):
        a, b = mdl.bounds()
        if (a < lo - 0.6).any() or (b > hi + 0.6).any():
            bad.append(f'note {s["id"]} {k}: model {a.round(1)}..{b.round(1)} reaches outside its cells {lo}..{hi}')
    return bad
