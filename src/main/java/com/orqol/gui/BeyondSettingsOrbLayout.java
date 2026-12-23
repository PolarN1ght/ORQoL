package com.orqol.gui;

import com.orqol.gui.BeyondSettingsLayout.Box;

/** 翻译接口固定在页首，只有双列开关参与分页。 */
public final class BeyondSettingsOrbLayout {
	public static final int COLUMNS = 2;
	public static final int ROWS = 7;
	public static final int PAGE_SIZE = COLUMNS * ROWS;

	/** 两列各 146 像素，图标向内缩 8 格，与页头对齐。 */
	public static final int ITEM_WIDTH = 146;
	public static final int ITEM_HEIGHT = 16;
	public static final int ITEM_GAP_X = 4;
	public static final int ITEM_GAP_Y = 1;
	public static final int ITEM_X = 243;
	public static final int ITEM_Y = 115;
	public static final String SERVER_IP_LABEL = "主菜单服务器连接地址";
	public static final String API_KEY_LABEL = "API Key";

	public record Layout(BeyondSettingsLayout.Grid grid, Box translation, Box prevPage, Box nextPage, Box pageIndicator,
			Box serverIpLabel, Box serverIpField, Box apiKeyLabel, Box apiKeyField) {
		public Box itemBox(int index) {
			if (index < 0 || index >= PAGE_SIZE) {
				throw new IllegalArgumentException("OR+ page slot out of range: " + index);
			}
			int x = ITEM_X + (index % COLUMNS) * (ITEM_WIDTH + ITEM_GAP_X);
			int y = ITEM_Y + (index / COLUMNS) * (ITEM_HEIGHT + ITEM_GAP_Y);
			return grid.box(x, y, ITEM_WIDTH, ITEM_HEIGHT);
		}
	}

	/** Offsets are relative to the clickable row. Reserve space for shadow and rounding. */
	public record Row(int iconX, int iconY, int iconW, int iconH, int textX, int textWidth, float scale) {
		public float textScale(int pixels, int lineHeight) {
			float preferred = Math.min(scale, ITEM_HEIGHT * scale / (lineHeight + 2));
			return Math.clamp((textWidth - 1f) / Math.max(1, pixels + 1), preferred * 0.80f, preferred);
		}

		/** Only oversized strings move. Pause at both ends so the whole label can be read. */
		public float scroll(int pixels, float textScale, long elapsedMs) {
			float overflow = (pixels + 1) * textScale + 1 - textWidth;
			if (overflow < 0.01f) return 0f;
			long travel = Math.max(900L, Math.round(overflow * 55f / scale));
			long half = 1100L + travel;
			long phase = Math.floorMod(elapsedMs, 2 * half);
			float progress = Math.clamp((Math.min(phase, 2 * half - phase) - 550f) / travel, 0f, 1f);
			return overflow * progress * progress * (3f - 2f * progress);
		}
	}

	public static Row row(Box box) {
		float scale = Math.min(box.width() / (float) ITEM_WIDTH, box.height() / (float) ITEM_HEIGHT);
		int iconW = Math.max(1, Math.round(23 * scale));
		int iconH = Math.max(1, Math.round(12 * scale));
		int x = Math.round(37 * scale);
		int width = Math.max(1, box.width() - x - Math.max(2, Math.round(5 * scale)));
		return new Row(Math.round(8 * scale), (box.height() - iconH) / 2, iconW, iconH, x, width, scale);
	}

	private BeyondSettingsOrbLayout() {
	}

	public static Layout compute(int width, int height) {
		var g = BeyondSettingsLayout.grid(width, height);
		return new Layout(g, g.box(251, 93, 280, 20),
			g.box(251, 235, 16, 16), g.box(515, 235, 16, 16), g.box(303, 234, 176, 18),
			g.box(251, 255, 130, 12), g.box(251, 269, 130, 16),
			g.box(401, 255, 130, 12), g.box(401, 269, 130, 16));
	}
}
