// node blockbench/swift.mjs /path/to/Swift
import {mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import {join} from 'node:path';
import assert from 'node:assert/strict';

const assets = new URL('../src/main/resources/assets/kvn/', import.meta.url);
const save = (path, data) => writeFileSync(new URL(path, assets), data);
const round = value => +value.toFixed(7);
const variants = {
    standard: '', copper: '-Copper', compact: '-Compact', compact_copper: '-Compact-Copper',
    rib_spring: '-Rib-Spring', rib_copper: '-Rib-Copper', tbg_7_copper: '-TBG-7-Copper',
    umber_copper: '-Umber-Copper'
};
mkdirSync(new URL('models/swift/', assets), {recursive: true});

// The same meshes are used in hand and by SwiftModel. Keep the mounting offsets
// in the OBJ and center the loose items with the display transforms only.
function exportPart(name, texture, lists, originY, resolution) {
    const vertices = [], uv = new Map(), faces = [], materials = [];
    const frame = name === 'swift', battery = name === 'swift_battery';
    lists.forEach((list, i) => {
        assert(list.length);
        faces.push('o part'+i, 'usemtl part'+i);
        materials.push('newmtl part'+i, 'Ka 0 0 0', 'Kd 1 1 1');
        if (frame) materials.push('forge_TintIndex '+i);
        materials.push('map_Kd kvn:block/'+texture);
        for (const mesh of list) {
            assert(mesh.type === 'mesh' && !mesh.rotation?.some(Boolean));
            const ids = {};
            for (const [k,v] of Object.entries(mesh.vertices)) {
                const pos = v.map((x,j) => round(0.5 + (x + mesh.origin[j] - (j === 1 ? originY : 0)) / 24));
                ids[k] = vertices.push('v '+pos.join(' '));
            }
            for (const face of Object.values(mesh.faces)) {
                assert(face.texture === 0 && [3,4].includes(face.vertices.length));
                faces.push('f '+face.vertices.map(k => {
                    assert(ids[k]);
                    const [u,v] = face.uv[k];
                    const key = 'vt '+round(u/resolution.width)+' '+round(1-v/resolution.height);
                    if (!uv.has(key)) uv.set(key,uv.size+1);
                    return ids[k]+'/'+uv.get(key);
                }).join(' '));
            }
        }
    });
    save('models/swift/'+name+'.mtl',materials.join('\n')+'\n');
    save('models/swift/'+name+'.obj',['mtllib '+name+'.mtl', ...vertices,...uv.keys(),...faces,''].join('\n'));

    const item = (size, rotation) => ({
        rotation, translation: [0, round((frame ? 0 : battery ? -2.2 : 2) * size), 0],
        scale: [size,size,size]
    });
    const first = item(frame ? 0.4 : 0.88, [12, frame ? 0 : -36, 0]);
    const third = item(frame ? 0.46 : 0.9, [68, 0, 0]);
    const textures = {particle: 'kvn:block/'+texture};
    const model = {
        loader:'neoforge:separate_transforms', gui_light:'front', textures,
        perspectives:{gui:{loader:'neoforge:item_layers',textures:{layer0:'kvn:item/'+name}}},
        base:{
            loader:'neoforge:obj', model:'kvn:models/swift/'+name+'.obj',
            automatic_culling:false, flip_v:true, ambientocclusion:false, textures,
            display:{
                firstperson_righthand:first, firstperson_lefthand:first,
                thirdperson_righthand:third, thirdperson_lefthand:third,
                ground:item(frame ? 0.38 : 0.65, [0,0,0]),
                fixed:item(frame ? 0.55 : 0.92, frame ? [70,0,0] : [0,90,0])
            }
        }
    };
    save('models/item/'+name+'.json',JSON.stringify(model,null,2)+'\n');
    console.log(name,vertices.length,'vertices',faces.length-2*lists.length,'faces');
}

for (const [id,suffix] of Object.entries(variants)) {
    const model = JSON.parse(readFileSync(join(process.argv[2], 'Swift-FPV'+suffix+'.bbmodel'), 'utf8'));
    const texture = 'swift_'+id;
    const elements = new Map(model.elements.map(e => [e.uuid,e]));
    const groups = new Map(model.groups.map(g => [g.uuid,g]));
    const frame = [], battery = [], pod = [], rotors = [[],[],[],[]];
    const originY = model.groups.find(g => g.name.startsWith('01 ')).origin[1];
    function visit(node, list) {
        if (typeof node === 'string') {
            assert(elements.has(node));
            list.push(elements.get(node));
            elements.delete(node);
            return;
        }
        const group = groups.get(node.uuid);
        assert(!group.rotation.some(Boolean));
        const code = group.name.slice(0,2);
        const rotor = ['FL','FR','RL','RR'].indexOf(code);
        if (rotor >= 0) list = rotors[rotor];
        if (code === '04') list = battery;
        if (group.name === 'Нижние модули') list = pod;
        for (const child of node.children) visit(child,list);
    }
    for (const node of model.outliner) visit(node,frame);
    assert.equal(elements.size,0);
    assert.equal(model.textures.length,1);
    save('textures/block/'+texture+'.png', Buffer.from(model.textures[0].source.split(',')[1], 'base64'));
    if (id === 'standard') {
        exportPart('swift',texture,[frame,...rotors],originY,model.resolution);
        exportPart('swift_battery',texture,[battery],originY,model.resolution);
    }
    exportPart(texture,texture,[pod],originY,model.resolution);
}
