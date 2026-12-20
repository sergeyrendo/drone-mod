// Enclose a rigid assembly in support planes sampled from its actual vertices.
// Export only faces of nonzero area and the corresponding outline for F3+B.
const dot = (a,b) => a[0]*b[0]+a[1]*b[1]+a[2]*b[2];
const cross = (a,b) => [a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]];
const round = p => p.map(x => +x.toFixed(7));

export function contour(parts,boxes,id,name,filter=()=>true,extra=[],cuts=null) {
    const {vertices,pivot} = parts.get(name);
    const points = new Map();
    for (let i=0;i<vertices.length;i+=5) {
        const p = pivot.map((v,k)=>v+vertices[i+k]);
        if (cuts) {
            // The barrel mesh spans multiple tapered sections. Insert all
            // edge crossings at each common seam before fitting its profile.
            const j = i%20===15 ? i-15 : i+5;
            const q = pivot.map((v,k)=>v+vertices[j+k]);
            for (const z of cuts) {
                if ((p[2]-z)*(q[2]-z)>=0) continue;
                const f = (z-p[2])/(q[2]-p[2]);
                const v = p.map((x,k)=>x+(q[k]-x)*f);
                points.set(round(v).join(','),v);
            }
            if (p[2]<cuts[0] || p[2]>cuts[1]) continue;
        }
        if (filter(...p)) points.set(round(p).join(','),p);
    }
    const cloud = [...points.values()];
    if (!cloud.length) throw Error('Empty collision geometry '+name);
    const min = [0,1,2].map(k=>Math.min(...cloud.map(p=>p[k])));
    const max = [0,1,2].map(k=>Math.max(...cloud.map(p=>p[k])));
    const origin = min.map((v,i)=>(v+max[i])/2);
    const size = min.map((v,i)=>max[i]-v);
    const box = boxes.find(b=>b[0]===id);
    box.splice(1,7,...round(origin),...round(size),0);
    const axes = [[1,0,0],[0,1,0],[0,0,1],[1,1,0],[1,-1,0],[0,1,1],[0,1,-1],[1,0,1],[1,0,-1],...extra];
    const planes = axes.flatMap(axis=>[1,-1].map(sign=>{
        const n = axis.map(c=>sign*c/Math.hypot(...axis));
        const d = (Math.max(...cloud.map(p=>dot(p,n)))-dot(n,origin))/16;
        return [...n,d];
    }));
    const faces = planes.map(()=>new Set()), corners = [];
    for (let i=0;i<planes.length;i++) for (let j=0;j<i;j++) for (let k=0;k<j;k++) {
        const a=planes[i],b=planes[j],c=planes[k],bc=cross(b,c);
        const det=dot(a,bc);
        if (Math.abs(det)<1e-8) continue;
        const ca=cross(c,a),ab=cross(a,b);
        const p=bc.map((x,u)=>(x*a[3]+ca[u]*b[3]+ab[u]*c[3])/det);
        if (planes.some(n=>dot(n,p)>n[3]+1e-6)) continue;
        let index=corners.findIndex(q=>p.every((v,u)=>Math.abs(v-q[u])<1e-6));
        if (index<0) index=corners.push(p)-1;
        for (const f of [i,j,k]) faces[f].add(index);
    }
    const active=planes.filter((p,i)=>faces[i].size>=3);
    const edges=[];
    for (let i=0;i<faces.length;i++) for (let j=0;j<i;j++) {
        if (faces[i].size<3 || faces[j].size<3) continue;
        const common = [...faces[i]].filter(v=>faces[j].has(v));
        if (common.length===2) edges.push(round(common.flatMap(v=>corners[v])));
    }
    if (edges.length<6) throw Error('Invalid contour '+name);
    return {id,planes:active.map(round),edges};
}
