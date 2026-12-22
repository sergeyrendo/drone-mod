// node blockbench/wings.mjs <directory containing Булава and Ланцет>
import assert from 'node:assert/strict';
import {readFileSync, writeFileSync} from 'node:fs';
import {join} from 'node:path';

const assets = new URL('../src/main/resources/assets/kvn/', import.meta.url);
const save = (path, data) => writeFileSync(new URL(path, assets), data);
const json = (name, data) => save('models/' + name + '.json', JSON.stringify(data, null, 2) + '\n');
const read = path => JSON.parse(readFileSync(join(process.argv[2], path + '.bbmodel'), 'utf8'));
const round = value => +value.toFixed(7);

function item(id, model, template) {
    // Keep the handheld and fixed-item transforms consistent with Hornet.
    const data = JSON.parse(readFileSync(new URL('models/item/' + template + '.json', assets), 'utf8'));
    data.textures = model.textures;
    data.perspectives.gui.textures.layer0 = 'kvn:item/' + id;
    data.base = {...model, display:data.base.display};
    json('item/' + id, data);
}

function exportModel(id, project, parts, pivot) {
    const {width, height} = project.resolution;
    assert.equal(project.textures.length, 1);
    assert(!project.groups.some(g => g.rotation?.some(Boolean)));
    const vertices = [], uv = new Map(), geometry = [];
    for (const [part, meshes] of Object.entries(parts)) {
        assert(meshes.length);
        geometry.push('o ' + part, 'usemtl shell');
        for (const mesh of meshes) {
            assert(mesh.type === 'mesh' && !mesh.rotation?.some(Boolean), mesh.name);
            const indices = new Map();
            for (const [key, p] of Object.entries(mesh.vertices)) {
                const [x,y,z] = p.map((v,i) => v + mesh.origin[i]);
                // In Blockbench the nose faces north. In flight it points along local +Z.
                const point = [0.5 - x/16, 0.5 + (y-pivot)/16, 0.5 - z/16];
                indices.set(key, vertices.push('v ' + point.map(round).join(' ')));
            }
            for (const face of Object.values(mesh.faces)) {
                assert(face.texture === 0 && [3,4].includes(face.vertices.length));
                geometry.push('f ' + face.vertices.map(key => {
                    const [u,v] = face.uv[key];
                    assert(indices.has(key) && u >= 0 && u <= width && v >= 0 && v <= height);
                    const coord = 'vt ' + round(u/width) + ' ' + round(1 - v/height);
                    if (!uv.has(coord)) uv.set(coord, uv.size + 1);
                    return indices.get(key) + '/' + uv.get(coord);
                }).join(' '));
            }
        }
    }

    const path = 'models/hornet/' + id;
    const texture = 'kvn:block/' + id;
    save('textures/block/' + id + '.png', Buffer.from(project.textures[0].source.split(',')[1], 'base64'));
    save(path + '.mtl', 'newmtl shell\nKa 0 0 0\nKd 1 1 1\nmap_Kd ' + texture + '\n');
    save(path + '.obj', ['mtllib ' + id + '.mtl', ...vertices, ...uv.keys(), ...geometry, ''].join('\n'));
    return {loader:'neoforge:obj', model:'kvn:' + path + '.obj', automatic_culling:false,
        flip_v:true, ambientocclusion:false, textures:{particle:texture}};
}

let frameMeshes, frameModel;
for (const [folder, name] of [['Булава','Bulava'], ['Ланцет','Lancet']]) {
    const id = name.toLowerCase();
    const plane = read(folder + '/' + name + '-Mesh');
    const launcher = read(folder + '/Пусковые/Launcher-' + name + '-16x');
    const blade = e => e.name.startsWith('Лопасть ');
    const model = exportModel(id, plane, {
        airframe:plane.elements.filter(e => !blade(e)),
        propeller:plane.elements.filter(blade)
    }, 6);
    item(id, model, 'hornet');
    json('hornet/' + id + '_airframe', {...model, visibility:{propeller:false}});
    json('hornet/' + id + '_propeller', {...model, visibility:{airframe:false}});

    // Both launcher projects contain the same empty rail plus a transformed copy of
    // the aircraft. Keep only the rail so loading and unloading can swap the plane.
    const aircraftIds = new Set(plane.elements.map(e => e.uuid));
    const frame = launcher.elements.filter(e => !aircraftIds.has(e.uuid));
    assert.equal(launcher.elements.length - frame.length, plane.elements.length);
    if (!frameModel) {
        frameMeshes = frame;
        frameModel = exportModel('wing_launcher', launcher, {frame}, 18);
    } else assert.deepEqual(frame, frameMeshes, 'Launcher meshes or UVs differ');
    item(id + '_launcher', frameModel, 'hornet_launcher');
}
