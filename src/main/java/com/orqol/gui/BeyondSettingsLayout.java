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

		/** 英文和插画按钮共用同一字号。额外加宽的资源包字体由绘制端裁剪滚动。 */
		public float textScale(boolean english, float preferred, int pixels, int lineHeight) {
			if (english) return preferred;
			return Math.min(preferred, Math.min(width / (float) pixels, height / (float) lineHeight));
		}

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

	/** 设置首页使用 1280 × 720 素材坐标。两种语言以三列按钮的边界确定面板和底栏。 */
	public record Home(Box panel, Box back, Box help, List<Box> cards, Box done) {}

	public static Home home(boolean english) {
		int button = english ? 192 : 150;
		int gap = 12;
		int content = button * 3 + gap * 2;
		int x = (1280 - content) / 2;
		int top = (720 - 292) / 2;
		int row = 78 + (english ? gap : 10);
		var cards = new ArrayList<Box>();
		for (int i = 0; i < HOME_TABS.size(); i++) {
			cards.add(new Box(x + i % 3 * (button + gap), top + 62 + i / 3 * row, button, 78));
		}
		return new Home(new Box(x - 14, top, content + 28, 292),
			new Box(x - 2, top + 10, 32, 32), new Box(x + content - 30, top + 10, 32, 32),
			List.copyOf(cards), new Box(x, top + 62 + 2 * row, content, 38));
	}

	/** 标签、可选读数和控件共用同一行。仅 control 响应鼠标。 */
	public record Field(Box label, Box value, Box control, float scale) {}

	public record Layout(float scale, Box leftPanel, Box rightPanel, Box headerSettings, Box headerPage,
			Box changeLanguage, Box back, List<TabBox> tabs,
			Field chatVisibility, Field chatColors, Field webLinks, Field promptOnLinks,
			Field commandList, Field reducedF3, Field chatOpacity, Field bgOpacity, Field chatSize,
			Field lineSpacing, Field chatDelay, Field chatWidth, Field focusedHeight, Field unfocusedHeight) {
		public int border() { return Math.max(1, Math.round(scale)); }
	}

	/** 英文两侧等宽扩展，保留面板间距与控件原始高度。 */
	public static final int EN_EXTRA = 56;

	/** 右栏正文从 x=251 开始。按边界取整，避免逐行累积舍入误差。 */
	static record Grid(float scale, float left, float top, boolean english) {
		Box box(int x, int y, int w, int h) {
			int x0 = Math.round(left + x * scale);
			int y0 = Math.round(top + y * scale);
			return new Box(x0, y0, Math.max(1, Math.round(left + (x + w) * scale) - x0),
				Math.max(1, Math.round(top + (y + h) * scale) - y0));
		}

		Field slider(int y) {
			// 26.3 "Text Background Opacity" 含阴影 126 px，延迟读数最长 69 px。
			if (english) return new Field(box(251, y, 130, 12), box(385, y, 80, 12), box(473, y, 114, 12), scale);
			return new Field(box(251, y, 70, 12), box(325, y, 50, 12), box(383, y, 148, 12), scale);
		}

		Field volume(int y) {
			if (english) return new Field(box(251, y, 112, 12), box(367, y, 30, 12), box(405, y, 182, 12), scale);
			return new Field(box(251, y, 56, 12), box(311, y, 30, 12), box(349, y, 182, 12), scale);
		}

		Field toggle(int x, int y, int width) {
			return new Field(box(x, y, width - 29, 12), null, box(x + width - 23, y, 23, 12), scale);
		}

		Field third(int column, int y) {
			return toggle(251 + column * 97, y, 86);
		}

		Field half(int column, int y) {
			if (english) return column == 0 ? toggle(251, y, 140) : toggle(405, y, 182);
			return toggle(251 + column * 150, y, 130);
		}

		Field mode(int column, int y) {
			if (english) {
				int x = column == 0 ? 251 : 405;
				int end = column == 0 ? 391 : 587;
				return new Field(box(x, y, end - x - 73, 12), box(end - 67, y, 38, 12), box(end - 23, y, 23, 12), scale);
			}
			int x = 251 + column * 150;
			return new Field(box(x, y, 73, 12), box(x + 78, y, 23, 12), box(x + 107, y, 23, 12), scale);
		}
	}

	private BeyondSettingsLayout() {}

	public static float scale(int width, int height) {
		return Math.min(width / (float) DESIGN_WIDTH, height / (float) DESIGN_HEIGHT);
	}

	static float scroll(float overflow, float scale, long elapsedMs) {
		if (overflow < 0.01f) return 0f;
		long travel = Math.max(900L, Math.round(overflow * 55f / scale));
		long half = 1100L + travel;
		long phase = Math.floorMod(elapsedMs, 2 * half);
		float progress = Math.clamp((Math.min(phase, 2 * half - phase) - 550f) / travel, 0f, 1f);
		return overflow * progress * progress * (3f - 2f * progress);
	}

	static Grid grid(int width, int height) {
		return grid(width, height, false);
	}

	static Grid grid(int width, int height, boolean english) {
		float scale = scale(width, height);
		return new Grid(scale, (width - DESIGN_WIDTH * scale) / 2f, (height - DESIGN_HEIGHT * scale) / 2f, english);
	}

	public static Layout compute(int width, int height) {
		return compute(width, height, false);
	}

	public static Layout compute(int width, int height, boolean english) {
		Grid grid = grid(width, height, english);
		int extra = english ? EN_EXTRA : 0;
		List<TabBox> tabs = new ArrayList<>();
		for (Tab tab : Tab.values()) {
			tabs.add(new TabBox(tab, grid.box(109 - extra, 95 + tabs.size() * 21, 111 + extra, 17)));
		}
		return new Layout(grid.scale(), grid.box(98 - extra, 63, 133 + extra, 233), grid.box(240, 63, 302 + extra, 233),
			grid.box(109 - extra, 75, 111 + extra, 13), grid.box(251, 75, 280 + extra, 13),
			grid.box(251, 93, 280 + extra, 20), grid.box(109 - extra, 266, 88, 19), List.copyOf(tabs),
			english ? grid.half(0, 116) : grid.third(0, 121),
			english ? grid.half(1, 116) : grid.third(1, 121),
			english ? grid.half(0, 131) : grid.third(2, 121),
			english ? grid.half(1, 131) : grid.third(0, 139),
			english ? grid.half(0, 146) : grid.third(1, 139),
			english ? grid.half(1, 146) : grid.third(2, 139),
			grid.slider(160), grid.slider(176), grid.slider(192), grid.slider(208),
			grid.slider(224), grid.slider(240), grid.slider(256), grid.slider(272));
	}
}
