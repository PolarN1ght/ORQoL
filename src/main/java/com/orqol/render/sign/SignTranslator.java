package com.orqol.render.sign;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.SignText;

/**
 * 木牌整牌翻译（移植 lingua-franca 的 {@code SignTranslator} 里的排版思路，翻译源换成 OR+ 词典）。
 *
 * <p>只在 {@link SignText#getRenderMessages} 这一层替换返回值：
 * <ul>
 *   <li>**不写** {@code SignText.messages}，所以编辑、序列化、点击命令全都不受影响；</li>
 *   <li>原版第一次调用后会把结果缓存住，这里在 HEAD 上接管，避开「首帧锁死英文」；</li>
 *   <li>逐行翻 → 按 90px（普通牌）折行 → 总行数超过 4 行就整块放弃，保持英文（宁可英文也不裁字）。</li>
 * </ul>
 *
 * <p>带点击命令、带私用区/非默认字体（图标行）、纯命令/网址/玩家名的行一律不翻。
 *
 * <p>性能：结果按 {@code SignText} 身份 + 消息列表引用缓存，命中路径只有两次引用比较；
 * 词典 reload 时 {@link Lang#revision()} 变化会让缓存失效。
 */
public final class SignTranslator {
	/** 普通木牌一行可用的最大像素宽（悬挂牌是 60，这里保守取 90 只影响折行多少）。 */
	private static final int MAX_LINE_WIDTH = 90;
	private static final int LINES = 4;
	private static final int MAX_CACHE = 256;

	/** 纯命令/网址不翻（与 TextTranslator 的同名判断等价，简化为整串匹配）。 */
	private static final java.util.regex.Pattern COMMAND_OR_URL = java.util.regex.Pattern.compile(
		"(?i)^/\\S+(?:\\s+\\S+){0,3}$|^(?:https?://|www\\.)\\S+$|^[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+\\.(?:com|net|org|cn|io|gg|tv|me|dev|xyz)(?:/\\S*)?$");

	private static final Map<SignText, Entry> CACHE = new IdentityHashMap<>();
	private static volatile long lastMissAt;

	private SignTranslator() {
	}

	public static FormattedCharSequence[] translate(SignText sign,
			java.util.function.Function<Component, FormattedCharSequence> converter, boolean filtered) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.signTranslate || !config.langEnabled || Lang.safeMode()) {
			return null;
		}
		if (sign == null || sign.hasAnyClickCommands(filtered)) {
			return null;
		}
		List<Component> messages = sign.getMessages(filtered);
		if (messages == null || messages.isEmpty()) {
			return null;
		}
		Entry cached = CACHE.get(sign);
		if (cached != null && cached.messages == messages && cached.revision == Lang.revision()) {
			return cached.result;
		}
		// 未命中时限流：250ms 内不重复做整牌计算（词典更新后最迟 250ms 生效）。
		long nowMs = System.currentTimeMillis();
		if (cached == null && nowMs - lastMissAt < 250L) {
			return null;
		}
		FormattedCharSequence[] result = build(messages, converter);
		if (result == null) {
			lastMissAt = nowMs;
		}
		// 只缓存“翻译成功”的结果：未命中时若把 null 也缓存住，
		// 后来 AI/词典补到该词也不会重算，表现就是“必须开关一次选项才翻译”。
		if (result != null) {
			if (CACHE.size() >= MAX_CACHE) {
				CACHE.clear();
			}
			CACHE.put(sign, new Entry(messages, Lang.revision(), result));
		}
		return result;
	}

	private static FormattedCharSequence[] build(List<Component> messages,
			java.util.function.Function<Component, FormattedCharSequence> converter) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return null;
		}
		Font font = minecraft.font;
		if (font == null) {
			return null;
		}
		// 情况一：整块拼接后命中词典整句 → 当成一句话翻译，再按宽度折回 4 行。
		String joined = joinLines(messages);
		if (joined != null) {
			String wholeZh = Lang.dictionaryAnywhere(joined);
			// 只查词典（本体+学习库）：translateDrawnString 会走 LF/AI 链路，不能每帧调。
			if (wholeZh != null && Lang.hasCjk(wholeZh) && !wholeZh.equals(joined)) {
				List<String> wrapped = wrap(font, wholeZh);
				if (!wrapped.isEmpty() && wrapped.size() <= LINES) {
					Component styleSource = messages.get(0);
					List<Component> wholeOut = new ArrayList<>(LINES);
					for (String piece : wrapped) {
						wholeOut.add(styled(styleSource, piece));
					}
					while (wholeOut.size() < LINES) {
						wholeOut.add(Component.empty());
					}
					FormattedCharSequence[] seq = new FormattedCharSequence[LINES];
					for (int i = 0; i < LINES; i++) {
						seq[i] = converter.apply(wholeOut.get(i));
					}
					return seq;
				}
			}
		}
		// 情况二：合起来不成整句 → 逐行翻译（下方原逻辑）。		List<Component> out = new ArrayList<>(LINES);
		List<Component> out = new ArrayList<>(LINES);
		boolean any = false;
		for (int i = 0; i < Math.min(LINES, messages.size()); i++) {
			Component line = messages.get(i);
			String raw = line == null ? "" : line.getString();
			if (raw == null || raw.isBlank()) {
				out.add(Component.empty());
				continue;
			}
			if (!translatable(line, raw)) {
				out.add(line);
				continue;
			}
			String zh = Lang.dictionaryAnywhere(raw);
			if (zh == null || zh.equals(raw) || !Lang.hasCjk(zh)) {
				out.add(line);
				continue;
			}
			any = true;
			List<String> wrapped = wrap(font, zh);
			if (wrapped.isEmpty()) {
				out.add(line);
				continue;
			}
			for (String piece : wrapped) {
				if (out.size() >= LINES) {
					// 中文比原牌行数多，塞不下：整块放弃，保持英文原样。
					return null;
				}
				out.add(styled(line, piece));
			}
		}
		while (out.size() < LINES) {
			out.add(Component.empty());
		}
		if (!any) {
			return null;
		}
		FormattedCharSequence[] sequences = new FormattedCharSequence[LINES];
		for (int i = 0; i < LINES; i++) {
			sequences[i] = converter.apply(out.get(i));
		}
		return sequences;
	}


	/** 把各行按顺序拼成一句（跳过空行；含不可翻行时返回 null，避免把图标/命令拼进去）。 */
	private static String joinLines(List<Component> messages) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < Math.min(LINES, messages.size()); i++) {
			Component line = messages.get(i);
			String raw = line == null ? "" : line.getString();
			if (raw == null || raw.isBlank()) {
				continue;
			}
			if (!translatable(line, raw)) {
				return null;
			}
			if (sb.length() > 0) {
				sb.append(' ');
			}
			sb.append(raw.trim());
		}
		return sb.length() == 0 ? null : sb.toString();
	}
	/** 这一行能不能翻：默认字体、无图标字形、不是纯命令/网址/玩家名、有拉丁字母。 */
	private static boolean translatable(Component line, String raw) {
		String trimmed = raw.trim();
		if (trimmed.length() < 2) {
			return false;
		}
		if (!Lang.isTranslatableUiText(trimmed)) {
			return false;
		}
		if (COMMAND_OR_URL.matcher(trimmed).matches()) {
			return false;
		}
		// 私用区字形（服务器图标）或非默认字体行：换字会把图标画成方块。
		boolean[] custom = {false};
		line.visit((style, content) -> {
			if (style != null && style.getFont() instanceof net.minecraft.network.chat.FontDescription.Resource res
					&& !"minecraft".equals(res.id().getNamespace())) {
				custom[0] = true;
				return java.util.Optional.of(Boolean.TRUE);
			}
			return java.util.Optional.empty();
		}, net.minecraft.network.chat.Style.EMPTY);
		if (custom[0]) {
			return false;
		}
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			if (c >= '\uE000' && c <= '\uF8FF') {
				return false;
			}
		}
		return true;
	}

	/** 按像素宽折行：逐字累加，超宽就断（中文没有词边界，按字断即可）。 */
	private static List<String> wrap(Font font, String text) {
		List<String> lines = new ArrayList<>(2);
		StringBuilder current = new StringBuilder();
		int width = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			String candidate = current.toString() + c;
			int candidateWidth = font.width(Lang.cjkComponent(candidate));
			if (width > 0 && candidateWidth > MAX_LINE_WIDTH) {
				lines.add(current.toString());
				current.setLength(0);
				current.append(c);
				width = font.width(Lang.cjkComponent(current.toString()));
			} else {
				current.append(c);
				width = candidateWidth;
			}
			if (lines.size() >= LINES) {
				return List.of();
			}
		}
		if (current.length() > 0) {
			lines.add(current.toString());
		}
		return lines;
	}

	/** 保留原行的颜色/发光等样式，只换文字（字体交给 cjk 段自己决定）。 */
	private static Component styled(Component source, String zh) {
		MutableComponent out = Component.empty().withStyle(source.getStyle());
		out.append(Lang.cjkComponent(zh));
		return out;
	}

	private record Entry(List<Component> messages, int revision, FormattedCharSequence[] result) {
	}
}
