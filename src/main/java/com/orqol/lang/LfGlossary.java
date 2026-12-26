package com.orqol.lang;

import com.orqol.OrQol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * lingua-franca 的 Origin Realms 社区词库（MIT），作为**低优先级词源**：
 * 只在本体词典 / 大小写不敏感 / 缓存都没有命中时才查，绝不覆盖已有译文。
 *
 * <p>数据文件随 jar 打包：{@code assets/orqol/lang/lf_server.tsv}（英文 TAB 中文 TAB 来源）。
 */
public final class LfGlossary {
	private static final Logger LOGGER = LoggerFactory.getLogger("ORQoL/LfGlossary");
	private static final int MAX_ENTRIES = 20000;

	private static final Map<String, String> EXACT = new ConcurrentHashMap<>();
	private static final Map<String, String> LOWER = new ConcurrentHashMap<>();
	private static volatile boolean loaded;

	private LfGlossary() {
	}

	/** 精确命中；没加载或没命中返回 {@code null}。 */
	public static String exact(String text) {
		if (OriginalLabels.keep(text)) return text;
		if (text == null || text.isEmpty()) {
			return null;
		}
		load();
		String hit = EXACT.get(text);
		if (hit == null) hit = LOWER.get(text.toLowerCase(Locale.ROOT));
		if (hit == null || Lang.hasOrBitVariant(text)) return null;
		// SignTranslator has already tried exact main-dictionary and learned entries.
		// Keep the fallback limited to community keys, even for case variants.
		String reviewed = Lang.lookupLooseCase(text);
		return reviewed != null ? reviewed : hit;
	}

	/** 供组合回退使用：单个词的小写命中。 */
	static String word(String token) {
		if (token == null || token.isEmpty()) {
			return null;
		}
		load();
		String hit = EXACT.get(token);
		return hit != null ? hit : LOWER.get(token.toLowerCase(Locale.ROOT));
	}

	public static int size() {
		load();
		return EXACT.size();
	}

	private static synchronized void load() {
		if (loaded) {
			return;
		}
		loaded = true;
		long start = System.nanoTime();
		try (InputStream in = LfGlossary.class
			.getResourceAsStream("/assets/orqol/lang/lf_server.tsv")) {
			if (in == null) {
				LOGGER.warn("打包里缺少 lf_server.tsv，低优先级词源不可用");
				return;
			}
			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			for (String line : text.split("\n")) {
				String row = line.strip();
				if (row.isEmpty() || row.startsWith("#") || !row.contains("\t")) {
					continue;
				}
				String[] parts = row.split("\t");
				if (parts.length < 2) {
					continue;
				}
				String en = parts[0].strip();
				String zh = parts[1].strip();
				if (en.isEmpty() || zh.isEmpty() || !zh.matches("(?s).*[\\u4e00-\\u9fff].*")) {
					continue;
				}
				if (EXACT.size() >= MAX_ENTRIES) {
					break;
				}
				EXACT.putIfAbsent(en, zh);
				LOWER.putIfAbsent(en.toLowerCase(Locale.ROOT), zh);
			}
			LOGGER.info("[ORQoL] LF 词源已加载：{} 条（{} ms）", EXACT.size(),
				(System.nanoTime() - start) / 1_000_000L);
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 读取 LF 词源失败", t);
		}
	}
}
