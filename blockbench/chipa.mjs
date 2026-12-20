// node blockbench/chipa.mjs /path/to/Chipa-16x.bbmodel
import {mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';

const model = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const assets = new URL('../src/main/resources/assets/kvn/', import.meta.url);
const save = (path, data) => writeFileSync(new URL(path, assets), data);
const json = (path, data) => save(path, JSON.stringify(data) + '\n');
const round = value => +value.toFixed(7);
const {width, height} = model.resolution;
mkdirSync(new URL('models/chipa/', assets), {recursive:true});
save('textures/block/chipa.png', Buffer.from(model.textures[0].source.split(',')[1], 'base64'));

const names = ['Сеткомёт', 'Кассета', 'Спуск', 'Кольцо', 'Сетка'];
const parts = names.map(name => model.groups.find(g => g.name === name));
const elements = new Map(model.elements.map(e => [e.uuid,e]));
const meshes = parts.map(() => []);
function visit(node, parent) {
    if (typeof node === 'string') {
        meshes[parent].push(elements.get(node));
        elements.delete(node);
        return;
    }
    const group = model.groups.find(g => g.uuid === node.uuid);
    assert(!group.rotation.some(Boolean));
    const i = parts.indexOf(group);
    for (const child of node.children) visit(child, i < 0 ? parent : i);
}
for (const node of model.outliner) visit(node, -1);
assert(elements.size === 0 && meshes.every(list => list.length));

function track(group, clip) {
    const animator = model.animations.find(a => a.name === clip).animators[group.uuid];
    const channels = {};
    for (const key of animator.keyframes) {
        assert(key.interpolation === 'linear');
        const point = key.data_points[0];
        (channels[key.channel] ??= []).push([key.time, +point.x, +point.y, +point.z]);
    }
    for (const keys of Object.values(channels)) keys.sort((a,b) => a[0]-b[0]);
    return channels;
}
const gun = ([x,y,z]) => [x/16, (y-4)/16, z/16];
json('animations/chipa.json', parts.slice(0,4).map(group => ({
    pivot: gun(group.origin).map(round), shoot: track(group,'shoot'), reload: track(group,'reload')
})));
// The server integrates flight in world space. Keep the clip's spin and unfolding on both sides.
const {scale,rotation} = track(parts[4], 'shoot');
json('../../data/kvn/net_flight.json', {scale,rotation});

function exportObj(name, groups, transform) {
    const vertices = [], uv = new Map(), geometry = [], materials = [];
    groups.forEach((list, i) => {
        geometry.push('o part'+i, 'usemtl part'+i);
        materials.push('newmtl part'+i, 'Ka 0 0 0', 'Kd 1 1 1', 'forge_TintIndex '+i, 'map_Kd kvn:block/chipa');
        for (const e of list) {
            assert(e.type === 'mesh' && !e.rotation?.some(Boolean));
            const ids = {};
            for (const [k,v] of Object.entries(e.vertices)) {
                const xyz = transform(v.map((x,j) => x + e.origin[j]));
                ids[k] = vertices.push('v '+xyz.map(x => round(x+0.5)).join(' '));
            }
            for (const face of Object.values(e.faces)) {
                assert(face.texture === 0 && [3,4].includes(face.vertices.length));
                geometry.push('f '+face.vertices.map(k => {
                    const [u,v] = face.uv[k];
                    const key = 'vt '+round(u/width)+' '+round(1-v/height);
                    if (!uv.has(key)) uv.set(key,uv.size+1);
                    return ids[k]+'/'+uv.get(key);
                }).join(' '));
            }
        }
    });
    save('models/chipa/'+name+'.mtl',materials.join('\n')+'\n');
    save('models/chipa/'+name+'.obj',['mtllib '+name+'.mtl', ...vertices,...uv.keys(),...geometry,''].join('\n'));
    console.log(name,vertices.length,'vertices',geometry.length-2*groups.length,'faces');
}

exportObj('chipa',meshes.slice(0,4),gun);
// Thicken each thread around its own centreline to keep the weave visible at a distance.
for (const thread of meshes[4].filter(e => e.name.endsWith('плетение'))) {
    const points = Object.values(thread.vertices);
    for (const [k,v] of Object.entries(thread.vertices)) {
        const section = points.filter(p => Math.hypot(p[0]-v[0],p[1]-v[1],p[2]-v[2]) < 0.021);
        thread.vertices[k] = v.map((x,i) => x + 0.6*(x-section.reduce((s,p) => s+p[i],0)/section.length));
    }
}
const local = xyz => xyz.map((v,i) => v-parts[4].origin[i]);
exportObj('net',[meshes[4]],xyz => local(xyz).map(v => v/16));
// Bend the outer rows down over the rotor tips. A second inverted half closes the underside.
exportObj('wrap',[meshes[4]],xyz => {
    const [x,y,z] = local(xyz);
    const u = y/0.632, v = z/0.632;
    const edge = Math.max(Math.abs(u), Math.abs(v));
    const fold = Math.max(0, (edge-0.60)/0.40);
    const height = 0.94 + x*0.42 - fold*fold*0.9;
    const radius = 1.21 - 0.24*fold*fold;
    return [u*radius,height,v*radius];
});
