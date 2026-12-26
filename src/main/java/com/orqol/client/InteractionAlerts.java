package com.orqol.client;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.regex.Pattern;

import com.orqol.config.OrqolConfig;
import com.orqol.gui.RequestConfirmScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;

/** 聊天入站原文只判定一次。邀请和右上角提示共用识别，独立开关，独立分发。 */
public final class InteractionAlerts {
	private static final long MIN_GAP_MS = 800L;
	private static final long DEDUPE_MS = 2000L;
	private static final Pattern ACCEPT = Pattern.compile("(?i)(?:\\[|【)\\s*(accept|接受|同意)\\s*(?:]|】)");
	private static final Pattern BARE_ACCEPT = Pattern.compile("(?i)(\\baccept\\b|接受|同意)\\s*$");
	private static final Pattern ACTION = Pattern.compile("(?i)^/?(friends?|trade|party|realm)\\s+accept(?:\\s|$)");
	private static final Pattern CHAT_PREFIX = Pattern.compile("^(?:\\s|\\[[^\\]]{1,32}\\]|§.|[\\ue000-\\uf8ff\\ua000-\\uafff])+");
	private static final Pattern DIRECT = Pattern.compile("(?i)^[~.]?([a-z0-9_]{1,16})\\s*(?:->|→|=>|»)\\s*([a-z0-9_]{1,16}|你)\\s*[:：]");
	private static final Pattern WHISPER = Pattern.compile("(?i)^(?:[~.]?[a-z0-9_]{1,16}\\s*(?:whisper(?:s|ed) to you\\b|whispers:|悄悄对你说|私聊你)|(?:msg|private message) from\\s+[~.]?[a-z0-9_]{1,16}\\b)");
	private static final Router ROUTER = new Router();

	/** 提醒类别（决定标题与音高）。 */
	enum Kind {
		TELEPORT("传送请求", 1.0F, "想传送到你身边", "tpaccept"),
		TELEPORT_HERE("传送到对方", 1.1F, "邀请你传送到对方身边", "tpaccept"),
		MENTION("有人 @ 你", 1.25F, "", ""),
		TRADE("交易请求", 1.15F, "想与你交易", "trade accept"),
		MESSAGE("私聊消息", 1.05F, "", ""),
		FRIEND("好友请求", 1.2F, "想加你为好友", "friend accept"),
		REALM("领域邀请", 1.3F, "邀请你加入对方的领域", "realm accept"),
		PARTY_INVITE("组队邀请", 1.35F, "邀请你加入队伍", "party accept");

		private final String title;
		private final float pitch;
		private final String prompt;
		private final String accept;

		Kind(String title, float pitch, String prompt, String accept) {
			this.title = title;
			this.pitch = pitch;
			this.prompt = prompt;
			this.accept = accept;
		}
	}

	private InteractionAlerts() {}

	public static void inspect(Component message, GuiMessageSource source) {
		inspect(message, source, ROUTER);
	}


	private static void inspect(Component message, GuiMessageSource source, Router router) {
		OrqolConfig config = OrqolConfig.get();
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || config == null || message == null || (!config.interactionAlerts && !config.requestPopupEnabled)) return;
		String self = mc.player == null ? "" : mc.player.getGameProfile().name();
		Delivery delivery = router.route(message, source, self, config.interactionAlerts, config.requestPopupEnabled,
			System.currentTimeMillis());
		if (delivery == null) return;
		Kind kind = delivery.kind();
		if (delivery.popup()) {
			RequestConfirmScreen.offer(kind.title, delivery.raw(), kind.prompt, router == ROUTER ? delivery.command() : "");
		}
		if (delivery.toast() || delivery.personal()) show(kind, delivery.toast());
	}

	record Delivery(Kind kind, String raw, String command, boolean popup, boolean toast) {
		boolean personal() { return kind == Kind.MENTION || kind == Kind.MESSAGE; }
	}
	private record Key(Kind kind, String text, String command) {}

	/** ChatComponent 在客户端线程调用。相同请求去重，800 ms 的间隔只用于音效和提示。 */
	static final class Router {
		private final LinkedHashMap<Key, Long> recent = new LinkedHashMap<>();
		private long nextToast;

		void reset() {
			recent.clear();
			nextToast = 0;
		}

		Delivery route(Component message, GuiMessageSource source, String self, boolean alerts, boolean popup, long now) {
			if ((!alerts && !popup) || source == GuiMessageSource.SYSTEM_CLIENT) return null;
			String raw = message.getString();
			if (raw.isEmpty() || raw.length() > 400 || isOwnMessage(raw, self)) return null;
			boolean mention = alerts && mentions(raw, self);
			boolean whisper = false;
			if (alerts && (mention || raw.contains("->") || raw.contains("→") || raw.contains("=>") || raw.contains("»")
					|| containsIgnoreCase(raw, "whisper") || containsIgnoreCase(raw, "msg from")
					|| containsIgnoreCase(raw, "private message from") || raw.contains("悄悄对你说") || raw.contains("私聊你"))) {
				String line = CHAT_PREFIX.matcher(raw).replaceFirst("");
				if (isOwnMessage(line, self) || line.regionMatches(true, 0, "You whisper to ", 0, "You whisper to ".length())
						|| (!self.isEmpty() && line.regionMatches(true, 0, "<" + self + ">", 0, self.length() + 2))) return null;
				var direct = DIRECT.matcher(line);
				if (direct.find()) {
					String to = direct.group(2);
					if (direct.group(1).equalsIgnoreCase("You") || (!to.equalsIgnoreCase("You")
							&& !to.equalsIgnoreCase(self) && !to.equals("你"))) return null;
					whisper = true;
				} else {
					whisper = WHISPER.matcher(line).find();
				}
			}
			boolean candidate = source == GuiMessageSource.SYSTEM_SERVER && !whisper
				&& (containsIgnoreCase(raw, "accept") || raw.contains("接受") || raw.contains("同意")
					|| containsIgnoreCase(raw, "realm") || raw.contains("领域"));
			if (!candidate && !whisper && !mention) return null;

			String lower = raw.toLowerCase(Locale.ROOT);
			Request request = candidate && !ChatOrigin.isPlayerSpeech(message) ? request(message, raw, lower) : null;
			Kind kind = request == null ? null : request.kind;
			String command = request == null ? "" : request.command;
			if (kind == null) {
				if (!alerts || (!whisper && !mention)) return null;
				kind = whisper ? Kind.MESSAGE : Kind.MENTION;
			}

			Key key = new Key(kind, lower, command);
			while (!recent.isEmpty() && recent.firstEntry().getValue() <= now) recent.pollFirstEntry();
			if (recent.containsKey(key)) return null;
			if (recent.size() >= 128) recent.pollFirstEntry();
			recent.put(key, now + DEDUPE_MS);
			boolean toast = alerts && now >= nextToast;
			if (toast) nextToast = now + MIN_GAP_MS;
			boolean confirm = popup && !command.isEmpty();
			// 即使提示音被限流，个人消息仍要进入同一条挂机提醒。
			if (!confirm && !toast && kind != Kind.MESSAGE && kind != Kind.MENTION) return null;
			return new Delivery(kind, raw, command, confirm, toast);
		}
	}

	private record Request(Kind kind, String command) {}

	private static Request request(Component message, String raw, String lower) {
		Kind kind = classify(lower, raw);
		var marker = ACCEPT.matcher(raw);
		boolean brackets = marker.find();
		if (!brackets) marker = BARE_ACCEPT.matcher(raw);
		if (brackets || marker.find()) {
			String command = buttonCommand(message, marker.start(1), marker.end(1));
			// 文案变动时可由明确的接受命令识别类型。tpaccept 本身无法区分传送方向。
			var action = ACTION.matcher(command);
			if (action.find()) {
				Kind target = switch (action.group(1).toLowerCase(Locale.ROOT)) {
					case "friend", "friends" -> Kind.FRIEND;
					case "party" -> Kind.PARTY_INVITE;
					case "realm" -> Kind.REALM;
					case "trade" -> Kind.TRADE;
					default -> throw new IllegalStateException();
				};
				if (kind != null && kind != target) return null;
				kind = target;
			}
			if (kind != null && !command.isEmpty()) return new Request(kind, command);
			if (kind != null && brackets) return new Request(kind, kind.accept);
		}
		// 兼容早期没有 [ACCEPT] 的明确领域邀请。
		if (kind == Kind.REALM && (lower.contains("join their realm") || lower.contains("join the realm")
				|| raw.contains("邀请你加入"))) return new Request(kind, kind.accept);
		return null;
	}

	// 单独识别目的地。组队和领域都可能包含 invited you to join 或相同的倒计时。
	private static Kind classify(String lower, String raw) {
		if (containsAny(lower, "tpahere", "tphere", "wants you to teleport", "requests you to teleport",
				"requesting you teleport", "requesting you to teleport", "asking you to teleport",
				"asked you to teleport", "requesting you go to", "would like you to teleport",
				"请求你传送到", "邀请你传送到")) return Kind.TELEPORT_HERE;
		if (containsAny(lower, "requesting to teleport to you", "requested to teleport to you",
				"requests to teleport to you", "wants to teleport to you", "would like to teleport to you",
				"teleport request", "请求传送到你", "申请传送到你", "想传送到你", "传送请求")) return Kind.TELEPORT;
		if (containsAny(lower, "invited you to a party", "invite you to a party", "invited you to their party",
				"party invite", "party invitation", "join a party", "join their party", "join the party",
				"邀请你加入队伍", "邀请你组队", "组队邀请", "邀请你加入小队")) return Kind.PARTY_INVITE;
		if (containsAny(lower, "join their realm", "join the realm", "realm invite", "realm invitation",
				"invited you to their realm") || (raw.contains("邀请你加入") && raw.contains("领域"))) return Kind.REALM;
		if (containsAny(lower, "wants to trade with you", "would like to trade with you", "trade request",
				"sent you a trade", "requested to trade", "trade with you?", "交易请求", "想与你交易",
				"向你发起交易")) return Kind.TRADE;
		if (containsAny(lower, "friend request", "sent you a friend", "wants to be your friend", "wants to be friends",
				"requested to be your friend", "would like to be your friend", "add you as a friend",
				"added you as a friend", "friend invite", "好友请求", "好友申请", "加你为好友", "加你好友",
				"想加你", "请求加你", "添加你为好友")) return Kind.FRIEND;
		return null;
	}

	/** 按按钮在原文中的区间读取最终样式。名字上的命令不能冒充子节点按钮，按钮文字可跨组件。 */
	private static String buttonCommand(Component message, int start, int end) {
		int offset = 0;
		for (Component part : message.toFlatList()) {
			int next = offset + part.getString().length();
			if (next > start && offset < end) {
				var click = part.getStyle().getClickEvent();
				String cmd = click instanceof ClickEvent.RunCommand run ? run.command()
					: click instanceof ClickEvent.SuggestCommand suggest ? suggest.command() : "";
				if (!cmd.isBlank()) return cmd.strip();
			}
			offset = next;
			if (offset >= end) break;
		}
		return "";
	}

	public static void disconnect() {
		ROUTER.reset();
		PersonalMessageToast.clear();
	}

	private static boolean mentions(String text, String self) {
		if (self.isEmpty()) return false;
		for (int at = text.indexOf('@'); at >= 0; at = text.indexOf('@', at + 1)) {
			int end = at + 1 + self.length();
			if (text.regionMatches(true, at + 1, self, 0, self.length())
					&& (at == 0 || !nameChar(text.charAt(at - 1)))
					&& (end == text.length() || !nameChar(text.charAt(end)))) return true;
		}
		return false;
	}

	private static boolean nameChar(char c) {
		return c == '_' || c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
	}

	private static boolean isOwnMessage(String raw, String name) {
		if (name.isEmpty()) return false;
		String trimmed = raw.strip();
		if (trimmed.length() <= name.length() || !trimmed.regionMatches(true, 0, name, 0, name.length())) return false;
		char sep = trimmed.charAt(name.length());
		return sep != '_' && !Character.isLetterOrDigit(sep);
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

	private static void show(Kind kind, boolean sound) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		minecraft.execute(() -> {
			try {
				if (kind == Kind.MESSAGE || kind == Kind.MENTION) {
					PersonalMessageToast.receive(minecraft.gui.toastManager(), kind == Kind.MENTION);
				} else {
					SystemToast.add(minecraft.gui.toastManager(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
						Component.literal(kind.title), Component.literal("有人正在找你（点击聊天栏查看）"));
				}
				if (!sound) return;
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
