package com.orqol.client;

import com.orqol.config.OrqolConfig;
import com.orqol.gui.MenuText;

/** Three distinct results of the two original settings. Reading never migrates
 * old values. Only a deliberate click writes the two booleans. */
public enum CityDisplayMode {
	ORIGINAL("原样", "Default"),
	NO_SHADOWS("仅关投影", "No shadows"),
	SHORT_RANGE("缩短视距并关投影", "Near, no shadows");

	private final String zh, en;

	CityDisplayMode(String zh, String en) {
		this.zh = zh;
		this.en = en;
	}

	public String caption() {
		return MenuText.pick(zh, en);
	}

	/** Match DisplayViewRangeMixin's scale guard, including custom and disabled scaling. */
	public static String description(double scale) {
		String range;
		if (scale >= 0.05 && scale < 0.999) {
			String percent = java.math.BigDecimal.valueOf(scale).movePointRight(2).stripTrailingZeros().toPlainString() + "%";
			range = MenuText.pick("关闭投影，视距缩至原来的 " + percent + "。\n远处的装饰和列车可能要靠近才能看到。",
				"Hide shadows and reduce range to " + percent + " of normal. Distant decorations and trains may only appear up close.");
		} else {
			range = MenuText.pick("关闭投影。当前倍率不缩短视距。", "Hide shadows. Your current multiplier keeps the full range.");
		}
		return MenuText.pick("点击切换三档，仅影响主城的展示物。\n", "Click to cycle through three modes for item displays in the hub.\n")
			+ ORIGINAL.caption() + MenuText.pick("　保留原有视距和投影。\n", " — Keep the original range and shadows.\n")
			+ NO_SHADOWS.caption() + MenuText.pick("　视距不变，展示物不再投下阴影。\n", " — Keep the full range but hide shadows.\n")
			+ SHORT_RANGE.caption() + MenuText.pick("　", " — ") + range
			+ MenuText.pick("\n离开主城自动恢复。地形视距不变。", "\nNormal rendering resumes outside the hub. Terrain distance stays unchanged.");
	}

	public static CityDisplayMode selected(OrqolConfig cfg) {
		if (cfg.mainCityPerformanceMode) return SHORT_RANGE;
		return cfg.skipCityDisplayShadows ? NO_SHADOWS : ORIGINAL;
	}

	public static void advance(OrqolConfig cfg) {
		CityDisplayMode next = switch (selected(cfg)) {
			case ORIGINAL -> NO_SHADOWS;
			case NO_SHADOWS -> SHORT_RANGE;
			case SHORT_RANGE -> ORIGINAL;
		};
		cfg.mainCityPerformanceMode = next == SHORT_RANGE;
		cfg.skipCityDisplayShadows = next == NO_SHADOWS;
	}
}
