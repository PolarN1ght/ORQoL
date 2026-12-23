package com.orqol.gui;

import com.orqol.gui.RealmsCanvas.Box;

public final class BeyondTitleLayout {
	public record Layout(Box logo, Box multiplayer, Box origin, Box singleplayer,
			Box mods, Box settings, Box community, Box exit) {}

	private BeyondTitleLayout() {}

	public static Layout compute(int width, int height) {
		var c = RealmsCanvas.fit(width, height, 380);
		return new Layout(c.box(544, 16, 192, 96),
			c.box(480, 344, 320, 92), c.box(480, 444, 320, 92), c.box(480, 544, 320, 92),
			c.box(480, 648, 74, 40), c.box(562, 648, 74, 40),
			c.box(644, 648, 74, 40), c.box(726, 648, 74, 40));
	}
}
