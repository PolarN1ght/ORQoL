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
    // .x = finish 编号；.yzw = 视角槽位的投影后 normal（非视角槽位为旧值 0,0,1）。
    vec4 FinishParams;
    vec4 FaceU;
    vec4 FaceV;
    vec4 PatchRect;
    // 视角相关 finish 的真实几何烘焙：viewPos = ViewOrigin + faceUV.x * ViewU + faceUV.y * ViewV。
    // ViewOrigin.w > 0.5 表示本次槽位带真实面的 view-space 几何（世界透视投影）。
    vec4 ViewOrigin;
    vec4 ViewU;
    vec4 ViewV;
};

// 服务端资源包里的 finish 会直接读取 item 核心着色器的 ProjMat、viewPos、faceUV 和 normal。
// 烘焙管线是一个 2D 四边形，没有 item 的顶点属性；不提供同名变量时整个 oe_finish_get 都会
// 编译失败，所有炫彩在开光影时都会退回原路径并显示洋红。这里提供烘焙空间的兼容全局；
// 视角相关 finish 用上面的 View* 数据填真实值，其余 finish 保留静态近似。
mat4 ProjMat;
vec3 viewPos;
vec2 faceUV;

//? if >=26.3 {
layout(location = 0) in vec2 texCoord0;
// 烘焙 quad 的 normal 对所有顶点相同，直接由 FinishParams.yzw 在 fsh 里给出，不必走顶点阶段。
vec4 normal;

layout(location = 0) out vec4 fragColor;

#include <originsenhanced:oe_finish_bake.glsl>
//?} else {
//in vec2 texCoord0;
//vec4 normal;
//
//out vec4 fragColor;
//
//#moj_import <originsenhanced:oe_finish_bake.glsl>
//?}

void main() {
    normal = vec4(FinishParams.yzw, 0.0);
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

    // 视角相关 finish（服务端 d7e7ccad：8/11/12/14/15/16）在逐面槽位里用真实面几何：
    //   - 8/11/12/14 读 normal（FinishView 用当帧实际 Projection × ModelViewMat 算好）或 ModelViewMat；
    //   - 15/16 读 viewPos，soapSurface 还看 ProjMat[2][3]；
    //   - 16（finishBubble）还逐面读 faceUV（FaceU/FaceV）裁气泡网格。
    // 其余 finish 只依赖 UV / GameTime，继续走静态烘焙。整精灵烘焙默认
    // FaceU=(1,0,0)、FaceV=(0,1,0)、PatchRect=(0,0,1,1)，与旧公式一致。
    vec2 localUv = (texCoord0 - UvTransform.zw) / max(UvTransform.xy, vec2(1.0E-6));
    ProjMat = ProjectionMatrix;
    faceUV = vec2(FaceU.x * localUv.x + FaceU.y * localUv.y + FaceU.z,
        FaceV.x * localUv.x + FaceV.y * localUv.y + FaceV.z);
    vec2 spriteLocal = PatchRect.xy + localUv * PatchRect.zw;
    bool viewDependent = ViewOrigin.w > 0.5;
    ProjMat = ProjectionMatrix;
    if (viewDependent) {
        // finishSoap / finishBubble 只看 ProjMat[2][3] 是否非零来区分透视/正交。
        // 这里不能用烘焙用的 2D 正交矩阵，否则 viewDir 永远是 (0,0,-1)，高光不跟随视角。
        ProjMat[2][3] = 1.0;
        // 由 FinishView 从本帧真实四边形的 view-space 顶点算出；faceUV 的顶点顺序与 item.vsh 一致。
        viewPos = ViewOrigin.xyz + faceUV.x * ViewU.xyz + faceUV.y * ViewV.xyz;
    } else {
        // 旧近似：非视角相关 finish、GUI/正交投影或视角槽位不可用时保持不变。
        viewPos = vec3(spriteLocal - 0.5, 0.0);
    }

    // 与资源包 item.fsh 完全一致：直接把顶点上的 UV（方块图集的绝对 UV）交给漆面函数。
    // finishGet 内部会乘 textureSize(Sampler0) 得到图集像素坐标，所以 Sampler0 必须是
    // 方块图集本身（不是按精灵裁的小纹理），否则 +vec2(0.,288.) 这类固件偏移会越界变黑。
    vec4 finished = oe_finish_get(base, texCoord0, FinishParams.x);
    // 资源包 2026-12-18 新增的 finish 15/16（soap / bubble）是带透明度的叠加层：服务端 item.fsh
    // 后续用 finishGet 返回的 alpha 做混合，不能沿用底图的 alpha（否则气泡薄膜会变成不透明）。
    // 1–14 继续使用已经验收过的 base.a 行为，避免改动既有 finish 的外观。
    float alpha = FinishParams.x >= 15.0 ? finished.a : base.a;
    fragColor = vec4(finished.rgb, alpha);
}
