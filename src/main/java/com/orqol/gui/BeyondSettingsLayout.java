package com.orqol.gui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 详细设置页按逻辑尺寸 640×360 等比缩放。 */
public final class BeyondSettingsLayout {
	public static final int DESIGN_WIDTH = 640;
	public static final int DESIGN_HEIGHT = 360;

	public record Box(int x, int y, int width, int height) {
		public int right() { return x + width; }
		public int bottom() { return y + height; }
		public int centerX() { return x + width / 2; }
		public int centerY() { return y + height / 2; }

		public Box inset(int n) {
			return new Box(x + n, y + n, width - n * 2, height - n * 2);
		}
	}

	public enum Tab {
		VIDEO("options_video", "视频设置", "video"),
		MUSIC("options_music", "音乐与声音", "music"),
		CONTROLS("options_controls", "控制", "controls"),
		CHAT("options_chatsettings", "聊天设置", "chat"),
		ACCESSIBILITY("options_asettings", "无障碍设置", null),
		ORB("options_plus", "OR+ 设置", "plus"),
		MODS("options_modmenu", "模组菜单", "mods");

		private final String icon;
		private final String narration;
		private final String homeSprite;

		Tab(String icon, String narration, String homeSprite) {
			this.icon = icon;
			this.narration = narration;
			this.homeSprite = homeSprite;
		}

		/** 空值表示只在详细设置左栏显示。 */
		public String homeSprite() {
			return homeSprite;
		}

		public String icon() {
			return icon;
		}

		public String activeIcon() {
			return icon + "_active";
		}

		public String narration() {
			return narration;
		}
	}

	public record TabBox(Tab tab, Box box) {
	}

	public static final List<Tab> HOME_TABS = Arrays.stream(Tab.values())
		.filter(tab -> tab.homeSprite() != null).toList();

	/** 标签、可选读数和控件共用同一行。仅 control 响应鼠标。 */
	public record Field(Box label, Box value, Box control, float scale) {}

	public record Layout(float scale, Box leftPanel, Box rightPanel, Box headerSettings, Box headerPage,
			Box changeLanguage, Box back, List<TabBox> tabs,
			Field chatVisibility, Field chatColors, Field webLinks, Field promptOnLinks,
			Field commandList, Field reducedF3, Field chatOpacity, Field bgOpacity, Field chatSize,
			Field lineSpacing, Field chatDelay, Field chatWidth, Field focusedHeight, Field unfocusedHeight) {
		public int border() { return Math.max(1, Math.round(scale)); }
	}

	/** 右栏正文占 x=251..531。按边界取整，避免相邻行逐次累积舍入误差。 */
	static record Grid(float scale, float left, float top) {
		Box box(int x, int y, int w, int h) {
			int x0 = Math.round(left + x * scale);
			int y0 = Math.round(top + y * scale);
			return new Box(x0, y0, Math.max(1, Math.round(left + (x + w) * scale) - x0),
				Math.max(1, Math.round(top + (y + h) * scale) - y0));
		}

		Field slider(int y) {
			return new Field(box(251, y, 70, 12), box(325, y, 50, 12), box(383, y, 148, 12), scale);
		}

		Field volume(int y) {
			return new Field(box(251, y, 56, 12), box(311, y, 30, 12), box(349, y, 182, 12), scale);
		}

		Field toggle(int x, int y, int width) {
			return new Field(box(x, y, width - 29, 12), null, box(x + width - 23, y, 23, 12), scale);
		}

		Field third(int column, int y) {
			return toggle(251 + column * 97, y, 86);
		}

		Field half(int column, int y) {
			return toggle(251 + column * 150, y, 130);
		}

		Field mode(int column, int y) {
			int x = 251 + column * 150;
			return new Field(box(x, y, 73, 12), box(x + 78, y, 23, 12), box(x + 107, y, 23, 12), scale);
		}
	}

	private BeyondSettingsLayout() {}

	public static float scale(int width, int height) {
		return Math.min(width / (float) DESIGN_WIDTH, height / (float) DESIGN_HEIGHT);
	}

	static Grid grid(int width, int height) {
		float scale = scale(width, height);
		return new Grid(scale, (width - DESIGN_WIDTH * scale) / 2f, (height - DESIGN_HEIGHT * scale) / 2f);
	}

	public static Layout compute(int width, int height) {
		Grid grid = grid(width, height);
		List<TabBox> tabs = new ArrayList<>();
		for (Tab tab : Tab.values()) {
			tabs.add(new TabBox(tab, grid.box(109, 95 + tabs.size() * 21, 111, 17)));
		}
		return new Layout(grid.scale(), grid.box(98, 63, 133, 233), grid.box(240, 63, 302, 233),
			grid.box(109, 75, 111, 13), grid.box(251, 75, 280, 13),
			grid.box(251, 93, 280, 20), grid.box(109, 266, 88, 19), List.copyOf(tabs),
			grid.third(0, 121), grid.third(1, 121), grid.third(2, 121),
			grid.third(0, 139), grid.third(1, 139), grid.third(2, 139),
			grid.slider(160), grid.slider(176), grid.slider(192), grid.slider(208),
			grid.slider(224), grid.slider(240), grid.slider(256), grid.slider(272));
	}
}
