package com.orqol.gui;

/** 1280×720 设计稿，按高度缩放。极窄窗口给最宽面板留出边距。 */
public record RealmsCanvas(int width, int height, float scale) {
	public record Box(int x, int y, int width, int height) {
		public int right() { return x + width; }
		public int bottom() { return y + height; }
	}

	public static RealmsCanvas fit(int width, int height, int minimumWidth) {
		return new RealmsCanvas(width, height, Math.min(height / 720f, width / (float) minimumWidth));
	}

	// 只对边界取整，避免不同宽度的按钮在非整数缩放时错开一列。
	public Box box(int x, int y, int w, int h) {
		int left = screenX(x);
		int top = screenY(y);
		return new Box(left, top, Math.max(1, screenX(x + w) - left),
			Math.max(1, screenY(y + h) - top));
	}

	private int screenX(int x) {
		return Math.round(width / 2f + (x - 640) * scale);
	}

	private int screenY(int y) {
		return Math.round(height / 2f + (y - 360) * scale);
	}

	public static Box cover(int width, int height) {
		double scale = Math.max(width / 1920.0, height / 1080.0);
		int w = (int) Math.ceil(1920 * scale);
		int h = (int) Math.ceil(1080 * scale);
		return new Box((width - w) / 2, (height - h) / 2, w, h);
	}
}
