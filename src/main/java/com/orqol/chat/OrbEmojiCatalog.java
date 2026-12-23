package com.orqol.chat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ORB 的两页表情表：原样读 ORB 的 {@code emoji_faces.md} / {@code emojis_symbols.md}
 * （markdown 表格，顺序、分块、click 事件 id 都保持不变）。
 *
 * <p>ORB 的 {@code paste_to_chat} 把它在 markdown 链接里的 click 事件 id 包成 {@code :id:} 插进
 * 输入框；这里照做（所以 {@code :kissing_heart} 会得到 {@code ::kissing_heart:}，与 ORB 相同）。
 */
public final class OrbEmojiCatalog {
	public enum Tab {
		FACES("orb_emoji_faces.md"),
		SYMBOLS("orb_emoji_symbols.md");

		final String resource;

		Tab(String resource) {
			this.resource = resource;
		}
	}

	/** glyph = 服务器资源包里的表情字形；id = ORB markdown 的 click: 后面的原样字符串。 */
	public record Entry(String glyph, String id) {
		public String token() {
			return ":" + id + ":";
		}
	}

	/** 一张 markdown 表格：rows 里每个 cell 可以为 null（该行末尾的空格子）。 */
	public record Block(List<List<Entry>> rows) {
	}

	private static final String RESOURCE_DIR = "/assets/orqol/chat/";
	private static final Pattern LINK = Pattern.compile("\\[(.*?)\\]\\(click:(.*?)\\)");
	private static final Pattern SEPARATOR = Pattern.compile(":?-+:?");

	private static volatile List<Block> faces = List.of();
	private static volatile List<Block> symbols = List.of();
	private static volatile boolean loaded;
	private static volatile boolean failed;

	private OrbEmojiCatalog() {
	}

	public static void ensureLoaded() {
		if (loaded || failed) {
			return;
		}
		synchronized (OrbEmojiCatalog.class) {
			if (loaded || failed) {
				return;
			}
			try {
				List<Block> f = read(Tab.FACES);
				List<Block> s = read(Tab.SYMBOLS);
				if (f.isEmpty() || s.isEmpty()) {
					failed = true;
					return;
				}
				faces = List.copyOf(f);
				symbols = List.copyOf(s);
				loaded = true;
			} catch (Throwable t) {
				failed = true;
			}
		}
	}

	public static boolean available() {
		ensureLoaded();
		return loaded;
	}

	public static List<Block> blocks(Tab tab) {
		ensureLoaded();
		return tab == Tab.SYMBOLS ? symbols : faces;
	}

	/** 某页的全部条目（按显示顺序，跳过空格子），自测/统计用。 */
	public static List<Entry> entries(Tab tab) {
		List<Entry> out = new ArrayList<>();
		for (Block block : blocks(tab)) {
			for (List<Entry> row : block.rows()) {
				for (Entry e : row) {
					if (e != null) {
						out.add(e);
					}
				}
			}
		}
		return out;
	}

	/** 按 ORB markdown 表格的排版：首列 x+4，列距 10；首行 y+5，行距 11；表格之间空一行（+9）。 */
	/** 每列宽度：该列最宽的 font.width(glyph) + markdown 表格左右内边距 2。 */
	public static int[] columnWidths(Block block, java.util.function.ToIntFunction<Entry> glyphWidth) {
		int[] widths = new int[ChatOrbLayout.GRID_COLUMNS];
		for (List<Entry> row : block.rows()) {
			for (int col = 0; col < row.size() && col < widths.length; col++) {
				Entry e = row.get(col);
				if (e != null) {
					widths[col] = Math.max(widths[col],
						glyphWidth.applyAsInt(e) + ChatOrbLayout.GRID_COLUMN_PADDING);
				}
			}
		}
		return widths;
	}

	/**
	 * 命中检测。坐标是 640×360 设计坐标（屏幕坐标先经 ChatOrbLayout.Geometry.designX/Y 反变换）。
	 * {@code glyphWidth} 一般是 {@code e -> font.width(e.glyph())}；列宽按该块表格各自算。
	 */
	public static Entry entryAt(Tab tab, int textX, int textY, double mouseX, double mouseY,
			java.util.function.ToIntFunction<Entry> glyphWidth) {
		int y = textY + ChatOrbLayout.GRID_TOP_INSET;
		for (Block block : blocks(tab)) {
			int[] widths = columnWidths(block, glyphWidth);
			for (List<Entry> row : block.rows()) {
				if (mouseY >= y && mouseY < y + ChatOrbLayout.GRID_ROW_STEP) {
					int x = textX + ChatOrbLayout.GRID_LEFT_INSET;
					for (int col = 0; col < widths.length; col++) {
						int w = widths[col];
						if (w <= 0) {
							continue;
						}
						if (mouseX >= x && mouseX < x + w) {
							if (col < row.size()) {
								return row.get(col);
							}
							return null;
						}
						x += w;
					}
					return null;
				}
				y += ChatOrbLayout.GRID_ROW_STEP;
			}
			y += ChatOrbLayout.GRID_BLANK_STEP;
		}
		return null;
	}

	private static List<Block> read(Tab tab) throws IOException {
		InputStream in = OrbEmojiCatalog.class.getResourceAsStream(RESOURCE_DIR + tab.resource);
		if (in == null) {
			return List.of();
		}
		List<Block> blocks = new ArrayList<>();
		List<String> table = new ArrayList<>();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.isBlank()) {
					flush(table, blocks);
					table.clear();
				} else {
					table.add(line);
				}
			}
		}
		flush(table, blocks);
		return blocks;
	}

	private static void flush(List<String> table, List<Block> blocks) {
		if (table.isEmpty()) {
			return;
		}
		List<List<Entry>> rows = new ArrayList<>();
		for (String line : table) {
			String trimmed = line.trim();
			if (!trimmed.startsWith("|")) {
				continue;
			}
			String[] raw = trimmed.split("\\|", -1);
			List<String> cells = new ArrayList<>();
			for (int i = 1; i < raw.length - 1; i++) {
				cells.add(raw[i].trim());
			}
			boolean sep = !cells.isEmpty();
			for (String c : cells) {
				if (c.isEmpty()) {
					sep = false;
					break;
				}
				if (!SEPARATOR.matcher(c).matches()) {
					sep = false;
					break;
				}
			}
			if (sep) {
				continue;
			}
			List<Entry> row = new ArrayList<>(cells.size());
			for (String c : cells) {
				Matcher m = LINK.matcher(c);
				if (m.find()) {
					row.add(new Entry(m.group(1), m.group(2)));
				} else {
					row.add(null);
				}
			}
			while (!row.isEmpty() && row.get(row.size() - 1) == null) {
				row.remove(row.size() - 1);
			}
			if (!row.isEmpty()) {
				rows.add(List.copyOf(row));
			}
		}
		if (!rows.isEmpty()) {
			blocks.add(new Block(List.copyOf(rows)));
		}
	}
}
