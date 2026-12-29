package com.orqol.chat;

import com.orqol.client.ChatOrigin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * FF14 式固定聊天频道：频道由 {@code /chat global|local|party} 切换，
 * 状态存在本地配置里（服务器不回报当前频道，只能由客户端自己记住）。
 * 另外支持“私聊固定”：右键聊天栏人名或 {@code /msg 名字} 后，后续普通发言
 * 自动补 {@code /msg 名字 } 前缀，直到切回公共频道。
 */
public final class ChatChannels {
	public static final String GLOBAL = "global";
	public static final String LOCAL = "local";
	public static final String PARTY = "party";

	private ChatChannels() {
	}

	public static String current() {
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		String c = cfg == null ? null : cfg.chatChannel;
		return (LOCAL.equals(c) || PARTY.equals(c)) ? c : GLOBAL;
	}

	public static String dmTarget() {
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		return cfg == null || cfg.chatDmTarget == null ? "" : cfg.chatDmTarget.trim();
	}

	/** 输入行左侧频道牌文字：全 / 区 / 队 / 私。 */
	public static boolean enabled() {
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		return cfg == null || cfg.chatChannelsEnabled;
	}

	public static String badge() {
		if (!enabled()) {
			return "全";
		}
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		String dm = cfg == null ? null : cfg.chatDmTarget;
		if (dm != null && !dm.isBlank()) {   // 不 trim、不分配，直接判定
			return "私";
		}
		return switch (current()) {
			case LOCAL -> "区";
			case PARTY -> "队";
			default -> "全";
		};
	}

	/** 当前状态的可读描述，用于提示与调试。 */
	public static String describe() {
		String dm = dmTarget();
		return dm.isEmpty() ? current() : "msg " + dm;
	}

	public static void switchTo(String channel) {
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		if (cfg == null) {
			return;
		}
		if (PARTY.equals(channel)) {
			revertChannel = cfg.chatChannel == null || cfg.chatChannel.isBlank() ? GLOBAL : cfg.chatChannel;
			revertUntil = System.currentTimeMillis() + 6000L;
		} else {
			revertChannel = "";
		}
		cfg.chatChannel = channel;
		cfg.chatDmTarget = "";
		cfg.save();
	}

	// —— 队伍切换失败回滚：服务器拒绝时回到切换前的频道 ——
	private static String revertChannel = "";
	private static long revertUntil;

	public static void inspectFeedback(String text) {
		if (text == null || revertChannel.isEmpty() || System.currentTimeMillis() > revertUntil) {
			return;
		}
		String lower = text.toLowerCase(java.util.Locale.ROOT);
		boolean failed = lower.contains("in a party") && (lower.contains("aren\u0027t") || lower.contains("arent")
				|| lower.contains("not in a party") || lower.contains("inviting someone"))
			|| lower.contains("must be in a party")
			|| lower.contains("you are not in a party") || lower.contains("no party")
			|| text.contains("不在队伍") || text.contains("没有队伍") || text.contains("未加入队伍")
			|| text.contains("需要先加入队伍") || text.contains("队伍不存在");
		if (!failed) {
			return;
		}
		String back = revertChannel;
		revertChannel = "";
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		if (cfg != null) {
			cfg.chatChannel = back;
			cfg.chatDmTarget = "";
			cfg.save();
		}
	}
	public static void setDmTarget(String name) {
		com.orqol.config.OrqolConfig cfg = com.orqol.config.OrqolConfig.get();
		if (cfg == null) {
			return;
		}
		cfg.chatChannel = GLOBAL;
		cfg.chatDmTarget = name == null ? "" : name.trim();
		cfg.save();
	}

	// —— 图形化频道菜单（点击输入框左侧频道牌弹出）——
	public static final int MENU_ROW_H = 14;
	private static boolean menuOpen;
	private static int menuX = -1;
	private static int menuY = -1;
	private static int menuW;
	private static int menuH;

	public static boolean isMenuOpen() {
		return menuOpen;
	}

	/** 出站译文预览避开两级菜单。 */
	public static int menuTop() {
		return dmMenuOpen && dmMenuH > 0 ? Math.min(menuY, dmMenuY) : menuY;
	}

	private static int badgeX = -1;
	private static int badgeY = -1;
	private static int badgeW;
	private static int badgeH;

	public static void setBadgeBounds(int x, int y, int w, int h) {
		badgeX = x;
		badgeY = y;
		badgeW = w;
		badgeH = h;
	}

	public static boolean handleClick(double mx, double my) {
		if (!enabled()) {
			return false;
		}
		if (isDmMenuOpen()) {
			clickDmMenu(mx, my);
			closeMenu();
			return true;
		}
		if (isMenuOpen()) {
			clickMenu(mx, my);
			return true;
		}
		if (badgeX >= 0 && mx >= badgeX && mx < badgeX + badgeW
				&& my >= badgeY && my < badgeY + badgeH) {
			openMenu();
			return true;
		}
		return false;
	}


	public record DmCandidate(String name, boolean gold) {}
	private static final int PUBLIC_MAX = 20;
	private static final int INCOMING_MAX = 20;
	private static final LinkedHashMap<String, String> recentPublic = new LinkedHashMap<>();
	private static final LinkedHashMap<String, String> recentIncoming = new LinkedHashMap<>();
	private static List<DmCandidate> dmMenu = List.of();
	private static boolean dmMenuOpen;
	private static int dmScroll;
	public static final int DM_VISIBLE_ROWS = 5;
	private static int dmMenuX = -1;
	private static int dmMenuY = -1;
	private static int dmMenuW;
	private static int dmMenuH;

	public static void observeMessage(String raw, GuiMessageSource source) {
		if (source == GuiMessageSource.SYSTEM_CLIENT || !enabled()) return;
		Minecraft client = Minecraft.getInstance();
		if (client == null || client.player == null) return;
		rememberSpeaker(raw, client.player.getGameProfile().name());
	}

	static void rememberSpeaker(String raw, String self) {
		ChatOrigin.Speaker speaker = ChatOrigin.speaker(raw, self);
		if (speaker == null) return;
		String key = speaker.name().toLowerCase(Locale.ROOT);
		if (speaker.incomingDm()) {
			recentIncoming.putFirst(key, speaker.name());
			if (recentIncoming.size() > INCOMING_MAX) recentIncoming.pollLastEntry();
		} else {
			recentPublic.putFirst(key, speaker.name());
			// 最多有 INCOMING_MAX 人同时出现在两份记录里，留够去重后的公屏补位。
			if (recentPublic.size() > PUBLIC_MAX + INCOMING_MAX) recentPublic.pollLastEntry();
		}
	}

	public static void disconnect() {
		closeMenu();
		recentPublic.clear();
		recentIncoming.clear();
	}

	public static int dmScroll() {
		return dmScroll;
	}

	public static boolean isDmMenuOpen() {
		return dmMenuOpen;
	}

	private static void openDmMenu() {
		// 打开时固定顺序。新消息不挪动鼠标下的名字，下次打开时更新。
		int limit = recentIncoming.size() + PUBLIC_MAX;
		var rows = new ArrayList<DmCandidate>(limit);
		for (String name : recentIncoming.values()) rows.add(new DmCandidate(name, true));
		for (var entry : recentPublic.entrySet()) {
			if (recentIncoming.containsKey(entry.getKey())) continue;
			rows.add(new DmCandidate(entry.getValue(), false));
			if (rows.size() == limit) break;
		}
		dmMenu = List.copyOf(rows);
		dmMenuOpen = true;
		dmScroll = 0;
		dmMenuH = 0;
	}

	public static List<DmCandidate> dmMenu() {
		return dmMenu;
	}

	public static void setDmMenuBounds(int x, int y, int w, int h) {
		dmMenuX = x;
		dmMenuY = y;
		dmMenuW = w;
		dmMenuH = h;
	}

	/** Minecraft 的向下滚轮量为负，只在名单内接管。 */
	public static boolean scrollDmMenu(double mx, double my, double delta) {
		if (delta == 0 || !isDmMenuOpen() || !insideDmMenu(mx, my) || !enabled()) return false;
		int max = Math.max(0, dmMenu.size() - DM_VISIBLE_ROWS);
		dmScroll = Math.clamp(dmScroll + (delta < 0 ? 1 : -1), 0, max);
		return true;
	}

	private static boolean insideDmMenu(double mx, double my) {
		return mx >= dmMenuX && mx < dmMenuX + dmMenuW && my >= dmMenuY && my < dmMenuY + dmMenuH;
	}

	private static void clickDmMenu(double mx, double my) {
		if (!insideDmMenu(mx, my)) return;
		int idx = dmScroll + (int) ((my - dmMenuY) / MENU_ROW_H);
		if (idx < dmMenu.size()) openDm(dmMenu.get(idx).name());
	}

	public static void openMenu() {
		menuOpen = true;
	}

	public static void closeMenu() {
		menuOpen = false;
		dmMenuOpen = false;
		dmMenu = List.of();
		dmScroll = 0;
		dmMenuH = 0;
		menuH = 0;
	}

	public static void setMenuBounds(int x, int y, int w, int h) {
		menuX = x;
		menuY = y;
		menuW = w;
		menuH = h;
	}

	/** 菜单四行的文字：全局 / 区域 / 队伍 / 私聊对象。 */
	public static String[] menuRows() {
		String dm = dmTarget();
		return new String[] { "全局", "区域", "队伍", dm.isEmpty() ? "私聊（右键人名）" : "私聊 " + dm };
	}

	/** 菜单选中第 index 行。 */
	public static void choose(int index) {
		switch (index) {
			case 0 -> {
				closeMenu();
				switchTo(GLOBAL);
				applyServerChannel("/chat global");

			}
			case 1 -> {
				closeMenu();
				switchTo(LOCAL);
				applyServerChannel("/chat local");

			}
			case 2 -> {
				closeMenu();
				switchTo(PARTY);
				applyServerChannel("/chat party");

			}
			default -> openDmMenu();
		}
	}

	/** 点击菜单区域：返回 true 表示已处理（点在菜单内）。 */
	public static boolean clickMenu(double mx, double my) {
		if (!menuOpen) {
			return false;
		}
		if (mx < menuX || mx >= menuX + menuW || my < menuY || my >= menuY + menuH) {
			closeMenu();
			return false;
		}
		int idx = (int) ((my - menuY) / MENU_ROW_H);
		choose(Math.max(0, Math.min(3, idx)));
		return true;
	}

	private static void applyServerChannel(String command) {
		sendCommand(command.startsWith("/") ? command.substring(1) : command);
	}	/** 点击频道牌：全 → 区 → 队 → 全，并把 /chat 指令发给服务器。 */
	public static void cycle() {
		String next = switch (current()) {
			case GLOBAL -> LOCAL;
			case LOCAL -> PARTY;
			default -> GLOBAL;
		};
		switchTo(next);
		sendCommand("chat " + next);
	}

	public static String label(String channel) {
		return switch (channel) {
			case LOCAL -> "区域";
			case PARTY -> "队伍";
			default -> "全局";
		};
	}

	/**
	 * 发包前处理聊天内容。
	 *
	 * @return null 表示已拦截（不要发送）；非 null 表示真正要发送的内容（可能被改写）
	 */
	public static String intercept(String message) {
		if (!enabled()) {
			return message;
		}
		if (message == null) {
			return null;
		}
		String msg = message;
		// 1) /chat global|local|party —— 只允许单独发送，带后缀一律拦下
		if (msg.startsWith("/chat ") || msg.equals("/chat")) {
			String rest = msg.length() > 6 ? msg.substring(6).trim() : "";
			String lower = rest.toLowerCase(java.util.Locale.ROOT);
			if (lower.equals(GLOBAL) || lower.equals(LOCAL) || lower.equals(PARTY)) {
				switchTo(lower);
				sendLocalNotice("频道：" + label(lower));
				return "chat " + lower; // 交给服务器执行真正的切换
			}
			sendLocalNotice("用法：/chat global|local|party（不能带后缀）");
			return null;
		}
		// 2) /msg 名字 [文本] —— 只要出现就记住私聊对象；只写名字时不发服务器
		//    （服务器要求指令后必须跟文本，否则报错且不会切频道）
		if (msg.startsWith("/msg ") || msg.startsWith("/w ")) {
			String body = (msg.startsWith("/msg ") ? msg.substring(5) : msg.substring(3)).trim();
			if (body.isEmpty()) {
				return msg;
			}
			int sp = body.indexOf(' ');
			String name = (sp > 0 ? body.substring(0, sp) : body).trim();
			if (name.isEmpty()) {
				return msg;
			}
			setDmTarget(name);
			if (sp <= 0) {
				// 只输入了对象名：本地进入私聊固定，指令本身不发出（避免服务器报错）
				return null;
			}
			return msg;
		}
		return msg;
	}

	public static boolean hasDmTarget() {
		return !dmTarget().isEmpty();
	}

	public static String dmPrefix() {
		return "/msg " + dmTarget() + " ";
	}
	/** 右键人名和菜单选名共用，只在本地固定，聊天框留空。 */
	public static void openDm(String name) {
		if (name == null || name.isBlank()) {
			return;
		}
		setDmTarget(name.trim());
		Minecraft client = Minecraft.getInstance();
		if (client == null || client.gui == null) {
			return;
		}
		// 直接进入私聊：不把 “/msg 名字” 写进聊天栏，只让后续发言自动发给该玩家。
		if (client.gui.screen() instanceof net.minecraft.client.gui.screens.ChatScreen chat) {
			((com.orqol.mixin.ChatScreenAccessor) chat).orqol$input().setValue("");
		} else {
			client.gui.setScreen(new net.minecraft.client.gui.screens.ChatScreen("", false));
		}
	}

	private static void sendCommand(String command) {
		Minecraft client = Minecraft.getInstance();
		if (client == null || client.player == null) {
			return;
		}
		client.player.connection.sendCommand(command);
	}

	private static void sendLocalNotice(String text) {
		Minecraft client = Minecraft.getInstance();
		if (client != null && client.player != null) {
			client.player.sendSystemMessage(net.minecraft.network.chat.Component.literal("[OR+] " + text)
					.withStyle(net.minecraft.ChatFormatting.GRAY));
		}
	}
}
