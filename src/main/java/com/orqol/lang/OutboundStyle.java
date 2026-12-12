package com.orqol.lang;

import java.util.Locale;

/**
 * 出站（中文 → 英文）译文的**确定性口语化收尾**。
 *
 * <p>为什么要在代码里做，而不是只靠提示词：模型仍会时不时给出
 * {@code "Sure, I will go mining with you."} 这种书面句。这里做最后一次无条件整理，
 * 保证真正发出去的每一条都像玩家随手打字：
 *
 * <ul>
 *   <li>去掉句末句号与感叹号（**问号保留**），句中多余的感叹号也去掉；</li>
 *   <li>首字母小写——除非首个词是全大写缩写（{@code MVP}/{@code ID}/{@code GG}），
 *       或以 {@code /} 命令开头；</li>
 *   <li>去掉首尾多余空白。</li>
 * </ul>
 *
 * <p>调用点必须覆盖**所有**出站出口：{@code ChatAi.outbound}（TAB 预览与发包共用）、
 * {@code OutboundSendMixin}（发包前最后一道）。
 */
public final class OutboundStyle {
	private OutboundStyle() {
	}

	public static String casualize(String text) {
		if (text == null) {
			return null;
		}
		String value = text.trim();
		if (value.isEmpty() || value.startsWith("/")) {
			return value;
		}
		// 句末句号/感叹号（含全角）去掉；问号保留。
		value = value.replaceAll("[.。!！]+$", "").replace("!", "").trim();
		if (value.isEmpty()) {
			return value;
		}
		char first = value.charAt(0);
		if (Character.isUpperCase(first)) {
			int end = 0;
			while (end < value.length()
					&& (Character.isLetterOrDigit(value.charAt(end)) || value.charAt(end) == '\'')) {
				end++;
			}
			String head = value.substring(0, end);
			boolean acronym = head.length() > 1 && head.equals(head.toUpperCase(Locale.ROOT));
			if (!acronym) {
				value = Character.toLowerCase(first) + value.substring(1);
			}
		}
		return value.trim();
	}
}
