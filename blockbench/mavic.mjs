// node blockbench/mavic.mjs <directory containing the supplied Mavic projects>
import {readFileSync, writeFileSync, mkdirSync} from 'node:fs';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import assert from 'node:assert/strict';

const assets = fileURLToPath(new URL('../src/main/resources/assets/kvn/', import.meta.url));
const dir = process.argv[2];
const read = name => JSON.parse(readFileSync(join(dir, name + '.bbmodel'), 'utf8'));
const standard = read('Mavic-3T'), promo = read('Mavic-3T-Promo'), rc = read('Пульты/DJI-RC-Pro');
const round = x => +x.toFixed(7);
const save = (path, data) => writeFileSync(join(assets, path), data);
mkdirSync(join(assets,'models/mavic'), {recursive:true});

function exportMeshes(project, name, elements, transform) {
    const {width, height} = project.resolution;
    const texture = project === rc ? 'rc_pro' : project === promo ? 'mavic_promo' : 'mavic';
    const verts = [], uvs = new Map(), faces = [];
    for (const e of elements) {
        assert(!e.rotation?.some(Boolean));
        const indices = new Map();
        for (const [k,v] of Object.entries(e.vertices)) {
            const point = transform(v.map((x,i) => x + e.origin[i]));
            indices.set(k, verts.push('v ' + point.map(round).join(' ')));
        }
        for (const f of Object.values(e.faces)) {
            assert(f.texture === 0 && [3,4].includes(f.vertices.length));
            faces.push('f ' + f.vertices.map(k => {
                const [u,v] = f.uv[k];
                const uv = 'vt ' + round(u/width) + ' ' + round(1-v/height);
                if (!uvs.has(uv)) uvs.set(uv, uvs.size + 1);
                return indices.get(k) + '/' + uvs.get(uv);
            }).join(' '));
        }
    }
    const model = 'mavic/' + name;
    save('models/' + model + '.obj', ['mtllib ' + texture + '.mtl', ...verts, ...uvs.keys(),
        'o ' + name, 'usemtl shell', ...faces, ''].join('\n'));
    const json = {loader:'forge:obj', model:'kvn:models/' + model + '.obj', automatic_culling:false,
        flip_v:true, ambientocclusion:false, textures:{particle:'kvn:block/' + texture}};
    const item = ['mavic','mavic_promo','rc_pro','grenade','grenade_finned','grenade_vog'].includes(name);
    if (item) {
        const hand = {rotation:[10, 170, 0], scale:[0.6,0.6,0.6]};
        json.display = {thirdperson_righthand:hand,thirdperson_lefthand:hand,ground:{scale:[0.48,0.48,0.48]}};
    }
    const output = item ? {
        loader:'forge:separate_transforms', gui_light:'front', textures:json.textures,
        perspectives:{gui:{loader:'forge:item_layers',textures:{layer0:'kvn:item/' + name}}}, base:json
    } : json;
    save('models/' + (item ? 'item/' + name : model) + '.json',JSON.stringify(output,null,2)+'\n');
}

for (const [model,name] of [[standard,'mavic'],[promo,'mavic_promo'],[rc,'rc_pro']]) {
    save('textures/block/' + name + '.png',Buffer.from(model.textures[0].source.split(',')[1],'base64'));
    save('models/mavic/' + name + '.mtl','newmtl shell\nKa 0 0 0\nKd 1 1 1\nmap_Kd kvn:block/' + name + '\n');
}
const aircraft = ([x,y,z]) => [0.5+x/40,0.5+(y-4.9)/40,0.5+z/40];
const kit = ([x,y,z]) => aircraft([x,y-6.93,z]);
const radio = ([x,y,z]) => [0.5+x/24,0.5-z/24,0.5+(y-4.43)/24];
const rotors = [24,33,42,51];
const sticks = [10,12];
assert(rotors.every(i => standard.elements[i].name.startsWith('Держатель') &&
    [1,2].every(offset => standard.elements[i+offset].name.startsWith('Лопасть'))));
assert(sticks.every(i => rc.elements[i].name.startsWith('Стик')));
assert(promo.elements[54].name === 'Разомкнутый обод' && promo.elements.length === 65);
exportMeshes(standard,'mavic',standard.elements.slice(0,54),aircraft);
exportMeshes(promo,'mavic_promo',promo.elements,([x,y,z])=>[0.5+x/40,0.5+(y-7.7)/40,0.5+z/40]);
assert(standard.elements[13].name === 'Амортизатор и рама' && standard.elements[17].name === 'Тепловизор');
exportMeshes(standard,'frame',standard.elements.slice(0,54).filter((_,i)=>(i<13 || i>17) && !rotors.some(r=>i>=r && i<r+3)),aircraft);
exportMeshes(standard,'gimbal',[standard.elements[13]],aircraft);
exportMeshes(standard,'camera',standard.elements.slice(14,18),aircraft);
rotors.forEach((start,i)=>exportMeshes(standard,'rotor'+i,standard.elements.slice(start,start+3),aircraft));
exportMeshes(promo,'rack',promo.elements.slice(54,60),kit);
promo.elements.slice(60).forEach((e,i)=>exportMeshes(promo,'slot'+i,[e],kit));
['grenade','grenade_finned','grenade_vog'].forEach((name, i) => {
    const mesh = promo.elements[60+i];
    const [cx,cy,cz] = mesh.origin;
    exportMeshes(promo,name,[mesh],([x,y,z])=>[0.5+(x-cx)/8,0.5+(z-cz)/8,0.5-(y-cy)/8]);
});
exportMeshes(rc,'rc_pro',rc.elements,radio);
exportMeshes(rc,'radio',rc.elements.filter((_,i)=>!sticks.includes(i)),radio);
sticks.forEach((index,i)=>exportMeshes(rc,'stick'+i,[rc.elements[index]],radio));
