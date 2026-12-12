package com.orqol.render.overlay;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.orqol.lang.TextMask;
import java.util.ArrayList;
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

/**
 * 服务器自绘 Boss 条胶囊（{@code minecraft:boss_bar_1/2/3} 位图字体）的基线补偿重绘。
 *
 * <p>为什么不能只换文本：这些字体把字形「抬高」了（boss_bar_1 的 ascent = 3，2/3 = 5，
 * {@code generated:raised_fonts/<n>/minecraft/…} 再抬 n），中文如果按默认 ascent 7 画在同一个 y，
 * 会整体下坠 2–4 像素，胶囊里的文字就不再垂直居中；而如果整串换组件，字宽也会变，
 * 左侧图标、右侧时间、VISITOR 徽章会跟着错位。
 *
 * <p>做法（移植 lingua-franca 的 {@code BossBarOverlay}，去掉它的异步/缓存那层）：
 * <ol>
 *   <li>按组件顺序把字形分成 run，记下每个 run 的 x 偏移、宽度、以及字体带来的 ascent；</li>
 *   <li>只翻能翻的 run（{@link Lang#isTranslatableUiText} + 词典），并检查中文宽度不超原 run；</li>
 *   <li>原组件整体用 {@link TextMask} 隐藏（保留字宽，图标/负空格/热区不动），
 *       再把中文以默认字体画在「run 中心 + 原 ascent 补偿」的位置；</li>
 *   <li>整行都翻不出来时退回 {@link Lang#translate} 的整串结果，同样做基线补偿。</li>
 * </ol>
 *
 * <p>性能：解析结果按 {@link Component} 身份缓存（Boss 条名称对象每帧是同一个），
 * 命中路径只有一次 IdentityHashMap 查表 + 版本号比较；关掉开关时只读一次配置。
 */
public final class BossBarOverlay {
	/** 默认字体的 ascent；中文按它画，再减去原字体的 ascent 做补偿。 */
	private static final int VANILLA_ASCENT = 7;
	/** 中文比原 run 宽出这么多像素就不替换（保持原样，避免压到相邻元素）。 */
	private static final float WIDTH_OVERFLOW_TOL_PX = 3.0f;
	private static final int MAX_PARSE_CACHE = 16;
	private static final int MAX_RUNS = 64;

	private static final Map<Component, Parsed> CACHE = new IdentityHashMap<>();
	/** 「是不是 Boss 条字体」的身份缓存：getName 每帧调用，不能每帧遍历组件树。 */
	private static final Map<Component, Boolean> FONT_CACHE = new IdentityHashMap<>();
	private static final int MAX_FONT_CACHE = 16;
	/** 重绘期间的重入保护：我们自己调用的 gfx.text 会再进同一个注入点。 */
	private static int rendering;
	/** 上下文窗口：>0 表示正处在 Boss 条名称那一次绘制里（由 BossHealthOverlayContextMixin 维护）。 */
	private static int depth;

	private BossBarOverlay() {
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

	/**
	 * 这个组件是不是用 Boss 条位图字体画的（决定要不要让 {@code BossEventTranslateMixin} 让路）。
	 *
	 * <p>{@code BossEvent#getName} 每帧都会被调用一次，所以结果按组件身份缓存；
	 * Boss 条名称对象是稳定的，命中路径只有一次 IdentityHashMap 查表。
	 */
	/** 是否处在 BossHealthOverlay 的绘制窗口内（供探针判断，避免把普通文字也记下来）。 */
	public static boolean inWindow() {
		return depth > 0;
	}

	public static boolean usesBossBarFont(Component text) {
		if (text == null) {
			return false;
		}
		Boolean cached = FONT_CACHE.get(text);
		if (cached != null) {
			return cached;
		}
		boolean[] found = {false};
		text.visit((style, content) -> {
			if (style != null && ascentOf(style.getFont()) != Integer.MIN_VALUE) {
				found[0] = true;
				return Optional.of(Boolean.TRUE);
			}
			return Optional.empty();
		}, Style.EMPTY);
		if (FONT_CACHE.size() >= MAX_FONT_CACHE) {
			FONT_CACHE.clear();
		}
		FONT_CACHE.put(text, found[0]);
		return found[0];
	}

	/**
	 * 在 {@code BossHealthOverlay} 绘制名称的那一次调用上接管。
	 *
	 * @return true 表示已经画完、调用方应取消原绘制
	 */
	public static boolean tryRender(GuiGraphicsExtractor graphics, Font font, Component text,
			int x, int y, int color, boolean shadow) {
		if (rendering > 0 || !Lang.translationOn()) {
			return false;
		}
		if (depth <= 0) {
			return false;
		}
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.bossBarOverlay) {
			return false;
		}
		if (graphics == null || font == null || text == null) {
			return false;
		}
		Parsed parsed = parseCached(font, text);
		if (parsed == null) {
			return false;
		}
		boolean wholeLine = parsed.zhWhole != null;
		// 掩码组件与解析结果同生命周期：Boss 条名称每帧都画，这里不能每帧重建组件树。
		MutableComponent masked = parsed.masked;
		if (masked == null) {
			masked = Component.empty();
			for (Run run : parsed.runs) {
				boolean hide = wholeLine || run.draw != null;
				masked.append(Component.literal(run.text)
					.withStyle(hide ? TextMask.mask(run.style) : run.style));
			}
			parsed.masked = masked;
		}
		rendering++;
		try {
			// 先按原文画一遍（被掩码的字形只推进游标）——图标、负空格、右侧时间全部维持原样。
			graphics.text(font, masked, x, y, color, shadow);
			if (wholeLine) {
				int width = font.width(parsed.zhWhole);
				int drawX = Math.round(x + (parsed.totalWidth - width) * 0.5f);
				int drawY = y + (VANILLA_ASCENT - parsed.firstAscent);
				graphics.text(font, parsed.zhWhole, drawX, drawY, color, shadow);
				return true;
			}
			for (Run run : parsed.runs) {
				if (run.draw == null) {
					continue;
				}
				int drawX = Math.round(x + run.x + (run.width - run.zhWidth) * 0.5f);
				int drawY = y + (VANILLA_ASCENT - run.ascent);
				graphics.text(font, run.draw, drawX, drawY, color, shadow);
			}
			return true;
		} finally {
			rendering--;
		}
	}

	private static Parsed parseCached(Font font, Component text) {
		Parsed cached = CACHE.get(text);
		if (cached != null && cached.revision == Lang.revision()) {
			return cached.runs.isEmpty() && cached.zhWhole == null ? null : cached;
		}
		if (CACHE.size() >= MAX_PARSE_CACHE) {
			CACHE.clear();
		}
		Parsed parsed = parse(font, text);
		// 未命中也缓存（带当前代次），否则某个不含 Boss 字体的组件会每帧重新解析一次。
		CACHE.put(text, parsed == null
			? new Parsed(List.of(), 0f, VANILLA_ASCENT, null, Lang.revision())
			: parsed);
		return parsed;
	}

	private static Parsed parse(Font font, Component text) {
		List<Run> runs = new ArrayList<>(4);
		float[] cursor = {0f};
		boolean[] anyTranslated = {false};
		text.visit((style, content) -> {
			if (runs.size() >= MAX_RUNS || content == null || content.isEmpty()) {
				return Optional.empty();
			}
			Style runStyle = style == null ? Style.EMPTY : style;
			// 把一段拆成「图标/控制字符」与「文字」两种子段：Boss 条常在文字前挂一个王冠/徽章字形，
			// 整段翻译会因前缀字形而匹配失败（LF 的 BossBarOverlay 就是按 span 拆开的）。
			int i = 0;
			while (i < content.length() && runs.size() < MAX_RUNS) {
				boolean icon = isIconish(content.charAt(i));
				int j = i + 1;
				while (j < content.length() && isIconish(content.charAt(j)) == icon) {
					j++;
				}
				String piece = content.substring(i, j);
				i = j;
				float width = font.width(Component.literal(piece).setStyle(runStyle));
				Run run = new Run(piece, runStyle, cursor[0], width, ascentOf(runStyle.getFont()));
				cursor[0] += width;
				if (!icon && run.ascent != Integer.MIN_VALUE) {
					String trimmed = piece.trim();
					if (!trimmed.isEmpty() && Lang.isTranslatableUiText(trimmed)) {
						// 领域名是「玩家名 + 所有格 + 地点」的动态文本，词典不可能命中；先按句式翻，再查词典。
						String zh = com.orqol.lang.PlaceNames.possessive(trimmed);
						if (zh == null) {
							zh = Lang.translateDrawnString(trimmed);
						}
						if (zh != null && !zh.equals(trimmed) && Lang.hasCjk(zh)) {
							Component draw = Lang.cjkComponent(zh);
							float zhWidth = font.width(draw);
							if (zhWidth <= width + WIDTH_OVERFLOW_TOL_PX) {
								run.draw = draw;
								run.zhWidth = zhWidth;
								anyTranslated[0] = true;
							}
						}
					}
				}
				runs.add(run);
			}
			return Optional.empty();
		}, Style.EMPTY);
		if (runs.isEmpty()) {
			return null;
		}
		Component zhWhole = null;
		if (!anyTranslated[0]) {
			// 逐段都没命中：交给整串翻译，仍然做基线补偿（比原版整串替换只多一次平移）。
			Component translated = Lang.translate(text);
			if (translated != null && translated != text) {
				String whole = translated.getString();
				if (whole != null && Lang.hasCjk(whole) && !whole.equals(text.getString())) {
					zhWhole = translated;
				}
			}
		}
		if (!anyTranslated[0] && zhWhole == null) {
			return null;
		}
		// 基线取「第一个已知 ascent 的 run」：开头常是图标（未知字体），不能直接拿 runs[0]。
		int firstAscent = VANILLA_ASCENT;
		for (Run run : runs) {
			if (run.ascent != Integer.MIN_VALUE) {
				firstAscent = run.ascent;
				break;
			}
		}
		return new Parsed(runs, cursor[0], firstAscent, zhWhole, Lang.revision());
	}

	/** 图标/控制字符：私用区字形、零宽连接符、以及 0x20 以下控制字符（保留空格与换行）。 */
	private static boolean isIconish(char c) {
		if (c == '\n' || c == '\r' || c == '\t' || c == ' ') {
			return false;
		}
		return c < 0x20 || c == '\u200C'
			|| (c >= '\uE000' && c <= '\uF8FF')
			|| (c >= '\uA000' && c <= '\uAFFF');
	}

	/**
	 * 字体 → ascent。BOSS 条胶囊的三种字体 + {@code generated:raised_fonts/<n>/…} 的抬升量；
	 * 不是这套字体就返回 {@link Integer#MIN_VALUE}。
	 */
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
			case "boss_bar_1" -> 3;
			case "boss_bar_2", "boss_bar_3" -> 5;
			default -> Integer.MIN_VALUE;
		};
		return base == Integer.MIN_VALUE ? Integer.MIN_VALUE : base + raise;
	}

	private static final class Run {
		final String text;
		final Style style;
		final float x;
		final float width;
		final int ascent;
		/** 命中的中文（可绘制组件，已带 cjk 字体）；null 表示这一段保持英文。 */
		Component draw;
		float zhWidth;

		Run(String text, Style style, float x, float width, int ascent) {
			this.text = text;
			this.style = style;
			this.x = x;
			this.width = width;
			this.ascent = ascent;
		}
	}

	private static final class Parsed {
		final List<Run> runs;
		final float totalWidth;
		final int firstAscent;
		final Component zhWhole;
		final int revision;
		/** 掩码后的原文组件：首次绘制时构建，之后每帧复用。 */
		MutableComponent masked;

		Parsed(List<Run> runs, float totalWidth, int firstAscent, Component zhWhole, int revision) {
			this.runs = runs;
			this.totalWidth = totalWidth;
			this.firstAscent = firstAscent;
			this.zhWhole = zhWhole;
			this.revision = revision;
		}
	}
}
