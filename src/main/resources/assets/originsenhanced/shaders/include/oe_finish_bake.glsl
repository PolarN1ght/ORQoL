#define TWO_PI (6.283185307)
#define PI (3.141592654)

//? if >=26.3 {
#ifdef ORQOL_FINISH_LIBRARY
// 服包的新包装函数自带正交投影，并会覆盖烘焙面传入的 viewPos 和 faceUV。
// 直接调用物品着色器使用的原函数，让两版服包都能使用实际视角和逐面坐标。
#define OE_FINISH_RUNTIME_ENABLED 1
#include <minecraft:utils.glsl>
#include <minecraft:finish_atlas.glsl>
#include <minecraft:finish_phantom.glsl>
#include <minecraft:finishes.glsl>

vec4 oe_finish_get(vec4 rgb, vec2 uv, float finish) {
    return finishGet(rgb, uv, finish);
}
#else
#include <originsenhanced:oe_finish_runtime.glsl>
#endif
//?} else
//#moj_import <originsenhanced:oe_finish_runtime.glsl>
