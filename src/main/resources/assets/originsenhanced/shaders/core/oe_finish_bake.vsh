#version 330
//? if >=26.3
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform OeFinishBakeInfo {
    mat4 ProjectionMatrix;
    mat4 SpriteMatrix;
    mat4 ModelViewMat;
    vec4 UvTransform;
    vec4 FinishParams;
    vec4 FaceU;
    vec4 FaceV;
    vec4 PatchRect;
    vec4 ViewOrigin;
    vec4 ViewU;
    vec4 ViewV;
};

//? if >=26.3 {
layout(location = 0) out vec2 texCoord0;
//?} else {
//out vec2 texCoord0;
//?}

const vec2[] positions = vec2[](
    vec2(0.0, 0.0),
    vec2(1.0, 0.0),
    vec2(0.0, 1.0),
    vec2(0.0, 1.0),
    vec2(1.0, 0.0),
    vec2(1.0, 1.0)
);

void main() {
    //? if >=26.3 {
    vec2 uv = positions[gl_VertexIndex % 6];
    //?} else
    //vec2 uv = positions[gl_VertexID % 6];
    gl_Position = ProjectionMatrix * SpriteMatrix * vec4(uv, 0.0, 1.0);
    texCoord0 = uv * UvTransform.xy + UvTransform.zw;
}
