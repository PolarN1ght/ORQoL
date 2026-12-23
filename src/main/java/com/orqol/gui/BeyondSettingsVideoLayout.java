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
		var g = BeyondSettingsLayout.grid(width, height);
		// 保留两排插画的原始像素尺寸，分别以面板中心为轴排布。
		return new Layout(g.box(249, 93, 92, 23), g.box(343, 93, 96, 23), g.box(441, 93, 92, 23),
			g.box(251, 190, 280, 12), g.box(247, 205, 95, 23), g.box(343, 205, 95, 23), g.box(439, 205, 95, 23),
			g.slider(122), g.slider(139), g.slider(156), g.slider(173), g.slider(273),
			g.third(0, 234), g.third(1, 234), g.third(2, 234),
			g.third(0, 252), g.third(1, 252));
	}
}
