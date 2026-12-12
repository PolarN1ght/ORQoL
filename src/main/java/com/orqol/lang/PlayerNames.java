package com.orqol.lang;

import com.orqol.config.OrqolConfig;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;

/**
 * 玩家名保护（移植 lingua-franca 的 {@code NameGuard} 里「已知名字」这一半，去掉它的占位符掩码）。
 *
 * <p>为什么只做这一半：OR+ 是**词典**翻译，把名字换成 {@code {{0}}} 占位符会让整句在词典里查不到；
 * lingua-franca 能做掩码是因为它把掩码后的句子发给 AI。这里改用「名字表 + 整条跳过」：
 * <ul>
 *   <li>已知名字（自己、Tab 列表、配置里的 {@code protectedNames}）不会被当成普通单词翻译；</li>
 *   <li>纯命令 / 网址 / {@code @提及} 整条不翻；</li>
 *   <li>{@code Seller: Bob} 这类行仍由 {@code Lang} 的行内标签表翻成「卖家：Bob」，名字原样保留。</li>
 * </ul>
 *
 * <p>性能：{@link #isKnown} 命中路径是一次 volatile 读 + 一次 Set 查表（名字先小写）；
 * {@link #tick} 每 100 tick（约 5 秒）刷新一次名单，名单来自内存里的 Tab 列表，无网络。
 */
public final class PlayerNames {
	/** 每 100 tick 刷新一次（20 tps = 5 秒），与 lingua-franca 的 5 秒一致。 */
	private static final int REFRESH_TICKS = 100;
	private static final int LIMIT = 4096;

	/** 明显不是玩家名的普通词：从标签行学习时排除，避免把 settings/toggle 记成人名。 */
	private static final Set<String> NOT_NAMES = new java.util.HashSet<>(java.util.List.of(
		"settings", "setting", "toggle", "toggles", "option", "options", "menu", "menus",
		"player", "players", "online", "offline", "friend", "friends", "rank", "ranks",
		"level", "levels", "shop", "store", "price", "prices", "sell", "seller", "buy", "buyer",
		"owner", "author", "admin", "staff", "helper", "mod", "moderator", "dev",
		"vip", "pro", "mvp", "elite", "ultra", "mythic", "media", "youtube", "twitch",
		"click", "here", "list", "items", "item", "page", "next", "back", "close", "open",
		"confirm", "cancel", "save", "delete", "clear", "reset", "search", "filter", "sort",
		"time", "amount", "total", "count", "status", "profile", "title", "name", "color",
		"server", "world", "realm", "island", "home", "plot", "trade", "offer"
	));

	private static final Pattern HANDLE = Pattern.compile("[A-Za-z0-9_]{3,16}");
	private static final Pattern COMMAND = Pattern.compile("^/[A-Za-z][A-Za-z0-9_:-]*(?:\\s+\\S+){0,3}$");
	private static final Pattern URL = Pattern.compile(
		"(?i)^(?:https?://|www\\.)\\S+$|^[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+\\.(?:com|net|org|cn|io|gg|tv|me|dev|xyz|co)(?:/\\S*)?$");
	private static final Pattern MENTION = Pattern.compile("^@[A-Za-z0-9_]{3,16}$");

	/** 小写名字快照；每次刷新整体替换。 */
	private static volatile Set<String> known = Set.of();
	private static final Set<String> learned = ConcurrentHashMap.newKeySet();
	private static int countdown;
	private static volatile boolean ready;

	private PlayerNames() {
	}

	/** 客户端 tick：低频刷新名单（不做网络请求，只读内存里的 Tab 列表）。 */
	public static void tick() {
		if (--countdown > 0) {
			return;
		}
		countdown = REFRESH_TICKS;
		refresh();
	}

	public static void refresh() {
		try {
			OrqolConfig config = OrqolConfig.get();
			if (config != null && !config.nameProtection) {
				known = Set.of();
				ready = true;
				return;
			}
			LinkedHashSet<String> names = new LinkedHashSet<>();
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft != null) {
				if (minecraft.player != null) {
					add(names, minecraft.player.getGameProfile().name());
				}
				ClientPacketListener connection = minecraft.getConnection();
				if (connection != null) {
					for (PlayerInfo info : connection.getOnlinePlayers()) {
						if (info != null && info.getProfile() != null) {
							add(names, info.getProfile().name());
						}
					}
				}
			}
			if (config != null && config.protectedNames != null) {
				for (String extra : config.protectedNames) {
					add(names, extra == null ? null : extra.trim());
				}
			}
			for (String learnedName : learned) {
				add(names, learnedName);
			}
			known = Set.copyOf(names);
			ready = true;
		} catch (Throwable ignored) {
			ready = true;
		}
	}

	private static void add(Set<String> names, String name) {
		if (name == null) {
			return;
		}
		String trimmed = name.trim();
		if (trimmed.length() < 3 || trimmed.length() > 16 || names.size() >= LIMIT) {
			return;
		}
		if (!HANDLE.matcher(trimmed).matches()) {
			return;
		}
		names.add(trimmed.toLowerCase(Locale.ROOT));
	}

	/** 这个整串是不是一个已知玩家名（大小写不敏感）。 */
	public static boolean isKnown(String text) {
		if (text == null) {
			return false;
		}
		String trimmed = text.trim();
		if (trimmed.length() < 3 || trimmed.length() > 16) {
			return false;
		}
		Set<String> snapshot = known;
		if (snapshot.isEmpty()) {
			if (!ready) {
				return false;
			}
		}
		return snapshot.contains(trimmed.toLowerCase(Locale.ROOT));
	}

	/**
	 * 学习一个名字。
	 *
	 * @param trusted 来自 Tab 列表/自己=可信；来自标签行解析=不可信（会额外挡掉常见词）
	 */
	public static void learn(String name, boolean trusted) {
		if (name == null || learned.size() >= LIMIT) {
			return;
		}
		String trimmed = name.trim();
		if (trimmed.length() < 3 || trimmed.length() > 16 || !HANDLE.matcher(trimmed).matches()) {
			return;
		}
		if (!trusted) {
			String lower = trimmed.toLowerCase(Locale.ROOT);
			if (NOT_NAMES.contains(lower)) {
				return;
			}
			// 不可信来源要求「明显像 handle」：带数字、下划线或大小写混排，避免学成普通单词。
			boolean handleish = trimmed.indexOf('_') >= 0
				|| trimmed.chars().anyMatch(Character::isDigit)
				|| !trimmed.equals(trimmed.toLowerCase(Locale.ROOT));
			if (!handleish) {
				return;
			}
		}
		if (learned.add(trimmed)) {
			countdown = 0;
		}
	}

	/** 整条就是命令 / 网址 / @提及 时不翻译（纯这些内容没有可翻的文字）。 */
	public static boolean isCommandOrUrl(String text) {
		if (text == null) {
			return false;
		}
		String trimmed = text.trim();
		if (trimmed.length() < 2) {
			return false;
		}
		char first = trimmed.charAt(0);
		if (first == '/' && COMMAND.matcher(trimmed).matches()) {
			return true;
		}
		if (first == '@' && MENTION.matcher(trimmed).matches()) {
			return true;
		}
		return URL.matcher(trimmed).matches();
	}

	/** 供调试：当前名单大小（/orqol 命令可选输出）。 */
	public static int size() {
		return known.size();
	}
}
