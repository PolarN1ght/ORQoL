package com.orqol.lang;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 玩家聊天 / 私聊的 AI 实时翻译（词典翻不到时才用）。
 *
 * <p>边界（用户 2026-12-08 定的目标）：
 * <ul>
 *   <li>**只**处理玩家对话与私聊（{@code addPlayerMessage}、{@code "X whispers to you: …"}）；
 *   <li>NPC 对话仍走 OR+ 词典（DialogScreen / 服务端面板），这里不碰；
 *   <li>词典已经翻出来的行不再送 AI（省 Token，也避免改变已验证的译文）；
 *   <li>仅当汉化开启并选择可用的在线接口时发送请求。
 * </ul>
 *
 * <p>渲染线程只做一次配置读 + 一次 Map 查；HTTP 在守护线程里跑，结果回主线程
 * 以 {@code [译] …} 新起一行（原文保留，方便对照）。
 *
 * <p>8.8.2 起另提供 {@link #searchTerm} 给拍卖行中文搜索做英文关键词兜底：它只在本地词典
 * 查不到时调用，使用同一翻译接口。
 */
public final class ChatAi {
	private static volatile com.linguafranca.core.TranslationFailures uiFailures =
		new com.linguafranca.core.TranslationFailures();
	private static volatile long uiLimitedUntil;

	public static void clearUiFailures() {
		uiFailures = new com.linguafranca.core.TranslationFailures();
		uiLimitedUntil = 0;
	}
	private static final Logger LOGGER = LoggerFactory.getLogger("ORQoL/ChatAi");

	/** 译文前缀，与 lingua-franca 一致：原文不删，译文另起一行。 */
	private static final String PREFIX = "[译] ";

	/** 只缓存短句：聊天行本来就短，超长多是刷屏。 */
	private static final int MAX_INPUT_CHARS = 300;
	private static final int MAX_CACHE = 5000;
	private static final int MAX_PER_MINUTE = 30;

	private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>();
	private static final Set<String> INFLIGHT = ConcurrentHashMap.newKeySet();
	private static final ExecutorService POOL = Executors.newFixedThreadPool(2, runnable -> {
		Thread thread = new Thread(runnable, "ORQoL-ChatAi");
		thread.setDaemon(true);
		return thread;
	});

	private static final List<Long> SENT = new ArrayList<>();
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static volatile java.nio.file.Path cachePath;
	private static volatile boolean loaded;
	private static volatile boolean announced;

	private ChatAi() {
	}

	/** 玩家聊天行（{@code "名字: 正文"}）：词典没翻出来时才送 AI。 */
	public static void considerPlayer(Component original, Component translated) {
		if (!enabled() || original == null) {
			return;
		}
		// 词典/模板已经处理过（返回了新组件）就说明这次不需要 AI。
		if (translated != null && translated != original) {
			return;
		}
		enqueue(original.getString());
	}

	/**
	 * 服务端下发的聊天行（{@code "名字: 正文"}）：只有**名字在 Tab 玩家列表里**才当玩家聊天。
	 *
	 * <p>OR 的玩家聊天实际走 {@code addMessage}，而 NPC 台词也长这样；用玩家名做闸门，
	 * 保证 NPC 对话仍然只走词典（用户 2026-12-08 的边界要求）。
	 */
	public static void considerPlayerLike(Component original, Component translated) {
		if (!enabled() || original == null) {
			return;
		}
		if (translated != null && translated != original) {
			return;
		}
		// OR 的聊天行前面常带段位图标（私用区字形），先跳过再找「名字: 」。
		String raw = original.getString();
		int start = 0;
		while (start < raw.length()) {
			char c = raw.charAt(start);
			if (c <= 0x20 || (c >= 0xE000 && c <= 0xF8FF)) {
				start++;
			} else {
				break;
			}
		}
		int colon = raw.indexOf(": ", start);
		if (colon < 0) {
			return;
		}
		String name = raw.substring(start, colon);
		if (name.length() < 3 || name.length() > 16) {
			return;
		}
		for (int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
				|| (c >= '0' && c <= '9') || c == '_';
			if (!ok) {
				return;
			}
		}
		if (!PlayerNames.isKnown(name)) {
			return;
		}
		enqueue(raw.substring(colon + 2));
	}

	/** 界面文本补翻（未命中词典时）：只翻文字，保留玩家名/链接/@提及。 */
	public static void translateUiText(String english, java.util.function.Consumer<String> onResult) {
		if (!enabled() || english == null || onResult == null) {
			return;
		}
		String text = english.trim();
		if (text.isEmpty() || text.length() > MAX_INPUT_CHARS) {
			return;
		}
		loadCache();
		String key = routeKey("ui:" + text);
		String hit = readCache(key);
		if (hit != null) {
			String styled = OutboundStyle.casualize(com.linguafranca.core.TermFix.game(text, hit));
			onMain(() -> onResult.accept(styled));
			return;
		}
		var service = uiFailures;
		if (service.blocked(key) || System.currentTimeMillis() < uiLimitedUntil || !INFLIGHT.add(key)) return;
		POOL.execute(() -> {
			try {
				if (!allow()) {
					uiLimitedUntil = System.currentTimeMillis() + 1000L;
					onMain(() -> onResult.accept(null));
					return;
				}
				StringBuilder prompt = new StringBuilder(UI_PROMPT);
				java.util.List<String> hints = Lang.terminologyHints(text, 24);
				if (!hints.isEmpty()) {
					prompt.append("已有术语必须沿用（英文=中文）：");
					for (int hi = 0; hi < hints.size(); hi++) {
						if (hi > 0) {
							prompt.append("；");
						}
						prompt.append(hints.get(hi));
					}
					prompt.append("。\n");
				}
				String machine = FreeRoute.single(text, false, part -> MyMemory.active() ? MyMemory.translate(part, false) : request(prompt.append(part).toString()));
				String translated = com.linguafranca.core.TermFix.game(text, machine);
				if (translated != null && !translated.isBlank()) {
					service.success(key);
					putCache(key, translated);
					onMain(() -> onResult.accept(translated));
				} else {
					service.fail(key);
					onMain(() -> onResult.accept(null));
				}
			} catch (Exception e) {
				service.fail(key);
				LOGGER.debug("界面文本补翻失败：{}", e.toString());
			} finally {
				INFLIGHT.remove(key);
			}
		});
	}

	/** 界面文本补翻提示词：只输出译文，保留占位符/数字/英文专名。 */
	private static final String UI_PROMPT =
		"把下面这句 Minecraft 服务器界面英文翻译成简体中文，只输出译文本身，不要解释；"
			+ "必须把整句译完，中文译文里绝对不能残留 to/the/of/for/in 这类英文虚词，"
			+ "也不要把句子拆分保留半句英文；数字、百分比、玩家名、@提及与网址保持原样：\n";

	/** 出站提示词：中文 → 英文；专有名词、@提及、链接、表情保持原样。 */
	private static final String CHAT_PROMPT =
		"把下面这句 Minecraft 服务器聊天英文翻译成简体中文，只输出译文本身不要解释；"
			+ "保留玩家名、数字、@提及与网址不变，不要残留英文虚词（to/the/of）；"
			+ "译文要口语化，像中国玩家在游戏里随口说话：不用书面语、不生硬直译、不用感叹号、不用命令式口吻：\n";

	private static String prepareChatPrompt(String text) {
		return CHAT_PROMPT + text;
	}

	private static final String OUTBOUND_PROMPT =
		"把下面的 Minecraft 聊天中文翻译成自然英文，只输出英文译文本身，不要引号、不要解释；"
			+ "保留玩家名、@提及、链接与表情符号不变；"
			+ "语气平和友好，像朋友间随口聊天：首字母小写、句末不加句号、不用感叹号、不要全大写单词（GG/ID 等缩写除外），不用命令式或攻击性措辞：\n";

	/**
	 * 出站翻译（你打中文 → 英文），供聊天界面的 TAB 预览用。
	 *
	 * <p>只翻译、不发送：结果回调到主线程交给界面显示，是否采用由玩家按空格决定。
	 * 与入站共用 {@code langEnabled} 开关和同一个本地缓存（键加 {@code out:} 前缀）。
	 */
	/** 出站翻译是否可用（开关打开且配置了 Key）。 */
	public static boolean canOutbound() {
		try {
			return enabled();
		} catch (Throwable ignored) {
			return false;
		}
	}

	/**
	 * 是否配置了可用的 AI 接口（端点/模型/Key 均在且未开启安全模式）。
	 *
	 * <p>与 {@link #canOutbound()} 不同：拍卖行搜索的 API 兜底只看「有没有接入 API」，
	 * 仅在汉化开启并配置在线翻译时可用。
	 */
	public static boolean apiConfigured() {
		try {
			OrqolConfig config = OrqolConfig.get();
			if (config != null && config.selectedMode() == OrqolConfig.TranslationMode.FREE) return config.onlineTranslation();
			return config != null && config.onlineTranslation()
				&& config.chatAiApiKey != null && !config.chatAiApiKey.isBlank()
				&& config.chatAiEndpoint != null && !config.chatAiEndpoint.isBlank()
				&& config.chatAiModel != null && !config.chatAiModel.isBlank();
		} catch (Throwable ignored) {
			return false;
		}
	}

	/** 拍卖行等搜索框的 API 兜底提示词：只要英文搜索关键词。 */
	private static final String SEARCH_PROMPT =
		"把下面的中文游戏物品搜索词翻译成 Minecraft 服务器的英文搜索关键词；"
			+ "只输出英文关键词本身，不要引号、不要解释、不要句子；"
			+ "优先使用服务器/游戏物品的正式英文名；保留数字、符号、空格与英文片段：\n";

	/**
	 * 拍卖行中文搜索词的 API 翻译（中 → 英）。
	 *
	 * <p>只在 {@link #apiConfigured()} 时发出请求，不依赖聊天 AI 的显示开关；
	 * 结果在客户端主线程回调。失败、限流、无 API 或结果仍含中文时回调 {@code null}。
	 */
	public static void searchTerm(String chinese, java.util.function.Consumer<String> onResult) {
		if (onResult == null) {
			return;
		}
		if (!apiConfigured() || chinese == null) {
			onMain(() -> onResult.accept(null));
			return;
		}
		String text = chinese.trim();
		if (text.isEmpty()) {
			onMain(() -> onResult.accept(null));
			return;
		}
		if (!containsCjk(text)) {
			onMain(() -> onResult.accept(text));
			return;
		}
		if (text.length() > MAX_INPUT_CHARS) {
			onMain(() -> onResult.accept(null));
			return;
		}
		loadCache();
		String key = routeKey("search:" + text);
		String hit = readCache(key);
		if (hit != null) {
			onMain(() -> onResult.accept(hit));
			return;
		}
		if (!INFLIGHT.add(key)) {
			onMain(() -> onResult.accept(null));
			return;
		}
		POOL.execute(() -> {
			try {
				if (!allow()) {
					onMain(() -> onResult.accept(null));
					return;
				}
				StringBuilder prompt = new StringBuilder(SEARCH_PROMPT);
				java.util.List<String> terms = Lang.reverseTerminologyHints(text, 16);
				if (!terms.isEmpty()) {
					prompt.append("服务器专有名词必须使用下列英文原名（英文=中文）：");
					for (int i = 0; i < terms.size(); i++) {
						if (i > 0) {
							prompt.append("；");
						}
						prompt.append(terms.get(i));
					}
					prompt.append("。\n");
				}
				String translated = cleanSearchTerm(FreeRoute.single(text, true, part -> MyMemory.active() ? MyMemory.translate(part, true) : request(prompt.append(part).toString())));
				if (translated != null) {
					putCache(key, translated);
				}
				onMain(() -> onResult.accept(translated));
			} catch (Exception e) {
				LOGGER.warn("[搜索] 翻译失败：{}", e.toString());
				onMain(() -> onResult.accept(null));
			} finally {
				INFLIGHT.remove(key);
			}
		});
	}

	private static String cleanSearchTerm(String raw) {
		if (raw == null) {
			return null;
		}
		String text = raw.replace('\r', ' ').replace('\n', ' ').trim();
		while (text.length() >= 2 && (
				(text.startsWith("\"") && text.endsWith("\""))
				|| (text.startsWith("'") && text.endsWith("'"))
				|| (text.startsWith("`") && text.endsWith("`")))) {
			text = text.substring(1, text.length() - 1).trim();
		}
		if (text.isEmpty() || text.length() > 128 || containsCjk(text)) {
			return null;
		}
		return text;
	}

	public static void outbound(String chinese, java.util.function.Consumer<String> onResult) {
		LOGGER.info("[出站] 请求开始：{}", chinese);
		if (onResult == null) {
			return;
		}
		if (!enabled() || chinese == null) {
			onMain(() -> onResult.accept(null));
			return;
		}
		String text = chinese.trim();
		if (text.isEmpty() || !containsCjk(text) || text.length() > MAX_INPUT_CHARS) {
			return;
		}
		// 允许「/msg xxx 中文」这类带前缀的输入：前缀（/命令、玩家名、空格）原样保留，
		// 只把从第一个汉字开始的部分送去翻译，回来再拼回前缀。
		String prefix = "";
		String body = text;
		int firstCjk = firstCjkIndex(text);
		if (firstCjk > 0) {
			prefix = text.substring(0, firstCjk);
			body = text.substring(firstCjk);
		}
		if (body.isEmpty()) {
			return;
		}
		final String outPrefix = prefix;
		final String outBody = body;
		loadCache();
		String key = routeKey("out:" + text);
		String hit = readCache(key);
		if (hit != null) {
			String styled = OutboundStyle.casualize(hit);
			onMain(() -> onResult.accept(styled));
			return;
		}
		if (!INFLIGHT.add(key)) {
			onMain(() -> onResult.accept(null));
			return;
		}
		POOL.execute(() -> {
			try {
				if (!allow()) {
					onMain(() -> onResult.accept(null));
					return;
				}
				StringBuilder outPrompt = new StringBuilder(OUTBOUND_PROMPT);
				java.util.List<String> terms = Lang.reverseTerminologyHints(outBody, 16);
				if (!terms.isEmpty()) {
					outPrompt.append("服务器专有名词必须使用下列英文原名（英文=中文）：");
					for (int ti = 0; ti < terms.size(); ti++) {
						if (ti > 0) {
							outPrompt.append("；");
						}
						outPrompt.append(terms.get(ti));
					}
					outPrompt.append("。\n");
				}
				String core = OutboundStyle.casualize(FreeRoute.single(outBody, true, part -> MyMemory.active() ? MyMemory.translate(part, true) : request(outPrompt.append(part).toString())));
				String translated = core == null ? null : (outPrefix.isEmpty() ? core : outPrefix + core);
				LOGGER.info("[出站] 收到译文：{}", translated);
				if (translated != null && !translated.isBlank()) {
					putCache(key, translated);
					onMain(() -> onResult.accept(translated));
				} else {
					onMain(() -> onResult.accept(null));
				}
			} catch (Exception e) {
				LOGGER.warn("[出站] 翻译失败：{}", e.toString());
				onMain(() -> onResult.accept(null));
			} finally {
				INFLIGHT.remove(key);
			}
		});

	}

	/** 第一个汉字的下标；没有汉字返回 -1。 */
	private static int firstCjkIndex(String s) {
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c >= '\u4e00' && c <= '\u9fff') {
				return i;
			}
		}
		return -1;
	}

	private static void onMain(Runnable runnable) {
		Minecraft client = Minecraft.getInstance();
		if (client != null) {
			client.execute(runnable);
		}
	}

	/** 私聊提示：{@code "X whispers to you: …"} / {@code "You whisper to X: …"}。 */
	/** NPC/系统台词：整句 AI 翻一次，成功后追加一行 [译]，同时写入学习库。 */
	public static void considerNpcLine(Component original) {
		if (!enabled() || original == null) {
			return;
		}
		String flat = Lang.plainForLearning(original.getString());
		if (flat == null || flat.length() < 8 || Lang.hasCjk(flat)) {
			return;
		}
		TranslationStore.enqueueAi(flat);
		translateUiText(flat, ChatAi::display);
	}

	/** 带段位的玩家聊天：词库优先，未命中把「发言内容」交给 AI 翻一行 [译]。 */
	/** 单包上限：最多 8 条、累积等待最多 200ms、总字符最多 1000。 */
	private static final int RANK_BATCH_LINES = 8;
	private static final long RANK_BATCH_WINDOW_MS = 200L;
	private static final int RANK_BATCH_CHARS = 1000;

	private static final java.util.concurrent.ConcurrentLinkedQueue<String> RANK_QUEUE =
		new java.util.concurrent.ConcurrentLinkedQueue<>();
	private static volatile boolean rankWorkerStarted;

	/** 一次请求翻 ≤8 行，按行号拆回后逐行显示；格式异常时退回逐行请求。 */
	private static void translateRankedBatch(java.util.List<String> batch) {
		if (FreeRoute.active()) {
			var done = translateChatLines(batch);
			for (String raw : batch) {
				String zh = done.get(raw);
				if (zh != null) onMain(() -> display(com.linguafranca.core.TermFix.cosmetics(raw, zh)));
			}
			return;
		}
		StringBuilder prompt = new StringBuilder(
			"把下面的 Minecraft 聊天英文逐行翻成简体中文（口语化，像游戏里随口说话，不用书面语和感叹号）。要求：每行输出“序号|译文”，"
				+ "序号与输入一致，保留玩家名、数字、@提及与网址，不要合并或漏行，不要解释。"
				+ "极短的语气词或单词也必须给自然中文（uhm→呃、they→他们、norp→不了、lyre→里拉琴），绝不要原样返回英文。\n");
		for (int i = 0; i < batch.size(); i++) {
			prompt.append(i + 1).append('|').append(batch.get(i)).append('\n');
		}
		String out;
		try {
			out = request(prompt.toString());
		} catch (Exception e) {
			out = null;
		}
		java.util.List<String> lines = new java.util.ArrayList<>();
		if (out != null) {
			for (String raw : out.split("\\r?\\n")) {
				String line = raw.trim();
				if (line.isEmpty()) {
					continue;
				}
				int bar = line.indexOf('|');
				if (bar > 0) {
					line = line.substring(bar + 1).trim();
				} else {
					line = line.replaceFirst("^\\d+[.)、]\\s*", "").trim();
				}
				if (!line.isEmpty()) {
					lines.add(line);
				}
			}
		}
		if (lines.size() == batch.size()) {
			for (int i = 0; i < batch.size(); i++) {
				final String zh = lines.get(i);
				if (zh != null && !zh.isBlank()) {
					String use = zh.equals(batch.get(i)) ? shortChatGloss(batch.get(i)) : zh;
					if (use != null && !use.isBlank()) {
						final String shown = com.linguafranca.core.TermFix.cosmetics(batch.get(i), use);
						onMain(() -> display(shown));
					}
				}
			}
			return;
		}
		for (String body : batch) {
			try {
				String zh = com.linguafranca.core.TermFix.cosmetics(body, request(CHAT_PROMPT + body));
				if (zh != null && !zh.isBlank() && !zh.equals(body)) {
					onMain(() -> display(zh));
				}
			} catch (Throwable ignored) {
			}
		}
	}


	private static void ensureRankWorker() {
		if (rankWorkerStarted) {
			return;
		}
		synchronized (ChatAi.class) {
			if (rankWorkerStarted) {
				return;
			}
			rankWorkerStarted = true;
			Thread worker = new Thread(() -> {
				while (true) {
					String first = RANK_QUEUE.poll();
					if (first == null) {
						try {
							Thread.sleep(120L);
						} catch (InterruptedException e) {
							return;
						}
						continue;
					}
					java.util.List<String> batch = new java.util.ArrayList<>(8);
					batch.add(first);
					long deadline = System.currentTimeMillis() + 150L;
					while (batch.size() < 8 && System.currentTimeMillis() < deadline) {
						String next = RANK_QUEUE.poll();
						if (next != null) {
							batch.add(next);
						} else {
							try {
								Thread.sleep(20L);
							} catch (InterruptedException e) {
								return;
							}
						}
					}
					try {
						translateRankedBatch(batch);
					} catch (Throwable ignored) {
					}
				}
			}, "ORQoL-ChatRanked");			worker.setDaemon(true);
			worker.start();
		}
	}

	/**
	 * 常用超短聊天的本地对照表。
	 *
	 * <p>为什么需要：AI 面对 {@code they}/{@code norp}/{@code norp} 这类 1–2 个词的片段经常原样返回，
	 * 而下游有“译文与原文相同就丢弃”的保护，结果就是这些行没有 [译]。这里先本地命中，既稳定又不花请求。
	 */
	private static final java.util.Map<String, String> SHORT_CHAT = java.util.Map.ofEntries(
		java.util.Map.entry("they", "他们"), java.util.Map.entry("them", "他们"),
		java.util.Map.entry("norp", "不了"), java.util.Map.entry("nope", "不了"),
		java.util.Map.entry("nah", "不"), java.util.Map.entry("no", "不"),
		java.util.Map.entry("yep", "是"), java.util.Map.entry("yea", "是"),
		java.util.Map.entry("yeah", "是"), java.util.Map.entry("yes", "是"),
		java.util.Map.entry("uhm", "呃"), java.util.Map.entry("um", "呃"),
		java.util.Map.entry("uh", "呃"), java.util.Map.entry("huh", "啥"),
		java.util.Map.entry("ok", "好"), java.util.Map.entry("okay", "好"),
		java.util.Map.entry("okk", "好"), java.util.Map.entry("lol", "哈哈"),
		java.util.Map.entry("lmao", "哈哈"), java.util.Map.entry("xd", "哈哈"),
		java.util.Map.entry("gg", "打得好"), java.util.Map.entry("wp", "打得好"),
		java.util.Map.entry("ty", "谢谢"), java.util.Map.entry("thx", "谢谢"),
		java.util.Map.entry("tysm", "太谢谢了"), java.util.Map.entry("np", "没事"),
		java.util.Map.entry("brb", "马上回来"), java.util.Map.entry("afk", "挂机一下"),
		java.util.Map.entry("omw", "马上到"), java.util.Map.entry("idk", "不知道"),
		java.util.Map.entry("pls", "请"), java.util.Map.entry("plz", "请"),
		java.util.Map.entry("sry", "抱歉"), java.util.Map.entry("sorry", "抱歉"),
		java.util.Map.entry("hey", "嘿"), java.util.Map.entry("hi", "嗨"),
		java.util.Map.entry("yo", "哟"), java.util.Map.entry("cya", "回头见"),
		java.util.Map.entry("lyre", "里拉琴"), java.util.Map.entry("flute", "长笛"));

	/** @return 命中短词表时的中文；未命中返回 null。 */
	private static String shortChatGloss(String body) {
		if (body == null) {
			return null;
		}
		String key = body.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z']", "");
		return key.isEmpty() ? null : SHORT_CHAT.get(key);
	}
	public static void considerRankedLine(Component original) {
		if (original == null) {
			return;
		}
		org.slf4j.LoggerFactory.getLogger("ORQoL/Chat").info(
			"[聊天] 段位行进入翻译：{}", original.getString().replace("\n", "\\n"));
		Component fixed = Lang.translateChatFixed(original);
		if (fixed != null && fixed != original
				&& !fixed.getString().equals(original.getString())) {
			showLine(Lang.scrubLeftoverEnglish(fixed.getString()));
			return;
		}
		if (!enabled()) {
			return;
		}
		String raw = original.getString();
		int colon = raw.indexOf(": ");
		if (colon < 0 || colon + 2 >= raw.length()) {
			return;
		}
		String body = raw.substring(colon + 2).trim();
		if (body.isEmpty() || Lang.hasCjk(body)) {
			return;
		}
		// 超短片段先查本地短词表：AI 常把 they/norp 原样返回，导致这一行没有 [译]。
		String gloss = shortChatGloss(body);
		if (gloss != null) {
			showLine(gloss);
			return;
		}
		if (!enabled()) {
			return;
		}
		ensureRankWorker();
		while (RANK_QUEUE.size() > 200) {
			RANK_QUEUE.poll();
		}
		RANK_QUEUE.offer(body);
		org.slf4j.LoggerFactory.getLogger("ORQoL/Chat").info("[聊天] 入队等待 AI：{}", body);
	}
	/** 直接把一行译文以 `[译]` 追加到聊天栏（用于段位玩家聊天）。 */
	public static void showLine(String zh) {
		if (zh == null || zh.isBlank()) {
			return;
		}
		display(zh);
	}

	public static void considerServer(Component original, Component translated) {
		if (!enabled() || original == null) {
			return;
		}
		String raw = original.getString();
		if (!isWhisper(raw)) {
			return;
		}
		if (translated != null && translated != original) {
			return;
		}
		enqueue(raw);
	}

	private static boolean isWhisper(String text) {
		if (text == null || text.length() < 8) {
			return false;
		}
		return text.contains(" whispers to you: ") || text.startsWith("You whisper to ")
			|| text.contains(" whispers: ");
	}

	private static boolean enabled() {
		OrqolConfig config = OrqolConfig.get();
		if (!config.onlineTranslation()) return false;
		if (FreeRoute.active()) return true;
		if (!announced) {
			announced = true;
			LOGGER.info("聊天 AI 翻译已启用：模型={}，端点={}。玩家聊天与私聊的英文内容会发送到该地址。",
				TranslationApi.current().model(), TranslationApi.current());
		}
		return true;
	}

	private static void enqueue(String raw) {
		if (raw == null) {
			return;
		}
		String text = raw.trim();
		if (text.isEmpty() || text.startsWith(PREFIX) || text.length() > MAX_INPUT_CHARS) {
			return;
		}
		// 已经是中文（或没有字母）就不用翻。
		if (containsCjk(text) || !hasLetters(text)) {
			return;
		}
		loadCache();
		String routed = routeKey(text);
		String hit = com.linguafranca.core.TermFix.cosmetics(text, readCache(routed));
		if (hit != null) {
			display(hit);
			return;
		}
		if (!INFLIGHT.add(text)) {
			return;
		}
		POOL.execute(() -> {
			try {
				if (!allow()) {
					return;
				}
				String machine = FreeRoute.single(text, false, part -> MyMemory.active() ? MyMemory.translate(part, false) : request(UI_PROMPT + part));
				String translated = com.linguafranca.core.TermFix.cosmetics(text, machine);
				if (translated != null && !translated.isBlank() && !translated.equals(text)) {
					putCache(routed, translated);
					display(translated);
				}
			} catch (Exception e) {
				LOGGER.debug("聊天 AI 翻译失败：{}", e.toString());
			} finally {
				INFLIGHT.remove(text);
			}
		});
	}

	/** 限速：每分钟最多 {@link #MAX_PER_MINUTE} 次，防止刷屏把额度烧光。 */
	private static boolean allow() {
		long now = System.currentTimeMillis();
		synchronized (SENT) {
			SENT.removeIf(t -> now - t > 60_000L);
			if (SENT.size() >= MAX_PER_MINUTE) {
				return false;
			}
			SENT.add(now);
			return true;
		}
	}

	/** 聊天批量：一次请求翻多行（编号格式），返回 原文->译文；格式异常返回空表。 */
	public static java.util.Map<String, String> translateChatLines(java.util.List<String> lines) {
        if (lines == null || lines.isEmpty()) return java.util.Map.of();
        try { return FreeRoute.batch(lines, false, ChatAi::selectedChatLines); }
        catch (Exception ignored) { return java.util.Map.of(); }
    }

    private static java.util.Map<String,String> selectedChatLines(java.util.List<String> lines) {
		java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
		if (lines == null || lines.isEmpty()) {
			return out;
		}
		if (MyMemory.active()) return MyMemory.batch(lines);
		StringBuilder prompt = new StringBuilder(
			"把下面的 Minecraft 聊天英文逐行翻成简体中文（口语化，像游戏里随口说话，不用书面语和感叹号）。要求：每行输出“序号|译文”，"
				+ "序号与输入一致，保留玩家名、数字、@提及与网址，不要合并或漏行，不要解释。\n");
		for (int i = 0; i < lines.size(); i++) {
			prompt.append(i + 1).append('|').append(lines.get(i)).append('\n');
		}
		try {
			String text = request(prompt.toString());
			if (text == null) {
				return out;
			}
			java.util.List<String> parsed = new java.util.ArrayList<>();
			for (String raw : text.split("\\r?\\n")) {
				String line = raw.trim();
				if (line.isEmpty()) {
					continue;
				}
				int bar = line.indexOf('|');
				if (bar > 0) {
					line = line.substring(bar + 1).trim();
				} else {
					line = line.replaceFirst("^\\d+[.)、]\\s*", "").trim();
				}
				if (!line.isEmpty()) {
					parsed.add(line);
				}
			}
			if (parsed.size() == lines.size()) {
				for (int i = 0; i < lines.size(); i++) {
					out.put(lines.get(i), parsed.get(i));
				}
			}
		} catch (Throwable ignored) {
		}
		return out;
	}
	private static String request(String text) throws Exception {
		String trimmed = TranslationApi.current().translate("", text, 512, 20);
		// 模型拒译/解释（“抱歉，我无法翻译…”）：一律当失败处理，界面保持英文原文。
		return looksLikeMeta(trimmed) ? null : trimmed;
	}

	/** 模型输出像“解释/拒译”而不是译文：判为失败，绝不把它当译文显示。 */
	private static boolean looksLikeMeta(String out) {
		if (out == null || out.isEmpty()) {
			return true;
		}
		String lower = out.toLowerCase(java.util.Locale.ROOT);
		String[] meta = {
			"抱歉", "无法翻译", "不能翻译", "无法确定", "不能确定", "请提供", "请补充",
			"作为ai", "作为 ai", "我是一个语言模型", "无法识别", "不支持翻译",
			"不是标准的", "可能是玩家名", "看起来不是", "我需要更多", "请给出",
			"i cannot translate", "i can't translate", "cannot translate", "unable to translate",
			"as an ai", "please provide", "i need more context", "not a standard"
		};
		for (String m : meta) {
			if (lower.contains(m)) {
				return true;
			}
		}
		// 输出里同时出现“翻译/translate”和“我/你/请”这类对话口吻，且过长：明显是解释而非译文。
		if (out.length() > 80
				&& (lower.contains("翻译") || lower.contains("translate"))
				&& (lower.contains("我") || lower.contains("请") || lower.contains("你"))) {
			return true;
		}
		return false;
	}

	private static void display(String translated) {
		Minecraft client = Minecraft.getInstance();
		if (client == null) {
			return;
		}
		onMain(() -> {
			try {
				Component line = Component.literal(PREFIX + translated);
				if (client.gui != null) {
					client.gui.chatListener().handleSystemMessage(line, false);
				}
			} catch (Exception e) {
				LOGGER.debug("显示译文失败：{}", e.toString());
			}
		});
	}

	// ---- 缓存 -------------------------------------------------------------

	private static final String FREE_PREFIX = "lf-free:";
    private static String routeKey(String key) {
        return FreeRoute.active() ? FREE_PREFIX + key : key;
    }

    private static String readCache(String key) {
        if (!key.startsWith(FREE_PREFIX)) return CACHE.get(key);
        var free = com.orqol.lingua.LinguaPort.freeCache();
        var entry = free == null ? null : free.get(key);
        return entry == null ? null : entry.text();
    }

    private static void putCache(String key, String value) {
        boolean freeKey = key.startsWith(FREE_PREFIX);
        if (freeKey != FreeRoute.active()) return;
        if (freeKey) {
            var free = com.orqol.lingua.LinguaPort.freeCache();
            if (free != null && value != null && !value.isBlank() && !looksLikeMeta(value))
                free.put(key, value, "lf-free");
            return;
        }
		if (value == null || value.isBlank() || looksLikeMeta(value)) {
			return;
		}
		if (CACHE.size() >= MAX_CACHE) {
			return;
		}
		CACHE.put(key, value);
		POOL.execute(ChatAi::saveCache);
	}

	private static synchronized void loadCache() {
		if (loaded) {
			return;
		}
		loaded = true;
		try {
			cachePath = Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("orqol-chat-cache.json");
			if (Files.isRegularFile(cachePath)) {
				String json = Files.readString(cachePath, StandardCharsets.UTF_8);
				JsonObject object = JsonParser.parseString(json).getAsJsonObject();
				for (Map.Entry<String, com.google.gson.JsonElement> entry : object.entrySet()) {
					if (entry.getValue().isJsonPrimitive() && CACHE.size() < MAX_CACHE) {
						CACHE.put(entry.getKey(), entry.getValue().getAsString());
					}
				}
			}
		} catch (Exception e) {
			LOGGER.debug("读取聊天翻译缓存失败：{}", e.toString());
		}
	}

	private static synchronized void saveCache() {
		try {
			if (cachePath == null) {
				return;
			}
			JsonObject object = new JsonObject();
			for (Map.Entry<String, String> entry : CACHE.entrySet()) {
				object.addProperty(entry.getKey(), entry.getValue());
			}
			Files.createDirectories(cachePath.getParent());
			Files.writeString(cachePath, GSON.toJson(object), StandardCharsets.UTF_8);
		} catch (Exception e) {
			LOGGER.debug("写入聊天翻译缓存失败：{}", e.toString());
		}
	}

	private static boolean containsCjk(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= 0x4E00 && c <= 0x9FFF) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasLetters(String text) {
		int letters = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
				letters++;
				if (letters >= 2) {
					return true;
				}
			}
		}
		return false;
	}
}
