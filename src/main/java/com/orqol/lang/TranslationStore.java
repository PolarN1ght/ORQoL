package com.orqol.lang;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 照 lingua-franca 的 {@code TranslationEngine.lookupOnly} 搭的本地查词层：
 *
 * <ol>
 *   <li>用户覆盖（{@code source=user/import/custom/manual}，优先级最高）；</li>
 *   <li>分服词表与内置词典（内置词典由 {@link Lang} 先查）；</li>
 *   <li>本地持久缓存（按服务器分文件），命中即零 token；</li>
 *   <li>{@code #} 数字模板复用（"You earned 250 Coins" 复用 "You earned # Coins"）；</li>
 *   <li>都没有 → 交给调用方（先显示英文），{@link #enqueueAi} 才会进后台队列。</li>
 * </ol>
 *
 * <p>渲染线程只做内存查表；读写文件在后台线程，写入做 1 秒防抖。
 */
public final class TranslationStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("ORQoL/LangStore");
	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
	private static final int MAX_ENTRIES = 20000;

	private static final Map<String, Entry> MEMORY = new ConcurrentHashMap<>();
	private static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor(runnable -> {
		Thread thread = new Thread(runnable, "ORQoL-LangStore");
		thread.setDaemon(true);
		return thread;
	});

	private static volatile boolean loaded;
	private static volatile boolean dirty;
	private static volatile Path file;

	private TranslationStore() {
	}

	/** 一条缓存：译文 + 来源（user 覆盖 / web / template / ai）。 */
	public record Entry(String text, String source) {
		boolean userOverride() {
			return "user".equals(source) || "import".equals(source)
				|| "custom".equals(source) || "manual".equals(source);
		}
	}

	/** 渲染线程查表；未命中返回 {@code null}（调用方先显示英文）。 */
	public static String lookup(String raw) {
		try {
			if (raw == null || raw.isEmpty() || !enabled()) {
				return null;
			}
			load();
		} catch (Throwable ignored) {
			return null;
		}
		String clean = clean(raw);
		if (clean.isEmpty()) {
			return null;
		}
		Entry exact = MEMORY.get(key(clean));
		if (exact != null) {
			return com.linguafranca.core.TermFix.game(clean, exact.text());
		}
		String template = templateKey(clean);
		if (!template.equals(clean)) {
			Entry tpl = MEMORY.get(key(template));
			if (tpl != null && tpl.text() != null) {
				return com.linguafranca.core.TermFix.game(clean, fill(tpl.text(), clean));
			}
		}
		return null;
	}

	/** 记一条译文（AI 补翻或导入）；写入做防抖。 */
	public static void put(String raw, String translated, String source) {
		if (raw == null || translated == null || translated.isBlank() || translated.equals(raw)) {
			return;
		}
		if (MEMORY.size() >= MAX_ENTRIES) {
			return;
		}
		try {
			// 学到的译文同样过一遍虚词清理：AI 偶尔会返回「左键点击 to选择气球」这种，
			// 一旦原样入库就会被永久复用，这里入库前就洗干净。
			String cleaned = com.orqol.lang.Lang.scrubLeftoverEnglish(translated.trim());
			if (cleaned != null) {
				cleaned = cleaned.replaceAll("\\s{2,}", " ").trim();
			}
			if (cleaned == null || cleaned.isEmpty() || cleaned.equals(raw)) {
				return;
			}
			MEMORY.put(key(clean(raw)), new Entry(cleaned, source));
			dirty = true;
			scheduleSave();
		} catch (Throwable ignored) {
			// 非游戏环境
		}
	}

	/** 手动/用户词条：优先级最高，覆盖 AI 结果。 */
	public static void putUser(String raw, String translated) {
		put(raw, translated, "user");
	}

	/** 当前学习库快照（不含服务器前缀），供 AI 术语提示使用。 */
	public static Map<String, String> snapshot() {
		load();
		String prefix = server() + '\u0000';
		Map<String, String> out = new java.util.HashMap<>();
		for (Map.Entry<String, Entry> e : MEMORY.entrySet()) {
			if (e.getKey().startsWith(prefix)) {
				out.put(e.getKey().substring(prefix.length()), e.getValue().text());
			}
		}
		return out;
	}

	/** 清空（调试用）；同时删除磁盘文件。 */
	public static void reset() {
		MEMORY.clear();
		try {
			if (file != null) {
				Files.deleteIfExists(file);
			}
		} catch (Exception ignored) {
			// 删不掉也无所谓，下次会覆盖写
		}
	}

	// ---- 归一化 -----------------------------------------------------------

	private static final java.util.regex.Pattern CONTROL = java.util.regex.Pattern.compile("[\\uE000-\\uF8FF\\uA000-\\uAFFF]");
	private static final java.util.regex.Pattern SPACES = java.util.regex.Pattern.compile("\\s+");

	public static String clean(String raw) {
		if (raw == null) return "";
		// Most lookups are already plain. Preserve ASCII whitespace semantics of \s and trim().
		boolean space = false;
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			if (c < ' ' || c == ' ' && (i == 0 || space || i == raw.length() - 1)
					|| c == '\u00a0' || c == '\u200c' || c >= '\ue000' && c <= '\uf8ff'
					|| c >= '\ua000' && c <= '\uafff') {
				String text = CONTROL.matcher(raw).replaceAll("").replace("\u200C", "").replace('\u00a0', ' ');
				return SPACES.matcher(text).replaceAll(" ").trim();
			}
			space = c == ' ';
		}
		return raw;
	}

	/** 数字归一：把一段连续数字换成 {@code #}，用于模板复用。 */
	public static String templateKey(String text) {
		return com.linguafranca.core.Normalizer.NUMBERS.matcher(text).replaceAll("#");
	}

	public static String fill(String template, String source) {
		java.util.regex.Matcher numbers = com.linguafranca.core.Normalizer.NUMBERS.matcher(source);
		StringBuilder out = new StringBuilder();
		int index = 0;
		while (numbers.find()) {
			int at = template.indexOf('#', index);
			if (at < 0) {
				return null;
			}
			out.append(template, index, at).append(numbers.group());
			index = at + 1;
		}
		out.append(template.substring(index));
		return out.toString();
	}

	private static String key(String text) {
		return server() + '\u0000' + text;
	}

	// ---- 持久化 -----------------------------------------------------------

	private static boolean enabled() {
		try {
			OrqolConfig config = OrqolConfig.get();
			return config != null && config.langCache;
		} catch (Throwable ignored) {
			// 测试 / 非游戏环境（没有 Fabric 配置）：当作关闭，绝不让查词层抛异常。
			return false;
		}
	}

	private static String server() {
		try {
			Minecraft client = Minecraft.getInstance();
			if (client != null && client.getCurrentServer() != null) {
				return client.getCurrentServer().ip.replace(':', '_');
			}
		} catch (Throwable ignored) {
			// 单机 / 测试环境
		}
		return "local";
	}

	private static void load() {
		if (loaded) {
			return;
		}
		loaded = true;
		try {
			Minecraft client = Minecraft.getInstance();
			if (client == null) {
				return;
			}
			file = client.gameDirectory.toPath().resolve("config").resolve("orqol-lang-cache.json");
			if (!Files.isRegularFile(file)) {
				return;
			}
			JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
				.getAsJsonObject();
			String server = server();
			JsonObject scoped = root.has(server) && root.get(server).isJsonObject()
				? root.getAsJsonObject(server)
				: new JsonObject();
			for (Map.Entry<String, com.google.gson.JsonElement> entry : scoped.entrySet()) {
				if (!entry.getValue().isJsonObject() || MEMORY.size() >= MAX_ENTRIES) {
					continue;
				}
				JsonObject value = entry.getValue().getAsJsonObject();
				String zh = value.has("zh") ? value.get("zh").getAsString() : null;
				String source = value.has("src") ? value.get("src").getAsString() : "cache";
				if (zh != null && isLearnable(entry.getKey())) {
					MEMORY.put(key(entry.getKey()), new Entry(zh, source));
				} else if (zh != null) {
					dirty = true;
				}
			}
		} catch (Exception e) {
			LOGGER.debug("读取语言缓存失败：{}", e.toString());
		}
	}

	private static void scheduleSave() {
		try {
			WRITER.schedule(TranslationStore::save, 1, TimeUnit.SECONDS);
		} catch (Exception ignored) {
			// 关闭中
		}
	}

	private static synchronized void save() {
		if (!dirty || file == null) {
			return;
		}
		dirty = false;
		try {
			JsonObject root = new JsonObject();
			if (Files.isRegularFile(file)) {
				root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
					.getAsJsonObject();
			}
			String server = server();
			JsonObject scoped = new JsonObject();
			String prefix = server + '\u0000';
			for (Map.Entry<String, Entry> entry : MEMORY.entrySet()) {
				if (!entry.getKey().startsWith(prefix)) {
					continue;
				}
				JsonObject value = new JsonObject();
				value.addProperty("zh", entry.getValue().text());
				value.addProperty("src", entry.getValue().source());
				scoped.add(entry.getKey().substring(prefix.length()), value);
			}
			root.add(server, scoped);
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(root), StandardCharsets.UTF_8);
		} catch (Exception e) {
			LOGGER.debug("写入语言缓存失败：{}", e.toString());
		}
	}

	// ---- 后台 AI 补翻 -----------------------------------------------------

	/** 未命中时仅在已启用在线翻译的情况下补翻。 */
	/** 只学习完整串：≥2 个词、不以小写字母开头、不以连接词/逗号结尾、长度 6..300。 */
	private static boolean isLearnable(String text) {
		String s = text.trim();
		if (s.length() < 6 || s.length() > 300) {
			return false;
		}
		String[] words = s.split("\\s+");
		if (words.length < 2) {
			return false;
		}
		char first = s.charAt(0);
		if (Character.isLowerCase(first)) {
			return false;
		}
		String last = words[words.length - 1].toLowerCase(Locale.ROOT);
		if (last.equals("and") || last.equals("or") || last.equals("the") || last.equals("of")
				|| last.equals("to") || last.equals("with") || last.equals("for") || last.equals("a")
				|| last.equals("an") || last.equals("in") || last.equals("on") || last.equals("at")
				|| s.endsWith(",") || s.endsWith("&")) {
			return false;
		}
		return true;
	}

	public static void enqueueAi(String raw) {
		OrqolConfig config;
		try {
			config = OrqolConfig.get();
		} catch (Throwable ignored) {
			return;
		}
		if (config == null || !config.onlineTranslation() || !enabled()) {
			return;
		}
		if (raw == null || raw.length() < 3 || raw.length() > 300) {
			return;
		}
		String clean = clean(raw);
		if (clean.isEmpty() || !clean.matches("(?s).*[A-Za-z]{2,}.*") || Lang.hasCjk(clean)) {
			return;
		}
		// 碎片不入库：单词（如 "the"）、以小写开头/以连接词结尾的半句，AI 会翻出很怪的译文，
		// 一旦入库就会被永久复用。只学习「看起来是完整名字/句子」的串。
		if (!isLearnable(clean)) {
			return;
		}
		if (lookup(clean) != null) {
			return;
		}
		ChatAi.translateUiText(clean, translated ->
			put(clean, translated, "ai"));
	}
}
