package com.orqol.render.sign;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import com.orqol.lang.LfGlossary;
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
 * 木牌整牌翻译：把四行文字拼成一句（装饰行原位保留），交给本地词典 / LF 词表 / LF 实时翻译。
 *
 * <p>只在 {@link SignText#getRenderMessages} 这一层替换返回值：
 * <ul>
 *   <li>**不写** {@code SignText.messages}，所以编辑、序列化、点击命令全都不受影响；</li>
 *   <li>原版第一次调用后会把结果缓存住，这里在 HEAD 上接管，避开「首帧锁死英文」；</li>
 *   <li>文字行优先拼成整句翻译；译文按宽度折回原来的文字行槽位，边框等装饰行原位保留；
 *       译文放不下才退回逐行翻译；总行数超过 4 行就整块放弃，保持英文（宁可英文也不裁字）。</li>
 * </ul>
 *
 * <p>带私用区字形（服务器图标）的行、纯命令/网址的行不翻；装饰字体行可以翻（译文用默认中文字体重绘）。
 *
 * <p>性能：成功结果按 {@code SignText} 身份 + 消息列表引用 + {@link Lang#revision()} 缓存，
 * 命中路径只有两次引用比较；未命中时 250ms 重算一次、LF/AI 对同一段文本 5 秒最多触发一次。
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
	/** LF/AI 请求节流：同一段文本 5 秒内最多触发一次，避免每帧重复入队。 */
	private static final java.util.concurrent.ConcurrentHashMap<String, Long> LF_ASK =
		new java.util.concurrent.ConcurrentHashMap<>();
	private static volatile long lastMissAt;

	private SignTranslator() {
	}

	public static FormattedCharSequence[] translate(SignText sign,
			java.util.function.Function<Component, FormattedCharSequence> converter, boolean filtered) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.langEnabled || Lang.safeMode()) {
			return null;
		}
		if (sign == null) {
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

	/**
	 * 木牌译文查询：本体词典/学习库 → LF 社区词源 → LF 实时翻译（不在本地词典里的句子由 LF
	 * 查词表/缓存，并交给它入队 AI 补翻，译完写回学习库，下一帧即可命中）。
	 *
	 * <p>LF 分支对同一段文本 5 秒内只触发一次；词典/学习库每次都会重新查，所以 AI 一出结果
	 * 不用开关、不用重启就会显示中文。
	 */
	private static String lookup(String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		String zh = Lang.dictionaryAnywhere(text);
		if (zh != null) {
			return zh;
		}
		String key = text.trim().replaceAll("\\s+", " ");
		try {
			String hit = LfGlossary.exact(key);
			if (hit != null && Lang.hasCjk(hit)) {
				return hit;
			}
		} catch (Throwable ignored) {
		}
		long now = System.currentTimeMillis();
		Long last = LF_ASK.get(key);
		if (last == null || now - last > 5000L) {
			if (LF_ASK.size() > 1024) {
				LF_ASK.clear();
			}
			LF_ASK.put(key, now);
			try {
				String drawn = Lang.translateDrawnString(text);
				if (drawn != null && !drawn.equals(text) && Lang.hasCjk(drawn)) {
					LF_ASK.remove(key);
					return drawn;
				}
			} catch (Throwable ignored) {
			}
		}
		return null;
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
		// 情况一：把文字行拼成一句 → 当成一句话翻译，再按宽度折回原来的文字行槽位。
		// 边框/分隔这类没有字母的装饰行不参与拼接，原位保留。
		String joined = joinLines(messages);
		if (joined != null) {
			String wholeZh = lookup(joined);
			if (wholeZh != null && Lang.hasCjk(wholeZh) && !wholeZh.equals(joined)) {
				List<String> wrapped = wrap(font, wholeZh);
				int slots = 0;
				for (int i = 0; i < Math.min(LINES, messages.size()); i++) {
					String raw = messages.get(i) == null ? "" : messages.get(i).getString();
					if (!raw.isBlank() && translatable(messages.get(i), raw)) {
						slots++;
					}
				}
				if (!wrapped.isEmpty() && wrapped.size() <= slots) {
					FormattedCharSequence[] seq = new FormattedCharSequence[LINES];
					int piece = 0;
					for (int i = 0; i < LINES; i++) {
						if (i >= messages.size()) {
							seq[i] = converter.apply(Component.empty());
							continue;
						}
						Component line = messages.get(i);
						String raw = line == null ? "" : line.getString();
						if (raw.isBlank()) {
							seq[i] = converter.apply(Component.empty());
						} else if (!translatable(line, raw)) {
							seq[i] = converter.apply(line);   // 装饰行原位保留
						} else if (piece < wrapped.size()) {
							seq[i] = converter.apply(styled(line, wrapped.get(piece++)));
						} else {
							seq[i] = converter.apply(Component.empty());
						}
					}
					return seq;
				}
			}
		}
		// 情况二：合起来不成整句（或译文放不下）→ 逐行翻译，每行同样走 LF 实时链路。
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
			String zh = lookup(raw);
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


	/** 把各行按顺序拼成一句（跳过空行与纯装饰行；含图标/命令等真文字行时返回 null）。 */
	private static String joinLines(List<Component> messages) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < Math.min(LINES, messages.size()); i++) {
			Component line = messages.get(i);
			String raw = line == null ? "" : line.getString();
			if (raw == null || raw.isBlank()) {
				continue;
			}
			if (!translatable(line, raw)) {
				if (!hasLetters(raw)) {
					continue;   // 边框/分隔装饰行：不参与拼接，但留在原位不翻译
				}
				return null;
			}
			if (sb.length() > 0) {
				sb.append(' ');
			}
			sb.append(raw.trim());
		}
		return sb.length() == 0 ? null : sb.toString();
	}

	private static boolean hasLetters(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
				return true;
			}
		}
		return false;
	}
	/** 这一行能不能翻：有拉丁字母、不是图标字形、不是纯命令/网址。 */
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
		// 私用区字形（服务器图标）不翻：换字会把图标画成方块。
		// 注意：非默认字体的普通文字（服务器装饰字体木牌）允许翻译——
		// 译文用默认中文字体重绘，原文若只是装饰字体，不改写就会永远保持英文。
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
