#version 150
uniform sampler2D Sampler0; // packed fuel, lift, soot and fade
uniform sampler2D Sampler1; // opaque scene depth
uniform sampler2D Sampler2; // paired periodic noise
uniform mat4 InverseView;
uniform vec4 Origin, Grid, Flow;
in vec2 uv;
out vec4 fragColor;

vec2 eddy(vec3 p) {
    vec3 i = floor(p), f = fract(p);
    f = f*f*(3.0-2.0*f);
    vec2 at = (i.xy+f.xy+vec2(37.0,17.0)*i.z+0.5)/256.0;
    vec4 n = textureLod(Sampler2,fract(at),0.0);
    return mix(n.rb,n.ga,f.z)*2.0-1.0;
}

vec4 field(vec3 p) {
    vec3 q = clamp(p*Origin.w,vec3(0.0),Grid.xyz-1.001);
    float columns = floor(float(textureSize(Sampler0,0).x)/Grid.x);
    vec2 h = floor(q.y)+vec2(0.0,1.0);
    vec2 row = floor(h/columns);
    vec2 x = (h-columns*row)*Grid.x+q.x+0.5;
    vec2 y = row*Grid.z+q.z+Grid.w+0.5;
    vec2 unit = 1.0/vec2(textureSize(Sampler0,0));
    return mix(textureLod(Sampler0,vec2(x.x,y.x)*unit,0.0),
               textureLod(Sampler0,vec2(x.y,y.y)*unit,0.0),fract(q.y));
}

void main() {
    vec4 point = InverseView*vec4(uv*2.0-1.0,texture(Sampler1,uv).r*2.0-1.0,1.0);
    vec3 ray = normalize(point.xyz);
    float depth = length(point.xyz)/max(abs(point.w),0.000001);
    vec3 inv = 1.0/(ray+vec3(0.0000001));
    vec3 a = Origin.xyz*inv;
    vec3 b = (Origin.xyz+(Grid.xyz-1.0)/Origin.w)*inv;
    vec3 nearFace = min(a,b), farFace = max(a,b);
    float lo = max(0.02,max(nearFace.x,max(nearFace.y,nearFace.z)));
    float hi = min(depth,min(farFace.x,min(farFace.y,farFace.z)));
    if (hi<=lo) discard;
    float stepSize = max((hi-lo)/52.0,min(0.19,0.072+lo*0.004));
    // Integrate the final partial step up to the terrain. Jitter inside
    // the interval so grazing views have no contour bands at the contact.
    float jitter = fract(52.982*fract(dot(gl_FragCoord.xy,vec2(0.06711,0.005837))));
    float t = lo;
    vec3 radiance = vec3(0.0);
    float through = 1.0;
    for (int i=0;i<52;++i,t+=stepSize) {
        if (t>=hi || through<0.01) break;
        float segment = min(stepSize,hi-t);
        vec3 p = ray*(t+segment*(0.20+0.60*jitter));
        vec3 local = p-Origin.xyz;
        vec4 raw = field(local);
        if (raw.r+raw.b<0.012) continue;
        // Stretch the moving eddies vertically. Faster, smaller curls split
        // the top into tongues while the foot remains continuous and anchored.
        vec3 q = p+Flow.xyz;
        vec2 roll = eddy(q*vec3(2,1,2)-Flow.w*vec3(0.18,1.86,-0.17));
        vec3 adv = q+vec3(roll.x,0.0,roll.y)*(0.08+0.19*raw.g);
        vec2 curl = eddy(adv*vec3(4,2,4)-Flow.w*vec3(-0.42,4.8,0.35));
        vec2 fine = eddy(adv*vec3(11,6,11)-Flow.w*vec3(0.76,13.1,0.0));
        local.xz += (roll*0.40+curl*0.19+fine*0.075)*(0.13+raw.g);
        local.y -= raw.g*(0.31*roll.y+0.16*curl.x);
        vec4 gas = field(local);
        float turbulence = 0.40*roll.x+0.36*curl.y+0.22*fine.x;
        float temp = gas.r*(1.0+turbulence*(0.50+1.95*gas.g));
        float hot = smoothstep(0.275,0.47,temp);
        float burn = (1.0+8.6*temp)*hot;
        float smoke = gas.b*max(0.0,0.83+0.88*roll.y+0.65*curl.x+0.36*fine.y)*(1.0-hot);
        float density = (burn+smoke)*min(gas.a,raw.a);
        if (density<0.002) continue;
        vec3 flame = mix(vec3(1.23,0.063,0.009),vec3(1.88,0.52,0.029),smoothstep(0.27,0.59,temp));
        flame += vec3(0.28,0.88,0.60)*smoothstep(0.55,0.93,temp);
        vec3 ash = vec3(0.073,0.064,0.060)+vec3(0.57,0.18,0.046)*(1.0-gas.g)*gas.b;
        vec3 color = mix(ash,flame,burn/max(0.0001,smoke+burn));
        float opacity = 1.0-exp(-density*segment);
        radiance += color*through*opacity;
        through *= 1.0-opacity;
    }
    if (through>0.998) discard;
    fragColor = vec4(radiance/(1.0-through),1.0-through);
}
