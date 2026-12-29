#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform mat4 InverseView;
uniform vec4 Heat; // seconds, nearby radiant heat, accessibility scale, aspect correction
uniform vec4 Source0, Source1, Source2, Source3;
uniform vec4 Burst;
uniform vec4 Wave0, Wave1;
uniform vec2 WaveGain;
in vec2 uv;
out vec4 fragColor;

// Closest approach of the visible ray to a column of rising air. Stop at
// the first opaque surface, including the player and foreground scenery.
vec2 column(vec4 source, vec3 ray, float depth) {
    if (source.w <= 0.0) return vec2(0.0);
    vec3 centre = source.xyz + vec3(0.0, 1.15, 0.0);
    vec3 stretch = vec3(1.0, 0.52, 1.0);
    vec3 v = ray * stretch;
    float t = dot(v, centre * stretch) / dot(v,v);
    if (t <= 0.0 || t > depth + 0.25) return vec2(0.0);
    vec3 p = ray * t - centre;
    float mask = 1.0 - smoothstep(0.04, 1.24, dot(p*stretch,p*stretch));
    mask *= smoothstep(-0.25, 0.45, depth-t) * smoothstep(0.0, 1.0, t);
    if (mask <= 0.0) return vec2(0.0);
    float y = p.y - Heat.x*1.35;
    float u = p.x*10.0 + p.z*7.0 + 1.1*sin(6.7*y);
    float a = sin(9.0*y+u) + 0.55*sin(19.0*y-1.7*u);
    float b = cos(6.0*y-u) + 0.45*cos(14.0*y+u);
    return vec2(a,0.57*b)*source.w*mask*min(1.0,4.5/t);
}

// Distance to a spherical front along the visible part of each pixel ray.
// At grazing angles the refractive rim is strongest. At contact with terrain
// the same shell sweeps across the surface, including banks and steps.
vec3 pressure(vec4 wave, float gain, vec3 ray, float depth, vec3 right, vec3 up, float pixel) {
    if (gain <= 0.0) return vec3(0.0);
    float radius = wave.w;
    float along = dot(wave.xyz, ray);
    float width = max(.15+.19*radius,1.65*along*pixel);
    float outer = radius+width;
    vec3 transverse = ray*along-wave.xyz;
    float chord2 = outer*outer-dot(transverse,transverse);
    if (chord2<=0.0 || along+outer<=0.0 || along-outer>=depth) return vec3(0.0);
    // Integrate the front and back of a thick shell up to the first opaque
    // surface. Skip the hollow centre and keep eddies fixed in world space.
    float chord = sqrt(chord2);
    float inner = max(0.0,radius-1.65*width);
    float gap = sqrt(max(0.0,inner*inner-dot(transverse,transverse)));
    float distant = smoothstep(48.0,256.0,along);
    vec3 sum = vec3(0);
    for (int side=0;side<2;side++) {
        float a = max(0.0,along+(side==0 ? -chord : gap));
        float b = min(depth,along+(side==0 ? -gap : chord));
        if (b<=a) continue;
        float ds=(b-a)*.25;
        for (int i=0;i<4;i++) {
            vec3 q = ray*(a+(float(i)+.5)*ds)-wave.xyz;
            vec3 n = q/max(.001,length(q));
            float swirl = dot(sin(n.zxy*8.0+sin(n.yzx*5.0)+.12*radius),vec3(.27,.38,.35));
            float x = (length(q)-radius)/width+.54*swirl;
            float haze = .28+.72*smoothstep(-.6,.7,swirl+.23*n.y);
            float mass = (1.0-smoothstep(.06,.88,abs(x)))*haze;
            float wake = .40*(1.0-smoothstep(.04,.76,abs(x+.94)));
            float lit = .60+.40*max(0.0,dot(n,vec3(.45,.82,-.35)));
            vec2 normal = vec2(dot(right,n),dot(up,n));
            float transit = mass*lit-wake*.65*haze;
            sum += vec3(normal*(mass-wake)*(side==0 ? 1.0 : -.32),
                        transit*(side==0 ? 1.0 : .42))*ds;
        }
    }
    sum *= gain*smoothstep(0.0,.45,radius)/max(.01,sqrt(outer*width));
    return sum*vec3(vec2(mix(.86,.42,distant)),mix(.085,.32,distant));
}

void main() {
    float z = texture(Sampler1,uv).r;
    vec4 point = InverseView * vec4(uv*2.0-1.0,z*2.0-1.0,1.0);
    vec3 ray = normalize(point.xyz);
    float depth = length(point.xyz)/max(abs(point.w),0.000001);
    vec2 offset = column(Source0,ray,depth) + column(Source1,ray,depth)
                + column(Source2,ray,depth) + column(Source3,ray,depth);
    offset = clamp(offset,vec2(-1.6),vec2(1.6))*vec2(Heat.w,1.0)*0.0032*Heat.z;
    vec3 shock = vec3(0.0);
    if (WaveGain.x > 0.0) {
        vec3 right = normalize(dFdx(ray)), up = normalize(dFdy(ray));
        float pixel = length(dFdy(ray));
        shock = pressure(Wave0,WaveGain.x,ray,depth,right,up,pixel)
              + pressure(Wave1,WaveGain.y,ray,depth,right,up,pixel);
        offset += clamp(shock.xy,vec2(-1.25),vec2(1.25))*vec2(Heat.w,1.0)*0.013*Heat.z;
    }
    vec2 sampleUv = clamp(uv+offset,vec2(0.0),vec2(1.0));
    if (texture(Sampler1,sampleUv).r < z-0.005) sampleUv = uv;
    vec4 scene = texture(Sampler0,sampleUv);
    scene.rgb += (vec3(0.97,0.96,0.91)-scene.rgb)*shock.z*Heat.z;
    vec2 edge = 2.0*uv-1.0;
    float pulse = 0.93+0.05*sin(Heat.x*5.7)+0.02*sin(Heat.x*11.1);
    float heat = Heat.y*Heat.z*pulse*(0.16+0.84*smoothstep(0.20,1.72,dot(edge,edge)));
    scene.rgb += (1.0-scene.rgb)*vec3(0.27,0.074,0.008)*heat;
    if (Burst.w > 0.0) {
        float distanceToFlash = max(0.01,length(Burst.xyz));
        float alignment = max(0.0,dot(ray,Burst.xyz)/distanceToFlash);
        float radius = 1.0-alignment;
        float front = smoothstep(-1.8,1.4,depth-distanceToFlash);
        float core = exp(-radius*min(194.0,8.0+0.068*distanceToFlash*distanceToFlash));
        float haze = exp(-radius*4.2);
        vec3 glow = vec3(1.0,0.48,0.095)*haze*(0.31+0.65*front)
                  + vec3(1.0,0.84,0.43)*core*front*1.78;
        scene.rgb += (1.0-scene.rgb)*(1.0-exp(-glow*Heat.z*Burst.w));
    }
    fragColor = scene;
}
