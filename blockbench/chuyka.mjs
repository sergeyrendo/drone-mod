// node blockbench/chuyka.mjs /path/to/Chuyka-Pink.bbmodel (or Chuyka-Graphite.bbmodel)
import {mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';

const project = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const assets = new URL('../src/main/resources/assets/kvn/', import.meta.url);
const save = (path, data) => writeFileSync(new URL(path, assets), data);
const {width, height} = project.resolution;
assert.equal(project.textures.length, 1);
const name = project.textures[0].name.includes('pink') ? 'chuyka_pink' : 'chuyka';
assert(project.groups.every(g => !g.rotation?.some(Boolean)));
const vertices = [], uvs = new Map(), faces = [];
const round = value => +value.toFixed(7);
for (const mesh of project.elements) {
    assert(mesh.type === 'mesh' && !mesh.rotation?.some(Boolean));
    const ids = {};
    for (const [k,v] of Object.entries(mesh.vertices)) {
        const [x,y,z] = v.map((a,i) => a + mesh.origin[i]);
        ids[k] = vertices.push('v ' + [0.5+x/16, y/16, 0.5+z/16].map(round).join(' '));
    }
    for (const face of Object.values(mesh.faces)) {
        assert(face.texture === 0 && [3,4].includes(face.vertices.length));
        faces.push('f ' + face.vertices.map(k => {
            const [u,v] = face.uv[k];
            const uv = 'vt ' + round(u/width) + ' ' + round(1-v/height);
            if (!uvs.has(uv)) uvs.set(uv, uvs.size + 1);
            return ids[k] + '/' + uvs.get(uv);
        }).join(' '));
    }
}
mkdirSync(new URL('models/chuyka/', assets), {recursive:true});
save('textures/block/'+name+'.png', Buffer.from(project.textures[0].source.split(',')[1], 'base64'));
save('models/chuyka/'+name+'.mtl', 'newmtl shell\nKa 0 0 0\nKd 1 1 1\nmap_Kd kvn:block/'+name+'\n');
save('models/chuyka/'+name+'.obj', ['mtllib '+name+'.mtl', ...vertices, ...uvs.keys(),
    'o '+name, 'usemtl shell', ...faces, ''].join('\n'));
const textures = {particle:'kvn:block/'+name};
const held = {rotation:[0,0,0],translation:[0,4,0],scale:[0.7,0.7,0.7]};
save('models/item/'+name+'.json', JSON.stringify({
    loader:'forge:separate_transforms', gui_light:'front', textures,
    perspectives:{gui:{loader:'forge:item_layers',textures:{layer0:'kvn:item/'+name}}},
    base:{loader:'forge:obj',model:'kvn:models/chuyka/'+name+'.obj',automatic_culling:false,
        flip_v:true,ambientocclusion:false,textures,
        display:{thirdperson_righthand:held,thirdperson_lefthand:held,
            firstperson_righthand:held,firstperson_lefthand:held,ground:{scale:[0.6,0.6,0.6]}}}
},null,2)+'\n');
