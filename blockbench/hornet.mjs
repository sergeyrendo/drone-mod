// node blockbench/hornet.mjs <directory containing Hornet, DARTS and Оборудование>
import {readFileSync, writeFileSync, mkdirSync} from 'node:fs';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import assert from 'node:assert/strict';

const assets = fileURLToPath(new URL('../src/main/resources/assets/kvn/', import.meta.url));
const save = (path, data) => writeFileSync(join(assets, path), data);
mkdirSync(join(assets, 'models/hornet'), {recursive:true});

function read(name, path) {
    const m = JSON.parse(readFileSync(join(process.argv[2], path + '.bbmodel'), 'utf8'));
    assert.equal(m.textures.length, 1);
    save('textures/block/' + name + '.png', Buffer.from(m.textures[0].source.split(',')[1], 'base64'));
    save('models/hornet/' + name + '.mtl', 'newmtl shell\nKa 0 0 0\nKd 1 1 1\nmap_Kd kvn:block/' + name + '\n');
    return {...m, texture:name};
}

// Corner bits select the upper x, y, z coordinates of a Blockbench cube.
const sides = {north:[1,0,2,3], south:[4,5,7,6], west:[0,4,6,2], east:[5,1,3,7],
    up:[6,7,3,2], down:[0,1,5,4]};
function cube(e) {
    const vertices = Array.from({length:8}, (_,n) => e.from.map((v,i) => n & (1<<i) ? e.to[i] : v));
    const faces = [];
    for (const [side,f] of Object.entries(e.faces)) {
        if (f.texture == null) continue;
        assert(!f.rotation);
        const [u,v,r,b] = f.uv, order = sides[side];
        const coords = [[u,b],[r,b],[r,v],[u,v]];
        faces.push({vertices:order, texture:f.texture, uv:Object.fromEntries(order.map((k,i)=>[k,coords[i]]))});
    }
    return {vertices,faces,origin:[0,0,0]};
}

const round = x => +x.toFixed(7);
function exportPart(project, name, elements, transform, display) {
    const {width,height} = project.resolution;
    const verts = [], uvs = new Map(), faces = [];
    for (const element of elements) {
        const e = element.type === 'cube' ? cube(element) : element;
        const ids = {};
        for (const [k,p] of Object.entries(e.vertices)) {
            let point = p.map((a,i)=>a + e.origin[i]);
            if (element.rotation?.some(Boolean)) {
                // Individual cable segments have their own pivots and X/Y rotations.
                const [a,b,c] = element.rotation.map(v=>v*Math.PI/180);
                assert.equal(c,0);
                const [u,v,w] = point.map((n,i)=>n-element.origin[i]);
                const z = v*Math.sin(a)+w*Math.cos(a);
                point = [u*Math.cos(b)+z*Math.sin(b),v*Math.cos(a)-w*Math.sin(a),
                    z*Math.cos(b)-u*Math.sin(b)].map((n,i)=>n+element.origin[i]);
            }
            const [x,y,z] = transform(point, element);
            // The supplied noses point north. Drone's local forward is +Z.
            ids[k] = verts.push('v ' + [0.5-x/16,0.5+y/16,0.5-z/16].map(round).join(' '));
        }
        for (const face of Object.values(e.faces)) {
            assert(face.texture === 0 && [3,4].includes(face.vertices.length));
            faces.push('f ' + face.vertices.map(k => {
                const [u,v] = face.uv[k];
                const uv = 'vt ' + round(u/width) + ' ' + round(1-v/height);
                if (!uvs.has(uv)) uvs.set(uv, uvs.size + 1);
                return ids[k] + '/' + uvs.get(uv);
            }).join(' '));
        }
    }
    const model = 'hornet/' + name;
    save('models/' + model + '.obj', ['mtllib ' + project.texture + '.mtl', ...verts, ...uvs.keys(),
        'o ' + name, 'usemtl shell', ...faces, ''].join('\n'));
    const json = {loader:'forge:obj', model:'kvn:models/' + model + '.obj', automatic_culling:false,
        flip_v:true, ambientocclusion:false, textures:{particle:'kvn:block/' + project.texture}, display};
    const result = display ? {
        loader:'forge:separate_transforms', gui_light:'front', textures:json.textures,
        perspectives:{gui:{loader:'forge:item_layers',textures:{layer0:'kvn:item/'+name}}},
        base:json
    } : json;
    save('models/' + (display ? 'item/' + name : model) + '.json',JSON.stringify(result,null,2)+'\n');
}

function item(rotation, scale) {
    const pose = (rotation, s) => ({rotation, scale:[s,s,s]});
    const held = pose([15,150,0],scale);
    return {gui:pose(rotation,scale),ground:pose([0,0,0],scale*0.65),fixed:pose(rotation,scale),
        firstperson_righthand:held,firstperson_lefthand:held,thirdperson_righthand:held,thirdperson_lefthand:held};
}

const hornet = read('hornet','Hornet/Hornet-Silver-Starlink');
const launcher = read('hornet_launcher','DARTS/Пусковые/Launcher-Frame-16x');
const laptop = read('laptop','Оборудование/Экраны и кабели/Laptop-16x');
const body = ([x,y,z])=>[x,y-6.02,z];
const prop = hornet.elements.find(e=>e.name.includes('Винт'));
assert(prop);
exportPart(hornet,'airframe',hornet.elements.filter(e=>e!==prop),body);
exportPart(hornet,'propeller',[prop],body);
exportPart(hornet,'hornet',hornet.elements,body,item([38,-36,0],0.36));
exportPart(launcher,'hornet_launcher',launcher.elements,([x,y,z])=>[x,y-18,z],item([15,-56,0],0.19));

const hinge = laptop.groups.find(g=>g.name.includes('Крышка'));
const ids = new Set();
function collect(node) {
    if (typeof node === 'string') ids.add(node);
    else node.children.forEach(collect);
}
collect(laptop.outliner.find(n=>n.uuid===hinge.uuid));
const lid = e=>ids.has(e.uuid);
assert.equal(laptop.elements.filter(lid).length,58);
const relative = p=>p.map((x,i)=>x-hinge.origin[i]);
exportPart(laptop,'keyboard',laptop.elements.filter(e=>!lid(e)),relative);
exportPart(laptop,'lid',laptop.elements.filter(lid),relative);
exportPart(laptop,'laptop',laptop.elements, (p,e)=>{
    const [x,y,z]=relative(p);
    const a=lid(e) ? hinge.rotation[0]*Math.PI/180 : 0;
    return [x,y*Math.cos(a)-z*Math.sin(a)-3,y*Math.sin(a)+z*Math.cos(a)+4];
},item([18,-28,0],0.79));

const desk = read('display','Оборудование/Экраны и кабели/Display-USB-C-HDMI-16x');
function group(name) {
    const uuid = desk.groups.find(g=>g.name===name).uuid;
    function find(nodes) {
        for (const n of nodes) {
            if (typeof n === 'string') continue;
            if (n.uuid===uuid) return n;
            const child = find(n.children);
            if (child) return child;
        }
    }
    ids.clear();
    collect(find(desk.outliner));
    const elements = desk.elements.filter(e=>ids.has(e.uuid));
    assert(elements.length);
    return elements;
}
const panel = ([x,y,z])=>[x+27,y,z-5.4];
exportPart(desk,'monitor',group('02  Монитор').filter(e=>e.name!=='Дублирование'),
    p=>panel(p).map((v,i)=>i===1?v-10.31:v),item([12,-24,0],0.55));
exportPart(desk,'usb_socket',group('Видеовыход'),p=>p);
exportPart(desk,'usb_plug',group('Штекер ноутбука'),p=>p);
exportPart(desk,'hdmi_plug',group('Штекер монитора'),panel);
exportPart(desk,'video_cable',group('03  USB-C-HDMI'),([x,y,z])=>[x+14,y-2,z-1],item([55,-30,0],1.2));
