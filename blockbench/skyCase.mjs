// node blockbench/skyCase.mjs path/to/Ammo/35x228-Case.bbmodel
import {readFileSync,writeFileSync} from 'node:fs';
import {gzipSync} from 'node:zlib';
import assert from 'node:assert/strict';

const file = new URL('./35x228-Spent.bbmodel',import.meta.url);
const model = JSON.parse(readFileSync(process.argv[2] || file,'utf8'));
const assets = new URL('../src/main/resources/assets/kvn/',import.meta.url);
const {width,height} = model.resolution;
assert.equal(model.textures.length,1);

if (process.argv[2]) {
    // The original case has a solid cap and a painted disc over the neck.
    // Keep the rolled edge, add a recessed inner wall and a dark floor.
    const [body,stamp] = model.elements;
    for (const e of [body,stamp]) {
        const high = k => e.vertices[k][1]+e.origin[1] > 10.65;
        for (const [k,f] of Object.entries(e.faces)) if (f.vertices.every(high)) delete e.faces[k];
        if (e===stamp) for (const k of Object.keys(e.vertices)) if (high(k)) delete e.vertices[k];
    }
    const angle = ([x,,z]) => Math.atan2(z,x);
    const ring = Object.keys(body.vertices).filter(k => body.vertices[k][1]+body.origin[1]>10.65)
        .sort((a,b) => angle(body.vertices[a])-angle(body.vertices[b]));
    assert.equal(ring.length,24);
    function face(name,vertices,u,v) {
        const uv = Object.fromEntries(vertices.map((k,i) => [k,[u+(i===0||i===3?0.2:0.8),v+(i<2?0.2:0.8)]]));
        body.faces[name] = {vertices,uv,texture:0};
    }
    for (let i=0;i<24;i++) {
        const [x,y,z] = body.vertices[ring[i]];
        body.vertices['lip'+i] = [x*0.86,y,z*0.86];
        body.vertices['in'+i] = [x*0.86,y-2.3,z*0.86];
        const j = (i+1)%24;
        face('edge'+i,[ring[j],ring[i],'lip'+i,'lip'+j],x-z>0?125:118,x-z>0?2:11);
        face('soot'+i,['lip'+j,'lip'+i,'in'+i,'in'+j],41,x-z>0?41:26);
    }
    for (let i=1;i<=21;i+=2) face('dark'+i,['in0','in'+(i+2),'in'+(i+1),'in'+i],35,23);
    model.name='35x228-Spent';
    writeFileSync(file,JSON.stringify(model)+'\n');
}

const data=[];
for (const e of model.elements) for (const face of Object.values(e.faces)) {
    assert.equal(face.texture,0);
    assert.equal(face.vertices.length,4);
    for (const k of face.vertices) {
        const [u,v] = face.uv[k];
        data.push(...e.vertices[k].map((a,i)=>a+e.origin[i]-(i===1?5.32:0)),u/width,v/height);
    }
}
function pack(vertices) {
    const mesh=Buffer.alloc(4+vertices.length*4);
    mesh.writeInt32BE(vertices.length/20);
    vertices.forEach((x,i)=>mesh.writeFloatBE(x,4+i*4));
    return mesh;
}
// Once the case is only a few pixels wide keep the silhouette and original
// steel UVs, omitting the stamp, extraction groove and recessed neck.
const low=[];
const rings=[[0,1.24],[8.59,1.16],[10.02,0.87],[10.68,0.865]];
function point(ring,i,u,v) {
    const [h,r]=rings[ring], a=i*Math.PI/4;
    low.push(Math.cos(a)*r,h-5.32,Math.sin(a)*r,u/width,v/height);
}
for (let i=0;i<8;i++) {
    const u=65.01+3.995*(i%4);
    for (let j=0;j<3;j++) {
        point(j+1,i,u,2.01);
        point(j+1,i+1,u+3.995,2.01);
        point(j,i+1,u+3.995,17.99);
        point(j,i,u,17.99);
    }
}
for (let i=1;i<=5;i+=2) {
    for (const k of [0,i,i+1,i+2]) point(0,k,10,10);
    for (const k of [0,i+2,i+1,i]) point(3,k,35.5,23.5);
}
writeFileSync(new URL('models/sky_case.mesh.gz',assets),gzipSync(Buffer.concat([pack(data),pack(low)])));
writeFileSync(new URL('textures/entity/sky_case.png',assets),Buffer.from(model.textures[0].source.split(',')[1],'base64'));
