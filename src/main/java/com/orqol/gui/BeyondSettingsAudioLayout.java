package com.orqol.gui;

import com.orqol.gui.BeyondSettingsLayout.Box;
import com.orqol.gui.BeyondSettingsLayout.Field;

/** 主音量下方留出组间距，十个声源共用百分比列和滑杆起点。 */
public final class BeyondSettingsAudioLayout {
	public record Layout(Box moreSoundOptions, Field subtitles, Field directionalAudio,
			Field master, Field music, Field noteBlocks, Field weather, Field blocks,
			Field hostile, Field friendly, Field players, Field ambient, Field narrator, Field ui) {}

	private BeyondSettingsAudioLayout() {
	}

	/** 音量百分比；参考 FancyMenu 的 calc 变量用 $$value*100 且 decimal=false。 */
	public static String volumeText(double value) {
		return Math.round(value * 100.0D) + "%";
	}

	public static Layout compute(int width, int height) {
		var g = BeyondSettingsLayout.grid(width, height);
		return new Layout(g.box(435, 267, 96, 18), g.toggle(251, 270, 80), g.toggle(343, 270, 80),
			g.volume(93), g.volume(112), g.volume(127), g.volume(142), g.volume(157), g.volume(172),
			g.volume(187), g.volume(202), g.volume(217), g.volume(232), g.volume(247));
	}
}
