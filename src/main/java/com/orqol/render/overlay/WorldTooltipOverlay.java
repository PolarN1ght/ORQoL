package com.orqol.render.overlay;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.resources.Identifier;

/**
 * Origin Realms 世界内 2× 方块提示框（{@code generated:block_tooltip/line1..8}、
 * 旧版 {@code minecraft:tooltip_line1..3}）的中文重绘。
 *
 * <p>服务器把多行内容压在一条 subtitle 组件里：每行用不同字体的负 ascent 垂直分层、用
 * {@code U+EFE0..EFFF} 的负/正空格做 1 像素级字距、紫框由 {@code U+E100..E11F} 瓦片拼出。
 * 整串换字会把行距和框全打乱，所以这里按 lingua-franca 的做法重建：
 * <ol>
 *   <li>按每个字形的真实 advance 还原 (行号, 1x x)；</li>
 *   <li>把 ASCII 行走词典翻译，图标/贴图字形原样保留；</li>
 *   <li>切回 1x GUI 像素（{@code scale(0.5)}），用同色紫框 + 中文重新排版，框宽随译文自适应。</li>
 * </ol>
 *
 * <p>几何常量来自 lingua-franca 在 OR 26.3 上的实测：subtitle 画在 y=5、2 倍缩放，
 * 框顶 12、首行 16、行距 10、底边额外 6、水平内边距 5。
 *
 * <p>性能：解析按 Component 身份缓存（上限 8），命中路径只有一次查表；开关关闭时只读一次配置。
 */
public final class WorldTooltipOverlay {
	private static final String GENERATED_NS = "generated";
	private static final String TOOLTIP_PREFIX = "block_tooltip/line";
	private static final String MINECRAFT_NS = "minecraft";
	private static final String LEGACY_PREFIX = "tooltip_line";
	private static final String OFFSET_SUFFIX = "_offset";

	private static final int MAX_LINE_INDEX = 32;
	private static final int BG_TILE_MIN = 0xE100;
	private static final int BG_TILE_MAX = 0xE11F;
	private static final int STRUCK_MIN = 0xE200;
	private static final int STRUCK_MAX = 0xE20B;

	private static final int FILL_RGB = 0x100010;
	private static final int FILL_BASE_ALPHA = 0xF0;
	private static final int BORDER_RGB = 0x2E0057;
	private static final int BORDER_BASE_ALPHA = 0xF5;

	/** 默认字体 ascent；图标按「7 - 字体自身 top」对齐基线。 */
	private static final int VANILLA_ASCENT = 7;
	private static final int BOX_TOP_Y = 12;
	private static final int FIRST_LINE_Y = 16;
	private static final int LINE_STEP_Y = 10;
	private static final int BOX_EXTRA_HEIGHT = 6;
	private static final int BOX_PAD_X = 5;
	private static final int MIN_BOX_WIDTH = 16;
	private static final int MAX_PARSE_CACHE = 8;

	/** 每种图标字体的基线探测结果（'A' 的 top），NaN = 探测失败走兜底。 */
	private static final Map<FontDescription, Float> ICON_TOP = new IdentityHashMap<>();

	private static final Map<Component, Parsed> CACHE = new IdentityHashMap<>();
	private static int rendering;
	private static int depth;

	private WorldTooltipOverlay() {
	}

	public static void enter() {
		depth++;
	}

	public static void exit() {
		if (depth > 0) {
			depth--;
		}
	}

	public static void reset() {
		depth = 0;
	}

	public static boolean tryRender(GuiGraphicsExtractor graphics, Font font, Component text,
			int color) {
		if (rendering > 0 || depth <= 0 || !Lang.translationOn()) {
			return false;
		}
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.worldTooltipOverlay) {
			return false;
		}
		int alpha = (color >>> 24) & 0xFF;
		if (alpha < 4 || graphics == null || font == null || text == null) {
			return false;
		}
		Parsed parsed = parseCached(font, text);
		if (parsed == null) {
			return false;
		}
		render(graphics, font, parsed, alpha);
		return true;
	}

	private static Parsed parseCached(Font font, Component text) {
		Parsed cached = CACHE.get(text);
		if (cached != null && cached.revision == Lang.revision()) {
			return cached.rows.isEmpty() ? null : cached;
		}
		if (CACHE.size() >= MAX_PARSE_CACHE) {
			CACHE.clear();
		}
		Parsed parsed = parse(font, text);
		CACHE.put(text, parsed == null
			? new Parsed(new TreeMap<>(), 0, 0, false, Lang.revision())
			: parsed);
		return parsed;
	}

	private static Parsed parse(Font font, Component text) {
		TreeMap<Integer, List<Part>> rows = new TreeMap<>();
		float[] pen = {0f};
		boolean[] hasBackground = {false};
		int[] bgRows = {0};
		TooltipRunGrouper open = new TooltipRunGrouper();
		boolean[] sawTooltipFont = {false};

		text.getVisualOrderText().accept((index, style, cp) -> {
			Style resolved = style == null ? Style.EMPTY : style;
			TooltipLine line = parseFont(resolved.getFont());
			float advance = advance1x(font, resolved, cp);
			if (isInvisible(cp)) {
				pen[0] += advance;
				return true;
			}
			if (line == null) {
				// 出现非提示框字体的可见字形：不是 OR 的多行提示框，整条放弃。
				addText(rows, open.flush());
				return false;
			}
			sawTooltipFont[0] = true;
			float x2x = pen[0] * 2f + (line.offset ? 1f : 0f);
			if (line.blockTooltip && cp >= BG_TILE_MIN && cp <= BG_TILE_MAX) {
				hasBackground[0] = true;
				bgRows[0] = Math.max(bgRows[0], (cp - BG_TILE_MIN) / 4 + 1);
				pen[0] += advance;
				return true;
			}
			if (cp >= 0x21 && cp <= 0x7E) {
				addText(rows, open.accept(line.index, cp, x2x, advance * 2f, resolved));
			} else if (cp >= STRUCK_MIN && cp <= STRUCK_MAX) {
				addText(rows, open.accept(line.index, decodeStruck(cp), x2x, advance * 2f, resolved));
			} else if (isSheetSymbol(cp)) {
				addText(rows, open.accept(line.index, cp, x2x, advance * 2f, resolved));
			} else {
				addText(rows, open.flush());
				partition(rows, line.index).add(new Icon(cp, line.baseFont, x2x));
			}
			pen[0] += advance;
			return true;
		});
		addText(rows, open.flush());
		if (!sawTooltipFont[0] || rows.isEmpty()) {
			return null;
		}
		int totalRows = Math.max(bgRows[0], rows.lastKey());
		return new Parsed(rows, totalRows, bgRows[0], hasBackground[0], Lang.revision());
	}

	/** 把分组器吐出的文字段按行追加到 parts（顺序与图标一致）。 */
	private static void addText(TreeMap<Integer, List<Part>> rows, TooltipRunGrouper.Run run) {
		if (run != null) {
			partition(rows, run.line()).add(new Text(run.text(), run.style()));
		}
	}

	private static List<Part> partition(TreeMap<Integer, List<Part>> rows, int line) {
		return rows.computeIfAbsent(line, k -> new ArrayList<>(4));
	}

	private static void render(GuiGraphicsExtractor graphics, Font font, Parsed parsed, int alpha) {
		// 布局（翻译 + 测宽 + 图标位置）只在「首次/字体变化/词典变化」时算一次并缓存；
		// 每帧只做绘制与几处整数运算。热路径零分配是硬要求（这个提示框持续显示时每帧都会走到）。
		List<Row> rows = parsed.layout(font);
		int maxWidth = parsed.maxWidth;
		int whiteWithAlpha = (alpha << 24) | 0x00FFFFFF;
		graphics.pose().pushMatrix();
		rendering++;
		try {
			// subtitle 在 2× 缩放下绘制；乘 0.5 回到 1x GUI 像素（原点=准星中心）。
			graphics.pose().scale(0.5f, 0.5f);
			int boxWidth = Math.max(MIN_BOX_WIDTH, maxWidth + BOX_PAD_X * 2);
			int halfScreen = graphics.guiWidth() / 2;
			int boxLeft = -boxWidth / 2;
			int minLeft = -halfScreen + 4;
			int maxLeft = halfScreen - 4 - boxWidth;
			boxLeft = maxLeft >= minLeft ? Math.max(minLeft, Math.min(maxLeft, boxLeft)) : minLeft;

			if (parsed.hasBackground) {
				// 框高只按「框内行数」算：框外的操作提示（- Right-Click to …）不属于框体。
				int boxHeight = BOX_EXTRA_HEIGHT + parsed.bgRows * LINE_STEP_Y;
				int fillAlpha = (FILL_BASE_ALPHA * alpha) / 255;
				int borderAlpha = (BORDER_BASE_ALPHA * alpha) / 255;
				graphics.fill(boxLeft + 1, BOX_TOP_Y + 1, boxLeft + boxWidth - 1,
					BOX_TOP_Y + boxHeight - 1, (fillAlpha << 24) | FILL_RGB);
				graphics.outline(boxLeft, BOX_TOP_Y, boxWidth, boxHeight,
					(borderAlpha << 24) | BORDER_RGB);
			}
			int boxBottom = BOX_TOP_Y + BOX_EXTRA_HEIGHT + parsed.bgRows * LINE_STEP_Y;
			for (int i = 0; i < rows.size(); i++) {
				Row row = rows.get(i);
				if (row == null) {
					continue;
				}
				int lineY = row.outside
					? boxBottom + 2 + (i - parsed.bgRows) * LINE_STEP_Y
					: FIRST_LINE_Y + i * LINE_STEP_Y;
				int drawX = !parsed.hasBackground || row.outside
					? -row.width / 2
					: boxLeft + BOX_PAD_X;
				for (Draw draw : row.ops) {
					if (draw.icon == null) {
						graphics.text(font, draw.component, drawX, lineY, whiteWithAlpha, true);
					} else {
						graphics.pose().pushMatrix();
						graphics.pose().translate(drawX, lineY);
						graphics.pose().scale(2.0f, 2.0f);
						graphics.text(font, draw.component, 0, draw.localY, whiteWithAlpha, false);
						graphics.pose().popMatrix();
					}
					drawX += draw.width;
				}
			}
		} finally {
			rendering--;
			graphics.pose().popMatrix();
		}
	}

	/** 字体 → (行号, offset, 是否 block_tooltip)；不是提示框字体返回 null。 */
	static TooltipLine parseFont(FontDescription font) {
		if (!(font instanceof FontDescription.Resource resource)) {
			return null;
		}
		Identifier id = resource.id();
		String namespace = id.getNamespace();
		String path = id.getPath();
		boolean blockTooltip;
		String tail;
		if (GENERATED_NS.equals(namespace) && path.startsWith(TOOLTIP_PREFIX)) {
			blockTooltip = true;
			tail = path.substring(TOOLTIP_PREFIX.length());
		} else if (MINECRAFT_NS.equals(namespace) && path.startsWith(LEGACY_PREFIX)) {
			blockTooltip = false;
			tail = path.substring(LEGACY_PREFIX.length());
		} else {
			return null;
		}
		boolean offset = tail.endsWith(OFFSET_SUFFIX);
		String digits = offset ? tail.substring(0, tail.length() - OFFSET_SUFFIX.length()) : tail;
		if (digits.isEmpty() || digits.length() > 2) {
			return null;
		}
		int line = 0;
		for (int i = 0; i < digits.length(); i++) {
			char c = digits.charAt(i);
			if (c < '0' || c > '9') {
				return null;
			}
			line = line * 10 + (c - '0');
		}
		if (line < 1 || line > MAX_LINE_INDEX) {
			return null;
		}
		FontDescription base = offset
			? new FontDescription.Resource(Identifier.fromNamespaceAndPath(namespace,
				(blockTooltip ? TOOLTIP_PREFIX : LEGACY_PREFIX) + line))
			: font;
		return new TooltipLine(line, offset, blockTooltip, base);
	}

	/**
	 * 图标（私用区贴图字形）在 1x 行内的 y 偏移。
	 *
	 * <p>贴图字体的字形本身是抬高过的，直接用 0 会掉到行下面。这里探测该字体 'A' 的
	 * {@code top}，按「默认字体 baseline 7 − top」换算；探测失败才退回 lingua-franca 的兜底公式。
	 */
	private static int iconLocalY(Font font, int line, FontDescription descriptor) {
		float top = ICON_TOP.computeIfAbsent(descriptor, d -> probeTop(font, d));
		if (Float.isNaN(top)) {
			return -3 - (line - 1) * 5;
		}
		return Math.round(VANILLA_ASCENT - top);
	}

	private static float probeTop(Font font, FontDescription descriptor) {
		try {
			FormattedCharSequence probe = Component.literal("A")
				.withStyle(Style.EMPTY.withFont(descriptor))
				.getVisualOrderText();
			Font.PreparedText prepared = font.prepareText(probe, 0f, 0f, -1, false, false, 0);
			float[] top = {Float.NaN};
			prepared.visit(new Font.GlyphVisitor() {
				@Override
				public void acceptGlyph(net.minecraft.client.gui.font.TextRenderable.Styled glyph) {
					if (Float.isNaN(top[0])) {
						top[0] = glyph.top();
					}
				}
			});
			return top[0];
		} catch (Throwable ignored) {
			return Float.NaN;
		}
	}
	private static float advance1x(Font font, Style style, int codePoint) {
		String glyph = new String(Character.toChars(codePoint));
		return font.width(Component.literal(glyph).setStyle(style));
	}

	private static boolean isInvisible(int cp) {
		return cp == ' ' || cp == '\u00A0' || cp == '\u200B' || cp == 0x200C
			|| cp == 0xC1FA || (cp >= 0xEFE0 && cp <= 0xEFFF);
	}

	private static boolean isSheetSymbol(int cp) {
		return cp >= 0x2500 && cp <= 0x259F;
	}

	private static int decodeStruck(int cp) {
		int offset = cp - STRUCK_MIN;
		return switch (offset) {
			case 10 -> ',';
			case 11 -> '.';
			default -> offset >= 0 && offset <= 9 ? '0' + offset : '?';
		};
	}

	// ---- 数据 ----

	private interface Part {
	}

	private record Text(String value, Style style) implements Part {
	}

	private record Icon(int codePoint, FontDescription font, float x2x) implements Part {
	}
	private record Draw(Component component, Component icon, int width, int iconWidth, int localY) {
	}

	private record Row(List<Draw> ops, int width, boolean outside) {
	}

	private static final class Parsed {
		final TreeMap<Integer, List<Part>> rows;
		final int totalRows;
		final int bgRows;
		final boolean hasBackground;
		final int revision;
		private List<Row> layout;
		private Font layoutFont;
		private int maxWidth;

		Parsed(TreeMap<Integer, List<Part>> rows, int totalRows, int bgRows, boolean hasBackground,
				int revision) {
			this.rows = rows;
			this.totalRows = totalRows;
			this.bgRows = bgRows;
			this.hasBackground = hasBackground;
			this.revision = revision;
		}

		/**
		 * 把字形段翻译成可绘制行并测宽，结果按 (字体, 词典代次) 缓存。
		 *
		 * <p>缓存键是 {@link Font} **实例**：资源重载会换掉 Font 实例，宽度与图标基线都得重算。
		 *
		 * <p>框内行（line ≤ bgRows）是「分栏」：每段独立翻译，按列左对齐。
		 * 框外行（line &gt; bgRows，例如 {@code - Right-Click to Purchase}）是「整句」：
		 * 服务端用换色分段，逐段翻会把句子拆散（实测 `Purchase` 被单独翻成「购买」塞进框底），
		 * 所以先按空格拼成整句再翻，图标仍按原顺序排在前面。
		 */
		List<Row> layout(Font font) {
			if (layout != null && layoutFont == font) {
				return layout;
			}
			List<Row> built = new ArrayList<>(totalRows);
			int widest = 0;
			for (int line = 1; line <= totalRows; line++) {
				List<Part> parts = rows.get(line);
				if (parts == null || parts.isEmpty()) {
					built.add(null);
					continue;
				}
				boolean outside = hasBackground && line > bgRows;
				List<Draw> ops = new ArrayList<>(parts.size());
				int width = 0;
				if (outside) {
					// 图标先按原顺序排（宽度保持不变），文字整句翻译成一个中文段。
					List<Part> textParts = new ArrayList<>(parts.size());
					for (Part part : parts) {
						if (part instanceof Icon icon) {
							Component iconComp = Component.literal(
									new String(Character.toChars(icon.codePoint)))
								.setStyle(Style.EMPTY.withFont(icon.font));
							int w = Math.max(2, Math.round(font.width(iconComp) * 0.5f));
							ops.add(new Draw(iconComp, iconComp, w, w, iconLocalY(font, line, icon.font)));
							width += w;
						} else if (part instanceof Text text) {
							textParts.add(text);
						}
					}
					Draw sentence = sentenceDraw(font, textParts);
					if (sentence != null) {
						ops.add(sentence);
						width += sentence.width();
					}
				} else {
					for (Part part : parts) {
						if (part instanceof Text text) {
							String zh = Lang.translateDrawnString(text.value);
							Component draw;
							if (zh != null && !zh.equals(text.value) && Lang.hasCjk(zh)) {
								draw = Lang.cjkComponent(zh);
							} else {
								draw = Component.literal(text.value).setStyle(text.style);
							}
							int w = font.width(draw);
							ops.add(new Draw(draw, null, w, w, 0));
							width += w;
						} else if (part instanceof Icon icon) {
							Component iconComp = Component.literal(
									new String(Character.toChars(icon.codePoint)))
								.setStyle(Style.EMPTY.withFont(icon.font));
							int w = Math.max(2, Math.round(font.width(iconComp) * 0.5f));
							ops.add(new Draw(iconComp, iconComp, w, w, iconLocalY(font, line, icon.font)));
							width += w;
						}
					}
				}
				widest = Math.max(widest, width);
				built.add(new Row(ops, width, outside));
			}
			layoutFont = font;
			maxWidth = widest;
			layout = built;
			return built;
		}

		/** 框外整句：拼成一句话翻译；整句没命中时退回逐段原文，避免半句中文半句英文。 */
		private static Draw sentenceDraw(Font font, List<Part> textParts) {
			if (textParts.isEmpty()) {
				return null;
			}
			StringBuilder joined = new StringBuilder(32);
			for (Part part : textParts) {
				Text text = (Text) part;
				String piece = text.value.trim();
				if (piece.isEmpty()) {
					continue;
				}
				if (joined.length() > 0) {
					joined.append(' ');
				}
				joined.append(piece);
			}
			String sentence = joined.toString();
			if (sentence.isEmpty()) {
				return null;
			}
			String zh = Lang.translateDrawnString(sentence);
			Component draw;
			if (zh != null && !zh.equals(sentence) && Lang.hasCjk(zh)) {
				draw = Lang.cjkComponent(zh);
			} else {
				draw = Component.literal(sentence).setStyle(((Text) textParts.get(0)).style);
			}
			int width = font.width(draw);
			return new Draw(draw, null, width, width, 0);
		}
	}

	static record TooltipLine(int index, boolean offset, boolean blockTooltip, FontDescription baseFont) {
	}
}
