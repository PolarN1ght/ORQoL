package com.orqol.client;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;

/**
 * 交互请求提醒：有人 TP 我 / 申请 TPA / TPAHERE / @我 / 发起交易 / 私聊我时，
 * 右上角弹一个和原版成就一样的提示框，并播两声明显的提示音。
 *
 * <p>为什么挂在聊天上：这些请求在 Origin Realms 都是**聊天里的系统消息**（没有独立数据包），
 * 所以只能在入站消息上做匹配。匹配用「英文 + 中文」两套关键词，并且要求消息**指向自己**
 * （TP/交易/私聊天然指向我，@提及要核对玩家名）。
 *
 * <p>节流：同一条消息 2 秒内只提醒一次，两次提醒之间至少间隔 800 ms，避免刷屏。
 */
public final class InteractionAlerts {
	private static final AtomicLong LAST_AT = new AtomicLong(0L);
	private static volatile String lastText = "";
	private static volatile long lastTextAt;

	private static final long MIN_GAP_MS = 800L;
	private static final long DEDUPE_MS = 2000L;

	/** 提醒类别（决定标题与音高）。 */
	private enum Kind {
		TELEPORT("传送请求", 1.0F),
		TELEPORT_HERE("传送到对方", 1.1F),
		MENTION("有人 @ 你", 1.25F),
		TRADE("交易请求", 1.15F),
		MESSAGE("私聊消息", 1.05F),
		FRIEND("好友请求", 1.2F),
		REALM("领域邀请", 1.3F),
		PARTY_INVITE("组队邀请", 1.35F);

		private final String title;
		private final float pitch;

		Kind(String title, float pitch) {
			this.title = title;
			this.pitch = pitch;
		}
	}

	private InteractionAlerts() {
	}

	/** 入站聊天入口调用；不是交互请求就什么都不做（只做几次字符串包含判断）。 */
	public static void inspect(Component message) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.interactionAlerts || message == null) {
			return;
		}
		String raw = message.getString();
		if (raw.isEmpty() || raw.length() > 400) {
			return;
		}
		// 零分配预筛：绝大多数聊天行跟交互无关，先做几次大小写不敏感的包含判断就返回，
		// 连 toLowerCase 的分配都省掉（主城聊天量下这是唯一有点成本的一步）。
		// 自己发出的聊天会被本地回显，也会走这个入口：以「自己的名字 + 冒号/箭头」开头的一律不提醒。
		if (isOwnMessage(raw)) {
			return;
		}
		// 真正的申请行末尾都带 [ACCEPT]（拒绝入口在界面上）；只认这个标记，
		// 避免把聊天里提到 tpahere / trade 之类的普通发言当成请求。
		// 私聊（XXX -> You / whispers）没有 [ACCEPT]，单独放行。
		boolean whisperLine = containsIgnoreCase(raw, "-> you") || containsIgnoreCase(raw, "→ you")
			|| containsIgnoreCase(raw, "whispers to you") || containsIgnoreCase(raw, "whispered to you");
		boolean realmInvite = containsIgnoreCase(raw, "join their realm")
			|| containsIgnoreCase(raw, "join the realm")
			|| (raw.contains("邀请你加入") && raw.contains("领域"));
		if (!whisperLine && !realmInvite && !containsIgnoreCase(raw, "[accept]")) {
			return;
		}
		String text = raw.toLowerCase(Locale.ROOT);
		long now = System.currentTimeMillis();
		if (text.equals(lastText) && now - lastTextAt < DEDUPE_MS) {
			return;
		}
		Kind kind = classify(text, raw);
		if (kind == null) {
			return;
		}
		long last = LAST_AT.get();
		if (now - last < MIN_GAP_MS) {
			return;
		}
		LAST_AT.set(now);
		lastText = text;
		lastTextAt = now;
		show(kind);
		offerConfirm(kind, raw, serverAcceptCommand(message));
	}

	private static Kind classify(String lower, String raw) {
		// TP 我 / TPA 申请 / TPAHERE
		if (containsAny(lower, "wants to teleport to you", "requested to teleport to you",
				"has requested to teleport to you", "requests to teleport to you",
				"teleport request", "tpahere", "tphere")) {
			return Kind.TELEPORT;
		}
		// 实测原文（截图）："PhilotesANNA is requesting you teleport to them! [ACCEPT]"
		if (containsAny(lower, "wants you to teleport", "requests you to teleport",
				"requesting you teleport", "requesting you to teleport",
				"asking you to teleport", "asked you to teleport", "requesting you go to")) {
			return Kind.TELEPORT_HERE;
		}
		// 反向：对方要传送过来（TPA）。
		if (containsAny(lower, "is requesting to teleport to you", "requesting to teleport to you",
				"wants to teleport to you")) {
			return Kind.TELEPORT;
		}
		if (raw.contains("请求传送到你") || raw.contains("申请传送到你")
				|| raw.contains("请求你传送到") || raw.contains("传送请求")) {
			return Kind.TELEPORT;
		}
		// 交易
		// 组队邀请（截图原文：PolarHLight invited you to a Party, you have 60 seconds to accept! [ACCEPT]）
		if (containsAny(lower, "invited you to a party", "invite you to a party",
				"party invite", "to join a party", "you have 60 seconds to accept")) {
			return Kind.PARTY_INVITE;
		}
		if (raw.contains("邀请你加入队伍") || raw.contains("组队邀请") || raw.contains("加入你的队伍")) {
			return Kind.PARTY_INVITE;
		}
		// 领域邀请（截图原文：PolarHLight invited you to join their Realm! [ACCEPT]）
		if (containsAny(lower, "join their realm", "join the realm", "realm invite",
				"invited you to join", "invited you to their realm")) {
			return Kind.REALM;
		}
		if (raw.contains("邀请你加入") && raw.contains("领域")) {
			return Kind.REALM;
		}
		if (containsAny(lower, "wants to trade with you", "trade request", "sent you a trade",
				"requested to trade", "trade with you?")) {
			return Kind.TRADE;
		}
		if (raw.contains("交易请求") || raw.contains("想与你交易") || raw.contains("向你发起交易")) {
			return Kind.TRADE;
		}
		// 加好友
		if (containsAny(lower, "friend request", "sent you a friend", "wants to be your friend",
				"has requested to be your friend", "requested to be your friend",
				"added you as a friend", "friend invite")) {
			return Kind.FRIEND;
		}
		if (raw.contains("好友请求") || raw.contains("加你为好友") || raw.contains("加你好友")
				|| raw.contains("想加你") || raw.contains("请求加你") || raw.contains("添加你为好友")) {
			return Kind.FRIEND;
		}
		// 私聊
		if (containsAny(lower, " whispers to you", "whispered to you", "whispers:",
				"-> you", "→ you", "msg from", "private message from")) {
			return Kind.MESSAGE;
		}
		if (raw.contains("悄悄对你说") || raw.contains("私聊你")) {
			return Kind.MESSAGE;
		}
		// @我
		String name = selfName();
		if (name != null && !name.isEmpty()) {
			String at = "@" + name.toLowerCase(Locale.ROOT);
			if (lower.contains(at)) {
				return Kind.MENTION;
			}
			if (raw.contains("@" + name)) {
				return Kind.MENTION;
			}
		}
		return null;
	}

	/** 测试用：清掉节流状态，让连续的 /orqol alert test 都能立刻触发。 */
	public static void resetThrottle() {
		LAST_AT.set(0L);
		lastText = "";
		lastTextAt = 0L;
	}

	/** 这条消息是不是自己发出去的（本地回显）：以自己名字开头并紧跟分隔符。 */
	private static boolean isOwnMessage(String raw) {
		String name = selfName();
		if (name == null || name.isEmpty()) {
			return false;
		}
		String trimmed = raw.strip();
		if (trimmed.length() <= name.length()) {
			return false;
		}
		if (!trimmed.regionMatches(true, 0, name, 0, name.length())) {
			return false;
		}
		char sep = trimmed.charAt(name.length());
		return !Character.isLetterOrDigit(sep);   // "Name: ..." / "Name » ..." / "<Name> ..."
	}

	/** 便宜的预筛：只看几条“可能相关”的片段，避免每条聊天都做小写转换。 */
	private static boolean couldBeInteraction(String raw) {
		return raw.indexOf('@') >= 0 || containsIgnoreCase(raw, "@")
			|| containsIgnoreCase(raw, "eleport") || containsIgnoreCase(raw, "tpa") || containsIgnoreCase(raw, "tphere")
			|| containsIgnoreCase(raw, "rade") || containsIgnoreCase(raw, "riend")
			|| containsIgnoreCase(raw, "hispers") || containsIgnoreCase(raw, "msg ") || containsIgnoreCase(raw, "message from") || containsIgnoreCase(raw, "invite")
			|| containsIgnoreCase(raw, "-> ") || raw.indexOf('→') >= 0
			|| raw.contains("传送") || raw.contains("交易") || raw.contains("好友")
			|| raw.contains("私聊") || raw.contains("悄悄");
	}

	/** 大小写不敏感的 contains，不产生临时小写字符串。 */
	private static boolean containsIgnoreCase(String hay, String needle) {
		int last = hay.length() - needle.length();
		for (int i = 0; i <= last; i++) {
			if (hay.regionMatches(true, i, needle, 0, needle.length())) {
				return true;
			}
		}
		return false;
	}

	private static boolean containsAny(String text, String... needles) {
		for (String needle : needles) {
			if (text.contains(needle)) {
				return true;
			}
		}
		return false;
	}

	private static String selfName() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.player == null ? null : minecraft.player.getGameProfile().name();
	}

	/** 有同意/拒绝语义的请求：弹官方菜单样式的确认窗（TPA、TPAHERE、交易、加好友）。 */
	/** 从整行组件里找出 [ACCEPT] 的点击命令（服务器给什么就用什么）。 */
	private static String serverAcceptCommand(net.minecraft.network.chat.Component message) {
		try {
			java.util.ArrayDeque<net.minecraft.network.chat.Component> queue = new java.util.ArrayDeque<>();
			queue.add(message);
			while (!queue.isEmpty()) {
				net.minecraft.network.chat.Component part = queue.poll();
				var click = part.getStyle() == null ? null : part.getStyle().getClickEvent();
				if (click instanceof net.minecraft.network.chat.ClickEvent.RunCommand run && !run.command().isBlank()) {
					return run.command();
				}
				if (click instanceof net.minecraft.network.chat.ClickEvent.SuggestCommand sug && !sug.command().isBlank()) {
					return sug.command();
				}
				queue.addAll(part.getSiblings());
			}
		} catch (Throwable ignored) {
		}
		return null;
	}
	private static void offerConfirm(Kind kind, String raw) {
		offerConfirm(kind, raw, null);
	}

	private static void offerConfirm(Kind kind, String raw, String serverAccept) {
		String accept;
		String deny;
		switch (kind) {
			case TELEPORT, TELEPORT_HERE -> {
				accept = "tpaccept";
				deny = "tpdeny";
			}
			case TRADE -> {
				accept = "trade accept";
				deny = "trade deny";
			}
			case FRIEND -> {
				accept = "friend accept";
				deny = "friend deny";
			}
			case PARTY_INVITE -> {
				accept = "party accept";
				deny = "party deny";
			}
			case REALM -> {
				accept = "realm accept";
				deny = "";
			}
			default -> {
				return;   // @提及、私聊没有可同意的动作
			}
		}
		if (serverAccept != null && !serverAccept.isBlank()) {
			accept = serverAccept.startsWith("/") ? serverAccept.substring(1) : serverAccept;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		final String acceptCmd = accept;
		final String denyCmd = deny;
		minecraft.execute(() -> com.orqol.gui.RequestConfirmScreen.offer(
			kind.title, raw, acceptCmd, denyCmd));
	}

	/** 弹提示框 + 播放提示音（都在客户端线程执行）。 */
	private static Kind lastKind;

	/** 超时未处理时重新弹出右上角提示，让它保持可见。 */
	public static void repostToast() {
		Kind k = lastKind;
		if (k != null) {
			showSilent(k);
		}
	}

	/** 超时后重弹：只画提示，不播音效（避免持续噪音）。 */
	private static void showSilent(Kind kind) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		minecraft.execute(() -> {
			try {
				SystemToast.add(minecraft.gui.toastManager(),
					SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
					Component.literal(kind.title), Component.literal("有人正在找你（点击聊天栏查看）"));
			} catch (Throwable ignored) {
			}
		});
	}

	private static void show(Kind kind) {
		lastKind = kind;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		minecraft.execute(() -> {
			try {
				Component title = Component.literal(kind.title);
				Component body = Component.literal("有人正在找你（点击聊天栏查看）");
				SystemToast.add(minecraft.gui.toastManager(),
					SystemToast.SystemToastId.PERIODIC_NOTIFICATION, title, body);
				// 原版成就提示音 + 一声高音，保证在嘈杂环境里也听得到。
				minecraft.getSoundManager().play(
					SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_IN, 1.0F, kind.pitch));
				minecraft.getSoundManager().play(
					SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0F, kind.pitch));
			} catch (Throwable ignored) {
				// 任何异常都不影响聊天显示。
			}
		});
	}
}
