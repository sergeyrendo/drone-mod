#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform float Aspect;
in vec2 uv;
out vec4 fragColor;
void main() {
    // Sample the scene and the heat mask on the same low-resolution sensor grid.
    const float sensorHeight = 240.0;
    vec2 grid = vec2(round(sensorHeight * Aspect), sensorHeight);
    vec2 sampleUV = (floor(uv * grid) + 0.5) / grid;
    vec3 rgb = texture(Sampler0, sampleUV).rgb;
    float luminance = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    // Reserve the brightest tones for visible living entities, even against snow.
    float background = 0.035 + 0.55 * pow(luminance, 0.86);
    float heat = texture(Sampler1, sampleUV).a;
    float intensity = mix(background, 0.93 + 0.07 * luminance, heat);
    fragColor = vec4(vec3(intensity), 1.0);
}
