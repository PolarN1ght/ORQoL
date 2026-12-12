// OR+ 兜底：没有服务端资源包时漆面按原色输出。
vec4 oe_finish_get(vec4 rgb, vec2 texCoord0, float finish) {
    return rgb;
}
