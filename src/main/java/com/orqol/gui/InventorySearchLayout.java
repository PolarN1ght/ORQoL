package com.orqol.gui;

import com.orqol.gui.DialogLayout.Box;

/** 搜索框跟随导航栏。空间不足时缩短弹窗，只移动背包的显示位置。 */
public record InventorySearchLayout(int x, int y, int lift, boolean compact) {
	public static final int WIDTH = NavigatorButtons.BAR_WIDTH, HEIGHT = 54;
	public static final int CLOSE_SIZE = 11;
	private static final int COMPACT_HEIGHT = 34;
	private static final int GAP = 4, MARGIN = 3;

	public static InventorySearchLayout belowBar(int barX, int barY, int screenHeight) {
		int top = barY + NavigatorButtons.BAR_HEIGHT + GAP;
		boolean compact = top + HEIGHT + MARGIN > screenHeight;
		int height = compact ? COMPACT_HEIGHT : HEIGHT;
		int lift = Math.max(0, top + height + MARGIN - screenHeight);
		return new InventorySearchLayout(barX, top - lift, lift, compact);
	}

	public int width() { return WIDTH; }
	public int height() { return compact ? COMPACT_HEIGHT : HEIGHT; }
	public Box panel() { return new Box(x, y, width(), height()); }
	public int fieldX() { return x + (compact ? 66 : 8); }
	public int fieldY() { return y + (compact ? 4 : 26); }
	public int fieldWidth() { return compact ? 88 : 150; }
	public int closeX() { return x + width() - 18; }
	public int closeY() { return y + (compact ? 5 : 6); }
	public Box close() { return new Box(closeX(), closeY(), CLOSE_SIZE, CLOSE_SIZE); }
	public Box submit() { return compact ? panel().at(158, 3, 34, 16) : panel().at(164, 25, 44, 16); }
	public Box tip() { return panel().at(8, compact ? 21 : 42, width() - 16, 10); }
	public boolean hitsClose(double mouseX, double mouseY) { return close().contains(mouseX, mouseY); }
}
