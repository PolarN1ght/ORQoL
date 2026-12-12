package com.orqol.render.overlay;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.orqol.lang.PlayerNames;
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
import net.minecraft.util.FormattedCharSequence;

/**
 * 容器界面标题与 {@code journal_r*} 正文的重绘（P2 的第一步，保守版）。
 *
 * <p>只做「就地替换」：按字形 run 记住 x 偏移与基線，原文用 {@link TextMask} 隐藏（保留字宽），
 * 中文用默认字体画回同一个 run 的位置。**不重画边框瓦片**（{@code menus/note} 等），
 * 因为框体几何依赖服务器贴图，没有实测数据前不猜：
 * <ul>
 *   <li>中文比原 run 宽太多（>8px）就不替换，保持英文，避免压到相邻元素/跑出框；</li>
 *   <li>命令/网址/玩家名不翻；</li>
 *   <li>默认 **关闭**（{@code containerTitleOverlay = false}），打开后先看效果再决定是否默认开。</li>
 * </ul>
 *
 * <p>基线：每种字体探一次 'A' 的 {@code top}，按 {@code 7 - top} 换算（同 P1 图标）。
 */
public final class ContainerTitleOverlay {
	/** 调试：标题文字段翻译结果（每次会话最多 40 行）。 */
	private static final java.util.concurrent.atomic.AtomicInteger DEBUG_SEGS =
		new java.util.concurrent.atomic.AtomicInteger();
	private static final java.util.Set<String> DEBUG_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static final int VANILLA_ASCENT = 7;
	private static final float WIDTH_OVERFLOW_TOL_PX = 8.0f;
	private static final int MAX_PARSE_CACHE = 8;
	/**
	 * 单个组件允许的片段数。服务端把整屏界面（标题、格子里每个物品名、说明框、页码…）
	 * 画成**一个** Component，分段后动辄两三百段；64 会在中途截断，排在后面的
	 * Music Crate / Finish Chance 根本轮不到翻译（这就是 draws 一直是 0 的原因）。
	 */
	private static final int MAX_RUNS = 1024;
	private static final int LINE_STEP_Y = 10;

	private static final Map<Component, Parsed> CACHE = new IdentityHashMap<>();
	/** 每个字体探针量到的字形框 {top, bottom}（'A'）。 */
	private static final Map<FontDescription, float[]> BOX = new IdentityHashMap<>();
	/** 中文字体（{@code orqol:cjk}）量 '中' 得到的字形框，作为对齐基准。 */
	private static final Map<Font, float[]> CJK_BOX = new IdentityHashMap<>();
	private static final java.util.Set<String> DEBUG_FONTS = java.util.concurrent.ConcurrentHashMap.newKeySet();
	/** 整段合并成功的诊断（每会话最多 8 行）。 */
	private static final java.util.Set<String> DEBUG_MERGE = java.util.concurrent.ConcurrentHashMap.newKeySet();
	/** 整段没命中时的候选串诊断（每会话最多 6 行）。 */
	private static final java.util.Set<String> DEBUG_MISS = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static int rendering;
	private static int depth;

	private ContainerTitleOverlay() {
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
			int x, int y, int color, boolean shadow) {
		if (rendering > 0 || depth <= 0 || !Lang.translationOn() || graphics == null || font == null || text == null) {
			return false;
		}
		OrqolConfig config = OrqolConfig.get();
		if (config == null) {
			return false;
		}
		Parsed parsed = parseCached(font, text);
		if (parsed == null || parsed.runs.isEmpty()) {
			return false;
		}
		if (DEBUG_LOGGED.size() < 40 && DEBUG_LOGGED.add(text.getString())) {
			int draws = 0;
			for (Run run : parsed.runs) {
				if (run.draw != null) {
					draws++;
				}
			}
			org.slf4j.LoggerFactory.getLogger("ORQoL/Title").info(
				"[容器标题] text=\"{}\" runs={} draws={} complete={} noteTiles={} cfgTitle={} cfgNote={}",
				text.getString().replace("\n", "\\n"), parsed.runs.size(), draws, parsed.complete,
				parsed.hasNoteTiles, config.containerTitleOverlay, config.menuNoteOverlay);
		}
		// 两条独立通道：带框体瓦片的侧边说明框（menuNoteOverlay）与容器标题（containerTitleOverlay，默认关）。
		if (!(config.menuNoteOverlay && parsed.hasNoteTiles) && !config.containerTitleOverlay) {
			return false;
		}
		// 掩码组件由 parse 构建并缓存（保留 \n，多行说明框按行重画）。
		MutableComponent masked = parsed.masked;
		if (masked == null) {
			return false;
		}
		// 一段译文都没有时不要接管：否则原英文被掩码藏掉，只剩一个空紫框。
		boolean anyTranslated = false;
		for (Run run : parsed.runs) {
			if (run.draw != null) {
				anyTranslated = true;
				break;
			}
		}
		if (!anyTranslated) {
			return false;
		}
		// 片段被截断时不要接管：掩码组件比原组件短，接管会吞掉后面的整屏文字。
		if (!parsed.complete) {
			return false;
		}
		rendering++;
		try {
			graphics.text(font, masked, x, y, color, shadow);
			for (Run run : parsed.runs) {
				if (run.draw == null) {
					continue;
				}
				graphics.text(font, run.draw, Math.round(x + run.x + run.dx), y + run.dy + run.line * LINE_STEP_Y, color, shadow);
			}
			return true;
		} finally {
			rendering--;
		}
	}

	private static Parsed parseCached(Font font, Component text) {
		Parsed cached = CACHE.get(text);
		if (cached != null && cached.revision == Lang.revision()) {
			return cached;
		}
		if (CACHE.size() >= MAX_PARSE_CACHE) {
			CACHE.clear();
		}
		Parsed parsed = parse(font, text);
		CACHE.put(text, parsed == null ? new Parsed(List.of(), Component.empty(), false, false, Lang.revision()) : parsed);
		return parsed;
	}

	private static Parsed parse(Font font, Component text) {
		List<Run> runs = new ArrayList<>(4);
		MutableComponent masked = Component.empty();
		float[] cursor = {0f};
		int[] line = {0};
		boolean[] noteTiles = {false};
		text.visit((style, content) -> {
			if (runs.size() >= MAX_RUNS || content == null || content.isEmpty()) {
				return Optional.empty();
			}
			Style runStyle = style == null ? Style.EMPTY : style;
			String[] parts = content.split("\n", -1);
			for (int i = 0; i < parts.length; i++) {
				if (i > 0) {
					line[0]++;
					cursor[0] = 0f;
					masked.append(Component.literal("\n").withStyle(runStyle));
				}
				String part = parts[i];
				for (int k = 0; k < part.length(); k++) {
					char pc = part.charAt(k);
					if (pc >= '\uA210' && pc <= '\uA227') {
						noteTiles[0] = true;
						break;
					}
				}
				// 按「图标字形段 / 文字段」切分：文字段单独翻译并用掩码换成中文，
				// 图标段原样保留，这样标题里的图标不会丢，也不会整段跳过。
				int cursorInPart = 0;
				while (cursorInPart < part.length()) {
					char first = part.charAt(cursorInPart);
					boolean glyphSeg = isGlyph(first);
					int segEnd = cursorInPart + 1;
					while (segEnd < part.length() && isGlyph(part.charAt(segEnd)) == glyphSeg) {
						segEnd++;
					}
					String seg = part.substring(cursorInPart, segEnd);
					float segWidth = font.width(Component.literal(seg).setStyle(runStyle));
					Run run = new Run(seg, runStyle, cursor[0], segWidth, line[0]);
					cursor[0] += segWidth;
					if (!glyphSeg && !hasPrivateUse(seg)) {
						// 先量好纵向偏移：合并整段时要用它把段归到同一「视觉行」
						// （服务端每行换一个字体，行位置就编码在字体里）。
						run.dy = baselineOffset(font, runStyle);
					}
					runs.add(run);
					cursorInPart = segEnd;
				}
			}
			return Optional.empty();
		}, Style.EMPTY);
		// 先整段拼句翻译，再退回逐段：反过来的话，缓存里的「半句」译文会先把段落拆碎，
		// 于是出现「宝箱有 / 0.55% / 几率」这种断行，孤立的 a/of 还会留在英文。
		mergeParagraphs(font, runs);
		for (Run run : runs) {
			translateRun(font, run);
		}
		for (Run run : runs) {
			masked.append(Component.literal(run.text)
				.withStyle(run.draw != null ? TextMask.mask(run.style) : run.style));
		}
		// 掩码组件必须与原组件逐字符一致：一旦片段被截断，接管绘制会吞掉后面的整屏文字，
		// 这种情况宁可放弃接管（保持英文），也不能画残。
		boolean complete = masked.getString().equals(text.getString());
		return runs.isEmpty() ? null : new Parsed(runs, masked, noteTiles[0], complete, Lang.revision());
	}

	private static boolean hasPrivateUse(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if ((c >= '\uE000' && c <= '\uF8FF') || (c >= '\uA000' && c <= '\uAFFF')) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 图标字形判定：服务端 UI 用各种非 ASCII 码位当图标（私用区、韩文音节、制表符等）。
	 * 这里反过来定义：只有可打印 ASCII 才算「文字段」，其余一律当图标段原样保留。
	 */
	private static boolean isGlyph(char c) {
		return c < 0x20 || c > 0x7E;
	}
	private static boolean translatable(String text) {
		if (text.length() < 3 || PlayerNames.isKnown(text) || PlayerNames.isCommandOrUrl(text)) {
			return false;
		}
		return Lang.isTranslatableUiText(text) && !Lang.hasCjk(text);
	}

	/**
	 * 掩码重绘专用的取词顺序：OR+ 定稿词库优先，未命中再交给 LF/句式兜底。
	 *
	 * <p>不能直接依赖 {@link Lang#translateDrawnString}：它的 LF 分支在未命中时返回的
	 * 就是原文（非 null），会把整条链路短路成英文；而服务端界面标题多是「两个首字母
	 * 大写的词」，正好被 LF 的玩家名启发式挡掉（Music Crate / Finish Chance 都是这样），
	 * 于是宝箱界面永远只有英文、重绘数一直是 0。
	 */
	private static String translateSegment(String text) {
		String hit = dictHit(text);
		if (hit != null) {
			return hit;
		}
		return Lang.translateDrawnString(text);
	}

	private static boolean hasAsciiLetter(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 中文要落在原 run 的同一高度上。
	 *
	 * <p>服务端把整屏界面的每一行都压进同一条组件，靠**每行不同的字体 ascent** 把字往下顶
	 * （字形 top 偏移可以几十像素大）。所以补偿量必须是「该行字体的字形位置 − 中文字体的
	 * 字形位置」这个**相对量**：两个值都用同一个探针量出来，不依赖 ascent 的绝对符号约定。
	 * <p>取两框**中心对齐**而不是顶部对齐：中文字形比英文字母高，顶对齐会让整行看起来偏低。
	 */
	private static int baselineOffset(Font font, Style style) {
		FontDescription descriptor = style.getFont();
		float[] box = BOX.computeIfAbsent(descriptor, d -> probeBox(font, d, "A"));
		float[] cjk = CJK_BOX.computeIfAbsent(font, f -> probeBox(f, Lang.cjkStyle().getFont(), "中"));
		if (box == null || cjk == null) {
			return 0;
		}
		int dy = Math.round((box[0] + box[1]) / 2f - (cjk[0] + cjk[1]) / 2f);
		if (DEBUG_FONTS.size() < 12 && DEBUG_FONTS.add(String.valueOf(descriptor))) {
			org.slf4j.LoggerFactory.getLogger("ORQoL/Title").info(
				"[ORQoL][font-offset] font={} box={}..{} cjk={}..{} dy={}",
				descriptor, box[0], box[1], cjk[0], cjk[1], dy);
		}
		return dy;
	}

	/** 量一个字体里某个样本字符的字形框：{top, bottom}（相对绘制基准 y）。 */
	private static float[] probeBox(Font font, FontDescription descriptor, String sample) {
		try {
			FormattedCharSequence probe = Component.literal(sample)
				.withStyle(Style.EMPTY.withFont(descriptor))
				.getVisualOrderText();
			Font.PreparedText prepared = font.prepareText(probe, 0f, 0f, -1, false, false, 0);
			float[] box = {Float.NaN, Float.NaN};
			prepared.visit(new Font.GlyphVisitor() {
				@Override
				public void acceptGlyph(net.minecraft.client.gui.font.TextRenderable.Styled glyph) {
					if (Float.isNaN(box[0])) {
						box[0] = glyph.top();
						box[1] = glyph.bottom();
					}
				}
			});
			return Float.isNaN(box[0]) || Float.isNaN(box[1]) ? null : box;
		} catch (Throwable ignored) {
			return null;
		}
	}

	/**
	 * 词库命中：精确 → 规范化整句 → {@code #} 数字模板。
	 *
	 * <p>模板这一层是必需的：同一个界面在不同宝箱/家具上会显示不同概率
	 * （{@code 0.55%} / {@code 1.25%}…），词库里存的是 {@code #.#%} 模板，
	 * 只查精确永远漏。三个入口都是纯词库查询，无副作用、不会塞 AI 队列。
	 */
	private static String dictHit(String text) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		String exact = Lang.dictionaryExact(text);
		if (exact != null && !exact.equals(text) && Lang.hasCjk(exact)) {
			return exact;
		}
		String whole = Lang.translateExactWhole(text);
		if (whole != null && !whole.equals(text) && Lang.hasCjk(whole)) {
			return whole;
		}
		String templated = Lang.dictionaryTemplate(text);
		if (templated != null && !templated.equals(text) && Lang.hasCjk(templated)) {
			return templated;
		}
		return null;
	}

	/**
	 * 单段兜底翻译：整段没命中词条时，按段（一个文字 run）单独查。
	 * 与 {@link #mergeParagraphs} 的顺序很重要——必须后跑，否则缓存里的「半句」译文
	 * 会先把整句拆碎（会出现「宝箱有 / 0.55% / 几率」这种断行，孤立的 a、of 留在英文）。
	 */
	private static void translateRun(Font font, Run run) {
		String trimmed = clean(run.text);
		if (run.draw != null || hasPrivateUse(run.text) || !translatable(trimmed)) {
			return;
		}
		if (DEBUG_SEGS.get() < 40 && hasAsciiLetter(trimmed)) {
			DEBUG_SEGS.incrementAndGet();
			org.slf4j.LoggerFactory.getLogger("ORQoL/Title").info(
				"[ORQoL][title-seg] seg=\"{}\" translatable=true result=\"{}\"",
				trimmed, String.valueOf(translateSegment(trimmed)));
		}
		String zh = translateSegment(trimmed);
		if (zh == null || zh.equals(trimmed) || !Lang.hasCjk(zh) || zh.indexOf('\n') >= 0) {
			return;
		}
		Component draw = Lang.cjkComponent(zh, run.style);
		float zhWidth = font.width(draw);
		run.draw = draw;
		run.dy = baselineOffset(font, run.style);
		if (zhWidth < run.width) {
			run.dx = Math.round((run.width - zhWidth) / 2f);
		}
	}

	/**
	 * 整段拼句翻译。
	 *
	 * <p>服务端把整屏每一行都压进同一条组件：行与行之间靠**不同字体的 ascent** 分行，
	 * 一行里又夹着数字段（价格、百分比）和右对齐填充字形。所以这里：
	 * <ul>
	 *   <li>用实测的 {@code dy} 把段归到同一「视觉行」，而不是按段数折行；</li>
	 *   <li>把连续几行的文字拼回整句再翻（词典里只有整句，半句翻出来是断行的）；</li>
	 *   <li>译文按原行数折行，每行画在该行**最左那段**的位置上，其余段掩码留空。</li>
	 * </ul>
	 * 拼接结果只有真命中词条才生效，避免把互不相干的行合并。
	 */
	private static void mergeParagraphs(Font font, List<Run> runs) {
		for (int i = 0; i < runs.size(); i++) {
			Run first = runs.get(i);
			// 段落只能从含字母的段起头：从「49,600」这种数字段起头只会拼出一串垃圾。
			if (first.draw != null || hasPrivateUse(first.text) || !hasAsciiLetter(first.text)) {
				continue;
			}
			// 不能依赖「行」：这些面板的行只靠字体 ascent 区分，段与段之间没有任何回退标记
			// （`Each cosmetic from this` 后面只跟两个填充字形，光标不会回到左边），
			// 所以按「段」递增拼串，命中哪条词条就用哪条。同时记下这一段前面是否跨过
			// 图标/填充段——那就是服务端的换行处，拼句时要在那里补一个空格。
			java.util.List<Run> block = new ArrayList<>();
			java.util.List<Boolean> gaps = new ArrayList<>();
			boolean gap = false;
			for (int j = i; j < runs.size() && block.size() < 24; j++) {
				Run run = runs.get(j);
				if (run.draw != null) {
					break;
				}
				if (hasPrivateUse(run.text)) {
					gap = true;
					continue;
				}
				block.add(run);
				gaps.add(gap);
				gap = false;
			}
			if (block.size() < 2) {
				continue;
			}
			// 主拼法：行内直拼（`0.55` + `%` → `0.55%`），跨行补空格（`chance` + `to`）。
			// 段数上限放宽到 24：`Buy 3x or more of this bundle…` 里数字都是独立样式段，
			// 整句有十来段，卡在 6 段永远拼不全（这一版之前的失败原因）。
			int hitLen = 0;
			String hitCand = null;
			String zh = null;
			for (int len = 2; len <= block.size() && zh == null; len++) {
				String cand = joinGap(block, gaps, len);
				if (cand.isEmpty() || cand.length() > 400) {
					continue;
				}
				String hit = dictHit(cand);
				if (hit != null && !hit.equals(cand) && Lang.hasCjk(hit) && hit.indexOf('\n') < 0) {
					hitLen = len;
					hitCand = cand;
					zh = hit;
				}
			}
			// 兜底：短块再穷举「补/不补空格」的组合（应对行内被拆段且没有间隙标记的写法）。
			if (zh == null && block.size() <= 6) {
				int maxLen = block.size();
				for (int len = 2; len <= maxLen && zh == null; len++) {
					int combos = 1 << (len - 1);
					for (int mask = 0; mask < combos && zh == null; mask++) {
						String cand = joinRuns(block, len, mask);
						if (cand.isEmpty() || cand.length() > 400) {
							continue;
						}
						String hit = dictHit(cand);
						if (hit != null && !hit.equals(cand) && Lang.hasCjk(hit) && hit.indexOf('\n') < 0) {
							hitLen = len;
							hitCand = cand;
							zh = hit;
						}
					}
				}
			}
			if (zh == null) {
				// 没命中时留一条线索：把最可能的拼法打出来，方便核对差在哪个空格。
				if (block.size() >= 3) {
					String gapJoin = joinGap(block, gaps, Math.min(block.size(), 24));
					if (DEBUG_MISS.size() < 6 && DEBUG_MISS.add(gapJoin)) {
						org.slf4j.LoggerFactory.getLogger("ORQoL/Title").info(
							"[ORQoL][merge-miss] 段数={} 间隙拼=\"{}\" 直拼=\"{}\"",
							Math.min(block.size(), 24), gapJoin, joinRuns(block, Math.min(block.size(), 24), 0));
					}
				}
				continue;
			}
			if (DEBUG_MERGE.size() < 8 && DEBUG_MERGE.add(zh)) {
				org.slf4j.LoggerFactory.getLogger("ORQoL/Title").info(
					"[ORQoL][merge] 段数={} 原文=\"{}\" 译文=\"{}\"", hitLen, hitCand, zh);
			}
			applyParagraph(font, block.subList(0, hitLen), zh);
		}
	}

	/**
	 * 把命中词条的这几段整块换成中文：按段的 {@code dy} 归行，逐行画在该行最左段上。
	 * 整块原文先全部掩掉（含夹在行内的灰色数字），行数少于行位时垂直居中。
	 */
	private static void applyParagraph(Font font, java.util.List<Run> block, String zh) {
		java.util.TreeMap<Integer, java.util.List<Run>> byRow = new java.util.TreeMap<>();
		for (Run run : block) {
			byRow.computeIfAbsent(run.dy, k -> new ArrayList<>()).add(run);
		}
		java.util.List<java.util.List<Run>> rows = new ArrayList<>(byRow.values());
		java.util.List<Run> heads = new ArrayList<>();
		float width = 0f;
		for (java.util.List<Run> row : rows) {
			Run head = row.get(0);
			for (Run run : row) {
				if (run.x < head.x) {
					head = run;
				}
			}
			heads.add(head);
			float rowWidth = 0f;
			for (Run run : row) {
				rowWidth += run.width;
			}
			width = Math.max(width, rowWidth);
		}
		float wrapWidth = Math.max(width, 1f);
		// 按原行可用宽度自然折行：中文比英文紧凑，硬凑行数会把每行压窄、右侧留大片空白。
		java.util.List<String> out = wrapChinese(font, zh, wrapWidth);
		if (out.size() > rows.size()) {
			out = wrapToLines(font, zh, wrapWidth, rows.size());
		}
		for (Run run : block) {
			run.draw = Component.empty();
			run.dx = 0;
		}
		int drawn = Math.min(out.size(), rows.size());
		int start = (rows.size() - drawn + 1) / 2;
		for (int k = 0; k < drawn; k++) {
			Run head = heads.get(start + k);
			Component zhText = Lang.cjkComponent(out.get(k), head.style);
			// 每一行都在「原行最宽那一行」的宽度内水平居中：中文比英文紧凑，
			// 左对齐会在紫框右侧留一大片空白，居中之后左右留白才是对称的。
			float zhWidth = font.width(zhText);
			int dx = 0;
			if (zhWidth < wrapWidth) {
				dx = Math.round((wrapWidth - zhWidth) / 2f);
			}
			head.draw = zhText;
			head.dx = dx;
		}
	}

	/** 间隙拼法：跨过图标/填充段的地方（服务端换行处）补一个空格，其余直接拼接。 */
	private static String joinGap(java.util.List<Run> block, java.util.List<Boolean> gaps, int len) {
		StringBuilder out = new StringBuilder();
		for (int k = 0; k < len; k++) {
			String text = block.get(k).text;
			if (k > 0 && Boolean.TRUE.equals(gaps.get(k)) && out.length() > 0
					&& out.charAt(out.length() - 1) != ' ' && !text.isEmpty() && text.charAt(0) != ' ') {
				out.append(' ');
			}
			out.append(text);
		}
		return clean(out.toString());
	}

	/** 把 block 的前 {@code len} 段拼成一个候选串；{@code mask} 的第 k-1 位决定第 k 段前是否补空格。 */
	private static String joinRuns(java.util.List<Run> block, int len, int mask) {
		StringBuilder out = new StringBuilder();
		for (int k = 0; k < len; k++) {
			String text = block.get(k).text;
			if (k > 0 && ((mask >> (k - 1)) & 1) != 0 && out.length() > 0
					&& out.charAt(out.length() - 1) != ' ' && !text.isEmpty() && text.charAt(0) != ' ') {
				out.append(' ');
			}
			out.append(text);
		}
		return clean(out.toString());
	}

	/** 能参与拼句的段：还没翻、不是图标、且含字母或数字。 */
	private static boolean mergeable(Run run) {
		if (run.draw != null || hasPrivateUse(run.text)) {
			return false;
		}
		for (int i = 0; i < run.text.length(); i++) {
			char c = run.text.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
				return true;
			}
		}
		return false;
	}

	private static String lineText(java.util.List<Run> line) {
		// 行内各段必须**直接拼接**：它们只是样式（字体/颜色）被切开，
		// 服务端原文里的空格已经留在段内。用空格拼会把 "0.55" + "%" 拼成 "0.55 %"，
		// 于是整句永远匹配不上词库键。
		StringBuilder out = new StringBuilder();
		for (Run run : line) {
			out.append(run.text);
		}
		return clean(out.toString());
	}

	/**
	 * 服务端界面里混着各种「特殊空格」（NBSP、窄空格、figure space），肉眼看不出来，
	 * 但会让拼出来的整句和词库键差一个码位，于是整段怎么都对不上、只能退回半句。
	 * 这里统一成普通空格并压掉重复空格。
	 */
	private static String clean(String text) {
		if (text == null) {
			return "";
		}
		String s = text.replace('\u00A0', ' ').replace('\u2007', ' ').replace('\u202F', ' ')
			.replace('\u2009', ' ').replace('\u200A', ' ').replace('\u3000', ' ')
			.replace('\u200B', ' ');
		s = s.replaceAll(" {2,}", " ");
		return s.strip();
	}

	/** 从第 {@code from} 行起拼成整句（用于「丢掉首行再试」）。 */
	private static String joinLines(java.util.List<java.util.List<Run>> lines, int from) {
		StringBuilder out = new StringBuilder();
		for (int i = from; i < lines.size(); i++) {
			String text = lineText(lines.get(i));
			if (text.isEmpty()) {
				continue;
			}
			if (out.length() > 0) {
				out.append(' ');
			}
			out.append(text);
		}
		return out.toString();
	}

	/** 视觉行判定用的纵向基准（同行的段字体相同 → dy 相同）。 */
	private static int coreHeight(Run run) {
		return run.dy;
	}

	/**
	 * 把整句译文折成指定行数：原文占几行，译文就占几行，这样每个 run 的坐标都能一一对应。
	 * 以最长原行宽度为中心，按比例试几档宽度，取行数最接近的一档。
	 */
	private static java.util.List<String> wrapToLines(Font font, String text, float maxWidth, int count) {
		float base = Math.max(maxWidth, 1f);
		java.util.List<String> best = wrapChinese(font, text, base);
		if (count <= 1 || best.size() == count) {
			return best;
		}
		int bestDiff = Math.abs(best.size() - count);
		for (int step = 1; step <= 20 && bestDiff > 0; step++) {
			float scale = step * 0.1f;
			for (float candidate : new float[] {1f - scale, 1f + scale}) {
				if (candidate <= 0.05f) {
					continue;
				}
				java.util.List<String> lines = wrapChinese(font, text, base * candidate);
				int diff = Math.abs(lines.size() - count);
				if (diff < bestDiff) {
					bestDiff = diff;
					best = lines;
					if (diff == 0) {
						return best;
					}
				}
			}
		}
		return best;
	}

	private static java.util.List<String> wrapChinese(Font font, String text, float maxWidth) {
		java.util.List<String> lines = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '\n') {
				lines.add(current.toString());
				current.setLength(0);
				continue;
			}
			current.append(c);
			// 用与真正绘制一致的分段（ASCII 走原版字体）量宽度，否则折行位置会和实际不符。
			if (font.width(Lang.cjkComponent(current.toString(), Style.EMPTY)) > maxWidth && current.length() > 1) {
				current.setLength(current.length() - 1);
				lines.add(current.toString());
				current.setLength(0);
				current.append(c);
			}
		}
		if (current.length() > 0) {
			lines.add(current.toString());
		}
		return lines;
	}
	private static final class Run {
		final String text;
		final Style style;
		final float x;
		final float width;
		final int line;
		Component draw;
		int dy;
		int dx;

		Run(String text, Style style, float x, float width, int line) {
			this.text = text;
			this.style = style;
			this.x = x;
			this.width = width;
			this.line = line;
		}
	}

	private static final class Parsed {
		final List<Run> runs;
		final boolean hasNoteTiles;
		final boolean complete;
		final int revision;
		/** 掩码后的原文组件：解析时构建并缓存，之后每帧复用（保留 \n）。 */
		final MutableComponent masked;

		Parsed(List<Run> runs, MutableComponent masked, boolean hasNoteTiles, boolean complete, int revision) {
			this.runs = runs;
			this.masked = masked;
			this.hasNoteTiles = hasNoteTiles;
			this.complete = complete;
			this.revision = revision;
		}
	}
}
