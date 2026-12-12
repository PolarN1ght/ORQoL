package com.orqol.render.overlay;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.orqol.lang.Lang;
import com.orqol.lang.TextMask;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * Origin Realms 右上角通知弹窗（{@code originrealms:toast}）的基线补偿重绘。
 *
 * <p>这些提示用两套位图字体排版：{@code minecraft:toast_1}（ascent 18）画标题行、
 * {@code minecraft:toast_2}（ascent 6）画副标题，再用 {@code \uE008}、{@code \uEFF0..\uEFF7}
 * 这类负间距字形把行撑开。整串换组件会把中文画到胶囊外面，所以这里沿用 Boss 条那套：
 * 只隐藏英文的字形、保留字宽，再按「行起点 + 原 ascent 补偿」把中文画回去。
 *
 * <p>同一个类同时处理两种绘制入口：Component（副标题/表头）与 {@link FormattedCharSequence}
 * （标题行）。两者各有一份按身份缓存的解析结果。
 *
 * <p>性能：解析按对象身份缓存（上限 8），命中路径只有一次查表；开关关闭时只读一次配置。
 */
public final class ToastOverlay {
	private static final int VANILLA_ASCENT = 7;
	/** 弹窗右边界（GUI 像素）；中文超出可用宽度就保持原样。 */
	private static final int TOAST_RIGHT_EDGE_PX = 153;
	private static final float WIDTH_OVERFLOW_TOL_PX = 8.0f;
	private static final int MAX_PARSE_CACHE = 8;
	private static final int MAX_GLYPHS = 512;

	private static final Map<Component, Line> COMPONENT_CACHE = new IdentityHashMap<>();
	private static final Map<FormattedCharSequence, Line> SEQUENCE_CACHE = new IdentityHashMap<>();
	private static int rendering;
	/** 上下文窗口：>0 表示正处在通知弹窗的文字绘制里（由 AdvancementToastContextMixin 维护）。 */
	private static int depth;

	private ToastOverlay() {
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

	public static boolean isRendering() {
		return rendering > 0;
	}

	/** {@code toast_1} ascent 18、{@code toast_2} ascent 6；不是这套字体返回 MIN_VALUE。 */
	static int ascentOf(FontDescription font) {
		if (!(font instanceof FontDescription.Resource resource)) {
			return Integer.MIN_VALUE;
		}
		Identifier id = resource.id();
		if (id == null) {
			return Integer.MIN_VALUE;
		}
		String namespace = id.getNamespace();
		String path = id.getPath();
		int raise = 0;
		if ("generated".equals(namespace) && path.startsWith("raised_fonts/")) {
			int infix = path.indexOf("/minecraft/", "raised_fonts/".length());
			if (infix < 0) {
				return Integer.MIN_VALUE;
			}
			try {
				raise = Integer.parseInt(path.substring("raised_fonts/".length(), infix));
			} catch (NumberFormatException ignored) {
				return Integer.MIN_VALUE;
			}
			path = path.substring(infix + "/minecraft/".length());
		} else if (!"minecraft".equals(namespace)) {
			return Integer.MIN_VALUE;
		}
		int base = switch (path) {
			case "toast_1" -> 18;
			case "toast_2" -> 6;
			default -> Integer.MIN_VALUE;
		};
		return base == Integer.MIN_VALUE ? Integer.MIN_VALUE : base + raise;
	}

	/** 副标题 / 表头：{@code text(Font, Component, …)}。 */
	public static boolean tryRenderComponent(GuiGraphicsExtractor graphics, Font font,
			Component text, int x, int y, int color, boolean shadow) {
		if (!Lang.translationOn() || !enabled() || rendering > 0 || depth <= 0 || graphics == null || font == null || text == null) {
			return false;
		}
		Line line = parseComponent(font, text);
		if (line == null) {
			return false;
		}
		MutableComponent masked = Component.empty();
		for (Run run : line.runs) {
			masked.append(Component.literal(run.text)
				.withStyle(run.draw != null ? TextMask.mask(run.style) : run.style));
		}
		rendering++;
		try {
			graphics.text(font, masked, x, y, color, shadow);
			drawRuns(graphics, font, line, x, y, color, shadow);
			return true;
		} finally {
			rendering--;
		}
	}

	/** 标题行：{@code text(Font, FormattedCharSequence, …)}。 */
	public static boolean tryRenderSequence(GuiGraphicsExtractor graphics, Font font,
			FormattedCharSequence sequence, int x, int y, int color, boolean shadow) {
		if (!enabled() || rendering > 0 || depth <= 0 || graphics == null || font == null || sequence == null) {
			return false;
		}
		Line line = parseSequence(font, sequence);
		if (line == null) {
			return false;
		}
		FormattedCharSequence masked = sink -> {
			int[] slot = {0};
			return sequence.accept((index, style, codePoint) -> {
				int current = slot[0]++;
				Style out = line.masked.get(current) ? TextMask.mask(style) : style;
				return sink.accept(index, out, codePoint);
			});
		};
		rendering++;
		try {
			graphics.text(font, masked, x, y, color, shadow);
			drawRuns(graphics, font, line, x, y, color, shadow);
			return true;
		} finally {
			rendering--;
		}
	}

	private static boolean enabled() {
		OrqolConfig config = OrqolConfig.get();
		return config != null && config.toastOverlay;
	}

	private static void drawRuns(GuiGraphicsExtractor graphics, Font font, Line line, int x, int y,
			int color, boolean shadow) {
		for (Run run : line.runs) {
			if (run.draw == null) {
				continue;
			}
			int drawX = Math.round(x + run.x);
			int drawY = y + (VANILLA_ASCENT - run.ascent);
			graphics.text(font, run.draw, drawX, drawY, color, shadow);
		}
	}

	/** 中文是否还能塞进弹窗剩余空间（塞不下就保持英文，不越界）。 */
	private static boolean fits(float runX, float zhWidth) {
		return zhWidth <= Math.max(8f, TOAST_RIGHT_EDGE_PX - runX) + WIDTH_OVERFLOW_TOL_PX;
	}

	private static String translate(String text) {
		if (!Lang.isTranslatableUiText(text)) {
			return null;
		}
		String zh = Lang.translateDrawnString(text);
		if (zh == null || zh.equals(text) || !Lang.hasCjk(zh)) {
			return null;
		}
		return zh;
	}

	private static Line parseComponent(Font font, Component text) {
		Line cached = COMPONENT_CACHE.get(text);
		if (cached != null && cached.revision == Lang.revision()) {
			return cached.runs.isEmpty() ? null : cached;
		}
		List<Run> runs = new ArrayList<>(4);
		float[] cursor = {0f};
		boolean[] any = {false};
		text.visit((style, content) -> {
			if (runs.size() >= 32 || content == null || content.isEmpty()) {
				return Optional.empty();
			}
			Style runStyle = style == null ? Style.EMPTY : style;
			float width = font.width(Component.literal(content).setStyle(runStyle));
			Run run = new Run(content, runStyle, cursor[0], width, ascentOf(runStyle.getFont()));
			cursor[0] += width;
			if (run.ascent != Integer.MIN_VALUE) {
				String zh = translate(content);
				if (zh != null) {
					Component draw = Lang.cjkComponent(zh);
					float zhWidth = font.width(draw);
					if (fits(run.x, zhWidth)) {
						run.draw = draw;
						any[0] = true;
					}
				}
			}
			runs.add(run);
			return Optional.empty();
		}, Style.EMPTY);
		Line line = runs.isEmpty() || !any[0] ? null : new Line(runs, null, Lang.revision());
		if (COMPONENT_CACHE.size() >= MAX_PARSE_CACHE) {
			COMPONENT_CACHE.clear();
		}
		COMPONENT_CACHE.put(text, line == null ? new Line(List.of(), null, Lang.revision()) : line);
		return line;
	}

	private static Line parseSequence(Font font, FormattedCharSequence sequence) {
		Line cached = SEQUENCE_CACHE.get(sequence);
		if (cached != null && cached.revision == Lang.revision()) {
			return cached.runs.isEmpty() ? null : cached;
		}
		List<Glyph> glyphs = new ArrayList<>(32);
		sequence.accept((index, style, codePoint) -> {
			if (glyphs.size() < MAX_GLYPHS) {
				glyphs.add(new Glyph(style == null ? Style.EMPTY : style, codePoint));
			}
			return true;
		});
		List<Run> runs = new ArrayList<>(4);
		BitSet masked = new BitSet(glyphs.size());
		boolean[] any = {false};
		float cursor = 0f;
		int i = 0;
		while (i < glyphs.size()) {
			Style style = glyphs.get(i).style;
			int ascent = ascentOf(style.getFont());
			int start = i;
			StringBuilder raw = new StringBuilder(16);
			while (i < glyphs.size() && glyphs.get(i).style.equals(style)) {
				int cp = glyphs.get(i).codePoint;
				if (cp >= 0x20 && cp != 0x7F) {
					raw.appendCodePoint(cp);
				}
				i++;
			}
			String content = raw.toString();
			float width = content.isEmpty() ? 0f : font.width(Component.literal(content).setStyle(style));
			if (ascent != Integer.MIN_VALUE && !content.isEmpty()) {
				String zh = translate(content);
				if (zh != null) {
					Component draw = Lang.cjkComponent(zh);
					float zhWidth = font.width(draw);
					if (fits(cursor, zhWidth)) {
						for (int slot = start; slot < i; slot++) {
							masked.set(slot);
						}
						runs.add(new Run(content, style, cursor, width, ascent, draw, zhWidth));
						any[0] = true;
						cursor += width;
						continue;
					}
				}
			}
			runs.add(new Run(content, style, cursor, width, ascent));
			cursor += width;
		}
		Line line = !any[0] ? null : new Line(runs, masked, Lang.revision());
		if (SEQUENCE_CACHE.size() >= MAX_PARSE_CACHE) {
			SEQUENCE_CACHE.clear();
		}
		SEQUENCE_CACHE.put(sequence, line == null ? new Line(List.of(), null, Lang.revision()) : line);
		return line;
	}

	private static final class Run {
		final String text;
		final Style style;
		final float x;
		final float width;
		final int ascent;
		Component draw;

		Run(String text, Style style, float x, float width, int ascent) {
			this(text, style, x, width, ascent, null, 0f);
		}

		Run(String text, Style style, float x, float width, int ascent, Component draw,
				float zhWidth) {
			this.text = text;
			this.style = style;
			this.x = x;
			this.width = width;
			this.ascent = ascent;
			this.draw = draw;
		}
	}

	/** 一个绘制入口的一次解析结果；{@code runs} 为空表示「这个对象里没有可翻的 toast 字体」。 */
	private static final class Line {

		final List<Run> runs;
		final BitSet masked;
		final int revision;

		Line(List<Run> runs, BitSet masked, int revision) {
			this.runs = runs;
			this.masked = masked;
			this.revision = revision;
		}
	}

	private record Glyph(Style style, int codePoint) {
	}
}
