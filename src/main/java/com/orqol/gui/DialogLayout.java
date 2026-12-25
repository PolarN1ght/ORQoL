package com.orqol.gui;

/** 背包槽位和按钮按界面原生像素定位。绘制、悬停和点击共用这些边界。 */
public final class DialogLayout {
	private DialogLayout() {}

	public record Box(int x, int y, int w, int h) {
		public int right() { return x + w; }
		public int bottom() { return y + h; }
		public boolean contains(double mx, double my) {
			return mx >= x && mx < right() && my >= y && my < bottom();
		}
		public Box inset(int n) { return new Box(x + n, y + n, w - 2 * n, h - 2 * n); }
		public Box at(int dx, int dy, int width, int height) {
			return new Box(x + dx, y + dy, width, height);
		}
	}

	public record Auction(Box panel, Box close, Box item, Box name, Box quantity, Box price,
			Box inventory, Box confirm) {
		public Box listingRow() {
			return item.at(0, 0, quantity.right() - item.x(), item.h());
		}

		// 原版 9×3 加快捷栏，每格 18×18。索引 0..8 为快捷栏。
		public Box slot(int index) {
			if (index < 0 || index >= 36) throw new IndexOutOfBoundsException(index);
			return inventory.at(index % 9 * 18, index < 9 ? 58 : (index / 9 - 1) * 18, 18, 18);
		}

		public int indexAt(double mx, double my) {
			if (!inventory.contains(mx, my)) return -1;
			int y = (int) (my - inventory.y());
			int col = (int) (mx - inventory.x()) / 18;
			if (y >= 58) return col;
			return y < 54 ? (1 + y / 18) * 9 + col : -1;
		}
	}

	public record Request(Box panel, Box timer, Box avatar, Box name, Box detail,
			Box progress, Box ignore, Box accept) {}

	public static Auction auction(int width, int height) {
		Box p = new Box((width - 176) / 2, (height - 166) / 2, 176, 166);
		return new Auction(p, p.at(158, 6, 11, 11), p.at(7, 28, 24, 24),
			p.at(37, 28, 100, 24), p.at(139, 28, 30, 24), p.at(7, 57, 104, 20),
			p.at(7, 83, 162, 76), p.at(117, 59, 52, 16));
	}

	public static Request request(int width, int height) {
		Box p = new Box((width - 190) / 2, (height - 94) / 2, 190, 94);
		return new Request(p, p.at(147, 6, 37, 12), p.at(9, 33, 18, 18),
			p.at(34, 30, 147, 11), p.at(34, 43, 147, 11), p.at(8, 59, 174, 2),
			p.at(8, 67, 84, 19), p.at(98, 67, 84, 19));
	}
}
