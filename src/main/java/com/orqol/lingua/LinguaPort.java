package com.orqol.lingua;

import com.linguafranca.LinguaConfig;
import com.linguafranca.TextTranslator;
import com.linguafranca.core.Backend;
import com.linguafranca.core.Glossary;
import com.linguafranca.core.TranslationCache;
import com.linguafranca.core.TranslationEngine;
import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 把 OR+ 的翻译入口整体接到 lingua-franca 的引擎上：
 *
 * <ul>
 *   <li>词表 = LF 官方 GITHUB 词表（vanilla / server / orqol / 分服）+ OR+ 既有 zh_overrides（OR+ 定论，覆盖优先）；</li>
 *   <li>查词 = LF {@link TranslationEngine}（用户覆盖 → 分服词表 → 内置词表 → 本地缓存 → # 模板 → AI）；</li>
 *   <li>翻译 = LF {@link TextTranslator}（组件 / 序列 / 字符串，逐字符保留 Style）。</li>
 * </ul>
 *
 * <p>只有翻译模块走这里；游戏性、面板、音乐、渲染等其它功能不经过本类。
 */
public final class LinguaPort {
	private static boolean isStructuralLine(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		String l = text.toLowerCase(java.util.Locale.ROOT);
		return l.contains("price") || l.contains("seller") || l.contains("time left")
			|| l.contains("click") || text.contains("价格") || text.contains("卖家")
			|| text.contains("剩余时间") || text.contains("点击");
	}

	private static volatile boolean ready;
	private static LinguaConfig config;

	private LinguaPort() {
	}

	/** 汉化热键/指令切换时，把 LF 引擎的运行期开关一起改掉（否则只关了我们自己的接缝）。 */
	public static void applyEnabled(boolean enabled) {
		try {
			com.linguafranca.LinguaConfig cfg = config;
			if (cfg == null) {
				return;
			}
			// OR+ 定稿词库负责所有渲染文本；LF 只负责聊天（入站/出站 AI）。
			cfg.translateTooltip = false;
			cfg.translateItemName = true;
			cfg.translateItemLore = true;
			cfg.translateSigns = false;
			cfg.translateTextDisplay = true;
			cfg.translateAdvancements = false;
			cfg.translateTabList = false;
			cfg.translateBossBar = false;
			cfg.translateChat = enabled;
			com.linguafranca.TextTranslator.applyRuntimeFlags(enabled);
		} catch (Throwable ignored) {
		}
	}

	/**
	 * 设置界面里改完 API（端点/模型/Key）后**立即生效**，不必重启游戏。
	 *
	 * <p>之前的问题：{@code ChatAiScreen} 只写了 {@link OrqolConfig} 的字段，
	 * 而 LF 引擎拿的是启动时复制进 {@code LinguaConfig} 的快照，所以新 Key 要等重启才被读到。
	 * 这里把最新值推回 LF 的运行期配置，并重新打开聊天翻译。
	 */
	public static void refreshChatAiSettings() {
		try {
			com.linguafranca.LinguaConfig cfg = config;
			com.orqol.config.OrqolConfig ours = com.orqol.config.OrqolConfig.get();
			if (cfg == null || ours == null) {
				return;
			}
			cfg.apiKey = ours.chatAiApiKey == null ? "" : ours.chatAiApiKey;
			cfg.baseUrl = baseUrlOf(ours.chatAiEndpoint);
			cfg.model = ours.chatAiModel == null ? "deepseek-chat" : ours.chatAiModel;
			boolean hasKey = cfg.apiKey != null && !cfg.apiKey.isBlank();
			cfg.enabled = true;
			cfg.translateChat = hasKey || ours.chatAiEnabled;
			com.linguafranca.TextTranslator.applyRuntimeFlags(true);

		} catch (Throwable ignored) {
		}
	}
	public static boolean ready() {
		return ready;
	}

	/** 客户端初始化时调用（在 OrqolConfig 加载之后）。失败时保持 ready=false，翻译回落旧实现。 */
	public static void init(Path gameDir) {
		if (ready) {
			return;
		}
		try {
			Path configDir = gameDir.resolve("config");
			Files.createDirectories(configDir);

			Path configFile = configDir.resolve("orqol-lingua.json");
			LinguaConfig cfg = LinguaConfig.load(configFile);
			OrqolConfig ours = OrqolConfig.get();
			if (ours != null) {
				// 不能依赖 ours.langEnabled：init 可能早于 OrqolConfig 真正加载，
				// 那时读到的是默认值 false，会把整条翻译链静默关掉（聊天先中招）。
				cfg.enabled = !ours.safeMode;
				cfg.apiKey = ours.chatAiApiKey == null ? "" : ours.chatAiApiKey;
				cfg.baseUrl = baseUrlOf(ours.chatAiEndpoint);
				cfg.model = ours.chatAiModel == null ? "deepseek-chat" : ours.chatAiModel;
				cfg.translateChat = true; // LF 模型：聊天先查表/缓存，AI 只在有 Key 时补翻
				cfg.useDefaultFontForChinese = true;
				// 渲染层的文本一律走 OR+ 自己的定稿词库：LF 只保留聊天（AI 补翻）能力，
				// 它的 tooltip / 物品名 / 浮空字 / 木牌 / 成就 / Tab / Boss 条入口全部关闭，
				// 避免同一句话出现两套译文、以及 LF 译文覆盖已定稿内容。
				cfg.translateTooltip = false;
				cfg.translateItemName = true;
				cfg.translateItemLore = true;
				cfg.translateTextDisplay = true;
				cfg.translateSigns = false;
				cfg.translateAdvancements = false;
				cfg.translateTabList = false;
				cfg.translateBossBar = false;
			} else {
				// init 早于 OrqolConfig 加载时 ours 为 null：不能沿用文件里的 enabled=false，
				// 否则聊天/物品全被静默关掉（日志里 `[chat] skip early … enabled=false`）。
				cfg.enabled = true;
				cfg.translateTooltip = false;
				cfg.translateItemName = true;
				cfg.translateItemLore = true;
				cfg.translateTextDisplay = true;
				cfg.translateSigns = false;
				cfg.translateAdvancements = false;
				cfg.translateTabList = false;
				cfg.translateBossBar = false;
			}
			LinguaConfig.save(configFile, cfg);
			config = cfg;

			Glossary glossary = new Glossary();
			// LF 官方词表（GITHUB data/）：先加载，作为底稿。
			loadResource(glossary, "/assets/orqol/lang/vanilla-zh.tsv");
			loadResource(glossary, "/assets/orqol/lang/server-zh.tsv");
			loadResource(glossary, "/assets/orqol/lang/orqol-zh.tsv");
			loadResource(glossary, "/assets/orqol/lang/server-play.originrealms.com.tsv");
			// OR+ 既有词表最后加载：同键覆盖 LF（用户规则：有定论按 OR+）。
			loadOurs(glossary);

			Path cacheDir = configDir.resolve("orqol-lingua-cache");
			TranslationCache cache = new TranslationCache(cacheDir, "or",
				Math.max(1000, cfg.maxCache), LinguaPort::serverScope);
			Backend backend = new com.linguafranca.DeepSeekBackend(cfg);
			TranslationEngine engine = new TranslationEngine(glossary, cache, backend, 0.75);
			TextTranslator.init(cfg, engine);
			ready = true;
			OrQol.LOGGER.info("[ORQoL] LF 翻译引擎已接管（词表 {} 条）", glossary.size());
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] LF 翻译引擎初始化失败，暂用旧实现", t);
		}
	}

	// ---- 供各接缝调用（ready 之前返回 null / 原值，由调用方回落） ----

	/** 汉化总开关：关闭时所有翻译 API 一律原样返回（等于完全停用本模组的翻译）。 */
	private static boolean translationDisabled() {
		try {
			// 统一走 Lang 的总开关（它同时处理 safeMode、原文模式、强制测试模式）。
			return !com.orqol.lang.Lang.translationOn();
		} catch (Throwable ignored) {
			return true;
		}
	}

	public static String translateString(String text) {
		if (translationDisabled()) {
			return text;
		}
		try {
			if (text != null && (text.contains("Purchase") || text.contains("购买"))
					&& com.orqol.config.OrqolConfig.get() != null
					&& com.orqol.config.OrqolConfig.get().uiProbe) {
				StringBuilder sb = new StringBuilder("[ORQoL][caller] text=\"" + text.replace("\n", "\\n") + "\"");
				StackTraceElement[] st = Thread.currentThread().getStackTrace();
				for (int i = 2; i < Math.min(st.length, 12); i++) {
					sb.append("\n  at ").append(st[i]);
				}
				org.slf4j.LoggerFactory.getLogger("ORQoL/Caller").info(sb.toString());
			}
		} catch (Throwable ignored) {
		}
		if (text != null && (text.contains("Plays its Music Sheets") || text.contains("I Love You So"))) {
			org.slf4j.LoggerFactory.getLogger("ORQoL/TooltipProbe").info("[ORQoL][probe] lingua-port text={}", text);
			new Throwable("music-probe-port").printStackTrace();
		}
		// 含玩家名的整行不翻译（含作者的整行保持英文），但价格/卖家/时间/点击这类结构行照常翻译。
		if (!isStructuralLine(text) && com.orqol.lang.Lang.containsPlayerName(text)) {
			return null;
		}
		if (com.orqol.lang.Lang.musicSequenceSkip(text)) {
			return null;
		}
		try {
			String lowerText = text.toLowerCase(java.util.Locale.ROOT);
			if (lowerText.contains("music sheet") || lowerText.contains("song book") || lowerText.contains("songbook")
					|| lowerText.contains("paintable") || lowerText.equals("乐谱") || lowerText.equals("歌集")
					|| lowerText.equals("歌本")) {
				com.orqol.lang.Lang.openAuthorMaskWindow();
			}
		} catch (Throwable ignored) {
		}
		// 歌本歌名：整行原样保留（不翻译、不加占位符）
		if (TextTranslator.isSongTitle(text)) {
			return null;
		}
		// 歌本的编号歌名行（含“1. … 2. …”被并成一整句的情况）：原样返回，
		// 以英文原结构显示，换行交给渲染宽度处理。
		try {
			if (text != null && text.matches("(?s).*\\d+\\.\\s.*")
					&& (TextTranslator.isSongbookOpen() || text.matches("(?s).*\\d+\\.\\s.*\\d+\\.\\s.*"))) {
				return null;
			}
		} catch (Throwable ignored) {
		}
		// 作者名截留：文本若以“服务器样式标注的作者名”结尾（上游把歌名与作者合并成一行），
		// 只翻译歌名部分，作者名原样拼回，永不送翻译。
		String head = text;
		String tail = "";
		try {
			int sp = text.lastIndexOf(' ');
			while (sp > 0) {
				String cand = text.substring(sp + 1).trim();
				if (TextTranslator.isTooltipAuthor(cand)) {
					// 单行字符串：用空格拼回作者，换行交给上游合并点处理
					head = text.substring(0, sp);
					tail = " " + text.substring(sp + 1).trim();
					break;
				}
				sp = text.lastIndexOf(' ', sp - 1);
			}
		} catch (Throwable ignored) {
		}
		String masked = com.orqol.lang.Lang.maskAuthors(head);
		String probeTranslated = ready ? TextTranslator.translateString(masked) : null;
		if (probeTranslated == null) {
			return null;
		}
		return com.orqol.lang.Lang.unmask(probeTranslated) + tail;
	}

	/** 浮空字专用：先按现有词库逐叶子直译（驼峰自动拆词），未命中再回落 LF 组件翻译。 */
	public static Component translateDisplayComponent(Component component) {
		if (translationDisabled()) {
			return component;
		}
		if (component == null || !ready) {
			return null;
		}
		// 直接使用 LF 自己的组件翻译实现（TextTranslator.translate → rebuild）：
		// 它按 PlainTextContents 处理「节点自身文本 + siblings + \n」，
		// 顺序、换行、样式继承都与 LF 一致；我们的词表已作为 glossary 载入，命中同样生效。
		try {
			Component lf = com.linguafranca.TextTranslator.translate(component);
			if (lf != null) {
				return lf;
			}
		} catch (Throwable ignored) {
		}
		return translateComponent(component);
	}
	public static Component translateComponent(Component input) {
		if (translationDisabled()) {
			return input;
		}
		try {
			String flat = input == null ? null : input.getString();
			if (!isStructuralLine(flat) && com.orqol.lang.Lang.containsPlayerName(flat)) {
				return input;   // 含玩家名的整行保持原文
			}
			if (com.orqol.lang.Lang.musicSequenceSkip(flat)) {
				return input;
			}
		} catch (Throwable ignored) {
		}
		return ready ? TextTranslator.translate(input) : null;
	}

	private static void probe(String seam, String text) {
		try {
			if (text != null && (text.contains("Click to Purchase") || text.contains("Right-Click")
					|| text.contains("右键") || text.contains("购买"))) {
				org.slf4j.LoggerFactory.getLogger("ORQoL/Probe").info(
					"[ORQoL][probe] seam={} text=\"{}\"", seam, text.replace("\n", "\\n"));
			}
		} catch (Throwable ignored) {
		}
	}

	public static FormattedCharSequence translateSequence(FormattedCharSequence seq) {
		if (translationDisabled()) {
			return seq;
		}
		if (!ready) {
			return null;
		}
		// 被显式要求跳过的行（乐谱署名、聊天原文等）原样放行。
		StringBuilder text = new StringBuilder();
		seq.accept((index, style, codePoint) -> {
			text.appendCodePoint(codePoint);
			return true;
		});
		if (com.orqol.lang.Lang.isSuppressedDrawn(text.toString())
				|| (!isStructuralLine(text.toString()) && com.orqol.lang.Lang.containsPlayerName(text.toString()))
				|| com.orqol.lang.Lang.musicSequenceSkip(text.toString())) {
			return seq;
		}
		return TextTranslator.translateSequence(seq);
	}

	public static List<Component> translateLines(List<Component> lines) {
		if (translationDisabled()) {
			return lines;
		}
		if (!ready) {
			return null;
		}
		return lines.stream().map(TextTranslator::translate).toList();
	}

	/** LF 的聊天模型：原文保留、译文以 `[译]` 追加一行。 */
	/** 聊天是否允许用 AI（`/orqol chatai off` 时只查词表/缓存）。 */
	public static final ThreadLocal<Boolean> CHAT_NO_AI = ThreadLocal.withInitial(() -> Boolean.FALSE);

	public static boolean chatAiSuppressed() {
		return Boolean.TRUE.equals(CHAT_NO_AI.get());
	}

	public static boolean onChat(net.minecraft.client.gui.components.ChatComponent target,
			Component message) {
		if (!ready || target == null || message == null) {
			return false;
		}
		try {
			// 原文交给绘制接缝时别再逐段翻一遍，否则会出现两行中文。
			com.orqol.lang.Lang.suppressDrawn(message.getString(), 15_000L);
			TextTranslator.onChat(target, message);
			return true;
		} catch (Throwable t) {
			return false;
		}
	}

	// ---- 词表加载 ----

	private static void loadResource(Glossary glossary, String resource) {
		try {
			glossary.loadResource(resource);
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 词表加载失败：{}", resource);
		}
	}

	/** OR+ 的 zh_overrides.json：直接写入同一词表，覆盖同名 LF 条目。 */
	private static void loadOurs(Glossary glossary) {
		try (var in = LinguaPort.class.getResourceAsStream("/assets/orqol/lang/zh_overrides.json")) {
			if (in == null) {
				return;
			}
			String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
			var root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
			int count = 0;
			for (Map.Entry<String, com.google.gson.JsonElement> entry : root.entrySet()) {
				if (!entry.getValue().isJsonPrimitive()) {
					continue;
				}
				String zh = entry.getValue().getAsString();
				if (zh == null || zh.isBlank()) {
					continue;
				}
				glossary.put(entry.getKey(), zh);
				count++;
			}
			OrQol.LOGGER.info("[ORQoL] OR+ 定论词条写入 LF 词表：{} 条", count);
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] OR+ 词表写入失败", t);
		}
	}

	private static String baseUrlOf(String endpoint) {
		if (endpoint == null || endpoint.isBlank()) {
			return "https://api.deepseek.com";
		}
		String url = endpoint.trim();
		int index = url.indexOf("/chat/completions");
		return index > 0 ? url.substring(0, index) : url;
	}

	private static String serverScope() {
		try {
			Minecraft client = Minecraft.getInstance();
			if (client != null && client.getCurrentServer() != null) {
				return client.getCurrentServer().ip.replace(':', '_');
			}
		} catch (Throwable ignored) {
			// 单机/测试
		}
		return "local";
	}
}
