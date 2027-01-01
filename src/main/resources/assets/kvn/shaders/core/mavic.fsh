#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform vec2 SensorSize;
uniform float WingSensor;
uniform float SensorTime;
in vec2 uv;
out vec4 fragColor;
void main() {
    // Sample the scene and the heat mask on the same low-resolution sensor grid.
    vec2 sampleUV = (floor(uv * SensorSize) + 0.5) / SensorSize;
    vec3 rgb = texture(Sampler0, sampleUV).rgb;
    float luminance = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    // Reserve the brightest tones for visible subjects and fibre, even against snow.
    float background = 0.035 + 0.55 * pow(luminance, 0.86);
    if (WingSensor > 0.5) {
        // Dark sky and a wider grey range for terrain. The cursor and OSD are drawn afterwards.
        float sky = smoothstep(0.03, 0.23, rgb.b - rgb.r) * smoothstep(0.32, 0.72, luminance);
        float flame = smoothstep(0.72, 1.0, rgb.r) * smoothstep(0.26, 0.7, rgb.r - rgb.b);
        background = mix(0.075 + 0.68 * sqrt(luminance), 0.09 + 0.12 * luminance, sky);
        if (WingSensor > 1.5) {
            float terrain = 0.055 + 0.45 * sqrt(luminance);
            background = mix(terrain, 0.33 + 0.25 * luminance, sky);
        }
        background = mix(background, 0.96, flame);
    }
    float heat = texture(Sampler1, sampleUV).a;
    float subject = WingSensor > 0.5 ? 0.76 + 0.24 * sqrt(luminance) : 0.93 + 0.07 * luminance;
    float intensity = mix(background, subject, heat);
    if (WingSensor > 0.5) {
        vec2 radial = (sampleUV - 0.5) * 2.0;
        float grain = fract(52.982 * fract(dot(floor(uv * SensorSize), vec2(0.06711, 0.00584))));
        intensity = intensity * (1.0 - 0.16 * smoothstep(0.30, 1.75, dot(radial, radial))) + (WingSensor > 1.5 ? 0.0 : 0.024) * (grain - 0.5);
    }
    if (WingSensor > 1.5) {
        vec2 cell = floor(uv * SensorSize / 3.0);
        float t = floor(SensorTime * 18.0);
        vec3 h = fract(vec3(cell, t) * vec3(0.1031, 0.1030, 0.0973));
        h += dot(h, h.yzx + 33.33);
        float noise = fract((h.x + h.y) * h.z);
        intensity += (noise - 0.5) * 0.034 * (1.0 - heat);
        intensity = mix(intensity, 0.97, heat * 0.65);
    }
    fragColor = vec4(vec3(intensity), 1.0);
}
