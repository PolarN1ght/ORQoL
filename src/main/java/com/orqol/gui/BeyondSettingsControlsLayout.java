package com.orqol.gui;

import com.orqol.gui.BeyondSettingsLayout.Box;
import com.orqol.gui.BeyondSettingsLayout.Field;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 鼠标与移动各成一组，同一列的开关、按住与切换状态统一对齐。 */
public final class BeyondSettingsControlsLayout {
	public record Layout(Box keyBinds, Field mouseSensitivity, Field scrollSensitivity, Field sprintWindow,
			Field discreteScrolling, Field invertMouseX, Field invertMouseY, Field cursorChanges,
			Field sneakMode, Field attackMode, Field sprintMode, Field useMode, Field autoJump) {}

	private BeyondSettingsControlsLayout() {
	}

	/** 参考 FancyMenu 的 calc：鼠标灵敏度 * 200 + %（默认 0.5 -> 100%）。 */
	public static String mouseSensitivityText(double value) {
		return Math.round(value * 200.0D) + "%";
	}

	/** 参考 FancyMenu 的 math_round(..., decimals=2)；去掉无意义的尾随 0。 */
	public static String scrollSensitivityText(double value) {
		BigDecimal rounded = BigDecimal.valueOf(value)
			.setScale(2, RoundingMode.HALF_UP)
			.stripTrailingZeros();
		return rounded.toPlainString();
	}

	/** FancyMenu 源文本为 "{value} ticks"；中文用“刻”。 */
	public static String sprintWindowText(int value) {
		return value + " 刻";
	}

	/** FancyMenu 的 toggle_* 变量：false -> Hold，true -> Toggle。 */
	public static String toggleModeText(boolean toggle) {
		return toggle ? "切换" : "按住";
	}

	public static Layout compute(int width, int height) {
		return compute(width, height, false);
	}

	public static Layout compute(int width, int height, boolean english) {
		var g = BeyondSettingsLayout.grid(width, height, english);
		return new Layout(g.box(251, 93, english ? 336 : 280, 20),
			g.slider(121), g.slider(140), g.slider(205),
			g.half(0, 160), g.half(0, 179), g.half(1, 179), g.half(1, 160),
			g.mode(0, 226), g.mode(1, 226), g.mode(0, 246), g.mode(1, 246), g.half(0, 266));
	}
}
