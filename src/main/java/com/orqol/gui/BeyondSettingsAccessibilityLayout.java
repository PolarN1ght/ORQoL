package com.orqol.gui;

import com.orqol.gui.BeyondSettingsLayout.Field;

/** 无障碍页将六项画面效果等距排列，下方保留一对独立开关。 */
public final class BeyondSettingsAccessibilityLayout {
	public record Layout(Field distortionEffects, Field fovEffects, Field darknessPulsing, Field damageTilt,
			Field glintStrength, Field glintSpeed, Field viewBobbing, Field skyFlashes) {}

	private BeyondSettingsAccessibilityLayout() {
	}

	/** 效果强度百分比；参考 FancyMenu 的 calc 变量用 option*100 且 decimal=false。 */
	public static String percentageText(double value) {
		return Math.round(value * 100.0D) + "%";
	}

	public static Layout compute(int width, int height) {
		return compute(width, height, false);
	}

	public static Layout compute(int width, int height, boolean english) {
		var g = BeyondSettingsLayout.grid(width, height, english);
		return new Layout(g.slider(100), g.slider(125), g.slider(150), g.slider(175),
			g.slider(200), g.slider(225), g.half(0, 257), g.half(1, 257));
	}
}
