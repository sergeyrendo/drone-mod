#version 150

#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in ivec2 UV2;
uniform sampler2D Sampler2;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;

out float vertexDistance;
out vec2 texCoord0;
out vec4 vertexColor;
out vec2 localPos;

void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    vertexDistance = fog_distance(Position, FogShape);
    texCoord0 = UV0;
    vertexColor = Color * texelFetch(Sampler2, (UV2 & ivec2(255)) / 16, 0);
    vertexColor.a *= smoothstep(0.05, 1.7, -view.z);
    int i = gl_VertexID % 4;
    localPos = vec2(i == 0 || i == 3 ? -1.0 : 1.0, i < 2 ? -1.0 : 1.0);
    ivec2 clipped = (UV2 >> 8) & ivec2(255);
    if (clipped.x > 0) localPos = (vec2(clipped)-128.0)/127.0;
}
