package com.orqol.client;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import net.minecraft.network.chat.Component;

/**
 * 判断一条入站聊天是不是**玩家说的话/私聊**。
 *
 * <p>需求：聊天 AI 翻译只翻玩家发言与私聊，其它一律不翻（服务器公告、系统提示、任务文本、
 * 拍卖成交、加入/离开、命令反馈等）。原版 26.3 里这些消息大多数都从
 * {@code addServerSystemMessage} / {@code addClientSystemMessage} / {@code addMessage} 进来，
 * 所以只能在“文本形态”上做判别，规则如下：
 *
 * <ol>
 *   <li>先剥掉行首的方括号标签（{@code [MVP]}、{@code [PLAYER]}、{@code [Lv.12]} 等，最多 4 段）；</li>
 *   <li>剩下一段如果形如 {@code Name → 正文} / {@code Name » 正文} / {@code Name -> 正文}，视为私聊；</li>
 *   <li>如果形如 {@code Name: 正文}（冒号前可能还有一段修饰语，取最后一个词作名字），视为玩家发言；</li>
 *   <li>名字必须是 2–16 位字母/数字/下划线（允许 {@code ~} 前缀），且不在系统发言者黑名单里。</li>
 * </ol>
 *
 * <p>不满足以上任何一条 → 不是玩家话语，不翻译。
 */
public final class ChatOrigin {
	/** 这些“名字”其实是系统/插件，冒号后面不是玩家说的话。 */
	private static final Set<String> NOT_PLAYERS = Set.of(
		"server", "system", "console", "orqol", "auction", "quest", "quests", "notice", "notices",
		"tip", "tips", "event", "events", "trade", "market", "shop", "crate", "crates", "vote",
		"staff", "mod", "mods", "admin", "admins", "helper", "owner", "broadcast", "warning", "info");

	private static final String[] ARROWS = {"→", "»", "->", "=>"};
	// OR 的段位图标夹在两枚间距字形之间，图标本身并不总是私用区字符。
	private static final Pattern CHAT_PREFIX = Pattern.compile("^(?:\\s|\\[[^\\]]{1,32}\\]|§.|\\uf821.\\uf801|[\\ue000-\\uf8ff\\ua000-\\uafff])++");
	private static final Pattern DIRECT = Pattern.compile("(?i)^[~.]?([a-z0-9_]{1,16})\\s*(?:->|→|=>|»)\\s*([a-z0-9_]{1,16}|你)\\s*[:：]");
	private static final Pattern WHISPER = Pattern.compile("(?i)^(?:[~.]?([a-z0-9_]{1,16})\\s*(?:whisper(?:s|ed) to you\\b|whispers:|悄悄对你说|私聊你)|(?:msg|private message) from\\s+[~.]?([a-z0-9_]{1,16})\\b)");
	private static final Pattern SPEECH = Pattern.compile("^(?:<([A-Za-z0-9_]{2,16})>|[~.]?([A-Za-z0-9_]{2,16})\\s*(?:[:：](?!//)|->|→|=>|»))\\s*\\S");

	private ChatOrigin() {
	}

	static String stripChatPrefix(String raw) {
		return CHAT_PREFIX.matcher(raw).replaceFirst("");
	}

	record DirectMessage(String from, boolean incoming) {}

	/** 名单和提醒共用方向判定。识别到其他方向的私聊时也要阻止回退到公聊。 */
	static DirectMessage directMessage(String line, String self) {
		var direct = DIRECT.matcher(line);
		if (direct.find()) {
			String from = direct.group(1);
			String to = direct.group(2);
			boolean incoming = !from.equalsIgnoreCase("You") && !from.equalsIgnoreCase(self)
				&& (to.equalsIgnoreCase("You") || to.equalsIgnoreCase(self) || to.equals("你"));
			return new DirectMessage(from, incoming);
		}
		var whisper = WHISPER.matcher(line);
		if (!whisper.find()) return null;
		String from = whisper.group(1) != null ? whisper.group(1) : whisper.group(2);
		return new DirectMessage(from, !from.equalsIgnoreCase(self) && !from.equalsIgnoreCase("You"));
	}

	public record Speaker(String name, boolean incomingDm) {}

	public record NameSpan(String name, int start) {}
	private static final Pattern SENT_WHISPER = Pattern.compile("(?i)^You whisper to [~.]?([a-z0-9_]{2,16})\\s*[:：]");

	/** 接收和公聊只认发言者。自己发出的私聊只允许点对方名字，不写入来信名单。 */
	public static NameSpan clickName(String raw, String self) {
		String line = stripChatPrefix(raw);
		int base = raw.length() - line.length();
		var direct = DIRECT.matcher(line);
		if (direct.find() && (direct.group(1).equalsIgnoreCase("You") || direct.group(1).equalsIgnoreCase(self))) {
			return recipient(direct.group(2), base + direct.start(2), self);
		}
		var sent = SENT_WHISPER.matcher(line);
		if (sent.find()) return recipient(sent.group(1), base + sent.start(1), self);
		Speaker speaker = speaker(raw, self);
		if (speaker == null) return null;
		var whisper = WHISPER.matcher(line);
		int start = whisper.find() && whisper.group(2) != null ? whisper.start(2) : line.indexOf(speaker.name());
		return new NameSpan(speaker.name(), base + start);
	}

	private static NameSpan recipient(String name, int start, String self) {
		if (!isPlayerName(name) || name.equalsIgnoreCase("You") || name.equalsIgnoreCase(self)) return null;
		return new NameSpan(name, start);
	}

	/** 只解析行首，避免把聊天正文中的名字、箭头或网址当作发言人。 */
	public static Speaker speaker(String raw, String self) {
		String line = stripChatPrefix(raw);
		DirectMessage dm = directMessage(line, self);
		if (dm != null) {
			return dm.incoming() && isPlayerName(dm.from()) ? new Speaker(dm.from(), true) : null;
		}
		var speech = SPEECH.matcher(line);
		if (!speech.find()) return null;
		String name = speech.group(1) != null ? speech.group(1) : speech.group(2);
		if (name.equalsIgnoreCase(self) || name.equalsIgnoreCase("You") || !isPlayerName(name)) return null;
		return new Speaker(name, false);
	}

	public static boolean isPlayerSpeech(Component message) {
		if (message == null) {
			return false;
		}
		String raw = message.getString();
		// A card's trailing “Next →” is navigation. A final page can have no control at all.
		if (com.orqol.lang.Lang.isExhibitLayout(raw)) return false;
		String flat = raw.replace('\n', ' ').trim();
		if (flat.isEmpty() || flat.length() > 400) {
			return false;
		}
		String rest = stripTags(flat);
		if (rest.isEmpty()) {
			return false;
		}
		for (String arrow : ARROWS) {
			int at = rest.indexOf(arrow);
			if (at > 0 && !rest.substring(at + arrow.length()).isBlank()) {
				String name = lastWord(rest.substring(0, at));
				if (isPlayerName(name)) {
					return true;
				}
			}
		}
		int colon = rest.indexOf(':');
		if (colon > 0) {
			String name = lastWord(rest.substring(0, colon));
			return isPlayerName(name) && !rest.substring(colon + 1).isBlank();
		}
		return false;
	}

	/** 剥掉行首连续出现的 {@code [..]} 标签（图标字形会先被去掉）。 */
	private static String stripTags(String text) {
		String rest = text;
		for (int i = 0; i < 4 && rest.startsWith("["); i++) {
			int close = rest.indexOf(']');
			if (close < 0 || close > 32) {
				break;
			}
			rest = rest.substring(close + 1).stripLeading();
		}
		return rest;
	}

	/** 冒号前可能带着修饰语（如 "From Alex"），取最后一个词当名字。 */
	private static String lastWord(String prefix) {
		String cleaned = prefix.replaceAll("[\\p{C}\\p{So}\\p{Sk}]", " ").trim();
		if (cleaned.isEmpty()) {
			return "";
		}
		int space = cleaned.lastIndexOf(' ');
		return space >= 0 ? cleaned.substring(space + 1) : cleaned;
	}

	private static boolean isPlayerName(String name) {
		if (name == null) {
			return false;
		}
		String value = name.startsWith("~") ? name.substring(1) : name;
		if (value.length() < 2 || value.length() > 16) {
			return false;
		}
		if (NOT_PLAYERS.contains(value.toLowerCase(Locale.ROOT))) {
			return false;
		}
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
			if (!ok) {
				return false;
			}
		}
		return true;
	}
}
