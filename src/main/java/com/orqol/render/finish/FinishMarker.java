package com.orqol.render.finish;

/** 某个 tint 槽位上的漆面信息：编号 + 是否自发光。 */
public record FinishMarker(int tintIndex, int finishId, boolean emissive) {
}
