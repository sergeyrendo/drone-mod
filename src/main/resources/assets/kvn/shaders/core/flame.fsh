#version 150
uniform sampler2D Sampler0; // packed fuel, lift, soot and fade
uniform sampler2D Sampler1; // opaque scene depth
uniform sampler2D Sampler2; // paired periodic noise
uniform mat4 InverseView;
uniform vec4 Origin, Grid, Flow;
uniform vec3 ClipMin, ClipMax;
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
    // Match FireVolume.fill exactly, even at a row boundary. A rounded
    // float quotient can repeat a burning slice in the empty sky above it.
    int columns = textureSize(Sampler0,0).x/int(Grid.x);
    ivec2 h = int(q.y)+ivec2(0,1);
    ivec2 row = h/columns;
    vec2 x = vec2(h-columns*row)*Grid.x+q.x+0.5;
    vec2 y = vec2(row)*Grid.z+q.z+Grid.w+0.5;
    vec2 unit = 1.0/vec2(textureSize(Sampler0,0));
    return mix(textureLod(Sampler0,vec2(x.x,y.x)*unit,0.0),
               textureLod(Sampler0,vec2(x.y,y.y)*unit,0.0),fract(q.y));
}

void main() {
    vec4 point = InverseView*vec4(uv*2.0-1.0,texture(Sampler1,uv).r*2.0-1.0,1.0);
    vec3 ray = normalize(point.xyz);
    float depth = length(point.xyz)/max(abs(point.w),0.000001);
    vec3 inv = 1.0/(ray+vec3(0.0000001));
    vec3 a = ClipMin*inv;
    vec3 b = ClipMax*inv;
    vec3 nearFace = min(a,b), farFace = max(a,b);
    float lo = max(0.02,max(nearFace.x,max(nearFace.y,nearFace.z)));
    float hi = min(depth,min(farFace.x,min(farFace.y,farFace.z)));
    if (hi<=lo) discard;
    // Two samples per fuel cell, bounded for long rays through a large fire.
    // Far away a cell is smaller than the curls it would resolve.
    float stepSize = max((hi-lo)/48.0,0.5/Origin.w*clamp(lo/20.0,1.0,2.5));
    // Integrate the final partial step up to the terrain. Jitter inside
    // the interval so grazing views have no contour bands at the contact.
    float jitter = fract(52.982*fract(dot(gl_FragCoord.xy,vec2(0.06711,0.005837))));
    float t = lo;
    vec3 radiance = vec3(0.0);
    float through = 1.0;
    for (int i=0;i<48;++i,t+=stepSize) {
        if (t>=hi || through<0.01) break;
        float segment = min(stepSize,hi-t);
        vec3 p = ray*(t+segment*(0.34+0.32*jitter));
        vec3 local = p-Origin.xyz;
        vec4 raw = field(local);
        if (raw.r+raw.b<0.018) {
            // Empty fuel cells are 0.2 blocks across. Skip the next
            // sub-sample only when it would still be in this neighbourhood.
            t+=max(0.0,.18-stepSize);
            continue;
        }
        // Stretch the moving eddies vertically. Faster, smaller curls split
        // the top into tongues while the foot remains continuous and anchored.
        vec3 q = p+Flow.xyz;
        vec2 roll = eddy(q*vec3(1.36,.82,1.36)-Flow.w*vec3(.18,1.62,-.17));
        vec3 adv = q+vec3(roll.x,0.0,roll.y)*(.10+.23*raw.g);
        vec2 curl = eddy(adv*vec3(3.9,1.8,3.9)-Flow.w*vec3(-.42,4.1,.35));
        vec2 fine = lo>56.0 ? vec2(0.0) : eddy(adv*vec3(8,4,8)-Flow.w*vec3(.76,9.8,0.0));
        local.xz += (roll*.34+curl*.16+fine*.045)*(.14+raw.g);
        local.y -= raw.g*(.35*roll.y+.15*curl.x);
        vec4 gas = field(local);
        float turbulence = .40*roll.x+.38*curl.y+.22*fine.x;
        // Only the part of a curl connected to the fuel field can ignite.
        float temp = gas.r*(1.0+turbulence*(.57+1.92*gas.g))*smoothstep(.035,.15,raw.r);
        float hot = smoothstep(.245,.355,temp);
        float burn = (.65+6.5*temp)*hot;
        float smoke = gas.b*max(0.0,.72+.61*roll.y+.43*curl.x+.19*fine.y)*(1.0-hot);
        float density = (burn+smoke)*min(gas.a,raw.a)*smoothstep(.012,.085,raw.r+raw.b);
        if (density<0.002) continue;
        vec3 flame = mix(vec3(1.08,.105,.012),vec3(1.52,.64,.052),smoothstep(.29,.55,temp));
        flame += vec3(.21,.62,.68)*smoothstep(.47,.84,temp);
        vec3 ash = vec3(.165,.148,.14)+vec3(.58,.23,.053)*(1.0-gas.g)*gas.b;
        vec3 color = mix(ash,flame,burn/max(0.0001,smoke+burn));
        float opacity = 1.0-exp(-density*segment);
        radiance += color*through*opacity;
        through *= 1.0-opacity;
    }
    if (through>0.998) discard;
    fragColor = vec4(radiance/(1.0-through),1.0-through);
}
