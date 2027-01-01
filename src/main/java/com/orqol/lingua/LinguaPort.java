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
	private static TranslationEngine activeEngine;
    private static volatile TranslationCache freeCache;
    public static TranslationCache freeCache() { return freeCache; }

	private LinguaPort() {
	}

	/** 汉化热键/指令切换时，把 LF 引擎的运行期开关一起改掉（否则只关了我们自己的接缝）。 */
	public static void applyEnabled(boolean enabled) {
		LinguaConfig cfg = config;
		if (cfg != null) configure(cfg, enabled);
	}

	private static void configure(LinguaConfig cfg, boolean enabled) {
		cfg.enabled = enabled;
		cfg.translateChat = cfg.translateOutbound = enabled;
		cfg.translateItemName = cfg.translateItemLore = enabled;
		cfg.translateTextDisplay = cfg.translateBossBar = enabled;
		cfg.translateTooltip = cfg.translateSigns = cfg.translateAdvancements = cfg.translateTabList = false;
		cfg.useDefaultFontForChinese = true;
	}

	/** Network settings are read directly by TranslationApi. Preserve the user's translation switch. */
	public static void refreshChatAiSettings() {
		var ours = OrqolConfig.get();
		clearFailures();
		applyEnabled(ours.translationEnabled());
        TextTranslator.invalidateCaches();
	}

	public static void clearFailures() {
		com.orqol.lang.ChatAi.clearUiFailures();
		if (activeEngine != null) activeEngine.clearApiBackoff();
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
			configure(cfg, ours != null && ours.translationEnabled());
			LinguaConfig.save(configFile, cfg);
			config = cfg;

			Glossary glossary = new Glossary();
			// LF 官方词表（GITHUB data/）：先加载，作为底稿。
			loadResource(glossary, "/assets/orqol/lang/vanilla-zh.tsv");
			loadResource(glossary, "/assets/orqol/lang/server-zh.tsv");
			loadResource(glossary, "/assets/orqol/lang/orqol-zh.tsv");
			loadResource(glossary, "/assets/orqol/lang/server-play.originrealms.com.tsv");
			// OR+ 完整词典（config 用户词典 + 自动组合名 + 内置定稿）最后加载：
			// 同键覆盖 LF，保证定稿永远压过 LF 社区词库和本地机翻缓存。
			int dictCount = loadLangDictionary(glossary);

			// LF 本机缓存的历史译文：只作为**最后一层**兜底，且先过滤掉聊天/私密内容。
			// 它不进入 glossary，因此永远不会覆盖定稿词条。
			Glossary seed = new Glossary();
			loadResource(seed, "/assets/orqol/lang/lf-cache-seed.tsv");

			Path cacheDir = configDir.resolve("orqol-lingua-cache");
			TranslationCache cache = new TranslationCache(cacheDir, "or",
				Math.max(1000, cfg.maxCache), LinguaPort::serverScope);
			Backend backend = new com.linguafranca.DeepSeekBackend();
			TranslationEngine engine = new TranslationEngine(glossary, cache, backend, 0.75);
			engine.setSeedGlossary(seed);
            freeCache = new TranslationCache(cacheDir.resolve("free-cache"), "or-free",
                    Math.max(1000, cfg.maxCache), LinguaPort::serverScope);
            engine.setFreeCache(freeCache);
			TextTranslator.init(cfg, engine);
			activeEngine = engine;
			ready = true;
			OrQol.LOGGER.info("[ORQoL] LF 翻译引擎已接管（OR+ 词表 {} 条 / 总词表 {} 条 / 缓存种子 {} 条）",
				dictCount, glossary.size(), seed.size());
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

	/** Like NPC fallback, but with a completion callback for an already displayed page. */
	public static void translateExhibit(String text, java.util.function.Consumer<String> apply) {
		var engine = activeEngine;
		var client = Minecraft.getInstance();
		if (!ready || engine == null || client == null || config == null || !config.enabled
				|| translationDisabled() || TextTranslator.autoTranslationSuppressed()) return;
		var connection = client.getConnection();
		if (connection == null) return;
		engine.translate(text, com.linguafranca.Channel.UI).whenComplete((result, error) ->
			client.execute(() -> {
				if (connection == client.getConnection() && engine == activeEngine && !translationDisabled())
					apply.accept(error == null && result != null && !result.pending() ? result.text() : null);
			}));
	}

	public static String translateString(String text) {
		if (translationDisabled()) {
			return text;
		}
		if (text != null && com.orqol.lang.Lang.keepTranslationOrId(text)) {
			return text;
		}
		if (text != null && com.orqol.lang.Lang.hasOrBitVariant(text)) {
			return com.orqol.lang.Lang.translateTextPreservingOrBit(text);
		}
		// 含玩家名的整行不翻译（含作者的整行保持英文），但价格/卖家/时间/点击这类结构行照常翻译。
		if (!isStructuralLine(text) && com.orqol.lang.Lang.containsPlayerName(text)) {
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
		if (com.orqol.lang.Lang.hasOrBitVariant(component.getString())) {
			return com.orqol.lang.Lang.translate(component);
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
		} catch (Throwable ignored) {
		}
		return ready ? TextTranslator.translate(input) : null;
	}

	public static FormattedCharSequence translateSequence(FormattedCharSequence seq) {
		return seq == null ? null : translateSequence(seq, com.orqol.lang.Lang.sequenceText(seq));
	}

	public static FormattedCharSequence translateSequence(FormattedCharSequence seq, String raw) {
		if (translationDisabled()) {
			return seq;
		}
		if (!ready) {
			return null;
		}
		// 被显式要求跳过的行（乐谱署名、聊天原文等）原样放行。
		if (com.orqol.lang.Lang.keepTranslationOrId(raw.trim())) return seq;
		if (com.orqol.lang.Lang.hasOrBitVariant(raw)) return null;
		if (com.orqol.lang.Lang.isSuppressedDrawn(raw)
				|| (!isStructuralLine(raw) && com.orqol.lang.Lang.containsPlayerName(raw))) return seq;
		return TextTranslator.translateCheckedSequence(seq);
	}

	public static List<Component> translateLines(List<Component> lines) {
		if (translationDisabled()) {
			return lines;
		}
		if (!ready) {
			return null;
		}
		return com.orqol.lang.PackText.contextual(lines, "").stream()
			.map(TextTranslator::translate).toList();
	}

	/** LF 的聊天模型：原文保留、译文以 `[译]` 追加一行。 */
	public static boolean onChat(net.minecraft.client.gui.components.ChatComponent target,
			Component message) {
		if (!ready || target == null || message == null || translationDisabled()) {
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

	/**
	 * 把 OR+ 的完整词典写入 LF 词表：config 用户词典 + 名字组合 + 内置定稿。
	 *
	 * <p>以前这里只读 jar 里的 {@code zh_overrides.json}，导致 {@code config/orqol-lang.json}
	 * 里 5000 多条已有译文（例如 "Lei Necklace" -> 花环项链）在 LF 路径上完全不可见，
	 * 只能等 LF 缓存给出质量更差的机翻。现在按 Lang 的同一优先级装进 glossary：
	 * 内置定稿最高，用户词典居中，LF 社区词库在下面。
	 */
	private static int loadLangDictionary(Glossary glossary) {
		try {
			com.orqol.lang.Lang.reload();
			Map<String, String> dictionary = com.orqol.lang.Lang.snapshotDictionary();
			int count = 0;
			for (Map.Entry<String, String> entry : dictionary.entrySet()) {
				String en = entry.getKey();
				String zh = entry.getValue();
				if (en == null || en.isBlank() || zh == null || zh.isBlank()) {
					continue;
				}
				glossary.put(en, zh);
				count++;
			}
			OrQol.LOGGER.info("[ORQoL] OR+ 完整词典写入 LF 词表：{} 条（用户+组合+定稿）", count);
			return count;
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] OR+ 词典写入失败", t);
			return 0;
		}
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

