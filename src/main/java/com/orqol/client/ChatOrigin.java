package com.orqol.client;

import java.util.Locale;
import java.util.Set;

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

	private ChatOrigin() {
	}

	public static boolean isPlayerSpeech(Component message) {
		if (message == null) {
			return false;
		}
		String flat = message.getString().replace('\n', ' ').trim();
		if (flat.isEmpty() || flat.length() > 400) {
			return false;
		}
		String rest = stripTags(flat);
		if (rest.isEmpty()) {
			return false;
		}
		for (String arrow : ARROWS) {
			int at = rest.indexOf(arrow);
			if (at > 0) {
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
