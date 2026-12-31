// node blockbench/fieldbook.mjs <Fieldbook-16x.bbmodel>
import {readFileSync, writeFileSync, mkdirSync} from 'node:fs';
import assert from 'node:assert/strict';

const m = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const assets = new URL('../src/main/resources/assets/kvn/', import.meta.url);
const save = (file, contents) => writeFileSync(new URL(file, assets), contents);
const hinge = m.groups.find(g => g.name === 'Крышка');
assert.deepEqual(hinge.origin, [0,1.995,-5.235]);
assert.deepEqual(hinge.rotation, [-19,0,0]);
assert(m.groups.every(g => g === hinge || !g.rotation.some(Boolean)));
const moving = new Set();
function walk(node, lid = false) {
    if (typeof node === 'string') {
        if (lid) moving.add(node);
    } else for (const child of node.children) walk(child, lid || node.uuid === hinge.uuid);
}
for (const root of m.outliner) walk(root);
const isLid = e => moving.has(e.uuid);
assert(moving.size && moving.size < m.elements.length);
mkdirSync(new URL('textures/block/fieldbook/', assets), {recursive:true});
const materials = m.textures.map((t,i) => {
    assert.equal(t.width,16);
    assert.equal(t.height,16);
    assert(/^[a-z0-9_]+\.png$/.test(t.name));
    const path = i ? 'block/fieldbook/'+t.name.slice(0,-4) : 'block/laptop';
    save('textures/'+path+'.png', Buffer.from(t.source.split(',')[1], 'base64'));
    return 'newmtl t'+i+'\nKa 0 0 0\nKd 1 1 1\nmap_Kd kvn:'+path+'\n';
});
save('models/hornet/laptop.mtl', materials.join('\n'));

// Local +Z faces the operator. Both parts share the hinge origin, while the
// inventory and dropped item use a static open copy centred in the item frame.
const a = hinge.rotation[0] * Math.PI / 180;
const round = x => +x.toFixed(8);
function exportMesh(name, elements, item = false) {
    const vertices = [], uv = new Map(), groups = m.textures.map(() => []);
    for (const e of elements) {
        assert(e.type === 'mesh' && !e.rotation.some(Boolean) && e.export);
        const ids = new Map();
        for (const [key, point] of Object.entries(e.vertices)) {
            let [x,y,z] = point.map((v,i) => v+e.origin[i]-hinge.origin[i]);
            if (item) {
                if (isLid(e)) [y,z] = [y*Math.cos(a)-z*Math.sin(a), y*Math.sin(a)+z*Math.cos(a)];
                y -= 4.35;
                z -= 3.75;
            }
            ids.set(key, vertices.push('v '+[x,y,z].map(v => round(.5+v/16)).join(' ')));
        }
        for (const f of Object.values(e.faces)) {
            assert([3,4].includes(f.vertices.length));
            groups[f.texture].push('f '+f.vertices.map(k => {
                assert(ids.has(k));
                const [u,v] = f.uv[k];
                const line = 'vt '+round(u/16)+' '+round(1-v/16);
                if (!uv.has(line)) uv.set(line, uv.size+1);
                return ids.get(k)+'/'+uv.get(line);
            }).join(' '));
        }
    }
    const obj = ['mtllib laptop.mtl', ...vertices, ...uv.keys(), 'o '+name];
    groups.forEach((faces,i) => { if (faces.length) obj.push('usemtl t'+i, ...faces); });
    save('models/hornet/'+name+'.obj', obj.join('\n')+'\n');
    console.log(name,elements.length,'meshes',vertices.length,'vertices',groups.flat().length,'faces');
}
exportMesh('keyboard',m.elements.filter(e => !isLid(e)));
exportMesh('lid',m.elements.filter(isLid));
exportMesh('laptop',m.elements,true);
