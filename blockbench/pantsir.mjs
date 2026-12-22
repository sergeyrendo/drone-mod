// node blockbench/pantsir.mjs path/to/Pantsir-S1-QMP.bbmodel
import {readFileSync, writeFileSync} from 'node:fs';
import {gzipSync} from 'node:zlib';
import assert from 'node:assert/strict';

const model = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const assets = new URL('../src/main/resources/assets/kvn/', import.meta.url);
const groups = new Map(model.groups.map(g => [g.uuid,g]));
const meshes = new Map(model.elements.map(e => [e.uuid,e]));
const parts = new Map();
const zero = [0,0,0];
const {width,height} = model.resolution;
assert.equal(model.textures.length,1);
assert.deepEqual([width,height],[512,512]);

function quad(name,pivot,positions,uv) {
    if (!parts.has(name)) parts.set(name,{pivot,vertices:[]});
    const part = parts.get(name);
    assert.deepEqual(pivot,part.pivot,name);
    for (let i=0; i<4; i++) {
        const j = Math.min(i,positions.length-1);
        const [u,v] = uv[j];
        part.vertices.push(...positions[j].map((x,k) => x-pivot[k]), u/width, v/height);
    }
}

// Bind the parts using the original group pivots. The rest pose is in absolute
// Blockbench coordinates, so child rotations must not be baked into the mesh.
const doors = new Map([
    ['Дверь • водитель',1], ['Дверь отсека • левая',2],
    ['Дверь отсека • правая',3], ['Дверь • пассажир',4]
]);
function visit(node,part='hull',origin=zero) {
    if (typeof node==='string') return mesh(meshes.get(node),part,origin);
    const g = groups.get(node.uuid);
    if (!g.visibility || !g.export) return;
    assert(!g.rotation.some(Boolean));
    const name = g.name, side = g.origin[0] < 0 ? 0 : 1;
    if (doors.has(name)) part='door'+doors.get(name);
    else if (/^0[1-4]  •  (левый|правый)$/.test(name)) part='wheel'+name[1]+side;
    else if (name.startsWith('04   Салон')) part='cabin';
    else if (name==='Рабочие места') part='operators';
    else if (name==='08   Башня') part='turret';
    else if (name.startsWith('Боковой модуль')) part='rack'+side;
    else if (name.startsWith('Подъём пушек')) part='gun'+side;
    else if (name.startsWith('Радар •')) part='radar';
    else if (name.startsWith('Антенна ')) {
        const segment=['основание','изгиб','вершина'].indexOf(name.split(' • ')[1]);
        assert(segment>=0);
        part='whip'+side+segment;
    } else {
        for (const child of node.children) visit(child,part,origin);
        return;
    }
    for (const child of node.children) visit(child,part,g.origin);
}

// Each control is one mesh containing several disconnected solids. Assign
// entire solids so no end cap sticks to the frame as its shaft rotates.
function controlParts(e) {
    const steering=e.name.startsWith('Руль •');
    const gear=e.name.startsWith('КПП •');
    if (!steering && !gear && !e.name.startsWith('Стояночный тормоз •')) return;
    const parents=new Map();
    function root(k) {
        if (!parents.has(k)) return k;
        const key=root(parents.get(k));
        parents.set(k,key);
        return key;
    }
    for (const {vertices} of Object.values(e.faces)) {
        const first=root(vertices[0]);
        for (const id of vertices) {
            const key=root(id);
            if (key!==first) parents.set(key,first);
        }
    }
    const solids=new Map(), moving=new Map();
    for (const [id,v] of Object.entries(e.vertices)) {
        const key=root(id);
        if (!solids.has(key)) solids.set(key,[]);
        solids.get(key).push(v);
    }
    for (const [key,points] of solids) {
        if (steering) {
            if (points.every(([,y,z])=>y*0.802+z*0.597 > -0.75)) moving.set(key,['wheel',e.origin]);
        } else if (points.some(p=>p[1]+e.origin[1]>31)) {
            // The selector pivots just above the rubber boot. The handbrake
            // hinge is at the centre of its fixed ratchet sector.
            if (gear) moving.set(key,['selector',[-2.64,30.7,-68.84]]);
            else if (points.every(p=>p[2]+e.origin[2]<-71)) moving.set(key,['button',[3.07,32.038,-71.316]]);
            else moving.set(key,['parking',[3.07,30.13,-67.86]]);
        }
    }
    return face=>moving.get(root(face.vertices[0]));
}

function mesh(e,part,origin) {
    if (!e.visibility || !e.export) return;
    assert(e.type==='mesh' && !e.rotation.some(Boolean));
    if (e.name.startsWith('Мост ')) {
        const axle=e.name.slice(-1);
        part='axle'+axle;
        origin=[0,11.3,[-62.5,-22.5,40,64.5][axle-1]];
    }
    if (e.name==='Тормоз' || e.name==='Газ') {
        const gas=e.name==='Газ';
        part=gas ? 'gas' : 'brake';
        origin=[gas ? -7.54 : -11.09,29.12,-76.49];
    }
    const window=e.name.startsWith('Ветровое стекло') || e.name==='Боковое окно';
    const control=controlParts(e);
    const tube=e.name.startsWith('Контейнер ') ? +e.name.slice(-2)-1 + (e.origin[0]>0 ? 6 : 0) : -1;
    for (const face of Object.values(e.faces)) {
        assert.equal(face.texture,0);
        assert([3,4].includes(face.vertices.length));
        const vertices=face.vertices.map(k=>e.vertices[k]);
        const xyz=vertices.map(v=>v.map((x,i)=>x+e.origin[i]));
        const uv=face.vertices.map(k=>face.uv[k]);
        const movable=control?.(face);
        // Only the panes use translucent texels. Frames and seals stay opaque.
        if (window && uv.every(([,v])=>v>=116 && v<=138)) {
            quad('glass_'+part,origin,xyz,uv);
        } else if (movable) {
            quad(...movable,xyz,uv);
        } else if (tube>=0 && xyz.some(p=>p[2]<3.2)) {
            const cx=Math.sign(e.origin[0])*(tube%6<3 ? 18.59 : 22.88), cy=52.16+tube%3*4.26;
            quad('cap'+tube,[cx,cy,3.31],xyz,uv);
            // QMP has a solid face beneath the lid. Give the exposed opening
            // its own recessed dark octagon, sampling the atlas's black socket.
            if (xyz.every(p=>p[2]<3.2)) {
                quad(part,origin,xyz.map(([x,y])=>[x,y,3.40]),
                    xyz.map(([x,y])=>[490+(x-cx)*9,19-(y-cy)*9]));
            }
        } else quad(part,origin,xyz,uv);
    }
}
model.outliner.forEach(node=>visit(node));

// Validate the same door order, angle signs and time base used by the server.
const clip=model.animations.find(a=>a.name==='doors_all');
for (const [name,id] of doors) {
    const bone=model.groups.find(g=>g.name===name);
    const keys=clip.animators[bone.uuid].keyframes.slice(0,4);
    const max=Math.sign(bone.origin[0])*(id===1 || id===4 ? 69 : 76);
    assert.deepEqual(keys.map(k=>Math.round(k.time*20)),[0,2,9,11]);
    assert.deepEqual(keys.map(k=>Math.round(+k.data_points[0].y*100/max)||0),[0,12,91,100]);
    assert(parts.has('door'+id));
}
for (const name of ['wheel','selector','parking','button','brake','gas','glass_hull','glass_door1','glass_door4',
                    'operators','cabin','hull','turret','radar']) assert(parts.has(name),name);
for (let side=0; side<2; side++) {
    for (let axle=1; axle<=4; axle++) {
        assert(parts.has('axle'+axle) && parts.has('wheel'+axle+side));
    }
    for (let i=0; i<3; i++) assert(parts.has('whip'+side+i));
    assert(parts.has('gun'+side) && parts.has('rack'+side));
}
for (let i=0; i<12; i++) assert.equal(parts.get('cap'+i)?.vertices.length,11*20,'cap'+i);

const chunks=[];
function integer(n) {
    const b=Buffer.alloc(4);
    b.writeInt32BE(n);
    chunks.push(b);
}
function floats(array) {
    const b=Buffer.alloc(array.length*4);
    array.forEach((v,i)=>{ assert(Number.isFinite(v)); b.writeFloatBE(v,i*4); });
    chunks.push(b);
}
integer(parts.size);
for (const [name,{pivot,vertices}] of parts) {
    assert.match(name,/^[a-z0-9_]+$/);
    integer(name.length);
    chunks.push(Buffer.from(name));
    floats(pivot);
    integer(vertices.length/20);
    floats(vertices);
}
const atlas=Buffer.from(model.textures[0].source.split(',')[1],'base64');
writeFileSync(new URL('textures/entity/pantsir_s1.png',assets),atlas);
writeFileSync(new URL('models/pantsir_s1.mesh.gz',assets),gzipSync(Buffer.concat(chunks),{level:9}));
console.log(parts.size,'parts,', [...parts.values()].reduce((n,p)=>n+p.vertices.length/20,0),'quads');
