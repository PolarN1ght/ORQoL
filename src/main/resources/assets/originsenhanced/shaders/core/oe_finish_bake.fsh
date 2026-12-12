#version 330
//? if >=26.3 {
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:globals.glsl>
//?} else {
//
//#moj_import <minecraft:globals.glsl>
//?}

uniform sampler2D Sampler0;

layout(std140) uniform OeFinishBakeInfo {
    mat4 ProjectionMatrix;
    mat4 SpriteMatrix;
    mat4 ModelViewMat;
    vec4 UvTransform;
    vec4 FinishParams;
};

//? if >=26.3 {
layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 normal;

layout(location = 0) out vec4 fragColor;

#include <originsenhanced:oe_finish_bake.glsl>
//?} else {
//in vec2 texCoord0;
//in vec4 normal;
//
//out vec4 fragColor;
//
//#moj_import <originsenhanced:oe_finish_bake.glsl>
//?}

void main() {
    vec4 base = texture(Sampler0, texCoord0);
    if (base.a < 0.001) {
        fragColor = vec4(0.0);
        return;
    }

    // FinishParams.x <= 0 表示「纯拷贝」：把方块图集里的一块区域原样复制到与贴图同尺寸的
    // 临时纹理里，供漆面 pass 使用。
    if (FinishParams.x <= 0.0) {
        fragColor = base;
        return;
    }

    // 与资源包 item.fsh 完全一致：直接把顶点上的 UV（方块图集的绝对 UV）交给漆面函数。
    // finishGet 内部会乘 textureSize(Sampler0) 得到图集像素坐标，所以 Sampler0 必须是
    // 方块图集本身（不是按精灵裁的小纹理），否则 +vec2(0.,288.) 这类固件偏移会越界变黑。
    vec4 finished = oe_finish_get(base, texCoord0, FinishParams.x);
    fragColor = vec4(finished.rgb, base.a);
}
