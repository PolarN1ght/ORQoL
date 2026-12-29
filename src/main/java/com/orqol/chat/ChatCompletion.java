package com.orqol.chat;

import java.util.Collection;
import java.util.SortedSet;
import java.util.TreeSet;

/** 26.3 先读取在线名字，再合并服务器额外下发的聊天候选。 */
public enum ChatCompletion {
	PLAIN, MENTION, EMOJI;

	private static final SortedSet<String> TOKENS = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

	static {
		for (var tab : OrbEmojiCatalog.Tab.values()) {
			for (var entry : OrbEmojiCatalog.entries(tab)) {
				TOKENS.add(entry.token());
			}
		}
	}

	/** 与原版补全的替换范围一致，只看光标前的当前单词。 */
	public static ChatCompletion at(String text, int cursor) {
		int start = cursor;
		while (start > 0 && !Character.isWhitespace(text.charAt(start - 1))) {
			start--;
		}
		if (start == cursor) {
			return PLAIN;
		}
		return switch (text.charAt(start)) {
			case '@' -> MENTION;
			case ':' -> EMOJI;
			default -> PLAIN;
		};
	}

	/** 命令也会查询在线玩家，因此这里不添加本地表情。 */
	public Collection<String> onlineNames(Collection<String> names) {
		return names.stream()
			.filter(name -> name.startsWith(":") == (this == EMOJI))
			.map(name -> this == MENTION ? "@" + name : name)
			.toList();
	}

	/** 保留服务器别名和新增表情，用面板补齐缺项，前缀匹配和替换仍由原版处理。 */
	public Collection<String> chatSuggestions(Collection<String> merged) {
		return switch (this) {
			case PLAIN -> merged.stream().filter(s -> !s.startsWith(":")).toList();
			case MENTION -> merged.stream().filter(s -> s.startsWith("@")).toList();
			case EMOJI -> {
				// 原版合并结果无序。先放面板短码，确保大小写重复时点选与 Tab 写入一致。
				var tokens = new TreeSet<>(TOKENS);
				for (String suggestion : merged) {
					if (suggestion.startsWith(":")) {
						tokens.add(suggestion);
					}
				}
				yield tokens;
			}
		};
	}
}
