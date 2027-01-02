#version 150
uniform sampler2D DiffuseSampler, DepthSampler, VoxelSampler;
uniform mat4 InvViewProjMat;
uniform vec3 VoxelOrigin;
uniform float Night;
uniform int FireCount, BoxCount;
uniform float FirePos[72], FireEnergyRadius[48], Boxes[384];
in vec2 uv;
out vec4 fragColor;

float nearest(vec3 t) { return min(t.x, min(t.y,t.z)); }
float farthest(vec3 t) { return max(t.x, max(t.y,t.z)); }

// Walk exact voxel boundaries. Integrate the length inside opaque material,
// including across neighbouring blocks, so grazing a corner has a continuous
// effect. The grid is AFS's 96 x 48 x 96 volume packed into a 2D texture.
float terrain(vec3 from, vec3 dir, vec3 inv, float limit) {
    vec3 p = from - VoxelOrigin;
    ivec3 cell = ivec3(floor(p));
    ivec3 stepDir = ivec3(sign(dir));
    vec3 next = abs(inv) * mix(fract(p), 1.0-fract(p), step(vec3(0.0),dir));
    float t = 0.0;
    float cover = 0.0;
    // The light radius is capped at 20, so even the longest diagonal
    // crosses at most ceil(20 * sqrt(3)) + 2 grid planes.
    for (int i=0; i<38; i++) {
        float end = min(limit, nearest(next));
        if (all(greaterThanEqual(cell,ivec3(0))) && all(lessThan(cell,ivec3(96,48,96)))) {
            float block = texelFetch(VoxelSampler,ivec2(cell.x+96*cell.z,cell.y),0).r;
            // A larger apparent light source softens distant shadow edges.
            cover += block * max(0.0,end-t) / (0.105 + 0.55*t/limit);
            if (cover>=1.0) return 0.0;
        }
        if (end>=limit) break;
        bvec3 crossed = lessThanEqual(next,vec3(end));
        cell += stepDir * ivec3(crossed);
        next += abs(inv) * vec3(crossed);
        t = end;
    }
    return 1.0-smoothstep(0.0,1.0,cover);
}

float movingShadow(vec3 from, vec3 inv, float limit) {
    float visible = 1.0;
    for (int i=0; i<BoxCount; i++) {
        int j = i*6;
        vec3 lo = vec3(Boxes[j],Boxes[j+1],Boxes[j+2])-from;
        vec3 hi = vec3(Boxes[j+3],Boxes[j+4],Boxes[j+5])-from;
        vec3 a = lo*inv, b = hi*inv;
        vec3 entry = min(a,b), exitAt = max(a,b);
        float front = farthest(entry);
        float back = nearest(exitAt);
        if (front<0.0 || front>=limit || back<=0.0) continue;
        // The projected size of the flame grows from the contact point.
        // Test the overlap of the ray interval with a soft edge on each axis.
        float edge = 0.012 + 0.31 * front/limit;
        vec3 pad = edge * abs(inv);
        float outer = nearest(exitAt+pad)-farthest(entry-pad);
        float inner = nearest(exitAt-pad)-farthest(entry+pad);
        visible = min(visible, 1.0-smoothstep(0.0,max(0.0001,outer-inner),outer));
        if (visible<0.005) break;
    }
    return visible;
}

void main() {
    vec4 scene = texture(DiffuseSampler,uv);
    float z = texture(DepthSampler,uv).r;
    vec4 q = InvViewProjMat * vec4(uv*2.0-1.0,z*2.0-1.0,1.0);
    vec3 p = q.xyz / max(0.000001,q.w);
    vec3 n = cross(dFdx(p),dFdy(p));
    n *= inversesqrt(max(1e-18,dot(n,n)));
    if (dot(n,p)>0.0) n = -n;
    if (z>=1.0 || dot(p,p)>86.0*86.0) { fragColor=scene; return; }

    // Dirt paths and farmland are 1/16 lower than adjacent grass. Lift
    // only the visibility ray above this lip, preserving the real receiver
    // position for distance, angle and material colour.
    vec3 from = p + n*(0.018 + 0.061*max(n.y,0.0));
    float energy = 0.0;
    for (int i=0; i<FireCount; i++) {
        float radius = FireEnergyRadius[2*i+1];
        vec3 source = vec3(FirePos[3*i],FirePos[3*i+1],FirePos[3*i+2]);
        vec3 delta = source-p;
        float d2 = dot(delta,delta);
        if (d2 >= radius*radius) continue;
        float cosine = dot(n,delta)*inversesqrt(max(0.01,d2));
        float incidence = (0.40+0.60*max(0.0,cosine))*smoothstep(-0.30,0.01,cosine);
        float falloff = 1.0-d2/(radius*radius);
        float power = FireEnergyRadius[2*i];
        float broad = smoothstep(6.0,21.0,power);
        float flux = power*falloff*falloff*incidence/(1.0+mix(0.19,0.046,broad)*d2);
        // Less than one step of an 8-bit colour. Do not trace a shadow for it.
        if (flux<0.005) continue;
        vec3 ray = source-from;
        float lengthRay = length(ray);
        vec3 dir = ray / max(0.001,lengthRay);
        vec3 inv = mix(vec3(-1.0),vec3(1.0),step(vec3(0.0),dir))/max(abs(dir),vec3(0.000001));
        float limit = max(0.001,lengthRay-0.12);
        float vis = terrain(from,dir,inv,limit);
        if (vis>0.0) vis *= movingShadow(from,inv,limit);
        energy += flux*vis;
    }
    // Apply light to the untouched scene, leaving texture detail and
    // ambient light in the shadows. Bright overlaps roll off smoothly.
    vec3 warmth = vec3(1.0,0.356,0.093)*mix(1.52,1.85,Night);
    warmth += vec3(0.0,0.18,0.12)*smoothstep(1.6,9.0,energy);
    vec3 light = 1.0-exp(-energy*warmth);
    scene.rgb += (1.0-scene.rgb)*light*(0.56+0.57*scene.rgb);
    fragColor = scene;
}
