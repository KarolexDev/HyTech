"""Checks the mod's assets against each other and against the grid contract (grid/api).

Run from anywhere:  python -I -B -X utf8 tools/check_assets.py
Exit code 0 = no errors (warnings are printed but do not fail), 1 = errors.

What it checks:
- every JSON, .blockymodel and .blockyanim under src/main/resources parses;
- every model, texture, icon, animation, hitbox and connected-block template an item names exists;
- every block id in Ids.java / ElementKind has an item JSON whose Hydro_Block Kind matches, whose
  State.Definitions are exactly the kind's looks (devices; first look = base), and whose connected-block
  template has the face tags of the kind's ports (devices) or of its conductor (pipe, wire, cable, tank);
- connected-block templates: rotation-aware, no two shapes match the same neighbourhood; every block
  state is in exactly one shape pattern;
- every lang key an item names exists in Server/Languages/en-US/server.lang, no duplicate keys;
- every face of every model lies inside its texture (for every texture the model is used with);
- animations only animate nodes that exist in the models they are used with;
- every sound event id is one of the SFX ids in Ids.java and (when Server/Audio is in the tree) has a
  sound event file; ambient sounds are loops, interaction sounds are not;
- icons are 64 x 64 RGBA; textures have no half-transparent pixels; UV templates match their textures;
- BlockType and item keys are ones the server knows; recipe ingredients are known items;
- no __pycache__ / .pyc files in the tree.
Only the Python standard library is used.
"""
import json
import os
import re
import struct
import sys
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, 'src', 'main', 'resources')
COMMON = os.path.join(RES, 'Common')
SERVER = os.path.join(RES, 'Server')
DOCS = os.path.join(ROOT, 'docs', 'textures')
JAVA_API = os.path.join(ROOT, 'src', 'main', 'java', 'com', 'karolex', 'hydrodynamics', 'grid', 'api')
ITEMS = os.path.join(SERVER, 'Item', 'Items')
TEMPLATES = os.path.join(SERVER, 'Item', 'CustomConnectedBlockTemplates')
HITBOXES = os.path.join(SERVER, 'Item', 'Block', 'Hitboxes')
LANG = os.path.join(SERVER, 'Languages', 'en-US', 'server.lang')

errors, warnings, notes = [], [], []


def err(msg):
    errors.append(msg)


def warn(msg):
    warnings.append(msg)


def rel(p):
    return os.path.relpath(p, ROOT).replace('\\', '/')


# ============================================================================ files
def read_png(path):
    """(width, height, colour type, RGBA rows as bytes or None if the format is not decoded here)."""
    data = open(path, 'rb').read()
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('not a PNG')
    pos, idat, w = 8, b'', None
    while pos < len(data):
        n, typ = struct.unpack('>I4s', data[pos:pos + 8])
        chunk = data[pos + 8:pos + 8 + n]
        if typ == b'IHDR':
            w, h, depth, ctype, _, _, interlace = struct.unpack('>IIBBBBB', chunk)
        elif typ == b'IDAT':
            idat += chunk
        pos += 12 + n
    if depth != 8 or ctype not in (2, 6) or interlace:
        return w, h, ctype, None
    bpp = 4 if ctype == 6 else 3
    raw = zlib.decompress(idat)
    stride = w * bpp
    rows, prev, i = [], bytearray(stride), 0
    for _ in range(h):
        f = raw[i]
        line = bytearray(raw[i + 1:i + 1 + stride])
        i += 1 + stride
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0
            b = prev[x]
            c = prev[x - bpp] if x >= bpp else 0
            if f == 1:
                line[x] = (line[x] + a) & 255
            elif f == 2:
                line[x] = (line[x] + b) & 255
            elif f == 3:
                line[x] = (line[x] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(bytes(line))
        prev = line
    if ctype == 2:
        rows = [b''.join(r[k:k + 3] + b'\xff' for k in range(0, len(r), 3)) for r in rows]
    return w, h, ctype, rows


_png_cache = {}


def png(path):
    if path not in _png_cache:
        _png_cache[path] = read_png(path)
    return _png_cache[path]


def load_all_json():
    out = {}
    for base, dirs, files in os.walk(RES):
        for f in files:
            if f.endswith(('.json', '.blockymodel', '.blockyanim')):
                p = os.path.join(base, f)
                try:
                    out[p] = json.load(open(p, encoding='utf-8'))
                except Exception as e:  # noqa: BLE001
                    err(f'{rel(p)}: does not parse: {e}')
    return out


def common_path(p):
    return os.path.join(COMMON, *p.split('/'))


# ============================================================================ contract
def parse_ids():
    src = open(os.path.join(JAVA_API, 'Ids.java'), encoding='utf-8').read()
    return dict(re.findall(r'public static final String (\w+) = "([^"]*)";', src))


FACE_WORDS = {'WEST': 'W', 'EAST': 'E', 'NORTH': 'N', 'SOUTH': 'S', 'UP': 'U', 'DOWN': 'D'}


def parse_ports(text):
    """ElementKind port text -> {face letter: conductor} (water, wire, cable)."""
    m = re.match(r'all six faces: (\w+)', text)
    if m:
        return {f: m.group(1) for f in 'WENSUD'}
    m = re.match(r'all faces but DOWN: (\w+)', text)
    if m:
        return {f: m.group(1) for f in 'WENSU'}
    out = {}
    fw = '|'.join(FACE_WORDS)
    for m in re.finditer(rf'((?:{fw})(?:, (?:{fw}))*): (?:AC |DC )?(water|wire|cable)', text):
        for word in m.group(1).split(', '):
            out[FACE_WORDS[word]] = m.group(2)
    return out


def parse_kinds(ids):
    src = open(os.path.join(JAVA_API, 'ElementKind.java'), encoding='utf-8').read()
    body = src[src.index('public enum ElementKind {'):]
    body = body[:body.index(';\n')]
    starts = list(re.finditer(r'^\s{4}([A-Z_]+)\("(\w+)", Domain\.(\w+), (Ids\.\w+|null), Shape\.(\w+),\s*'
                              r'"((?:[^"\\]|\\.)*)"', body, re.M))
    kinds = {}
    for i, m in enumerate(starts):
        text = body[m.start():starts[i + 1].start() if i + 1 < len(starts) else len(body)]
        lists = re.findall(r'List\.of\(([^)]*)\)', text)
        looks = re.findall(r'"([^"]*)"', lists[-1]) if lists else []
        block = None if m.group(4) == 'null' else ids[m.group(4)[4:]]
        ports = m.group(6).replace('\\"', '"')
        kinds[m.group(1)] = {'name': m.group(1), 'id': m.group(2), 'domain': m.group(3), 'block': block,
                             'shape': m.group(5), 'ports_text': ports, 'ports': parse_ports(ports), 'looks': looks}
    if len(kinds) < 20:
        err(f'ElementKind.java: parsed only {len(kinds)} kinds; the check script needs updating')
    return kinds


# ============================================================================ known keys and ids
BLOCKTYPE_KEYS = set('''Aliases AllowsMultipleUsers AmbientSoundEventId Beds Behaviour Bench BiomeTint BiomeTintDown
BiomeTintEast BiomeTintNorth BiomeTintSouth BiomeTintUp BiomeTintWest BlockBreakingDecalId BlockEntity BlockGroups
BlockListAssetId BlockParticleSetId BlockSoundSetId ConditionalSounds ConnectedBlockRuleSet CubeShadingMode
CustomModel CustomModelAnimation CustomModelAnimationSpeed CustomModelScale CustomModelTexture DamageToEntities
DrawType Effect ExplosionConfig ExplosionReactionState FallingBlockSettings Farming Flags FlipType Gathering Group
HitboxType IgnoreSupportWhenPlaced InteractionHint InteractionHitboxType InteractionSoundEventId Interactions IsDoor
Light Looping Material MaxSupportDistance MovementSettings Opacity ParticleColor Particles PhysicalMaterialId
PlacementSettings PrefabListAssetId Rail RandomRotation RandomTickProcedure Rendering RequiresAlphaBlending
Rotation RotationYawPlacementOffset Seats SoundOcclusionOpacity Sounds State Support SupportDropType Supporting
SupportsRequiredFor TextureComputedColor TextureSideMask Textures TickProcedure Tint TintDown TintEast TintNorth
TintSouth TintUp TintWest TransitionTexture TransitionToGroups TransitionToTag VariantRotation Parent'''.split())
ITEM_KEYS = set('''Ability Animation Armor BlockSelectorTool BlockType BuilderTool CarryHudInputBindings
CarryInteractions Categories ClipsGeometry Consumable Container DisplayEntityStatsHUD DropOnDeath
DroppedItemAnimation DurabilityLossOnDeath DurabilityLossOnHit FirstPersonParticles FuelQuality Glider HudUI Icon
IconProperties Id InteractionConfig InteractionVars Interactions ItemAppearanceConditions ItemEntity ItemLevel
ItemSoundSetId Light MaxDurability MaxStack Model Music Particles PlayerAnimationsId PortalKey PullbackConfig
Quality Quantity Recipe RenderDeployablePreview Repairable ResourceTypes Reticle Scale Set SoundEventId State
SubCategory Texture Tool Trails TranslationProperties UsePlayerAnimations Utility Variant Weapon Tags Parent'''.split())
VARIANT_ROTATIONS = {'None', 'Wall', 'UpDown', 'Pipe', 'DoublePipe', 'NESW', 'UpDownNESW', 'All', 'Debug'}
# vanilla items and resource types our recipes may use (checked against the game's assets by hand)
VANILLA_ITEMS = {'Ingredient_Bar_Copper', 'Ingredient_Bar_Iron', 'Ingredient_Bar_Gold', 'Ingredient_Bar_Bronze',
                 'Ingredient_Tree_Sap', 'Ingredient_Fibre', 'Ingredient_Charcoal', 'Ingredient_Leather_Light',
                 'Ingredient_Crystal_Yellow', 'Ingredient_Stick'}
VANILLA_RESOURCE_TYPES = {'Wood_Planks', 'Rock'}
VANILLA_HITBOXES = {'Full'}
TAG = {'water': 'PipeConnection', 'wire': 'WireConnection', 'cable': 'CableConnection'}
CHAIN_TAG = {'PIPE': 'PipeConnection', 'WIRE': 'WireConnection', 'CABLE': 'CableConnection', 'TANK': 'PipeConnection'}

FACE_NAME = {'W': 'West', 'E': 'East', 'N': 'North', 'S': 'South', 'U': 'Up', 'D': 'Down'}
NAME_FACE = {v: k for k, v in FACE_NAME.items()}
VEC = {'W': (-1, 0, 0), 'E': (1, 0, 0), 'D': (0, -1, 0), 'U': (0, 1, 0), 'N': (0, 0, -1), 'S': (0, 0, 1)}
VEC_FACE = {v: k for k, v in VEC.items()}
OPP = {'W': 'E', 'E': 'W', 'N': 'S', 'S': 'N', 'U': 'D', 'D': 'U'}


def rot_y(face, quarter_turns):
    x, y, z = VEC[face]
    for _ in range(quarter_turns % 4):
        x, z = z, -x
    return VEC_FACE[(x, y, z)]


# ============================================================================ templates
def check_template(tid, t, expect_tags=None, chain_tag=None):
    """Returns the template's shape names. expect_tags: {face letter: tag} for single-shape port templates.
    chain_tag: for templates whose shapes' face tags must equal their Include rules (pipe, wire, cable)."""
    shapes = t.get('Shapes', {})
    where = f'template {tid}'
    if not shapes:
        err(f'{where}: no shapes')
        return set()
    if 'DefaultShape' in t and t['DefaultShape'] not in shapes:
        err(f'{where}: DefaultShape {t["DefaultShape"]} is not a shape')
    for sname, s in shapes.items():
        for fname in s.get('FaceTags', {}):
            if fname not in NAME_FACE:
                err(f'{where}/{sname}: unknown face {fname}')
    if expect_tags is not None:
        if set(shapes) != {'Ports'}:
            err(f'{where}: a device port template must have exactly one shape "Ports", has {sorted(shapes)}')
        s = shapes.get('Ports', {})
        got = {NAME_FACE[f]: tuple(v) for f, v in s.get('FaceTags', {}).items() if f in NAME_FACE}
        want = {f: (tag,) for f, tag in expect_tags.items()}
        if got != want:
            err(f'{where}: face tags {got} but the ports need {want}')
        if s.get('PatternsToMatchAnyOf'):
            err(f'{where}: a device port template must not have patterns (they would change the block state)')
        if 'DefaultShape' in t:
            err(f'{where}: a device port template must not have a DefaultShape (it would reset the block state)')
        return set(shapes)

    # chain / region templates: simulate the rules on every neighbourhood
    # (neighbourhood = for each direction, does the neighbour show the template's tag towards us)
    variants = []  # (shape, {dir: True/False})
    tags_seen = set()
    for sname, s in shapes.items():
        for fname, tl in s.get('FaceTags', {}).items():
            tags_seen.update(tl)
        for p in s.get('PatternsToMatchAnyOf', []):
            if p.get('Type') != 'Custom':
                warn(f'{where}/{sname}: pattern type {p.get("Type")} not simulated')
                continue
            tr = p.get('AllowedPatternTransformations', {})
            if tr.get('MirrorX') or tr.get('MirrorZ'):
                warn(f'{where}/{sname}: mirror transformations not simulated')
            base = {}
            for r in p.get('RulesToMatch', []):
                pos = r.get('Position', {})
                d = VEC_FACE.get((pos.get('X', 0), pos.get('Y', 0), pos.get('Z', 0)))
                ft = r.get('FaceTags', {})
                if d is None or len(ft) != 1 or set(r) - {'Position', 'IncludeOrExclude', 'FaceTags'}:
                    warn(f'{where}/{sname}: rule {r} not simulated')
                    continue
                (fname, tl), = ft.items()
                if NAME_FACE.get(fname) != OPP[d]:
                    err(f'{where}/{sname}: rule at {d} checks the neighbour face {fname}, not the face towards us')
                base[d] = r.get('IncludeOrExclude') == 'Include'
            if chain_tag:
                inc = {d for d, v in base.items() if v}
                tagged = {NAME_FACE[f] for f in s.get('FaceTags', {})}
                if inc != tagged:
                    err(f'{where}/{sname}: face tags {sorted(tagged)} differ from the connections it matches '
                        f'{sorted(inc)}')
            for q in (range(4) if tr.get('IsCardinallyRotatable') else (0,)):
                variants.append((sname, {rot_y(d, q): v for d, v in base.items()}))
    if chain_tag and tags_seen != {chain_tag}:
        err(f'{where}: face tags {sorted(tags_seen)}, expected only {chain_tag}')
    unmatched = 0
    for mask in range(64):
        nb = {d: bool(mask >> i & 1) for i, d in enumerate('WEDUNS')}
        hits = {sname for sname, cond in variants if all(nb[d] == v for d, v in cond.items())}
        if len(hits) > 1:
            err(f'{where}: neighbourhood {"".join(d for d in "WEDUNS" if nb[d]) or "-"} matches several shapes '
                f'{sorted(hits)} (the server would pick one at random)')
        unmatched += not hits
    if unmatched:
        notes.append(f'{where}: {unmatched} of 64 neighbourhoods match no shape (DefaultShape '
                     f'{t.get("DefaultShape")} is used)')
    return set(shapes)


# ============================================================================ models
def uv_rect(lay, w, h):
    """(x0, y0, x1, y1) of the texture pixels a w x h face uses. The face's top-left corner is at the offset;
    mirror x / y reverse the face's u / v direction, then `angle` turns both clockwise (image y down) about
    the offset. (This fits every face of the v1 pipe models.)"""
    du, dv = (1, 0), (0, 1)
    if lay.get('mirror', {}).get('x'):
        du = (-1, 0)
    if lay.get('mirror', {}).get('y'):
        dv = (0, -1)
    for _ in range((int(lay.get('angle', 0)) // 90) % 4):
        du, dv = (-du[1], du[0]), (-dv[1], dv[0])
    ox, oy = lay['offset']['x'], lay['offset']['y']
    xs = [ox + a * w * du[0] + b * h * dv[0] for a in (0, 1) for b in (0, 1)]
    ys = [oy + a * w * du[1] + b * h * dv[1] for a in (0, 1) for b in (0, 1)]
    return min(xs), min(ys), max(xs), max(ys)


def model_faces(m):
    """Every face of a blockymodel: (node name, face, x, y, w, h) of its texture rectangle."""
    out = []

    def walk(n):
        sh = n.get('shape', {})
        if sh.get('type') == 'box':
            s = sh['settings']['size']
            dims = {'front': (s['x'], s['y']), 'back': (s['x'], s['y']), 'right': (s['z'], s['y']),
                    'left': (s['z'], s['y']), 'top': (s['x'], s['z']), 'bottom': (s['x'], s['z'])}
            for f, lay in sh.get('textureLayout', {}).items():
                if f not in dims:
                    err(f'unknown face {f} in node {n.get("name")}')
                    continue
                x0, y0, x1, y1 = uv_rect(lay, *dims[f])
                out.append((n.get('name'), f, x0, y0, x1 - x0, y1 - y0))
        for c in n.get('children', []):
            walk(c)

    for n in m.get('nodes', []):
        walk(n)
    return out


def model_node_names(m):
    names = []

    def walk(n):
        names.append(n.get('name'))
        for c in n.get('children', []):
            walk(c)

    for n in m.get('nodes', []):
        walk(n)
    return names


def check_model_structure(path, m):
    ids = []

    def walk(n):
        ids.append(n.get('id'))
        sh = n.get('shape', {})
        if sh.get('type') not in ('box', 'none', None):
            warn(f'{rel(path)}: node {n.get("name")} has shape type {sh.get("type")}')
        if sh.get('type') == 'box':
            s = sh.get('settings', {}).get('size', {})
            if any(not isinstance(s.get(a), (int, float)) or s.get(a) < 0 for a in 'xyz'):
                err(f'{rel(path)}: node {n.get("name")} has a bad size {s}')
        o = n.get('orientation', {})
        qn = sum(o.get(a, 0) ** 2 for a in 'xyzw')
        if abs(qn - 1) > 1e-3:
            err(f'{rel(path)}: node {n.get("name")} orientation is not a unit quaternion')
        for c in n.get('children', []):
            walk(c)

    for n in m.get('nodes', []):
        walk(n)
    if len(ids) != len(set(ids)):
        err(f'{rel(path)}: node ids are not unique')


# ============================================================================ main
def main():
    data = load_all_json()
    ids = parse_ids()
    kinds = parse_kinds(ids)
    sfx = {v for k, v in ids.items() if k.startswith('SFX_')}
    lang = {}
    if os.path.exists(LANG):
        for i, line in enumerate(open(LANG, encoding='utf-8').read().splitlines(), 1):
            if not line.strip() or line.lstrip().startswith('#'):
                continue
            if ' = ' not in line and '=' not in line:
                err(f'{rel(LANG)}:{i}: not "key = value"')
                continue
            k, v = (s.strip() for s in line.split('=', 1))
            if k in lang:
                err(f'{rel(LANG)}:{i}: duplicate key {k}')
            if not v:
                err(f'{rel(LANG)}:{i}: empty value for {k}')
            lang[k] = v
    else:
        err(f'{rel(LANG)} is missing')

    templates = {os.path.basename(p)[:-5]: d for p, d in data.items()
                 if os.path.dirname(p) == TEMPLATES and p.endswith('.json')}
    items = {os.path.basename(p)[:-5]: (p, d) for p, d in data.items()
             if os.path.dirname(p) == ITEMS and p.endswith('.json')}
    model_textures = {}  # model path -> set of texture paths
    model_anims = {}  # anim path -> set of model paths
    used_files = set()

    def need(path_in_common, what, where):
        p = common_path(path_in_common)
        used_files.add(os.path.normcase(os.path.abspath(p)))
        if not os.path.exists(p):
            err(f'{where}: {what} {path_in_common} does not exist')
            return False
        return True

    sound_dir = os.path.join(SERVER, 'Audio', 'SoundEvents')
    sound_events = {os.path.basename(p)[:-5]: d for p, d in data.items()
                    if p.startswith(sound_dir + os.sep) and p.endswith('.json')}

    def check_sound(where, key, sid):
        if sid not in sfx:
            err(f'{where}: {key} {sid} is not one of the SFX ids in Ids.java')
        if os.path.isdir(sound_dir):
            ev = sound_events.get(sid)
            if ev is None:
                err(f'{where}: {key} {sid} has no sound event file in {rel(sound_dir)}')
            else:
                loops = any(layer.get('Looping') for layer in ev.get('Layers', []))
                if key == 'AmbientSoundEventId' and not loops:
                    err(f'{where}: AmbientSoundEventId {sid}: its sound event does not loop')
                if key == 'InteractionSoundEventId' and loops:
                    err(f'{where}: InteractionSoundEventId {sid}: its sound event loops')
        if key == 'AmbientSoundEventId' and not sid.endswith('_Loop'):
            err(f'{where}: AmbientSoundEventId {sid} must be a looping sound (*_Loop)')
        if key == 'InteractionSoundEventId' and sid.endswith('_Loop'):
            err(f'{where}: InteractionSoundEventId {sid} must be a one-shot, not a loop')

    def walk_sounds(where, obj):
        if isinstance(obj, dict):
            for k, v in obj.items():
                if k.endswith('SoundEventId') and isinstance(v, str):
                    check_sound(where, k, v)
                else:
                    walk_sounds(where, v)
        elif isinstance(obj, list):
            for v in obj:
                walk_sounds(where, v)

    # ---------------------------------------------------------------- every item
    for iid, (path, it) in sorted(items.items()):
        where = rel(path)
        ours = not iid.startswith('Debug_')
        report = err if ours else warn
        for k in it:
            if k not in ITEM_KEYS:
                report(f'{where}: unknown item key {k}')
        tp = it.get('TranslationProperties', {})
        for field in ('Name', 'Description'):
            key = tp.get(field)
            if key is None:
                if ours:
                    err(f'{where}: no TranslationProperties.{field}')
                continue
            if not key.startswith('server.') or key[len('server.'):] not in lang:
                err(f'{where}: lang key {key} is not in server.lang')
        if 'Icon' in it:
            if need(it['Icon'], 'icon', where):
                w, h, ct, _ = png(common_path(it['Icon']))
                if (w, h) != (64, 64) or ct != 6:
                    report(f'{where}: icon {it["Icon"]} is {w}x{h} colour type {ct}, expected 64x64 RGBA')
        elif ours:
            err(f'{where}: no Icon')
        if it.get('Model'):
            need(it['Model'], 'model', where)
            if it.get('Texture') and need(it['Texture'], 'texture', where):
                model_textures.setdefault(it['Model'], set()).add(it['Texture'])
        rec = it.get('Recipe')
        if rec and ours:
            for inp in rec.get('Input', []):
                if 'ItemId' in inp and inp['ItemId'] not in VANILLA_ITEMS and inp['ItemId'] not in items:
                    err(f'{where}: recipe ingredient {inp["ItemId"]} is not a known item')
                if 'ResourceTypeId' in inp and inp['ResourceTypeId'] not in VANILLA_RESOURCE_TYPES:
                    err(f'{where}: recipe resource type {inp["ResourceTypeId"]} is not known')
        walk_sounds(where, it)
        bt = it.get('BlockType')
        if not bt:
            continue
        for k in bt:
            if k not in BLOCKTYPE_KEYS:
                report(f'{where}: unknown BlockType key {k}')
        if bt.get('VariantRotation', 'None') not in VARIANT_ROTATIONS:
            err(f'{where}: unknown VariantRotation {bt["VariantRotation"]}')
        hb = bt.get('HitboxType', 'Full')
        if hb not in VANILLA_HITBOXES:
            hp = os.path.join(HITBOXES, hb + '.json')
            if not os.path.exists(hp):
                report(f'{where}: hitbox {hb} has no file {rel(hp)}')
            else:
                for b in data.get(hp, {}).get('Boxes', []):
                    for corner in ('Min', 'Max'):
                        if any(not 0 <= b[corner][a] <= 1 for a in 'XYZ'):
                            warn(f'{rel(hp)}: box corner outside the block: {b}')
        gather = bt.get('Gathering', {})
        for g in gather.values():
            if isinstance(g, dict) and g.get('ItemId') and g['ItemId'] not in items and ours:
                err(f'{where}: Gathering drops {g["ItemId"]}, which is not an item')

        def look_assets(sub, lwhere):
            model = sub.get('CustomModel')
            if model:
                need(model, 'model', lwhere)
            for tx in sub.get('CustomModelTexture', []) or []:
                if need(tx['Texture'], 'texture', lwhere) and model:
                    model_textures.setdefault(model, set()).add(tx['Texture'])
            if sub.get('CustomModelAnimation'):
                if need(sub['CustomModelAnimation'], 'animation', lwhere) and model:
                    model_anims.setdefault(sub['CustomModelAnimation'], set()).add(model)
            light = sub.get('Light')
            if light and not re.fullmatch(r'#[0-9a-fA-F]{3}([0-9a-fA-F]{3})?', light.get('Color', '')):
                err(f'{lwhere}: Light.Color {light.get("Color")} is not a #rgb colour')

        look_assets(bt, where)
        states = bt.get('State', {}).get('Definitions', {}) or {}
        for sname, sub in states.items():
            for k in sub:
                if k not in BLOCKTYPE_KEYS:
                    report(f'{where}: state {sname}: unknown BlockType key {k}')
            # a state inherits the base's model/texture unless it sets its own
            merged = dict(sub)
            merged.setdefault('CustomModel', bt.get('CustomModel'))
            merged.setdefault('CustomModelTexture', bt.get('CustomModelTexture'))
            look_assets(merged, f'{where} state {sname}')

        rs = bt.get('ConnectedBlockRuleSet')
        if rs:
            if rs.get('Type') != 'CustomTemplate':
                warn(f'{where}: connected block rule set type {rs.get("Type")} not checked')
            else:
                tid = rs.get('TemplateShapeAssetId')
                if tid not in templates:
                    report(f'{where}: template {tid} does not exist in {rel(TEMPLATES)}')
                else:
                    tshapes = set(templates[tid].get('Shapes', {}))
                    seen = {}
                    for shape, pat in rs.get('TemplateShapeBlockPatterns', {}).items():
                        if shape not in tshapes:
                            report(f'{where}: pattern for shape {shape}, which template {tid} does not have')
                        for b in pat.split(','):
                            b = b.strip()
                            if b == iid:
                                st = 'default'
                            elif b.startswith(f'*{iid}_State_Definitions_'):
                                st = b[len(f'*{iid}_State_Definitions_'):]
                                if st not in states:
                                    report(f'{where}: pattern names state {st}, which is not defined')
                            else:
                                report(f'{where}: pattern block {b} is not this block or one of its states')
                                continue
                            if st in seen:
                                report(f'{where}: state {st} is in the patterns of {seen[st]} and {shape}')
                            seen[st] = shape
                    for st in ['default'] + list(states):
                        if st not in seen:
                            report(f'{where}: state {st} is in no shape pattern (the block graph needs one '
                                   f'shape per block state)')

    # ---------------------------------------------------------------- contract
    by_block = {}
    for kname, k in kinds.items():
        if not k['block']:
            continue
        by_block[k['block']] = k
        if k['block'] not in items:
            err(f'{kname}: block {k["block"]} has no item JSON {rel(os.path.join(ITEMS, k["block"] + ".json"))}')
            continue
        path, it = items[k['block']]
        where = rel(path)
        bt = it.get('BlockType', {})
        comp = bt.get('BlockEntity', {}).get('Components', {}).get(ids['COMPONENT'])
        if not comp or comp.get('Kind') != k['id']:
            err(f'{where}: BlockEntity.Components.{ids["COMPONENT"]}.Kind should be {k["id"]}, is '
                f'{comp and comp.get("Kind")}')
        if bt.get('Interactions', {}).get('Use') != ids['USE']:
            err(f'{where}: BlockType.Interactions.Use should be {ids["USE"]}')
        states = list((bt.get('State', {}).get('Definitions', {}) or {}).keys())
        rs = bt.get('ConnectedBlockRuleSet', {})
        tid = rs.get('TemplateShapeAssetId')
        if k['shape'] == 'DEVICE':
            if states != k['looks']:
                err(f'{where}: states {states} but {kname}.looks is {k["looks"]}')
            if k['looks']:
                first = bt['State']['Definitions'][k['looks'][0]]
                if first.get('CustomModel', bt.get('CustomModel')) != bt.get('CustomModel'):
                    err(f'{where}: the base model is not the first look\'s ({k["looks"][0]}) model')
            if bt.get('VariantRotation') not in ('NESW', None, 'None'):
                err(f'{where}: devices must turn about the vertical axis only (NESW), the face tags are '
                    f'only un-rotated by yaw')
            if not k['ports']:
                err(f'{kname}: could not read the ports from "{k["ports_text"]}"')
            elif tid in templates:
                check_template(tid, templates[tid], {f: TAG[c] for f, c in k['ports'].items()})
            else:
                err(f'{where}: device without a port template')
        else:
            if k['looks']:
                err(f'{kname}: {k["shape"]} kinds with looks are not supported by the assets')
            if tid in templates:
                shapes = check_template(tid, templates[tid], chain_tag=CHAIN_TAG.get(kname) if kname != 'TANK'
                                        else None)
                if kname == 'TANK':
                    for sname, s in templates[tid]['Shapes'].items():
                        ft = {NAME_FACE.get(f) for f, v in s.get('FaceTags', {}).items() if 'PipeConnection' in v}
                        if ft != set('WENSUD'):
                            err(f'template {tid}/{sname}: a tank shows water ports on every face')
                pats = rs.get('TemplateShapeBlockPatterns', {})
                if set(pats) != shapes:
                    err(f'{where}: patterns for {sorted(set(pats))} but template {tid} has {sorted(shapes)}')
            else:
                err(f'{where}: {k["shape"]} block without a connected-block template')
    for iid, (path, it) in items.items():
        comp = it.get('BlockType', {}).get('BlockEntity', {}).get('Components', {}).get(ids['COMPONENT'])
        if comp and iid not in by_block:
            err(f'{rel(path)}: has a {ids["COMPONENT"]} component but is no ElementKind block')
        if comp and comp.get('Kind') not in {k['id'] for k in kinds.values() if k['block']}:
            err(f'{rel(path)}: Kind {comp.get("Kind")} is no ElementKind with a block')
    mm = items.get(ids['MULTIMETER'])
    if not mm:
        err(f'no item JSON for the multimeter {ids["MULTIMETER"]}')
    elif mm[1].get('Interactions', {}).get('Secondary') != ids['PROBE']:
        err(f'{rel(mm[0])}: Interactions.Secondary should be {ids["PROBE"]}')
    for rid in (ids['USE'], ids['PROBE']):
        if not any(os.path.basename(p) == rid + '.json' for p in data):
            notes.append(f'root interaction {rid} is not in this tree (agent B provides it)')

    # ---------------------------------------------------------------- templates nobody uses
    used_t = {((it.get('BlockType') or {}).get('ConnectedBlockRuleSet') or {}).get('TemplateShapeAssetId')
              for _, it in items.values()}
    for tid in templates:
        if tid not in used_t:
            warn(f'template {tid} is not used by any item')

    # ---------------------------------------------------------------- models and textures
    for p, d in data.items():
        if p.endswith('.blockymodel'):
            check_model_structure(p, d)
    for model, texs in sorted(model_textures.items()):
        mp = common_path(model)
        m = data.get(mp)
        if m is None:
            continue
        faces = model_faces(m)
        for tx in sorted(texs):
            w, h, _, _ = png(common_path(tx))
            bad = [f for f in faces if f[2] < 0 or f[3] < 0 or f[2] + f[4] > w or f[3] + f[5] > h]
            for node, face, x, y, fw, fh in bad[:5]:
                err(f'{model}: node {node} face {face} uses {x},{y} {fw}x{fh}, outside {tx} ({w}x{h})')
            if len(bad) > 5:
                err(f'{model}: {len(bad) - 5} more faces outside {tx}')
    for anim, models in sorted(model_anims.items()):
        a = data.get(common_path(anim), {})
        for model in sorted(models):
            names = set(model_node_names(data.get(common_path(model), {})))
            for node in a.get('nodeAnimations', {}):
                if node not in names:
                    err(f'{anim}: animates node {node}, which {model} does not have')
        if not 0 < a.get('duration', 0):
            err(f'{anim}: no duration')
    all_textures = {t for ts in model_textures.values() for t in ts}
    for tx in sorted(all_textures):
        w, h, ct, rows = png(common_path(tx))
        if rows is None:
            notes.append(f'{tx}: PNG format (colour type {ct}) not decoded, pixels not checked')
            continue
        half = sum(1 for r in rows for a in r[3::4] if 0 < a < 255)
        if half:
            (err if tx.startswith('Blocks/Hydrodynamics') or tx.startswith('Items/Hydrodynamics') else warn)(
                f'{tx}: {half} half-transparent pixels (use fully opaque or fully transparent pixels)')

    # ---------------------------------------------------------------- UV templates
    uv_dir = os.path.join(DOCS, 'templates')
    if os.path.isdir(uv_dir):
        for f in sorted(os.listdir(uv_dir)):
            if not f.endswith('_uv.json'):
                continue
            p = os.path.join(uv_dir, f)
            try:
                u = json.load(open(p, encoding='utf-8'))
            except Exception as e:  # noqa: BLE001
                err(f'{rel(p)}: does not parse: {e}')
                continue
            tp = os.path.join(ROOT, *u['texture'].split('/'))
            if not os.path.exists(tp):
                err(f'{rel(p)}: texture {u["texture"]} does not exist')
                continue
            w, h, _, _ = png(tp)
            if [w, h] != [u['width'], u['height']]:
                err(f'{u["texture"]} is {w}x{h} but its layout is {u["width"]}x{u["height"]}: textures must keep '
                    f'their size')
            pp = p[:-5] + '.png'
            if not os.path.exists(pp) or png(pp)[:2] != (w, h):
                err(f'{rel(pp)}: missing or not the size of {u["texture"]}')
            for r in u['rectangles']:
                if r['x'] < 0 or r['y'] < 0 or r['x'] + r['w'] > w or r['y'] + r['h'] > h:
                    err(f'{rel(p)}: rectangle {r} outside the texture')
            for r in u['rectangles']:
                m = data.get(common_path(r['model']))
                if m is None:
                    err(f'{rel(p)}: model {r["model"]} does not exist')
                    break
                if (r['node'], r['face'], r['x'], r['y'], r['w'], r['h']) not in set(model_faces(m)):
                    err(f'{rel(p)}: {r["model"]} {r["node"]} {r["face"]} is not at {r["x"]},{r["y"]} '
                        f'{r["w"]}x{r["h"]} (rerun tools/gen_assets.py)')
                    break

    # ---------------------------------------------------------------- orphans
    for base, dirs, files in os.walk(COMMON):
        for f in files:
            p = os.path.normcase(os.path.abspath(os.path.join(base, f)))
            if p not in used_files and f.endswith(('.blockymodel', '.png', '.blockyanim')):
                r = rel(os.path.join(base, f))
                if '/Icons/' not in r:
                    notes.append(f'not used by any item: {r}')

    # ---------------------------------------------------------------- python caches
    for base, dirs, files in os.walk(ROOT):
        # only the repo's own folders: Playground, run and agent worktrees are not part of it
        for skip in ('.git', 'build', '.gradle', 'node_modules', 'Playground', 'run', '.claude', '.idea'):
            if skip in dirs and (skip not in ('Playground', 'run', '.claude', '.idea') or base == ROOT):
                dirs.remove(skip)
        for dname in dirs:
            if dname == '__pycache__':
                err(f'{rel(os.path.join(base, dname))}: remove it (run Python with -B)')
        for f in files:
            if f.endswith('.pyc'):
                err(f'{rel(os.path.join(base, f))}: remove it (run Python with -B)')

    # ---------------------------------------------------------------- report
    if not os.path.isdir(sound_dir):
        notes.append('Server/Audio/SoundEvents is not in this tree: sound ids were checked against Ids.java only')
    for sid in sorted(sfx - set(sound_events)) if os.path.isdir(sound_dir) else ():
        warn(f'Ids.java names {sid}, but there is no sound event file for it')
    def unique(msgs):
        seen = {}
        for msg in msgs:
            seen[msg] = seen.get(msg, 0) + 1
        return [m + (f' (x{k})' if k > 1 else '') for m, k in seen.items()]

    for n in unique(notes):
        print('note:', n)
    for w in unique(warnings):
        print('warning:', w)
    for e in unique(errors):
        print('ERROR:', e)
    print(f'{len(items)} items, {len(templates)} templates, '
          f'{sum(1 for p in data if p.endswith(".blockymodel"))} models checked: '
          f'{len(errors)} errors, {len(warnings)} warnings')
    return 1 if errors else 0


if __name__ == '__main__':
    sys.exit(main())
