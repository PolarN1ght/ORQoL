package com.orqol.render.finish;

/** 某个 tint 槽位上的漆面信息：编号 + 是否自发光。 */
public record FinishMarker(int tintIndex, int finishId, boolean emissive) {
	/** 服包 item.vsh 先单独处理 #FFFEFF（无染色装饰），它不代表第 128 号漆面。 */
	static boolean isFinishTint(int color) {
		return (color & 0xFF00FF) == 0xFF00FF && ((color >>> 8) & 0xFF) < 254;
	}
}
