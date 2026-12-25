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
		return compute(width, height, false);
	}

	public static Layout compute(int width, int height, boolean english) {
		var g = BeyondSettingsLayout.grid(width, height, english);
		if (english) {
			return new Layout(g.box(405, 258, 182, 18), g.half(0, 252), g.half(0, 271),
				g.volume(93), g.volume(109), g.volume(123), g.volume(137), g.volume(151), g.volume(165),
				g.volume(179), g.volume(193), g.volume(207), g.volume(221), g.volume(235));
		}
		return new Layout(g.box(435, 267, 96, 18), g.toggle(251, 270, 80), g.toggle(343, 270, 80),
			g.volume(93), g.volume(112), g.volume(127), g.volume(142), g.volume(157), g.volume(172),
			g.volume(187), g.volume(202), g.volume(217), g.volume(232), g.volume(247));
	}
}
