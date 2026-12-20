"""python blockbench/igla.py <directory with both Igla .bbmodel files>  (requires Pillow)"""
from base64 import b64decode
from io import BytesIO
import json
from pathlib import Path
import sys

from PIL import Image

assets = Path(__file__).resolve().parents[1] / 'src/main/resources/assets/kvn'
folder = assets / 'models/igla'
folder.mkdir(exist_ok=True)


def save(path, lines):
    path.write_text('\n'.join(lines) + '\n', encoding='utf8', newline='\n')


def export(source, name):
    model = json.loads((Path(sys.argv[1]) / f'Igla-{source}.bbmodel').read_text(encoding='utf8'))
    atlas = Image.new('RGBA', (128, 128))
    assert len(model['textures']) <= 64
    for i, texture in enumerate(model['textures']):
        tile = Image.open(BytesIO(b64decode(texture['source'].split(',')[1])))
        assert tile.size == (16, 16)
        atlas.paste(tile, (16 * (i % 8), 16 * (i // 8)))
    atlas.save(assets / f'textures/block/{name}.png')

    groups = {g['uuid']: g for g in model['groups']}
    meshes = {e['uuid']: e for e in model['elements']}
    clips = {a['name']: a['animators'] for a in model.get('animations', [])}
    # Collapse rigid children into the nearest animated parent. Keep original bone pivots.
    bones = [dict(part='BODY', parent=-1, pivot=[0, 0, 0], clips={})]
    faces = [[]]
    vertices, uv_indices = [], {}

    def point(x, y, z):
        return [round(x / 16, 7), round((y - 4.8) / 16, 7), round(z / 16, 7)]

    def mesh(element, index):
        assert element['type'] == 'mesh' and not any(element['rotation'])
        indices = {}
        for key, v in element['vertices'].items():
            xyz = point(*(x + o for x, o in zip(v, element['origin'])))
            vertices.append('v ' + ' '.join(str(round(x + 0.5, 7)) for x in xyz))
            indices[key] = len(vertices)
        for f in element['faces'].values():
            assert len(f['vertices']) in (3, 4)
            tile = f['texture']
            refs = []
            for key in f['vertices']:
                u, v = f['uv'][key]
                # Inset the edge of each tile to keep neighbouring materials out of the UVs.
                u = (tile % 8 + (0.25 + 15.5 * u / 16) / 16) / 8
                v = (tile // 8 + (0.25 + 15.5 * v / 16) / 16) / 8
                uv = f'vt {u:.7f} {1-v:.7f}'
                refs.append(f'{indices[key]}/{uv_indices.setdefault(uv, len(uv_indices) + 1)}')
            faces[index].append('f ' + ' '.join(refs))

    def visit(node, parent):
        if isinstance(node, str):
            mesh(meshes.pop(node), parent)
            return
        uid = node['uuid']
        group = groups[uid]
        assert not any(group['rotation'])
        animation = {}
        for clip, tracks in clips.items():
            if uid not in tracks:
                continue
            channels = {}
            for key in tracks[uid]['keyframes']:
                assert key['interpolation'] == 'linear'
                values = [round(float(key['data_points'][0][axis]), 6) for axis in 'xyz']
                channels.setdefault(key['channel'], []).append([key['time'], *values])
            animation[clip] = channels
        if animation:
            link = 0
            if group['name'].startswith('Ремень •'):
                # The client solves the strap chain instead of repeating baked motion.
                part = 'SLING'
                link = int(group['name'].split()[-1])
                animation.clear()
            elif group['name'] == 'Конец ремня':
                part = 'TAIL'
            elif group['name'] == 'Крючок':
                part = 'TRIGGER'
            elif 'scale' in animation['fire']:
                part = 'ROUND'
            else:
                part = 'COVER'
                assert animation['prepare'] == animation['fire']
                del animation['fire']
            bones.append(dict(part=part, link=link, parent=parent, pivot=point(*group['origin']), clips=animation))
            faces.append([])
            parent = len(bones) - 1
        for child in node['children']:
            visit(child, parent)

    for root in model['outliner']:
        visit(root, 0)
    assert not meshes and all(faces)
    materials, geometry = [], []
    for i, part in enumerate(faces):
        # Tint indices survive Forge's OBJ bake, so the renderer can recover each part.
        materials.extend([f'newmtl part{i}', 'Ka 0 0 0', 'Kd 1 1 1', f'forge_TintIndex {i}', f'map_Kd kvn:block/{name}'])
        geometry.extend([f'o part{i}', f'usemtl part{i}', *part])
    save(folder / f'{name}.mtl', materials)
    save(folder / f'{name}.obj', [f'mtllib {name}.mtl', *vertices, *uv_indices, *geometry])
    if clips:
        (assets / 'animations').mkdir(exist_ok=True)
        save(assets / 'animations/igla.json', [json.dumps(bones, separators=(',', ':'))])
    print(name, len(vertices), 'vertices,', sum(map(len, faces)), 'faces,', len(bones), 'parts')


export('Loaded', 'igla')
export('Missile', 'igla_missile')
