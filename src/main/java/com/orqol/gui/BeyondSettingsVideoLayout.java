package com.orqol.gui;

import com.orqol.gui.BeyondSettingsLayout.Box;
import com.orqol.gui.BeyondSettingsLayout.Field;

/** 视频页的读数列为“250 帧/秒”等长数值保留空间。 */
public final class BeyondSettingsVideoLayout {
	/** 26.3 Options.fov() 的内存值为 30..110 度，默认 70；文件 codec 存成 -1..1。 */
	public static final int FOV_MIN = 30;
	public static final int FOV_DEFAULT = 70;
	public static final int FOV_MAX = 110;
	public static final double FOV_DEGREES_PER_UNIT = 40.0D;
	public static final int FPS_UNLIMITED = 260;

	public record Layout(Box resourcePacks, Box skinCustomization, Box moreVideoOptions,
			Box qualityLabel, Box fast, Box fancy, Box fabulous,
			Field renderDistance, Field simulationDistance, Field fov, Field maxFramerate,
			Field pauseShade, Field vsync, Field seeThroughLeaves, Field smoothLighting,
			Field entityShadows, Field improvedTransparency) {}

	private BeyondSettingsVideoLayout() {
	}

	/** 336 = 3 × 110 + 2 × 3。英文快捷入口、资源和预设使用同一套列边界。 */
	private static Box card(BeyondSettingsLayout.Grid grid, int column, int y) {
		return grid.box(251 + column * 113, y, 110, 23);
	}

	public static Box shortcut(int width, int height, boolean shaders) {
		return shortcut(width, height, shaders, false);
	}

	public static Box shortcut(int width, int height, boolean shaders, boolean english) {
		var g = BeyondSettingsLayout.grid(width, height, english);
		if (english) return card(g, shaders ? 1 : 2, 70);
		return shaders ? g.box(343, 72, 96, 18) : g.box(441, 72, 92, 18);
	}

	public record EffectRow(Box card, Box toggle) {}

	public static EffectRow effectRow(int width, int height, int index, boolean toggle) {
		return effectRow(width, height, index, toggle, false);
	}

	public static EffectRow effectRow(int width, int height, int index, boolean toggle, boolean english) {
		var g = BeyondSettingsLayout.grid(width, height, english);
		int columnWidth = english ? 160 : 132;
		int x = 251 + (index % 2) * (columnWidth + 16);
		int y = 95 + (index / 2) * 33;
		// 英文页保留独立开关列，没有开关的模组也只占一张标准卡片。
		int cardWidth = (english || toggle) ? columnWidth - 28 : columnWidth;
		return new EffectRow(g.box(x, y, cardWidth, english ? 26 : 23),
			toggle ? g.box(x + columnWidth - 23, y + (english ? 7 : 5), 23, 12) : null);
	}

	public static String renderDistanceText(int chunks) {
		return chunks + " 区块";
	}

	public static String simulationDistanceText(int chunks) {
		return chunks + " 区块";
	}

	public static String maxFramerateText(int fps) {
		return fps == FPS_UNLIMITED ? "无限制" : fps + " 帧/秒";
	}

	public static String pauseShadeText(int strength) {
		return strength == 0 ? "关闭" : strength + " / " + BeyondPauseLayout.MAX_SHADE;
	}

	/** FancyMenu 的 FOV 变量逻辑：规范化值 >=0.95 显示雷神之锤，=0 显示正常，否则显示角度。 */
	public static String fovText(int degrees) {
		double normalized = fovSliderValue(degrees);
		if (normalized >= 0.95D) {
			return "雷神之锤";
		}
		if (normalized == 0.0D) {
			return "正常";
		}
		return String.valueOf(degrees);
	}

	/** Options.fov() 的 30..110 度映射到 FancyMenu 滑块的 -1..1。 */
	public static double fovSliderValue(int degrees) {
		return (degrees - FOV_DEFAULT) / FOV_DEGREES_PER_UNIT;
	}

	public static int fovDegreesFromSlider(double normalized) {
		long degrees = Math.round(FOV_DEFAULT + normalized * FOV_DEGREES_PER_UNIT);
		return (int) Math.max(FOV_MIN, Math.min(FOV_MAX, degrees));
	}

	public static Layout compute(int width, int height) {
		return compute(width, height, false);
	}

	public static Layout compute(int width, int height, boolean english) {
		var g = BeyondSettingsLayout.grid(width, height, english);
		if (english) {
			return new Layout(card(g, 0, 96), card(g, 1, 96), card(g, 2, 96),
				g.box(251, 190, 140, 12), card(g, 0, 205), card(g, 1, 205), card(g, 2, 205),
				g.slider(125), g.slider(141), g.slider(157), g.slider(173), g.slider(273),
				g.half(1, 190), g.half(0, 234), g.half(1, 234), g.half(0, 252), g.half(1, 252));
		}
		// 保留两排插画的原始像素尺寸，分别以面板中心为轴排布。
		return new Layout(g.box(249, 93, 92, 23), g.box(343, 93, 96, 23), g.box(441, 93, 92, 23),
			g.box(251, 190, 280, 12),
			g.box(247, 205, 95, 23), g.box(343, 205, 95, 23), g.box(439, 205, 95, 23),
			g.slider(122), g.slider(139), g.slider(156), g.slider(173), g.slider(273),
			g.third(0, 234), g.third(1, 234), g.third(2, 234), g.third(0, 252), g.third(1, 252));
	}
}
