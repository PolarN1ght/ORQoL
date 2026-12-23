package com.orqol.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 统一查表器（照 lingua-franca 的 {@code TranslationEngine.lookupOnly} 分层）：
 *
 * <ol>
 *   <li>本体词典精确命中（{@link Lang} 的 zh_overrides）；</li>
 *   <li>本体词典大小写不敏感命中；</li>
 *   <li>lingua-franca 社区词库（低优先级，只补缺不覆盖）；</li>
 *   <li>本地缓存 + {@code #} 数字模板（{@link TranslationStore}）；</li>
 *   <li>按词组合（全部实词命中才成，虚词可省略）；</li>
 *   <li>都没命中 → {@code null}，调用方保持英文并交给后台 AI 补翻。</li>
 * </ol>
 *
 * <p>**不做正则改写**：LF 的模型是查表 + 缓存 + AI，句式替换属于旧实现，已从接缝移除。
 */
public final class Translator {
	/** 组合时可省略的虚词。 */
	private static final Set<String> SKIP = Set.of(
		"to", "a", "an", "the", "of", "for", "on", "in", "with", "your", "and", "or", "by");

	private Translator() {
	}

	/** 返回译文；未命中返回 {@code null}（调用方显示原文）。 */
	public static String lookup(String raw) {
		return lookup(raw, false);
	}

	/**
	 * @param allowFragment 只有按键提示的后续段才允许「以 to/for/and… 开头的半句键」；
	 *                      整行/整句一律不允许——那是当初拆整句留下的碎片，单独命中会输出半句话。
	 */
	public static String lookup(String raw, boolean allowFragment) {
		if (raw == null || raw.length() < 1) {
			return null;
		}
		if (!allowFragment && isFragment(raw.strip())) {
			return null;
		}
		if (Lang.isCommandOrUrlText(raw) || Lang.isNamespaceId(raw)) {
			return null;
		}
		if (Lang.hasOrBitVariant(raw)) {
			return Lang.translateTextPreservingOrBit(raw);
		}
		// 附魔等级（I/II/III/IV/V…）与纯数字不是「词」：LF 词库里存在 `iii → 三`，
		// 一旦让它参与查表，所有 III 级附魔都会变成「三」。
		if (isRomanOrNumber(raw.strip())) {
			return null;
		}
		// 带私有区字形（金币/键位/面板贴图字形）的整串一律不查表：那类行由字体绘制，
		// 改写会丢图标或把图标画成别的字形（langTest 明确要求「带字形码的串不翻译」）。
		if (hasGlyph(raw)) {
			return null;
		}
		for (String candidate : candidates(raw)) {
			String hit = Lang.dictionaryExact(candidate);
			if (hit == null) {
				hit = Lang.dictionaryLoose(candidate);
			}
			if (hit == null) {
				// 无 OR+ 定论时才采纳 LF；LF 条目先过「合法性规则」（不合法直接跳过，不是白名单）。
				String lf = null; // LF 词表只用于聊天（由 LF 引擎自己查），不再参与物品/服务器文本翻译
				if (isValidLfEntry(candidate, lf)) {
					hit = lf;
				}
			}
			if (hit == null) {
				// LF 的 # 数字模板：用本体词典里的模板条目裁决数字行。
				hit = Lang.dictionaryTemplate(candidate);
			}
			if (hit == null) {
				hit = TranslationStore.lookup(candidate);
			}
			if (hit != null && Lang.hasCjk(hit) && !hit.equals(candidate)) {
				return hit;
			}
		}
		for (String candidate : candidates(raw)) {
			String composed = compose(candidate);
			if (composed != null) {
				return composed;
			}
		}
		return null;
	}

	/** 罗马数字（附魔等级）或纯数字/小数/百分比：不参与查表。 */
	static boolean isRomanOrNumber(String text) {
		if (text.isEmpty()) {
			return false;
		}
		if (text.matches("^[0-9][0-9.,%:+\\- ]*$")) {
			return true;
		}
		return text.matches("(?i)^[ivxlcdm]{1,8}$");
	}

	/**
	 * LF 条目合法性规则（规则判定，不是逐个词的白名单）：
	 * 键必须是「像文本的」短语——含字母、长度≥2、不是罗马数字/纯数字，
	 * 不与译文相同，且不含控制字符或私有区字形。
	 */
	public static boolean isValidLfEntry(String key, String value) {
		if (key == null || value == null || key.length() < 2) {
			return false;
		}
		if (!key.matches("(?s).*[A-Za-z].*")) {
			return false;
		}
		if (isRomanOrNumber(key.strip())) {
			return false;
		}
		if (value.equals(key) || !Lang.hasCjk(value)) {
			return false;
		}
		return !hasGlyph(key) && !hasGlyph(value);
	}

	/**
	 * 半句规则：**以连接词开头**（"to target …"）或以连接词结尾（"Enter your personal Realm for"）
	 * 都不是完整句，整行不得命中；只有按键提示的后续段可以。
	 */
	public static boolean isFragment(String text) {
		return text.matches("(?i)^(to|for|and|or|of|with|from|by|in|on|the|a|an)\\b.*")
			|| text.matches("(?i).*\\b(to|for|and|or|of|with|from|by|in|on|the|a|an)$");
	}

	private static boolean hasGlyph(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c < 0x20 || (c >= '\uE000' && c <= '\uF8FF') || (c >= '\uA000' && c <= '\uAFFF')) {
				return true;
			}
		}
		return false;
	}

	/** 原文的几种等价形式：原样 / 去掉「- 」前缀 / 去掉图标与「- 」前缀。 */
	private static List<String> candidates(String raw) {
		List<String> out = new ArrayList<>(4);
		String trimmed = raw.strip();
		if (trimmed.isEmpty()) {
			return out;
		}
		out.add(trimmed);
		String noDash = trimmed.replaceFirst("^(?:-|•)\\s*", "").strip();
		if (!noDash.isEmpty() && !noDash.equals(trimmed)) {
			out.add(noDash);
		}
		String noIcon = noDash.replaceAll("^[\\uE000-\\uF8FF\\uA000-\\uAFFF\\s]+", "").strip();
		if (!noIcon.isEmpty() && !noIcon.equals(noDash)) {
			out.add(noIcon);
		}
		// 空白归一：同一句服务端可能用双空格，词典键未必一致。
		for (int i = out.size() - 1; i >= 0; i--) {
			String collapsed = out.get(i).replaceAll("\\s+", " ").strip();
			if (!collapsed.isEmpty() && !out.contains(collapsed)) {
				out.add(collapsed);
			}
		}
		return out;
	}

	/** 逐词组合；有任何实词查不到就放弃（不硬拼）。 */
	private static String compose(String text) {
		String[] words = text.split("\\s+");
		if (words.length == 0 || words.length > 8) {
			return null;
		}
		StringBuilder out = new StringBuilder();
		boolean any = false;
		for (String word : words) {
			String token = word.replaceAll("^[^A-Za-z0-9]+|[^A-Za-z0-9]+$", "");
			if (token.isEmpty()) {
				continue;
			}
			if (isRomanOrNumber(token)) {
				// 等级/数字不能被当成词拼进译文（"Sharpness III" 不能变成「锋利三」）。
				return null;
			}
			// 逐词组合只用本体词典：LF 词库是整串/整段的参考译文（含 `a→一` 这类碎片词），
			// 让它参与拼词会把助词硬塞进句子里。LF 词库仍用于整串精确命中。
			String zh = Lang.dictionaryExact(token);
			if (zh == null) {
				zh = Lang.dictionaryLoose(token);
			}
			if (zh == null || !Lang.hasCjk(zh)) {
				if (SKIP.contains(token.toLowerCase(Locale.ROOT))) {
					continue;
				}
				return null;
			}
			out.append(zh);
			any = true;
		}
		return any ? out.toString() : null;
	}
}
