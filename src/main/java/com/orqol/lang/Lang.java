package com.orqol.lang;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Runtime English-to-Chinese replacement for server supplied text.
 *
 * <p>Origin Realms sends its item names, lore, GUI titles, boss bar names and chat as plain literal
 * text, so a resource pack cannot translate it: language files only affect translation keys. This
 * keeps a dictionary in {@code config/orqol-lang.json} and rewrites the components on the client as
 * they arrive, keeping styles, siblings, click and hover events intact.
 *
 * <p>Because the server's vocabulary is large, every translated surface also records what it saw;
 * {@code /orqol lang dump} writes those strings to {@code config/orqol-harvest.json} so they can be
 * translated and merged back into the dictionary.
 */
public final class Lang {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String BUILTIN = "/assets/orqol/lang/zh_overrides.json";
	/** 物品名可组合部件（Legendary / Chandelier / Mob / Moa…），只作组合查词，不覆盖定稿词条。 */
	private static final String NAME_PARTS = "/assets/orqol/lang/name-parts.tsv";
	/** 由部件自动拼出的完整物品名（Devil's Shovel、Legendary Chandelier、Mob: Moa…）。 */
	private static final String NAME_COMBOS = "/assets/orqol/lang/name-combos.tsv";
	/** 世界悬浮窗里的容器/物品填充行，优先复用定稿物品名（产量倍增肥料、雀鳝…）。 */
	private static final String WORLD_PANEL = "/assets/orqol/lang/world-panel.tsv";
	/** 测试服界面缓存中人工确认、且本体词库缺失的增量条目。 */
	private static final String CACHE_IMPORT = "/assets/orqol/lang/cache-import.tsv";
	/** 从 LF 缓存提炼的数字模板（key 可以以 # 开头，不能用普通 loadTsvInto）。 */
	private static final String TEMPLATE_IMPORT = "/assets/orqol/lang/template-import.tsv";
	/** 原版物品/生物/方块官方中文名，仅界面通道兜底，避免污染聊天。 */
	private static final String VANILLA_ZH = "/assets/orqol/lang/vanilla-zh.tsv";
	private static final java.util.Map<String, String> VANILLA_NAMES = new java.util.concurrent.ConcurrentHashMap<>();
	private record VanillaReceiptItem(String key, String zh) {}
	private static final Map<String, VanillaReceiptItem> RECEIPT_ITEMS = new java.util.concurrent.ConcurrentHashMap<>();
	private static final String DNT_FILE = "/assets/orqol/lang/dnt.txt";
	private static final java.util.Set<String> DNT = java.util.concurrent.ConcurrentHashMap.newKeySet();

	private static final Map<String, String> DICTIONARY = new LinkedHashMap<>();
	private static final List<Map.Entry<String, String>> ORDERED = new ArrayList<>();
	private static final Map<String, String> LOWER = new HashMap<>();
	/** 只在 tooltip 里生效的键，以及它们的大小写模糊表（见 {@link #loadTooltipOnly()}）。 */
	private static final Set<String> TOOLTIP_ONLY = new LinkedHashSet<>();
	private static final Map<String, String> LOWER_TOOLTIP = new HashMap<>();
	/** 当前是否在物品 tooltip 的翻译里；只有此时 {@link #TOOLTIP_ONLY} 才放行。 */
	private static final ThreadLocal<Boolean> TOOLTIP_CONTEXT = ThreadLocal.withInitial(() -> false);

	private static boolean loaded;
	private static boolean disabledByError;
	private static boolean forced;

	private Lang() {
	}

	public static Path dictionaryPath() {
		return FabricLoader.getInstance().getConfigDir().resolve("orqol-lang.json");
	}


	/** Flips the translation switch in memory and on disk; returns the new state. */
	/** 开关切换时清空所有「已翻译」的内存缓存，保证关闭后立刻回到服务器原文。 */
	public static void invalidateTranslationCaches() {
		try {
			DRAWN_CACHE.clear();
			DRAWN_TOOLTIP_CACHE.clear();
			com.linguafranca.TextTranslator.invalidateCaches();
			// CI_INDEX 是「小写 → 词典键」的索引，清掉后不会自动重建，必须保留。
			revision++;
		} catch (Throwable ignored) {
		}
	}

	public static boolean toggle() {
		return setEnabled(!OrqolConfig.get().langEnabled);
	}

	public static boolean setEnabled(boolean enabled) {
		OrqolConfig config = OrqolConfig.get();
		if (config.langEnabled != enabled) {
			config.langEnabled = enabled;
			config.save();
			refreshTranslationState();
		}
		return enabled;
	}

	public static void refreshTranslationState() {
		com.orqol.lingua.LinguaPort.applyEnabled(OrqolConfig.get().translationEnabled());
		invalidateTranslationCaches();
		ServerPackLanguage.onToggle();
	}

	/** Incremented whenever the translation rules change, so the log proves which build is running. */
	private static final int LANG_BUILD = 25;

	/**
	 * 词典「代次」：每次 {@link #reload()} 自增。渲染层的解析缓存（Boss 条、方块提示框等）
	 * 用它判断译文是否可能变化，变了就重新解析，避免改完词典画面还是旧译文。
	 */
	private static volatile int revision;

	/**
	 * 渲染接缝专用：{@link #translateHologram} 的**组件级记忆**版本。
	 *
	 * <p>名字牌、服务端自绘界面每帧都会拿同一个 Component 反复来问；原路径每次都要
	 * {@code getString()} 再跑一遍词库/句式判定。这里按组件**身份**记忆结果，并在词库
	 * {@code revision} 变化（改词条、切开关）时整体失效。
	 *
	 * <p>结果与直接调用逐字节一致：没有翻译时把**原组件**存回去，调用方可以用 {@code ==} 短路，
	 * 连 {@code getString()} 都不用做。
	 */
	/**
	 * 精灵字形占主导的文本（服务端的「粒子文字」、图标排版的名牌等）一律**不碰**：
	 * 这类串里绝大多数码位是私用区/韩文音节的贴图字形，一旦重建组件，字体就会回落到默认字体，
	 * 那些码位渲染成白框或直接消失（实测现象：世界里的浮空文字只剩零星白方块）。
	 */
	private static boolean spriteDominated(String text) {
		if (text.isEmpty()) {
			return false;
		}
		int glyphs = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c < 0x20) {
				continue;
			}
			// CJK already rendered by the server pack is ordinary text, not sprite art.
			// Counting it made short NPC blocks get rejected as "mostly icons".
			if (isIconChar(c)) {
				glyphs++;
			}
		}
		return glyphs * 2 > text.length();
	}

	/** LF fallback for NPC dialogue collection is limited to probe and development jars. */
	private static boolean npcLfFallbackAllowed() {
		return !com.orqol.BuildInfo.release() || com.orqol.BuildInfo.probe();
	}

	/** Avatar/bubble dialogue block: text, even when every row begins with sprite glyphs. */
	public static boolean isNpcDialogueBlock(String text) {
		return text != null && startsWithSpriteGlyph(text) && text.indexOf('\ua894') >= 0
			&& text.indexOf('\n') >= 0;
	}

	/** Chat receives a complete block before Minecraft splits it into visual lines. */
	public static Component translateNpcChat(Component message) {
		if (message == null || !isNpcDialogueBlock(message.getString()) || !translationOn() || rawMode()) {
			return message;
		}
		try {
			ensureLoaded();
			Component translated = translateDialogBlock(message);
			return translated == null ? message : translated;
		} catch (RuntimeException ex) {
			OrQol.LOGGER.warn("[ORQoL] NPC 对话解析失败，保留原文", ex);
			return message;
		}
	}

	// SYSTEM_SERVER also carries player speech. Unmarked text must match a known, complete
	// notice exactly. Never run player names, free-form chat or private messages through LF.
	private static final Set<String> PLAIN_NOTICES = Set.of(
		"Artifacts are fragile! To obtain these, brush Suspicious Blocks to find Fragments. Put together Fragments in the Archeology Table.",
		"Invitation accepted, welcome to the Realm!",
		"Must hold an item or provide search text!",
		"Only locked maps can be framed!",
		"Cannot auction a renamed item!",
		"Modified member's role!",
		"Bed set! Use Send to Bed to call your pet home.",
		"Hold a single Blank Music Sheet to write on it!",
		"You cannot do that here.",
		"You cannot gesture now!",
		"You do not have permission!",
		"You don't have permission to do that here!",
		"You don't have a home with this name!",
		"You cannot create a home here!",
		"You cannot set a home here, you're only a visitor!",
		"You don't have enough rubies to buy that!",
		"That home is not valid anymore, as that open world has been reset since you set it!",
		"You do not own all of the cosmetics you applied, some have been removed!",
		"You aren't in a party currently! Try inviting someone?",
		"You're already in this channel!",
		"You're now in the global channel!",
		"You're now in the local channel!",
		"Hey there! Winged Sandals can only be used in Realms!",
		"Hey there! Gravitite flight can only be used in realms and the open world!",
		"Your account isn't linked!",
		"You don't have any pets yet! Visit Peanut's Pets on Origin Isles.",
		"Successfully listed your item on the Auction House!",
		"Successfully purchased bundle!",
		"Skin removed and token returned!",
		"Finish removed and token returned!",
		"Cannot use disallowed characters.",
		"Slow down there adventurer, you're speaking too fast!",
		"Press again to confirm action.",
		"Teleporting to Origin Isles!",
		"Teleporting to Origin Isles...",
		"Teleporting to Origin Isles…",
		"Teleporting to your realm...",
		"Teleporting to your realm!",
		"Teleporting to the Market!",
		"Teleporting to the Resource World!",
		"Teleporting to the Open World!"
	);

	private static final String RULES_WARNING =
		"Your message contained a disallowed word and has been blocked! Please read our rules at: ";
	private static final String TASK_ROW = "\uf821\uf82a\uf829\uf826\uf821";
	private static final String PANEL_FRAME = "\uf821\ua301\uf80a\uf808\uf807";
	private static final String NEXT_ROW = "\n" + TASK_ROW;
	private static final java.util.regex.Pattern TASK_PANEL = java.util.regex.Pattern.compile(
		PANEL_FRAME + "[\ua3d6\ua3d7]" + NEXT_ROW + "(Task Complete!|All Tasks Complete!)"
		+ "(?:" + NEXT_ROW + " *)?" + NEXT_ROW
		+ "(You (?:have )?progressed your streak!|You (?:have )?completed task #(\\d+)!|You have completed today's tasks!)"
		+ NEXT_ROW + " *\\+ ([0-9][0-9,]*) Rubies( and |" + NEXT_ROW + " *\\+ )([0-9][0-9,]*) Badger Coins\n\uf821 *");

	private static List<Fragment> noticeFragments(Component message) {
		var fragments = new ArrayList<Fragment>();
		message.visit((style, text) -> {
			fragments.add(new Fragment(text, style));
			return Optional.empty();
		}, Style.EMPTY);
		return fragments;
	}

	private static boolean interactive(List<Fragment> fragments) {
		return fragments.stream().anyMatch(f -> f.style().getClickEvent() != null || f.style().getHoverEvent() != null);
	}

	// The server uses either a spacer and one combined reward row or two separate
	// reward rows. Keep the actual frame, row offsets, plus signs and styled amounts.
	private static Component taskPanel(Component message, String raw) {
		var m = TASK_PANEL.matcher(raw);
		if (!m.matches()) return message;
		boolean all = m.group(1).startsWith("All");
		if (all != m.group(2).contains("today's")) return message;
		var parts = noticeFragments(message);
		if (interactive(parts)) return message;
		var out = Component.empty();
		appendRange(out, parts, 0, m.start(1));
		appendNoticeText(out, all ? "全部任务完成！" : "任务完成！", styleAt(parts, m.start(1)));
		appendRange(out, parts, m.end(1), m.start(2));
		Style prose = styleAt(parts, m.start(2));
		if (m.start(3) >= 0) {
			appendNoticeText(out, "你已完成第 ", prose);
			appendRange(out, parts, m.start(3), m.end(3));
			appendNoticeText(out, " 项任务！", prose);
		} else {
			appendNoticeText(out, all ? "你已完成今日所有任务！" : "连续任务进度已更新！", prose);
		}
		appendRange(out, parts, m.end(2), m.end(4));
		appendNoticeText(out, " 颗红宝石", styleAt(parts, m.end(4) + 1));
		if (m.group(5).equals(" and ")) {
			appendNoticeText(out, "和 ", styleAt(parts, m.start(5) + 1));
		} else {
			appendRange(out, parts, m.start(5), m.end(5));
		}
		appendRange(out, parts, m.start(6), m.end(6));
		appendNoticeText(out, " 枚獾币", styleAt(parts, m.end(6) + 1));
		appendRange(out, parts, raw.lastIndexOf('\n'), raw.length());
		return out;
	}

	// A card is identified by its layout. The page dictionary is only a translation source.
	private static final String CARD_TITLE = "[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} '.’‘\"&!?,+–—-]{0,79}?";
	private static final String CARD_COUNTER = "\\([1-9]\\d?/[1-9]\\d?\\)";
	private static final java.util.regex.Pattern EXHIBIT_HEADER = java.util.regex.Pattern.compile(
		"^\\n?" + CARD_TITLE + " " + CARD_COUNTER + "\\n");
	private static final java.util.regex.Pattern EXHIBIT_ENTRY = java.util.regex.Pattern.compile(
		"^" + CARD_TITLE + " (" + CARD_COUNTER + ") .+$");
	private static final java.util.regex.Pattern INFORMATION_CARD = java.util.regex.Pattern.compile(
		"^\\n?(" + CARD_TITLE + ")(?: (" + CARD_COUNTER + "))?\\n"
		+ "([^\\n→←]+?(?:\\n[^\\n→←]+?){0,11}?)(?:[ \\n]+(Next|Previous|Back|Close)(?:[ \\n]*([→←]))?)?\\n?$");
	private record ExhibitText(String name, String body) {}
	private static final Map<String, ExhibitText> EXHIBIT_PAGES = new java.util.concurrent.ConcurrentHashMap<>();

	public static boolean isExhibitLayout(String raw) {
		return raw != null && raw.indexOf(" (") > 0 && EXHIBIT_HEADER.matcher(raw).find();
	}

	// Fold quote and line-wrap differences without losing the title, page number or body.
	private static String exhibitKey(String source) {
		return normalise(source).toLowerCase(Locale.ROOT).replace('’', '\'').replace('‘', '\'')
			.replace("…", "...").replaceAll("\\s+", "");
	}

	private static void indexExhibit(String key, String value) {
		var entry = EXHIBIT_ENTRY.matcher(key);
		if (!entry.matches()) return;
		String marker = " " + entry.group(1) + "\n";
		int split = value.indexOf(marker);
		if (split <= 0 || split + marker.length() == value.length()) return;
		EXHIBIT_PAGES.put(exhibitKey(key), new ExhibitText(value.substring(0, split), value.substring(split + marker.length())));
	}

	private record InfoCard(String raw, java.util.regex.MatchResult match, List<Fragment> parts, String prose) {
		String title() { return match.group(1); }

		ExhibitText local() {
			ensureLoaded();
			if (match.group(2) != null) {
				var page = EXHIBIT_PAGES.get(exhibitKey(title() + " " + match.group(2) + " " + prose));
				if (page != null) return page;
			}
			return new ExhibitText(localPart(title()), localPart(prose));
		}

		private static String localPart(String source) {
			String hit = dictionaryLoose(source);
			if (hit == null) hit = com.linguafranca.TextTranslator.lookupLocalOnly(source);
			return validPart(hit) ? hit.strip() : null;
		}

		static boolean validPart(String text) {
			return text != null && containsCjk(text) && !text.contains("→") && !text.contains("←")
				&& !text.contains("[译]") && !text.contains("/") && !text.contains("§") && !text.contains("\r");
		}

		Component render(String name, String zh) {
			var out = Component.empty();
			appendRange(out, parts, 0, match.start(1));
			if (name == null) appendRange(out, parts, match.start(1), match.end(1));
			else appendNoticeText(out, name, styleAt(parts, match.start(1)));
			appendRange(out, parts, match.end(1), match.start(3));
			appendNoticeText(out, zh, styleAt(parts, match.start(3)));
			int end = match.end(3);
			if (match.group(4) != null) {
				appendRange(out, parts, end, match.start(4));
				appendNoticeText(out, switch (match.group(4)) {
					case "Next" -> "下一页";
					case "Previous" -> "上一页";
					case "Close" -> "关闭";
					default -> "返回";
				}, styleAt(parts, match.start(4)));
				end = match.end(4);
			}
			appendRange(out, parts, end, raw.length());
			return out;
		}
	}

	private static InfoCard readInformationCard(Component message, String raw) {
		if (raw.length() > 512 || raw.indexOf('\r') >= 0 || raw.indexOf('<') >= 0 || raw.indexOf('[') >= 0
				|| raw.indexOf('@') >= 0 || raw.indexOf('§') >= 0 || raw.indexOf('>') >= 0) return null;
		var m = INFORMATION_CARD.matcher(raw);
		if (!m.matches()) return null;
		var parts = noticeFragments(message);
		String action = m.group(4);
		if (m.group(2) == null) {
			// Without a counter, require the actual bold heading and a control or a wrapped description.
			if (!styleAt(parts, m.start(1)).isBold()
					|| action == null && m.group(3).lines().filter(l -> l.length() >= 18).count() < 2) return null;
		} else {
			String count = m.group(2);
			int slash = count.indexOf('/');
			int page = Integer.parseInt(count, 1, slash, 10);
			int total = Integer.parseInt(count, slash + 1, count.length() - 1, 10);
			if (page > total || page == total && "Next".equals(action) || page == 1 && "Previous".equals(action))
				return null;
		}
		if (action != null && m.group(5) == null && styleAt(parts, m.start(4)).getClickEvent() == null) return null;
		String text = m.group(3).replaceAll("\\s+", " ").strip();
		if (text.isBlank() || text.contains("/") || text.contains("：") || text.contains(":")) return null;
		// Controls keep the server's exact event spans. Never move an interactive body into a different paragraph.
		int at = 0;
		for (var part : parts) {
			int end = at + part.text().length();
			if (at >= m.end(3)) break;
			Style st = part.style();
			if (end > m.start(1) && end > at && (st.getClickEvent() != null || st.getHoverEvent() != null
					|| st.getInsertion() != null)) return null;
			at = end;
		}
		return new InfoCard(raw, m.toMatchResult(), parts, text);
	}

	private static Component informationCard(Component message, String raw) {
		InfoCard card = readInformationCard(message, raw);
		if (card == null) return message;
		var local = card.local();
		return local.name() != null && local.body() != null ? card.render(local.name(), local.body()) : message;
	}

	/** Called only for unsigned Origin Realms system messages after vanilla stores them. */
	public static void requestExhibitPage(Component message, java.util.function.Consumer<Component> apply) {
		if (!com.orqol.lingua.LinguaPort.ready()) return;
		requestExhibitPage(message, apply, com.orqol.lingua.LinguaPort::translateExhibit);
	}

	static void requestExhibitPage(Component message, java.util.function.Consumer<Component> apply,
			java.util.function.BiConsumer<String, java.util.function.Consumer<String>> translate) {
		if (!npcLfFallbackAllowed() || !translationOn() || rawMode()) return;
		String raw = message.getString();
		if (raw.length() > 512 || containsCjk(raw)) return; // Already localized before storage or not a card.
		var card = readInformationCard(message, raw);
		if (card == null || !safeExhibitPart(card.title()) || !safeExhibitPart(card.prose())) return;
		int epoch = revision;
		var local = card.local();
		// Either part may already be cached or arrive first. Commit once, against this exact message.
		var title = resolveExhibitPart(local.name(), card.title(), translate);
		var body = resolveExhibitPart(local.body(), card.prose(), translate);
		title.thenCombine(body, ExhibitText::new).thenAccept(result -> {
			if (revision == epoch && translationOn() && !rawMode() && result.body() != null)
				apply.accept(card.render(result.name(), result.body()));
		});
	}

	private static boolean safeExhibitPart(String text) {
		if (containsPlayerName(text) || isCommandOrUrlText(text)) return false;
		// An unstyled announcement can contain a bare domain in the middle of a sentence.
		for (String word : text.split("[^A-Za-z0-9.-]+")) {
			if (word.indexOf('.') < 0) continue;
			if (word.endsWith(".")) word = word.substring(0, word.length() - 1);
			if (com.linguafranca.TextTranslator.looksLikeCommandOrUrl(word)) return false;
		}
		return true;
	}

	private static java.util.concurrent.CompletableFuture<String> resolveExhibitPart(String hit, String source,
			java.util.function.BiConsumer<String, java.util.function.Consumer<String>> translate) {
		if (hit != null) return java.util.concurrent.CompletableFuture.completedFuture(hit);
		var result = new java.util.concurrent.CompletableFuture<String>();
		translate.accept(source, zh -> result.complete(InfoCard.validPart(zh) ? zh.strip() : null));
		return result;
	}

	/** Known OR notices only. Never use LF or learn player text here. */
	public static Component translateServerNotice(Component message) {
		if (message == null || !translationOn() || rawMode()) return message;
		String raw = message.getString();
		if (raw.length() <= 4 || raw.length() > 512 || raw.indexOf('\r') >= 0) return message;
		if (raw.indexOf('\n') >= 0) {
			Component mapped = informationCard(message, raw);
			if (mapped != message || raw.startsWith("\n")) return mapped;
		}
		if (raw.length() > 280) return message;
		if (raw.startsWith(PANEL_FRAME)) {
			if (raw.startsWith(PANEL_FRAME + "\ua369")) return matchNotice(message, raw, 0, STORE_PANELS);
			return taskPanel(message, raw);
		}
		boolean hasIcon = raw.startsWith("\uf821\ua45f\uf801 ") || raw.startsWith("\uf821\ua45c\uf801 ")
			|| raw.startsWith("\uf821\ua460\uf801 ") || raw.startsWith("\uf821\ua461\uf801 ");
		boolean alert = raw.startsWith("[!] ");
		String rest = hasIcon || alert ? raw.substring(4) : raw;
		String body = rest.strip();
		int prefix = raw.length() - rest.stripLeading().length();
		// Only this specific warning has a colon followed by a link. Preserve the actual URL
		// component and its interactions, without extending the link to the warning itself.
		if (hasIcon && raw.indexOf('\n') < 0 && body.startsWith(RULES_WARNING)
				&& (body.equals(RULES_WARNING + "www.originrealms.com/guides/rules")
					|| body.equals(RULES_WARNING + "originrealms.com/guides/rules"))) {
			var parts = noticeFragments(message);
			var out = Component.empty();
			appendRange(out, parts, 0, prefix);
			appendNoticeText(out, "你的消息含有禁用词，已被拦截。请阅读服务器规则：",
				styleAt(parts, prefix).withClickEvent(null).withHoverEvent(null));
			appendRange(out, parts, prefix + RULES_WARNING.length(), raw.length());
			return out;
		}
		// Player speech can share a server icon. Never translate a partial match or
		// infer a request from its button. Only complete request templates may have
		// a line break before the button or the menu hint.
		if (body.indexOf(':') >= 0 || body.indexOf('：') >= 0 || body.indexOf('→') >= 0) return message;
		if (rest.startsWith("\n") || raw.endsWith("\n")) return message;
		Component request = matchNotice(message, body, prefix, REQUEST_NOTICES);
		if (request != message) return request;
		if (alert || raw.indexOf('\n') >= 0) return message;
		if (!hasIcon && !PLAIN_NOTICES.contains(body)) return message;
		if (hasIcon) {
			Component translated = matchNotice(message, body, prefix, NOTICE_RULES);
			if (translated != message) return translated;
		}
		// A dictionary key alone is not evidence that a bare label is a notification.
		if (!body.endsWith("!") && !body.endsWith(".") && !body.endsWith("?") && !body.endsWith("…")) return message;
		return fixedNotice(message, body, prefix);
	}

	private static Component matchNotice(Component message, String body, int prefix, List<NoticeRule> rules) {
		for (NoticeRule rule : rules) {
			var match = rule.source().matcher(body);
			if (!match.matches()) continue;
			var fragments = noticeFragments(message);
			var out = Component.empty();
			appendRange(out, fragments, 0, prefix);
			int base = match.start(1) == 0 ? prefix + match.end(1) : prefix;
			Style style = styleAt(fragments, base).withClickEvent(null).withHoverEvent(null);
			for (int i = 0; i < rule.parts().length; i++) {
				if (i > 0) {
					int start = prefix + match.start(i);
					boolean pet = rule.source().namedGroups().getOrDefault("pet", -1) == i;
					if (pet || rule.source().namedGroups().getOrDefault("item", -1) == i) {
						String span = match.group(i);
						int cut = 0;
						while (cut < span.length() && (isIconChar(span.charAt(cut)) || span.charAt(cut) == ' ')) cut++;
						String name = span.substring(cut);
						String title = null;
						if (!containsCjk(name)) title = pet ? mobNameZh(name)
							: noticeItemName(name, fragments, start + cut, null);
						if (title == null || title.equals(name)) {
							// A translated component or a custom name can span multiple styles.
							appendRange(out, fragments, start, prefix + match.end(i));
						} else {
							appendRange(out, fragments, start, start + cut);
							appendNoticeText(out, title, styleAt(fragments, start + cut));
						}
					} else {
						appendRange(out, fragments, start, prefix + match.end(i));
					}
				}
				appendNoticeText(out, rule.parts()[i], style);
			}
			if (match.namedGroups().containsKey("accept")) appendRequestTail(out, fragments, prefix, match, style);
			appendRange(out, fragments, prefix + body.length(), message.getString().length());
			return out;
		}
		return message;
	}

	private static String noticeItemName(String name, List<Fragment> parts, int start, int[] offsets) {
		if (name.isBlank() || OriginalLabels.keep(name) || hasOrBitVariant(name)) return null;
		String exact = dictionaryExact(name);
		VanillaReceiptItem vanilla = RECEIPT_ITEMS.get(name);
		if (exact == null && vanilla == null) return null;
		// A song title or renamed stack can look like a dictionary entry. Never
		// collapse distinct styles or extend a hover action across the item name.
		Style style = styleAt(parts, offsets == null ? start : offsets[start]);
		if (style.isItalic() || style.getInsertion() != null) return null;
		for (int i = 1; i < name.length(); i++) {
			int pos = offsets == null ? start + i : offsets[start + i];
			// NPC rows can split a single item name.
			if (pos != 0 && !style.equals(styleAt(parts, pos))) return null;
		}
		if (style.getHoverEvent() instanceof net.minecraft.network.chat.HoverEvent.ShowItem hover) {
			var item = hover.item();
			if (item.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME) != null) return null;
			if (vanilla != null) {
				var label = item.get(net.minecraft.core.component.DataComponents.ITEM_NAME);
				if (!vanilla.key().equals(item.item().value().getDescriptionId())) return null;
				if (label != null && (!label.getSiblings().isEmpty()
						|| !(label.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents key)
						|| !vanilla.key().equals(key.getKey()))) return null;
			}
		} else if (exact == null && style.getHoverEvent() != null) {
			return null;
		}
		return exact != null ? exact : vanilla.zh();
	}

	private static Component fixedNotice(Component message, String body, int prefix) {
		// Only full dictionary sentences. Never spread a button's action across a whole sentence.
		String zh = dictionaryExact(body);
		if (zh == null) return message;
		var fragments = noticeFragments(message);
		if (interactive(fragments)) return message;
		var out = Component.empty();
		appendRange(out, fragments, 0, prefix);
		appendNoticeText(out, zh, styleAt(fragments, prefix));
		appendRange(out, fragments, prefix + body.length(), message.getString().length());
		return out;
	}

	private static void appendNoticeText(MutableComponent out, String text, Style style) {
		if (!text.isEmpty()) out.append(Component.literal(text).withStyle(style.withFont(translationFont(style.getFont()))));
	}

	private record NoticeRule(java.util.regex.Pattern source, String[] parts) {
		NoticeRule(String regex, String zh) {
			this(java.util.regex.Pattern.compile(regex), zh.split("#", -1));
			if (parts.length != source.matcher("").groupCount() + 1) throw new IllegalArgumentException(regex);
		}
	}

	// A server rank is a sprite component before the username. Preserve the entire span.
	private static final String NOTICE_PLAYER = "((?:\uf821[\ua000-\uafff]\uf801 )?[~.]?[A-Za-z0-9_]{1,16})";
	// Component.getString() may already have localized the entity, even in an English sentence.
	private static final String PET_NAME = "[\\p{L}\\p{N}_][\\p{L}\\p{M}\\p{N}_ .’'·-]{0,55}";
	private static final String NOTICE_PET = "(?<pet>" + PET_NAME + ")";
	// Match the complete footer and preserve the server's URL component. The rank
	// glyph, decoration and line offsets belong to the resource pack, not the prose.
	private static final String STORE_FRAME = "(" + PANEL_FRAME + "\ua369" + NEXT_ROW + ")";
	private static final String STORE_FOOTER = "( \ub729" + NEXT_ROW + ")You can support Origin Realms by("
		+ NEXT_ROW + ")visiting (store\\.originrealms\\.com *\n\uf821 *)";
	private static final List<NoticeRule> STORE_PANELS = List.of(
		new NoticeRule(STORE_FRAME + "Thank you " + NOTICE_PLAYER + " for your(" + NEXT_ROW + ")store purchase\\." + STORE_FOOTER,
			"#感谢 ##在商城购物！#想支持起源领域，#请访问 #"),
		new NoticeRule(STORE_FRAME + "Congrats " + NOTICE_PLAYER + " on upgrading(" + NEXT_ROW + ")to ([\ua400-\ua4ff]\uf801) rank\\." + STORE_FOOTER,
			"#恭喜 ##晋升至 #！#想支持起源领域，#请访问 #")
	);

	// These optional groups are rendered separately from the required body fields.
	// Keep the separator (including a real line break) and read the style from
	// the label, since the server can send unstyled brackets around a clickable word.
	private static final String ACTION_GAP = "(?: +| *\n *)";
	private static final String ACTION_BUTTON = "(?:(?<buttonGap>" + ACTION_GAP + ")\\[ *(?<accept>(?i:accept)) *\\])?";
	private static final String KEY_LABEL = "[\\p{L}\\p{N}][\\p{L}\\p{N} _+.-]{0,31}|[\\p{P}\\p{S}]";
	private static final String ACTION_KEY = "(?<key>" + KEY_LABEL + "|\\[(?:" + KEY_LABEL + ")\\])";

	private static NoticeRule request(String source, String zh, String menu) {
		var body = new NoticeRule(source, zh);
		if (menu.equals("Social")) menu = "Social(?: Menu)?";
		String hint = "(?:(?<hintGap>" + ACTION_GAP + ")(?i:or use|use) "
			+ ACTION_KEY + " to view in (?<menu>" + menu + ")[.!]?)?";
		return new NoticeRule(java.util.regex.Pattern.compile(source + ACTION_BUTTON + hint), body.parts());
	}

	private static void appendRequestTail(MutableComponent out, List<Fragment> parts, int prefix,
			java.util.regex.Matcher match, Style prose) {
		boolean button = match.start("accept") >= 0;
		if (button) {
			appendRange(out, parts, prefix + match.start("buttonGap"), prefix + match.end("buttonGap"));
			appendNoticeText(out, "[接受]", styleAt(parts, prefix + match.start("accept")));
		}
		if (match.start("key") < 0) return;
		appendRange(out, parts, prefix + match.start("hintGap"), prefix + match.end("hintGap"));
		appendNoticeText(out, button ? "或按 " : "按 ", prose);
		appendRange(out, parts, prefix + match.start("key"), prefix + match.end("key"));
		appendNoticeText(out, " 在", prose);
		String menu = match.group("menu").equals("Realm Menu") ? "领域菜单" : "社交界面";
		appendNoticeText(out, menu, styleAt(parts, prefix + match.start("menu")));
		appendNoticeText(out, "中查看。", prose);
	}

	private static final List<NoticeRule> REQUEST_NOTICES = List.of(
		request(NOTICE_PLAYER + " invited you to (?:join )?their Realm!", "# 邀请你加入对方的领域！", "Realm Menu"),
		request("You received a [Ff]riend invite from " + NOTICE_PLAYER + "!", "你收到了来自 # 的好友邀请！", "Social"),
		request(NOTICE_PLAYER + " (?:sent you a friend request|wants to be your friend)!", "# 想加你为好友！", "Social"),
		request("Friend request from " + NOTICE_PLAYER + "!?", "# 想加你为好友！", "Social"),
		request(NOTICE_PLAYER + " would like to teleport to you!", "# 想传送到你身边！", "Social"),
		request(NOTICE_PLAYER + " is requesting you (?:to )?teleport to them!", "# 邀请你传送到对方身边！", "Social"),
		request(NOTICE_PLAYER + " invited you to (?:join their|their|a) Party, you have (\\d+) seconds? to accept!",
			"# 邀请你组队，请在 # 秒内接受！", "Social"),
		request(NOTICE_PLAYER + " invited you to (?:join their|their|a) Party!", "# 邀请你组队！", "Social"),
		request(NOTICE_PLAYER + " sent you a trade request, you have (\\d+) seconds? to accept!",
			"# 向你发起交易，请在 # 秒内接受！", "Social"),
		request(NOTICE_PLAYER + " (?:(?:would like|wants) to trade with you|sent you a trade request)!", "# 想与你交易！", "Social"),
		new NoticeRule("(\uf821\ua479\uf801 )" + NOTICE_PLAYER + " was kicked from the Party, so it was disbanded!",
			"## 被移出队伍，队伍已解散！"),
		new NoticeRule("You invited " + NOTICE_PLAYER + " to a [Pp]arty! They have (\\d+) seconds? to accept[.!]",
			"你邀请了 # 加入队伍！对方可在 # 秒内接受邀请。"),
		new NoticeRule("You sent a [Ff]riend invite to " + NOTICE_PLAYER + "!", "已向 # 发送好友邀请！"),
		new NoticeRule("You sent a trade request to " + NOTICE_PLAYER + "!", "已向 # 发送交易请求！"),
		new NoticeRule("You have no teleport requests from " + NOTICE_PLAYER + "!", "你没有收到来自 # 的传送请求！"),
		new NoticeRule(NOTICE_PLAYER + " cannot teleport to you, you are in a [Rr]ealm they cannot access!",
			"# 无法传送到你身边，因为对方无权进入你所在的领域！"),
		new NoticeRule(NOTICE_PLAYER + " has friend invites disabled!", "# 已关闭好友邀请！")
	);
	private static final List<NoticeRule> NOTICE_RULES = List.of(
		new NoticeRule("You are now [Ff]riends with " + NOTICE_PLAYER + ", GG!", "你和 # 现在是好友了！"),
		new NoticeRule("(?i)(?:Your friend |Friend )" + NOTICE_PLAYER + " (?:has joined the server|joined the server|is (?:now )?online|has come online|(?:has )?logged in)[!.]?", "好友 # 已上线！"),
		new NoticeRule("(?i)(?:Your friend |Friend )" + NOTICE_PLAYER + " (?:(?:has )?left the server|is (?:now )?offline|has gone offline|went offline|(?:has )?logged out|(?:has )?disconnected)[!.]?", "好友 # 已下线！"),
		new NoticeRule("(?i)Your friend " + NOTICE_PLAYER + " teleported to you!", "好友 # 已传送到你身边！"),
		new NoticeRule("(?i)Teleporting to your friend " + NOTICE_PLAYER + "(?:!|\\.\\.\\.|…)", "正在传送至好友 # 身边……"),
		new NoticeRule("(?i)Teleporting to " + NOTICE_PLAYER + "['’]s realm(?:!|\\.\\.\\.|…)", "正在传送至 # 的领域……"),
		new NoticeRule("Teleport request sent to " + NOTICE_PLAYER + "!", "已向 # 发送传送请求！"),
		new NoticeRule(NOTICE_PLAYER + " has accepted your teleport request!", "# 已接受你的传送请求！"),
		new NoticeRule(NOTICE_PLAYER + " has declined your teleport request!", "# 已拒绝你的传送请求！"),
		new NoticeRule(NOTICE_PLAYER + " is not online\\.", "# 当前不在线。"),
		new NoticeRule("Use (/ad) to advertise globally!", "输入 # 即可发布全服广告！"),
		new NoticeRule("(?i)use \"(" + KEY_LABEL + ")\" to view in journal[.!]?", "按“#”在日志中查看。"),
		new NoticeRule("You already have a home named ([\\p{L}\\p{N}_-]{1,32})!", "你已有名为 # 的传送点！"),
		new NoticeRule("You must be at least ([\ua000-\uafff]+) to do that in this Realm\\.", "你在此领域至少需要 # 权限才能执行此操作。"),
		new NoticeRule("You've paid ([\\d,]+) rubies to " + NOTICE_PLAYER + "!", "已支付 # 颗红宝石给 #！"),
		new NoticeRule("You've received ([\\d,]+) rubies from " + NOTICE_PLAYER + "!", "已收到 # 颗红宝石，来自 #！"),
		new NoticeRule("Purchased ([\\d,]+)x (?<item>.+) for ([\\d,]+) rubies!", "已购买 # 件#，花费 # 颗红宝石！"),
		new NoticeRule("Congrats, " + NOTICE_PLAYER + " bought your ([\\d,]+)x (?<item>.+) for ([\\d,]+) rubies while you were offline!", "你离线期间，# 购买了你的 # 件#，成交价为 # 颗红宝石！"),
		new NoticeRule(NOTICE_PLAYER + " bought your ([\\d,]+)x (?<item>.+) for ([\\d,]+) rubies!", "# 购买了你的 # 件#，成交价为 # 颗红宝石！"),
		new NoticeRule("Your " + NOTICE_PET + " has returned to your inventory!", "你的#已回到背包！"),
		new NoticeRule("Your " + NOTICE_PET + " was knocked out! Visit Peanut['’]s Pets on Origin Isles to wake them up\\.", "你的#被击倒了！请前往起源群岛的花生宠物店唤醒它。"),
		new NoticeRule(NOTICE_PET + " is all better! Find them in (/pets)\\.", "#已恢复健康！输入 # 查看。"),
		new NoticeRule(NOTICE_PET + " is all better!", "#已恢复健康！"),
		new NoticeRule(NOTICE_PET + " is now your pet! Find them in (/pets)\\.", "#已成为你的宠物！输入 # 查看。"),
		new NoticeRule(NOTICE_PET + " is now your pet! Open (/pets) any time to look after them\\.", "#已成为你的宠物！随时输入 # 即可照料它。"),
		new NoticeRule(NOTICE_PET + " has been released\\. Goodbye, friend!", "已放生#。再见了，朋友！"),
		new NoticeRule("Stand within (\\d+) blocks? of a Pet Bed to set it!", "请站在距宠物床 # 格以内的地方进行设置！"),
		new NoticeRule("You have created a new home, ([\\p{L}\\p{N}_-]{1,32})!", "已创建传送点 #！"),
		new NoticeRule("You've deleted your home, ([\\p{L}\\p{N}_-]{1,32})!", "已删除传送点 #！"),
		new NoticeRule("The minimum price allowed is ([0-9][0-9,]*) rubies!", "最低售价为 # 颗红宝石！"),
		new NoticeRule("You must wait (\\d+) minutes? and (\\d+) seconds? before advertising again!", "还需等待 # 分钟 # 秒才能再次发布广告！"),
		new NoticeRule("You must wait (\\d+) seconds? before advertising again!", "还需等待 # 秒才能再次发布广告！"),
		new NoticeRule("Teleporting " + NOTICE_PLAYER + " to you!", "正在将 # 传送到你身边！"),
		new NoticeRule("Teleporting to " + NOTICE_PLAYER + "!", "正在传送至 #！"),
		new NoticeRule("You are not friends with " + NOTICE_PLAYER + "!", "你和 # 还不是好友！"),
		new NoticeRule("You are now trading with " + NOTICE_PLAYER + "!", "正在与 # 交易！")
	);

	public static Component translateHologramCached(Component input) {
		if (input == null) {
			return null;
		}
		int rev = revision;
		if (rev != COMPONENT_CACHE_REVISION) {
			COMPONENT_CACHE.clear();
			COMPONENT_CACHE_REVISION = rev;
		}
		Component cached = COMPONENT_CACHE.get(input);
		if (cached != null) {
			return cached == NO_TRANSLATION ? input : cached;
		}
		String text = input.getString();
		Component out = spriteDominated(text) ? input : translateHologram(input);
		boolean unchanged = out == null || out == input || out.getString().equals(text);
		if (COMPONENT_CACHE.size() >= COMPONENT_CACHE_LIMIT) {
			COMPONENT_CACHE.clear();
		}
		COMPONENT_CACHE.put(input, unchanged ? NO_TRANSLATION : out);
		return unchanged ? input : out;
	}

	private static final java.util.Map<Component, Component> COMPONENT_CACHE =
		new java.util.IdentityHashMap<>();
	private static final java.util.Map<Component, Component> HOVER_CACHE =
		new java.util.IdentityHashMap<>();
	private static final Component NO_TRANSLATION = Component.empty();
	private static int COMPONENT_CACHE_REVISION = -1;
	private static final int COMPONENT_CACHE_LIMIT = 1024;

	/**
	 * 自定义界面（DialogScreen 的乐谱/宠物等）的可见内容经常是字形贴图，英文实际放在
	 * {@code HoverEvent.ShowText} 中。把悬停文本也交给 LF，而不是让 LF 只处理可见正文。
	 *
	 * <p>LF 的组件路径会跳过带 ClickEvent 的节点（按钮本身），但悬停值通常是纯文本叶子；
	 * 这里先走 LF，再回退到 OR+ 的浮空字通道。按组件身份缓存，避免悬停期间每帧重建。
	 */
	public static Component translateHoverTextCached(Component input) {
		if (input == null) {
			return input;
		}
		if (!translationOn()) {
			return input;
		}
		int rev = revision;
		if (rev != COMPONENT_CACHE_REVISION) {
			COMPONENT_CACHE.clear();
			HOVER_CACHE.clear();
			COMPONENT_CACHE_REVISION = rev;
		}
		Component cached = HOVER_CACHE.get(input);
		if (cached != null) {
			return cached == NO_TRANSLATION ? input : cached;
		}
		String raw = input.getString();
		if (raw.isBlank() || !containsLetter(raw)
				|| looksLikePlayerName(raw) || PROTECTED.get().contains(raw)) {
			return input;
		}
		Component out = com.linguafranca.DjBoothText.help(input, raw);
		try {
			if (out == null) out = translateHologram(input);
		} catch (Throwable ignored) {
		}
		// 字形占比很高的自制面板：OR+ 的整行守卫可能放过，再让 LF 直接逐叶子覆盖。
		if ((out == null || out == input || out.getString().equals(raw))
				&& com.orqol.lingua.LinguaPort.ready()) {
			try {
				out = com.orqol.lingua.LinguaPort.translateDisplayComponent(input);
			} catch (Throwable ignored) {
			}
		}
		if (out == null || out == input || out.getString().equals(raw)) {
			return input;
		}
		if (HOVER_CACHE.size() >= COMPONENT_CACHE_LIMIT) {
			HOVER_CACHE.clear();
		}
		HOVER_CACHE.put(input, out);
		return out;
	}
	public static int revision() {
		return revision;
	}


	public static synchronized void reload() {
        com.linguafranca.core.ChatPhrases.reload(dictionaryPath().resolveSibling("orqol-lf-chat.tsv"));
		clearInputFailures();
		revision++;
		DRAWN_CACHE.clear();
		DRAWN_TOOLTIP_CACHE.clear();
		com.linguafranca.TextTranslator.invalidateCaches();
		DICTIONARY.clear();
		TOOLTIP_ONLY.clear();
		// 缓存增量是最低优先级的补充：先垫底，用户词典与内置定稿都能覆盖它。
		loadTemplateTsv(TEMPLATE_IMPORT);
		loadTsvInto(CACHE_IMPORT);
		// 用户词典先加载、内置词典后加载：内置是随 mod 维护的译文，必须能覆盖
		// config/orqol-lang.json 里的旧副本（否则修好的译文永远不会生效）。
		loadUser();
		// 自动组合出的名字部件与完整名放在中间：用户词典可以覆盖，内置定稿仍最高。
		loadTsvInto(NAME_PARTS);
		loadTsvInto(NAME_COMBOS);
		loadTsvInto(WORLD_PANEL);
		loadBuiltin();
		loadVanillaNames();
		loadDnt();
		loadTooltipOnly();
		rebuildOrder();
		loaded = true;
		OrQol.LOGGER.info("[ORQoL] 汉化词典已加载: {} 条 (lang build {})", DICTIONARY.size(), LANG_BUILD);
	}

	private static void loadBuiltin() {
		try (InputStream in = Lang.class.getResourceAsStream(BUILTIN)) {
			if (in == null) {
				return;
			}
			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			DICTIONARY.putAll(parseDictionary(text));
		rebuildCaseIndex();
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] 读取内置汉化词典失败", e);
		}
	}

	/** 读取随 jar 维护的 TSV 词条（名字部件 / 自动组合名），格式：英文<TAB>中文。 */
	private static void loadTsvInto(String resource) {
		try (InputStream in = Lang.class.getResourceAsStream(resource)) {
			if (in == null) {
				return;
			}
			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			int added = 0;
			for (String line : text.split("\n")) {
				String trimmed = line.strip();
				if (trimmed.isEmpty() || trimmed.startsWith("#")) {
					continue;
				}
				int tab = trimmed.indexOf('\t');
				if (tab <= 0 || tab >= trimmed.length() - 1) {
					continue;
				}
				String en = trimmed.substring(0, tab).strip();
				String zh = trimmed.substring(tab + 1).strip();
				if (en.isEmpty() || zh.isEmpty()) {
					continue;
				}
				DICTIONARY.put(en, zh);
				added++;
			}
			if (added > 0) {
				rebuildCaseIndex();
			}
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] 读取扩展词表失败：{}", resource, e);
		}
	}

	/** 读取允许 key 以 # 开头的模板词表（`# hours`、`#x# size` 等）。 */
	private static void loadTemplateTsv(String resource) {
		try (InputStream in = Lang.class.getResourceAsStream(resource)) {
			if (in == null) {
				return;
			}
			int added = 0;
			for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
				String trimmed = line.strip();
				if (trimmed.isEmpty() || trimmed.startsWith("##")) {
					continue;
				}
				int tab = trimmed.indexOf('\t');
				if (tab <= 0 || tab >= trimmed.length() - 1) {
					continue;
				}
				String en = trimmed.substring(0, tab).strip();
				String zh = trimmed.substring(tab + 1).strip();
				if (en.isEmpty() || zh.isEmpty()) {
					continue;
				}
				DICTIONARY.put(en, zh);
				added++;
			}
			if (added > 0) {
				rebuildCaseIndex();
			}
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] 读取模板词表失败：{}", resource, e);
		}
	}

	/** 加载原版官方中文名；只做界面兜底，不进入通用词典。 */
	private static void loadVanillaNames() {
		VANILLA_NAMES.clear();
		RECEIPT_ITEMS.clear();
		var itemKey = java.util.regex.Pattern.compile("(?:item|block)\\.minecraft\\.[a-z0-9_]+");
		try (InputStream in = Lang.class.getResourceAsStream(VANILLA_ZH)) {
			if (in == null) {
				return;
			}
			for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
				String trimmed = line.strip();
				if (trimmed.isEmpty() || trimmed.startsWith("#")) {
					continue;
				}
				int first = trimmed.indexOf('\t');
				int second = first < 0 ? -1 : trimmed.indexOf('\t', first + 1);
				if (first <= 0 || second <= first + 1) {
					continue;
				}
				String en = trimmed.substring(0, first).strip();
				String zh = trimmed.substring(first + 1, second).strip();
				if (!en.isEmpty() && !zh.isEmpty()) {
					VANILLA_NAMES.putIfAbsent(en, zh);
					VANILLA_NAMES.putIfAbsent(en.toLowerCase(java.util.Locale.ROOT), zh);
					// Keep canonical spelling only. Exclude attributes, UI and banner patterns.
					String key = trimmed.substring(second + 1).strip();
					if (itemKey.matcher(key).matches())
						RECEIPT_ITEMS.putIfAbsent(en, new VanillaReceiptItem(key, zh));
				}
			}
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] 读取原版中文名失败：{}", VANILLA_ZH, e);
		}
	}

	private static void loadDnt() {
		DNT.clear();
		try (InputStream in = Lang.class.getResourceAsStream(DNT_FILE)) {
			if (in == null) {
				return;
			}
			for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
				String trimmed = line.strip();
				if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
					DNT.add(trimmed);
					DNT.add(trimmed.toLowerCase(java.util.Locale.ROOT));
				}
			}
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] 读取 DNT 名单失败：{}", DNT_FILE, e);
		}
	}

	/** 玩家自定义签名/歌名等精确不翻译文本。 */
	public static boolean isDnt(String text) {
		if (text == null || text.isBlank() || DNT.isEmpty()) {
			return false;
		}
		String key = text.trim();
		return DNT.contains(key) || DNT.contains(key.toLowerCase(java.util.Locale.ROOT));
	}

	/** 英文日期 Month DD, YYYY → 中文 YYYY年M月D日；不匹配返回 null。 */
	public static String englishDate(String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		java.util.regex.Matcher m = ENGLISH_DATE.matcher(text.trim());
		if (!m.matches()) {
			return null;
		}
		int month = switch (m.group(1).toLowerCase(Locale.ROOT)) {
			case "january" -> 1;
			case "february" -> 2;
			case "march" -> 3;
			case "april" -> 4;
			case "may" -> 5;
			case "june" -> 6;
			case "july" -> 7;
			case "august" -> 8;
			case "september" -> 9;
			case "october" -> 10;
			case "november" -> 11;
			case "december" -> 12;
			default -> 0;
		};
		int day = Integer.parseInt(m.group(2));
		int year = Integer.parseInt(m.group(3));
		if (month == 0 || day < 1 || day > 31 || year < 1) {
			return null;
		}
		return year + "年" + month + "月" + day + "日";
	}

	/** 原版物品/生物/方块英文名 → 官方中文名；没有命中返回 null。 */
	public static String vanillaName(String text) {
		if (text == null || text.isBlank() || VANILLA_NAMES.isEmpty()) {
			return null;
		}
		String key = text.trim();
		String value = VANILLA_NAMES.get(key);
		if (value != null) {
			return value;
		}
		return VANILLA_NAMES.get(key.toLowerCase(java.util.Locale.ROOT));
	}

	/** Only use OR senses of ambiguous literal controls in the server interface.
	 * Registered item names are handled earlier, with their IDs, by ItemNames. */
	public static String interfaceName(String text, com.linguafranca.Channel channel) {
		String vanilla = vanillaName(text);
		if (vanilla == null) return null;
		boolean menu = channel == com.linguafranca.Channel.UI;
		if (!menu && channel != com.linguafranca.Channel.ITEM_NAME
				&& channel != com.linguafranca.Channel.ITEM_LORE && channel != com.linguafranca.Channel.TOOLTIP)
			return vanilla;
		boolean control = switch (text.toLowerCase(Locale.ROOT)) {
			case "current", "afk", "limited", "sign", "bundle", "light", "bell" -> true;
			case "armor", "speed", "glitter", "mannequin" -> menu;
			default -> false;
		};
		if (control && com.orqol.blocks.OrqolGate.isOriginRealms()) {
			String reviewed = lookupLooseCase(text);
			if (reviewed != null) return reviewed;
		}
		return vanilla;
	}

	/** 供 LF 引擎接管时读取 OR+ 的完整词典（用户 + 自动组合 + 内置定稿）。 */
	public static java.util.Map<String, String> snapshotDictionary() {
		ensureLoaded();
		return new LinkedHashMap<>(DICTIONARY);
	}

	/**
	 * 只在物品 tooltip 里生效的键（装扮、宠物、炫彩、画作名）。
	 *
	 * <p>这些是专有名词，单独出现时和玩家名长得一样（{@code Charlotte}、{@code Raggedy} 都是常见
	 * 英文名）。如果走通用路径，领域玩家列表、聊天和名牌里的玩家名也会被翻掉，所以只在
	 * {@link #translateLines} 里放开，其它绘制按原文。
	 */
	private static final String TOOLTIP_ONLY_FILE = "/assets/orqol/lang/tooltip_only.txt";

	private static void loadTooltipOnly() {
		try (InputStream in = Lang.class.getResourceAsStream(TOOLTIP_ONLY_FILE)) {
			if (in == null) {
				return;
			}
			for (String raw : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
				String line = raw.trim();
				if (line.isEmpty() || line.startsWith("#")) {
					continue;
				}
				TOOLTIP_ONLY.add(line);
			}
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] 读取 tooltip 专属键表失败", e);
		}
	}

	private static void loadUser() {
		Path path = dictionaryPath();
		if (!Files.exists(path)) {
			return;
		}
		try {
			String text = Files.readString(path, StandardCharsets.UTF_8);
			DICTIONARY.putAll(parseDictionary(text));
		rebuildCaseIndex();
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] 读取 {} 失败", path, e);
		}
	}


	/**
	 * Parses a {"English": "中文"} object. Deliberately lenient: a duplicated key must not wipe the
	 * whole dictionary (Gson's map adapter throws on duplicates, which silently disabled all
	 * translation once already).
	 */
	public static Map<String, String> parseDictionary(String text) {
		Map<String, String> out = new LinkedHashMap<>();
		JsonObject object = JsonParser.parseString(text).getAsJsonObject();
		for (Map.Entry<String, com.google.gson.JsonElement> entry : object.entrySet()) {
			if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
				out.put(entry.getKey(), entry.getValue().getAsString());
			}
		}
		return out;
	}

	// Component translation can be followed by a second pass over the rendered glyphs.
	// Keep complete mixed-language outputs and verbatim labels. Never exempt substrings.
	private static volatile Set<String> translatedLabels = Set.of();

	private static void rebuildOrder() {
		ORDERED.clear();
		ORDERED.addAll(DICTIONARY.entrySet());
		// longest first, so "Founders Fountain" wins over a shorter "Fountain" style entry
		ORDERED.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed());
		LOWER.clear();
		LOWER_TOOLTIP.clear();
		Set<String> labels = new java.util.HashSet<>();
		for (Map.Entry<String, String> entry : DICTIONARY.entrySet()) {
			String value = entry.getValue();
			// A verbatim entry is also final. Do not offer it to LF again on the glyph pass.
			if (entry.getKey().equals(value) && !value.isBlank()) labels.add(value);
			if (value != null && containsAsciiLetter(value) && containsCjk(value)) {
				String label = value.trim();
				if (!DICTIONARY.containsKey(label)) {
					labels.add(label);
					labels.add(normaliseBrandTerms(label));
				}
			}
			if (entry.getKey().length() < 8) {
				continue;
			}
			String lower = entry.getKey().toLowerCase(Locale.ROOT);
			if (TOOLTIP_ONLY.contains(entry.getKey())) {
				// 只在 tooltip 里翻的词不放进通用模糊表，否则同样会在玩家名上命中。
				LOWER_TOOLTIP.putIfAbsent(lower, entry.getValue());
			} else {
				LOWER.putIfAbsent(lower, entry.getValue());
			}
		}
		translatedLabels = java.util.Collections.unmodifiableSet(labels);
	}

	/**
	 * Dictionary lookup that honours the "只在 tooltip 里翻译" list.
	 *
	 * <p>{@link #TOOLTIP_ONLY} 里的键是装扮/宠物/炫彩这类专有名词，单独出现时与玩家名无异；
	 * 只有在 {@link #translateLines}（物品 tooltip）里才返回译文，其它绘制一律当没查到。
	 */
	private static String dict(String key) {
		if (key == null) {
			return null;
		}
		if (hasOrBitVariant(key)) {
			return null;
		}
		String exact = key.trim();
		if (isRankName(exact)) {
			return exact;
		}

		if (exact.equalsIgnoreCase("gesture") || exact.equalsIgnoreCase("gestures")) return "动作";
		if (exact.equalsIgnoreCase("cosmetic") || exact.equalsIgnoreCase("cosmetics")) {
			return "饰品";
		}
		if (exact.equalsIgnoreCase("cosmetic slot")) {
			return "饰品槽";
		}
		if (exact.equalsIgnoreCase("finish") || exact.equalsIgnoreCase("finishes")) {
			return "炫彩";
		}
		if (key.toLowerCase(java.util.Locale.ROOT).contains("rank")) {
			String canonical = canonicalRankLine(key.trim());
			if (canonical != null) {
				return canonical;
			}
		}
		String hit = DICTIONARY.get(key);
		if (hit == null) {
			// 服务端有些悬浮行尾部/首部带空格（"15% off the full outfit "），原样查表必然落空。
			String trimmed = key.trim();
			if (!trimmed.equals(key)) {
				hit = DICTIONARY.get(trimmed);
			}
			if (hit == null && key.indexOf("  ") >= 0) {
				hit = DICTIONARY.get(key.replaceAll("\\s{2,}", " ").trim());
			}
			if (hit == null) {
				return null;
			}
		}
		if (isComesWithCosmeticKey(key)) {
			String canonical = canonicalComesWithCosmetic(key.trim(), hit);
			if (canonical != null) {
				return canonical;
			}
		}
		if (!TOOLTIP_CONTEXT.get() && TOOLTIP_ONLY.contains(key)) {
			return null;
		}
		if (isFinishTokenKey(key)) {
			String canonical = canonicalFinishToken(key.trim(), hit);
			if (canonical != null) {
				return canonical;
			}
		}
		if (key.indexOf("Pin") >= 0 || key.indexOf("pin") >= 0) {
			hit = hit.replace("固定", "置顶");
		}
		return normaliseBrandTerms(hit);
	}

	/** 旧缓存/旧词条里 OR 币的空格写法收束为 OR币。 */
	private static String normaliseBrandTerms(String text) {
		if (text == null) {
			return null;
		}
		return text.replace("OR 币", "OR币").replace("or 币", "OR币");
	}

	/** 六个氪金等级名：整句翻译时保留英文，不译成中文。 */
	/** OR-Bit 的所有变体都不译：只识别带 OR/0R 或 -Bit 的写法，避免误伤普通 "bit"。 */
	private static final java.util.regex.Pattern OR_BIT_VARIANT = java.util.regex.Pattern.compile(
		"(?i)(?:0R|OR)[\\s_.-]+(?:BIT|一位|位)(?![A-Za-z0-9])"
			+ "|(?<![A-Za-z0-9])[-_][\\s_.-]*(?:BIT|一位|位)(?![A-Za-z0-9])");

	public static boolean hasOrBitVariant(String text) {
		return text != null && (text.indexOf('B') >= 0 || text.indexOf('b') >= 0 || text.indexOf('位') >= 0)
			&& OR_BIT_VARIANT.matcher(text).find();
	}

	/**
	 * 只保护 OR-Bit 变种本身，其他文字照常翻译。
	 * 例如 "OR-Bit Helmet" -> "OR-Bit 头盔"，
	 * "Exclusive OR-Bit Plush Promotion" -> "限定 OR-Bit 毛绒促销"。
	 */
	public static String translateTextPreservingOrBit(String text) {
		if (text == null || text.isEmpty() || !hasOrBitVariant(text)) {
			return text;
		}
		java.util.regex.Matcher matcher = OR_BIT_VARIANT.matcher(text);
		StringBuilder out = new StringBuilder(text.length() + 16);
		int last = 0;
		boolean changed = false;
		while (matcher.find()) {
			String before = translateOrBitSegment(text.substring(last, matcher.start()));
			out.append(before).append(matcher.group());
			changed |= !before.equals(text.substring(last, matcher.start()));
			last = matcher.end();
		}
		String after = translateOrBitSegment(text.substring(last));
		out.append(after);
		changed |= !after.equals(text.substring(last));
		return changed ? out.toString() : text;
	}

	private static String translateOrBitSegment(String segment) {
		String core = segment.strip();
		if (core.isEmpty()) {
			return segment;
		}
		String translated = translateText(core);
		if (translated == null || translated.equals(core)) {
			// 本地没有整段时，交给 LF 只翻 OR-Bit 之外的片段；OR-Bit 本身已被切走。
			try {
				String lf = com.orqol.lingua.LinguaPort.translateString(core);
				if (lf != null && !lf.equals(core)) {
					translated = lf;
				}
			} catch (Throwable ignored) {
			}
		}
		if (translated == null || translated.equals(core)) {
			return segment;
		}
		if (core.equalsIgnoreCase("Exclusive")) {
			translated = "限定";
		}
		int start = segment.indexOf(core);
		return segment.substring(0, start) + translated + segment.substring(start + core.length());
	}

	private static final java.util.Set<String> RANK_NAMES = java.util.Set.of(
		"VIP", "PRO", "MVP", "ELITE", "ULTRA", "MYTHIC");

	private static boolean isRankName(String text) {
		return text != null && RANK_NAMES.contains(text.trim().toUpperCase(java.util.Locale.ROOT));
	}

	/** 六种等级的氪金进度整句；等级名原样保留。 */
	private static final java.util.regex.Pattern RANK_SPEND = java.util.regex.Pattern.compile(
		"(?i)^Spend more than (\\$[\\d.,]+) on our webstore to earn the "
			+ "(VIP|PRO|MVP|ELITE|ULTRA|MYTHIC) rank\\.$");

	private static String canonicalRankLine(String key) {
		if (OriginalLabels.keep(key)) return key;
		if (key == null) {
			return null;
		}
		java.util.regex.Matcher spend = RANK_SPEND.matcher(key);
		if (spend.matches()) {
			String rank = spend.group(2);
			return "在网页商店消费超过 " + spend.group(1) + " 即可获得 " + rank + " 等级。";
		}
		for (String rank : RANK_NAMES) {
			if (key.equalsIgnoreCase("webstore to earn the " + rank + " rank.")) {
				return "在网店消费即可获得 " + rank + " 等级。";
			}
			if (key.equalsIgnoreCase("to earn the " + rank + " rank.")
					|| key.equalsIgnoreCase("earn the " + rank + " rank.")) {
				return "获得 " + rank + " 等级。";
			}
			if (key.equalsIgnoreCase(rank + " Rank") || key.equalsIgnoreCase(rank + " rank")) {
				return key;
			}
			if (key.equalsIgnoreCase("Rank: " + rank) || key.equalsIgnoreCase("Rank " + rank)) {
				return key;
			}
			if (key.equalsIgnoreCase("Your rank: " + rank)
					|| key.equalsIgnoreCase("Your rank is " + rank + ".")) {
				return "你的等级：" + rank;
			}
		}
		return null;
	}

	private static boolean isComesWithCosmeticKey(String key) {
		return key != null && COMES_WITH_COSMETIC.matcher(key.trim()).matches();
	}

	private static String canonicalComesWithCosmetic(String key, String fallback) {
		java.util.regex.Matcher matcher = COMES_WITH_COSMETIC.matcher(key == null ? "" : key.trim());
		if (!matcher.matches()) {
			return null;
		}
		String base = matcher.group(1).trim();
		// Acoustic alone is a sound type. The wardrobe label denotes the guitar.
		if (base.equalsIgnoreCase("Acoustic")) base = "Acoustic Guitar";
		String translated = translateFinishBase(base);
		if (translated == null || !containsCjk(translated)) {
			translated = vanillaName(base);
		}
		if (translated != null && containsCjk(translated)) {
			return "附带" + translated + "饰品";
		}
		if (fallback != null && !fallback.isBlank() && containsCjk(fallback)) {
			return normaliseComesWithValue(fallback);
		}
		return null;
	}

	/** 旧值「自带…炫彩 / 附带…外观 / 随…附赠」统一收束为「附带…饰品」。 */
	private static String normaliseComesWithValue(String value) {
		String body = value.trim();
		for (String prefix : new String[]{"自带", "附带", "随"}) {
			if (body.startsWith(prefix)) {
				body = body.substring(prefix.length()).trim();
				break;
			}
		}
		boolean stripped = true;
		while (stripped && !body.isEmpty()) {
			stripped = false;
			for (String suffix : new String[]{"饰品", "外观", "炫彩", "装饰", "附赠", "的装饰"}) {
				if (body.endsWith(suffix)) {
					body = body.substring(0, body.length() - suffix.length()).trim();
					stripped = true;
					break;
				}
			}
		}
		return body.isEmpty() ? value : "附带" + body + "饰品";
	}

	private static boolean isFinishTokenKey(String key) {
		return key != null && key.trim().toLowerCase(Locale.ROOT).endsWith("finish token");
	}

	/**
	 * 所有 {@code X Finish Token} 统一从英文 base 重建为
	 * {@code 炫彩色·饰品名·炫彩代币}，不信任词典里旧的「完成令牌/终点令牌」。
	 */
	public static boolean isFinishTokenName(String text) {
		return isFinishTokenKey(text);
	}

	/** 从英文 {@code X Finish Token} 生成规范中文名；不是该格式返回 null。 */
	public static String canonicalFinishTokenName(String text) {
		if (text == null || !isFinishTokenKey(text)) {
			return null;
		}
		return canonicalFinishToken(text.trim(), null);
	}

	private static String canonicalFinishToken(String key, String fallback) {
		if (key == null) {
			return null;
		}
		String lower = key.toLowerCase(Locale.ROOT);
		int cut = lower.lastIndexOf(" finish token");
		if (cut <= 0) {
			return null;
		}
		String base = key.substring(0, cut).trim();
		// A finish has its own name (Floral Finish = 繁花炫彩). Do not infer it from
		// the first word alone (Floral = 花卉), or from the colour of the item.
		int split = base.indexOf(' ');
		if (split > 0) {
			String finish = lookupLooseCase(base.substring(0, split) + " Finish");
			String item = lookupLooseCase(base.substring(split + 1));
			if (finish != null && finish.endsWith("炫彩") && finish.length() > 2 && item != null && containsCjk(item))
				return finish.substring(0, finish.length() - 2) + "·" + item + "·炫彩代币";
		}
		// Keep a known uncoloured name intact, e.g. Jade Crown and Ghost Balloon.
		String known = lookupLooseCase(base);
		if (known != null && !known.contains("令牌") && !known.endsWith("炫彩代币"))
			return "炫彩·" + known + "·炫彩代币";
		String rebuilt = translateFinishBase(base);
		if (rebuilt != null && containsCjk(rebuilt)) {
			String formatted = formatFinishToken(rebuilt);
			if (formatted != null) {
				return formatted;
			}
		}
		return normaliseFinishTokenValue(fallback);
	}

	/** 兼容旧词典值：去掉「完成令牌/终点令牌/成品令牌」并按颜色拆分。 */
	private static String normaliseFinishTokenValue(String value) {
		if (value == null || value.isBlank()) {
			return value;
		}
		String body = value.trim();
		for (String suffix : new String[]{"完成令牌", "终点令牌", "成品令牌", "炫彩代币", "令牌"}) {
			if (body.endsWith(suffix)) {
				body = body.substring(0, body.length() - suffix.length()).trim();
				break;
			}
		}
		if (body.isEmpty()) {
			return value;
		}
		String[] parts = body.split("·");
		if (parts.length >= 2) {
			String first = parts[0].trim();
			String second = parts[1].trim();
			body = "炫彩".equals(first) ? second : first + second;
		}
		String formatted = formatFinishToken(body);
		return formatted == null ? value : formatted;
	}

	/**
	 * Case insensitive lookup for assembled lines: the server capitalises the first word of a wrapped
	 * line ("... across any" + "Category"), so the exact concatenation misses an entry that was written
	 * from the lower case form.
	 */
	private static String lookupLoose(String key) {
		String direct = dict(key);
		if (direct != null) {
			return direct;
		}
		String lower = key.toLowerCase(Locale.ROOT);
		if (TOOLTIP_CONTEXT.get()) {
			String tooltip = LOWER_TOOLTIP.get(lower);
			if (tooltip != null) {
				return tooltip;
			}
		}
		return LOWER.get(lower);
	}

	private static void ensureLoaded() {
		if (!loaded) {
			reload();
		}
	}

	/** Rewrites a component (and its siblings) through the dictionary; harvests what it saw. */
	/** 所有组件翻译的统一出口：结果再清一遍中英混杂残留（to/the/of…）。 */
	public static Component translate(Component input) {
		if (input != null && (PackText.menuLabel(input) || OriginalLabels.keep(input.getString()))) return input;
		Component out = translate0(input);
		if (out == null || out == input || keepTranslationOrId(out.getString())) {
			return out;
		}
		return scrubComponent(out);
	}

	/** 递归清理组件里的孤立英文虚词（只动含汉字且夹英文字母的叶子）。 */
	private static Component scrubComponent(Component component) {
		if (component == null) {
			return null;
		}
		if (!(component.getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents plain)) {
			return component;
		}
		String raw = plain.text();
		String fixed = scrubLeftoverEnglish(raw);
		boolean changed = fixed != null && !fixed.equals(raw);
		if (!changed && component.getSiblings().isEmpty()) {
			return component;
		}
		// 永远构造新组件，绝不改动原组件的 sibling 列表（否则会 ConcurrentModificationException）。
		net.minecraft.network.chat.MutableComponent out =
			net.minecraft.network.chat.Component.literal(changed ? fixed : raw).setStyle(component.getStyle());
		for (Component sibling : component.getSiblings()) {
			out.append(scrubComponent(sibling));
		}
		return out;
	}

	/**
	 * OR-Bit 只切文字叶子，绝不把整行压成一个 literal：
	 * 服务端常把 OR 画成独立字形组件，压平会丢 OR，也会把图标染色。
	 */
	private static Component translateOrBitLeaves(Component input) {
		java.util.List<Component> flat = input.toFlatList();
		if (flat.isEmpty()) {
			return input;
		}
		MutableComponent out = Component.empty();
		boolean changed = false;
		for (Component leaf : flat) {
			String text = leaf.getString();
			String zh = translateTextPreservingOrBit(text);
			changed |= !zh.equals(text);
			out.append(Component.literal(zh).setStyle(leaf.getStyle()));
		}
		return changed ? out : input;
	}

	private static Component translate0(Component input) {
		if (input == null) return null;
		String whole = input.getString();
		if (keepTranslationOrId(whole)) {
			return input;
		}
		// The 0R-Bit NPC's own name is an OR-Bit variant. Its avatar dialogue blocks are
		// ordinary text and must reach translateDialogBlock; only non-dialogue text with
		// OR-Bit goes through the leaf-wise guard.
		boolean npcDialog = isNpcDialogueBlock(whole);
		boolean stockLine = containsStockLine(whole)
			|| isEditionLine(whole)
			|| isPetUseLine(whole)
			|| otherFormulaTranslation(whole) != null;
		if (!npcDialog && hasOrBitVariant(whole)) {
			return translateOrBitLeaves(input);
		}
		// 服务端自绘界面/页签/按钮是一整串贴图字形，靠负步进字形排版。
		// 任何组件级翻译（包括 LF）都不能碰这类串，否则字形 advance/ascent 改变，
		// 后面的按钮和滚动条会整体漂移。必须先于 LF 组件翻译拦截。
		// NPC dialogue blocks are built from avatar/speech-bubble sprites on every row.
		// They are text conversations, not a bitmap-drawn panel: the generic sprite guard
		// must not drop them on the floor (tooMuchSpriteArt sees a 5-glyph avatar run).
		if (hasGlyphCode(whole) || (!npcDialog && tooMuchSpriteArt(whole))
				|| spriteDominated(whole)) {
			return input;
		}
		// Avatar dialogue blocks are owned by translateDialogBlock: it must preserve the
		// avatar/name rows and may use a dedicated LF fallback for the body. Letting the
		// generic component pipeline run first would swallow the block before that path.
		if (!npcDialog && !stockLine && com.orqol.lingua.LinguaPort.ready()) {
			Component lfComponent = com.orqol.lingua.LinguaPort.translateDisplayComponent(input);
			if (lfComponent != null) {
				return lfComponent;
			}
		}
		if (hasKeyHintGlyphs(whole)) {
			String translatedHint = translateText(whole);
			if (translatedHint != null && !translatedHint.equals(whole) && containsCjk(translatedHint)) {
				return keyHintLine(input, translatedHint);
			}
			return input;
		}
		// tooltip 这类走组件级翻译的文本：整串没有词典译文时，再试整行句式
		// （"Buy X for Y"、"- Left-Click to Buy" 等），命中则保留原样式替换。
		if (!safeMode() && !rawMode()) {
			try {
				String raw = whole;
				// 含服务端私有区字形（金币/键位图标）的行不要整行重建：那会把图标字换成别的字形
				// （实测 OR 币图标变成企鹅）。这类行交给逐段词典翻译，图标段原样保留。
				// 含私有区图标（金币/键位）或控制字符的整串不重建：重建会把图标画成别的字形（企鹅）。
				Component iconDash = translateIconDashLine(input, raw);
				if (iconDash != null) {
					return iconDash;
				}
				String patterned = (hasGlyphCode(raw) || hasIconGlyph(raw)) ? null : patternTranslate(raw);
				if (patterned != null && !patterned.equals(raw)) {
					return literalWith(patterned, textLeafStyle(input));
				}
			} catch (Throwable ignored) {
			}
		}
		boolean harvest;
		if (forced) {
			harvest = false;
		} else {
			OrqolConfig config = OrqolConfig.get();
			if (disabledByError || !config.langEnabled) {
				return input;
			}
			harvest = false;
		}
		if (looksLikePlayerName(whole) || PROTECTED.get().contains(whole)) {
			return input;
		}
		if (rawMode() || safeMode()) {
			return input;
		}
		try {
			ensureLoaded();
			if (DICTIONARY.isEmpty()) {
				return input;
			}
			// OR 的 NPC 对话块：整串带着每行行首的头像字形与服务端硬换行一起下发。逐行翻译
			// 会把一句话切成三段（每段后面还跟着一个头像字形），所以整块替换成"头像行 + 名字行
			// + 整段中文"，让客户端自己按聊天框宽度折行。
			if (startsWithSpriteGlyph(whole) && (whole.indexOf('\n') >= 0 || hasSpriteRun(whole))) {
				Component translated = translateDialogBlock(input);
				if (translated != null) {
					return translated;
				}
				probeDialog(whole);
			}
			return rebuild(input);
		} catch (Throwable t) {
			disabledByError = true;
			OrQol.LOGGER.warn("[ORQoL] 汉化失败，已禁用", t);
			return input;
		}
	}

	/**
	 * Whole line translation that keeps what the server decorates its text with: a private use icon
	 * glyph in front of / behind achievement names ("Green Thumb \ue003") and a "&bull; Rewards:" tail on
	 * description lines. Without this, every decorated line misses the dictionary by those few extra
	 * characters - which is why achievement names stayed English long after they were translated.
	 */
	public static String translateDecorated(String text) {
		String out = decorateCore(text);
		return out.equals(text) ? text : translateInlineLabels(out);
	}

	/** "Rubies: 678,176  Discord: we1guo" - more than one label can share a line. */
	/** Words the server draws as sprite banners; translating them replaces the banner font. */
	private static final java.util.Set<String> SPRITE_BANNER_WORDS = java.util.Set.of(
		"PAINTABLE", "FRAGMENT", "COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");

	private static final String[][] INLINE_LABELS = {
		{"Seller: ", "卖家："},
		{"Discord: ", "Discord："},
		{"Rubies: ", "红宝石："},
		{"Time left: ", "剩余时间："},
		{"Role: ", "身份："},
		{"Bids: ", "竞拍："},
		{"Bid: ", "出价："},
		{"Price: ", "价格："},
	};

	private static String translateInlineLabels(String text) {
		if (hasGlyphCode(text)) {
			return text;
		}
		String out = text;
		for (String[] label : INLINE_LABELS) {
			out = out.replace(" " + label[0], " " + label[1]);
		}
		return out;
	}

	private static String decorateCore(String text) {
		if (text != null && text.contains("Rewards")) {
			return text;
		}
		String direct = dict(text);
		if (direct != null) {
			return restoreIcons(text, direct);
		}
		int start = 0;
		while (start < text.length() && isIconChar(text.charAt(start))) {
			start++;
		}
		int end = text.length();
		while (end > start && isIconChar(text.charAt(end - 1))) {
			end--;
		}
		String prefix = text.substring(0, start);
		String suffix = text.substring(end);
		String raw = text.substring(start, end);
		boolean leadingSpace = !raw.isEmpty() && Character.isWhitespace(raw.charAt(0));
		boolean trailingSpace = !raw.isEmpty() && Character.isWhitespace(raw.charAt(raw.length() - 1));
		String body = raw.trim();
		if (SPRITE_BANNER_WORDS.contains(body)) {
			// 这些是服务器贴图字体画出来的大字横幅（品质/类型标签），翻成中文会换成等宽 CJK 字体，
			// 横幅贴图直接消失，所以整行原样保留。
			return text;
		}
		if (spriteRun(prefix) >= 2 || spriteRun(suffix) >= 2) {
			// 行首/行尾是一长串连续字形 = 这一行是**一块画**（catalog 面板：面板、页签、滚动条、
			// 分类标题都在同一条字符串里，"\uffd0\ue000…\ue020Functional Blocks\ueff6…\ue021\ue008\ue009"）。
			// 服务端用 U+E001..U+E021 这些负/正步进的空格字形按**英文**字宽把后面的字形摆到位，
			// 标题换成 CJK 字体后步进和 ascent 都变了：标题后的滚动按钮整体漂移，标题本身被抬高
			// 压到页签上。这种偏差补不回来，所以整行保持原样（代价：分类标题为英文）。
			// 只有一个图标前缀的提示行（"\ue100 Left-click to visit Realm"）不受影响，照常翻译。
			return text;
		}
		if (tooMuchSpriteArt(body)) {
			// A line built out of sprite runs is a picture, not a sentence: translating the words inside
			// it changes the advance of the run and pushes the rest of the panel out of place.
			//
			// 目录页正是这样一段“画”：面板、页签、滚动条和分类标题在同一条字符序列里，
			// "\uffd0\ue000…\ue020Functional Blocks\ueff6…\ue021\ue008\ue009"。以前这里做过一个
			// “只换尾部标题文字”的例外，结果标题换成 CJK 字体后
			//   1) 步进不同 —— 标题后面的 \ue021\ue008\ue009（滚动按钮那一段）整体漂移；
			//   2) ascent 不同 —— 标题被抬高约 30 单位，压到页签图标上。
			// 这两种偏差都补不回来（服务端那串微调字形是按英文字宽算的），所以整行保持原样：
			// 面板与关掉汉化时逐像素一致，代价只是分类标题为英文。
			return text;
		}
		// Item tooltips occasionally carry the item id after the text ("... minecraft:paper"): ours,
		// not the server's, so drop it before matching.
		int resourceId = body.indexOf(" minecraft:");
		if (resourceId > 0) {
			body = body.substring(0, resourceId).trim();
		}
		if (body.isEmpty()) {
			return text;
		}
		String reward = "";
		int marker = body.indexOf(REWARD_MARKER);
		if (marker >= 0) {
			reward = " • 奖励：" + body.substring(marker + REWARD_MARKER.length()).trim();
			body = body.substring(0, marker).trim();
		}
		String hit = dict(body);
		if (hit == null) {
			hit = lookupLoose(body);
		}
		String gap = reward.isEmpty() && trailingSpace ? " " : "";
		if (hit == null) {
			// "Achieve a 15 Day Streak by completing the tasks that Badger gives you • Completed:
			// 1 year and 2 months ago": sentence head plus a state tail, both translatable on their own.
			int separator = body.lastIndexOf(" • ");
			if (separator > 0) {
				String head = body.substring(0, separator).trim();
				String tail = body.substring(separator + 3).trim();
				String headZh = dict(head);
				if (headZh == null) {
					headZh = lookupLoose(head);
				}
				String tailZh = translateSegments("• " + tail);
				if (headZh != null && tailZh != null) {
					return prefix + (leadingSpace ? " " : "") + headZh + " " + tailZh + gap + reward + suffix;
				}
			}
			// Filter labels are bullet separated words ("• Blocks • Furniture", "• Ending soon"): their
			// combinations are endless, but every segment on its own is a known word.
			String segments = translateSegments(body);
			if (segments != null) {
				return prefix + (leadingSpace ? " " : "") + segments + gap + reward + suffix;
			}
			String prefixed = translateByPrefix(body);
			if (prefixed != null) {
				return prefix + (leadingSpace ? " " : "") + prefixed + gap + reward + suffix;
			}
			return text;
		}
		return prefix + (leadingSpace ? " " : "") + hit + gap + reward + suffix;
	}

	/** "Angelfish (1/27)" -> {"Angelfish", "1/27"}；不是计数后缀时返回 {@code null}。 */
	private static String[] splitCounter(String text) {
		int open = text.lastIndexOf(" (");
		if (open <= 0 || !text.endsWith(")")) {
			return null;
		}
		String inner = text.substring(open + 2, text.length() - 1);
		int slash = inner.indexOf('/');
		if (slash <= 0 || slash != inner.lastIndexOf('/')) {
			return null;
		}
		String left = inner.substring(0, slash);
		String right = inner.substring(slash + 1);
		if (left.isEmpty() || right.isEmpty()
			|| !left.chars().allMatch(Character::isDigit)
			|| !right.chars().allMatch(Character::isDigit)) {
			return null;
		}
		return new String[] { text.substring(0, open).trim(), inner };
	}

	/**
	 * 尾部文字段的翻译：整段、"标签：内容"以及带计数后缀（"Angelfish (1/27)"）都试一次。
	 */
	private static String translateTail(String tail) {
		String body = tail;
		int resourceId = body.indexOf(" minecraft:");
		if (resourceId > 0) {
			body = body.substring(0, resourceId).trim();
		}
		String hit = dict(body);
		if (hit == null) {
			hit = lookupLoose(body);
		}
		if (hit != null) {
			return hit;
		}
		hit = translateByPrefix(body);
		if (hit != null) {
			return hit;
		}
		String[] counted = splitCounter(body);
		if (counted != null) {
			String name = dict(counted[0]);
			if (name == null) {
				name = lookupLoose(counted[0]);
			}
			if (name != null) {
				return name + " (" + counted[1] + ")";
			}
		}
		return null;
	}

	/** Translates a "• A • B" label segment by segment; {@code null} when any segment is unknown. */
	private static String translateSegments(String body) {
		if (!body.startsWith("• ")) {
			return null;
		}
		StringBuilder out = new StringBuilder();
		for (String raw : body.split(" • ")) {
			String part = raw.trim();
			if (part.startsWith("•")) {
				part = part.substring(1).trim();
			}
			String translated = part.isEmpty() ? "" : dict(part);
			if (translated == null && !part.isEmpty()) {
				translated = translateLoose(part);
			}
			if (translated == null && !part.isEmpty()) {
				translated = translateCounter(part);
			}
			if (translated == null) {
				return null;
			}
			if (out.length() > 0 && !translated.isEmpty()) {
				out.append(" • ");
			}
			out.append(translated);
		}
		if (out.length() == 0) {
			return null;
		}
		return "• " + out;
	}

	private static String translateLoose(String part) {
		return lookupLoose(part);
	}

	/** "Completed: 10/71", "Last Online: 1 year ago" -> "已完成：10/71", "上次在线：1 年前". */
	private static String translateCounter(String part) {
		int colon = part.indexOf(": ");
		if (colon <= 0) {
			return null;
		}
		String label = dict(part.substring(0, colon));
		if (label == null) {
			label = lookupLoose(part.substring(0, colon));
		}
		if (label == null) {
			return null;
		}
		String rest = part.substring(colon + 2).trim();
		boolean ago = rest.endsWith(" ago");
		String duration = translateDuration(ago ? rest.substring(0, rest.length() - 4) : rest);
		if (duration != null) {
			return label + "：" + duration + (ago ? "前" : "");
		}
		return label + "：" + rest;
	}

	/** "Playtime: 12 days" style labels that carry numbers, so an exact entry can never match. */
	private static final String[][] PREFIX_LABELS = {
		{"Playtime: ", "游戏时长："},
		{"Streak Highscore: ", "连续记录最高分："},
		{"Streak: ", "连续记录："},
		{"Join date: ", "加入日期："},
		{"Created: ", "创建于："},
		{"Progress: ", "进度："},
		{"Players: ", "玩家："},
		{"Rewards: ", "奖励："},
		{"Enchant Slots: ", "附魔槽："},
		{"Size: ", "尺寸："},
		{"Price: ", "价格："},
		{"Seller: ", "卖家："},
		{"Rubies: ", "红宝石："},
		{"Time left: ", "剩余时间："},
		{"Role: ", "身份："},
		{"Bid: ", "出价："},
		{"Bids: ", "竞拍："},
		{"Last Online: ", "上次在线："},
		{"Completed: ", "已完成："},
		{"In Progress: ", "进行中："},
		{"Unlocked: ", "已解锁："},
		{"Rewards Earned: ", "已获奖励："},
		{"Discord: ", "Discord："},
		{"Recipes: ", "配方："},
		{"Uses: ", "用途："},
		{"Next Reset: ", "下次重置："},
		{"Next Cycle: ", "下次轮换："},
		{"Next available: ", "下次可用："},
		{"Unavailable In: ", "可用倒计时："},
		{"Joined: ", "加入于："},
		{"Badger Crate: ", "獾宝箱："},
		{"Balloon Upgrade: ", "气球升级："},
	};

	private static String translateByPrefix(String body) {
		for (String[] label : PREFIX_LABELS) {
			if (!body.startsWith(label[0])) {
				continue;
			}
			String rest = body.substring(label[0].length());
			// "Created: 4 years and 11 months ago"：ago 属于时长的一部分，算完再补“前”。
			if (rest.endsWith(" ago")) {
				String duration = translateDuration(rest.substring(0, rest.length() - 4));
				if (duration != null) {
					return label[1] + duration + "前";
				}
			}
			String duration = translateDuration(rest);
			if (duration != null) {
				return label[1] + duration;
			}
			// 标签后面跟的可能是名词而不是时长（"Recipes: Channeling Rod"），名词自己也是条目。
			String noun = lookupLoose(rest.trim());
			if (noun != null) {
				return label[1] + noun;
			}
			return label[1] + rest;
		}
		return null;
	}

	/**
	 * "15 days and 21 hours" -> "15 天 21 小时", or {@code null} when the tail is not a plain duration
	 * (then the caller keeps the original text).
	 */
	static String translateDuration(String text) {
		String body = text.trim().replace(" and ", " ");
		if (body.isEmpty()) {
			return null;
		}
		StringBuilder out = new StringBuilder();
		for (String token : body.split(" ")) {
			if (token.isEmpty()) {
				continue;
			}
			if (token.chars().allMatch(Character::isDigit)) {
				if (out.length() > 0) {
					out.append(' ');
				}
				out.append(token);
				continue;
			}
			String unit = switch (token) {
				case "year", "years" -> "年";
				case "month", "months" -> "个月";
				case "day", "days" -> "天";
				case "hour", "hours" -> "小时";
				case "minute", "minutes" -> "分钟";
				case "second", "seconds" -> "秒";
				case "ago" -> "前";
				default -> null;
			};
			if (unit == null) {
				return null;
			}
			out.append(' ').append(unit);
		}
		return out.toString();
	}

	private static final String REWARD_MARKER = " • Rewards: ";

	/**
	 * Puts the icon glyphs back on a translation.
	 *
	 * <p>The dictionary stores plain text, so an entry that covered a whole line also dropped the key
	 * hint icon in front of it ("\uE100 Left-click to visit Realm" was stored as "左键访问领域"). The
	 * line is drawn without that icon unless the glyph is put back where the server had it.
	 */
	private static String restoreIcons(String source, String translation) {
		if (source == null || translation == null || source.isEmpty()) {
			return translation;
		}
		int sourceStart = 0;
		while (sourceStart < source.length() && isIconChar(source.charAt(sourceStart))) {
			sourceStart++;
		}
		int sourceEnd = source.length();
		while (sourceEnd > sourceStart && isIconChar(source.charAt(sourceEnd - 1))) {
			sourceEnd--;
		}
		String prefix = source.substring(0, sourceStart);
		String suffix = source.substring(sourceEnd);
		if (prefix.isEmpty() && suffix.isEmpty()) {
			return translation;
		}
		String out = translation;
		if (!prefix.isEmpty() && out.indexOf(prefix.charAt(0)) < 0) {
			out = prefix + out;
		}
		if (!suffix.isEmpty() && out.indexOf(suffix.charAt(0)) < 0) {
			out = out + suffix;
		}
		return out;
	}

	/** True when the line carries sprite icons; such a line is an action row, never wrapped prose. */
	private static boolean hasIconGlyph(String text) {
		if (text == null) {
			return false;
		}
		for (int index = 0; index < text.length(); index++) {
			if (isIconChar(text.charAt(index))) {
				return true;
			}
		}
		return false;
	}

	/** 图标码位对应的服务器字体（dump 证据：U+E009 金币在 minecraft:tooltips/icon）。 */
	private static Style styleForIcon(char c, Style base) {
		if (c >= '\uE100' && c <= '\uE2FF') {
			return base.withFont(new FontDescription.Resource(
				Identifier.fromNamespaceAndPath("minecraft", "tooltips/keybind")));
		}
		if (c >= '\uE000' && c <= '\uE0FF') {
			return base.withFont(new FontDescription.Resource(
				Identifier.fromNamespaceAndPath("minecraft", "tooltips/icon")));
		}
		return base;
	}

	/** 译文里夹着私有区图标时按码位切段：文字段套中文样式，图标段换回自己的服务器字体。 */
	private static void appendWithIcons(MutableComponent out, String translated, Style base) {
		int start = 0;
		boolean icon = false;
		for (int i = 0; i <= translated.length(); i++) {
			boolean atIcon = i < translated.length() && isIconChar(translated.charAt(i));
			if (i == translated.length() || atIcon != icon) {
				if (i > start) {
					String piece = translated.substring(start, i);
					Style pieceStyle = icon ? styleForIcon(piece.charAt(0), base) : base;
					out.append(Component.literal(piece).withStyle(pieceStyle));
				}
				start = i;
				icon = atIcon;
			}
		}
	}

	private static boolean isIconChar(char c) {
		if (c >= '\uE000' && c <= '\uF8FF') {
			return true;
		}
		// The panel art starts with U+FFD0: it looks like a fullwidth character but is a sprite code
		// (the navigator/menu panels are "\uFFD0\uE000\uE001..."). Left out of this test, that glyph
		// ended up in the CJK run when a panel line's label was translated - which draws it with a font
		// that has no such glyph, so the whole row shifted.
		if (c == '\uFFD0') {
			return true;
		}
		// The server's icon font reuses the Yi, Saurashtra and Hangul blocks for its sprites: an
		// achievement or cosmetic name is drawn as "ꑲ Blitz Axe Skin", chat as "ꐄ name: text".
		return (c >= '\uA000' && c <= '\uA4CF') || (c >= '\uA880' && c <= '\uA8DF')
			|| (c >= '\uAC00' && c <= '\uD7AF');
	}

	/**
	 * True when the line is built from raw control characters, which the server uses as font art.
	 *
	 * <p>Its menus are a sequence like {@code "\u0010\u0011"}: U+0010 is a 256 pixel tall bitmap page
	 * (the whole button picture) and U+0011 is a negative advance that walks the cursor back, so the
	 * next glyph is drawn on top of it. That is a picture made of glyphs, not words - translating even
	 * one character of such a line deletes part of the interface. Real text never carries raw control
	 * characters, so this is a safe test.
	 */
	private static boolean hasGlyphCode(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c < 0x20 && c != '\n' && c != '\t') {
				return true;
			}
		}
		return false;
	}

	/** True when the text still carries a sprite glyph after its decorated edges were stripped. */
	private static boolean containsSprite(String text) {
		for (int i = 0; i < text.length(); i++) {
			if (isIconChar(text.charAt(i))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * True when the line is mostly font art rather than words.
	 *
	 * <p>A single decorative icon inside a sentence is harmless ("• Rewards: 200 [coin] 50"), but a line
	 * built out of runs of sprite glyphs is a picture the server positions by glyph advance ("icon icon
	 * 领域名 icon time"): replacing words in it changes the advance of the run and pushes the rest of the
	 * panel out of place. Such lines are left exactly as sent.
	 */
	/** 最长的一段连续字形（贴图字形）长度。用来区分"一个图标前缀"和"一整块面板画"。 */
	private static int spriteRun(String text) {
		int longest = 0;
		int run = 0;
		for (int i = 0; i < text.length(); i++) {
			if (isIconChar(text.charAt(i))) {
				run++;
				longest = Math.max(longest, run);
			} else {
				run = 0;
			}
		}
		return longest;
	}

	private static boolean tooMuchSpriteArt(String text) {
		int sprites = 0;
		int longestRun = 0;
		int run = 0;
		for (int i = 0; i < text.length(); i++) {
			if (isIconChar(text.charAt(i))) {
				sprites++;
				run++;
				longestRun = Math.max(longestRun, run);
			} else {
				run = 0;
			}
		}
		return longestRun >= 2 || sprites * 4 >= text.length();
	}


	/** {@code /orqol safe on} 时所有翻译入口都直接放行。 */
	public static boolean safeMode() {
		try {
			return OrqolConfig.get().safeMode;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Style that draws CJK: the same font the component path switches to. */
	public static Style cjkStyle() {
		return Style.EMPTY.withFont(CJK_FONT);
	}

	/**
	 * 把一个已经翻好的字符串变成可绘制的 Component：精灵字形（私有区贴图）钉在原版字体上，
	 * 只有真正的文字用 orqol:cjk。少了这一步，String / 序列绘制重画时会把「下一页」箭头之类
	 * 的贴图字形一起塞进 CJK 字体，图标就画不出来或者错位。
	 */
	public static Component cjkComponent(String text) {
		if (text == null || text.isEmpty()) {
			return Component.literal("");
		}
		MutableComponent out = Component.empty();
		int index = 0;
		while (index < text.length()) {
			boolean glyph = isIconChar(text.charAt(index));
			int end = index;
			while (end < text.length() && isIconChar(text.charAt(end)) == glyph) {
				end++;
			}
			String run = text.substring(index, end);
			out.append(Component.literal(run).withStyle(
				Style.EMPTY.withFont(glyph ? VANILLA_FONT : CJK_FONT)));
			index = end;
		}
		return out;
	}

	/**
	 * 容器界面专用重画组件：除换中文字体，还要**沿用原 run 的样式**（颜色、粗体、斜体），
	 * 并把 ASCII（数字、百分号、标点）留在原版字体上。
	 *
	 * <p>两条都是实测出来的：只传调用点的 color 会丢掉服务端逐段设置的颜色（文字发灰）；
	 * 中文字体是等宽 16px，拿它画「0.55%」会被拉成一格一格的。
	 */
	public static Component cjkComponent(String text, Style base) {
		if (text == null || text.isEmpty()) {
			return Component.literal("");
		}
		Style clean = (base == null ? Style.EMPTY : base).withInsertion(null);
		MutableComponent out = Component.empty();
		int index = 0;
		while (index < text.length()) {
			int cp = text.codePointAt(index);
			boolean cjk = needsCjkFont(cp);
			int end = index + Character.charCount(cp);
			while (end < text.length()) {
				int next = text.codePointAt(end);
				if (needsCjkFont(next) != cjk) {
					break;
				}
				end += Character.charCount(next);
			}
			out.append(Component.literal(text.substring(index, end))
				.withStyle(clean.withFont(cjk ? CJK_FONT : VANILLA_FONT)));
			index = end;
		}
		return out;
	}

	/** 只有 CJK 区、假名、全角标点需要 orqol:cjk；ASCII 与图标字形都走原版字体。 */
	private static boolean needsCjkFont(int cp) {
		return cp >= 0x2E80 && cp <= 0x9FFF
			|| cp >= 0xF900 && cp <= 0xFAFF
			|| cp >= 0xFF00 && cp <= 0xFFEF;
	}

	/**
	 * 把一行拆成「贴图字形段 / 文字段」交替的片段。
	 *
	 * <p>重画时必须分段画：文字段用 orqol:cjk，贴图字形段用**调用方传进来的 Font**（服务端自己的字体），
	 * 不能在 style 上写字体——写了就等于把服务端的字形换成默认字体里的同名码位，成就奖励里的心形/
	 * 金币/钻石图标就会变成整块面板贴图。
	 */
	public static java.util.List<String> splitRuns(String text) {
		java.util.List<String> out = new java.util.ArrayList<>();
		if (text == null || text.isEmpty()) {
			return out;
		}
		int index = 0;
		while (index < text.length()) {
			boolean glyph = isIconChar(text.charAt(index));
			int end = index;
			while (end < text.length() && isIconChar(text.charAt(end)) == glyph) {
				end++;
			}
			out.add(text.substring(index, end));
			index = end;
		}
		return out;
	}

	/**
	 * 带图标/稀有度横幅的行（tooltip 首行就是「横幅 + 名字」）：整串匹配不到词典时，
	 * 按字形段切开，**只翻译文字段**，字形段原样保留后拼回。
	 */
	public static String translateRuns(String text) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		if (failedInput("translateRuns", text)) return text;
		try {
			return translateRuns0(text);
		} catch (Throwable t) {
			brokenOnce("translateRuns", text, t);
			return text;
		}
	}

	private static String translateRuns0(String text) {
		java.util.List<String> runs = splitRuns(text);
		if (runs.size() <= 1) {
			return text;
		}
		StringBuilder out = new StringBuilder(text.length() + 16);
		boolean changed = false;
		for (String run : runs) {
			if (isSpriteRun(run)) {
				out.append(run);
				continue;
			}
			String piece = patternTranslate(run);
			if (piece == null) {
				piece = translateText(run);
			}
			if (piece != null && !piece.equals(run)) {
				changed = true;
				out.append(piece);
			} else {
				out.append(run);
			}
		}
		return changed ? out.toString() : text;
	}

	/** 单个片段是不是贴图字形段。 */
	public static boolean isSpriteRun(String run) {
		return run != null && !run.isEmpty() && isIconChar(run.charAt(0));
	}

	/** True when the text contains any CJK character (used by the String draw hook). */
	public static boolean hasCjk(String text) {
		return containsCjk(text);
	}

	/**
	 * 按英文宽度排版的文本（容器标题等）：原样保留，绝不翻译。
	 *
	 * <p>起源领域的宝箱/商店界面用标题文本宽度决定面板与图标的坐标，标题一旦变长变短，
	 * 整个界面的绘制就会错位（表现为标题重影、按钮/格子偏移）。这些文本在打开界面时登记进来，
	 * 绘制接缝也会跳过翻译。
	 */
	private static final java.util.Set<String> LAYOUT_LOCKED =
		java.util.concurrent.ConcurrentHashMap.newKeySet();

	public static void lockLayoutText(net.minecraft.network.chat.Component text) {
		if (text != null && LAYOUT_LOCKED.size() < 512) {
			String raw = text.getString();
			if (!raw.isEmpty()) {
				LAYOUT_LOCKED.add(raw);
				// 服务端标题常带首尾空格/图标字形，锁原文会漏；连同「去图标去空白」的形式一起锁。
				String key = lockKey(raw);
				if (!key.isEmpty()) {
					LAYOUT_LOCKED.add(key);
				}
				if (!com.orqol.BuildInfo.release() && lockLogBudget > 0) {
					lockLogBudget--;
					com.orqol.OrQol.LOGGER.info("[ORQoL] 锁定排版文本: \"{}\"（去装饰后 \"{}\"）", raw, key);
				}
			}
		}
	}

	private static int lockLogBudget = 40;

	/** 锁表比较用的键：去掉首尾图标字形与控制空白，压掉内部连续空格。 */
	private static String lockKey(String text) {
		if (text == null) {
			return "";
		}
		int start = 0;
		int end = text.length();
		while (start < end && (isIconChar(text.charAt(start)) || Character.isWhitespace(text.charAt(start)))) {
			start++;
		}
		while (end > start && (isIconChar(text.charAt(end - 1)) || Character.isWhitespace(text.charAt(end - 1)))) {
			end--;
		}
		return text.substring(start, end).replaceAll("\\s+", " ");
	}

	// ---- 界面标题带：容器界面顶部（标题/头部那一片）一律保持英文 ----

	/**
	 * 绘制透传：标题带回滚时用。打开期间所有翻译接口直接返回原文，
	 * 避免「重画原文」又被自己翻译一遍。
	 */
	private static final ThreadLocal<Boolean> DRAW_PASSTHROUGH = ThreadLocal.withInitial(() -> false);

	/**
	 * 最近一次「绘制前把 Component 换成译文」的原文。
	 *
	 * <p>26.3 的界面文字是在方法入口先把实参换成译文再画（{@code @ModifyVariable}），
	 * 轮到这个 mixin 的 HEAD 注入时原文已经不在参数里了。标题带要把这一行还原成英文，
	 * 只能靠这个「原文/译文」对取回原文。
	 */
	private static final ThreadLocal<Component[]> LAST_DRAW_SWAP = new ThreadLocal<>();

	/** 正在画 tooltip：tooltip 可能出现在标题带里，不能当成标题处理。 */
	private static final ThreadLocal<Boolean> TOOLTIP_DRAW = ThreadLocal.withInitial(() -> false);

	public static void beginDrawPassthrough() {
		DRAW_PASSTHROUGH.set(true);
	}

	public static void endDrawPassthrough() {
		DRAW_PASSTHROUGH.set(false);
	}

	public static boolean drawPassthrough() {
		return DRAW_PASSTHROUGH.get();
	}

	public static void beginTooltipDraw() {
		TOOLTIP_DRAW.set(true);
	}

	public static void endTooltipDraw() {
		TOOLTIP_DRAW.set(false);
	}

	public static void rememberDrawSwap(Component original, Component translated) {
		if (original != null && translated != null && original != translated) {
			LAST_DRAW_SWAP.set(new Component[] { original, translated });
		}
	}

	/** 取回被 {@link #rememberDrawSwap} 记录下来的原文（对象身份必须一致）。 */
	public static Component swappedOriginal(Component translated) {
		Component[] pair = LAST_DRAW_SWAP.get();
		if (pair != null && pair[1] == translated) {
			return pair[0];
		}
		return null;
	}

	/**
	 * 这一行是不是画在容器界面的「标题带」里：GUI 面板顶边以上，或者标题那一行。
	 *
	 * <p>起源领域的购买/宝箱界面用标题文本的宽度定位面板与图标，标题或头部一翻成中文，
	 * 整块界面就会错位（标题重影、按钮偏移）。这条规则比逐个字符串登记可靠：不管标题是
	 * 原版 {@code title}、服务端自己拼的头部，还是带图标字形的变体，只要画在标题带里就不翻。
	 * tooltip 会临时豁免（tooltip 可能悬在标题带上方）。
	 */
	public static boolean inTitleBand(int y) {
		if (DRAW_PASSTHROUGH.get() || TOOLTIP_DRAW.get()) {
			return false;
		}
		try {
			net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
			if (minecraft == null || minecraft.gui == null) {
				return false;
			}
			net.minecraft.client.gui.screens.Screen screen = minecraft.gui.screen();
			if (!(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container)) {
				return false;
			}
			int top = container.topPos;
			int title = container.titleLabelY;
			boolean blocked = y < top || (y >= title - 2 && y <= title + 10);
			if (blocked && !com.orqol.BuildInfo.release()) {
				if (screen != lastTitleBandScreen) {
					lastTitleBandScreen = screen;
					titleBandLogBudget = 20;
				}
				if (titleBandLogBudget > 0) {
					titleBandLogBudget--;
					com.orqol.OrQol.LOGGER.info("[ORQoL] 标题带保持英文 y={} 面板顶边={} 标题行={} 界面={}",
						y, top, title, screen.getClass().getSimpleName());
				}
			}
			return blocked;
		} catch (Throwable t) {
			return false;
		}
	}

	private static Object lastTitleBandScreen;
	private static int titleBandLogBudget;

	/** 绘制层叠加词典：排版用英文，屏幕上是中文（见 zh_overlay.json）。 */
	private static volatile java.util.Map<String, String> OVERLAY_DICTIONARY;

	private static synchronized void ensureOverlay() {
		if (OVERLAY_DICTIONARY != null) {
			return;
		}
		java.util.Map<String, String> map = new java.util.HashMap<>();
		try (java.io.InputStream in = Lang.class.getResourceAsStream(
				"/assets/orqol/lang/zh_overlay.json")) {
			if (in != null) {
				com.google.gson.JsonObject root = com.google.gson.JsonParser.parseReader(
					new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8))
					.getAsJsonObject();
				for (String key : root.keySet()) {
					map.put(key, root.get(key).getAsString());
				}
			}
		} catch (Throwable t) {
			com.orqol.OrQol.LOGGER.warn("[ORQoL] 叠加词典读取失败：{}", t.toString());
		}
		OVERLAY_DICTIONARY = map;
	}

	/**
	 * 绘制层叠加用译文：返回非 null 表示「用这句中文顶替原英文的绘制」，但**不改变排版宽度**。
	 *
	 * <p>用于起源领域按英文宽度排版的界面（宝箱标题、Finish Chance 标签等）：容器自身的文本保持
	 * 英文，GPU 绘制时才换成中文，位置与宽度都由英文决定，所以不会错位。
	 */
	/**
	 * 多行文本（自定义面板的说明框）：先按整段翻译，整段没有译文时**逐行**翻译。
	 *
	 * <p>起源领域把这些说明框作为**一个含 {@code \n} 的 Component** 下发，词典里存的是单行文本，
	 * 所以整段永远匹配不上，界面里就一直是英文。逐行翻译后再拼回，换行位置不变。
	 */
	/**
	 * 世界空间浮空字（text_display）：先用普通词典，再试整行句式，都未命中则原样返回。
	 *
	 * <p>服务端这些行常是「句式的可变量」（如 {@code 15% off the full outfit}、
	 * {@code Click to Purchase}），只查词典永远不命中；另外必须**保留原样式**，否则会丢掉
	 * 服务端设置的蓝色等颜色。
	 */
	/**
	 * 总开关：汉化关掉（{@code langEnabled=false}）、安全模式、原文模式或翻译层已出错时，
	 * **所有**翻译入口都必须直接放行原文——包括 ActiveText / 绘制接缝这些绕开 translate() 的通道。
	 */
	/** 译文里夹带的孤立英文虚词（to/the/of…）一律抹掉，避免中英混杂。 */
	private static final java.util.regex.Pattern LEFTOVER_EN = java.util.regex.Pattern.compile(
		"(?i)\\s*\\b(to|the|of|for|in|on|at|and|or|with|by|from|as|is|are|be)\\b\\s*");

	public static String scrubLeftoverEnglish(String text) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		boolean hasCjk = false;
		boolean hasLatin = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '\u3400' && c <= '\u9fff') {
				hasCjk = true;
			} else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
				hasLatin = true;
			}
		}
		if (!hasCjk || !hasLatin || hasOrBitVariant(text) || keepTranslationOrId(text)) {
			return text;
		}
		return LEFTOVER_EN.matcher(text).replaceAll(" ");
	}

	/**
	 * 给 AI 的术语提示：从 OR+ 定稿词库与本地学习库里找出这句话里已经出现过的英文词组，
	 * 让新物品沿用已有名称（例如 "X Finish Token" 一律用「……炫彩代币」）。
	 */
	/**
	 * 出站用术语提示（中文 → 服务器英文原名）：从现有词典反向取，
	 * 只挑「中文出现在待译文本里、英文是纯拉丁」的条目，按中文长度降序，
	 * 让 AI 优先输出服务器本来的英文名（如 乐谱→music sheet、空翼种子→aechor seed）。
	 */
	public static java.util.List<String> reverseTerminologyHints(String chineseText, int max) {
		java.util.List<String> out = new java.util.ArrayList<>();
		if (chineseText == null || chineseText.isEmpty() || max <= 0) {
			return out;
		}
		try {
			java.util.Map<String, String> merged = new java.util.LinkedHashMap<>(DICTIONARY);
			for (java.util.Map.Entry<String, String> e : TranslationStore.snapshot().entrySet()) {
				merged.putIfAbsent(e.getKey(), e.getValue());
			}
			java.util.List<java.util.Map.Entry<String, String>> hits = new java.util.ArrayList<>();
			for (java.util.Map.Entry<String, String> e : merged.entrySet()) {
				String en = e.getKey();
				String zh = e.getValue();
				if (en == null || zh == null || en.length() < 3 || en.length() > 48) {
					continue;
				}
				if (zh.length() < 2 || zh.length() > 32 || !hasCjk(zh)) {
					continue;
				}
				if (!isLatinTerm(en)) {
					continue;
				}
				if (chineseText.contains(zh)) {
					hits.add(e);
				}
			}
			hits.sort((a, b) -> Integer.compare(b.getValue().length(), a.getValue().length()));
			for (java.util.Map.Entry<String, String> e : hits) {
				if (out.size() >= max) {
					break;
				}
				out.add(e.getKey() + "=" + e.getValue());
			}
		} catch (Throwable ignored) {
		}
		return out;
	}

	/**
	 * 反向词典查询：把中文搜索词还原为词典里的英文原名。
	 *
	 * <p>拍卖行的服务器搜索只认真实英文物品名。这里先查 OR+ 定稿词典，再查本地学习库；
	 * 只在「中文译文与输入完全一致」且英文项是干净拉丁术语时返回最短的一项（同长度按字典序），
	 * 不拿半句包含关系硬凑。找不到或输入本身不含中文则返回 {@code null}，由调用方决定是否走
	 * AI 翻译、或提示用户接入翻译 API。
	 */
	public static String englishForChinese(String chinese) {
		if (chinese == null) {
			return null;
		}
		String query = chinese.strip();
		if (query.isEmpty() || !containsCjk(query)) {
			return null;
		}
		String compactQuery = compactChineseQuery(query);
		try {
			ensureLoaded();
			String item = ItemNames.searchTerm(compactQuery);
			if (item != null) return item;
			String hit = bestEnglishForChinese(snapshotDictionary(), query, compactQuery);
			if (hit != null) {
				return hit;
			}
			hit = bestEnglishForChinese(TranslationStore.snapshot(), query, compactQuery);
			if (hit != null) {
				return hit;
			}
			// 原版物品名由独立的 vanilla-zh.tsv 兜底（不进 DICTIONARY），
			// 拍卖行里「钻石剑」这类中文物品名必须也能反查成 Diamond Sword。
			return bestEnglishForChinese(VANILLA_NAMES, query, compactQuery);
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static String bestEnglishForChinese(Map<String, String> entries,
			String query, String compactQuery) {
		String best = null;
		for (Map.Entry<String, String> entry : entries.entrySet()) {
			String english = entry.getKey();
			String chinese = entry.getValue();
			if (english == null || chinese == null) {
				continue;
			}
			String translated = chinese.strip();
			if (!query.equals(translated)
					&& !compactQuery.equals(compactChineseQuery(translated))) {
				continue;
			}
			if (english.length() < 3 || english.length() > 64 || !isLatinTerm(english)) {
				continue;
			}
			if (preferEnglishCandidate(english, best)) {
				best = english;
			}
		}
		return best;
	}

	private static boolean preferEnglishCandidate(String candidate, String current) {
		if (current == null) {
			return true;
		}
		if (candidate.length() != current.length()) {
			return candidate.length() < current.length();
		}
		// VANILLA_NAMES 同时存了原大小写与小写两份；同长度时优先有大小写形态的一份。
		boolean candidateHasUpper = !candidate.equals(candidate.toLowerCase(Locale.ROOT));
		boolean currentHasUpper = !current.equals(current.toLowerCase(Locale.ROOT));
		if (candidateHasUpper != currentHasUpper) {
			return candidateHasUpper;
		}
		return candidate.compareToIgnoreCase(current) < 0;
	}

	private static String compactChineseQuery(String text) {
		StringBuilder out = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); ) {
			int codePoint = text.codePointAt(i);
			i += Character.charCount(codePoint);
			if (!Character.isWhitespace(codePoint)) {
				out.appendCodePoint(codePoint);
			}
		}
		return out.toString();
	}

	/** 纯拉丁字母/数字/空格/连字符的英文术语（排除含字形、符号、命令的行）。 */
	private static boolean isLatinTerm(String s) {
		boolean hasLetter = false;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') {
				hasLetter = true;
			} else if (c != ' ' && c != '-' && c != '\'' && !(c >= '0' && c <= '9')) {
				return false;
			}
		}
		return hasLetter;
	}
	public static java.util.List<String> terminologyHints(String text, int max) {
		java.util.List<String> out = new java.util.ArrayList<>();
		if (text == null || text.isEmpty() || max <= 0) {
			return out;
		}
		String hay = text.toLowerCase(java.util.Locale.ROOT);
		try {
			java.util.Map<String, String> merged = new java.util.LinkedHashMap<>(DICTIONARY);
			for (java.util.Map.Entry<String, String> e : TranslationStore.snapshot().entrySet()) {
				merged.putIfAbsent(e.getKey(), e.getValue());
			}
			for (java.util.Map.Entry<String, String> e : merged.entrySet()) {
				String key = e.getKey();
				String value = e.getValue();
				if (key == null || value == null || key.length() < 3 || key.length() > 48 || value.isBlank()) {
					continue;
				}
				if (!hasCjk(value)) {
					continue;
				}
				String k = key.toLowerCase(java.util.Locale.ROOT);
				if (!hay.contains(k)) {
					continue;
				}
				// 只保留「词组边界」命中，避免 golden 命中 gold
				int idx = hay.indexOf(k);
				int end = idx + k.length();
				boolean leftOk = idx == 0 || !Character.isLetterOrDigit(hay.charAt(idx - 1));
				boolean rightOk = end >= hay.length() || !Character.isLetterOrDigit(hay.charAt(end));
				if (!leftOk || !rightOk) {
					continue;
				}
				String hint = key + "=" + value;
				if (!out.contains(hint)) {
					out.add(hint);
					if (out.size() >= max) {
						break;
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return out;
	}
	/** 给学习/查表用的纯文本：去掉字形与多余空白，保留句子本身。 */
	public static String plainForLearning(String raw) {
		if (raw == null) {
			return null;
		}
		String text = raw.replaceAll("[\\uE000-\\uF8FF\\uA000-\\uA8FF]", "");
		text = text.replace('\n', ' ').replaceAll("\\s{2,}", " ").trim();
		return text.isEmpty() ? null : text;
	}

	public static boolean translationOn() {
		if (forced) {
			return true;
		}
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.langEnabled || safeMode() || rawMode()) {
			return false;
		}
		return !disabledByError;
	}

	/**
	 * 交给序列接缝的 tooltip 行处理：**普通文字行原样返回**（由 {@link #translateSequence} 在
	 * 绘制接缝翻译，样式不丢），只有带图标/按键提示/附魔加号这类需要特殊重建的行才走上游逻辑。
	 */
	public static List<Component> translateLinesForSeam(List<Component> lines) {
		if (lines == null || lines.isEmpty() || !translationOn()) {
			return lines;
		}
		List<Component> out = new ArrayList<>(lines.size());
		boolean changed = false;
		for (Component line : lines) {
			if (line == null) {
				out.add(null);
				continue;
			}
			String raw = line.getString();
			boolean special = hasIconGlyph(raw) || hasKeyHintGlyphs(raw) || hasGlyphCode(raw)
				|| raw.startsWith("+ ") || raw.indexOf('\n') >= 0;
			if (!special) {
				out.add(line);
				continue;
			}
			List<Component> one = translateLines(List.of(line));
			Component translated = one.isEmpty() ? line : one.get(0);
			changed |= translated != line;
			out.add(translated);
		}
		return changed ? out : lines;
	}

	/**
	 * 按 LF 的做法翻译一条 {@link FormattedCharSequence}：**逐字符保留 Style**（颜色、字体、
	 * 下划线都在 Style 里），只把文字换成译文。
	 *
	 * <p>为什么要接在序列层：tooltip 行在上游是 Component 列表，颜色信息已经和绘制接缝分离；
	 * 重建组件必然要"猜颜色"。序列层换字符则颜色天然不变，且这一步发生在布局之前，宽度会重算。
	 */
	/** 小写索引：服务端同一句的按键提示大小写并不稳定（`to open Listing` vs `to Open Listing`）。 */
	private static final java.util.Map<String, String> CI_INDEX = new java.util.concurrent.ConcurrentHashMap<>();

	static void rebuildCaseIndex() {
		PackText.indexDescriptions(DICTIONARY.keySet());
		CI_INDEX.clear();
		DIALOG_BY_SENTENCE.clear();
		DIALOG_PROSE.clear();
		EXHIBIT_PAGES.clear();
		for (java.util.Map.Entry<String, String> entry : DICTIONARY.entrySet()) {
			String key = entry.getKey();
			if (key == null || entry.getValue() == null) {
				continue;
			}
			CI_INDEX.putIfAbsent(key.toLowerCase(java.util.Locale.ROOT), entry.getValue());
			if (key.indexOf('→') >= 0 && key.indexOf('\n') < 0) indexDialogProse(key, entry.getValue());
			if (key.contains(" (") && entry.getValue().contains(")\n")) indexExhibit(key, entry.getValue());
		}
	}

	/** 大小写不敏感查词（只给序列接缝的逐段翻译用，不影响其它通道的精确匹配）。 */
	static String lookupLooseCase(String text) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		String hit = CI_INDEX.get(text.toLowerCase(java.util.Locale.ROOT));
		if (hit != null && containsCjk(hit)) {
			return hit;
		}
		return null;
	}

	/**
	 * 纯查表：词典精确 → 大小写不敏感（含去掉行首「- 」与图标后的形式）。
	 *
	 * <p>序列接缝**不许用正则改写**（LF 的模型是查表/缓存/AI，不是句式替换）；
	 * 这里只做「原文 → 译文」的字典命中，命中不了就保持英文等后台补翻。
	 */
	/** 这一段前面是否紧跟「左键/右键/Shift+左键」提示段（只有这种段才允许半句键）。 */
	private static boolean hintAfterClick(java.util.List<String> texts, int index) {
		for (int k = index - 1; k >= 0; k--) {
			String trimmed = texts.get(k).trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			return trimmed.matches("(?i)^(?:-\\s*)?(?:left|right|shift)-click$");
		}
		return false;
	}

	/**
	 * 一个文字段里可能塞了两组提示（{@code "Left-click to buy   Shift-click to buy stack"}）。
	 * 按「下一个按键提示的开头」切开，逐段查表；**全部段都命中**才拼回去，否则返回 null。
	 * 这是结构切分，不做任何文字改写。
	 */
	private static String translateHintRun(String text, boolean allowFragment) {
		String direct = Translator.lookup(text, allowFragment);
		if (direct != null) {
			return direct;
		}
		// 按键提示的后续段（" to Edit Rubies!"）也走动作定式，不再要求为每个动词短语
		// 单独登记一条碎片词条；这样 "Left-click to edit rubies!" 可以拆成
		// 「按键 + 动作」两段翻译，同时保留两段各自的颜色。
		if (allowFragment) {
			String trimmed = text.trim();
			if (trimmed.regionMatches(true, 0, "to ", 0, 3)) {
				String action = translateAction(trimmed.substring(3).trim());
				if (action != null && containsCjk(action)) {
					return action;
				}
			}
		}
		java.util.regex.Pattern boundary = java.util.regex.Pattern
			.compile("(?i)(?=(?:left|right|shift)-click\\b)");
		String[] parts = boundary.split(text);
		if (parts.length < 2) {
			return null;
		}
		StringBuilder out = new StringBuilder();
		boolean any = false;
		for (String part : parts) {
			String trimmed = part.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			String zh = Translator.lookup(trimmed, allowFragment);
			if (zh == null || !hasCjk(zh)) {
				return null;
			}
			out.append(zh);
			any = true;
		}
		return any ? out.toString() : null;
	}

	static String lookupTable(String text) {
		return Translator.lookup(text);
	}

	/** 组合用的虚词：没有译文时可以省略（"to View Cosmetic" → 查看饰品）。 */
	private static final java.util.Set<String> COMPOSE_SKIP = java.util.Set.of(
		"to", "a", "an", "the", "of", "for", "on", "in", "with", "your", "and", "or");

	/** 按词组合译文；有任何实词查不到就返回 {@code null}（不猜、不硬拼）。 */
	private static String composeWords(String text) {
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
			String zh = DICTIONARY.get(token);
			if (zh == null || !containsCjk(zh)) {
				zh = lookupLooseCase(token);
			}
			if (zh == null || !containsCjk(zh)) {
				if (COMPOSE_SKIP.contains(token.toLowerCase(java.util.Locale.ROOT))) {
					continue;
				}
				return null;
			}
			out.append(zh);
			any = true;
		}
		return any ? out.toString() : null;
	}

	/**
	 * 服务端常把一句描述拆成相邻两三行。这里把「同样式、纯 ASCII」的相邻行拼成整句，
	 * **词典有整句译文**才替换，并按原各行长度比例把译文分配回同样的行数（行数不变）。
	 *
	 * <p>这是 LF 的「整句优先」在 tooltip 组件层能拿到的信息下最接近的做法：
	 * 序列接缝一次只看一行，只有这里能看到整块 lines。
	 */
	public static java.util.List<net.minecraft.network.chat.Component> joinWrappedDescriptionLines(
			java.util.List<net.minecraft.network.chat.Component> lines) {
		if (lines == null || lines.size() < 2 || !translationOn()) {
			return lines;
		}
		// 图鉴/容器信息面板有固定的「标签: 值」行和多段颜色。把这些行拼成整句再翻，
		// 会把多行压成一条、丢颜色，也会命中历史缓存里的整句机翻（Catches: 7 + 尺寸）。
		if (isStructuredInfoTooltip(lines)) {
			return lines;
		}
        // Only expand the existing plain-line path for actual colour changes.
        if (!rawMode() && !com.linguafranca.TextTranslator.isSongbookOpen() && hasMixedLore(lines)) {
            lines = com.linguafranca.world.LoreParagraphTranslator.rewriteTooltipParagraphs(lines, phrase -> {
                String zh = dictionaryExact(phrase);
                if (zh == null) zh = Translator.lookup(phrase);
                return zh != null ? zh : com.linguafranca.TextTranslator.translateTooltipSegment(phrase, java.util.Set.of());
            }, token -> {
                String zh = dictionaryExact(token);
                return zh != null ? zh : com.linguafranca.TextTranslator.lookupLocalOnly(token);
            });
        }
		java.util.List<net.minecraft.network.chat.Component> out = new java.util.ArrayList<>(lines.size());
		int index = 0;
		boolean changed = false;
		while (index < lines.size()) {
			int group = 0;
			String translated = null;
			StringBuilder joined = new StringBuilder();
			net.minecraft.network.chat.Component first = lines.get(index);
			// 不设固定行数上限：一直扫到真正的屏障（空行、标签行、作者行、
			// 不同样式、结构化信息行）为止。8 行只是经验值，长 lore 超过 8 行
			// 仍会被截断，所以这里动态覆盖整段。
			for (int k = index; k < lines.size(); k++) {
				net.minecraft.network.chat.Component line = lines.get(k);
				// 服务器样式标注的作者行：不参与整句合并，保持独立一行（作者永不翻译）
				if (com.linguafranca.TextTranslator.isTooltipAuthor(line.getString().trim())) {
					break;
				}
				// 歌本歌名：同样保持独立一行，不参与合并
				if (com.linguafranca.TextTranslator.isSongTitle(line.getString().trim())) {
				if (com.linguafranca.TextTranslator.isSongbookOpen()
						&& line.getString().trim().matches("^\\d+\\.\\s.*")) {
					break;
				}
					break;
				}
				if (!isPlainDescriptionLine(line) || !line.getStyle().equals(first.getStyle())) {
					break;
				}
				if (joined.length() > 0) {
					joined.append(' ');
				}
				joined.append(line.getString().trim());
				if (k > index) {
					String zh = Translator.lookup(joined.toString());
					if (zh == null || !containsCjk(zh)) {
						// 词表没有整句：按整句交给 LF 引擎（先查表/缓存，必要时 AI），
						// 不要逐行翻成半句（用户要求整句翻译）。
						String candidate = com.orqol.lingua.LinguaPort.translateString(joined.toString());
						if (candidate != null && containsCjk(candidate) && !candidate.equals(joined.toString())) {
							zh = candidate;
						}
					}
					if (zh != null && containsCjk(zh)) {
						group = k - index + 1;
						translated = zh;
					}
				}
			}
			if (group > 0 && translated != null) {
				out.addAll(wrapToTooltipWidth(translated, lines.subList(index, index + group)));
				index += group;
				changed = true;
			} else {
				out.add(lines.get(index));
				index++;
			}
		}
		return changed ? out : lines;
	}

	/** 取这条组件里**文字叶子**的样式（root 常是白色，叶子才带灰色/橙色）。 */
	private static net.minecraft.network.chat.Style leafStyle(net.minecraft.network.chat.Component component) {
		if (component == null) {
			return net.minecraft.network.chat.Style.EMPTY;
		}
		net.minecraft.network.chat.Style own = component.getStyle();
		// 颜色以**叶子**为准：服务端是「root 白色 + 叶子灰色」，之前用 own.applyTo(child)
		// 会让 root 的白色覆盖叶子的灰色，于是拼接过的描述变白、没拼接的仍是灰。
		net.minecraft.network.chat.TextColor leaf = firstLeafColor(component);
		if (leaf != null) {
			return own.withColor(leaf);
		}
		return own;
	}

	private static net.minecraft.network.chat.TextColor firstLeafColor(
			net.minecraft.network.chat.Component component) {
		if (component.getSiblings().isEmpty()) {
			return component.getStyle().getColor();
		}
		for (net.minecraft.network.chat.Component child : component.getSiblings()) {
			net.minecraft.network.chat.TextColor color = firstLeafColor(child);
			if (color != null) {
				return color;
			}
		}
		return component.getStyle().getColor();
	}

	/** 只处理「单叶子、无事件、纯 ASCII、没有图标」的普通说明行。 */
	/** 判断是不是「物品来源」这类命名空间行：必须独占一行，不参与整句拼接。 */
	private static boolean isSourceMarkerLine(String raw) {
		String lower = raw.toLowerCase(java.util.Locale.ROOT).trim();
		if (lower.isEmpty()) {
			return false;
		}
		if (lower.matches("^(minecraft|origin ?realms?|origins? ?enhanced|orqol|polymer|polymermod|bukkit|spigot)$")) {
			return true;
		}
		// 形如 originrealms、origins_enhanced 这种纯命名空间标识。
		return !lower.contains(" ") && lower.matches("[a-z0-9_.]{4,24}")
			&& (lower.contains("origin") || lower.contains("minecraft") || lower.contains("polymer"));
	}
	/** 独立渔获行，例如 {@code Gar (500 cm)} / {@code Yellow Perch (80 cm)}。 */
	public static boolean isCatchSizeLine(String raw) {
		return raw != null && raw.matches("(?i)^.*\\(\\s*\\d+(?:\\.\\d+)?\\s*cm\\s*\\)\\s*$");
	}

    // Row zero is the item title. A different title colour alone is not a mixed paragraph.
    private static boolean hasMixedLore(List<Component> lines) {
        if (lines.size() < 3) return false;
        Style previous = null;
        for (int i = 1; i < lines.size(); i++) {
            Component line = lines.get(i);
            if (line == null) { previous = null; continue; }
            if (!line.getSiblings().isEmpty()) return true;
            if (line.getString().isBlank()) { previous = null; continue; }
            Style current = line.getStyle();
            if (previous != null && !java.util.Objects.equals(previous.getColor(), current.getColor())) return true;
            previous = current;
        }
        return false;
    }

	/** 图鉴/容器信息面板：固定「标签: 值」结构或多行尺寸表，不允许整句合并。 */
	private static boolean isStructuredInfoTooltip(java.util.List<net.minecraft.network.chat.Component> lines) {
		// 结构化行是「屏障」，不是整份 tooltip 的全局否决：
		// 奖励/任务常有两个以上标签行，必须逐行；而 Fragments: 2 + 一段 lore
		// 只有一个标签行，后面的 lore 仍应合并成整句。
		int structured = 0;
		for (net.minecraft.network.chat.Component line : lines) {
			if (line == null) {
				continue;
			}
			String raw = line.getString().trim();
			if (raw.matches("(?i)^[a-z0-9_.-]+:[a-z0-9_./-]+$")) {
				continue;
			}
			if (raw.matches("(?i)^Growth:\\s*\\d+\\s*/\\s*\\d+$")) {
				continue;
			}
			boolean isStructured =
				raw.matches("(?i)^(regions|catches|size|caught|fish|soil|seeds|fertilizer|owners?|players?):.*")
				|| isCatchSizeLine(raw)
				|| raw.matches("(?i).*\\d+\\s*cm\\s*\\|.*")
				|| raw.matches("(?i)^[A-Za-z][A-Za-z0-9 '&/()_-]{1,48}:\\s*\\S.*")
				|| raw.matches(".*\\(\\s*\\d+\\s*/\\s*\\d+\\s*\\).*")
				|| raw.matches("(?i).*\\b\\d+\\s+(day|days|hour|hours|minute|minutes)\\b.*");
			if (isStructured) {
				structured++;
			}
		}
		return structured >= 2;
	}

	private static boolean isPlainDescriptionLine(net.minecraft.network.chat.Component line) {
		if (line == null || PackText.menuLabel(line)) {
			return false;
		}
		String raw = line.getString().trim();
		// 物品来源/命名空间行（Minecraft、Origin Realms、起源领域 等）必须独占一行，
		// 不能并进上一行描述（用户要求与原版一致）。
		if (isSourceMarkerLine(raw)) {
			return false;
		}
		// 钓鱼桶等渔获清单：每行都是独立的「鱼名 (尺寸 cm)」条目。
		// 这些行不是被服务端折行的同一句话，拼成整句会把多条鱼压成一段、
		// 并按第一条鱼的颜色重画，必须逐行保留。
		if (isCatchSizeLine(raw)) {
			return false;
		}
		if (raw.length() < 3 || raw.length() > 120) {
			return false;
		}
		if (raw.matches("(?i)^Growth:\\s*\\d+\\s*/\\s*\\d+$")) {
			return false;
		}
		if (raw.matches("(?i)^[A-Za-z][A-Za-z0-9 '&/()_-]{1,48}:\\s*\\S.*")) {
			return false;
		}
		// 附魔/列表行（"+ 锋利 V + 双重打击 IV"）不能合并成一整句，否则会被重排成半截。
		if (raw.startsWith("+") || raw.startsWith("-") || raw.startsWith("•") || raw.startsWith("*")) {
			return false;
		}
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			if (c > 0x7E || c < 0x20) {
				return false;
			}
		}
		net.minecraft.network.chat.Style style = line.getStyle();
		if (style.getClickEvent() != null || style.getHoverEvent() != null) {
			return false;
		}
		// 不能要求「没有 siblings」：服务端几乎每行都是「root + 子叶子」的结构，
		// 之前这条判断导致整句拼接从来没生效（用户实测仍是半句 + 半句）。
		return true;
	}

	/**
	 * 按 tooltip 的**实际像素宽度**自然换行（用户要求：不要按内容均分，按长度换行）。
	 * 宽度取被合并那几行里最宽的一行；字体用客户端默认字体测宽（中文近似等宽）。
	 */
	private static java.util.List<net.minecraft.network.chat.Component> wrapToTooltipWidth(
			String translated, java.util.List<net.minecraft.network.chat.Component> group) {
		net.minecraft.network.chat.Style style = leafStyle(group.get(0));
		int maxWidth = 0;
		try {
			net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
			if (client != null && client.font != null) {
				for (net.minecraft.network.chat.Component line : group) {
					maxWidth = Math.max(maxWidth, client.font.width(line));
				}
				if (maxWidth <= 0) {
					maxWidth = 200;
				}
				java.util.List<net.minecraft.network.chat.Component> out = new java.util.ArrayList<>();
				StringBuilder current = new StringBuilder();
				for (int i = 0; i < translated.length(); ) {
					int cp = translated.codePointAt(i);
					String candidate = current.toString() + new String(Character.toChars(cp));
					int width = client.font.width(
						net.minecraft.network.chat.Component.literal(candidate).withStyle(style));
					if (width > maxWidth && current.length() > 0) {
						out.add(net.minecraft.network.chat.Component.literal(current.toString().trim()).withStyle(style));
						current.setLength(0);
						continue;
					}
					current.appendCodePoint(cp);
					i += Character.charCount(cp);
				}
				if (current.length() > 0) {
					out.add(net.minecraft.network.chat.Component.literal(current.toString().trim()).withStyle(style));
				}
				if (!out.isEmpty()) {
					return out;
				}
			}
		} catch (Throwable ignored) {
			// 非客户端环境：回落到均分
		}
		return splitProportionally(translated, group);
	}

	/** 把一条译文按原各行字符数比例切成同样行数（每行至少 1 个字）。 */
	private static java.util.List<net.minecraft.network.chat.Component> splitProportionally(
			String translated, java.util.List<net.minecraft.network.chat.Component> group) {
		// 中文宽度接近等宽，按「均分」比按英文各段长度比例更自然：
		// 之前按原英文行长度比例分会切出「首次进入你的个 / 人领域」这种断词。
		int[] weights = new int[group.size()];
		for (int i = 0; i < group.size(); i++) {
			weights[i] = 1;
		}
		int total = group.size();
		java.util.List<net.minecraft.network.chat.Component> out = new java.util.ArrayList<>(group.size());
		int from = 0;
		for (int i = 0; i < group.size(); i++) {
			int remainingLines = group.size() - i;
			int remainingChars = translated.length() - from;
			int take = i == group.size() - 1
				? remainingChars
				: Math.max(1, Math.min(remainingChars - (remainingLines - 1),
					Math.round((float) translated.length() * weights[i] / total)));
			take = Math.max(0, Math.min(take, remainingChars));
			String piece = translated.substring(from, from + take).trim();
			from += take;
			// 原文的颜色往往挂在**文字叶子**上（root 是白色），用根样式会把灰色说明变白。
			out.add(net.minecraft.network.chat.Component.literal(piece).withStyle(leafStyle(group.get(i))));
		}
		return out;
	}

	/** tooltip 序列的统一出口：先翻译，再清掉中英混杂里残留的孤立英文虚词。 */
	public static net.minecraft.util.FormattedCharSequence translateSequence(
			net.minecraft.util.FormattedCharSequence sequence) {
		if (sequence == null || !translationOn() || PackText.menuLabel(sequence)) return sequence;
		// LF's sequence path splits this into 308 / of / 400 / left and can hit the
		// vanilla option label Left -> 左手.  Resolve the full stock line first.
		String rawText = sequenceText(sequence);
		String stockText = rawText.trim();
		if (OriginalLabels.keep(stockText) || keepTranslationOrId(stockText)) return sequence;
		if (isSongLine(stockText) || isSuppressedDrawn(stockText)) return sequence;
		if (hasOrBitVariant(stockText) && !hasGlyphCode(stockText) && !hasIconGlyph(stockText)) {
			String translated = translateTextPreservingOrBit(stockText);
			if (!translated.equals(stockText)) return PackText.styled(sequence, translated);
		}
		String formula = PackText.formula(stockText);
		if (formula != null) {
			int from = rawText.indexOf(stockText);
			return PackText.styled(sequence, rawText.substring(0, from) + formula
				+ rawText.substring(from + stockText.length()));
		}
		// 提示里的品质和怪物名可能被误判成称号或罗马数字。只信任完整词条。
		if (com.linguafranca.TextTranslator.channel() == com.linguafranca.Channel.TOOLTIP
				&& !PlayerNames.isKnown(stockText)) {
			String label = PackText.tooltipLabel(stockText);
			if (label != null) {
				int from = rawText.indexOf(stockText);
				return PackText.styled(sequence, rawText.substring(0, from) + label
					+ rawText.substring(from + stockText.length()));
			}
			// The rarity sprite and its following space are separate from the item name.
			if (rawText.length() > 2 && rawText.charAt(0) >= '\ua470' && rawText.charAt(0) <= '\ua47f'
					&& rawText.charAt(1) == ' ') {
				String name = rawText.substring(2);
				if (!PlayerNames.isKnown(name) && !isSuppressedDrawn(name) && !containsCjk(name)) {
					String translated = dictionaryExact(name);
					if (translated != null) return PackText.styled(sequence, rawText.substring(0, 2) + translated);
				}
			}
			String exact = DICTIONARY.get(stockText);
			if (exact != null && (stockText.equals("to Buy OR-Bucks") || stockText.equals("No")
					|| stockText.equals("Yes") || stockText.equals("or dresses up a pet in /pets"))) {
				return PackText.styled(sequence, exact);
			}
			if (exact != null && containsCjk(exact)) {
				var brand = OR_BIT_VARIANT.matcher(stockText);
				if (brand.lookingAt() && !hasOrBitVariant(exact)) {
					exact = brand.group() + " " + exact;
				} else if (!isRankName(stockText) && !Translator.isRomanOrNumber(stockText)) {
					exact = null;
				}
				if (exact != null) return replaceSequenceWithStyle(sequence, exact);
			}
		}
		// Pet prompts were already handled above. Avoid repeated matcher construction
		// for ordinary item names and return the number-bearing sequence with its styles.
		String fixed = isStockLine(stockText) ? patternTranslate(stockText)
			: isEditionLine(stockText) ? editionLineTranslation(stockText) : otherFormulaTranslation(stockText);
		if (fixed != null) return PackText.styled(sequence, fixed);

		var out = translateSequenceRaw(sequence, rawText);
		if (out == null) return null;
		String visible = out == sequence ? rawText : sequenceText(out);
		// Removing leftover English connective words requires a mixed-language line.
		if (containsAsciiLetter(visible) && containsCjk(visible)) {
			var cleaned = scrubSequence(out);
			if (cleaned != out) visible = sequenceText(cleaned);
			out = cleaned;
		}
		if (out != sequence && (visible.contains("抱歉") || visible.contains("无法翻译")
				|| visible.contains("请提供需要翻译")) && !visible.equals(DICTIONARY.get(stockText))) return null;
		return out;
	}

	/** 7.6.7：硬编码作者名单已删除，玩家名只由运行期 PlayerNames（Tab 列表）判定。 */
	private static final java.util.Set<String> KNOWN_AUTHORS = java.util.Set.of();
	
	/** 已知玩家名（运行时从 Tab 列表学习，不再硬编码任何作者名）。 */


	/** 乐谱作者行：乐谱会话窗口内、整行只有一个 3~16 位字母数字下划线的 token。 */
	public static boolean looksLikeMusicAuthorLine(String text) {
		if (text == null || System.currentTimeMillis() > maskWindowUntil) {
			return false;
		}
		String t = text.trim();
		if (!t.matches("[A-Za-z0-9_]{3,16}")) {
			return false;
		}
		switch (t.toLowerCase(java.util.Locale.ROOT)) {
			case "crate": case "crates": case "song": case "songs": case "book": case "books":
			case "blank": case "level": case "levels": case "stats": case "price": case "seller":
			case "chance": case "experience": case "ingredients": case "preview": case "purchase":
				return false;
			default:
				return true;
		}
	}
	/** 文本里是否含已知玩家名（按非字母数字拆词后精确比较）。 */

	/** 作者名遮罩：占位符 -> 原文。私有区字符不会被词典/AI 改写。 */
	private static final java.util.Map<String, String> MASKED = new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.concurrent.atomic.AtomicInteger MASK_SEQ = new java.util.concurrent.atomic.AtomicInteger();
	private static volatile long maskWindowUntil;

	/** 打开“接下来这行可能有作者名”的窗口（看到乐谱标题/PAINTABLE 时调用）。 */
	public static void openAuthorMaskWindow() {
		maskWindowUntil = System.currentTimeMillis() + 5000L;
	}

	/** 把行尾的疑似作者名换成私有区占位符；不满足条件时原样返回。 */
	public static String maskAuthors(String text) {
		if (text == null || text.isEmpty() || System.currentTimeMillis() > maskWindowUntil) {
			return text;
		}
		String t = text.trim();
		if (containsCjk(t) || !containsLetter(t)) {
			return text;
		}
		String lower = t.toLowerCase(java.util.Locale.ROOT);
		if (lower.contains("price") || lower.contains("seller") || lower.contains("time left")
				|| lower.contains("click") || lower.contains("paintable")) {
			return text;
		}
		int space = t.lastIndexOf(' ');
		if (space <= 0) {
			return text;
		}
		String token = t.substring(space + 1);
		if (!token.matches("[A-Za-z0-9_]{3,16}")) {
			return text;
		}
		String placeholder = "\uE000" + MASK_SEQ.incrementAndGet() + "\uE001";
		MASKED.put(placeholder, token);
		return t.substring(0, space + 1) + placeholder;
	}


	/** 在进入翻译之前，把服务器标注的作者段替换成私有区占位符；渲染时由 unmask 还原。 */
	public static String maskAuthorSegment(String text) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		String placeholder = "" + (char) 0xE000 + MASK_SEQ.incrementAndGet() + (char) 0xE001;
		MASKED.put(placeholder, text);
		return placeholder;
	}
	/** 把占位符换回原作者名（任何文本都可安全调用）。 */
	public static String unmask(String text) {
		if (text == null || text.isEmpty() || MASKED.isEmpty() || text.indexOf(0xE000) < 0) {
			return text;
		}
		String out = text;
		for (java.util.Map.Entry<String, String> e : MASKED.entrySet()) {
			if (out.contains(e.getKey())) {
				out = out.replace(e.getKey(), e.getValue());
			}
		}
		return out;
	}
	public static boolean containsPlayerName(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		for (String token : text.split("[^A-Za-z0-9_]+")) {
			if (token.length() < 3) {
				continue;
			}
			String lower = token.toLowerCase(java.util.Locale.ROOT);
			if (KNOWN_AUTHORS.contains(lower)) {
				return true;
			}
			try {
				if (PlayerNames.isKnown(token)) {
					return true;
				}
			} catch (Throwable ignored) {
			}
		}
		return false;
	}
	/** 乐谱 / 歌本的“歌名 + 作者”行：按行抑制，避免标题/价格等正常内容被误伤。 */
	private static final java.util.Map<String, Long> SONG_LINES =
		new java.util.concurrent.ConcurrentHashMap<>();

	/** 登记若干“保持原文”的行（来自 tooltip 构造阶段，能拿到物品上下文）。 */
	public static void suppressSongLines(java.util.Collection<String> lines) {
		if (lines == null || lines.isEmpty()) {
			return;
		}
		long until = System.currentTimeMillis() + 800L;
		for (String line : lines) {
			if (line != null && !line.isBlank()) {
				SONG_LINES.put(line.trim(), until);
			}
		}
	}

	public static boolean isSongLineText(String text) {
		return isSongLine(text);
	}

	private static boolean isSongLine(String text) {
		if (SONG_LINES.isEmpty() || text == null) {
			return false;
		}
		Long until = SONG_LINES.get(text.trim());
		return until != null && until > System.currentTimeMillis();
	}
	/** 乐谱 / 歌本的 tooltip 抑制窗口（毫秒时间戳）。 */
	private static volatile long musicDocumentUntil;

	/** 乐谱、歌本类物品：描述整份保持原文，不参与翻译。 */
	public static boolean isMusicDocumentStack(net.minecraft.world.item.ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		try {
			String id = net.minecraft.core.registries.BuiltInRegistries.ITEM
				.getKey(stack.getItem()).toString().toLowerCase(java.util.Locale.ROOT);
			if (id.contains("music_sheet") || id.contains("music_sheets")
					|| id.contains("songbook") || id.contains("song_book")) {
				return true;
			}
		} catch (Throwable ignored) {
		}
		// 不能调用 stack.getHoverName()（本方法就在 getHoverName 注入里，会无限递归）。
		// 服务器物品名在 ITEM_NAME 组件里，CUSTOM_NAME 也要看。
		try {
			net.minecraft.network.chat.Component[] names = {
				stack.get(net.minecraft.core.component.DataComponents.ITEM_NAME),
				stack.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME)
			};
			for (net.minecraft.network.chat.Component custom : names) {
				if (custom == null) {
					continue;
				}
				String cleaned = net.minecraft.ChatFormatting.stripFormatting(custom.getString());
				if (cleaned == null) {
					cleaned = custom.getString();
				}
				cleaned = cleaned.trim().toLowerCase(java.util.Locale.ROOT);
				// 空白乐谱（Blank Music Sheet）要正常翻译，只有写了曲子的乐谱与歌集保持原文。
				if (cleaned.contains("blank music sheet") || cleaned.contains("空白乐谱")) {
					return false;
				}
				if (cleaned.contains("music sheet") || cleaned.contains("songbook")
						|| cleaned.contains("song book") || cleaned.contains("乐谱")
						|| cleaned.contains("歌集") || cleaned.contains("歌本")) {
					return true;
				}
			}
		} catch (Throwable ignored) {
		}
		return false;
	}
	public static void suppressMusicDocumentTooltip() {
		musicDocumentUntil = System.currentTimeMillis() + 400L;
	}

	private static final java.util.regex.Pattern SEQ_LEFTOVER = java.util.regex.Pattern.compile(
		"(?i)to|the|of|for|in|on|at|and|or|with|by|from|as|is|are|be");

	private static net.minecraft.util.FormattedCharSequence scrubSequence(
			net.minecraft.util.FormattedCharSequence seq) {
		if (seq == null) {
			return null;
		}
		try {
			java.util.List<Style> styles = new java.util.ArrayList<>();
			java.util.List<StringBuilder> runs = new java.util.ArrayList<>();
			seq.accept((index, style, codePoint) -> {
				Style st = style == null ? Style.EMPTY : style;
				if (!styles.isEmpty() && styles.get(styles.size() - 1).equals(st)) {
					runs.get(runs.size() - 1).appendCodePoint(codePoint);
				} else {
					styles.add(st);
					StringBuilder sb = new StringBuilder();
					sb.appendCodePoint(codePoint);
					runs.add(sb);
				}
				return true;
			});
			boolean anyCjk = false;
			for (StringBuilder run : runs) {
				for (int i = 0; i < run.length(); i++) {
					char c = run.charAt(i);
					if (c >= '\u3400' && c <= '\u9fff') {
						anyCjk = true;
						break;
					}
				}
				if (anyCjk) {
					break;
				}
			}
			if (!anyCjk) {
				return seq;
			}
			java.util.List<net.minecraft.util.FormattedCharSequence> parts = new java.util.ArrayList<>();
			boolean changed = false;
			for (int i = 0; i < runs.size(); i++) {
				String text = runs.get(i).toString();
				String trimmed = text.trim();
				if (!trimmed.isEmpty() && !trimmed.equals("OR") && SEQ_LEFTOVER.matcher(trimmed).matches()) {
					changed = true;
					continue;
				}
				// 同一个 run 里也可能中文夹英文虚词（"左键点击 to选择气球"）：字符级清洗。
				String cleaned = text;
				boolean hasCjk = false;
				boolean hasLatin = false;
				for (int ci = 0; ci < text.length(); ci++) {
					char c = text.charAt(ci);
					if (c >= '\u3400' && c <= '\u9fff') {
						hasCjk = true;
					} else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
						hasLatin = true;
					}
				}
				if (hasCjk && hasLatin) {
					cleaned = scrubLeftoverEnglish(text);
					if (cleaned == null) {
						cleaned = text;
					}
					if (!cleaned.equals(text)) {
						changed = true;
					}
				}
				parts.add(net.minecraft.util.FormattedCharSequence.forward(cleaned, styles.get(i)));
			}
			return changed ? net.minecraft.util.FormattedCharSequence.composite(parts) : seq;
		} catch (Throwable ignored) {
			return seq;
		}
	}
	private static net.minecraft.util.FormattedCharSequence translateSequenceRaw(
			net.minecraft.util.FormattedCharSequence sequence, String rawText) {
		net.minecraft.util.FormattedCharSequence lf =
			com.orqol.lingua.LinguaPort.translateSequence(sequence, rawText);
		if (lf != null) {
			return lf;
		}
		if (sequence == null || !translationOn()) {
			return sequence;
		}
		if (failedInput("translateSequence", rawText)) return sequence;
		try {
			java.util.List<String> texts = new java.util.ArrayList<>();
			java.util.List<Style> styles = new java.util.ArrayList<>();
			StringBuilder buffer = new StringBuilder();
			Style[] current = {null};
			sequence.accept((index, style, codePoint) -> {
				if (current[0] == null) {
					current[0] = style == null ? Style.EMPTY : style;
				} else if (!current[0].equals(style)) {
					texts.add(buffer.toString());
					styles.add(current[0]);
					buffer.setLength(0);
					current[0] = style == null ? Style.EMPTY : style;
				}
				buffer.appendCodePoint(codePoint);
				return true;
			});
			if (buffer.length() > 0) {
				texts.add(buffer.toString());
				styles.add(current[0] == null ? Style.EMPTY : current[0]);
			}
			boolean enchantLine = false;
			for (String candidate : texts) {
				String trimmed = candidate.trim();
				if (trimmed.startsWith("+ ") && trimmed.length() > 2) {
					enchantLine = true;
					break;
				}
			}
			// 1) 逐段：**所有文字段都有译文**才采用（避免「半句中文半句英文」，用户实测的
			//    "Left-Click to 更换背饰" 就是逐段只中了一段造成的）。
			java.util.List<String> perRun = new java.util.ArrayList<>(texts.size());
			boolean allTranslated = true;
			boolean anyText = false;
			for (int i = 0; i < texts.size(); i++) {
				String text = texts.get(i);
				String trimmed = text.trim();
				if (trimmed.isEmpty() || !containsLetter(trimmed) || hasCjk(trimmed)) {
					perRun.add(text);
					continue;
				}
				anyText = true;
				String zh = translateHintRun(trimmed, hintAfterClick(texts, i));
				if (zh == null || zh.equals(trimmed) || !hasCjk(zh)) {
					allTranslated = false;
					perRun.add(text);
					continue;
				}
				int lead = text.indexOf(trimmed);
				perRun.add(text.substring(0, Math.max(0, lead)) + zh
					+ text.substring(lead + trimmed.length()));
			}
			if (anyText && allTranslated) {
				MutableComponent out = Component.empty();
				for (int i = 0; i < texts.size(); i++) {
					Style style = styles.get(i);
					Style drawStyle = enchantLine
						? style.withColor(net.minecraft.network.chat.TextColor.fromRgb(0xFFAA00))
						: style;
					out.append(Component.literal(perRun.get(i)).withStyle(drawStyle));
				}
				return out.getVisualOrderText();
			}
			// 2) 逐段不全中：整句优先。把同一行的文字段拼成一句再查，命中就用
			//    **第一个文字段的样式**整体重画（同一行本来就是一种语气色）。
			StringBuilder body = new StringBuilder();
			Style bodyStyle = null;
			for (int i = 0; i < texts.size(); i++) {
				String trimmed = texts.get(i).trim();
				if (trimmed.isEmpty() || !containsLetter(trimmed) || hasCjk(trimmed)) {
					continue;
				}
				if (bodyStyle == null) {
					bodyStyle = styles.get(i);
				}
				// 原样拼接（保留段间空格）：服务端同一行里两段提示之间可能有双空格，
				// 词典键就带双空格，压成一个空格会查不到。
				body.append(texts.get(i));
			}
			if (body.length() > 0) {
				String whole = lookupTable(body.toString());
				if (whole == null) {
					whole = translateNumericLine(body.toString());
				}
				if (whole != null && !whole.equals(body.toString()) && hasCjk(whole)) {
					MutableComponent out = Component.empty();
					boolean drawn = false;
					for (int i = 0; i < texts.size(); i++) {
						String text = texts.get(i);
						String trimmed = text.trim();
						Style style = styles.get(i);
						if (!trimmed.isEmpty() && !containsLetter(trimmed)) {
							// 图标段原样保留（字体/颜色都不动）。
							out.append(Component.literal(text).withStyle(style));
						} else if (!drawn && !trimmed.isEmpty()) {
							out.append(Component.literal(whole).withStyle(style));
							drawn = true;
						}
					}
					if (drawn) {
						return out.getVisualOrderText();
					}
				}
			}
			// 3) 都没命中：保持英文（宁可不翻，也不出半句中文）。
			return sequence;
		} catch (Throwable t) {
			brokenOnce("translateSequence", rawText, t);
			return sequence;
		}
	}

	public static Component translateHologram(Component input) {
		if (input == null) {
			return null;
		}
		if (!translationOn()) {
			return input;
		}
		if (looksLikePlayerName(input.getString()) || PROTECTED.get().contains(input.getString())) {
			return input;
		}
		if (!BROKEN_INPUTS.isEmpty() && failedInput("translateHologram", input.getString())) return input;
		try {
			Component whole = HudText.world(input);
			if (whole != input) return whole;
			boolean stock = containsStockLine(input.getString());
			boolean multilineStock = stock && input.getString().indexOf('\n') >= 0;
			if (!multilineStock) {
				Component translated = preserveColor(translate(input), input);
				if (translated != null && !translated.getString().equals(input.getString())) {
					return translated;
				}
			}
			// A stock line can be split across differently styled runs; the generic
			// translate()/run path would translate a lone LEFT first.  For multi-line
			// holograms, merge whole lines before trying per-run translation.
			if (multilineStock) {
				Component byLines = preserveColor(rebuildHologramLines(input), input);
				if (byLines != null) {
					return byLines;
				}
			}
			// 按行 + 行内同样式合并后翻译，每段保留原有颜色与删除线。
			// 不再做整串重建：那会把所有样式压平（实测会让整行变白）。
			Component byRuns = preserveColor(rebuildHologramRuns(input), input);
			if (byRuns != null) {
				return byRuns;
			}
			return input;
		} catch (Throwable t) {
			brokenOnce("translateHologram", input.getString(), t);
			return input;
		}
	}

	/**
	 * 按行处理、行内再把同样式片段合并成一段来翻译，最后按原样式还原。
	 *
	 * <p>实测：服务端把折扣行拆成 "15"(绿) + "% off the full outfit"(绿) 两段，
	 * 逐段翻译永远匹配不到句式；而整串重建又会把每段颜色压成一个。这里先按行合并
	 * 同样式的片段 → 整行可命中句式 → 再按原样式写回。
	 */
	private static Component rebuildHologramRuns(Component input) {
		java.util.List<Component> flat = input.toFlatList();
		if (flat.isEmpty()) {
			return null;
		}
		MutableComponent out = Component.empty();
		boolean[] changed = {false};
		java.util.List<String> texts = new java.util.ArrayList<>();
		java.util.List<Style> styles = new java.util.ArrayList<>();
		for (Component piece : flat) {
			String text = piece.getString();
			Style style = piece.getStyle();
			int start = 0;
			while (true) {
				int nl = text.indexOf('\n', start);
				String segment = nl < 0 ? text.substring(start) : text.substring(start, nl);
				if (!segment.isEmpty()) {
					int last = texts.size() - 1;
					if (last >= 0 && styles.get(last).equals(style)) {
						texts.set(last, texts.get(last) + segment);
					} else {
						texts.add(segment);
						styles.add(style);
					}
				}
				if (nl < 0) {
					break;
				}
				changed[0] |= emitHologramLine(out, texts, styles);
				// 换行节点沿用当前片段的样式，位置与原来一致
				out.append(Component.literal("\n").setStyle(style));
				texts.clear();
				styles.clear();
				start = nl + 1;
			}
		}
		changed[0] |= emitHologramLine(out, texts, styles);
		return changed[0] ? out : null;
	}

	/** 输出一行：含字母的片段才翻译，其余原样。 */
	private static boolean emitHologramLine(MutableComponent out, java.util.List<String> texts,
			java.util.List<Style> styles) {
		boolean changed = false;
		for (int i = 0; i < texts.size(); i++) {
			String text = texts.get(i);
			String done = containsLetter(text) ? translateHologramText(text) : null;
			out.append(Component.literal(done != null ? done : text).setStyle(styles.get(i)));
			if (done != null) {
				changed = true;
			}
		}
		return changed;
	}

	/**
	 * 按「样式片段」重建：同一行里也可能有多段样式（例如 1,275 白字 与 1,500 红字删除线），
	 * 按行取样式只会保留行首那一段，删除线就丢了。扁平化后的每一段各自保留样式、各自翻译。
	 */
	private static Component rebuildHologramSpans(Component input) {
		java.util.List<Component> flat = input.toFlatList();
		if (flat.isEmpty()) {
			return null;
		}
		MutableComponent out = Component.empty();
		boolean changed = false;
		for (Component piece : flat) {
			String text = piece.getString();
			if (!containsLetter(text)) {
				// 价格/图标片段一个字节都不动，避免重建后丢掉红色删除线。
				out.append(piece);
				continue;
			}
			String done = translateHologramText(text);
			if (done != null) {
				out.append(Component.literal(done).setStyle(piece.getStyle()));
				changed = true;
			} else {
				out.append(piece);
			}
		}
		return changed ? out : null;
	}

	/**
	 * 按行重建悬浮牌文本，并把每行原来的颜色带上。
	 *
	 * <p>服务端把「名字 / 价格 / 折扣 / 点击购买」拼成一个组件，每行颜色不同；按行翻译时
	 * 必须先记下每行起始字符的样式（{@code toFlatList}），否则重建后整块会变成默认白色。
	 */
	private static Component rebuildHologramLines(Component input) {
		java.util.List<Component> flat = input.toFlatList();
		if (flat.isEmpty()) {
			return null;
		}
		StringBuilder all = new StringBuilder();
		java.util.List<int[]> spans = new java.util.ArrayList<>(flat.size());
		for (int i = 0; i < flat.size(); i++) {
			String piece = flat.get(i).getString();
			spans.add(new int[] { all.length(), all.length() + piece.length(), i });
			all.append(piece);
		}
		String text = all.toString();
		if (text.indexOf('\n') < 0) {
			return null;
		}
		String[] lines = text.split("\n", -1);
		MutableComponent out = Component.empty();
		boolean changed = false;
		int offset = 0;
		for (int line = 0; line < lines.length; line++) {
			Style style = styleAt(flat, spans, offset);
			String translated = translateHologramLine(lines[line]);
			// 换行本身要重新塞回去：toFlatList 分出来的片段不含行尾的 \n，
			// 漏掉它会把「名字 / 价格 / 折扣 / 点击购买」全挤成一行。
			out.append(Component.literal("\n").setStyle(style));
			if (translated != null) {
				out.append(Component.literal(translated).setStyle(style));
				changed = true;
			} else {
				out.append(Component.literal(lines[line]).setStyle(style));
			}
			offset += lines[line].length() + 1;
		}
		return changed ? out : null;
	}

	/** 取整体文本里 {@code offset} 处字符的样式。 */
	private static Style styleAt(java.util.List<Component> flat, java.util.List<int[]> spans, int offset) {
		for (int i = 0; i < spans.size(); i++) {
			int[] span = spans.get(i);
			if (offset >= span[0] && offset < span[1]) {
				return flat.get(span[2]).getStyle();
			}
		}
		return flat.get(flat.size() - 1).getStyle();
	}

	/** 把多行拼成一句后再翻：有定稿词条或整句译文就返回，否则 null 走逐行。 */
	private static String translateWholeSentence(String multiline) {
		try {
			StringBuilder joined = new StringBuilder(multiline.length());
			for (String raw : multiline.split("\n", -1)) {
				String part = raw.trim();
				if (part.isEmpty()) {
					continue;
				}
				if (joined.length() > 0) {
					joined.append(' ');
				}
				joined.append(part);
			}
			String sentence = joined.toString();
			if (sentence.isEmpty()) {
				return null;
			}
			String zh = Translator.lookup(sentence);
			if (zh == null || !containsCjk(zh)) {
				String candidate = com.orqol.lingua.LinguaPort.translateString(sentence);
				if (candidate != null && containsCjk(candidate) && !candidate.equals(sentence)) {
					zh = candidate;
				}
			}
			return zh != null && containsCjk(zh) ? zh : null;
		} catch (Throwable ignored) {
			return null;
		}
	}
	/** 节点文本可能含多行：逐行翻译，未命中原样返回 null。 */
	private static String translateHologramText(String text) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		if (text.indexOf('\n') < 0) {
			return translateHologramLine(text);
		}
		String[] lines = text.split("\n", -1);
		StringBuilder out = new StringBuilder(text.length() + 16);
		boolean changed = false;
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) {
				out.append('\n');
			}
			String done = translateHologramLine(lines[i]);
			if (done == null) {
				out.append(lines[i]);
			} else {
				out.append(done);
				changed = true;
			}
		}
		return changed ? out.toString() : null;
	}

	/** 单行悬浮牌文本：词典 → 句式 → 叠加词典，全部按去掉首尾空白后的字符串匹配。 */
	/** 是否含至少一个 ASCII 字母：没有字母的片段（价格、倒计时纯数字）不需要翻译。 */
	private static boolean containsLetter(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
				return true;
			}
		}
		return false;
	}

	private static String translateHologramLine(String line) {
		if (hasGlyphCode(line) || tooMuchSpriteArt(line)) {
			return null;
		}
		String key = line.strip();
		if (key.isEmpty() || !containsLetter(key)) {
			// 价格行这种「数字 + 图标」的片段本来就没有可译内容，原样保留：
			// 重建它只会丢掉红色删除线，得不偿失。
			return null;
		}
		String hit = dict(key);
		if (hit != null) {
			return line.replace(key, hit);
		}
		// 世界悬浮牌常把标题写成全大写（FROZEN PEGASUS），词典里存的是标题大小写。
		hit = lookupLooseCase(key);
		if (hit != null) {
			return line.replace(key, hit);
		}
				// 宝箱标题常常是「图标字形 + 名称」：剥掉前导私用区字形，翻剩下的文字再拼回去。
		String glyphText = key;
		int lead = 0;
		while (lead < glyphText.length() && ((glyphText.charAt(lead) >= '\uE000' && glyphText.charAt(lead) <= '\uF8FF')
				|| glyphText.charAt(lead) == ' ')) {
			lead++;
		}
		if (lead > 0 && lead < glyphText.length()) {
			String rest = glyphText.substring(lead).strip();
			String restHit = dict(rest);
			if (restHit == null) {
				restHit = patternTranslate(rest);
			}
			if (restHit != null) {
				return line.replace(glyphText, glyphText.substring(0, lead) + restHit);
			}
		}String patterned = patternTranslate(key);
		if (patterned != null) {
			return line.replace(key, patterned);
		}
		String overlay = overlayFor(key);
		if (overlay != null) {
			return line.replace(key, overlay);
		}
		// 行内倒计时：Leaving in: 13d 12h 3m
		if (key.contains("d ") || key.contains("h ") || key.contains("m")) {
			String time = translateTimeLeft(key);
			if (time != null) {
				return line.replace(key, time);
			}
		}
		return null;
	}

	private static final java.util.regex.Pattern TIME_TOKEN =
		java.util.regex.Pattern.compile("(\\d+)d\\s*|(\\d+)h\\s*|(\\d+)m\\b");

	private static String translateTimeLeft(String key) {
		String out = key.replace("Leaving in:", "剩余时间：").replace("Leaving in", "剩余时间");
		java.util.regex.Matcher m = TIME_TOKEN.matcher(out);
		StringBuilder sb = new StringBuilder();
		boolean any = false;
		while (m.find()) {
			if (m.group(1) != null) {
				m.appendReplacement(sb, m.group(1) + "天");
				any = true;
			} else if (m.group(2) != null) {
				m.appendReplacement(sb, m.group(2) + "小时");
				any = true;
			} else if (m.group(3) != null) {
				m.appendReplacement(sb, m.group(3) + "分钟");
				any = true;
			}
		}
		if (!any) {
			return null;
		}
		m.appendTail(sb);
		return sb.toString();
	}

	public static Component translateMultiline(Component input) {
		if (input == null) {
			return null;
		}
		if (looksLikePlayerName(input.getString()) || PROTECTED.get().contains(input.getString())) {
			return input;
		}
		if (DRAW_PASSTHROUGH.get()) {
			return input;
		}
		String raw = input.getString();
		if (!raw.contains("\n")) {
			return translateDrawn(input);
		}
		Component whole = translateDrawn(input);
		if (whole != null && !whole.getString().equals(raw)) {
			return whole;
		}
		String[] lines = raw.split("\n", -1);
		Component out = Component.empty();
		boolean first = true;
		for (String line : lines) {
			if (!first) {
				out = out.copy().append(Component.literal("\n"));
			}
			first = false;
			String overlay = overlayFor(line);
			if (overlay == null) {
				overlay = patternTranslate(line);
			}
			Component piece;
			if (overlay != null) {
				piece = cjkComponent(overlay);
			} else {
				piece = translateDrawn(Component.literal(line));
			}
			out = out.copy().append(piece == null ? Component.literal(line) : piece);
		}
		return out;
	}

	/**
	 * 带数字的固定句式（等级面板的权益列表）：数字可变，词典整行匹配不到，这里按句式翻译。
	 *
	 * <p>例：{@code "- 350x350 Size" → "- 350x350 尺寸"}、{@code "- 16 Members" → "- 16 成员"}、
	 * {@code "PRO Rank" 原样显示}。只匹配**整行**的固定后缀，不做句中子串替换。
	 */
	private static final java.util.regex.Pattern RANK_BULLET = java.util.regex.Pattern.compile(
		"^- (\\d+(?:x\\d+)?) (Size|Members|Homes|Auctions|Hours|Outfits|Realms)$");
	private static final java.util.regex.Pattern RANK_TITLE = java.util.regex.Pattern.compile(
		"^([A-Za-z]+) Rank$");

	/** 带图标的价钱行：{@code "Price: <图标> 700"}。 */
	/** 套装折扣行：{@code "15% off the full outfit"}。 */
	private static final java.util.regex.Pattern OUTFIT_DISCOUNT =
		java.util.regex.Pattern.compile("^\\s*(\\d+)\\s*%\\s*off\\s+the\\s+full\\s+outfit\\s*$");

	/** 剩余时间：{@code "13d 12h 43m"} / {@code "2h 5m"}。 */
	private static final java.util.regex.Pattern TIME_LEFT =
		java.util.regex.Pattern.compile("^(?:(\\d+)d\\s*)?(?:(\\d+)h\\s*)?(?:(\\d+)m)?$");

	/** 库存行：{@code "308 of 400 left"} / {@code "308 / 400 left"}。 */
	private static final java.util.regex.Pattern STOCK_LEFT =
		java.util.regex.Pattern.compile(
			"(?i)^(?:only\\s+)?(\\d[\\d,]*)\\s*(?:of|/)\\s*(\\d[\\d,]*)\\s+(?:left|remaining)$");

	private static boolean isStockLine(String text) {
		if (text == null) {
			return false;
		}
		String key = text.trim();
		if (key.isEmpty()) return false;
		char first = key.charAt(0);
		return first == 'r' || first == 'R' ? REMAINING_LINE.matcher(key).matches()
			: (first == 'o' || first == 'O' || first >= '0' && first <= '9') && STOCK_LEFT.matcher(key).matches();
	}

	/** 限量版次：{@code "Edition #028 / 400"}；字面量 # 不能走 # 模板。 */
	private static final java.util.regex.Pattern EDITION_LINE =
		java.util.regex.Pattern.compile("(?i)^edition\\s*#\\s*(\\d+)\\s*/\\s*(\\d+)$");

	private static boolean isEditionLine(String text) {
		if (text == null) {
			return false;
		}
		String value = text.trim();
		return value.regionMatches(true, 0, "Edition", 0, 7) && EDITION_LINE.matcher(value).matches();
	}

	public static String editionLineTranslation(String text) {
		if (!isEditionLine(text)) {
			return null;
		}
		java.util.regex.Matcher matcher = EDITION_LINE.matcher(text.trim());
		return matcher.matches() ? "限量编号 " + matcher.group(1) + " / " + matcher.group(2) : null;
	}

	/** 宠物皮肤描述定式；缓存中 horse/wolf/cat/baby ghast + skin/finish 的同类句都走这里。 */
	private static final java.util.regex.Pattern PET_USE_FULL = java.util.regex.Pattern.compile(
		"(?i)^use this on your (" + PET_NAME + ") pet, or click its (skin|finish) slot in (\\S+) with it\\.?(?: edition #(\\d+) / (\\d+))?$");

	private static final java.util.regex.Pattern PET_USE_FIRST = java.util.regex.Pattern.compile(
		"(?i)^use this on your (" + PET_NAME + ") pet, or click$");

	private static final java.util.regex.Pattern PET_USE_SECOND = java.util.regex.Pattern.compile(
		"(?i)^its (skin|finish) slot in (\\S+) with it\\.?(?: edition #(\\d+) / (\\d+))?$");

	static String petUseName(String key) {
		var full = PET_USE_FULL.matcher(key);
		if (full.matches()) return full.group(1);
		var first = PET_USE_FIRST.matcher(key);
		return first.matches() ? first.group(1) : null;
	}

	// Never use a general word translation for a nickname or an already localized entity.
	private static String mobNameZh(String name) {
		if (name.isBlank() || containsCjk(name) || OriginalLabels.keep(name)) return null;
		String key = "Mob: " + name;
		String mob = dictionaryExact(key);
		if (mob == null) mob = lookupLooseCase(key);
		return mob != null && mob.startsWith("生物：") && mob.length() > 3 ? mob.substring(3) : null;
	}

	private static String petNameZh(String pet) {
		return switch (pet.trim().toLowerCase(java.util.Locale.ROOT)) {
			case "horse" -> "马";
			case "wolf" -> "狼";
			case "cat" -> "猫";
			case "baby ghast" -> "幼年恶魂";
			case "frozen pegasus" -> "冰霜飞马";
			default -> {
				String name = mobNameZh(pet);
				yield name != null ? name : pet;
			}
		};
	}

	private static String petSlotZh(String slot) {
		return switch (slot.trim().toLowerCase(java.util.Locale.ROOT)) {
			case "skin" -> "皮肤";
			case "finish" -> "炫彩";
			default -> null;
		};
	}

	/** 只翻译已识别的说明句式，保留已本地化或自定义的宠物名。 */
	public static String petUseTranslation(String text) {
		if (text == null) {
			return null;
		}
		String key = text.trim();
		if (!key.regionMatches(true, 0, "Use this on your ", 0, "Use this on your ".length())
				&& !key.regionMatches(true, 0, "Its ", 0, "Its ".length())) {
			return null;
		}
		java.util.regex.Matcher full = PET_USE_FULL.matcher(key);
		if (full.matches()) {
			String petZh = petNameZh(full.group(1));
			String slotZh = petSlotZh(full.group(2));
			if (slotZh == null) {
				return null;
			}
			String zh = "将它用于" + petZh + "宠物，或手持它在 " + full.group(3)
				+ " 中点击该宠物的" + slotZh + "槽。";
			return full.group(4) == null ? zh
				: zh + "限量编号 " + full.group(4) + " / " + full.group(5);
		}
		java.util.regex.Matcher first = PET_USE_FIRST.matcher(key);
		if (first.matches()) {
			String petZh = petNameZh(first.group(1));
			return "将它用于" + petZh + "宠物，或手持它";
		}
		java.util.regex.Matcher second = PET_USE_SECOND.matcher(key);
		if (second.matches()) {
			String slotZh = petSlotZh(second.group(1));
			if (slotZh == null) {
				return null;
			}
			String zh = "在 " + second.group(2) + " 中点击该宠物的" + slotZh + "槽。";
			return second.group(3) == null ? zh
				: zh + "限量编号 " + second.group(3) + " / " + second.group(4);
		}
		return null;
	}

	public static boolean isPetUseLine(String text) {
		return petUseTranslation(text) != null;
	}

	/**
	 * Custom dialog bodies (composer / pet screens) are mostly sprite glyphs plus short
	 * clickable labels.  LF deliberately leaves nodes with a ClickEvent untouched and the
	 * generic glyph guard skips the whole body, so those visible labels must be translated
	 * leaf-by-leaf here while keeping each leaf's click/hover style and icon fonts.
	 */
	public static Component translateDialogComponent(Component input) {
		if (input == null || !translationOn()) {
			return input;
		}
		// Keep this grid intact until DialogOverlay measures the actual glyphs. Replacing a
		// leaf now both shifts click targets and turns the Hat / Bass tracks into ordinary items.
		if (com.linguafranca.DjBoothText.isPanel(input)) return input;
		if (hasClickEvent(input)) {
			return translateDialogLeaves(input, false, null);
		}
		Component full = translate(input);
		if (full != null && !full.getString().equals(input.getString())) {
			return full;
		}
		Component leaves = translateDialogLeaves(input, false, null);
		return leaves == null ? input : leaves;
	}

	private static boolean hasClickEvent(Component input) {
		if (input == null) {
			return false;
		}
		if (input.getStyle().getClickEvent() != null) {
			return true;
		}
		for (Component sibling : input.getSiblings()) {
			if (hasClickEvent(sibling)) {
				return true;
			}
		}
		return false;
	}

	private static Component translateDialogLeaves(Component input, boolean inheritedClick,
			net.minecraft.network.chat.FontDescription inheritedFont) {
		if (input == null) {
			return null;
		}
		Style style = input.getStyle();
		boolean clickable = inheritedClick || style.getClickEvent() != null;
		net.minecraft.network.chat.FontDescription font =
			style.getFont() != null ? style.getFont() : inheritedFont;
		ComponentContents contents = input.getContents();
		MutableComponent out;
		if (contents instanceof PlainTextContents plain) {
			String text = plain.text();
			String zh = null;
			String glyph = decodeDialogGlyphs(text, font);
			String source = glyph != null ? glyph : text;
			if (!looksLikePlayerName(source)
					&& (containsAsciiLetter(source) || glyph != null)
					&& (clickable || text.length() <= 64 || glyph != null)) {
				zh = translateDialogLeaf(text, font, glyph);
			}
			out = Component.literal(zh != null ? zh : text)
				.setStyle(zh != null ? dialogCjkStyle(style) : style);
		} else {
			// Non-plain content is uncommon for these generated panels; preserve it rather
			// than flattening away translations/components.
			return input;
		}
		for (Component sibling : input.getSiblings()) {
			Component translated = translateDialogLeaves(sibling, clickable, font);
			if (translated != null) {
				out.append(translated);
			}
		}
		return out;
	}

	private static Style dialogCjkStyle(Style style) {
		net.minecraft.network.chat.FontDescription font = cjkStyle().getFont();
		return font == null ? style : style.withFont(font);
	}

	private static String translateDialogLeaf(String text,
			net.minecraft.network.chat.FontDescription font, String alreadyDecoded) {
		String source = alreadyDecoded != null ? alreadyDecoded : text;
		if (source == null || source.isEmpty() || !containsAsciiLetter(source)
				|| looksLikePlayerName(source) || PROTECTED.get().contains(source)) {
			return null;
		}
		String zh = dictionaryTemplate(source);
		if (zh == null || !containsCjk(zh)) {
			String t = translateText(source);
			if (t != null && !t.equals(source) && containsCjk(t)) {
				zh = t;
			} else {
				zh = null;
			}
		}
		if (zh == null) {
			String p = patternTranslate(source);
			if (p != null && !p.equals(source) && containsCjk(p)) {
				zh = p;
			}
		}
		if (zh == null && com.orqol.lingua.LinguaPort.ready()) {
			try {
				Component out = translate(Component.literal(source));
				if (out != null) {
					String t = out.getString();
					if (!t.equals(source) && containsCjk(t)) {
						zh = t;
					}
				}
			} catch (Throwable ignored) {
			}
		}
		return zh;
	}

	/**
	 * Origin Realms draws button/title labels as private-use glyphs from the
	 * server's {@code dialogs/pets} and {@code dialogs/composer} bitmap fonts.
	 * Each 94-codepoint text block is ASCII 33..126, with E04x spacing controls
	 * and E03x negative-advance controls. Decode those blocks back to the
	 * underlying English label so it can go through the normal dictionary.
	 */
	private static String decodeDialogGlyphs(String text,
			net.minecraft.network.chat.FontDescription font) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		boolean hasPrivateGlyph = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '\uE000' && c <= '\uF8FF') {
				hasPrivateGlyph = true;
				break;
			}
		}
		if (!hasPrivateGlyph) {
			return null;
		}
		int[] blocks = dialogGlyphBlocks(font);
		if (blocks == null) {
			return null;
		}
		StringBuilder decoded = new StringBuilder(text.length());
		boolean sawGlyph = false;
		for (int i = 0; i < text.length(); ) {
			int cp = text.codePointAt(i);
			i += Character.charCount(cp);
			if (cp == 0xE020 || (cp >= 0xE030 && cp <= 0xE038)) {
				continue;
			}
			if (cp >= 0xE040 && cp <= 0xE048) {
				decoded.append(' ');
				continue;
			}
			int mapped = -1;
			for (int block : blocks) {
				if (cp >= block && cp < block + 94) {
					mapped = cp - block + 33;
					break;
				}
			}
			if (mapped >= 0) {
				decoded.append((char) mapped);
				sawGlyph = true;
			} else if (cp < 0xE000 || cp > 0xF8FF) {
				decoded.appendCodePoint(cp);
			} else {
				// An icon or page glyph is mixed into the label; preserve the original
				// component rather than flattening the picture into broken text.
				return null;
			}
		}
		if (!sawGlyph) {
			return null;
		}
		String out = decoded.toString().replaceAll("\\s+", " ").trim();
		return containsAsciiLetter(out) ? out : null;
	}

	private static int[] dialogGlyphBlocks(net.minecraft.network.chat.FontDescription font) {
		String id = "";
		if (font instanceof net.minecraft.network.chat.FontDescription.Resource resource) {
			id = resource.id().getPath();
		}
		if (id.contains("composer")) {
			return new int[] {0xE1A0, 0xE200, 0xE280, 0xE300, 0xE380};
		}
		if (id.contains("pets")) {
			return new int[] {
				0xE200, 0xE260, 0xE2C0, 0xE320, 0xE380, 0xE3E0, 0xE440, 0xE4A0, 0xE500,
				0xE600, 0xE660, 0xE6C0, 0xE720, 0xE780, 0xE7E0, 0xE840, 0xE8A0, 0xE900
			};
		}
		return null;
	}

	/** Seller/Owner/Join date/Buy 等含“名字或日期变量”的完整 UI 行。 */
	private static final java.util.regex.Pattern FORMULA_SELLER_LINE =
		java.util.regex.Pattern.compile("(?i)^seller:\\s*(.+)$");
	private static final java.util.regex.Pattern FORMULA_OWNER_PLAYERS_LINE =
		java.util.regex.Pattern.compile("(?i)^owner:\\s*(\\S+)\\s+players:\\s*(\\d+)$");
	private static final java.util.regex.Pattern FORMULA_OWNER_LINE =
		java.util.regex.Pattern.compile("(?i)^owner:\\s*(.+)$");
	private static final java.util.regex.Pattern FORMULA_JOIN_DATE_LINE =
		java.util.regex.Pattern.compile(
			"(?i)^(-\\s*)?join date:\\s*([A-Za-z]+)\\s+(\\d{1,2}),\\s*(\\d{4})\\s*\\((\\d{1,2}:\\d{2})\\s*(am|pm)\\)$");
	private static final java.util.regex.Pattern FORMULA_BUY_FOR_LINE =
		java.util.regex.Pattern.compile("(?i)^buy\\s+(\\d[\\d,]*)\\s*x\\s+for\\s+([\\d,]+)$");
	private static final java.util.regex.Pattern FORMULA_VOLUME_LINE =
		java.util.regex.Pattern.compile("(?i)^vol\\s+(\\d+)$");
	private static final java.util.regex.Pattern FORMULA_BPM_LINE =
		java.util.regex.Pattern.compile("(?i)^(\\d+)\\s+bpm$");

	private static String monthZh(String month) {
		return switch (month.toLowerCase(java.util.Locale.ROOT)) {
			case "january" -> "1";
			case "february" -> "2";
			case "march" -> "3";
			case "april" -> "4";
			case "may" -> "5";
			case "june" -> "6";
			case "july" -> "7";
			case "august" -> "8";
			case "september" -> "9";
			case "october" -> "10";
			case "november" -> "11";
			case "december" -> "12";
			default -> null;
		};
	}

	public static String otherFormulaTranslation(String text) {
		if (text == null) {
			return null;
		}
		String key = text.trim();
		if (!key.regionMatches(true, 0, "Seller:", 0, "Seller:".length())
				&& !key.regionMatches(true, 0, "Owner:", 0, "Owner:".length())
				&& !key.regionMatches(true, 0, "Join date:", 0, "Join date:".length())
				&& !key.regionMatches(true, 0, "- Join date:", 0, "- Join date:".length())
				&& !key.regionMatches(true, 0, "Buy ", 0, "Buy ".length())
				&& !key.regionMatches(true, 0, "Vol ", 0, "Vol ".length())
				&& !key.regionMatches(true, key.length() - 4, " BPM", 0, 4)) {
			return null;
		}
		if (hasGlyphCode(text) || hasIconGlyph(text)) {
			return null;
		}
		if (key.regionMatches(true, 0, "Seller:", 0, "Seller:".length())) {
			java.util.regex.Matcher matcher = FORMULA_SELLER_LINE.matcher(key);
			return matcher.matches() ? "卖家：" + matcher.group(1).trim() : null;
		}
		if (key.regionMatches(true, 0, "Owner:", 0, "Owner:".length())) {
			java.util.regex.Matcher players = FORMULA_OWNER_PLAYERS_LINE.matcher(key);
			if (players.matches()) {
				return "所有者：" + players.group(1) + " 玩家：" + players.group(2);
			}
			java.util.regex.Matcher owner = FORMULA_OWNER_LINE.matcher(key);
			return owner.matches() ? "所有者：" + owner.group(1).trim() : null;
		}
		if (key.regionMatches(true, 0, "Join date:", 0, "Join date:".length())
				|| key.regionMatches(true, 0, "- Join date:", 0, "- Join date:".length())) {
			java.util.regex.Matcher matcher = FORMULA_JOIN_DATE_LINE.matcher(key);
			if (!matcher.matches()) {
				return null;
			}
			String month = monthZh(matcher.group(2));
			if (month == null) {
				return null;
			}
			int day = Integer.parseInt(matcher.group(3));
			String period = matcher.group(6).equalsIgnoreCase("am") ? "上午" : "下午";
			return (matcher.group(1) == null ? "" : "- ")
				+ "加入日期：" + matcher.group(4) + "年" + month + "月" + day + "日（"
				+ period + matcher.group(5) + "）";
		}
		if (key.regionMatches(true, 0, "Buy ", 0, "Buy ".length())) {
			java.util.regex.Matcher matcher = FORMULA_BUY_FOR_LINE.matcher(key);
			if (matcher.matches()) {
				return "购买 " + matcher.group(1) + " 个，花费 " + matcher.group(2);
			}
		}
		java.util.regex.Matcher volume = FORMULA_VOLUME_LINE.matcher(key);
		if (volume.matches()) {
			return "音量 " + volume.group(1);
		}
		java.util.regex.Matcher bpm = FORMULA_BPM_LINE.matcher(key);
		if (bpm.matches()) {
			return bpm.group(1) + " 拍/分";
		}
		return null;
	}

	/** Public narrow hook for the LF world-tooltip row fallback. */
	public static String stockLineTranslation(String text) {
		if (!isStockLine(text)) {
			return null;
		}
		return patternTranslate(text.trim());
	}

	private static final java.util.regex.Pattern STOCK_BREAK = java.util.regex.Pattern.compile("\\R");

	/** True when any line of a multi-line hologram is a stock-count line. */
	public static boolean containsStockLine(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		// Both stock formats require a number. Avoid compiling or splitting the
		// common single-line holograms, including icon-only labels.
		boolean digit = false;
		boolean multiline = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '0' && c <= '9') digit = true;
			if ((c >= '\n' && c <= '\r') || c == '\u0085' || c == '\u2028' || c == '\u2029') multiline = true;
			if (digit && multiline) break;
		}
		if (!digit) return false;
		if (!multiline) return isStockLine(text);
		for (String line : STOCK_BREAK.split(text, -1)) {
			if (isStockLine(line)) {
				return true;
			}
		}
		return false;
	}

	/** 库存行：{@code "Remaining: 308 / 400"}。 */
	private static final java.util.regex.Pattern REMAINING_LINE =
		java.util.regex.Pattern.compile(
			"(?i)^remaining:\\s*(\\d[\\d,]*)\\s*/\\s*(\\d[\\d,]*)$");

	/** 购买按钮的说明：{@code "Buy 海盗套装 for <图标> 2,423"}。 */
	private static final java.util.regex.Pattern BUY_FOR =
		java.util.regex.Pattern.compile("^Buy (.+) for (.+)$");
	/** 只有 "Buy" 的标题行（按钮 tooltip 首行）。 */
	private static final java.util.regex.Pattern BUY_ONLY =
		java.util.regex.Pattern.compile("^Buy$");

	/** 配方面板标题：{@code "Recipes: Block of Gravitite"}。 */
	private static final java.util.regex.Pattern RECIPE_TITLE =
		java.util.regex.Pattern.compile("^Recipes:\\s*(.+)$");
	/** 带省略号的配方标题：{@code "Recipes: Bewitched Splash Poti..."}。 */
	private static final java.util.regex.Pattern PRICE_LINE =
		java.util.regex.Pattern.compile("^Price:\\s*(.+)$");
	/** 操作提示行：{@code "- Right-Click to Preview"}。 */
	private static final java.util.regex.Pattern CLICK_HINT =
		java.util.regex.Pattern.compile("^- (Left|Right|Shift)-Click to (.+)$");
	/** 领域信息行：{@code "Owner: mayor_mayo"}——玩家名必须原样保留。 */
	private static final java.util.regex.Pattern OWNER_LINE =
		java.util.regex.Pattern.compile("^Owner:\\s*(.+)$");
	private static final java.util.regex.Pattern SELLER_LINE =
		java.util.regex.Pattern.compile("^Seller:\\s*(.+)$");
	private static final java.util.regex.Pattern BY_LINE =
		java.util.regex.Pattern.compile("^By\\s+(.+)$");
	/** 在线人数行：{@code "Players: 4"}（数字可变，词典整行匹配不到）。 */
	private static final java.util.regex.Pattern PLAYERS_LINE =
		java.util.regex.Pattern.compile("^Players:\\s*(\\d+)$");
	/** 宝箱内容提示：{@code "Gives 3 items when opened"}。 */
	private static final java.util.regex.Pattern GIVES_ITEMS =
		java.util.regex.Pattern.compile("^Gives\\s+(\\d+)\\s+items?\\s+when\\s+opened$");
	/** 动作收藏提示：{@code "- Right-Click to Change Favorite 3"}（序号可变）。 */
	private static final java.util.regex.Pattern CHANGE_FAVORITE =
		java.util.regex.Pattern.compile("^- (Left|Right|Shift)-Click to Change Favorite\\s*(\\d*)$");
	/** 装扮来源行：{@code "2023 Spring Exclusive" / "Business Crate Exclusive"}。 */
	private static final java.util.regex.Pattern EXCLUSIVE_SUFFIX =
		java.util.regex.Pattern.compile("^(.+?) Exclusive$");
	/** 来源说明行：{@code "Comes with the Flute cosmetic"}（the 可省）。 */
	private static final java.util.regex.Pattern COMES_WITH_COSMETIC =
		java.util.regex.Pattern.compile("(?i)^Comes with (?:the )?(.+?) cosmetic$");
	/** 当前佩戴动作：{@code "Currently: ꑲ Banished"}。 */
	private static final java.util.regex.Pattern CURRENTLY_LINE =
		java.util.regex.Pattern.compile("^Currently:\\s*(.+)$");
	private static final java.util.regex.Pattern LINKED_GESTURE_LINE =
		java.util.regex.Pattern.compile("^Linked Gesture:\\s*(.+)$");
	/** 动作收藏槽位标头：{@code "Favorite 5"}。 */
	private static final java.util.regex.Pattern FAVORITE_SLOT =
		java.util.regex.Pattern.compile("^Favorite\\s+(\\d+)$");
	/** 停止更换动作：{@code "- Left-Click to Stop Changing"}。 */
	private static final java.util.regex.Pattern STOP_CHANGING =
		java.util.regex.Pattern.compile("^- (Left|Right|Shift)-Click to Stop Changing$");
	/** 设为收藏：{@code "- Left-Click to Set as Favorite 1"}（序号可变）。 */
	private static final java.util.regex.Pattern SET_FAVORITE =
		java.util.regex.Pattern.compile("^- (Left|Right|Shift)-Click to Set as Favorite\\s*(\\d*)$");
	/** 动作动词（左键/右键提示的第二段用）。 */
	private static final java.util.Map<String, String> ACTION_VERBS = java.util.Map.ofEntries(
		java.util.Map.entry("Change", "更换"), java.util.Map.entry("Select", "选择"),
		java.util.Map.entry("Toggle", "开关"), java.util.Map.entry("Equip", "装备"),
		java.util.Map.entry("Unequip", "卸下"), java.util.Map.entry("Remove", "移除"),
		java.util.Map.entry("Add", "添加"), java.util.Map.entry("Open", "打开"),
		java.util.Map.entry("View", "查看"), java.util.Map.entry("Preview", "预览"),
		java.util.Map.entry("Customize", "自定义"), java.util.Map.entry("Cycle", "切换"),
		java.util.Map.entry("Edit", "编辑"), java.util.Map.entry("Pin", "置顶"),
		java.util.Map.entry("Unpin", "取消置顶"), java.util.Map.entry("Visit", "访问"),
		java.util.Map.entry("Buy", "购买"),
		java.util.Map.entry("Sell", "出售"), java.util.Map.entry("Redeem", "兑换"),
		java.util.Map.entry("Claim", "领取"), java.util.Map.entry("Withdraw", "取出"),
		java.util.Map.entry("Apply", "应用"), java.util.Map.entry("Reset", "重置"),
		java.util.Map.entry("Place", "放置"), java.util.Map.entry("Use", "使用"));

	/** 装扮类名词（用于「动词 + 名词」自动拼装）。 */
	private static final java.util.Map<String, String> COSMETIC_NOUNS = java.util.Map.ofEntries(
		java.util.Map.entry("Balloon", "气球"), java.util.Map.entry("Prop", "道具"),
		java.util.Map.entry("Back Swag", "背饰"), java.util.Map.entry("Badge", "徽章"),
		java.util.Map.entry("Hat", "帽子"), java.util.Map.entry("Pet", "宠物"),
		java.util.Map.entry("Wings", "翅膀"), java.util.Map.entry("Gesture", "动作"),
		java.util.Map.entry("Finish", "炫彩"), java.util.Map.entry("Skin", "皮肤"),
		java.util.Map.entry("Cosmetic", "饰品"), java.util.Map.entry("Cosmetic Slot", "饰品槽"),
		java.util.Map.entry("Emote", "表情"), java.util.Map.entry("Trail", "尾迹"),
		java.util.Map.entry("Mount", "坐骑"), java.util.Map.entry("Aura", "光环"),
		java.util.Map.entry("Cape", "披风"), java.util.Map.entry("Crown", "王冠"),
		java.util.Map.entry("Tiara", "头冠"), java.util.Map.entry("Mask", "面具"),
		java.util.Map.entry("Glasses", "眼镜"), java.util.Map.entry("Helmet", "头盔"),
		java.util.Map.entry("Boots", "靴子"), java.util.Map.entry("Emblem", "纹章"));

	/** 外观币名字里的常见词（按词组合，避免为每个「X Finish Token」单独加整句）。 */
	private static final java.util.Map<String, String> FINISH_WORDS = java.util.Map.ofEntries(
		java.util.Map.entry("Matrix", "矩阵"), java.util.Map.entry("Twisted", "缠绕"),
		java.util.Map.entry("Helmet", "头盔"), java.util.Map.entry("Molten", "熔岩"),
		java.util.Map.entry("Bubble", "气泡"), java.util.Map.entry("Galaxy", "星河"),
		java.util.Map.entry("Iridescent", "虹彩"), java.util.Map.entry("Glitch", "故障"),
		java.util.Map.entry("Faded", "渐隐"), java.util.Map.entry("Rainbow", "彩虹"),
		java.util.Map.entry("Chrome", "铬质"), java.util.Map.entry("Knight", "骑士"),
		java.util.Map.entry("Mantis", "螳螂"), java.util.Map.entry("Eyeball", "眼球"),
		java.util.Map.entry("Crystal", "水晶"), java.util.Map.entry("Crown", "王冠"),
		java.util.Map.entry("Baseball", "棒球"), java.util.Map.entry("Cap", "帽子"),
		java.util.Map.entry("Gauntlets", "护手"), java.util.Map.entry("Hot Air Balloon", "热气球"),
		java.util.Map.entry("Fish Bowl", "鱼缸"), java.util.Map.entry("Sprout", "嫩芽"),
		java.util.Map.entry("Hair", "发型"), java.util.Map.entry("Mask", "面具"),
		java.util.Map.entry("Wings", "翅膀"), java.util.Map.entry("Tiara", "头冠"),
		java.util.Map.entry("Crownless", "无冠"), java.util.Map.entry("Ribbonless", "无缎带"));

	/** 装扮币的基础名：整条查词典，否则按词组合（每个词都要有译文）。 */
	/**
	 * 这条绘制文本“值得翻译”吗：必须像一句自然语言（≥3 个英文字母、图标占比 ≤25%）。
	 *
	 * <p>服务端 UI 的面板/边框/槽位贴图是用**纯字形序列**画的（没有字母）；此前翻译层会把这些
	 * 字形当文本重画，字体一换面板就整块消失。这条判据是所有绘制接缝的统一闸门。
	 */
	/** 聊天行的句尾/句首模板：传送提示、领域名。 */
	private static String chatPattern(String text) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		java.util.regex.Matcher m = java.util.regex.Pattern
			.compile("^Teleporting to (.+)'s realm\\.{3}$").matcher(text);
		if (m.find()) {
			return "正在传送至 " + m.group(1) + " 的领域……";
		}
		m = java.util.regex.Pattern.compile("^Teleporting to (.+)\\.{3}$").matcher(text);
		if (m.find()) {
			return "正在传送至 " + m.group(1) + "……";
		}
		m = java.util.regex.Pattern.compile("^Teleport request sent to (.+)!$").matcher(text);
		if (m.find()) {
			return "已向 " + m.group(1) + " 发送传送请求！";
		}
		m = java.util.regex.Pattern.compile("^(.+)'s Realm$").matcher(text);
		if (m.find()) {
			return m.group(1) + " 的领域";
		}
		return null;
	}

	/**
	 * 聊天行专用翻译：不套用 tooltip/HUD 的整行守卫（聊天行常带多个段位图标，
	 * 走 rebuild 会被 countIconGlyphs / hud 字体守卫整行跳过），逐段落翻译、图标段原样。
	 */
	/**
	 * 系统提示/NPC 台词用的「固定翻译」：只查 OR+ 定稿词库与本地学习库，
	 * 绝不请求 AI、也不写学习库。返回 null 表示没有任何可翻的内容。
	 */
	public static Component translateChatFixed(Component source) {
		if (source == null) {
			return null;
		}
		NO_LEARN.set(Boolean.TRUE);
		try {
			MutableComponent out = Component.empty().withStyle(source.getStyle());
			boolean changed = false;
			for (Component leaf : source.toFlatList()) {
				if (leaf == null) {
					continue;
				}
				String text = leaf.getString();
				if (text.isEmpty()) {
					continue;
				}
				boolean glyphOnly = countIconGlyphs(text) > 0 && !text.matches("(?s).*[A-Za-z].*");
				if (glyphOnly) {
					out.append(leaf);
					continue;
				}
				String translated = translateText(text);
				if (translated == null || translated.equals(text)) {
					translated = patternTranslate(text);
				}
				if (translated == null || translated.equals(text)) {
					out.append(leaf);
					continue;
				}
				Style style = leaf.getStyle();
				if (containsCjk(translated)) {
					style = style.withFont(translationFont(style.getFont()));
				}
				out.append(Component.literal(translated).withStyle(style));
				changed = true;
			}
			return changed ? out : source;
		} finally {
			NO_LEARN.set(Boolean.FALSE);
		}
	}

	public static Component translateChat(Component source) {
		Component lfChat = com.orqol.lingua.LinguaPort.translateComponent(source);
		if (lfChat != null) {
			return lfChat;
		}
		if (source == null) {
			return null;
		}
		MutableComponent out = Component.empty().withStyle(source.getStyle());
		boolean changed = false;
		for (Component leaf : source.toFlatList()) {
			if (leaf == null) {
				continue;
			}
			String text = leaf.getString();
			if (text.isEmpty()) {
				continue;
			}
			boolean glyphOnly = countIconGlyphs(text) > 0 && !text.matches("(?s).*[A-Za-z].*");
			if (glyphOnly) {
				out.append(leaf);
				continue;
			}
			String translated = translateText(text);
			if (translated == null || translated.equals(text)) {
				translated = patternTranslate(text);
			}
			if (translated == null || translated.equals(text)) {
				translated = chatPattern(text);
			}
			if (translated == null || translated.equals(text)) {
				out.append(leaf);
				continue;
			}
			Style style = leaf.getStyle();
			if (containsCjk(translated)) {
				style = style.withFont(translationFont(style.getFont()));
			}
			out.append(Component.literal(translated).withStyle(style));
			changed = true;
		}
		return changed ? out : source;
	}

	public static boolean isTranslatableUiText(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		int letters = 0;
		int icons = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
				letters++;
			} else if (isIconChar(c)) {
				icons++;
			}
		}
		return letters >= 3 && icons * 4 <= text.length();
	}

	/** 把服务端常用的“特殊空格”（NBSP/窄空格等）归一成普通空格，避免 CJK 字体里画成方块。 */
	private static String cleanSpaces(String text) {
		if (text == null) {
			return null;
		}
		String cleaned = text.replace('\u00A0', ' ').replace('\u2007', ' ').replace('\u202F', ' ')
			.replace('\u2009', ' ').replace('\u200A', ' ');
		// 零宽/格式字符在像素字体里会画成方块，直接去掉。
		StringBuilder out = new StringBuilder(cleaned.length());
		for (int i = 0; i < cleaned.length(); i++) {
			char c = cleaned.charAt(i);
			if (c == '\u200B' || c == '\u200C' || c == '\u200D' || c == '\uFEFF') {
				continue;
			}
			out.append(c);
		}
		return out.toString();
	}

	private static String translateFinishBase(String base) {
		String whole = DICTIONARY.get(base);
		if (whole != null && containsCjk(whole)
				&& !whole.contains("令牌") && !whole.endsWith("炫彩代币")) {
			return whole;
		}
		String[] words = base.split(" ");
		StringBuilder out = new StringBuilder();
		int i = 0;
		while (i < words.length) {
			String matched = null;
			int consumed = 1;
			// 最长短语优先：4 → 3 → 2 词。只试 2 词时 `Hot Air Balloon`（3 词）永远匹配不到，
			// 4/5/6 词的时装名就会整条退回英文（2026-12-08 实测：Galaxy Hot Air Balloon 拼不出）。
			for (int span = Math.min(4, words.length - i); span >= 2; span--) {
				StringBuilder phrase = new StringBuilder();
				for (int j = 0; j < span; j++) {
					if (j > 0) {
						phrase.append(' ');
					}
					phrase.append(words[i + j]);
				}
				matched = lookupWord(phrase.toString());
				if (matched != null) {
					consumed = span;
					break;
				}
			}
			if (matched == null) {
				matched = lookupWord(words[i]);
			}
			if (matched == null) {
				return null;
			}
			out.append(matched);
			i += consumed;
		}
		return out.toString();
	}

	private static String lookupWord(String word) {
		String direct = DICTIONARY.get(word);
		if (direct != null && containsCjk(direct)) {
			return direct;
		}
		String known = FINISH_WORDS.get(word);
		if (known != null) {
			return known;
		}
		return COSMETIC_NOUNS.get(word);
	}

	/** 动作里常见的介词短语（{@code "in this color"} 这类）。 */
	private static final java.util.Map<String, String> ACTION_SUFFIXES = java.util.Map.ofEntries(
		java.util.Map.entry("in this color", "此颜色"),
		java.util.Map.entry("in this colour", "此颜色"),
		java.util.Map.entry("in that color", "该颜色"),
		java.util.Map.entry("in this style", "此风格"),
		java.util.Map.entry("in this finish", "此炫彩"),
		java.util.Map.entry("with this color", "使用此颜色"),
		java.util.Map.entry("with this colour", "使用此颜色"),
		java.util.Map.entry("on this item", "在此物品上"),
		java.util.Map.entry("to your Profile", "到你的个人资料"),
		java.util.Map.entry("to Profile", "到个人资料"),
		java.util.Map.entry("for Free", "免费"));

	private static String translateCosmeticNoun(String noun) {
		String direct = DICTIONARY.get(noun);
		if ((direct == null || !containsCjk(direct)) && noun != null) {
			direct = DICTIONARY.get(noun.toLowerCase(java.util.Locale.ROOT));
		}
		if (direct != null && containsCjk(direct)) {
			return direct;
		}
		String known = COSMETIC_NOUNS.get(noun);
		if (known != null) {
			return known;
		}
		return null;
	}

	private static String actionVerb(String verb) {
		if (verb == null || verb.isEmpty()) {
			return null;
		}
		String hit = ACTION_VERBS.get(verb);
		if (hit != null) {
			return hit;
		}
		for (java.util.Map.Entry<String, String> entry : ACTION_VERBS.entrySet()) {
			if (entry.getKey().equalsIgnoreCase(verb)) {
				return entry.getValue();
			}
		}
		return null;
	}

	/**
	 * 动作短语：先查整条，再按「动词 + 名词」拆开拼（{@code "Change Balloon"} → 更换气球，
	 * {@code "Select Back Swag"} → 选择背饰）。
	 */
	private static String translateAction(String action) {
		if (action == null || action.isBlank()) {
			return null;
		}
		String raw = action.trim();
		String trailing = "";
		while (!raw.isEmpty() && ".,!?;:".indexOf(raw.charAt(raw.length() - 1)) >= 0) {
			trailing = raw.charAt(raw.length() - 1) + trailing;
			raw = raw.substring(0, raw.length() - 1).trim();
		}
		if (raw.isEmpty()) {
			return null;
		}
		// 动作来自服务端英文原句，落到中文后把句末英文标点换成中文标点。
		trailing = trailing.replace("!", "！").replace("?", "？")
			.replace(",", "，").replace(";", "；").replace(":", "：").replace(".", "。");
		String whole = DICTIONARY.get(raw);
		if (whole == null || !containsCjk(whole)) {
			whole = lookupLooseCase(raw);
		}
		if (whole != null && containsCjk(whole)) {
			return whole + trailing;
		}
		// 光杆动词（{@code "Left-Click to Select"}）：直接查动词表。
		String soloVerb = actionVerb(raw);
		if (soloVerb != null) {
			return soloVerb + trailing;
		}
		String nounPhrase = raw;
		String verb = null;
		int space = raw.indexOf(' ');
		if (space > 0) {
			String first = raw.substring(0, space);
			String mapped = actionVerb(first);
			if (mapped != null) {
				verb = mapped;
				nounPhrase = raw.substring(space + 1).trim();
			}
		}
		String noun = translateCosmeticNoun(nounPhrase);
		if (verb != null && noun != null) {
			return verb + noun + trailing;
		}
		if (verb != null) {
			String suffix = ACTION_SUFFIXES.get(nounPhrase);
			if (suffix != null) {
				return verb + suffix + trailing;
			}
		}
		// 名词短语本身是「装扮 + 介词」的形式时，再拆一层。
		int innerSpace = nounPhrase.indexOf(' ');
		if (innerSpace > 0) {
			String head = translateCosmeticNoun(nounPhrase.substring(0, innerSpace));
			String tail = ACTION_SUFFIXES.get(nounPhrase.substring(innerSpace + 1).trim());
			if (head != null && tail != null) {
				return (verb == null ? "" : verb) + head + tail + trailing;
			}
		}
		return noun == null ? null : noun + trailing;
	}

	/**
	 * 通用左右键提示：{@code "[- ]Left-Click to <动作>"} / {@code "Right-Click to …"} /
	 * {@code "Shift-Click to …"}。
	 *
	 * <p>拆成「按键 + 动作」两段：动作部分只要词典里有译文就能整行翻出来，
	 * 不需要为每个动作单独登记一整句。
	 */
	private static final java.util.regex.Pattern CLICK_TO_LEFT =
		java.util.regex.Pattern.compile("^(?:-\\s*)?Left-Click to (.+)$");
	private static final java.util.regex.Pattern CLICK_TO_RIGHT =
		java.util.regex.Pattern.compile("^(?:-\\s*)?Right-Click to (.+)$");
	private static final java.util.regex.Pattern CLICK_TO_SHIFT =
		java.util.regex.Pattern.compile("^(?:-\\s*)?Shift-Click to (.+)$");
	/**
	 * 所有点击提示的前缀：Left/Right/Shift-Click、Shift+Left/Right-Click，
	 * 以及缓存里出现过的小写形式。
	 */
	private static final java.util.regex.Pattern CLICK_TO_ANY =
		java.util.regex.Pattern.compile(
			"(?i)^(?:-\\s*)?(?:(Shift)\\+)?(Left|Right|Shift)(?:-Click|-click|\\+Click|\\+click)"
				+ "\\s+(?:to\\s*)?(.+)$");

	private static String clickPrefix(String modifier, String button) {
		String mod = modifier == null ? "" : modifier;
		String key = button == null ? "" : button;
		if (key.equalsIgnoreCase("Shift")) {
			return "Shift+左键";
		}
		String direction = key.equalsIgnoreCase("Right") ? "右键" : "左键";
		return mod.isEmpty() ? direction : "Shift+" + direction;
	}

	/** {@code "<装扮> Cosmetic Slot"} → 「<装扮>装扮槽」。 */
	private static final java.util.regex.Pattern COSMETIC_SLOT_LINE =
		java.util.regex.Pattern.compile("^(.+?)\\s+Cosmetic Slot$");

	private static String translateClickTo(String text, String button) {
		java.util.regex.Matcher matcher = java.util.regex.Pattern
			.compile("^(?:-\\s*)?(Left|Right|Shift)-Click to (.+)$").matcher(text);
		if (!matcher.matches()) {
			return null;
		}
		// 必须核对是哪一种按键：之前正则不区分 Left/Right/Shift，而调用方先试「左键」，
		// 结果任何右键提示都被贴上「左键」前缀（用户实测「两个左键」）。
		String expected = switch (button) {
			case "左键" -> "Left";
			case "右键" -> "Right";
			case "Shift+左键" -> "Shift";
			default -> null;
		};
		if (expected == null || !expected.equals(matcher.group(1))) {
			return null;
		}
		String action = translateAction(matcher.group(2).trim());
		if (action == null || !containsCjk(action)) {
			return null;
		}
		return button + action;
	}

	/** 外观币：{@code "<装扮名> Finish Token"}，装扮名已在词典里时自动补「炫彩代币」。 */
	private static final java.util.regex.Pattern FINISH_TOKEN_LINE =
		java.util.regex.Pattern.compile("^(.+?)\\s+Finish Token$");
	/** 英文日期：{@code "January 15, 2021 (08:59 PM)"}（可带时间括注）。 */
	private static final java.util.regex.Pattern ENGLISH_DATE =
		java.util.regex.Pattern.compile(
			"^(January|February|March|April|May|June|July|August|September|October|November|December)\\s+(\\d{1,2}),\\s*(\\d{4})(.*)$");
	private static final java.util.Map<String, String> MONTHS = java.util.Map.ofEntries(
		java.util.Map.entry("January", "1 月"), java.util.Map.entry("February", "2 月"),
		java.util.Map.entry("March", "3 月"), java.util.Map.entry("April", "4 月"),
		java.util.Map.entry("May", "5 月"), java.util.Map.entry("June", "6 月"),
		java.util.Map.entry("July", "7 月"), java.util.Map.entry("August", "8 月"),
		java.util.Map.entry("September", "9 月"), java.util.Map.entry("October", "10 月"),
		java.util.Map.entry("November", "11 月"), java.util.Map.entry("December", "12 月"));	/** 相对时间数值：{@code "1 month and 27 days ago"} / {@code "1 year and 9 months ago"}。 */
	private static final java.util.regex.Pattern AGO_YEARS_MONTHS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+years?\\s+and\\s+(\\d+)\\s+months?(\\s+ago)?$");
	private static final java.util.regex.Pattern AGO_MONTHS_DAYS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+months?\\s+and\\s+(\\d+)\\s+days?(\\s+ago)?$");
	private static final java.util.regex.Pattern AGO_YEARS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+years?(\\s+ago)?$");
	private static final java.util.regex.Pattern AGO_MONTHS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+months?(\\s+ago)?$");
	private static final java.util.regex.Pattern AGO_DAYS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+days?(\\s+ago)?$");
	private static final java.util.regex.Pattern LAST_ONLINE_LINE =
		java.util.regex.Pattern.compile("^Last Online:\\s*(.+)$");
	private static final java.util.regex.Pattern JOINED_LINE =
		java.util.regex.Pattern.compile("^Joined:\\s*(.+)$");	/** 剩余时间数值：{@code "1 day and 23 hours"} / {@code "5 hours and 12 minutes"}。 */
	private static final java.util.regex.Pattern DURATION_DAYS_HOURS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+days?\\s+and\\s+(\\d+)\\s+hours?$");
	private static final java.util.regex.Pattern DURATION_HOURS_MINUTES =
		java.util.regex.Pattern.compile("^(\\d+)\\s+hours?\\s+and\\s+(\\d+)\\s+minutes?$");
	private static final java.util.regex.Pattern DURATION_DAYS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+days?$");
	private static final java.util.regex.Pattern DURATION_HOURS =
		java.util.regex.Pattern.compile("^(\\d+)\\s+hours?$");
	private static final java.util.regex.Pattern DURATION_SECONDS =
		java.util.regex.Pattern.compile("^(\\d+) seconds?$", java.util.regex.Pattern.CASE_INSENSITIVE);
	private static final java.util.regex.Pattern RECIPE_VALUE =
		java.util.regex.Pattern.compile("(?i)^(?:Cooks in (\\d+(?:\\.\\d+)?)s|Gives (\\d+(?:\\.\\d+)?) experience)$");
	private static final java.util.regex.Pattern DURATION_MINUTES =
		java.util.regex.Pattern.compile("^(\\d+)\\s+minutes?$");	/** 动作名后的槽位标记：{@code "气球浮空 (Slot 2)"}。 */
	private static final java.util.regex.Pattern SLOT_SUFFIX =
		java.util.regex.Pattern.compile("^(.+?)\\s*\\(Slot\\s*(\\d+)\\)$");
	/** 不带按键前缀的提示：{@code "Click to Purchase"}。 */
	/** 动词查表的小写别名：服务端同一动作可能写成 "Auctions" 也可能写成 "auctions"。 */
	private static volatile java.util.Map<String, String> clickVerbsLower;

	private static String clickVerb(String verb) {
		String hit = CLICK_VERBS.get(verb);
		if (hit != null) {
			return hit;
		}
		java.util.Map<String, String> lower = clickVerbsLower;
		if (lower == null) {
			lower = new java.util.HashMap<>();
			for (java.util.Map.Entry<String, String> entry : CLICK_VERBS.entrySet()) {
				lower.putIfAbsent(entry.getKey().toLowerCase(java.util.Locale.ROOT), entry.getValue());
			}
			clickVerbsLower = lower;
		}
		return lower.get(verb.toLowerCase(java.util.Locale.ROOT));
	}
	private static final java.util.regex.Pattern CLICK_HINT_BARE =
		java.util.regex.Pattern.compile("^Click to (.+)$");

	private static final java.util.Map<String, String> CLICK_VERBS = java.util.Map.ofEntries(
		java.util.Map.entry("Preview", "预览"),
		java.util.Map.entry("Customize", "自定义"),
		java.util.Map.entry("Save to Slot", "保存到槽位"),
		java.util.Map.entry("Open Listing", "打开商品"),
		java.util.Map.entry("Edit Member", "编辑成员"),
		java.util.Map.entry("Add Badge", "添加徽章"),
		java.util.Map.entry("Change Badge", "更换徽章"),
		java.util.Map.entry("Remove Badge", "移除徽章"),
		java.util.Map.entry("View user's auctions", "查看该玩家的拍卖"),
		java.util.Map.entry("View user's fuctions", "查看该玩家的拍卖"),
		java.util.Map.entry("View user's Auctions", "查看该玩家的拍卖"),
		java.util.Map.entry("View user's Fuctions", "查看该玩家的拍卖"),
		java.util.Map.entry("Save", "保存"),
		java.util.Map.entry("Inspect", "查看"),
		java.util.Map.entry("Delete", "删除"),
		java.util.Map.entry("Remove", "移除"),
		java.util.Map.entry("Visit", "访问"),
		java.util.Map.entry("Pin", "置顶"),
		java.util.Map.entry("Equip", "装备"),
		java.util.Map.entry("Unequip", "卸下"),
		java.util.Map.entry("Teleport", "传送"),
		java.util.Map.entry("View Profile", "查看资料"),
		java.util.Map.entry("View Crate", "查看宝箱"),
		java.util.Map.entry("View Cosmetic", "查看饰品"),
		java.util.Map.entry("View Gesture", "查看动作"),
		java.util.Map.entry("Change Hat", "更换帽子"),
		java.util.Map.entry("Change Prop", "更换道具"),
		java.util.Map.entry("Invite to Party", "邀请加入队伍"),
		java.util.Map.entry("Gift to a Friend", "赠送给好友"),
		java.util.Map.entry("Select Balloon", "选择气球"),
		java.util.Map.entry("Rename Outfit", "重命名套装"),
		java.util.Map.entry("Get the Invite", "获取邀请链接"),
		java.util.Map.entry("Open Webstore", "打开网页商店"),
		java.util.Map.entry("Buy OR-Bucks", "购买 OR 币"),
		java.util.Map.entry("Purchase", "购买"),
		java.util.Map.entry("Buy", "购买"),
		java.util.Map.entry("Sell", "出售"),
		java.util.Map.entry("Trade", "交易"),
		java.util.Map.entry("Open", "打开"),
		java.util.Map.entry("Use", "使用"),
		java.util.Map.entry("Claim", "领取"),
		java.util.Map.entry("Pick Up", "捡起"),
		java.util.Map.entry("Sit", "坐下"),
		java.util.Map.entry("Perform", "表演"),
		java.util.Map.entry("Change", "更换"),
		java.util.Map.entry("Open Shop", "打开商店"));

	/** 翻译层异常只记一次，避免刷日志；任何异常都不影响游戏本身的绘制。 */
	private static final java.util.Set<String> BROKEN_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	public static void clearInputFailures() {
		BROKEN_INPUTS.clear();
		BROKEN_LOGGED.clear();
	}

	private record BrokenInput(String route, String text) {}
	private static final java.util.Set<BrokenInput> BROKEN_INPUTS = java.util.concurrent.ConcurrentHashMap.newKeySet();

	private static boolean failedInput(String route, String text) {
		return !BROKEN_INPUTS.isEmpty() && BROKEN_INPUTS.contains(new BrokenInput(route, text));
	}

	private static void brokenOnce(String where, String text, Throwable t) {
		if (text != null && BROKEN_INPUTS.size() < 512) BROKEN_INPUTS.add(new BrokenInput(where, text));
		if (BROKEN_LOGGED.size() < 16 && BROKEN_LOGGED.add(where)) {
			// 只记 message 定位不到「哪个调用方传了 null」；debugMetrics 打开时附上栈（默认关，避免刷屏）。
			com.orqol.OrQol.LOGGER.warn("[ORQoL] 翻译层异常（{}），已回退原文：{}", where, t.toString());
		}
	}

	public static String patternTranslate(String text) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		if (failedInput("patternTranslate", text)) return null;
		try {
			return patternTranslate0(text);
		} catch (Throwable t) {
			brokenOnce("patternTranslate", text, t);
			return null;
		}
	}

	private static String patternTranslate0(String text) {
		// 带服务端私有区字形（金币/键位图标）的行绝不整行重建：重建后图标会在默认字体里
		// 解析成别的字形（实测变成企鹅）。这类行只走逐段词典翻译，图标段原样保留。
		if (hasGlyphCode(text) || hasIconGlyph(text)) {
			return null;
		}
		// 先做零成本前置判断，避免每帧对每个字符串都跑 7 条正则。
		boolean digits = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '0' && c <= '9') {
				digits = true;
				break;
			}
		}
		if (!digits && text.toLowerCase(java.util.Locale.ROOT).indexOf("click") < 0
				&& !text.startsWith("Recipes:")
				&& !text.startsWith("Price:") && text.indexOf(" Rank") < 0
				&& !text.startsWith("Rank:")
				&& !text.regionMatches(true, 0, "Seller:", 0, "Seller:".length())
				&& !text.regionMatches(true, 0, "Owner:", 0, "Owner:".length())
				&& !text.regionMatches(true, 0, "By ", 0, "By ".length())
				&& !text.regionMatches(true, 0, "Comes with ", 0, "Comes with ".length())
				&& !text.regionMatches(true, 0, "Currently:", 0, "Currently:".length())
				&& !text.regionMatches(true, 0, "Linked Gesture:", 0, "Linked Gesture:".length())
				&& !text.regionMatches(true, 0, "Use this on your ", 0, "Use this on your ".length())
				&& !text.regionMatches(true, 0, "Its ", 0, "Its ".length())) {
			return null;
		}
		if (digits && (text.regionMatches(true, 0, "Cooks in ", 0, 9)
				|| text.regionMatches(true, 0, "Gives ", 0, 6))) {
			var recipe = RECIPE_VALUE.matcher(text);
			if (recipe.matches()) {
				return recipe.group(1) != null ? "烧炼耗时 " + recipe.group(1) + " 秒"
					: "获得 " + recipe.group(2) + " 点经验";
			}
		}
		if (digits && (text.regionMatches(true, 0, "Poppies ", 0, 8)
				|| text.regionMatches(true, 0, "Last Online: ", 0, 13)
				|| text.regionMatches(true, 0, "Mutton ", 0, 7)
				|| text.regionMatches(true, 0, "Sweet Berr", 0, 10)
				|| text.regionMatches(true, 0, "Gives ", 0, 6))) {
			String line = dictionaryTemplate(text);
			if (line != null) return line;
		}
		String formula = PackText.formula(text);
		if (formula != null) return formula;
		String otherFormula = otherFormulaTranslation(text);
		if (otherFormula != null) {
			return otherFormula;
		}
		java.util.regex.Matcher bullet = RANK_BULLET.matcher(text);
		if (bullet.matches()) {
			String amount = bullet.group(1);
			String unit = switch (bullet.group(2)) {
				case "Size" -> "尺寸";
				case "Members" -> "成员";
				case "Homes" -> "传送点";
				case "Auctions" -> "拍卖";
				case "Hours" -> "小时";
				case "Outfits" -> "套装";
				case "Realms" -> "领域";
				default -> null;
			};
			return unit == null ? null : "- " + amount + " " + unit;
		}
		java.util.regex.Matcher title = RANK_TITLE.matcher(text);
		if (title.matches() && isRankName(title.group(1))) {
			return text;
		}
		java.util.regex.Matcher discount = OUTFIT_DISCOUNT.matcher(text);
		if (discount.matches()) {
			return "整套立减 " + discount.group(1) + "%";
		}
		java.util.regex.Matcher timeLeft = TIME_LEFT.matcher(text.trim());
		if (timeLeft.matches() && (text.indexOf('d') >= 0 || text.indexOf('h') >= 0 || text.indexOf('m') >= 0)) {
			StringBuilder span = new StringBuilder();
			if (timeLeft.group(1) != null) {
				span.append(timeLeft.group(1)).append("天");
			}
			if (timeLeft.group(2) != null) {
				span.append(timeLeft.group(2)).append("小时");
			}
			if (timeLeft.group(3) != null) {
				span.append(timeLeft.group(3)).append("分钟");
			}
			if (span.length() > 0) {
				return span.toString();
			}
		}
		// 服务器库存：308 of 400 left = 剩余 308/400 个。这里的 left 不是方位词。
		java.util.regex.Matcher stock = STOCK_LEFT.matcher(text.trim());
		if (stock.matches()) {
			return "剩余 " + stock.group(1) + "/" + stock.group(2) + " 个";
		}
		java.util.regex.Matcher edition = EDITION_LINE.matcher(text.trim());
		if (edition.matches()) {
			return "限量编号 " + edition.group(1) + " / " + edition.group(2);
		}
		java.util.regex.Matcher remaining = REMAINING_LINE.matcher(text.trim());
		if (remaining.matches()) {
			return "剩余 " + remaining.group(1) + "/" + remaining.group(2) + " 个";
		}
		java.util.regex.Matcher bare = CLICK_HINT_BARE.matcher(text);
		if (bare.matches()) {
			String verb = clickVerb(bare.group(1));
			if (verb != null) {
				return "点击" + verb;
			}
		}
		java.util.regex.Matcher recipe = RECIPE_TITLE.matcher(text);
		if (recipe.matches()) {
			return "配方：" + recipe.group(1);
		}
		java.util.regex.Matcher price = PRICE_LINE.matcher(text);
		if (price.matches()) {
			return "价格：" + price.group(1);
		}
		java.util.regex.Matcher seller = SELLER_LINE.matcher(text);
		if (seller.matches()) {
			return "卖家：" + seller.group(1);
		}
		java.util.regex.Matcher owner = OWNER_LINE.matcher(text);
		if (owner.matches()) {
			return "所有者：" + owner.group(1);
		}
		java.util.regex.Matcher by = BY_LINE.matcher(text);
		if (by.matches()) {
			return "由 " + by.group(1);
		}
		java.util.regex.Matcher playerCount = PLAYERS_LINE.matcher(text);
		if (playerCount.matches()) {
			return "玩家：" + playerCount.group(1);
		}
		java.util.regex.Matcher gives = GIVES_ITEMS.matcher(text);
		if (gives.matches()) {
			return "打开后获得 " + gives.group(1) + " 件物品";
		}
		java.util.regex.Matcher favorite = CHANGE_FAVORITE.matcher(text);
		if (favorite.matches()) {
			String button = switch (favorite.group(1)) {
				case "Left" -> "左";
				case "Right" -> "右";
				default -> "Shift+";
			};
			String slot = favorite.group(2) == null || favorite.group(2).isEmpty() ? ""
				: " " + favorite.group(2);
			return "- " + button + "键切换收藏" + slot;
		}
		java.util.regex.Matcher slotLine = COSMETIC_SLOT_LINE.matcher(text);
		if (slotLine.matches()) {
			String slotNoun = translateCosmeticNoun(slotLine.group(1).trim());
			if (slotNoun != null) {
				return slotNoun + "装扮槽";
			}
		}

		java.util.regex.Matcher anyClick = CLICK_TO_ANY.matcher(text);
		if (anyClick.matches()) {
			String action = translateAction(anyClick.group(3).trim());
			if (action != null && containsCjk(action)) {
				return clickPrefix(anyClick.group(1), anyClick.group(2)) + action;
			}
		}

		String clicked = translateClickTo(text, "左键");
		if (clicked == null) {
			clicked = translateClickTo(text, "右键");
		}
		if (clicked == null) {
			clicked = translateClickTo(text, "Shift+左键");
		}
		if (clicked != null) {
			return clicked;
		}

		if (FINISH_TOKEN_LINE.matcher(text).matches()) return canonicalFinishTokenName(text);
		java.util.regex.Matcher comesWith = COMES_WITH_COSMETIC.matcher(text.trim());
		if (comesWith.matches()) {
			String canonical = canonicalComesWithCosmetic(text, null);
			if (canonical != null) {
				return canonical;
			}
		}
		java.util.regex.Matcher ago = java.util.regex.Pattern.compile("^(.+?)\\s+ago$").matcher(text);
		if (ago.matches()) {
			String body = ago.group(1).trim();
			String bodyZh = translateText(body);
			if (bodyZh == null || bodyZh.equals(body)) {
				bodyZh = patternTranslate(body);
			}
			if (bodyZh != null && containsCjk(bodyZh)) {
				return bodyZh + "前";
			}
		}
		java.util.regex.Matcher date = ENGLISH_DATE.matcher(text);
		if (date.matches()) {
			String month = MONTHS.get(date.group(1));
			String rest = date.group(4) == null ? "" : date.group(4);
			return date.group(3) + " 年 " + month + " " + date.group(2) + " 日" + rest;
		}		java.util.regex.Matcher lastOnline = LAST_ONLINE_LINE.matcher(text);
		if (lastOnline.matches()) {
			return "上次在线：" + innerTranslated(lastOnline.group(1).trim());
		}
		java.util.regex.Matcher joined = JOINED_LINE.matcher(text);
		if (joined.matches()) {
			return "加入：" + innerTranslated(joined.group(1).trim());
		}
		java.util.regex.Matcher ym = AGO_YEARS_MONTHS.matcher(text);
		if (ym.matches()) {
			return ym.group(1) + " 年 " + ym.group(2) + " 个月" + (ym.group(3) == null ? "" : "前");
		}
		java.util.regex.Matcher md = AGO_MONTHS_DAYS.matcher(text);
		if (md.matches()) {
			return md.group(1) + " 个月 " + md.group(2) + " 天" + (md.group(3) == null ? "" : "前");
		}
		java.util.regex.Matcher yy = AGO_YEARS.matcher(text);
		if (yy.matches()) {
			return yy.group(1) + " 年" + (yy.group(2) == null ? "" : "前");
		}
		java.util.regex.Matcher mm = AGO_MONTHS.matcher(text);
		if (mm.matches()) {
			return mm.group(1) + " 个月" + (mm.group(2) == null ? "" : "前");
		}
		java.util.regex.Matcher dd = AGO_DAYS.matcher(text);
		if (dd.matches()) {
			return dd.group(1) + " 天" + (dd.group(2) == null ? "" : "前");
		}		java.util.regex.Matcher exclusive = EXCLUSIVE_SUFFIX.matcher(text);
		if (exclusive.matches()) {
			String inner = exclusive.group(1).trim();
			String translated = innerTranslated(inner);
			return translated + "限定";
		}
		java.util.regex.Matcher linkedGesture = LINKED_GESTURE_LINE.matcher(text);
		if (linkedGesture.matches()) {
			String inner = stripLeadingIcons(linkedGesture.group(1)).trim();
			return "附带动作：" + innerTranslated(inner).trim();
		}
		java.util.regex.Matcher currently = CURRENTLY_LINE.matcher(text);
		if (currently.matches()) {
			String inner = stripLeadingIcons(currently.group(1)).trim();
			return "当前：" + innerTranslated(inner).trim();
		}
		java.util.regex.Matcher favoriteSlot = FAVORITE_SLOT.matcher(text);
		if (favoriteSlot.matches()) {
			return "收藏 " + favoriteSlot.group(1);
		}
		var seconds = DURATION_SECONDS.matcher(text);
		if (seconds.matches()) {
			return seconds.group(1) + " 秒";
		}
		java.util.regex.Matcher dh = DURATION_DAYS_HOURS.matcher(text);
		if (dh.matches()) {
			return dh.group(1) + " 天 " + dh.group(2) + " 小时";
		}
		java.util.regex.Matcher hm = DURATION_HOURS_MINUTES.matcher(text);
		if (hm.matches()) {
			return hm.group(1) + " 小时 " + hm.group(2) + " 分钟";
		}
		for (java.util.regex.Pattern p : new java.util.regex.Pattern[] {DURATION_DAYS, DURATION_HOURS, DURATION_MINUTES}) {
			java.util.regex.Matcher m = p.matcher(text);
			if (m.matches()) {
				String unit = p == DURATION_DAYS ? " 天" : p == DURATION_HOURS ? " 小时" : " 分钟";
				return m.group(1) + unit;
			}
		}		java.util.regex.Matcher stopChanging = STOP_CHANGING.matcher(text);
		if (stopChanging.matches()) {
			return "- " + clickKey(stopChanging.group(1)) + "停止更换";
		}
		java.util.regex.Matcher setFavorite = SET_FAVORITE.matcher(text);
		if (setFavorite.matches()) {
			String slot = setFavorite.group(2) == null || setFavorite.group(2).isEmpty()
				? "" : " " + setFavorite.group(2);
			return "- " + clickKey(setFavorite.group(1)) + "设为收藏" + slot;
		}
		java.util.regex.Matcher slotSuffix = SLOT_SUFFIX.matcher(text);
		if (slotSuffix.matches()) {
			return innerTranslated(slotSuffix.group(1).trim()) + "（槽位 " + slotSuffix.group(2) + "）";
		}
		java.util.regex.Matcher click = CLICK_HINT.matcher(text);
		if (click.matches()) {
			String verb = clickVerb(click.group(2));
			if (verb != null) {
				return "- " + clickKey(click.group(1)) + verb;
			}
		}
		return null;
	}

	private static String clickKey(String button) {
		return switch (button) {
			case "Left" -> "左键";
			case "Right" -> "右键";
			default -> "Shift+左键";
		};
	}

	public static String overlayFor(String text) {
		if (text == null || text.isEmpty() || safeMode()) {
			return null;
		}
		if (failedInput("overlayFor", text)) return null;
		try {
			return overlayFor0(text);
		} catch (Throwable t) {
			brokenOnce("overlayFor", text, t);
			return null;
		}
	}

	private static String overlayFor0(String text) {
		ensureOverlay();
		// 只认显式登记的叠加词典。容器标题等「排版锁定」的文本暂不叠加：
		// 实测这些界面会把标题画两次（标题 + 头部），叠中文会留下重影，先把错位修干净再说。
		return OVERLAY_DICTIONARY.get(text);
	}

	public static boolean layoutLocked(String text) {
		return text != null && LAYOUT_LOCKED.contains(text);
	}

	/** Exact whole line translation for text that is about to be drawn, plus a harvest record. */
	/**
	 * 绘制层译文缓存：画面上每帧重复出现同样的字符串（HUD、悬浮字、菜单），
	 * 每次都跑「词典查表 + 6 条正则 + 分段切分」是纯浪费，这里按原文缓存结果。
	 */
	private static final java.util.Map<String, String> DRAWN_CACHE =
		new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.Map<String, String> DRAWN_TOOLTIP_CACHE =
		new java.util.concurrent.ConcurrentHashMap<>();
	private static final int DRAWN_CACHE_LIMIT = 8192;

	/** 命令 / 网址 / @提及：所有通道统一跳过翻译。 */
	public static boolean isCommandOrUrlText(String text) {
		return text != null && PlayerNames.isCommandOrUrl(text);
	}

	private static final java.util.regex.Pattern HUD_COUNTER =
		java.util.regex.Pattern.compile("(?:Queue|Fish):[0-9]+/[0-9]+");
	private static final java.util.regex.Pattern NAMESPACE_ID =
		java.util.regex.Pattern.compile("(?i)^[a-z0-9_.-]+:[a-z0-9_./-]+$");

	private static final java.util.regex.Pattern ADVANCED_ID =
		java.util.regex.Pattern.compile("(?:minecraft|originrealms):[a-z0-9_./-]+$");

	public static boolean keepTranslationOrId(String text) {
		if (text == null || text.isEmpty()) return false;
		if (isNamespaceId(text)) return true;
		String label = text.trim();
		if (translatedLabels.contains(label) || InputHints.keep(label)) return true;
		if (label.length() > 2 && label.charAt(0) >= '\ua470' && label.charAt(0) <= '\ua47f'
				&& label.charAt(1) == ' ' && translatedLabels.contains(label.substring(2))) return true;
		// Some tooltip paths join the localized title and ID, with or without a space.
		if (label.indexOf(':') < 0 || !containsCjk(label)) return false;
		var id = ADVANCED_ID.matcher(label);
		if (!id.find() || id.start() == 0) return false;
		char previous = label.charAt(id.start() - 1);
		return previous == '：' || Character.isWhitespace(previous) || (previous >= '\u3400' && previous <= '\u9fff');
	}

	/** 命名空间 ID（minecraft:paper）是技术标识，任何通道都不翻译。 */
	public static boolean isNamespaceId(String text) {
		if (text == null || text.indexOf(':') <= 0) return false;
		// Compact HUD counters can look like identifiers. Only these exact display labels
		// with a numeric fraction are counters. Keep lowercase ids and all other paths intact.
		if ((text.startsWith("Queue:") || text.startsWith("Fish:")) && HUD_COUNTER.matcher(text).matches()) return false;
		return NAMESPACE_ID.matcher(text.trim()).matches();
	}

	/** 本体词典精确命中（供 {@link Translator} 分层使用）。 */
	/**
	 * 木牌等渲染层用：先查本体词典，再查本地学习库（AI 补翻/采集），
	 * 避免“必须开关一次选项、把学习库并回词典后才翻译”。
	 */
	public static String dictionaryAnywhere(String key) {
		if (key == null || key.isEmpty()) {
			return null;
		}
		String exact = dictionaryExact(key);
		if (exact != null) {
			return exact;
		}
		try {
			// 不要用 TranslationStore.snapshot()：它每次新建整份 Map。
			// 木牌 / tooltip 每帧调用会把 GC 打爆，表现就是进游戏后频繁卡死。
			String hit = TranslationStore.lookup(key);
			if (hit != null && containsCjk(hit)) {
				return hit;
			}
		} catch (Throwable ignored) {
		}
		return null;
	}
	public static String dictionaryExact(String key) {
		if (key == null || OriginalLabels.keep(key) || hasOrBitVariant(key)) {
			return null;
		}
		ensureLoaded();
		String anniversary = PackText.anniversaryLabel(key);
		if (anniversary != null) return anniversary;
		String hit = DICTIONARY.get(key);
		if (hit == null) hit = PackText.promotionLabel(key, Lang::lookupLooseCase);
		return hit != null && containsCjk(hit) ? normaliseBrandTerms(hit) : null;
	}

	/** 本体词典的 # 数字模板命中（"Completed: 30 days and 14 hours ago" → "Completed: # days and # hours ago"）。 */
	public static String dictionaryTemplate(String text) {
		if (text == null || text.isEmpty()) {
			return null;
		}
		ensureLoaded();
		String template = TranslationStore.templateKey(TranslationStore.clean(text));
		if (template.equals(text)) {
			return null;
		}
		String zh = DICTIONARY.get(template);
		if (zh == null) {
			zh = lookupLooseCase(template);
		}
		if (zh == null || !containsCjk(zh)) {
			return null;
		}
		return TranslationStore.fill(zh, text);
	}

	/** 本体词典大小写不敏感命中。 */
	public static String dictionaryLoose(String key) {
		if (OriginalLabels.keep(key) || hasOrBitVariant(key)) {
			return null;
		}
		ensureLoaded();
		return normaliseBrandTerms(lookupLooseCase(key));
	}

	/** 数值/前缀行（"• Completed: 30 days and 14 hours ago" 等）：只有含数字才处理。 */
	public static String translateNumericLine(String raw) {
		if (raw == null) {
			return null;
		}
		String text = raw.strip();
		if (text.isEmpty()) {
			return null;
		}
		String lead = "";
		// 项目符号不属于数值判断的范围：先剥掉再判断。
		if (text.startsWith("• ")) {
			lead = "• ";
			text = text.substring(2);
		} else if (text.startsWith("- ")) {
			lead = "- ";
			text = text.substring(2);
		}
		if (text.isEmpty() || !looksNumeric(text)) {
			return null;
		}
		// 「标签: 值」类行由本体词典里的 # 模板条目裁决（数据驱动，不在这里列举标签）。
		String patterned = patternTranslate0(text);
		return patterned == null ? null : lead + patterned;
	}

	public static String translateDrawnString(String text) {
		if (OriginalLabels.keep(text) || keepTranslationOrId(text)) return text;
		String lfText = com.orqol.lingua.LinguaPort.translateString(text);
		if (lfText != null) {
			return lfText;
		}
		if (PlayerNames.isCommandOrUrl(text)) {
			return text;
		}
		// 抑制表必须早于缓存检查：否则「附魔台候选书」这类名字一旦被缓存过一次，
		// 之后再抑制也拦不住（langTest 的 candidate 用例就是这样被打回的）。
		if (text != null && isSuppressedNow(text)) {
			return text;
		}
		if (text == null || text.isEmpty() || text.length() > 200 || safeMode()
				|| !translationOn() || DRAW_PASSTHROUGH.get()) {
			return text;
		}
		boolean tooltip = TOOLTIP_CONTEXT.get();
		java.util.Map<String, String> cache = tooltip ? DRAWN_TOOLTIP_CACHE : DRAWN_CACHE;
		String cached = cache.get(text);
		if (cached != null) {
			return cached;
		}
		if (failedInput("translateDrawnString", text)) return text;
		try {
			// LF 的分层查表：词典(本体/LF 词源) → 缓存/#模板 → 按词组合。
			String result = Translator.lookup(text);
			if (result == null) {
				// 旧正则句式只作「纯数字行」的兜底（价格/时长/日期这类 LF 用 # 模板处理的行），
				// 其余一律不猜：保持英文，交给后台 AI 补翻并写回缓存。
				String numeric = translateNumericLine(text);
				result = numeric != null ? numeric : text;
			}
			if (result != null && !result.equals(text)) {
				// 词典/句式命中也写进本地缓存：下次直接命中，不再走归一化与句式。
				TranslationStore.put(text, result, "glossary");
				if (cache.size() < DRAWN_CACHE_LIMIT) {
					cache.put(text, result);
				}
			} else {
				// 未命中：先显示英文，启用在线翻译时后台补翻，译完写回缓存。
				TranslationStore.enqueueAi(text);
			}
			return scrubLeftoverEnglish(result == null ? text : result);
		} catch (Throwable t) {
			brokenOnce("translateDrawnString", text, t);
			return text;
		}
	}

	/** 纯数字/数值类的行（价格、时长、日期）才允许旧数值句式兜底。 */
	private static boolean looksNumeric(String text) {
		boolean digit = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '0' && c <= '9') {
				digit = true;
			} else if (c > 0x7E) {
				return false;
			}
		}
		return digit;
	}

	private static String drawnString0(String text) {
		// 行首图标（U+E1xx/U+E2xx）+ 文字：剥掉图标翻正文，再把图标前缀原样拼回。
		int iconEnd = 0;
		while (iconEnd < text.length()) {
			char c = text.charAt(iconEnd);
			if ((c >= 0xE100 && c <= 0xE2FF) || (c == ' ' && iconEnd > 0)) {
				iconEnd++;
			} else {
				break;
			}
		}
		if (iconEnd > 0) {
			String prefix = text.substring(0, iconEnd);
			String body = text.substring(iconEnd);
			String bodyTranslated = patternTranslate(body.trim());
			if (bodyTranslated != null && !bodyTranslated.equals(body.trim())
				&& containsCjk(bodyTranslated)) {
				return prefix + bodyTranslated;
			}
		}
		String patterned = patternTranslate(text);
		if (patterned != null) {
			return patterned;
		}
		// 附魔台候选书的书名：tooltip 行表里已决定不翻，绘制接缝这里也不能再翻一次。
		if (suppressed(text)) {
			return text;
		}
		if (hasGlyphCode(text) || hasIconGlyph(text)) {
			// 带图标/稀有度横幅的行（tooltip 首行「横幅 + 名字」）：整串查不到就按段翻译。
			String rebuilt = translateRuns(text);
			return rebuilt == null ? text : rebuilt;
		}
		// 奖励行（"• Rewards: 50<图标> 25<图标> 1<图标>"）整行保持英文原样：用户要求贴近服务器原版，
		// 而且这一行混着 ♥ ◉ 🔶 三个码位，重排会让它们离开原来的字体上下文。
		if (text.contains("Rewards")) {
			return text;
		}
		boolean harvest;
		if (forced) {
			harvest = false;
		} else {
			OrqolConfig config = OrqolConfig.get();
			if (disabledByError || !config.langEnabled) {
				return text;
			}
			harvest = false;
		}
		try {
			ensureLoaded();
		// The String overload has no style to switch fonts with, so the caller (GuiTextTranslateMixin)
		// re-issues the draw as a Component styled with orqol:cjk when the replacement contains CJK.
		// Returning the Chinese here is what makes the server's own panels translatable.
		return translateDecorated(text);
		} catch (Throwable t) {
			disabledByError = true;
			OrQol.LOGGER.warn("[ORQoL] 汉化失败，已禁用", t);
			return text;
		}
	}

	/**
	 * Translation for a component that is about to be drawn.
	 *
	 * <p>The component tree is rebuilt node for node instead of being collapsed into one literal: the
	 * game's GUI keeps a component path for every text node (hover, click and the highlight of the
	 * currently selected filter entry are all resolved through it), so replacing a line with a brand new
	 * component loses its highlight and can make neighbouring labels overlap. Same reason the font is
	 * only switched when the line actually uses a pack font, which keeps the measured width intact.
	 */
	public static Component translateDrawn(Component component) {
		if (component != null && hasKeyHintGlyphs(component.getString())) {
			String rawHint = component.getString();
			String translatedHint = translateText(rawHint);
			if (translatedHint != null && !translatedHint.equals(rawHint) && containsCjk(translatedHint)) {
				return keyHintLine(component, translatedHint);
			}
			return component;
		}
		if (component == null) {
			return null;
		}
		if (safeMode() || DRAW_PASSTHROUGH.get()) {
			return component;
		}
		// 附魔台候选书的书名（见 translateLines）：这里同样不再翻。
		if (suppressed(component.getString())) {
			return component;
		}
		if (forced) {
			return paintEnchantLine(joinedOrRebuilt(component));
		}
		OrqolConfig config = OrqolConfig.get();
		if (disabledByError || !config.langEnabled) {
			return component;
		}
		try {
			ensureLoaded();
			// The colour of an enchantment row is normalised here as well: these tooltips are drawn
			// straight from their components (the item tooltip hook is not the only path), and without
			// this the same enchantment came out white on one weapon and orange on the next.
			return paintEnchantLine(joinedOrRebuilt(component));
		} catch (Throwable t) {
			disabledByError = true;
			OrQol.LOGGER.warn("[ORQoL] 汉化失败，已禁用", t);
			return component;
		}
	}

	/**
	 * Rebuilds only plain text nodes and leaves everything else exactly as it is.
	 *
	 * <p>The server's own interface is drawn with components whose contents are not plain text at all
	 * (glyph sheets, sprites, translation keys and other custom contents). Replacing such a node with a
	 * literal used to wipe the interface out, and cloning an unchanged node still swaps the instance the
	 * GUI keeps its hover/click path for - so anything that is not a plain text node is returned as-is,
	 * and a node whose text did not change is returned untouched too.
	 */
	/**
	 * Joins a sentence the server split over several text nodes of one line.
	 *
	 * <p>The server writes a wrapped description as a component with one text node per fragment
	 * ("Protect your gear" + "from breaking once!"), and our dictionary holds the sentence in one
	 * piece. Translating the nodes one by one therefore shows the sentence in fragments again - which
	 * is exactly what happened to the rune descriptions once single lines had entries of their own.
	 * The joined text is looked up with and without the missing space, because the server also glues
	 * the fragments together without one.
	 *
	 * <p>Only plain trees are joined: a node carrying sprite glyphs or font-art control characters is
	 * part of a picture, not of a sentence.
	 */
	private static Component joinedNodes(Component component) {
		List<Component> nodes = new ArrayList<>();
		collectTextNodes(component, nodes);
		if (nodes.size() < 2) {
			return null;
		}
		StringBuilder glued = new StringBuilder();
		StringBuilder spaced = new StringBuilder();
		for (Component node : nodes) {
			String text = node.getString();
			if (text.isEmpty() || hasGlyphCode(text) || containsSprite(text)) {
				return null;
			}
			glued.append(text);
			if (spaced.length() > 0 && !spaced.toString().endsWith(" ") && !text.startsWith(" ")) {
				spaced.append(' ');
			}
			spaced.append(text);
		}
		String hit = lookupLoose(glued.toString().trim());
		if (hit == null) {
			hit = lookupLoose(spaced.toString().trim());
		}
		if (hit == null) {
			hit = lookupLoose(normalise(spaced.toString()));
		}
		if (hit == null) {
			return null;
		}
		String joined = glued.toString().trim();
		if (emptyToNull(hit) == null) {
			return null;
		}
		if (joined.equals(hit)) {
			// an entry that maps the sentence onto itself would only churn the tree
			return null;
		}
		return restyle(hit, component);
	}

	private static String emptyToNull(String value) {
		return value == null || value.isEmpty() ? null : value;
	}

	private static Component rebuildDrawn(Component component) {
		if (!(component.getContents() instanceof PlainTextContents plain)) {
			return component;
		}
		String own = plain.text();
		if (hasGlyphCode(own)) {
			// A line built from raw control characters is font art, not words: the server's menus are
			// drawn that way (glyph U+0010 is a 256px bitmap page, U+0011 is a negative advance that
			// moves the cursor back). Rewriting such a line replaces the picture with text.
			return component;
		}
		String translated = translateDecorated(own);
		// A line can arrive already translated (boss bar zone names are rewritten before they are
		// drawn) while still carrying the pack's pixel font, which has no CJK glyphs at all - that is
		// the hub title full of tofu boxes. So the font is fixed even when the text did not change.
		boolean textChanged = !translated.equals(own);
		boolean fontFix = needsCjkFont(component.getStyle(), translated);
		MutableComponent base = textChanged || fontFix
			? styled(translated, component.getStyle())
			: Component.literal(own).withStyle(component.getStyle());
		boolean changed = textChanged || fontFix;
		for (Component sibling : component.getSiblings()) {
			Component rebuilt = rebuildDrawn(sibling);
			changed |= rebuilt != sibling;
			base.append(rebuilt);
		}
		return changed ? base : component;
	}

	/**
	 * The draw seam's translation, whole sentence first.
	 *
	 * <p>Every path that draws text has to agree on one rule: a sentence the server wrapped has one
	 * entry and is translated in one piece, and the per-node translation only happens for everything
	 * else. Without this the same tooltip was whole when it came through the item tooltip hook and
	 * fragmented when the server drew it itself.
	 */
	private static Component joinedOrRebuilt(Component component) {
		Component joined = joinedNodes(component);
		return joined != null ? joined : rebuildDrawn(component);
	}



	/**
	 * A single glyph wider than this cannot be meant for a tooltip.
	 *
	 * <p>The server pack draws its icons as bitmap font pages with the page height as the glyph height:
	 * {@code \uE100} and {@code \uE101} (the "left click" and "right click" mouse icons) are declared
	 * 1500 px tall, and {@code \uF820} is declared 32767 px. Those sizes are meant for the panel text,
	 * which is drawn inside a scaled pose; the same glyph inside a tooltip line makes the line - and
	 * therefore the whole tooltip - about 1500 px wide, which is the translucent band across the screen:
	 * the tooltip's own background sprite gets stretched to that width.
	 */
	public static final int MAX_TOOLTIP_GLYPH_WIDTH = 200;
	/** codepoints each loaded font declares, with {@code reference} providers already resolved. */
	private static java.util.Map<Identifier, java.util.Set<Integer>> fontCodepoints;
	/** codepoint -> the tooltip font that draws it small, e.g. the 7 px key hint icons. */
	private static java.util.Map<Integer, Identifier> tooltipGlyphFont;

	/** Tooltip lines rewritten by {@link #sanitiseTooltipLine}; the original list is returned when clean. */
	/**
	 * 炫彩「类型」词（中文），用于在「XX炫彩代币」里把类型部分高亮出来。
	 *
	 * <p>只放**修饰炫彩的类型词**，不放时装本体词（头盔/王冠/帽子/面具/发型…），否则会把
	 * 时装名也点亮。新增炫彩类型时往这里加一个词即可。
	 */
	private static final Set<String> FINISH_STYLE_WORDS = Set.of(
		"矩阵", "缠绕", "熔岩", "气泡", "星河", "虹彩", "故障", "渐隐", "彩虹", "铬质",
		"嫩芽", "无冠", "无缎带", "花卉", "节日", "珠宝", "水果", "像素", "闪耀",
		"极光", "冰霜", "流光", "星尘", "幽灵", "深海", "烈焰", "霜冻");

	/** 词典里旧格式的「XX炫彩代币」统一改成「炫彩色·饰品名·炫彩代币」。 */
	public static String normaliseFinishTokenName(String value) {
		if (value == null || !value.endsWith("炫彩代币") || value.contains("·")) {
			return value;
		}
		String body = value.substring(0, value.length() - "炫彩代币".length());
		if (body.isEmpty()) {
			return value;
		}
		String formatted = formatFinishToken(body + "炫彩");
		return formatted == null ? value : formatted;
	}
	/** 炫彩代币命名：`炫彩色·饰品名·炫彩代币`。 */
	private static final java.util.List<String> FINISH_COLOR_WORDS = java.util.List.of(
		"彩虹", "水晶", "星云", "银河", "极光", "冰霜", "流光", "星尘", "幽灵", "深海", "烈焰", "霜冻",
		"矩阵", "缠绕", "熔岩", "气泡", "星河", "虹彩", "故障", "渐隐", "糖", "金色", "银色", "铬质", "铜色", "青铜", "铂金", "玫瑰金", "红色", "深红", "亮红", "蓝色", "深蓝",
		"亮蓝", "天蓝", "绿色", "深绿", "亮绿", "紫色", "深紫", "粉色", "桃粉", "白色", "黑色", "橙色",
		"青色", "灰色", "棕色", "黄色", "翡翠", "琥珀", "珍珠", "闪亮", "闪耀", "炫彩");

	private static String formatFinishToken(String baseZh) {
		if (baseZh == null || baseZh.isBlank()) {
			return null;
		}
		String base = baseZh.trim();
		while (base.endsWith("炫彩")) {
			base = base.substring(0, base.length() - 2);
		}
		if (base.isEmpty()) {
			return null;
		}
		String color = null;
		for (String candidate : FINISH_COLOR_WORDS) {
			if (base.length() > candidate.length() && base.startsWith(candidate)) {
				color = candidate;
				break;
			}
		}
		String name;
		if (color == null) {
			color = "炫彩";
			name = base;
		} else {
			name = base.substring(color.length());
		}
		return color + "·" + name + "·炫彩代币";
	}
	/** 「炫彩代币」名字里的**炫彩类型**（气泡、熔岩……）：加粗 + 金色，一眼看出是哪一款炫彩。 */
	private static Component highlightFinishToken(Component component) {
		if (component == null) {
			return null;
		}
		String text = component.getString();
		if (!text.endsWith("炫彩代币")) {
			return component;
		}
		String body = text.substring(0, text.length() - "炫彩代币".length());
		int cut = finishStylePrefix(body);
		if (cut <= 0) {
			return component;
		}
		Style base = component.getStyle();
		Style hot = base.withBold(true)
			.withColor(net.minecraft.network.chat.TextColor.fromRgb(0xFFAA00));
		MutableComponent out = Component.empty().withStyle(base);
		out.append(Component.literal(body.substring(0, cut)).withStyle(hot));
		if (cut < body.length()) {
			out.append(Component.literal(body.substring(cut)).withStyle(base));
		}
		out.append(Component.literal("炫彩代币").withStyle(base));
		return out;
	}

	/**
	 * 从开头连续吃掉若干个炫彩类型词，返回它们合起来的字符数。
	 *
	 * <p>「熔岩渐隐发型」→ 熔岩 + 渐隐 = 4；「气泡可爱猫咪毛线帽」→ 气泡 = 2（可爱不是类型词）；
	 * 「冒险者帽子」→ 0（没有类型词，整条不高亮）。
	 */
	private static int finishStylePrefix(String body) {
		int pos = 0;
		while (pos < body.length()) {
			String best = null;
			for (String word : FINISH_STYLE_WORDS) {
				if (body.startsWith(word, pos) && (best == null || word.length() > best.length())) {
					best = word;
				}
			}
			if (best == null) {
				break;
			}
			pos += best.length();
		}
		return pos;
	}

	public static List<Component> sanitiseTooltipLines(List<Component> lines) {		if (lines == null || lines.isEmpty()) {
			return lines;
		}
		if (!forced && (disabledByError || !OrqolConfig.get().langEnabled)) {
			// 汉化关掉时整段不跑：这段会测量并改写字形，而测量会烘焙字形纹理。
			return lines;
		}
		List<Component> out = new ArrayList<>(lines.size());
		boolean changed = false;
		for (Component line : lines) {
			if (line != null && isRewardLine(line.getString())) {
				out.add(line);
				continue;
			}
			Component cleaned = highlightFinishToken(sanitiseTooltipLine(line));
			changed |= cleaned != line;
			out.add(cleaned);
		}
		return changed ? out : lines;
	}

	/**
	 * Rewrites tooltip lines so that no single glyph makes the line wider than a tooltip may be.
	 *
	 * <p>The server pack declares the key hint icons twice: {@code \uE100}..{@code \uE102} are 7 px
	 * mouse icons in {@code minecraft:tooltips/keybind}, while {@code \uE101} is a 1500 px white box
	 * in {@code minecraft:default}. A tooltip line that carries such a codepoint without the tooltip
	 * font either draws nothing (the codepoint is undeclared there) or blows the tooltip up to 1641 px
	 * (the box), which is the translucent band across the screen. Those glyphs are moved to the
	 * tooltip font that declares them; only a glyph no tooltip font has is dropped. Colours, the other
	 * runs' fonts and sibling nesting stay intact.
	 */
	public static Component sanitiseTooltipLine(Component component) {
		Minecraft minecraft = Minecraft.getInstance();
		if (component == null || minecraft == null || minecraft.font == null) {
			return component;
		}
		try {
			loadFontMaps();
			return shrinkLine(component, minecraft.font, 0);
		} catch (Throwable t) {
			return component;
		}
	}

	/** 诊断：每个私有区码位的处理决定，最多打这么多行，避免刷爆日志。 */

	private static Component shrinkLine(Component component, net.minecraft.client.gui.Font font, int depth) {
		if (depth > 8) {
			return component;
		}
		Style style = component.getStyle();
		MutableComponent out;
		boolean changed = false;
		if (component.getContents() instanceof PlainTextContents plain) {
			out = Component.empty();
			StringBuilder pending = new StringBuilder();
			String text = plain.text();
			for (int index = 0; index < text.length(); ) {
				int codePoint = text.codePointAt(index);
				int length = Character.charCount(codePoint);
				String glyph = text.substring(index, index + length);
				index += length;
				Identifier substitute = tooltipFontFor(codePoint);
				if (substitute == null && isIconChar((char) codePoint)) {
					// 私有区里没有登记成工具提示图标的字形，多半是服务器动态注册的贴图（领域界面头像
					// 字形 U+F821 / U+A4xx 就是这样）。以前这里用 font.width 量宽度，而量宽度会触发
					// 该字形烘焙进纹理图集：翻几页就把头像字形的纹理额度耗光，头像从此空白。这类
					// 字形一律不测量、不重写，原样留在原位。
					pending.append(glyph);
					continue;
				}
				int width = widthOf(glyph, style, font);
				Identifier current = fontIdOf(style);
				// The server writes the key hint icons into lines that carry no font of their own: it
				// relies on a font it never attaches. Those runs are the ones to repair, whatever the
				// default font happens to declare for the codepoint (a blank, a 1500 px box, ...).
				// 以前这里还带一个 "defaultFont" 条件：只要这行没自带字体，就把码位搬到「工具提示
				// 图标字体」去。可服务端的面板本来就是用**调用方传进来的 Font** 画这些行，码位在那个
				// 字体里是正确的小图（心形/金币/钻石、↓、★ 都是），搬走反而换成另一张图 —— 成就奖励
				// 行变成整块白面板、catalog 右列箭头叠到星标上，都是这一步造成的。只在这行自己的字体
				// 声明不了这个码位、或者它大得离谱时才搬。
				if (isIconChar((char) codePoint)) {
				}
				// 服务端 default 字体里，金币/红宝石/心形这类字形本来就是对的；把它们搬到
				// tooltips/icon 会换成同一码位在那张图里的另一张图（OR 币 = 企鹅）。
				// 只有按键图标（U+E1xx/E2xx，default 里是字母 Q / 白框）才需要搬。
				if (substitute != null && !substitute.equals(current)
					&& (!declares(current, codePoint) || tooltipGlyphTooWide(width))) {
					// The codepoint belongs to an icon that is only correct in its tooltip font.
					changed = true;
					if (pending.length() > 0) {
						out.append(Component.literal(pending.toString()).withStyle(style));
						pending.setLength(0);
					}
					out.append(Component.literal(glyph)
						.withStyle(style.withFont(new FontDescription.Resource(substitute))));
					continue;
				}
				if (tooltipGlyphTooWide(width)) {
					// Nothing draws this small enough; keeping it would stretch the tooltip.
					changed = true;
					if (pending.length() > 0) {
						out.append(Component.literal(pending.toString()).withStyle(style));
						pending.setLength(0);
					}
					continue;
				}
				pending.append(glyph);
			}
			if (pending.length() > 0) {
				out.append(Component.literal(pending.toString()).withStyle(style));
			}
		} else {
			out = component.copy();
			out.getSiblings().clear();
		}
		for (Component sibling : component.getSiblings()) {
			Component rebuilt = shrinkLine(sibling, font, depth + 1);
			changed |= rebuilt != sibling;
			out.append(rebuilt);
		}
		return changed ? out : component;
	}

	/** One rule, used both to reject a glyph and to accept its substitute. */
	public static boolean tooltipGlyphTooWide(int width) {
		return width > MAX_TOOLTIP_GLYPH_WIDTH;
	}

	/** Width of one glyph as the line will draw it, i.e. through the run's own font. */
	private static int widthOf(String glyph, Style style, net.minecraft.client.gui.Font font) {
		try {
			return font.width(Component.literal(glyph).withStyle(style));
		} catch (Throwable t) {
			return 0;
		}
	}

	/** The font id a style draws with, or {@code null} when the style spells it some other way. */
	private static Identifier fontIdOf(Style style) {
		if (style == null) {
			return null;
		}
		if (style.getFont() instanceof FontDescription.Resource resource) {
			return resource.id();
		}
		return null;
	}

	/** True when the font declares the codepoint; an unknown font is assumed to declare it. */
	private static boolean declares(Identifier fontId, int codePoint) {
		if (fontId == null) {
			return true;
		}
		java.util.Map<Identifier, java.util.Set<Integer>> declared = fontCodepoints;
		if (declared == null) {
			return true;
		}
		java.util.Set<Integer> codepoints = declared.get(fontId);
		if (codepoints == null) {
			return true;
		}
		return codepoints.contains(codePoint);
	}

	/** The tooltip font that declares this codepoint as a small icon, or {@code null}. */
	private static Identifier tooltipFontFor(int codePoint) {
		java.util.Map<Integer, Identifier> fonts = tooltipGlyphFont;
		return fonts == null ? null : fonts.get(codePoint);
	}

	/**
	 * Reads every loaded font and records which codepoints it declares.
	 *
	 * <p>Needed because a codepoint means different things per font, and the game offers no way to ask
	 * a font whether it has a glyph: the fallback silently draws the missing glyph instead.
	 */
	private static void loadFontMaps() {
		if (fontCodepoints != null) {
			return;
		}
		loadFontMapsLocked();
	}

	private static synchronized void loadFontMapsLocked() {
		if (fontCodepoints != null) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		java.util.Map<Identifier, java.util.Set<Integer>> declared = new java.util.HashMap<>();
		java.util.Map<Identifier, List<Identifier>> references = new java.util.HashMap<>();
		try {
			for (java.util.Map.Entry<Identifier, Resource> entry : minecraft.getResourceManager()
				.listResources("font", path -> path.getPath().endsWith(".json")).entrySet()) {
				String path = entry.getKey().getPath();
				if (path.startsWith("font/")) {
					path = path.substring("font/".length());
				}
				Identifier fontId = Identifier.fromNamespaceAndPath(entry.getKey().getNamespace(),
					path.substring(0, path.length() - ".json".length()));
				java.util.Set<Integer> codepoints = new java.util.HashSet<>();
				List<Identifier> referenceIds = new ArrayList<>();
				try {
					JsonObject json = JsonParser.parseString(entry.getValue().readAllAsString())
						.getAsJsonObject();
					for (com.google.gson.JsonElement element : json.getAsJsonArray("providers")) {
						JsonObject provider = element.getAsJsonObject();
						String type = provider.has("type") ? provider.get("type").getAsString() : "";
						if ("reference".equals(type) && provider.has("id")) {
							referenceIds.add(Identifier.parse(provider.get("id").getAsString()));
							continue;
						}
						if (provider.has("chars")) {
							for (com.google.gson.JsonElement glyph : provider.getAsJsonArray("chars")) {
								glyph.getAsString().codePoints().forEach(codepoints::add);
							}
						}
						if (provider.has("advances")) {
							for (String key : provider.getAsJsonObject("advances").keySet()) {
								key.codePoints().forEach(codepoints::add);
							}
						}
					}
				} catch (Throwable ignored) {
					// A broken font file simply contributes nothing.
				}
				declared.put(fontId, codepoints);
				references.put(fontId, referenceIds);
			}
			for (Identifier fontId : new ArrayList<>(references.keySet())) {
				resolveReferences(fontId, declared, references, 0);
			}
			fontCodepoints = declared;
			tooltipGlyphFont = pickTooltipFonts(declared);
			OrQol.LOGGER.info("[ORQoL] 字体映射 {} 个，图标码位 {} 个", declared.size(),
				tooltipGlyphFont.size());
		} catch (Throwable t) {
			fontCodepoints = java.util.Map.of();
			tooltipGlyphFont = java.util.Map.of();
			OrQol.LOGGER.warn("[ORQoL] 读取字体码位失败", t);
		}
	}

	/** Folds the codepoints of every {@code reference} provider into the font that references it. */
	private static void resolveReferences(Identifier fontId,
			java.util.Map<Identifier, java.util.Set<Integer>> declared,
			java.util.Map<Identifier, List<Identifier>> references, int depth) {
		if (depth > 4) {
			return;
		}
		List<Identifier> children = references.get(fontId);
		if (children == null || children.isEmpty()) {
			return;
		}
		java.util.Set<Integer> own = declared.computeIfAbsent(fontId, key -> new java.util.HashSet<>());
		for (Identifier child : children) {
			resolveReferences(child, declared, references, depth + 1);
			java.util.Set<Integer> childCodepoints = declared.get(child);
			if (childCodepoints != null) {
				own.addAll(childCodepoints);
			}
		}
	}

	/**
	 * Codepoint to tooltip font. Only {@code tooltips/...} fonts are taken, and {@code keybind} wins
	 * over {@code icon} when both declare the same codepoint: that is the font the pack uses to draw
	 * the mouse and key hints inside tooltips.
	 */
	private static java.util.Map<Integer, Identifier> pickTooltipFonts(
			java.util.Map<Identifier, java.util.Set<Integer>> declared) {
		List<Identifier> candidates = new ArrayList<>();
		for (Identifier fontId : declared.keySet()) {
			if (fontId.getPath().startsWith("tooltips/")) {
				candidates.add(fontId);
			}
		}
		candidates.sort(java.util.Comparator.comparingInt(
			fontId -> fontId.getPath().contains("keybind") ? 0 : 1));
		java.util.Map<Integer, Identifier> pick = new java.util.HashMap<>();
		for (Identifier fontId : candidates) {
			for (int codePoint : declared.get(fontId)) {
				pick.putIfAbsent(codePoint, fontId);
			}
		}
		return pick;
	}

	/** The text a single node contributes, ignoring its children. */
	private static String ownText(Component component) {
		if (component.getContents() instanceof PlainTextContents plain) {
			return plain.text();
		}
		if (component instanceof MutableComponent) {
			return "";
		}
		return "";
	}

	private static String contentsName(Component component) {
		return component.getContents().getClass().getSimpleName();
	}

	/** Which private use glyphs a line carries, as hex, so a missing sprite can be matched to the pack. */
	private static String iconSummary(String text) {
		StringBuilder icons = new StringBuilder();
		for (int i = 0; i < text.length() && icons.length() < 60; i++) {
			char c = text.charAt(i);
			if (isIconChar(c)) {
				icons.append(icons.isEmpty() ? "" : " ").append(String.format("U+%04X", (int) c));
			}
		}
		return icons.isEmpty() ? "-" : icons.toString();
	}

	private static String escapeForLog(String text) {
		StringBuilder out = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c < 0x20) {
				out.append(String.format("\\u%04X", (int) c));
			} else {
				out.append(c);
			}
		}
		return out.toString();
	}

	/** Longest sentence the server may have wrapped into consecutive separate lines. */
	private static final int MAX_MERGE_LINES = 4;

	/**
	 * Translates a list of lines (item lore, tooltip, multi-line labels) and joins the ones the server
	 * wrapped into a single sentence.
	 *
	 * <p>Origin Realms splits one sentence over several components, so translating each line on its
	 * own leaves several short lines of half sentences. Two cases are handled:
	 *
	 * <ul>
	 *   <li>a dictionary entry that is the exact concatenation of the whole run wins (precise
	 *       sentence translation, e.g. {@code "Jump twice to take flight in Realms"});</li>
	 *   <li>otherwise, consecutive lines that end mid sentence and start with a lower case word are
	 *       treated as one wrapped sentence: their individual translations are joined back into one
	 *       line, and the English concatenation is harvested so the exact sentence can be translated
	 *       as a whole later.</li>
	 * </ul>
	 */
	public static List<Component> translateLines(List<Component> lines) {
		List<Component> lfLines = com.orqol.lingua.LinguaPort.translateLines(lines);
		if (lfLines != null) {
			return lfLines;
		}
		if (rawMode() || safeMode()) {
			return lines;
		}
		boolean harvest;
		if (forced) {
			harvest = false;
		} else {
			OrqolConfig config = OrqolConfig.get();
			if (disabledByError || !config.langEnabled) {
				return lines;
			}
			harvest = false;
		}
		if (lines == null || lines.isEmpty() || DICTIONARY.isEmpty()) {
			return lines;
		}
		// 物品 tooltip：这里才放行 tooltip 专属词（装扮/宠物/炫彩名），其它绘制路径一律不查。
		TOOLTIP_CONTEXT.set(true);
		try {
			ensureLoaded();
			// 附魔台的候选附魔书：名字不翻，其余（花费等）照常。
			if (isEnchantCandidate(lines)) {
				List<Component> rest = rebuildLines(lines.subList(1, lines.size()), harvest);
				List<Component> out = new ArrayList<>(rest.size() + 1);
				// 名字行原样保留，同时登记到抑制表：tooltip 最终由绘制接缝逐行重画，
				// 那里拿到的只是字符串，会再查一次词典（"Soul Collector" → 灵魂收集）。
				// 不能靠加零宽字符绕过——服务器装饰字体没有 U+200B，会画出方框。
				suppress(lines.get(0).getString());
				out.add(lines.get(0));
				out.addAll(rest);
				return out;
			}
			List<Component> rebuilt = rebuildLines(lines, harvest);
			if (rebuilt != null && rebuilt.size() == lines.size()) {
				net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
				net.minecraft.client.gui.Font font = client == null ? null : client.font;
				List<Component> colored = new ArrayList<>(rebuilt.size());
				for (int i = 0; i < rebuilt.size(); i++) {
					Component original = lines.get(i);
					Component line = preserveColor(rebuilt.get(i), original);
					// 视觉守卫：tooltip 行按原文字宽排版，译文明显更宽就保留英文，
					// 避免中文顶出边框（用户要求「不要出现与原文视觉差距大的内容」）。
					if (font != null && original != null) {
						int ow = font.width(original);
						int tw = font.width(line);
						if (ow > 0 && tw > ow + 16) {
							line = original;
						}
					}
					colored.add(line);
				}
				return colored;
			}
			return rebuilt;
		} catch (Throwable t) {
			disabledByError = true;
			OrQol.LOGGER.warn("[ORQoL] 汉化失败，已禁用", t);
			return lines;
		} finally {
			TOOLTIP_CONTEXT.set(false);
		}
	}

	/** 附魔台候选书名字的抑制表：这些字符串在绘制接缝处不再翻译。 */
	/**
	 * 附魔台候选书书名的抑制表：名字 -> 到期时间（毫秒）。
	 *
	 * <p>tooltip 行表在 {@link #translateLines} 里决定这一行不翻，但 tooltip 最终由绘制接缝
	 * 逐行重画，那里只拿到字符串、会再查一次词典。抑制有过期时间：同一件物品过一会儿
	 * 在背包里正常悬停时，名字还是要能翻的。
	 */
	private static final java.util.Map<String, Long> SUPPRESSED = new java.util.concurrent.ConcurrentHashMap<>();
	private static final long SUPPRESS_MILLIS = 1500L;

	/** 让某段文本在绘制接缝上跳过翻译（LF 聊天模型用：原文保持英文）。 */
	public static void suppressDrawn(String text, long millis) {
		if (text == null || text.isEmpty()) {
			return;
		}
		SUPPRESSED.put(text, System.currentTimeMillis() + millis);
	}

	/** 供接缝查询：这段文本现在是否被要求跳过翻译。 */
	public static boolean isSuppressedDrawn(String text) {
		return text != null && isSuppressedNow(text);
	}

	private static boolean isSuppressedNow(String text) {
		Long until = SUPPRESSED.get(text);
		if (until == null) {
			return false;
		}
		if (System.currentTimeMillis() > until) {
			SUPPRESSED.remove(text);
			return false;
		}
		return true;
	}

	private static void suppress(String text) {
		if (text == null || text.isEmpty()) {
			return;
		}
		long now = System.currentTimeMillis();
		if (SUPPRESSED.size() > 64) {
			SUPPRESSED.entrySet().removeIf(entry -> entry.getValue() < now);
		}
		SUPPRESSED.put(text, now + SUPPRESS_MILLIS);
	}

	private static boolean suppressed(String text) {
		if (text == null) {
			return false;
		}
		if (LAYOUT_LOCKED.contains(text) || LAYOUT_LOCKED.contains(lockKey(text))) {
			return true;
		}
		if (SUPPRESSED.isEmpty()) {
			return false;
		}
		Long until = SUPPRESSED.get(text);
		if (until == null) {
			return false;
		}
		if (until < System.currentTimeMillis()) {
			SUPPRESSED.remove(text);
			return false;
		}
		return true;
	}

	/**
	 * 这条文字现在必须保持英文吗：排版锁定（容器标题等）或者正在做标题带回滚。
	 *
	 * <p>给绘制管线（{@code ActiveTextCollector} 采集入口）用的公开判据。
	 */
	public static boolean keepEnglish(String text) {
		return DRAW_PASSTHROUGH.get() || suppressed(text);
	}

	/** 采集管线（服务端自绘界面主入口）的翻译记录：开发版前 20 条，用来确认这条管线确实在工作。 */
	private static final java.util.concurrent.atomic.AtomicInteger COLLECTOR_LOG_BUDGET =
		new java.util.concurrent.atomic.AtomicInteger(20);

	public static void logCollectorTranslation(String original, String translated, int y) {
		if (com.orqol.BuildInfo.release()) {
			return;
		}
		if (COLLECTOR_LOG_BUDGET.getAndDecrement() <= 0) {
			return;
		}
		com.orqol.OrQol.LOGGER.info("[ORQoL] 采集管线翻译 y={} \"{}\" -> \"{}\"", y, original, translated);
	}

	/**
	 * 这叠物品是不是附魔台货架上的候选附魔书：lore 里有两行以上的 {@code ???}（未鉴定效果）。
	 */
	public static boolean isEnchantCandidateStack(net.minecraft.world.item.ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		net.minecraft.world.item.component.ItemLore lore =
			stack.get(net.minecraft.core.component.DataComponents.LORE);
		return lore != null && isEnchantCandidate(lore.lines());
	}

	/**
	 * 附魔台货架上的候选附魔书（名字 + 两行 "???" 效果）。
	 *
	 * <p>这类书的名字与"点下去实际拿到哪本书"对不上（服务端货架标签和发放不是同一份数据），
	 * 让我们把名字翻成中文只会让人以为买到的是另一个附魔。所以名字保持服务器原样，
	 * tooltip 里其余行（花费、经验）照常翻译。
	 */
	private static boolean isEnchantCandidate(List<Component> lines) {
		if (lines == null || lines.size() < 2) return false;
		int hidden = 0;
		for (Component line : lines) {
			if (line != null && "???".equals(line.getString().trim()) && ++hidden == 2) return true;
		}
		return false;
	}

	/**
	 * 附魔台候选书的书名：tooltip 里已决定不翻，绘制接缝也不能再翻（见 {@link #suppress}）。
	 *
	 * <p>这里曾经加过 U+200B 零宽空格来绕过接缝查词典，但服务器的装饰字体没有这个码位，
	 * 会画成一个方框，所以改成了抑制表。
	 */
	private static Component maskFromTranslation(Component line) {
		return line;
	}

	/** Test hook: runs {@link #translateLines} without touching the config file or Fabric loader. */
	public static void forceForTest() {
		forced = true;
		disabledByError = false;
	}

	/**
	 * Diagnostic switch: while set, translation is a no-op so a caller can inspect the untouched
	 * components the server sent ({@code /orqol tooltip} uses it to show raw lines next to the result).
	 */
	/** 固定翻译模式：不把未命中的文本送去 AI 学习（系统提示/聊天用）。 */
	private static final ThreadLocal<Boolean> NO_LEARN = ThreadLocal.withInitial(() -> false);

	private static final ThreadLocal<Boolean> RAW_MODE = ThreadLocal.withInitial(() -> false);

	public static void setRawMode(boolean raw) {
		RAW_MODE.set(raw);
	}

	public static boolean rawMode() {
		return RAW_MODE.get();
	}

	/**
	 * Human readable verdict for the pair {@code index}/{@code index + 1}: would the joiner treat these
	 * two lines as one wrapped sentence? Printed by {@code /orqol tooltip} so a stuck pair can be
	 * diagnosed from the log alone.
	 */
	public static String pairDecision(List<Component> lines, int index) {
		if (index < 0 || index + 1 >= lines.size()) {
			return "?";
		}
		Component previous = lines.get(index);
		Component next = lines.get(index + 1);
		String previousText = previous.getString();
		String nextText = next.getString();
		String previousChinese = translateText(previousText);
		boolean simple = isSimple(previous) && isSimple(next);
		boolean translated = !previousChinese.equals(previousText)
			&& !translateText(nextText).equals(nextText);
		boolean wrapped = isWrapBoundary(previousText, nextText, previousChinese);
		boolean merge = simple && translated && wrapped;
		return "simple=" + simple + " translated=" + translated + " wrap=" + wrapped
			+ (merge ? " -> merge" : " -> keep separate");
	}

	/**
	 * 带图标字形的一行：以前整行原样返回（保护贴图字形），结果「按键图标 + - Left-Click to Change」
	 * 这类纯提示行永远不翻。这里只放行两种安全情况：
	 *
	 * <ol>
	 *   <li>行首只有 1~2 个图标字形（按键/金币图标），其余是文字：剥掉图标、翻译文字、再拼回；</li>
	 *   <li>行首没有图标、图标在行内（{@code "Currently: <品质横幅> 67"}）：按节点翻译，
	 *       图标节点原样保留，只翻它前后的文字节点。</li>
	 * </ol>
	 *
	 * 行首图标超过 2 个的（面板/页签那种整行画）仍然原样返回，不动排版。
	 */
	/** {@code minecraft:default} 在我们这里已被服务器替换成 ASCII 像素字体，不能画图标。 */
	private static boolean isDefaultFont(FontDescription font) {
		return font instanceof FontDescription.Resource resource
			&& resource.id().getNamespace().equals("minecraft")
			&& resource.id().getPath().equals("default");
	}

	/** 服务端按键提示用的字体（鼠标/键帽图标都在这里）。 */
	private static final FontDescription KEYBIND_FONT =
		new FontDescription.Resource(Identifier.fromNamespaceAndPath("minecraft", "tooltips/keybind"));

	/**
	 * 图标前缀的样式：保留原字体；原样式没有字体时，按码位补上按键提示字体。
	 *
	 * <p>E1xx/E2xx 在默认字体里会落到 ascii.png 的某个字母格（看起来像 "Q"），
	 * 只有 {@code tooltips/keybind} 才把它们画成鼠标/键帽图标。
	 */
	private static Style iconPrefixStyle(Style base, String prefix) {
		FontDescription baseFont = base.getFont();
		boolean usable = baseFont != null && !isDefaultFont(baseFont);
		if (usable) {
			return base;
		}
		boolean pua = false;
		for (int i = 0; i < prefix.length(); i++) {
			char c = prefix.charAt(i);
			if (c < 0x20) {
				continue;
			}
			if (!isIconChar(c)) {
				return base;
			}
			if (c >= 0xE100 && c <= 0xE2FF) {
				pua = true;
			}
		}
		return pua ? base.withFont(KEYBIND_FONT) : base;
	}

	/** 视觉顺序里第 index 个字形实际生效的样式（含继承）；取不到时返回 fallback。 */

	/** 行内含按键提示字形（U+E1xx / U+E2xx）时先不翻译，保住图标。 */
	/**
	 * 把含按键图标的一行按段重建：图标段沿用**原始字形自身的样式**（字体/颜色），文字段换成中文。
	 *
	 * <p>图标字体不是固定写死的：同一行里 \ue203 可能是 tooltips/keybind 的键帽，
	 * 也可能在别的字体里。这里从原始视觉序列里按码位顺序取出每个图标字形实际使用的样式，
	 * 原样套回去，避免再退回默认字体画成字母「Q」。
	 */
	private static Component keyHintLine(Component source, String translated) {
		java.util.List<Integer> glyphCodes = new java.util.ArrayList<>();
		java.util.List<Style> glyphStyles = new java.util.ArrayList<>();
		try {
			source.getVisualOrderText().accept((idx, style, cp) -> {
				if (isIconChar((char) cp)) {
					glyphCodes.add(cp);
					glyphStyles.add(style);
				}
				return true;
			});
		} catch (Throwable ignored) {
			// 取不到视觉样式时退回行样式 + keybind 字体
		}
		Style base = source.getStyle();
		MutableComponent out = Component.empty().withStyle(base);
		int glyphIndex = 0;
		int i = 0;
		while (i < translated.length()) {
			char c = translated.charAt(i);
			if (isIconChar(c)) {
				int end = i + 1;
				while (end < translated.length()) {
					char next = translated.charAt(end);
					if (isIconChar(next) || next == ' ') {
						end++;
					} else {
						break;
					}
				}
				String run = translated.substring(i, end);
				Style style = glyphIndex < glyphStyles.size() ? glyphStyles.get(glyphIndex) : null;
				if (style == null || style.getFont() == null || isDefaultFont(style.getFont())) {
					style = (style == null ? base : style).withFont(KEYBIND_FONT);
				}
				// 空格不能跟着图标字体走：keybind 字体里的空格是一个方框，必须在默认字体里画。
				int runStart = 0;
				for (int k = 1; k <= run.length(); k++) {
					boolean atEnd = k == run.length();
					boolean spaceNow = !atEnd && run.charAt(k) == ' ';
					boolean spacePrev = !atEnd && k > 0 && run.charAt(k - 1) == ' ';
					if (atEnd || spaceNow || spacePrev) {
						String part = run.substring(runStart, k);
						boolean isSpace = part.isBlank();
						out.append(literalWith(part, isSpace ? base : style));
						runStart = k;
					}
				}
				glyphIndex += (int) run.chars().filter(ch -> ch >= 0xE100 && ch <= 0xE2FF).count();
				i = end;
				continue;
			}
			int end = i + 1;
			while (end < translated.length()) {
				char next = translated.charAt(end);
				if (isIconChar(next)) {
					break;
				}
				end++;
			}
			String text = cleanSpaces(translated.substring(i, end));
			Style textBase = textLeafStyle(source);
			out.append(literalWith(text, styleForStyle(textBase == null ? base : textBase, text)));
			i = end;
		}
		return out;
	}

	private static boolean hasKeyHintGlyphs(String text) {
		if (text == null) {
			return false;
		}
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= 0xE100 && c <= 0xE2FF) {
				return true;
			}
		}
		return false;
	}

	/** 一次性诊断：把这些行的每个叶子（文本/字体/颜色）写进日志。 */
	private static final java.util.concurrent.atomic.AtomicInteger KEY_LINE_LOG =
		new java.util.concurrent.atomic.AtomicInteger(6);

	private static void logKeyHintLine(String tag, Component line) {
		if (line == null || KEY_LINE_LOG.getAndDecrement() <= 0) {
			return;
		}
		StringBuilder out = new StringBuilder();
		for (Component leaf : line.toFlatList()) {
			Style style = leaf.getStyle();
			out.append('[').append(leaf.getString().replace("\n", "\\n")).append('|')
				.append(style.getFont() == null ? "-" : style.getFont()).append('|')
				.append(style.getColor() == null ? "-" : Integer.toHexString(style.getColor().getValue()))
				.append(']');
		}
		OrQol.LOGGER.info("[ORQoL] 按键行 {} \"{}\" -> {}", tag, line.getString(), out);
	}

	private static Style glyphStyle(Component line, int index, Style fallback) {
		Style[] out = new Style[1];
		int[] seen = {0};
		try {
			line.getVisualOrderText().accept((idx, style, cp) -> {
				if (seen[0] == index) {
					out[0] = style;
					return false;
				}
				seen[0]++;
				return true;
			});
		} catch (Throwable ignored) {
			// 读不到视觉样式就按 fallback 处理
		}
		return out[0] == null ? fallback : out[0];
	}

	/** 把行首 count 个字形按各自样式拼回去（图标原色/原字体不变）。 */
	private static Component glyphRuns(Component line, int count, Style fallback) {
		java.util.List<Style> styles = new java.util.ArrayList<>();
		java.util.List<Integer> codes = new java.util.ArrayList<>();
		try {
			line.getVisualOrderText().accept((idx, style, cp) -> {
				if (styles.size() >= count) {
					return false;
				}
				styles.add(style);
				codes.add(cp);
				return true;
			});
		} catch (Throwable ignored) {
			return null;
		}
		if (codes.size() < count) {
			return null;
		}
		MutableComponent out = Component.empty();
		StringBuilder buf = new StringBuilder();
		Style run = null;
		for (int i = 0; i < codes.size(); i++) {
			Style style = styles.get(i);
			if (run != null && !run.equals(style)) {
				out.append(literalWith(buf.toString(), run));
				buf.setLength(0);
			}
			run = style;
			buf.appendCodePoint(codes.get(i));
		}
		if (run != null && buf.length() > 0) {
			out.append(literalWith(buf.toString(), run));
		}
		return out;
	}

	/**
	 * 按键提示行的「分段样式」路径：图标前缀之后如果被服务器拆成多个 style 段
	 * （{@code "Left-Click"} 浅蓝 + {@code " to open Webstore"} 蓝），逐段查词并保留各自颜色。
	 *
	 * @return 全部文字段都有译文时返回重建后的组件；任一段没有就返回 {@code null}（交给整段句式）
	 */
	private static Component translateStyledHint(Component line, int prefixEnd) {
		List<Component> leaves = line.toFlatList();
		if (leaves == null || leaves.size() < 2) {
			return null;
		}
		int consumed = 0;
		boolean sawText = false;
		boolean translatedAny = false;
		MutableComponent out = Component.empty().withStyle(line.getStyle());
		for (Component leaf : leaves) {
			if (leaf == null) {
				continue;
			}
			String raw = leaf.getString();
			if (raw.isEmpty()) {
				continue;
			}
			if (consumed < prefixEnd) {
				out.append(literalWith(raw, leaf.getStyle()));
				consumed += raw.length();
				continue;
			}
			consumed += raw.length();
			String core = raw.trim();
			if (core.isEmpty() || !containsLetter(core)) {
				out.append(literalWith(raw, leaf.getStyle()));
				continue;
			}
			sawText = true;
			String zh = translateText(core);
			if (zh == null || zh.equals(core)) {
				zh = patternTranslate(core);
			}
			if (zh == null || zh.equals(core) || !containsCjk(zh)) {
				return null;
			}
			translatedAny = true;
			int lead = raw.indexOf(core);
			String head = lead > 0 ? raw.substring(0, lead) : "";
			String tail = raw.substring(lead + core.length());
			out.append(literalWith(head + zh + tail, styleForStyle(glyphStyle(line, consumed - raw.length(), leaf.getStyle()), zh)));
		}
		return sawText && translatedAny ? out : null;
	}

	private static Component translateIconLine(Component line) {
		if (line == null) {
			return null;
		}
		String raw = line.getString();
		// 行首图标之间可能夹着空格（"\ue203 \ue102 Shift-click to withdraw"），
		// 之前只数连续图标，空格把第二个图标挤到正文里，整行重建后两个图标都退回默认字体。
		int icons = 0;
		int pos = 0;
		while (pos < raw.length()) {
			char c = raw.charAt(pos);
			if (isIconChar(c)) {
				icons++;
				pos++;
			} else if (c == ' ' && icons > 0) {
				pos++;
			} else {
				break;
			}
		}
		int prefixEnd = pos;
		if (icons > 2) {
			return null;
		}
		if (failedInput("translateIconLine", raw)) return null;
		try {
			if (icons == 0) {
				Component rebuilt = translate(line);
				if (rebuilt != null && !rebuilt.getString().equals(raw)) {
					return rebuilt;
				}
				// translate() 只查词典；"- Left-Click to Change" 这类只有句式命中，再试一次句式。
				String patterned = patternTranslate(raw.trim());
				if (patterned != null && !patterned.equals(raw)) {
					return literalWith(patterned, textLeafStyle(line));
				}
				return null;
			}
			String body = raw.substring(prefixEnd);
			if (body.isBlank() || !containsLetter(body)) {
				return null;
			}
			// 多段样式（浅蓝「左键点击」+ 蓝「以打开网页商店」）：逐段查词、逐段保留样式，
			// 全部命中才采用；否则退回下面的整段句式翻译（至少文字会翻，只是同色）。
			Component styled = translateStyledHint(line, prefixEnd);
			if (styled != null) {
				return styled;
			}
			// 先试句式（按键提示行基本都是句式），命中就保留图标前缀 + 翻译后的正文。
			String patterned = patternTranslate(body.trim());
			if (patterned != null) {
				String prefix = raw.substring(0, prefixEnd);
				Style textStyle = glyphStyle(line, prefixEnd, textLeafStyle(line));
				MutableComponent out = Component.empty().withStyle(line.getStyle());
				// 图标是位图字形（鼠标/键帽），图片自带颜色，字体必须沿用整行原来的字体；
				// 用逐字形样式重建会把键帽映射到别的字形（"Q" 就是这么冒出来的）。
				out.append(literalWith(prefix, iconPrefixStyle(line.getStyle(), prefix)));
				String spacer = body.startsWith(" ") ? " " : "";
				out.append(literalWith(spacer + patterned, styleForStyle(textStyle, patterned)));
				return out;
			}
			String done = decorateCore(raw);
			if (done == null || done.equals(raw)) {
				return null;
			}
			// 整行沿用**文字叶子**的样式：这句蓝色提示原本就蓝在文字节点上，用根样式会变白。
			return literalWith(done, textLeafStyle(line));
		} catch (Throwable t) {
			brokenOnce("translateIconLine", raw, t);
			return null;
		}
	}

	/** 用样式直接造一个字面量（不走 literal(String, Component) 的根样式）。 */
	private static Component literalWith(String text, Style style) {
		MutableComponent piece = Component.literal(text);
		piece.setStyle(style);
		return piece;
	}

	/** 行的第一片叶子样式（图标那一片）。 */
	private static Style firstLeafStyle(Component line) {
		List<Component> leaves = line.toFlatList();
		return leaves.isEmpty() ? line.getStyle() : leaves.getFirst().getStyle();
	}

	/**
	 * 行里**承载文字**的那片叶子的样式。工具栏提示的蓝色/金色都挂在这个节点上，
	 * 而行的根样式通常是白色，所以重排整行时必须用它，否则翻译出来就掉色。
	 */
	/**
	 * 颜色不变量：译文若**完全没有**颜色，而原文文字叶子带颜色，就把原文颜色套到译文根样式上。
	 *
	 * <p>根因：服务端把说明行写成一个「根样式白色 + 文字叶子灰色」的组件，某些翻译分支
	 * （整行句式、重建后合并）会产出无颜色的新组件，绘制时按默认白色画出来——原文的灰就丢了。
	 * 只在译文没有任何显式颜色时套用，已经带颜色的分段（浅蓝按键 + 蓝动作）不受影响。
	 */
	private static Component preserveColor(Component translated, Component original) {
		if (translated == null || original == null) {
			return translated;
		}
		try {
			Style sourceStyle = textLeafStyle(original);
			if (sourceStyle == null || sourceStyle.getColor() == null) {
				return translated;
			}
			net.minecraft.network.chat.TextColor rootColor = original.getStyle().getColor();
			// 译文只要还是「单色」（根样式 + 叶子最多一种颜色），就按原文文字叶子的颜色重涂。
			// 原文常见形态是「根样式白色 + 文字叶子灰色」，翻译后根样式仍是白色，
			// 之前只在「完全无颜色」时才补，所以这种行一直是白的。
			net.minecraft.network.chat.TextColor only = translated.getStyle().getColor();
			for (Component leaf : translated.toFlatList()) {
				net.minecraft.network.chat.TextColor color = leaf.getStyle().getColor();
				if (color == null) {
					continue;
				}
				if (only == null) {
					only = color;
				} else if (!only.equals(color)) {
					return translated;
				}
			}
			// 判定标准：译文是不是「默认白」。是 → 沿用原文颜色重涂；不是（例如附魔行被
			// 翻译层统一成金色）→ 尊重译文的颜色，绝不盖回去。原文本来就是白色时重涂也无变化。
			int translatedColor = only == null ? 0xFFFFFF : only.getValue();
			if (translatedColor != 0xFFFFFF) {
				return translated;
			}
			if (sourceStyle.getColor().getValue() == 0xFFFFFF) {
				return translated;
			}
			return translated.copy().withStyle(translated.getStyle()
				.withColor(sourceStyle.getColor()));
		} catch (Throwable ignored) {
			return translated;
		}
	}

	private static Style textLeafStyle(Component line) {
		Style fallback = line.getStyle();
		for (Component leaf : line.toFlatList()) {
			String text = leaf.getString();
			if (text.isEmpty() || isSpriteOnly(text)) {
				continue;
			}
			if (containsLetter(text)) {
				return leaf.getStyle();
			}
			fallback = leaf.getStyle();
		}
		return fallback;
	}

		private static List<Component> rebuildLines(List<Component> lines, boolean harvest) {
		// 带私有区图标字形的行（成就奖励的 ♥ ◉ 🔶、按键提示等）整行原样返回：这些图标的正确
		// 外观取决于服务端给这一行用的字体，而重建行只能产出一个 Component，图标会被换成默认
		// 字体里的同名码位（整块面板）或空心方框。宁可这一行保持英文，也不要把图标画错。
		//
		// 只把**连续的纯文字行**成段交给原来的重建逻辑（它会在段内合并被服务端拆开的句子），
		// 图标行原样夹在中间。这样行数、顺序、合并行为都不会错位——上一版为了保留图标把
		// 整表按索引塞回去，结果重建合并了行、留下 null，渲染时 NPE 崩溃。
		// 只有奖励行保持英文：用户要求「画面贴近服务器原版」，而奖励行里 ♥ ◉ 🔶 与数字混排，
		// 一旦重排就和服务端的排版不一致。图标本身由 rebuild() 的**按节点**处理保留（见下）。
		if (lines.stream().noneMatch(line -> line != null && isRewardLine(line.getString()))) {
			return rebuildLinesPlain(lines, harvest);
		}
		List<Component> out = new ArrayList<>(lines.size());
		int index = 0;
		while (index < lines.size()) {
			Component line = lines.get(index);
			// 奖励行本身就是“保持原样”的行：它必须在这里被**消费掉**，否则下面找段尾的循环会
			// 在 index 处立刻 break，算出空段、index 不前进 —— 0.3.7 的徽章界面卡死就是它。
			// 注意 ♥ ◉ 🔶 是普通 Unicode，不是私有区字形，hasIconGlyph 认不出来，所以这条
			// 分支必须单独判断 isRewardLine，不能指望图标那一条。
			if (line != null && (hasIconGlyph(line.getString()) || isRewardLine(line.getString()))) {
				// 图标行里也有「按键图标 + - Left-Click to Change」这种纯提示行：
				// 只要行首图标不超过 2 个，就剥掉图标翻文字再拼回去（图标节点保持原字体）。
				Component translatedIconLine = translateIconLine(line);
				out.add(translatedIconLine != null ? translatedIconLine : line);
				index++;
				continue;
			}
			int end = index;
			while (end < lines.size()) {
				Component next = lines.get(end);
				if (next != null && isRewardLine(next.getString())) {
					break;
				}
				end++;
			}
			if (end <= index) {
				// 兜底：任何情况下都要保证 index 前进，宁可少合并也绝不空转。
				out.add(line);
				index++;
				continue;
			}
			out.addAll(rebuildLinesPlain(lines.subList(index, end), harvest));
			index = end;
		}
		return out;
	}

	private static List<Component> rebuildLinesPlain(List<Component> lines, boolean harvest) {
		List<Component> out = new ArrayList<>(lines.size());
		boolean changed = false;
		int index = 0;
		while (index < lines.size()) {
			// 服务器截断长名字时会在末尾接一个独立的 "..."（附魔台候选词条就是 "Sharpnes..."）。
			// 这种行显示的是**截断后的名字**，我们只认得完整的 "Sharpness"，翻出来会让人以为
			// 点击买到的就是这个名字，和实际拿到的附魔书对不上。整行原样返回，和面板上那串
			// 符文标签保持一致。
			String plainRaw = lines.get(index).getString();
			int iconCount = 0;
			for (int ci = 0; ci < plainRaw.length(); ci++) {
				if (isIconChar(plainRaw.charAt(ci))) {
					iconCount++;
				}
			}
			// 含正常英文单词的行不能按「图标行」跳过：家具商店的价格行是
			// "Price: <金币> 1,000"，图标占比正好触到这条阈值，以前整行原样返回，
			// 所以只有家具的价格一直没翻译。面板字形那种纯图形行没有英文单词，仍走原逻辑。
			boolean hasWords = plainRaw.matches("(?s).*[A-Za-z]{3,}.*");
			if (!plainRaw.isEmpty() && iconCount * 10 >= plainRaw.length() * 4 && !hasWords) {
				out.add(lines.get(index));
				index++;
				continue;
			}


			if (plainRaw.endsWith(" Finish Token")) {
				String tokenTranslated = canonicalFinishTokenName(plainRaw);
				if (tokenTranslated != null) {
					out.add(literalWith(tokenTranslated, textLeafStyle(lines.get(index))));
					index++;
					continue;
				}
			}
			if (isTruncatedLine(lines.get(index))) {
				out.add(lines.get(index));
				index++;
				continue;
			}
			// 带图标字形的单行（「按键图标 + - Left-Click to Change」、图标 + 物品名）：
			// 先试着剥图标翻文字再拼回；失败（纯图标行/多于 2 个行首图标）再按原来的
			// 「图标行不参与换行合并」逻辑走。以前这条只在含奖励行的 tooltip 里生效，
			// 所以 Gestures 收藏栏那种普通 tooltip 的提示行一直没翻。
			// 带按键提示字形（U+E1xx/U+E2xx）的行：按段重建，图标段用 keybind 字体，文字段用中文。
			String glyphRaw = lines.get(index).getString();
			if (hasKeyHintGlyphs(glyphRaw)) {
				// 先剥掉行首图标（含图标间空格），只翻后面的文字，再把图标拼回去。
				int glyphEnd = 0;
				while (glyphEnd < glyphRaw.length()) {
					char gc = glyphRaw.charAt(glyphEnd);
					if ((gc >= 0xE100 && gc <= 0xE2FF) || (gc == ' ' && glyphEnd > 0)) {
						glyphEnd++;
					} else {
						break;
					}
				}
				String glyphPrefix = glyphRaw.substring(0, glyphEnd);
				String glyphBody = glyphRaw.substring(glyphEnd).trim();
				String glyphBodyTranslated = translateText(glyphBody);
				if (glyphBodyTranslated == null || glyphBodyTranslated.equals(glyphBody)) {
					glyphBodyTranslated = patternTranslate(glyphBody);
				}
				if (glyphBodyTranslated != null && !glyphBodyTranslated.equals(glyphBody)
					&& containsCjk(glyphBodyTranslated)) {
					out.add(keyHintLine(lines.get(index), glyphPrefix + glyphBodyTranslated));
				} else {
					// 整行（含图标）命中整句词条时同样分段重建。
					String glyphTranslated = translateText(glyphRaw);
					if (glyphTranslated == null || glyphTranslated.equals(glyphRaw)) {
						glyphTranslated = patternTranslate(glyphRaw);
					}
					if (glyphTranslated != null && !glyphTranslated.equals(glyphRaw)
						&& containsCjk(glyphTranslated)) {
						out.add(keyHintLine(lines.get(index), glyphTranslated));
					} else {
						out.add(lines.get(index));
					}
				}
				index++;
				continue;
			}
			if (hasHudFontLine(lines.get(index))) {
				out.add(translateHudLine(lines.get(index)));
				index++;
				continue;
			}
			if (countIconGlyphs(lines.get(index).getString()) > 2) {
				out.add(lines.get(index));
				index++;
				continue;
			}
			if (hasIconGlyph(lines.get(index).getString())) {
				Component iconTranslated = translateIconLine(lines.get(index));
				if (iconTranslated != null) {
					out.add(iconTranslated);
					index++;
					changed = true;
					continue;
				}
			}
			// A list row ("• All", "• Blocks") is one entry of a menu, never a sentence the server wrapped.
			// Joining two rows would turn the dropdown into a two-column mess and break the row the GUI
			// highlights as the current selection. The same holds for a header ("Show items:"), and for a
			// line that carries sprite icons: "␁ Left-click to visit Realm" and "␁ Right-click to pin
			// Realm" are two independent action rows, and gluing them put both hints on one line.
			boolean listRow = isStandaloneRow(lines.get(index).getString())
				|| hasIconGlyph(lines.get(index).getString());
			int limit = Math.min(MAX_MERGE_LINES, lines.size() - index);
			boolean done = false;
			for (int count = limit; count >= 2 && !listRow; count--) {
				if (!joinJustified(lines, index, count)) {
					continue;
				}
				String exact = exactTranslation(lines, index, count);
				if (exact == null) {
					continue;
				}
				out.add(literal(exact, lines.get(index)));
				index += count;
				done = true;
				changed = true;
				break;
			}
			if (done) {
				continue;
			}
			int run = listRow ? 1 : wrappedRun(lines, index);
			if (run >= 2) {
				StringBuilder chinese = new StringBuilder();
				// "Increases walking speed" + "when sneaking" reads as "提高行走速度" + "潜行时" in
				// English order, which is backwards in Chinese: a trailing condition line goes first.
				if (startsWithCondition(lines.get(index + run - 1).getString())) {
					chinese.append(translateText(lines.get(index + run - 1).getString()));
					for (int k = 0; k < run - 1; k++) {
						chinese.append(translateText(lines.get(index + k).getString()));
					}
				} else {
					for (int k = 0; k < run; k++) {
						chinese.append(translateText(lines.get(index + k).getString()));
					}
				}
				out.add(literal(chinese.toString(), lines.get(index)));
				index += run;
				changed = true;
				continue;
			}
			Component line = lines.get(index);
			Component mapped = translate(line);
			Component painted = paintEnchantLine(mapped);
			changed |= mapped != line || painted != mapped;
			out.add(painted);
			index++;
		}
		return changed ? out : lines;
	}

	/** Orange for a real enchantment, grey for one of the free slots ({@code Style} colours are RGB). */
	private static final int ENCHANT_COLOUR = 0xFFAA00;
	private static final int FREE_SLOT_COLOUR = 0xAAAAAA;

	/**
	 * Gives every "+ <enchantment> <level>" line the same colour, and every "+ Available Slot" line the
	 * grey of an empty slot.
	 *
	 * <p>The server colours the enchantment lines by its own rules, so the same enchantment can come out
	 * white on one weapon and orange on the next (the enchantment list is built per item, and a line the
	 * server happens to draw with its base colour shows up white). Reading "+ Sharpness V" is a matter
	 * of the level, not of the colour, so the colour is normalised here.
	 */
	private static Component paintEnchantLine(Component line) {
		if (line == null) {
			return null;
		}
		String raw = line.getString();
		int start = 0;
		while (start < raw.length()
			&& (isIconChar(raw.charAt(start)) || Character.isWhitespace(raw.charAt(start)))) {
			start++;
		}
		String text = raw.substring(start).trim();
		boolean looksLikeRow = text.startsWith("+ ") || text.contains("可用槽位")
			|| text.contains("Available Slot");
		// A skin line ("+ Blossom Skin") shares the "+ " shape but is not an enchantment: it belongs to
		// the item's cosmetics and keeps its own colour.
		if (looksLikeRow && text.contains("Skin")) {
			looksLikeRow = false;
		}
		if (!looksLikeRow || !text.startsWith("+ ") || text.length() < 4) {
			return line;
		}
		boolean free = text.contains("可用槽位") || text.contains("Available Slot");
		int colour = free ? FREE_SLOT_COLOUR : ENCHANT_COLOUR;
		Component painted = recolour(line, colour);
		return painted;
	}

	private static String colourName(Style style) {
		return style.getColor() == null ? "-" : Integer.toHexString(style.getColor().getValue());
	}


	/**
	 * Colour that must be used for a line at the draw call.
	 *
	 * <p>Origin Realms draws its enchantment list as a fade: the colour is passed to the draw call itself,
	 * so the last rows of a list come out white or grey while the earlier ones are orange. Normalising the
	 * component style alone has no visible effect on those rows - the colour argument has to be replaced.
	 */
	public static int enchantColour(String text, int fallback) {
		int target = enchantStyleColour(text);
		if (target < 0) {
			return fallback;
		}
		// keep the alpha the caller used (the draw colour is ARGB, the style colour above is RGB)
		int alpha = (fallback >>> 24) & 0xFF;
		return (alpha << 24) | (target & 0xFFFFFF);
	}

	/** The {@link Style} colour an enchantment or free-slot row must use, or {@code -1} for other lines. */
	public static int enchantStyleColour(String text) {
		if (text == null || text.isEmpty()) {
			return -1;
		}
		int start = 0;
		while (start < text.length()
			&& (isIconChar(text.charAt(start)) || Character.isWhitespace(text.charAt(start)))) {
			start++;
		}
		String body = text.substring(start).trim();
		if (!body.startsWith("+ ") || body.length() < 4 || body.contains("Skin")) {
			return -1;
		}
		return body.contains("可用槽位") || body.contains("Available Slot")
			? FREE_SLOT_COLOUR : ENCHANT_COLOUR;
	}

	/**
	 * Rebuilds a pre-built sequence with one colour on every glyph.
	 *
	 * <p>A glyph keeps its own style, and a style colour beats the colour argument of the draw call: the
	 * tooltip lines the server builds itself carry the colour in the sequence, so replacing the argument
	 * changed nothing on screen. Rebuilding the sequence is what actually recolours those rows. Fonts,
	 * click and hover events and the index of every glyph are kept as they are.
	 */
	public static FormattedCharSequence paintSequence(FormattedCharSequence sequence) {
		if (sequence == null) {
			return null;
		}
		int target = enchantStyleColour(sequenceText(sequence));
		if (target < 0) {
			return sequence;
		}
		List<Style> styles = new ArrayList<>();
		List<Integer> codes = new ArrayList<>();
		sequence.accept((index, style, codePoint) -> {
			styles.add(style.withColor(target));
			codes.add(codePoint);
			return true;
		});
		return sink -> {
			for (int i = 0; i < codes.size(); i++) {
				if (!sink.accept(i, styles.get(i), codes.get(i))) {
					return false;
				}
			}
			return true;
		};
	}

	/** The plain text of a pre-built sequence, for the colour decision at the draw call. */
	public static String sequenceText(FormattedCharSequence sequence) {
		if (sequence == null) {
			return null;
		}
		StringBuilder out = new StringBuilder();
		sequence.accept((index, style, codePoint) -> {
			out.appendCodePoint(codePoint);
			return true;
		});
		return out.toString();
	}

	/** Rebuilds a line with the same text, styles and fonts, but one colour throughout. */
	private static Component recolour(Component source, int colour) {
		MutableComponent out;
		if (source.getContents() instanceof PlainTextContents plain) {
			out = Component.literal(plain.text());
		} else {
			out = Component.empty();
		}
		out.setStyle(source.getStyle().withColor(colour));
		for (Component sibling : source.getSiblings()) {
			out.append(recolour(sibling, colour));
		}
		return out;
	}

	/** The exact concatenation of {@code count} consecutive lines, trimmed. */
	private static String join(List<Component> lines, int from, int count) {
		StringBuilder joined = new StringBuilder();
		for (int k = 0; k < count; k++) {
			joined.append(lines.get(from + k).getString());
		}
		return joined.toString().trim();
	}

	/**
	 * The same lines joined with a single space between them. Origin Realms wraps on word boundaries
	 * ("Jump twice to take" + "Flight in Realms" is really "Jump twice to take flight in Realms"), so
	 * the glued form alone never matches those sentences.
	 */
	private static String joinSpaced(List<Component> lines, int from, int count) {
		StringBuilder joined = new StringBuilder();
		for (int k = 0; k < count; k++) {
			String part = lines.get(from + k).getString().trim();
			if (part.isEmpty()) {
				continue;
			}
			if (joined.length() > 0) {
				joined.append(' ');
			}
			joined.append(part);
		}
		return joined.toString().trim();
	}

	/** A whole-sentence entry for these lines, trying both ways the server may have wrapped them. */
	private static String exactTranslation(List<Component> lines, int from, int count) {
		String glued = join(lines, from, count);
		String exact = lookupLoose(glued);
		if (exact != null) {
			return exact;
		}
		String spaced = joinSpaced(lines, from, count);
		if (!spaced.equals(glued)) {
			return lookupLoose(spaced);
		}
		return null;
	}


	/**
	 * How many lines starting at {@code from} look like one sentence the server wrapped: each line ends
	 * without terminal punctuation, the next one starts with a lower case letter, every line has its own
	 * translation, and none of them carries siblings of its own.
	 */
	private static int wrappedRun(List<Component> lines, int from) {
		int count = 1;
		while (count < MAX_MERGE_LINES && from + count < lines.size()) {
			Component previous = lines.get(from + count - 1);
			Component next = lines.get(from + count);
			if (!isSimple(previous) || !isSimple(next)) {
				break;
			}
			if (translateText(previous.getString()).equals(previous.getString())
				|| translateText(next.getString()).equals(next.getString())) {
				break;
			}
			if (!isWrapBoundary(previous.getString(), next.getString(),
				translateText(previous.getString()))) {
				break;
			}
			count++;
		}
		return count;
	}

	/**
	 * How many lines starting at {@code from} are one sentence the server wrapped, judged on the text
	 * alone (no translation needed): every line ends without terminal punctuation and the next one
	 * continues with a lower case letter.
	 */
	private static int wrappedSpan(List<Component> lines, int from) {
		int count = 1;
		while (count < MAX_MERGE_LINES && from + count < lines.size()) {
			Component previous = lines.get(from + count - 1);
			Component next = lines.get(from + count);
			if (!isSimple(previous) || !isSimple(next) || !isWrapBoundary(previous.getString(), next.getString())) {
				// The server also wraps on word boundaries and capitalises the next line
				// ("Jump twice to take" + "Flight in Realms"): the previous translation ending on a
				// connector character ("二段跳以") proves the sentence continues.
				if (!isSimple(previous) || !isSimple(next)
					|| !isWrapBoundary(previous.getString(), next.getString(),
						translateText(previous.getString()))) {
					break;
				}
			}
			count++;
		}
		return count;
	}

	/** True for a menu row ("• All", "▪ Blocks"): one entry, never half of a wrapped sentence. */
	private static boolean isListRow(String text) {
		String trimmed = text.trim();
		if (trimmed.isEmpty()) {
			return false;
		}
		return "•▪‣·".indexOf(trimmed.charAt(0)) >= 0
			|| trimmed.startsWith("- ") || trimmed.startsWith("> ");
	}

	/**
	 * True for a row that is a complete entry on its own and therefore never part of a sentence
	 * wrapped by the server: a menu row ({@link #isListRow}) or a header closing on a colon
	 * ("Show items:", "Rewards:").
	 */
	private static boolean isStandaloneRow(String text) {
		String trimmed = text.trim();
		return isListRow(trimmed) || trimmed.endsWith(":") || trimmed.endsWith("：");
	}

	/**
	 * Decides whether a multi line dictionary hit may really glue these lines together.
	 *
	 * <p>The dictionary also records the concatenation of neighbouring lines (that is how a wrapped
	 * sentence gets its whole-sentence translation), so an entry alone does not prove the lines
	 * belong together. Harvest noise such as {@code "• All • Blocks"} or {@code "Price Seller"} turns
	 * a list of independent rows into one line: the auction dropdown grew a second column and the
	 * row the GUI highlights stopped matching what was drawn.
	 *
	 * <p>So a join has to be justified by the wrap heuristic at every boundary; when the heuristic
	 * cannot tell, the join is rejected as soon as both halves are complete entries themselves
	 * (which is exactly the shape of the noise).
	 */
	/** 只翻译内层名词（用于 {@code "X Exclusive"} 这类句式）；查不到就原样保留。 */
	private static String innerTranslated(String inner) {
		if (inner == null || inner.isEmpty()) {
			return "";
		}
		String hit = dict(inner);
		if (hit != null) {
			return hit;
		}
		String patterned = patternTranslate(inner);
		if (patterned != null) {
			return patterned;
		}
		String stripped = stripLeadingIcons(inner);
		String strippedHit = stripped.equals(inner) ? null : dict(stripped);
		return strippedHit != null ? strippedHit : stripped;
	}

	/** 去掉行首的私有区图标字形与前导空白。 */
	private static String stripLeadingIcons(String text) {
		int start = 0;
		while (start < text.length()
			&& (isIconChar(text.charAt(start)) || Character.isWhitespace(text.charAt(start)))) {
			start++;
		}
		return start == 0 ? text : text.substring(start);
	}

	private static boolean joinJustified(List<Component> lines, int from, int count) {
		// 服务器样式标注出的作者行（乐谱/歌本）不参与整句合并，永不翻译。
		try {
			for (int k = 0; k < count && from + k < lines.size(); k++) {
				String rawLine = lines.get(from + k).getString();
				String plainLine = net.minecraft.ChatFormatting.stripFormatting(rawLine);
				if (com.linguafranca.TextTranslator.isTooltipAuthor(rawLine)
						|| com.linguafranca.TextTranslator.isTooltipAuthor(plainLine)) {
					return false;
				}
			}
		} catch (Throwable ignored) {
		}
		// A whole-sentence entry for exactly these lines settles the question on its own - but only
		// when the lines really do read as one sentence. A wrapped sentence is long ("Add an Enchant"
		// + "Slot to your gear!" is four or more words); a stale entry that glued two neighbouring
		// rows together ("Price" + "Seller") is short and must stay ignored, which is what the
		// independent-rows rule below is for.
		String exact = exactTranslation(lines, from, count);
		if (exact != null && wordsIn(joinSpaced(lines, from, count)) >= 4) {
			return true;
		}
		for (int k = 1; k < count; k++) {
			String previous = lines.get(from + k - 1).getString();
			String next = lines.get(from + k).getString();
			if (isWrapBoundary(previous, next)
				|| isWrapBoundary(previous, next, translateText(previous))) {
				continue;
			}
			if (isKnownLine(previous) && isKnownLine(next)) {
				return false;
			}
		}
		return true;
	}

	/** How many space separated words a line has; decorations do not count. */
	private static int wordsIn(String text) {
		String trimmed = text == null ? "" : text.trim();
		if (trimmed.isEmpty()) {
			return 0;
		}
		int words = 1;
		for (int i = 0; i < trimmed.length(); i++) {
			if (trimmed.charAt(i) == ' ') {
				words++;
			}
		}
		return words;
	}

	/** True when this exact trimmed text has its own dictionary entry, i.e. it stands alone. */
	private static boolean isKnownLine(String text) {
		String trimmed = text.trim();
		return !trimmed.isEmpty() && DICTIONARY.containsKey(trimmed);
	}

	/**
	 * A line may be glued onto its neighbour when its whole visible text is plain: 26.3 tooltip lines are
	 * built as a text node plus literal siblings ({@code "Jab enemies at range and"} arrives as
	 * {@code Text + LiteralContents}), so requiring a single {@link PlainTextContents} node rejected every
	 * real tooltip. Translation keys are still excluded: those must be left to vanilla's own language
	 * file, and their resolved text is not stable in the client.
	 */
	private static boolean isSimple(Component component) {
		if (component.getContents() instanceof TranslatableContents) {
			return false;
		}
		for (Component sibling : component.getSiblings()) {
			if (sibling.getContents() instanceof TranslatableContents) {
				return false;
			}
		}
		return !component.getString().isEmpty();
	}

	/** "when sneaking", "while underwater" ... a condition line that belongs before the effect. */
	private static boolean startsWithCondition(String text) {
		String trimmed = text.trim();
		int space = trimmed.indexOf(' ');
		String first = (space < 0 ? trimmed : trimmed.substring(0, space)).toLowerCase(Locale.ROOT);
		return first.equals("when") || first.equals("while") || first.equals("if")
			|| first.equals("after") || first.equals("before") || first.equals("during")
			|| first.equals("whenever") || first.equals("once") || first.equals("upon");
	}

	/**
	 * Words that cannot end an English sentence: a line ending on one of them is a fragment the server
	 * wrapped ("Chance for arrows to", "Jab enemies at range and").
	 */
	private static final Set<String> OPEN_WORDS = Set.of(
		"to", "and", "of", "with", "for", "in", "on", "at", "by", "from", "as", "the", "a", "an",
		"your", "you", "is", "are", "that", "which", "or", "but", "nor", "if", "when", "while", "than");

	/** True when the text stops on a word that needs a continuation. */
	private static boolean endsWithOpenWord(String text) {
		String trimmed = text.trim();
		int space = trimmed.lastIndexOf(' ');
		String last = (space < 0 ? trimmed : trimmed.substring(space + 1)).toLowerCase(Locale.ROOT);
		last = last.replaceAll("[^a-z']", "");
		return !last.isEmpty() && OPEN_WORDS.contains(last);
	}

	/** True when the text already finished its sentence and cannot continue on the next line. */
	private static boolean endsSentence(String text) {
		String trimmed = text.trim();
		if (trimmed.isEmpty()) {
			return true;
		}
		return ".!?:…,;、，。！？：；\"')".indexOf(trimmed.charAt(trimmed.length() - 1)) >= 0;
	}

	/** True when the first text ends mid sentence and the second one continues it. */
	private static boolean isWrapBoundary(String previous, String next) {		String left = previous.trim();
		String right = next.trim();
		if (left.isEmpty() || right.isEmpty()) {
			return false;
		}
		char last = left.charAt(left.length() - 1);
		// A wrapped sentence always stops on a letter; a line ending on a bracket, a digit or a
		// punctuation mark is finished even when the next line happens to start lower case.
		if (!Character.isLetter(last) || ".!?:…,;、，。！？：；".indexOf(last) >= 0) {
			return false;
		}
		char first = right.charAt(0);
		return first >= 'a' && first <= 'z' || endsWithOpenWord(left);
	}

	/**
	 * Chinese characters that cannot end a sentence: a translation ending on one of them is a fragment
	 * ("Jump twice to take" -> "连跳两次即可"), so the next line belongs to the same sentence even when
	 * the server capitalised it.
	 *
	 * <p>Deliberately narrow: possessive/measure words (的, 了, 个, 你 ...) can end a valid short line, and
	 * treating them as openers glued achievement titles onto their description ("来硬的" + 描述).
	 */
	private static final String OPEN_CONNECTOR =
		"以与和或在时可能让使对从向为而及并将把被给到用会要";

	/**
	 * Same as {@link #isWrapBoundary(String, String)} but also accepts a capitalised continuation when the
	 * previous line's own translation clearly stops mid sentence.
	 */
	private static boolean isWrapBoundary(String previous, String next, String previousChinese) {
		if (isWrapBoundary(previous, next)) {
			return true;
		}
		String left = previous.trim();
		if (left.isEmpty()) {
			return false;
		}
		char last = left.charAt(left.length() - 1);
		if (".!?:…,;、，。！？：；".indexOf(last) >= 0) {
			return false;
		}
		if (previousChinese == null || previousChinese.isEmpty()) {
			return false;
		}
		return OPEN_CONNECTOR.indexOf(previousChinese.charAt(previousChinese.length() - 1)) >= 0;
	}

	private static Component literal(String text, Component source) {
		return styled(text, source.getStyle());
	}

	/**
	 * A text node that keeps its icon glyphs renderable.
	 *
	 * <p>Origin Realms draws its whole interface as font sprites: a button is a private use glyph whose
	 * glyph provider is a bitmap page shipped in the server pack ({@code assets/minecraft/font/menus/...}).
	 * Our CJK font only chains vanilla's providers, so switching a line's font to it and leaving the
	 * sprite glyphs inside that line makes those glyphs unresolvable - the button draws as nothing (or
	 * as tofu) while the Chinese shows up alone.
	 *
	 * <p>So the icons are split off into their own nodes that keep the original style and font, and only
	 * the core text - the part that actually became Chinese - gets the CJK font.
	 */
	private static MutableComponent styled(String text, Style style) {
		if (!containsSprite(text)) {
			return Component.literal(text).withStyle(styleForStyle(style, text));
		}
		// Split into runs of sprite glyphs and runs of real text: the server mixes them inside one line
		// (the boss bar is "icon icon 领域名 icon timestamp"), and a sprite glyph only renders with the
		// pack font while Chinese only renders with ours. Giving each run its own font keeps the sprite
		// art intact and stops the line from turning into tofu.
		MutableComponent out = Component.empty().withStyle(style);
		int index = 0;
		while (index < text.length()) {
			boolean glyph = isIconChar(text.charAt(index));
			int end = index;
			while (end < text.length() && isIconChar(text.charAt(end)) == glyph) {
				end++;
			}
			String run = text.substring(index, end);
			out.append(Component.literal(run).withStyle(glyph ? style : styleForStyle(style, run)));
			index = end;
		}
		return out;
	}

	/**
	 * A component whose text is assembled from several parts (siblings and/or a translation key) can only
	 * be translated as a whole; returns the replacement, or {@code null} when the plain text does not
	 * match the dictionary.
	 */
	private static Component wholeLine(Component component) {
		if (component.getSiblings().isEmpty()
			&& component.getContents() instanceof PlainTextContents) {
			return null;
		}
		String text = component.getString();
		if (text.isEmpty()) {
			return null;
		}
		String translated = lookupLoose(text);
		if (translated == null) {
			translated = lookupLoose(text.trim());
		}
		if (translated == null) {
			return null;
		}
		return restyle(translated, component);
	}

	/**
	 * Puts a translated line back into the shape the server gave it.
	 *
	 * <p>Lines are not flat: the filter lists colour one entry white (the selected one) and the others
	 * grey with a separate node per run, and the server's own panels put sprite glyphs in nodes with
	 * their own font. Collapsing the line into a single literal therefore repaints every row in the
	 * line's root colour and drops the per-node fonts - the selection highlight disappears and sprite
	 * glyphs turn into tofu boxes, and the changed widths push the rest of the panel around.
	 *
	 * <p>So the translation is spread back over the original text nodes: each keeps its own style and
	 * font, and only the characters are replaced.
	 */
	private static Component restyle(String translated, Component original) {
		List<Component> leaves = new ArrayList<>();
		collectTextNodes(original, leaves);
		if (leaves.isEmpty()) {
			return literal(translated, original);
		}
		// 只由私有区精灵字形组成的叶子是“图”（品质横幅 PAINTABLE/FRAGMENT、按键图标、徽章）。
		// 以前把译文按字数摊到所有叶子上，会把这种叶子改成中文，于是翻译过的物品丢了标签。
		// 现在这些叶子原样保留字符与字体，只有真正的文本叶子参与分摊。
		List<Component> textLeaves = new ArrayList<>();
		for (Component leaf : leaves) {
			if (!isSpriteOnly(leaf.getString())) {
				textLeaves.add(leaf);
			}
		}
		if (textLeaves.isEmpty()) {
			return literal(translated, original);
		}
		if (leaves.size() == 1) {
			// The server's filter rows are a root with one child that carries the real style: the root is
			// "empty text, colour=aa00aa, italic" and the child is the row itself, white when it is the
			// selected entry and grey otherwise. Using the root here repaints every row purple, which is
			// exactly what hid the selection.
			return literal(translated, leaves.getFirst());
		}
		int total = 0;
		for (Component leaf : textLeaves) {
			total += leaf.getString().length();
		}
		if (total == 0) {
			return literal(translated, original);
		}
		MutableComponent out = Component.empty().withStyle(original.getStyle());
		int position = 0;
		int textIndex = 0;
		for (Component leaf : leaves) {
			String leafText = leaf.getString();
			if (isSpriteOnly(leafText)) {
				// 精灵叶子原样保留，连它自己的字体一起保留。
				out.append(Component.literal(leafText).withStyle(leaf.getStyle()));
				continue;
			}
			int length = leafText.length();
			int share = textIndex == textLeaves.size() - 1
				? translated.length() - position
				: (int) Math.round((double) length / total * translated.length());
			int end = Math.min(translated.length(), position + Math.max(0, share));
			String chunk = translated.substring(position, end);
			position = end;
			textIndex++;
			if (!chunk.isEmpty()) {
				out.append(literal(chunk, leaf));
			}
		}
		if (position < translated.length()) {
			out.append(literal(translated.substring(position), textLeaves.get(textLeaves.size() - 1)));
		}
		return out;
	}

	/** True when the text is nothing but private use sprite glyphs (and whitespace). */
	private static boolean isSpriteOnly(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		boolean glyph = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (isIconChar(c)) {
				glyph = true;
			} else if (!Character.isWhitespace(c)) {
				return false;
			}
		}
		return glyph;
	}

	/** Text nodes in draw order, so a translated line can be spread back over them. */
	private static void collectTextNodes(Component component, List<Component> out) {
		if (component.getContents() instanceof PlainTextContents plain && !plain.text().isEmpty()) {
			out.add(component);
			return;
		}
		for (Component sibling : component.getSiblings()) {
			collectTextNodes(sibling, out);
		}
	}

	/** 奖励行（"• Rewards: 50<icon> 25<icon> 1<icon>"）：按用户要求保持英文原样。 */
	private static boolean isRewardLine(String text) {
		return text != null && text.contains("Rewards");
	}

	/**
	 * 服务器把长名字截断后会在末尾接一个 "..."（附魔台候选词条：{@code "Sharpnes..."}）。
	 *
	 * <p>这种行只剩半个词，按完整词表翻出来会让玩家以为买到的是这个名字，而实际拿到的
	 * 附魔书是另一个。整行保持原文，与面板上那串符文标签一致。
	 */
	private static boolean isTruncatedLine(Component line) {
		if (line == null) {
			return false;
		}
		String text = line.getString();
		return text != null && text.length() > 3 && text.endsWith("...");
	}

	/**
	 * 含私有区图标的一行：根节点**不带字体**（交回绘制方 Font，金币才画得对），
	 * 文字叶子各自翻译并单独挂中文字体，图标叶子原样追加（一个字节都不动）。
	 */
	private static Component rebuildIconLine(Component line) {
		MutableComponent out = Component.empty().withStyle(line.getStyle().withFont(null));
		boolean changed = false;
		for (Component leaf : line.toFlatList()) {
			String text = leaf == null ? "" : leaf.getString();
			if (text.isEmpty()) {
				continue;
			}
			if (hasIconGlyph(text)) {
				out.append(leaf);
				continue;
			}
			String translated = translateText(text);
			if (translated == null || translated.equals(text)) {
				translated = patternTranslate(text);
			}
			if (translated != null && !translated.equals(text)) {
				// 家具商店把「Price: 」单独当一个叶子（后面图标叶子自带 tooltips/icon），
				// 整行句式 PRICE_LINE 只匹配不带千位逗号的短价格，这行就漏翻了；这里按叶子兜住。
				if (text.trim().equals("Price:") || text.trim().equals("Price")) {
					out.append(Component.literal("价格：").withStyle(
						styleForStyle(leaf.getStyle(), "价格：")));
					changed = true;
					continue;
				}
				Style leafStyle = styleFor(leaf, translated);
				if (translated.matches("(?s).*[\\uE000-\\uF8FF].*")) {
					appendWithIcons(out, translated, leafStyle);
				} else {
					out.append(Component.literal(translated).withStyle(leafStyle));
				}
				changed = true;
			} else {
				out.append(leaf);
			}
		}
		return changed ? out : line;
	}

	/** 一行里私有区图标字形的个数（横幅/面板由多个字形拼成，超过 2 个就不能重建）。 */
	private static int countIconGlyphs(String text) {
		if (text == null) {
			return 0;
		}
		int count = 0;
		for (int i = 0; i < text.length(); i++) {
			if (isIconChar(text.charAt(i))) {
				count++;
			}
		}
		return count;
	}

	/**
	 * HUD 横幅（服务端 menus/hud 字体绘制）：位置与居中由服务端按原文字形宽度排版，
	 * 换成中文后宽度变化就会错位/偏左偏右。这类行一律不翻译，保证位置与居中不变。
	 */
	/**
	 * 顶端横幅：根保留原样式（hud 字体），文字叶子翻译成中文并挂 hud 对应的中文字体，
	 * 字形叶子（面板、图标、时钟）原样追加。宽度会变，用 /orqol hud <n> 手动左右挪。
	 */
	private static Component translateHudLine(Component line) {
		MutableComponent out = Component.empty().withStyle(line.getStyle());
		boolean changed = false;
		for (Component leaf : line.toFlatList()) {
			String text = leaf == null ? "" : leaf.getString();
			if (text.isEmpty()) {
				continue;
			}
			if (hasIconGlyph(text)) {
				out.append(leaf);
				continue;
			}
			String translated = translateText(text);
			if (translated == null || translated.equals(text)) {
				translated = patternTranslate(text);
			}
			if (translated == null || translated.equals(text)) {
				out.append(leaf);
				continue;
			}
			Style style = leaf.getStyle();
			if (containsCjk(translated)) {
				style = style.withFont(new FontDescription.Resource(HUD_CJK_ID));
			}
			out.append(Component.literal(translated).withStyle(style));
			changed = true;
		}
		return changed ? out : line;
	}

	/** 供绘制接缝判断：这一行是不是服务端 HUD 横幅（menus/hud 等字体）。 */
	/** 绘制接缝用：字符串是不是顶端横幅（服务端 HUD 横幅的内容特征）。 */
	/** 公开版图标字符判断（供 mixin 判断面板字形文本）。 */
	public static boolean isIconCharPublic(char c) {
		return isIconChar(c);
	}

	public static boolean isHudBannerText(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		return text.contains("Origin Isles") || text.contains("起源群岛");
	}

	public static boolean isHudBannerLine(Component line) {
		return hasHudFontLine(line);
	}

	private static boolean hasHudFontLine(Component line) {
		if (line == null) {
			return false;
		}
		boolean[] found = new boolean[1];
		try {
			line.getVisualOrderText().accept((index, style, codePoint) -> {
				if (style.getFont() instanceof FontDescription.Resource resource) {
					String path = resource.id().getPath();
					if (path.equals("hud") || path.startsWith("hud/") || path.startsWith("menus/")
						|| path.startsWith("boss_bar") || path.equals("actionbar")) {
						found[0] = true;
					}
				}
				return true;
			});
		} catch (Throwable ignored) {
			// 量不出来就按普通行处理
		}
		return found[0];
	}

	private static Component rebuild(Component component) {
		if (component != null && hasHudFontLine(component)) {
			return translateHudLine(component);
		}
		if (component != null && countIconGlyphs(component.getString()) > 2) {
			// 顶端横幅 / 面板这类「多个字形 + 文字」的行：重建会把面板字形换成别的字体（实测整条消失）。
			// 与 1.10.10 的 translateIconLine（icons > 2 返回 null）保持一致：整行原样。
			return component;
		}
		if (false && component != null && component.getString().indexOf('\uE009') >= 0) {
			// 最终结论（2026-12-06）：U+E009 金币只有在“服务端原始组件 + 绘制方 Font”下才对；
			// 翻译该行必然改变绘制上下文，2.8.1~2.8.4 四种改法实测全部退化为企鹅。
			// 因此含金币的行整行保持英文，图标优先。
			return component;
		}
		if (component != null && hasKeyHintGlyphs(component.getString())) {
			String rawHint = component.getString();
			String translatedHint = translateText(rawHint);
			if (translatedHint == null || translatedHint.equals(rawHint)) {
				translatedHint = patternTranslate(rawHint);
			}
			if (translatedHint != null && !translatedHint.equals(rawHint) && containsCjk(translatedHint)) {
				return keyHintLine(component, translatedHint);
			}
			return component;
		}

		// Whole line first. Tooltip lines are not always one plain text node: an enchant line can be a
		// literal "+ " plus a translatable enchantment name plus a separate level sibling, so translating
		// the parts one by one never matches the dictionary ("+ Efficiency V"). If the line as a whole is
		// a known string, replace it in one piece and keep the original style.
		Component whole = wholeLine(component);
		if (whole != null) {
			return whole;
		}
		ComponentContents contents = component.getContents();
		MutableComponent base;
		if (contents instanceof PlainTextContents plain) {
			// 节点里含私有区图标字形（✓、♥、◉、🔶、按键图标…）时整节点原样返回：这些字形的正确
			// 外观取决于服务端给这一行用的字体，重建会把它们换成默认字体里的同名码位（整块面板）
			// 或空心方框。只翻译纯文字节点，图标节点一个字节都不动。
			if (hasIconGlyph(plain.text())) {
				return component;
			}
			base = Component.literal(translateText(plain.text()));
		} else if (contents instanceof TranslatableContents translatable) {
			Object[] args = translatable.getArgs();
			Object[] translatedArgs = new Object[args.length];
			for (int i = 0; i < args.length; i++) {
				translatedArgs[i] = args[i] instanceof Component nested ? rebuild(nested) : args[i];
			}
			base = Component.translatable(translatable.getKey(), translatedArgs);
		} else {
			base = Component.literal(translateText(component.getString()));
		}
		base.setStyle(styleFor(component, base.getString()));
		if (hasIconGlyph(component.getString())) {
			// 图标行：根样式**不要带字体**，让绘制方传进来的 Font 决定图标外观
			// （OR 币 U+E009 只在那个 Font 里正确；钉任何具体字体都会变企鹅）。
			// 文字子节点各自带 orqol:cjk，不受影响。
			base.setStyle(base.getStyle().withFont(null));
		}
		for (Component sibling : component.getSiblings()) {
			Component rebuiltSibling = rebuild(sibling);
			// 父级换成中文字体后子节点会继承它；纯精灵子节点（品质横幅、按键图标）必须钉住原字体，
			// 否则继承到 orqol:cjk 后找不到字形，横幅就"消失"了。
			String siblingText = sibling.getString();
			boolean bareIcon = false;
			for (int si = 0; si < siblingText.length(); si++) {
				char sc = siblingText.charAt(si);
				if (isIconChar(sc) && !(sc >= 0xE100 && sc <= 0xE2FF)) {
					bareIcon = true;
					break;
				}
			}
			if (bareIcon) {
				// 1.5.1 的做法：图标段**一个字节都不动**，直接原样追加原组件。
				// 任何重建（换字体、清字体、拆字面量）都会让金币退化成企鹅。
				base.append(sibling);
				continue;
			}
			if (hasIconGlyph(sibling.getString()) || containsSprite(sibling.getString())) {
				if (sibling.getStyle().getFont() == null) {
					// 图标码位的正确字体不能猜：沿用 sanitiseTooltipLine 已经在用的
					// tooltipGlyphFont 映射（码位 → 声明该字形的小图标字体），
					// 查不到才退回服务端改写的 minecraft:default。
					net.minecraft.resources.Identifier glyphFont = null;
					String glyphText = sibling.getString();
					for (int gi = 0; gi < glyphText.length(); gi++) {
						char gc = glyphText.charAt(gi);
						if (isIconChar(gc)) {
							glyphFont = tooltipFontFor(gc);
							if (glyphFont != null) {
								break;
							}
						}
					}
					if (glyphFont == null) {
						glyphFont = net.minecraft.resources.Identifier.parse("minecraft:default");
					}
					rebuiltSibling = pinFont(rebuiltSibling, new FontDescription.Resource(glyphFont));
				}
			}
			base.append(rebuiltSibling);
		}
		return base;
	}

	/**
	 * Our own font: the server pack replaces {@code minecraft:default} with a bitmap pixel font
	 * that only covers ASCII and private-use icons, so vanilla's default font has no CJK at all.
	 * {@code orqol:cjk} chains vanilla's include/default and include/unifont back in.
	 */
	/**
	 * Same decision on a plain style. The font is only replaced when the line really draws with a pack
	 * font ({@code style.getFont() != null}); vanilla's default font has the CJK glyphs here, and leaving
	 * it alone keeps the glyph advance - and therefore the layout and the selection highlight - identical
	 * to the untranslated text.
	 */
	private static Style styleForStyle(Style style, String text) {
		return needsCjkFont(style, text) ? style.withFont(translationFont(style.getFont())) : style;
	}

	/**
	 * Fonts the server itself uses to draw the HUD: those lines are laid out by glyph advance next to
	 * the pack's 8 pixel glyphs, so Chinese there has to be drawn with the compact atlas font.
	 */
	private static boolean isHudFont(FontDescription font) {
		if (!(font instanceof FontDescription.Resource resource)) {
			return false;
		}
		// tooltip / row_ 面板行沿用紧凑图集：这些行里的图标字形和正文是同一套排版字体，
		// 换成完整 CJK 字体后会连图标一起换掉（上一版"翻译对了但图标全错"就是它）。
		// 缺字问题改由「按词典重建图集」解决（tools/gen_cjk_atlas.py）。
		String path = resource.id().getPath();
		return path.startsWith("boss_bar") || path.equals("hud") || path.equals("actionbar")
			|| path.startsWith("row_") || path.startsWith("tooltip");
	}

	/**
	 * True when {@code text} contains CJK and therefore has to be drawn with our font.
	 *
	 * <p>Every node with Chinese is switched, including one carrying the plain default font or no font
	 * at all: Origin Realms replaces {@code minecraft:default} with a pixel font that has no CJK
	 * provider, so "the default font can draw Chinese" is not true on this server. That assumption is
	 * what left the boss bar zone name as four empty boxes while the log showed no font probe at all.
	 * Our font chains vanilla's default and unifont back in, so it is the only one that can draw it.
	 */
	private static boolean needsCjkFont(Style style, String text) {
		return containsCjk(text);
	}

	/**
	 * Picks the font for a translated line: the compact HUD atlas when the original font was one of the
	 * server's HUD fonts, {@code orqol:cjk} otherwise. Both are probed, so a jar that failed to load
	 * falls back to vanilla's font instead of drawing boxes.
	 */
	private static FontDescription translationFont(FontDescription original) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return isHudFont(original) ? CJK_COMPACT_FONT : CJK_FONT;
		}
		ResourceManager manager = minecraft.getResourceManager();
		if (manager != probedManager) {
			probedManager = manager;
			cjkFontUsable = probeFont(manager, CJK_FONT_FILE);
			compactFontUsable = probeFont(manager, CJK_COMPACT_FILE);
		}
		if (isHudFont(original) && compactFontUsable) {
			return CJK_COMPACT_FONT;
		}
		return cjkFontUsable ? CJK_FONT : VANILLA_FONT;
	}

	/** Our own font: the server pack replaces minecraft:default with a bitmap pixel font that only
	 * covers ASCII and private-use icons, so vanilla's default font has no CJK at all. */
		/** 横幅正文用：引用现成像素中文字体（资源包里的 minecraft:uniform），不自己生成图集。 */
	private static final Identifier HUD_CJK_ID =
		Identifier.fromNamespaceAndPath("orqol", "hud_cjk");

	private static final FontDescription CJK_FONT =
	new FontDescription.Resource(Identifier.fromNamespaceAndPath("orqol", "cjk"));

	/** Fallback when orqol:cjk is unreadable: vanilla's font lives in the game jar. */
	private static final FontDescription VANILLA_FONT =
	new FontDescription.Resource(Identifier.fromNamespaceAndPath("minecraft", "default"));

	/** Compact 10px atlas for HUD lines (boss bar / actionbar / HUD labels). */
	private static final FontDescription CJK_COMPACT_FONT =
	new FontDescription.Resource(Identifier.fromNamespaceAndPath("orqol", "cjk_compact"));

	private static final Identifier CJK_COMPACT_FILE =
	Identifier.fromNamespaceAndPath("orqol", "font/cjk_compact.json");

	private static final Identifier CJK_FONT_FILE =
	Identifier.fromNamespaceAndPath("orqol", "font/cjk.json");

	private static Object probedManager;
	private static boolean cjkFontUsable;
	private static boolean compactFontUsable;

	/**
	 * 「图标 + - + 动作」行（{@code "🖱 - Right-Click to View Profile"}）：
	 * 图标是行首的私有区字形，翻译时把它连同 {@code " - "} 原样留在原样式里，
	 * 只翻译后面的动作文字。整行换字体会把图标画成方框，所以前缀必须沿用原字体。
	 */
	private static final java.util.regex.Pattern ICON_DASH_LINE =
		java.util.regex.Pattern.compile("^([^\\x20-\\x7E\\u00A0]+)\\s*-\\s*(\\S.*)$");

	private static Component translateIconDashLine(Component input, String raw) {
		Style baseStyle = input.getStyle();
		java.util.regex.Matcher matcher = ICON_DASH_LINE.matcher(raw);
		if (!matcher.matches()) {
			return null;
		}
		String prefix = matcher.group(1) + " - ";
		String body = matcher.group(2).trim();
		String translated = translateText(body);
		if (translated == null || translated.equals(body)) {
			translated = patternTranslate(body);
		}
		if (translated == null || translated.equals(body)) {
			return null;
		}
		Style textStyle = glyphStyle(input, matcher.group(1).length(), baseStyle);
		MutableComponent out = Component.empty().withStyle(baseStyle);
		out.append(literalWith(prefix, iconPrefixStyle(baseStyle, prefix)));
		out.append(Component.literal(" - ").setStyle(textStyle));
		out.append(Component.literal(translated).setStyle(styleForStyle(textStyle, translated)));
		return out;
	}
	/** 给一个组件按自身文本决定样式（字体在含中文时切换）。 */
	private static Style styleFor(Component original, String ownText) {
		return styleForStyle(original.getStyle(), ownText);
	}

	/** Pins a font on a component that would otherwise inherit the CJK font from its parent. */
	private static Component pinFont(Component component, FontDescription font) {
		MutableComponent copy = component.copy();
		copy.setStyle(component.getStyle().withFont(font == null ? VANILLA_FONT : font));
		return copy;
	}

	/**
	 * 这一行里有没有「专用图标字体」的字形（例如玩家档案的 minecraft:tooltips/icon）。
	 *
	 * <p>这类字体把图标画在一张图集里，翻译后图标会取错格子；没有可靠拆法时整行保持英文。
	 */
	private static boolean hasIconFontGlyphs(Component line) {
		if (line == null) {
			return false;
		}
		boolean[] found = new boolean[1];
		try {
			line.getVisualOrderText().accept((index, style, codePoint) -> {
				FontDescription font = style.getFont();
				if (font instanceof FontDescription.Resource resource) {
					String path = resource.id().getPath();
					if (path.contains("/icon") || path.equals("tooltips/icon")) {
						found[0] = true;
					}
				}
				return !found[0];
			});
		} catch (Throwable ignored) {
			// 取不到样式就当没有，按普通行处理。
		}
		return found[0];
	}
	/** Reads a font definition: a missing or unreadable file means the font is unusable. */
	private static boolean probeFont(ResourceManager manager, Identifier file) {
		if (manager == null) {
			return false;
		}
		try {
			Optional<Resource> resource = manager.getResource(file);
			if (resource.isEmpty()) {
				OrQol.LOGGER.warn("[ORQoL] font {} is missing, translated text uses another font", file);
				return false;
			}
			String json = resource.get().readAllAsString();
			boolean usable = json != null && json.contains("providers");
			OrQol.LOGGER.info("[ORQoL] {} font {} ({})", file.getPath().contains("compact") ? "compact" : "cjk",
				file, usable ? "loaded" : "empty");
			return usable;
		} catch (Throwable error) {
			OrQol.LOGGER.warn("[ORQoL] font {} could not be read ({}), translated text uses another font;"
				+ " restart the game after replacing the mod jar", file, error.toString());
			return false;
		}
	}

	private static boolean containsCjk(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			// Deliberately not U+FF00-FFEF: the server's own font art uses that block as sprite glyph
			// codes (the navigator panel is "\uFFD0\uE000\uE001"), and counting it as Chinese made every
			// panel line switch to our font - which dropped the sprite glyphs and moved the whole menu.
			if ((c >= 0x2E80 && c <= 0x9FFF) || (c >= 0x3000 && c <= 0x303F)
				|| (c >= 0xF900 && c <= 0xFAFF)) {
				return true;
			}
		}
		return false;
	}


	/** 行首是不是 OR 当图形用的私有区字形（NPC 头像、聊天气泡之类）。 */
	private static boolean startsWithSpriteGlyph(String text) {
		if (text.isEmpty()) {
			return false;
		}
		char c = text.charAt(0);
		return c >= 0xE000 && c <= 0xF8FF;
	}



	/**
	 * 把一整块 NPC 对话换成"头像行 + 名字行 + 一整段中文"，未命中返回 {@code null}。
	 *
	 * <p>服务端把头像当成字形画进文本里：首行是"5 个头像字形 + 气泡图标 + 名字"，之后每个
	 * 硬换行后面又跟着同一串头像字形。所以译文必须自己把这层装饰原样拼回去——直接返回词典
	 * 里的那句中文会把头像和名字行一起吞掉（上一次就是这样丢了头像）。
	 */
	private static Component translateDialogBlock(Component input) {
		String whole = input.getString();
		String[] lines = whole.split("\n", -1);
		if (lines.length < 3) {
			return null;
		}
		int[] starts = new int[lines.length];
		int offset = 0;
		for (int i = 0; i < lines.length; i++) {
			starts[i] = offset;
			offset += lines[i].length() + 1;
		}
		// 真实结构比"首行就是名字"多一层：第 0 行是名牌/边框字形（\uf821\ua301\uf80a…），
		// 名字在下一行"头像串 + 气泡 \ua894"之后，整块末尾还挂着一个不完整的头像串。
		// 所以名字行按"含气泡字形 \ua894"来认，而不是认第 0 行。
		int nameIndex = -1;
		for (int i = 0; i < lines.length; i++) {
			if (lines[i].indexOf('\ua894') >= 0) {
				nameIndex = i;
				break;
			}
		}
		if (nameIndex < 0) {
			return null;
		}
		String nameGlyphs = leadingSpriteGlyphs(lines[nameIndex]);
		String name = lines[nameIndex].substring(nameGlyphs.length()).trim();
		if (name.isEmpty()) {
			return null;
		}
		StringBuilder flat = new StringBuilder();
		// 保留每个正文字符在原组件里的位置，按钮文字和箭头可能分属不同节点甚至不同行。
		int[] sourceOffsets = new int[whole.length()];
		String bodyGlyphs = "";
		int bodyLine = -1;
		int cropLine = -1;
		int lastText = -1;
		for (int i = nameIndex + 1; i < lines.length; i++) {
			// Twiggy's last row is data. Translate the prose once for every combination.
			if (name.equals("Twiggy") && com.orqol.client.JackoForecast.cropRow(lines[i]) != null) {
				cropLine = i;
				continue;
			}
			String glyphs = leadingSpriteGlyphs(lines[i]);
			String body = lines[i].substring(glyphs.length()).trim();
			if (body.isEmpty()) {
				continue;
			}
			if (bodyLine < 0) {
				bodyLine = i;
				bodyGlyphs = glyphs;
			}
			if (flat.length() > 0) {
				flat.append(' ');
			}
			int start = starts[i] + lines[i].indexOf(body, glyphs.length());
			for (int j = 0; j < body.length(); j++) sourceOffsets[flat.length() + j] = start + j;
			flat.append(body);
			lastText = i;
		}
		String sentence = flat.toString();
		if (sentence.isEmpty()) {
			return null;
		}
		var fragments = noticeFragments(input);
		var buttons = dialogButtons(sentence, sourceOffsets, fragments, name.equalsIgnoreCase("0R-Bit"));
		DialogButton button = buttons.isEmpty() ? null : buttons.getFirst();
		String prose = button == null ? sentence : sentence.substring(0, button.start()).stripTrailing();
		if (prose.isEmpty()) return null;
		String hit = null;
		for (String candidate : dialogCandidates(lines, lastText, name, sentence)) {
			hit = dict(candidate);
			if (hit == null) hit = dict(normalise(candidate));
			if (hit != null) break;
		}
		if (hit == null) hit = dialogLine(name, sentence);
		boolean wholeEntry = hit != null;
		if (hit == null && button != null) hit = dialogLine(name, prose);
		// Older entries include the original control. Strip it only on the dictionary
		// side. The received buttons (and only those buttons) determine the actions.
		if (hit == null) hit = DIALOG_PROSE.get(normalise(name + " " + prose).toLowerCase(Locale.ROOT));
		if (hit == null && containsCjk(name)) hit = dialogProseBySentence(prose);
		DialogItem itemLine = null;
		if (name.equalsIgnoreCase("Auctioneer") && prose.endsWith(" ruby listing fee!")) {
			if (hit == null) hit = dictionaryTemplate("Auctioneer " + prose);
			itemLine = auctionProse(prose, fragments, sourceOffsets, hit != null);
		} else if (hit == null && name.equalsIgnoreCase("0R-Bit") && prose.endsWith(" Badge.")) {
			itemLine = badgeProse(prose, fragments, sourceOffsets);
		}
		if (itemLine != null) {
			hit = itemLine.text();
			wholeEntry = false;
		}
		// Production keeps the approved dictionary path only. The probe/development jars
		// may collect missing NPC lines through LF; the result is rebuilt into the same
		// avatar block and stays in the LF cache for later promotion.
		if (hit == null && npcLfFallbackAllowed()
				&& com.orqol.lingua.LinguaPort.ready()) {
			try {
				// LF 可能清除结尾的箭头。只翻译正文，操作区始终由原文重建。
				String lf = com.orqol.lingua.LinguaPort.translateString(prose);
				if (lf != null && !lf.equals(prose) && containsCjk(lf)) {
					hit = lf;
				}
			} catch (Throwable ignored) {
				// LF is optional; a failed request must leave the English block untouched.
			}
		}
		if (hit == null) {
			return null;
		}
		String paragraph = dialogParagraph(hit, name);
		if (wholeEntry && buttons.size() == 1) {
			int arrow = paragraph.lastIndexOf('→');
			if (button.arrowFirst() && arrow >= 0) {
				String label = paragraph.substring(arrow + 1).strip();
				if (!label.isEmpty()) buttons.set(0, button.withLabel(label));
				paragraph = paragraph.substring(0, arrow).stripTrailing();
			} else if (!button.arrowFirst() && button.arrowAt() >= 0) {
				paragraph = withoutNavigation(paragraph, button.label());
			}
		}
		if (paragraph.isEmpty() || paragraph.equals(sentence) || paragraph.equals(prose)) {
			return null;
		}
		// 头像和气泡只在对它们声明的字体里画得出来。拼成一个新 literal 会丢掉每个节点自己的
		// 字体，字形就退化成豆腐块——中文对了、头像成方块。所以按字符偏移切原来的组件树，
		// 只替换"名字行之后、正文之前"的内容，装饰行的样式原样带过来。
		int prefixEnd = starts[nameIndex] + lines[nameIndex].length();
		int glyphsStart = starts[bodyLine];
		Style textStyle = styleAt(fragments, sourceOffsets[0]);
		MutableComponent prefix = Component.empty();
		if (bodyGlyphs.isEmpty()) {
			// Some rows omit the indent. Never copy the first letters of the prose as avatar glyphs.
			int bubble = lines[nameIndex].indexOf('\ua894');
			appendRange(prefix, fragments, starts[nameIndex], starts[nameIndex] + Math.min(nameGlyphs.length(), bubble));
		} else {
			appendRange(prefix, fragments, glyphsStart, glyphsStart + bodyGlyphs.length());
		}
		// Multiple choices need their own rows so their click targets cannot merge.
		var actions = buttons.stream().map(b -> b.render(fragments, sourceOffsets)).toList();
		Style[] styles = dialogStyles(prose, paragraph, sourceOffsets, fragments, textStyle);
		if (itemLine != null) itemLine.applyStyles(styles, sourceOffsets, fragments);
		MutableComponent out = Component.empty();
		appendRange(out, fragments, 0, prefixEnd);
		// 每行都自己带一遍头像串：聊天框在 x=0 处折行，不带头像串的续行会整段压在头像上。
		// 折行点按聊天框实际宽度自己算，保证客户端不会再二次折行。
		// An explicit spacer reserves room below a tall portrait. Use the first
		// control's source row even if the arrow and label arrived on separate rows.
		int actionLine = lastText;
		if (button != null) {
			while (actionLine > bodyLine && starts[actionLine] > sourceOffsets[button.start()]) actionLine--;
		}
		boolean spacer = button != null && actionLine > bodyLine + 1
			&& lines[actionLine - 1].substring(leadingSpriteGlyphs(lines[actionLine - 1]).length()).isBlank()
			&& lines[actionLine].substring(leadingSpriteGlyphs(lines[actionLine]).length(),
				sourceOffsets[button.start()] - starts[actionLine]).isBlank();
		boolean inline = actions.size() == 1 && !spacer;
		int rowCount = appendDialogRows(out, prefix, paragraph, styles, inline ? actions.getFirst() : null);
		if (!inline) {
			for (int i = 0; i < actions.size(); i++) {
				if (spacer && i == 0) {
					while (nameIndex + rowCount < actionLine - 2) {
						out.append("\n").append(prefix);
						rowCount++;
					}
					out.append("\n");
					appendRange(out, fragments, starts[actionLine - 1], sourceOffsets[button.start()]);
					rowCount++;
				} else {
					out.append("\n").append(prefix);
				}
				out.append(actions.get(i));
				rowCount++;
			}
		}
		if (cropLine >= 0) {
			out.append("\n");
			appendRange(out, fragments, starts[cropLine], starts[cropLine] + lines[cropLine].length());
			rowCount++;
		}
		// 头像框（"名字牌"那张图）比一行文字高，短台词只有两三行时会被下一条消息压掉一截。
		// 所以整块至少补到 4 行（名字行 + 正文行 + 余下的空行）。
		int blockRows = 1 + rowCount;
		while (blockRows < DIALOG_MIN_ROWS) {
			out.append(Component.literal("\n"));
			blockRows++;
		}
		out.append(Component.literal("\n"));
		// Keep the blank row below a list of choices without copying a truncated avatar glyph.
		if (actions.size() > 1 && lines[lines.length - 1].strip().equals("\uf821")) out.append("\n");
		return out;
	}

	private static String dialogLine(String name, String sentence) {
		String key = normalise(name + " " + sentence);
		String hit = dict(key);
		// The speaker's name is protected in other contexts, but it is part of the lookup key here.
		if (hit == null && (name.equalsIgnoreCase("0R-Bit") || hasOrBitVariant(name))) hit = DICTIONARY.get(key);
		if (hit == null && containsCjk(name)) hit = dialogTranslationBySentence(sentence);
		if (hit == null) hit = dict(normalise(sentence));
		if (hit == null) hit = lookupLooseCase(key);
		if (hit == null && sentence.indexOf(' ') >= 0 && !TOOLTIP_ONLY.contains(sentence)) {
			hit = lookupLooseCase(normalise(sentence));
		}
		return hit;
	}

	private static final String DIALOG_ITEM = "(?<icon>[\ua470-\ua47f] )?(?<title>[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._’'+-]{0,63})";
	private static final String AUCTION_LOT = "([0-9][0-9,]*)x " + DIALOG_ITEM + " for (?<price>[0-9][0-9,]*) rubies";
	private static final String LISTING_FEE = " a (?<fee>[0-9][0-9,]*) ruby listing fee!";
	private static final java.util.regex.Pattern AUCTION_PROSE = java.util.regex.Pattern.compile(
		AUCTION_LOT + ", is it\\? There is" + LISTING_FEE);
	private static final java.util.regex.Pattern AUCTION_QUESTION = java.util.regex.Pattern.compile(
		"Looking to auction " + AUCTION_LOT + ", are you\\? This requires" + LISTING_FEE);

	private record DialogItem(String prefix, String icon, String title, String suffix, int start, boolean translated) {
		String text() { return prefix + icon + title + suffix; }

		void applyStyles(Style[] styles, int[] offsets, List<Fragment> parts) {
			for (int i = 0; i < icon.length(); i++)
				styles[prefix.length() + i] = styleAt(parts, offsets[start - icon.length() + i]);
			for (int i = 0; i < title.length(); i++) {
				int index = start + (translated ? 0 : i);
				Style style = styleAt(parts, offsets[index] == 0 ? offsets[index - 1] : offsets[index]);
				styles[prefix.length() + icon.length() + i] = translated ? style.withFont(translationFont(style.getFont())) : style;
			}
		}
	}

	private static DialogItem auctionProse(String prose, List<Fragment> parts, int[] offsets, boolean hasTemplate) {
		var m = (prose.startsWith("Looking to auction ") ? AUCTION_QUESTION : AUCTION_PROSE).matcher(prose);
		if (!m.matches()) return null;
		String name = m.group("title");
		// The auction title is free text. A general UI dictionary hit alone
		// does not identify a product (a song can be called "Menu").
		String zh = hasTemplate || m.group("icon") != null || RECEIPT_ITEMS.containsKey(name)
			? noticeItemName(name, parts, m.start("title"), offsets) : null;
		// Preserve approved classifiers unless the item carries custom styling.
		if (hasTemplate && (zh != null || containsCjk(name))) return null;
		String icon = m.group("icon") == null ? "" : m.group("icon");
		return new DialogItem(m.group(1) + " 件“", icon, zh == null ? name : zh,
			"”，卖 " + m.group("price") + " 颗红宝石，对吧？上架费为 " + m.group("fee") + " 颗红宝石！",
			m.start("title"), zh != null);
	}

	private static final String BADGE_REWARD = "([0-9,]+\ue001), ([0-9,]+\ue000) and " + DIALOG_ITEM;
	private static final java.util.regex.Pattern BADGE_EARNED = java.util.regex.Pattern.compile(
		"You earned " + BADGE_REWARD + "! You completed the (?<badge>.{1,96}) Badge\\.");
	private static final java.util.regex.Pattern BADGE_GRANTED = java.util.regex.Pattern.compile(
		"You have been rewarded " + BADGE_REWARD + "! Good job for completing the (?<badge>.{1,96}) Badge\\.");

	private static DialogItem badgeProse(String prose, List<Fragment> parts, int[] offsets) {
		var m = (prose.startsWith("You earned ") ? BADGE_EARNED : BADGE_GRANTED).matcher(prose);
		if (!m.matches()) return null;
		String name = m.group("title");
		String zh = noticeItemName(name, parts, m.start("title"), offsets);
		String badge = dictionaryExact(m.group("badge"));
		String icon = m.group("icon") == null ? "" : m.group("icon");
		return new DialogItem("你获得了 " + m.group(1) + "、" + m.group(2) + " 和", icon, zh == null ? name : zh,
			"！你完成了“" + (badge == null ? m.group("badge") : badge) + "”徽章。", m.start("title"), zh != null);
	}

	// Parse from right to left. Each option keeps offsets into the original components.
	private static final java.util.regex.Pattern DIALOG_BUTTON = java.util.regex.Pattern.compile(
		"(?iU)(?<!\\S)(?:(Menu|Next(?:\\s+Page)?)(?:\\s*(→))?|(?:(→)\\s*)?(Equip Glowstick|Click\\s+to\\s+(?:(?!\\sClick\\s+to\\s)[^→\\n])+)"
		+ "|(Read the (?:cosmetics|furniture) guide))$");
	private static final Map<String, String> DIALOG_PROSE = new java.util.concurrent.ConcurrentHashMap<>();

	private static void indexDialogProse(String key, String translated) {
		var match = DIALOG_BUTTON.matcher(key);
		if (!match.find() || match.start() == 0) return;
		String text;
		if (match.start(2) >= 0) {
			text = withoutNavigation(translated, navigationLabel(match.group(1)));
		} else if (match.start(3) >= 0 && translated.lastIndexOf('→') >= 0) {
			text = translated.substring(0, translated.lastIndexOf('→')).stripTrailing();
		} else return;
		if (!containsCjk(text) || text.contains("→")) return;
		DIALOG_PROSE.merge(normalise(key.substring(0, match.start())).toLowerCase(Locale.ROOT), text, (a, b) -> a.equals(b) ? a : "");
	}

	private static String dialogProseBySentence(String sentence) {
		String suffix = " " + normalise(sentence).toLowerCase(Locale.ROOT);
		String found = null;
		for (var entry : DIALOG_PROSE.entrySet()) {
			if (!entry.getKey().endsWith(suffix)) continue;
			if (found != null && !found.equals(entry.getValue())) return null;
			found = entry.getValue();
		}
		return found;
	}

	private static String navigationLabel(String label) {
		return label.equalsIgnoreCase("Menu") ? "菜单" : "下一页";
	}

	private static String withoutNavigation(String paragraph, String label) {
		String text = paragraph.endsWith("→") ? paragraph.substring(0, paragraph.length() - 1).stripTrailing() : paragraph;
		if (text.endsWith(label)) text = text.substring(0, text.length() - label.length());
		return text.stripTrailing();
	}

	private static List<DialogButton> dialogButtons(String sentence, int[] offsets, List<Fragment> parts, boolean guides) {
		List<DialogButton> buttons = new ArrayList<>();
		var match = DIALOG_BUTTON.matcher(sentence);
		int end = sentence.length();
		while (end > 0 && match.region(0, end).find()) {
			boolean nav = match.start(1) >= 0;
			boolean guide = match.start(5) >= 0;
			if (guide && !guides) break;
			int field = nav ? 1 : guide ? 5 : 4;
			int labelAt = match.start(field);
			int arrowAt = match.start(nav ? 2 : 3);
			Style word = styleAt(parts, offsets[labelAt]);
			// The event may live on a middle fragment of the label. A synthetic
			// space inserted between rows has no source offset. Never scan a sibling button.
			for (int i = labelAt + 1; i < match.end(field); i++) {
				if (offsets[i] != 0) word = DialogButton.events(word, styleAt(parts, offsets[i]));
			}
			// Without an arrow, ordinary words such as "Next" are not evidence of a button.
			if (arrowAt < 0 && !guide && word.getClickEvent() == null) break;
			String original = normalise(match.group(field));
			String label = nav ? navigationLabel(original) : dictionaryExact(original);
			buttons.addFirst(new DialogButton(match.start(), labelAt, arrowAt, label == null ? original : label, word));
			end = match.start();
			while (end > 0 && (Character.isWhitespace(sentence.charAt(end - 1))
				|| Character.isSpaceChar(sentence.charAt(end - 1)))) end--;
		}
		return buttons;
	}

	private record DialogButton(int start, int labelAt, int arrowAt, String label, Style word) {
		boolean arrowFirst() {
			return arrowAt >= 0 && arrowAt < labelAt;
		}

		DialogButton withLabel(String translated) {
			return new DialogButton(start, labelAt, arrowAt, translated, word);
		}

		Component render(List<Fragment> fragments, int[] sourceOffsets) {
			if (arrowAt < 0) return Component.literal(label).withStyle(word);
			Style arrow = styleAt(fragments, sourceOffsets[arrowAt]);
			// 保留各自的颜色、粗体和字体。部分服务器按钮只在其中一个节点挂事件。
			Style left = arrowFirst() ? arrow : word;
			Style right = arrowFirst() ? word : arrow;
			return Component.empty()
				.append(Component.literal((arrowFirst() ? "→" : label) + " ").withStyle(events(left, right)))
				.append(Component.literal(arrowFirst() ? label : "→").withStyle(events(right, left)));
		}

		private static Style events(Style own, Style other) {
			if (own.getClickEvent() == null && other.getClickEvent() != null) own = own.withClickEvent(other.getClickEvent());
			if (own.getHoverEvent() == null && other.getHoverEvent() != null) own = own.withHoverEvent(other.getHoverEvent());
			return own;
		}
	}

	// 只为译文中原样保留的数字、图标和链接恢复各自的样式，不按中英文长度猜测着色区间。
	private static final java.util.regex.Pattern DIALOG_TOKEN = java.util.regex.Pattern.compile(
		"(?:www\\.)?originrealms\\.com(?:/[a-zA-Z0-9_/-]*)?|/store|/discord|/wardrobe|[0-9]+(?:[,.][0-9]+)*|[\ue000\ue001]");

	private static Style[] dialogStyles(String source, String text, int[] sourceOffsets, List<Fragment> fragments,
			Style base) {
		Style[] styles = new Style[text.length()];
		var tokens = DIALOG_TOKEN.matcher(source);
		if (tokens.find()) {
			Map<String, java.util.ArrayDeque<Integer>> positions = new HashMap<>();
			do {
				positions.computeIfAbsent(tokens.group(), key -> new java.util.ArrayDeque<>()).add(tokens.start());
				if (tokens.start() == 0 && tokens.end() < source.length()) {
					int next = tokens.end();
					while (next < source.length() && source.charAt(next) == ' ') next++;
					if (next < source.length()) base = styleAt(fragments, sourceOffsets[next]);
				}
			} while (tokens.find());
			var translated = DIALOG_TOKEN.matcher(text);
			while (translated.find()) {
				var matches = positions.get(translated.group());
				if (matches == null || matches.isEmpty()) continue;
				int original = matches.removeFirst();
				for (int i = translated.start(); i < translated.end(); i++) {
					styles[i] = styleAt(fragments, sourceOffsets[original++]);
				}
			}
		}
		// A clickable item or inherited button action must not extend to translated prose.
		if (base.getClickEvent() != null || base.getHoverEvent() != null) base = base.withClickEvent(null).withHoverEvent(null);
		for (int i = 0; i < styles.length; i++) {
			if (styles[i] == null) styles[i] = base;
		}
		return styles;
	}

	/** 一条 NPC 对话块至少占几行（名字行 + 正文 + 空行），给头像框留够高度。 */
	private static final int DIALOG_MIN_ROWS = 4;
	private static final int DIALOG_FALLBACK_CHARS = 34;

	/** 折行时按原样式测量，把按钮看作一个整体，避免箭头单独悬在下一行。 */
	private static int appendDialogRows(MutableComponent out, Component prefix, String text, Style[] styles,
			Component action) {
		float limit = dialogRowWidth() - measureDialogRow(prefix);
		float width = 0;
		int rows = 1;
		out.append("\n").append(prefix);
		int run = 0;
		var token = DIALOG_TOKEN.matcher(text);
		int nextToken = token.find() ? token.start() : -1;
		for (int i = 0; i < text.length();) {
			int end = i + Character.charCount(text.codePointAt(i));
			float advance = measureDialogRow(Component.literal(text.substring(i, end)).withStyle(styles[i]));
			boolean wrap = width > 0 && width + advance > limit;
			// Keep commands, links and amounts on one row when they fit. Long URLs may still wrap.
			if (i == nextToken) {
				if (!wrap && width > 0 && token.end() > end) {
					float size = measureDialogRow(Component.literal(token.group()).withStyle(styles[i]));
					wrap = size <= limit && width + size > limit;
				}
				nextToken = token.find() ? token.start() : -1;
			}
			if (i > run && (wrap || styles[i] != styles[run])) {
				out.append(Component.literal(text.substring(run, i)).withStyle(styles[run]));
				run = i;
			}
			if (wrap) {
				out.append("\n").append(prefix);
				width = 0;
				rows++;
			}
			width += advance;
			i = end;
		}
		out.append(Component.literal(text.substring(run)).withStyle(styles[run]));
		if (action != null) {
			if (width + measureDialogRow(Component.literal(" ")) + measureDialogRow(action) > limit) {
				out.append("\n").append(prefix);
				rows++;
			} else {
				out.append(" ");
			}
			out.append(action);
		}
		return rows;
	}

	/** 聊天框一行能用多少像素；拿不到客户端时退回按字符数估算。 */
	private static int dialogRowWidth() {
		try {
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft != null && minecraft.font != null) {
				return Math.max(80, net.minecraft.client.gui.components.ChatComponent
					.getWidth(minecraft.options.chatWidth().get()) - 6);
			}
		} catch (Throwable ignored) {
			// 自测环境没有客户端，走字符数兜底
		}
		return DIALOG_FALLBACK_CHARS * 9;
	}

	/** 一行（头像串 + 文字）的像素宽。 */
	private static float measureDialogRow(Component text) {
		try {
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft != null && minecraft.font != null) {
				return minecraft.font.getSplitter().stringWidth(text);
			}
		} catch (Throwable ignored) {
			// 同上
		}
		return text.getString().length() * 9;
	}

	/** 组件树里的一段纯文本及其生效样式（父样式已合并）。 */
	private record Fragment(String text, Style style) {
	}

	private static void appendRange(MutableComponent out, java.util.List<Fragment> fragments, int from,
			int to) {
		int pos = 0;
		for (Fragment fragment : fragments) {
			int end = pos + fragment.text().length();
			if (end > from && pos < to) {
				int start = Math.max(from, pos) - pos;
				int stop = Math.min(to, end) - pos;
				out.append(Component.literal(fragment.text().substring(start, stop))
					.withStyle(fragment.style()));
			}
			pos = end;
		}
	}

	/** 偏移处那个字符的生效样式，用于给新写的中文段落着色。 */
	private static Style styleAt(java.util.List<Fragment> fragments, int offset) {
		int pos = 0;
		Style last = Style.EMPTY;
		for (Fragment fragment : fragments) {
			int end = pos + fragment.text().length();
			if (offset >= pos && offset < end) {
				return fragment.style();
			}
			last = fragment.style();
			pos = end;
		}
		return last;
	}

	/** 行首那一串头像/气泡字形。 */
	private static String leadingSpriteGlyphs(String line) {
		int cut = 0;
		while (cut < line.length() && isDialogDecoration(line.charAt(cut))) {
			cut++;
		}
		return line.substring(0, cut);
	}

	/** 对话块里当图形用的码位：私有区头像、气泡与精灵图。 */
	private static boolean isDialogDecoration(char c) {
		return (c >= 0xE000 && c <= 0xF8FF) || (c >= 0xA000 && c <= 0xA4CF)
			|| (c >= 0xA880 && c <= 0xA8DF);
	}

	/**
	 * 从一条已有译文里取出纯正文：去掉每行的图形字形、空行和"名字："前缀，再把多行并成一段。
	 *
	 * <p>句子级条目常带"路易："开头，而名字行已经由服务端提供，重复一次就会显示两遍。
	 */
	private static String dialogParagraph(String translation, String name) {
		StringBuilder out = new StringBuilder();
		for (String raw : translation.split("\n", -1)) {
			// Remove only the avatar/bubble run at the start of each row. Private-use icons
			// inside the sentence (ruby/badge currencies in 0R-Bit rewards) are part of the
			// content and must survive; stripping every decoration would erase them.
			String body = raw.substring(leadingSpriteGlyphs(raw).length()).trim();
			// 整块条目常把"名字"单独占一行（"头像 + 名字\n头像 + 中文"）：这行已经由
			// 译文自己的名字行提供，再并进正文就会变成"路易亲爱的…"。
			if (body.isEmpty() || body.equals(name)) {
				continue;
			}
			out.append(body);
		}
		String paragraph = out.toString();
		for (String sep : new String[] { "\uff1a", ": ", ":" }) {
			if (paragraph.startsWith(name + sep)) {
				paragraph = paragraph.substring((name + sep).length()).trim();
				break;
			}
		}
		return paragraph;
	}

	/** 除行首外还夹着私有区字形（OR 把头像画进文本里）。 */
	private static boolean hasSpriteRun(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= 0xE000 && c <= 0xF8FF) {
				return true;
			}
		}
		return false;
	}

	/**
	 * NPC 对话块的几种可能形态，全部拿去查一次词典：
	 * 原串、"去掉尾部不完整头像串"的整块（词典里的整块条目就是这种形态）、
	 * "气泡 + 名字 + 整句"、整句本身、以及"名字 + 整句"。
	 */
	private static java.util.List<String> dialogCandidates(String[] lines, int lastText, String name,
			String sentence) {
		java.util.List<String> out = new java.util.ArrayList<>();
		out.add(String.join("\n", lines));
		if (lastText >= 0) {
			StringBuilder block = new StringBuilder();
			for (int i = 0; i <= lastText; i++) {
				if (i > 0) {
					block.append('\n');
				}
				block.append(lines[i]);
			}
			out.add(block.toString());
		}
		out.add("\ua894 " + name + "\n" + sentence);
		out.add(sentence);
		out.add(name + " " + sentence);
		return out;
	}

	/** 命中不了时把真实收到的对话块打进日志（每个不同串只打一次，最多 40 条）。 */
	private static final java.util.Set<String> PROBED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/** 缓存「整句 -> 译文」，用于服务端已把 NPC 名本地化时的反查；空串表示无命中。 */
	private static final java.util.concurrent.ConcurrentHashMap<String, String> DIALOG_BY_SENTENCE =
		new java.util.concurrent.ConcurrentHashMap<>();

	private static String dialogTranslationBySentence(String sentence) {
		String key = normalise(sentence);
		String cached = DIALOG_BY_SENTENCE.get(key);
		if (cached != null) {
			return cached.isEmpty() ? null : cached;
		}
		String suffix = " " + key;
		String found = null;
		for (java.util.Map.Entry<String, String> entry : DICTIONARY.entrySet()) {
			String dictKey = entry.getKey();
			if (dictKey != null && entry.getValue() != null && dictKey.endsWith(suffix)) {
				found = entry.getValue();
				break;
			}
		}
		DIALOG_BY_SENTENCE.put(key, found == null ? "" : found);
		return found;
	}

	private static void probeDialog(String whole) {
		if (PROBED.size() >= 40 || !PROBED.add(whole)) {
			return;
		}
		StringBuilder sb = new StringBuilder();
		for (char c : whole.toCharArray()) {
			if (c < 0x20 || c > 0x7E) {
				sb.append(String.format("\\u%04x", (int) c));
			} else {
				sb.append(c);
			}
		}
	}

	/** Translates a string only when the whole line matches a dictionary key. */
	/** 聊天发送者等「临时保护」的原文：这些字符串即使词典有也不翻。 */
	private static final ThreadLocal<java.util.Set<String>> PROTECTED =
		ThreadLocal.withInitial(java.util.HashSet::new);

	/** 保护一段原文（同一线程内生效，调用方负责在 finally 里 endProtect）。 */
	public static void beginProtect(String text) {
		if (text != null && !text.isEmpty()) {
			PROTECTED.get().add(text);
		}
	}

	public static void endProtect() {
		PROTECTED.get().clear();
	}

	/**
	 * 单驼峰词（出现内部大写，例如玩家名 {@code AcidicPlate} / {@code ShatteredShield}）
	 * 或全大写短词一律不翻：这类字符串几乎总是玩家名，误翻会把人名变成装备名。
	 */
	private static boolean looksLikePlayerName(String text) {
		if (text == null) {
			return false;
		}
		String t = text.trim();
		if (t.isEmpty() || t.length() > 24) {
			return false;
		}
		if (PlayerNames.isKnown(t)) {
			return true;
		}
		if (!t.matches("[A-Za-z0-9_]+")) {
			return false;
		}
		return t.matches(".*[a-z][A-Z].*");
	}

	/**
	 * 句子碎片判定：服务端按宽度切成半句时，单独一行常以连词/介词开头或以介词结尾。
	 * 这类行不做「按词拼译」，避免产出「从……获得…在……击杀一只」这种半句中文；
	 * 整句翻译请走 {@link #joinWrappedDescriptionLines} 或 LF 的整句路径。
	 */
	static boolean isSentenceFragment(String text) {
		if (text == null) {
			return false;
		}
		String raw = text.trim();
		if (raw.isEmpty()) {
			return false;
		}
		if (raw.matches("^(and|or|but|to|with|in|on|at|of|by|for|as|then|that|it|its|using|from|while|when|until|after|before|so)\\b.*")) {
			return true;
		}
		return raw.length() >= 8 && raw.matches("(?i).*\\b(from|to|with|in|on|at|by|of|and|the|a|an|or|using|it)\\s*$");
	}
	private static String exactLine(String key) {
		if (key.isEmpty() || isSentenceFragment(key) || !containsAsciiLetter(key)) {
			return null;
		}
		String hit = dict(key);
		if (hit == null) {
			ensureLoaded();
			hit = dict(key);
		}
		return hit != null && containsCjk(hit) ? hit : null;
	}
	/** 把整段序列换成已给定的译文，保留首个字符的样式。 */
	private static net.minecraft.util.FormattedCharSequence replaceSequenceWithStyle(
			net.minecraft.util.FormattedCharSequence sequence, String text) {
		if (sequence == null || text == null) {
			return null;
		}
		try {
			net.minecraft.network.chat.Style[] first = {null};
			sequence.accept((index, style, codePoint) -> {
				if (first[0] == null) {
					first[0] = style == null ? net.minecraft.network.chat.Style.EMPTY : style;
				}
				return true;
			});
			if (first[0] == null) {
				return null;
			}
			return net.minecraft.util.FormattedCharSequence.forward(text, first[0]);
		} catch (Throwable ignored) {
			return null;
		}
	}

	/** 把一段已排版字符序列整体换成精确词条译文（保留首个字符的样式），没有词条返回 null。 */
	public static net.minecraft.util.FormattedCharSequence replaceSequenceExact(
			net.minecraft.util.FormattedCharSequence sequence) {
		if (sequence == null) {
			return null;
		}
		try {
			StringBuilder sb = new StringBuilder();
			net.minecraft.network.chat.Style[] first = new net.minecraft.network.chat.Style[1];
			boolean[] glyph = new boolean[1];
			sequence.accept((index, style, codePoint) -> {
				if (first[0] == null) {
					first[0] = style;
				}
				if (codePoint >= 0xE000 && codePoint <= 0xF8FF) {
					glyph[0] = true;
				}
				sb.appendCodePoint(codePoint);
				return true;
			});
			if (glyph[0]) {
				return null;
			}
			String zh = translateExactWhole(sb.toString());
			if (zh == null) {
				return null;
			}
			net.minecraft.network.chat.Style style = first[0] == null
				? net.minecraft.network.chat.Style.EMPTY : first[0];
			return net.minecraft.util.FormattedCharSequence.forward(zh, style);
		} catch (Throwable ignored) {
			return null;
		}
	}
	/**
	 * 逐叶子翻译：图标字形（私用区）与样式结构保持原样，只把纯文字叶子换成词典译文。
	 * 服务端标题/物品名常是「图标字形 + 文字」混排，整串查表必然 miss（{@link #hasGlyphCode}），
	 * 所以标题、物品名这类文本走这里。
	 */
	public static net.minecraft.network.chat.Component translateLeaves(net.minecraft.network.chat.Component input) {
		if (input == null || !translationOn()) {
			return input;
		}
		try {
			return translateLeaves0(input).component();
		} catch (Throwable t) {
			return input;
		}
	}

	private record LeafResult(net.minecraft.network.chat.Component component, boolean changed) {
	}

	private static LeafResult translateLeaves0(net.minecraft.network.chat.Component node) {
		net.minecraft.network.chat.Style style = node.getStyle();
		if (node.getSiblings().isEmpty()) {
			String raw = node.getString();
			if (raw.isEmpty() || hasGlyphCode(raw) || !containsAsciiLetter(raw)) {
				return new LeafResult(node, false);
			}
			String zh = translateText(raw);
			if (zh != null && !zh.equals(raw)) {
				return new LeafResult(net.minecraft.network.chat.Component.literal(zh).setStyle(style), true);
			}
			return new LeafResult(node, false);
		}
		net.minecraft.network.chat.MutableComponent out = net.minecraft.network.chat.Component.empty().setStyle(style);
		boolean changed = false;
		for (net.minecraft.network.chat.Component child : node.getSiblings()) {
			LeafResult r = translateLeaves0(child);
			out.append(r.component());
			changed |= r.changed();
		}
		return new LeafResult(changed ? out : node, changed);
	}
	public static String translateExactWhole(String text) {
		if (text == null || text.isEmpty() || !translationOn()) {
			return null;
		}
		String key = text.strip();
		if (key.isEmpty()) {
			return null;
		}
		try {
			if (key.indexOf('\n') >= 0) {
				// 多行面板：逐行精确命中才整体替换，任何一行没词条就保持原样。
				StringBuilder out = new StringBuilder(key.length());
				boolean any = false;
				for (String raw : key.split("\n", -1)) {
					String line = raw.strip();
					if (line.isEmpty()) {
						out.append(raw);
						continue;
					}
					String hit = exactLine(line);
					if (hit == null) {
						return null;
					}
					out.append(raw.replace(line, hit));
					any = true;
				}
				return any ? out.toString() : null;
			}
			return exactLine(key);
		} catch (Throwable ignored) {
			return null;
		}
	}
	/**
	 * 对话框（服务端自绘界面）里的**上下文限定改写**。
	 *
	 * <p>目前只有一条：乐谱/乐谱签名对话框里的 {@code Sign} 按钮应译为「完成并署名」，
	 * 而这个词在原版其它位置（告示牌方块名等）必须保持「告示牌」，所以不能写成全局词条。
	 *
	 * @return 命中上下文时的中文；否则 null（调用方继续走普通翻译）。
	 */
	public static String dialogScopedText(String english) {
		// 已废弃：Sign 现在走全局词条（词典里直接是「签名」），不再按界面类型区分。
		return null;
	}
	public static String translateText(String text) {
		if (OriginalLabels.keep(text)) return text;
		if (text == null || text.isEmpty() || DICTIONARY.isEmpty()) {
			return text;
		}
		if (keepTranslationOrId(text)) {
			return text;
		}
		if (hasOrBitVariant(text)) {
			return translateTextPreservingOrBit(text);
		}
		if (!PROTECTED.get().contains(text)) {
			String formula = PackText.formula(text);
			if (formula != null) return formula;
		}
		// 这里只拦真正的控制字符拼画；带 1~2 个图标前缀的普通动作行仍要能翻译。
		// 完整的贴图画面由 translate0 / translateHologramLine 在组件层拦截。
		if (hasGlyphCode(text)) {
			return text;
		}
		if (PROTECTED.get().contains(text) || looksLikePlayerName(text)) {
			return text;
		}
		if (hasGlyphCode(text) || hasIconGlyph(text)) {
			return text;
		}
		String direct = dict(text);
		if (direct != null) {
			return direct;
		}
		// Server lines sometimes carry a trailing space or a non breaking space, which is invisible but
		// breaks an exact match; retry on the normalised line before giving up.
		String cleaned = normalise(text);
		if (!cleaned.equals(text)) {
			String hit = dict(cleaned);
			if (hit != null) {
				return hit;
			}
		}
		if (!containsAsciiLetter(text)) {
			return text;
		}
		// 词库没有整句命中，且这行是服务端切开的半句：不做按词拼译（交给整句路径）。
		if (isSentenceFragment(text)) {
			return text;
		}
		// 数值/句式型短句（"1 day and 23 hours"、"59,999"…）：词典没有固定词条，
		// 但句式能给出中文，例如拍卖行的剩余时间。
		String patterned = patternTranslate(cleaned);
		if (patterned != null) {
			return patterned;
		}
		// NPC chat arrives as one component with embedded line breaks ("Kayla\n... Please, can you not?"):
		// the server wraps its own speech. The dictionary stores the sentence in one piece, so retry with
		// the line breaks flattened to spaces before giving up.
		if (text.indexOf('\n') >= 0) {
			String flattened = normalise(text.replace('\n', ' ').replaceAll("[ \\t]{2,}", " "));
			String hit = dict(flattened);
			if (hit != null) {
				return hit;
			}
			String decoratedFlat = translateDecorated(flattened);
			if (!decoratedFlat.equals(flattened)) {
				return decoratedFlat;
			}
		}
		// Achievement lines carry icon glyphs and a "• Rewards:" tail; translate the core and keep them.
		String decorated = translateDecorated(text);
		if (!decorated.equals(text)) {
			return decorated;
		}
		// Last resort for decorated multi-line text: chat and NPC speech put a sprite glyph at the start
		// of every wrapped line ("ꢔ Kayla\nꢔ... Please, can you not?") and the dictionary keys are plain
		// sentences. Strip every sprite glyph and flatten the line breaks, then look the sentence up.
		String bare = bareForm(text);
		if (!bare.equals(text)) {
			String hit = dict(bare);
			if (hit != null) {
				return hit;
			}
			String decoratedBare = translateDecorated(bare);
			if (!decoratedBare.equals(bare)) {
				return decoratedBare;
			}
		}
		// Whole-line replacement only. Partial sentence fragments are deliberately left in English:
		// Origin Realms wraps its achievement text across several components, so replacing pieces of
		// a sentence produces broken mixed-language output.
		// 词典未命中：先显示英文，后台交给 AI 补翻并写入本地持久词库。
		// 写入后由 TranslationStore 命中，下一次起不再请求 AI；关闭再打开汉化也不会重翻。
		try {
			if (!forced && translationOn()) {
				TranslationStore.enqueueAi(normalise(text));
			}
		} catch (Throwable ignored) {
			// 测试/非游戏环境下没有 Fabric 配置，直接跳过学习
		}
		return text;
	}

	/**
	 * The plain sentence behind a decorated line: sprite glyphs removed, line breaks turned into spaces,
	 * runs of spaces collapsed. Used only as a last lookup attempt, never as output.
	 */
	private static String bareForm(String text) {
		StringBuilder builder = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (isIconChar(c) || c == '\ufffd') {
				continue;
			}
			builder.append(c == '\n' ? ' ' : c);
		}
		return normalise(builder.toString().replaceAll("[ \t]{2,}", " "));
	}

	/** Trims the line and turns the different space characters into a plain space. */
	private static String normalise(String text) {
		StringBuilder builder = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			builder.append(c == '\u00A0' || c == '\u2007' || c == '\u202F' ? ' ' : c);
		}
		return builder.toString().trim();
	}


	private static boolean containsAsciiLetter(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
				return true;
			}
		}
		return false;
	}


	/** Installs a dictionary directly, without touching the config directory (tests, tooling). */
	public static void useDictionary(Map<String, String> entries) {
		DICTIONARY.clear();
		DICTIONARY.putAll(entries);
		if (VANILLA_NAMES.isEmpty()) loadVanillaNames();
		rebuildCaseIndex();
		// 自测也要拿到"只在 tooltip 里翻"的键表，否则这组断言测不到真实行为。
		TOOLTIP_ONLY.clear();
		loadTooltipOnly();
		rebuildOrder();
		loaded = true;
	}

	public static int dictionarySize() {
		ensureLoaded();
		return DICTIONARY.size();
	}

}


