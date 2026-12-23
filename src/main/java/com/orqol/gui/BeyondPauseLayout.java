package com.orqol.gui;

import com.orqol.gui.RealmsCanvas.Box;

public final class BeyondPauseLayout {
	public static final int MAX_SHADE = 10;

	/** 26.3 背包背景从 #C0101010 渐变到 #D0101010，调节时只改变透明度。 */
	public static int shadeColor(int strength, boolean bottom) {
		int level = Math.clamp(strength, 0, MAX_SHADE);
		int alpha = Math.round((bottom ? 208 : 192) * level / (float) MAX_SHADE);
		return (alpha << 24) | 0x101010;
	}

	public record Layout(Box titleImage, Box resume, Box settings, Box quit,
			Box profile, Box friends, Box mods, Box links) {}

	private BeyondPauseLayout() {}

	public static Layout compute(int width, int height) {
		var c = RealmsCanvas.fit(width, height, 264);
		return new Layout(c.box(547, 204, 186, 72), c.box(532, 300, 216, 48),
			c.box(532, 356, 216, 48), c.box(532, 412, 216, 48),
			c.box(532, 468, 48, 48), c.box(588, 468, 48, 48),
			c.box(644, 468, 48, 48), c.box(700, 468, 48, 48));
	}
}
