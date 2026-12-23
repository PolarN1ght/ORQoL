package com.orqol.gui;

import com.orqol.gui.RealmsCanvas.Box;

/** 加载期间复用连接页的头图和字标，保留原版进度信息。 */
public final class BeyondLoadingLayout {
	public record Layout(Box brandLogo, Box loadingBar) {}

	private BeyondLoadingLayout() {}

	public static Layout compute(int width, int height) {
		var c = RealmsCanvas.fit(width, height, 380);
		return new Layout(c.box(544, 16, 192, 96), c.box(470, 590, 340, 20));
	}

	public static int barFillWidth(int barWidth, float progress) {
		if (barWidth <= 4) {
			return 0;
		}
		float clamped = Math.max(0.0F, Math.min(1.0F, progress));
		return Math.min(barWidth - 4, (int) Math.ceil((barWidth - 4) * clamped));
	}
}
