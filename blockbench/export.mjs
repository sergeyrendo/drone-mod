// Refresh the Forge resources after editing the meshes in Blockbench 5.
// Run with Node.js from any directory. Projects share material names.
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import assert from 'node:assert/strict';

const here = dirname(fileURLToPath(import.meta.url));
const assets = join(here, '../src/main/resources/assets/kvn');
const images = new Map();
const light = { mint: 1, led: 1, amber: 1, indicator: 1, lcd: 0.65 };
const fmt = x => +x.toFixed(7);

function readTexture(t) {
    assert.match(t.name, /^[a-z0-9_]+\.png$/);
    assert.match(t.source, /^data:image\/png;base64,/);
    const data = Buffer.from(t.source.split(',')[1], 'base64');
    assert.equal(data.readUInt32BE(16), 16, t.name);
    assert.equal(data.readUInt32BE(20), 16, t.name);
    if (images.has(t.name)) {
        assert(images.get(t.name).equals(data), 'Different textures share the name ' + t.name);
    }
    images.set(t.name, data);
    return t.name.slice(0, -4);
}

// Forge toggles OBJ parts by name. Ignore editor visibility so hidden pods
// are available in game even when only one is shown in Blockbench.
function podParts(model, project) {
    const groups = new Map(model.groups.map(g => [g.uuid, g.name]));
    const parts = new Map();
    const required = new Set(['pod_standard', 'pod_og7v', 'pod_tbg7v']);
    function walk(nodes, part) {
        for (const node of nodes) {
            if (typeof node === 'string') {
                parts.set(node, part);
                continue;
            }
            const suffix = groups.get(node.uuid).split(' / ').at(-1);
            const pod = suffix.startsWith('pod_');
            if (pod) assert(required.delete(suffix), 'Unknown or duplicate pod group: ' + suffix);
            const indicator = project === 'fiber_modem' && ['linked', 'idle'].includes(suffix);
            walk(node.children, pod || indicator ? suffix : part);
        }
    }
    walk(model.outliner, project);
    if (project === 'kvn') assert(!required.size, 'Missing groups: ' + [...required]);
    return parts;
}

// BB mesh vertices are relative to the element pivot. OBJ coordinates for
// Forge are in blocks, measured from the lower north-west corner.
function bake(project, path, scale, offsetY) {
    if (process.argv.length > 2 && !process.argv.slice(2).includes(project)) return;
    const model = JSON.parse(readFileSync(join(here, project + '.bbmodel'), 'utf8'));
    const names = model.textures.map(readTexture);
    const vertices = [], uv = new Map(), parts = new Map();
    const membership = podParts(model, project);
    for (const obj of [...model.groups, ...model.elements]) {
        assert(!obj.rotation?.some(Boolean), 'Bake rotations before export: ' + obj.name);
    }
    for (const mesh of model.elements) {
        if (mesh.export === false) continue;
        assert.equal(mesh.type, 'mesh', 'Convert to mesh: ' + mesh.name);
        const part = membership.get(mesh.uuid);
        assert(part, 'Missing outliner entry: ' + mesh.name);
        if (!parts.has(part)) parts.set(part, new Map());
        const faces = parts.get(part);
        const indices = new Map();
        for (const [key, v] of Object.entries(mesh.vertices)) {
            const p = v.map((x, i) => (x + mesh.origin[i]) / scale + (i === 1 ? offsetY : 0.5));
            assert(p.every(Number.isFinite), mesh.name);
            indices.set(key, vertices.push('v ' + p.map(fmt).join(' ')));
        }
        for (const f of Object.values(mesh.faces)) {
            const name = names[f.texture];
            assert(name && [3, 4].includes(f.vertices.length), mesh.name);
            const refs = f.vertices.map(key => {
                const [u, v] = f.uv[key];
                assert(indices.has(key) && u >= 0 && u <= 16 && v >= 0 && v <= 16, mesh.name);
                const pair = fmt(u / 16) + ' ' + fmt(1 - v / 16);
                if (!uv.has(pair)) uv.set(pair, uv.size + 1);
                return indices.get(key) + '/' + uv.get(pair);
            });
            if (!faces.has(name)) faces.set(name, []);
            faces.get(name).push('f ' + refs.join(' '));
        }
    }

    const base = join(assets, 'models', path);
    const obj = ['mtllib ' + path.split('/').pop() + '.mtl', ...vertices,
        ...Array.from(uv.keys(), pair => 'vt ' + pair)];
    const mtl = [];
    const materials = new Set();
    for (const [part, faces] of parts) {
        obj.push('o ' + part);
        for (const [name, polygons] of faces) {
            obj.push('usemtl ' + name, ...polygons);
            materials.add(name);
        }
    }
    for (const name of materials) {
        const k = light[name] ?? 0;
        mtl.push('newmtl ' + name, `Ka ${k} ${k} ${k}`, 'Kd 1 1 1', 'map_Kd kvn:block/' + name, '');
    }
    mkdirSync(dirname(base), { recursive: true });
    writeFileSync(base + '.obj', obj.join('\n') + '\n');
    writeFileSync(base + '.mtl', mtl.join('\n'));
    console.log(project, model.elements.length, 'meshes,', vertices.length, 'vertices');
}

bake('kvn', 'block/drone', 32, 0);
bake('tx12', 'item/controller', 31, 0.035);
// The head center is at Y=4 in Blockbench. The head display scale cancels vanilla's 0.625.
bake('fpv_goggles', 'item/fpv_goggles', 16, 0.25);
bake('fiber_modem', 'block/fiber_modem', 16, 0);
bake('fiber_optic_cable', 'item/fiber_optic_cable', 18, 0.5);
assert(images.size, 'Expected a Blockbench project name: kvn, tx12, fpv_goggles, fiber_modem, fiber_optic_cable');
mkdirSync(join(assets, 'textures/block'), { recursive: true });
for (const [name, data] of images) writeFileSync(join(assets, 'textures/block', name), data);

