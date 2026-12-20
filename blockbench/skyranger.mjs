// node blockbench/skyranger.mjs path/to/Skyranger-35-Olive-V5.3.bbmodel
import {readFileSync, writeFileSync, mkdirSync} from 'node:fs';
import {gzipSync} from 'node:zlib';
import assert from 'node:assert/strict';
import {contour} from './skyContour.mjs';

const model = JSON.parse(readFileSync(process.argv[2], 'utf8'));
// 4.x keeps the groups directly in the outliner and stores X/Y animation
// angles with the opposite sign to Blockbench 5.
const legacy = model.meta.format_version.startsWith('4.');
if (legacy) {
    model.groups = [];
    function collect(node) {
        if (!node.children) return;
        model.groups.push(node);
        node.children.forEach(collect);
    }
    model.outliner.forEach(collect);
}
const assets = new URL('../src/main/resources/assets/kvn/', import.meta.url);
const groups = new Map(model.groups.map(g => [g.uuid,g]));
const elements = new Map(model.elements.map(e => [e.uuid,e]));
const byName = name => model.groups.find(g => g.name === name);
const parts = new Map();
const {width,height} = model.resolution;
assert.equal(model.textures.length,1);

// Faces belonging to the same solid must always use the same pivot. In
// V5.3 the grips and the fixed housings are welded into one export mesh.
function controlParts(e,driver) {
    const root=new Map(Object.keys(e.vertices).map(k=>[k,k]));
    function find(k) {
        if (root.get(k)!==k) root.set(k,find(root.get(k)));
        return root.get(k);
    }
    for (const f of Object.values(e.faces)) {
        for (const k of f.vertices) root.set(find(k),find(f.vertices[0]));
    }
    const solids=new Map(), map=new Map();
    for (const [k,v] of Object.entries(e.vertices)) {
        const key=find(k);
        if (!solids.has(key)) solids.set(key,[]);
        solids.get(key).push(v.map((x,i)=>x+e.origin[i]));
    }
    for (const [k,points] of solids) {
        const top=Math.max(...points.map(p=>p[1])), front=Math.max(...points.map(p=>p[2]));
        const cx=points.reduce((s,p)=>s+p[0],0)/points.length;
        const center=driver ? 8.55 : Math.sign(e.origin[0])*11.72;
        const sign=cx<center ? -1 : 1, side=sign<0 ? 'l' : 'r';
        if (driver && front>-27.0) {
            const grip=Math.abs(cx-center)>2.4;
            map.set(k,grip ? ['driver_'+side,[center+sign*3.29,16.43,-26.82]]
                : ['yoke',[center,16.43,-26.82]]);
        } else if (!driver && top>33.1 && Math.abs(cx-center)>3) {
            const seat=center<0 ? 'gunner_' : 'commander_';
            map.set(k,[seat+side,[center+sign*4.09,32.87,13.23]]);
        }
    }
    return face=>map.get(find(face.vertices[0]));
}

// Keep the two interiors separate so we can cull the unoccupied compartment.
function visit(node, part = 'hull', pivot = [0,0,0]) {
    if (typeof node === 'string') {
        const e = elements.get(node);
        if (!e.visibility || !e.export) return;
        assert(e.type === 'mesh' && !e.rotation.some(Boolean));
        if (e.name === 'Ось и балансир') {
            const side = e.origin[0] > 0 ? 'l' : 'r';
            const wheel = model.groups.find(g => g.name.startsWith('wheel_'+side)
                && g.origin.every((v,i) => v === e.origin[i]));
            part = wheel.name.replace('wheel','axle');
            pivot = wheel.origin;
        }
        const steering = e.name.includes('рулевые рукоятки');
        const controls=steering || e.name.includes('Регуляторы и парные рукоятки')
                ? controlParts(e,steering) : null;
        const whip = e.name === 'Штыревая антенна';
        for (const face of Object.values(e.faces)) {
            let name = part, origin = pivot;
            const movable=controls?.(face);
            if (movable) [name,origin]=movable;
            if (whip) {
                // Disconnected cylinders in a single mesh. Leave the socket
                // on the turret and hinge the two rods at their own bases.
                const bottom = Math.min(...face.vertices.map(k=>e.vertices[k][1]+e.origin[1]));
                const top = Math.max(...face.vertices.map(k=>e.vertices[k][1]+e.origin[1]));
                if (top > 56.11 || Math.abs(bottom-55.99)<0.001) {
                    const tip = bottom > 68.6 && Math.abs(bottom-68.71)>0.001;
                    name = (tip ? 'tip_' : 'whip_') + (e.origin[0] < 0 ? 0 : 1);
                    origin = [e.origin[0],tip ? 68.69 : 55.99,e.origin[2]];
                }
            }
            if (!parts.has(name)) parts.set(name, {pivot:origin,vertices:[]});
            const data = parts.get(name).vertices;
            assert.equal(face.texture,0);
            assert([3,4].includes(face.vertices.length));
            for (let i=0; i<4; i++) {
                const k = face.vertices[Math.min(i,face.vertices.length-1)];
                const [u,v] = face.uv[k];
                data.push(...e.vertices[k].map((p,j) => p + e.origin[j] - origin[j]), u/width, v/height);
            }
        }
        return;
    }
    const g = groups.get(node.uuid), name = g.name;
    if (!g.visibility || !g.export || /моторный отсек|^HITBOX/.test(name)) return;
    if (name.includes('Салон')) {
        part = part === 'turret' ? 'tower_cabin' : 'driver_cabin';
        pivot = [0,0,0];
    }
    assert(!g.rotation.some(Boolean));
    if (name.startsWith('shoe_') && !name.endsWith('_00')) return;
    if (name === 'Сцепка прицепа') part='hitch';
    if (/^(turret$|scanner$|barrel$|mantlet_flap$|flap_leaf_|wheel_|roller_|shoe_|hatch_|driver_carriage$|pedal_|shackle_)/.test(name)) {
        part = name;
        pivot = g.origin;
    }
    for (const child of node.children) visit(child,part,pivot);
}
model.outliner.forEach(n => visit(n));
for (const name of ['scanner','yoke','whip_0','whip_1','tip_0','tip_1']) assert(parts.has(name),name);
for (const side of ['l','r']) {
    for (const seat of ['driver','gunner','commander']) assert(parts.has(seat+'_'+side));
    assert.equal(model.groups.filter(g => g.name.startsWith('shoe_'+side)).length,84);
    for (let i=0; i<9; i++) {
        assert(parts.has('wheel_'+side+'_0'+i) && parts.has('axle_'+side+'_0'+i));
    }
}

const chunks = [];
function integer(n) {
    const b = Buffer.alloc(4);
    b.writeInt32BE(n);
    chunks.push(b);
}
function floats(array) {
    const b = Buffer.alloc(array.length*4);
    array.forEach((v,i) => { assert(Number.isFinite(v)); b.writeFloatBE(v,i*4); });
    chunks.push(b);
}
function curve(clip,bone,channel) {
    return model.animations.find(a => a.name === clip).animators[byName(bone).uuid].keyframes
        .filter(k => k.channel === channel).map(k => [k.time,...['x','y','z'].map(axis =>
            +k.data_points[0][axis]*(legacy && channel==='rotation' && axis!=='z' ? -1 : 1))]);
}

// 20 Hz samples of the original closed path, three per shoe. Long straight
// stretches have only endpoint keys. Interpolate them before packing.
const path = curve('tracks_forward','shoe_l_00','position');
const [,y,z] = byName('shoe_l_00').origin;
assert.equal(path.at(-1)[0],12.6);
integer(252);
for (let i=0; i<252; i++) {
    const t = i/20, j = path.findIndex(k => k[0]>t);
    const a = path[j-1], b = path[j], u = (t-a[0])/(b[0]-a[0]);
    floats([y+a[2]+(b[2]-a[2])*u, z+a[3]+(b[3]-a[3])*u]);
}
const covers = ['mantlet_flap','flap_leaf_1','flap_leaf_2','flap_leaf_3','flap_leaf_4'];
const keys = ['barrel',...covers].map(name => curve('elevation_up',name,'rotation'));
const angles = keys[0].map((_,i) => keys.map(k => k[i][1]));

// Stable runtime ids, independent of Blockbench's changing HB_nn indices.
const hitboxes = [];

// The glacis is part of the hull's sloped envelope.
hitboxes.push([28],[23,0,14.1,0.5,32.4,14.85,112,0]);
hitboxes.push([55]);
for (const [id,side] of [[13,'l'],[22,'r']]) {
    const {vertices,pivot} = parts.get('shoe_'+side+'_00');
    const xs = vertices.filter((_,i)=>i%5===0);
    const x = pivot[0]+(Math.min(...xs)+Math.max(...xs))/2;
    const width = Math.max(...xs)-Math.min(...xs);
    assert(Math.abs(x-(id===13?21.8:-21.8))<0.1 && width>9 && width<11);
    hitboxes.push([id,x,6.85,0,width,13.65,74.4,0]);
    for (const sign of [-1,1]) {
        hitboxes.push([id,x,10.26,46.66*sign,width,12.85,20.1,-19.8*sign]);
    }
}
// Turret body and cheeks, hatches, radar, mantlet, shroud and muzzle.
hitboxes.push([33],[24],[35],[39],[42],[43],[46],[47],[49],[44]);
const wrap = (...args)=>contour(parts,hitboxes,...args);
const contours = [
    wrap(28,'hull',(x,y,z)=>z<=62 && y>=8.6,[[0,1,-0.35],[0,1,0.5],[1,0,-0.25],[1,0,0.25],
        [1,0.3,0],[1,-0.3,0],[1,0,0.08],[1,0,-0.08],[0,1,0.27],[0,1,-0.18]]),
    wrap(55,'hitch'),
    wrap(33,'turret',(x,y)=>y<=54.12,[[0,1,-0.51],[1,0,0.45],[1,0,-0.45],[1,0.25,0],[1,-0.25,0],
        [1,0,0.17],[1,0,-0.17],[1,0.32,0.45],[1,-0.32,-0.45],[1,0.32,-0.45],[1,-0.32,0.45]]),
    wrap(24,'hatch_driver'),wrap(35,'hatch_commander'),wrap(39,'hatch_gunner'),
    wrap(42,'scanner',undefined,[[0,1,0.62],[0,1,-0.62],[1,1,1],[1,1,-1],[1,-1,1],[1,-1,-1]]),
    wrap(44,'mantlet_flap',undefined,[[0,1,-0.23]]),
    ...[[43,-19,4],[46,-39,-19],[47,-56,-39],[49,-71,-56]].map(([id,z0,z1])=>
        wrap(id,'barrel',undefined,[[0,1,0.07],[1,0,0.075],[1,0,-0.075],
            [1,1,0.07],[-1,1,0.07],[0.41,1,0.07],[-0.41,1,0.07],[1,0.41,0.03],[-1,0.41,0.03]],[z0,z1]))
];
assert(hitboxes.find(b=>b[0]===55)[3]>60,'Trailer hitch must be behind the hull');
const hatches = ['driver','gunner','commander'].map(role=>{
    const name = 'hatch_'+role;
    const clips = ['open','close'].map(action=>{
        const clip = name+'_'+action;
        const slide = role==='driver' ? curve(clip,'driver_carriage','position') : null;
        return curve(clip,name,'rotation').map(([t,x,y],i)=>{
            assert.equal(Math.round(t*20),i);
            return [slide ? slide[i][3] : 0,role==='driver' ? y : x];
        });
    });
    // The original closing clips are exact reversals, so changing direction
    // midway through opening never jumps to a different frame.
    assert.equal(JSON.stringify(clips[0]),JSON.stringify(clips[1].reverse()));
    return {pivot:byName(name).origin,frames:clips[0]};
});
const physics = {angles,boxes:hitboxes,hatches,scanner:byName('scanner').origin,contours};
const physicsDir = new URL('../../data/kvn/',assets);
mkdirSync(physicsDir,{recursive:true});
writeFileSync(new URL('skyranger_35.json',physicsDir),JSON.stringify(physics).replaceAll('],[','],\n[')+'\n');
console.log(hitboxes.length,'oriented boxes');
integer(parts.size);
for (const [name,{pivot,vertices}] of parts) {
    assert.match(name,/^[a-z0-9_]+$/);
    integer(name.length);
    chunks.push(Buffer.from(name));
    floats(pivot);
    integer(vertices.length/20);
    floats(vertices);
}
mkdirSync(new URL('textures/entity/',assets),{recursive:true});
writeFileSync(new URL('textures/entity/skyranger_35.png',assets),Buffer.from(model.textures[0].source.split(',')[1],'base64'));
writeFileSync(new URL('models/skyranger_35.mesh.gz',assets),gzipSync(Buffer.concat(chunks),{level:9}));
console.log(parts.size,'parts,', [...parts.values()].reduce((n,p)=>n+p.vertices.length/20,0),'quads');
