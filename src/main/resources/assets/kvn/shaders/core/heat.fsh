#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform mat4 InverseView;
uniform vec4 Heat; // seconds, nearby radiant heat, accessibility scale, aspect correction
uniform vec4 Source0, Source1, Source2, Source3;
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

void main() {
    float z = texture(Sampler1,uv).r;
    vec4 point = InverseView * vec4(uv*2.0-1.0,z*2.0-1.0,1.0);
    vec3 ray = normalize(point.xyz);
    float depth = length(point.xyz)/max(abs(point.w),0.000001);
    vec2 offset = column(Source0,ray,depth) + column(Source1,ray,depth)
                + column(Source2,ray,depth) + column(Source3,ray,depth);
    offset = clamp(offset,vec2(-1.6),vec2(1.6))*vec2(Heat.w,1.0)*0.0032*Heat.z;
    vec2 sampleUv = clamp(uv+offset,vec2(0.0),vec2(1.0));
    if (texture(Sampler1,sampleUv).r < z-0.005) sampleUv = uv;
    vec4 scene = texture(Sampler0,sampleUv);
    vec2 edge = 2.0*uv-1.0;
    float pulse = 0.93+0.05*sin(Heat.x*5.7)+0.02*sin(Heat.x*11.1);
    float heat = Heat.y*Heat.z*pulse*(0.16+0.84*smoothstep(0.20,1.72,dot(edge,edge)));
    scene.rgb += (1.0-scene.rgb)*vec3(0.27,0.074,0.008)*heat;
    fragColor = scene;
}
