package com.orqol.crafting;

import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Local, lazily built search index. Only an explicit submit sends a catalogue command. */
public final class CatalogSearch {
	private static final String PREFIX = "catalog search ";
	private static final Pattern HAN = Pattern.compile("[\\u3400-\\u9fff]");
	private static final Pattern LABEL = Pattern.compile("[\\p{IsLatin}0-9 &'’.,()!+\\-]{1,64}");
	private static final Set<String> CONNECTORS = Set.of("of", "the", "and", "to", "with", "in", "on", "for", "an");
	private static volatile Map<String, String> index;

	private CatalogSearch() {}
	static void reset() { index = null; }

	private static BufferedReader open(String file) throws IOException {
		var in = CatalogSearch.class.getResourceAsStream("/assets/orqol/" + file);
		if (in == null) throw new FileNotFoundException(file);
		return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
	}

	static Map<String, String> build(Map<String, String> names) {
		Map<String, String> terms = new LinkedHashMap<>();
		try (var input = open("lang/vanilla-zh.tsv")) {
			for (String line; (line = input.readLine()) != null;) {
				var cols = line.split("\t");
				if (cols.length != 3 || !(cols[2].startsWith("item.") || cols[2].startsWith("block."))) continue;
				String label = names.getOrDefault(cols[2], cols[0]);
				if (LABEL.matcher(label).matches()) terms.put(cols[1], label);
			}
		} catch (IOException e) {
			OrQol.LOGGER.warn("[ORQoL] Vanilla search aliases unavailable", e);
		}
		for (String file : List.of("jade_titles_en.json", "lang/zh_overrides.json")) {
			try (var input = open(file)) {
				boolean reversed = file.startsWith("jade");
				for (var entry : JsonParser.parseReader(input).getAsJsonObject().entrySet()) {
					if (!entry.getValue().isJsonPrimitive()) continue;
					String zh = reversed ? entry.getKey() : entry.getValue().getAsString();
					String en = reversed ? entry.getValue().getAsString() : entry.getKey();
					if (zh.length() > 28 || !HAN.matcher(zh).find() || !LABEL.matcher(en).matches()
							|| zh.contains("。") || zh.contains("！") || zh.contains("：") || zh.contains("\n")) continue;
					terms.putIfAbsent(zh, en);
				}
			} catch (IOException | RuntimeException e) {
				OrQol.LOGGER.warn("[ORQoL] Could not read {}", file, e);
			}
		}
		String carrot = names.getOrDefault("item.minecraft.golden_carrot", "Glistering Carrot");
		for (String alias : List.of("金胡萝卜", "金萝卜", "闪烁胡萝卜", "闪烁萝卜", "闪烁的胡萝卜", "闪烁的萝卜"))
			terms.put(alias, carrot);
		terms.put("暗影锄", "Shadow Hoe");
		terms.put("暗影", "Shadow");
		terms.put("金斧头", "Golden Axe");
		terms.put("闪烁", "Glistering");
		String apple = names.getOrDefault("item.minecraft.golden_apple", "Glistering Apple");
		String enchanted = names.getOrDefault("item.minecraft.enchanted_golden_apple", "Enchanted Glistering Apple");
		for (String alias : List.of("金苹果", "闪烁苹果")) terms.put(alias, apple);
		for (String alias : List.of("附魔金苹果", "附魔闪烁苹果")) terms.put(alias, enchanted);
		terms.put("起源金苹果", "Golden Apple");
		return Collections.unmodifiableMap(terms);
	}

	private static Map<String, String> terms() {
		var map = index;
		if (map == null) index = map = build(RecipeCatalog.englishNames());
		return map;
	}

	public enum Match { EXACT, KEYWORD, SUGGESTION }
	public record Choice(String chinese, String english, Match match) {}

	/** Do not turn an ambiguous fragment into a search for an arbitrary item. */
	public static int initialSelection(List<Choice> choices) {
		if (choices.isEmpty()) return -1;
		return choices.size() == 1 || choices.getFirst().match() != Match.SUGGESTION ? 0 : -1;
	}

	public static List<Choice> choices(String input) {
		String value = input.strip();
		if (value.isEmpty()) return List.of();
		if (!HAN.matcher(value).find()) {
			String query = CatalogRules.clean(value.replace('_', ' '));
			return query.isEmpty() ? List.of() : List.of(new Choice("", query, Match.EXACT));
		}
		String key = value.replaceAll("\\p{javaWhitespace}+", "");
		Map<String, String> map = terms();
		List<Choice> choices = new ArrayList<>();
		Set<String> labels = new HashSet<>();
		String exact = map.get(key);
		if (exact != null) {
			choices.add(new Choice(key, exact, Match.EXACT));
			labels.add(exact.toLowerCase(Locale.ROOT));
		}
		for (int pass = 0; pass < 2; pass++) {
			for (var entry : map.entrySet()) {
				String zh = entry.getKey();
				if (zh.equals(key) || !zh.contains(key) || zh.startsWith(key) != (pass == 0)) continue;
				if (!labels.add(entry.getValue().toLowerCase(Locale.ROOT))) continue;
				choices.add(new Choice(zh, entry.getValue(), Match.SUGGESTION));
			}
		}
		// Check the whole family before suggesting a keyword. Keep an exact name first.
		if (choices.size() > 1) {
			String shortest = choices.stream().map(Choice::english)
				.min(Comparator.comparingInt(String::length)).orElseThrow();
			String keyword = sharedKeyword(shortest, labels);
			if (keyword != null && !keyword.equalsIgnoreCase(exact)) {
				choices.removeIf(c -> c.english().equalsIgnoreCase(keyword));
				choices.add(exact == null ? 0 : 1, new Choice(key, keyword, Match.KEYWORD));
			}
		}
		return choices;
	}

	/** Try whole phrases from the shortest name, longest first. A tie has no safe default. */
	private static String sharedKeyword(String shortest, Set<String> labels) {
		String[] words = shortest.split(" +");
		for (int size = words.length; size > 0; size--) {
			String found = null;
			for (int start = 0; start + size <= words.length; start++) {
				String phrase = String.join(" ", Arrays.copyOfRange(words, start, start + size));
				String lower = phrase.toLowerCase(Locale.ROOT);
				if (lower.length() < 2 || !Character.isLetter(lower.charAt(0)) || CONNECTORS.contains(lower)) continue;
				if (!labels.stream().allMatch(label -> label.contains(lower))) continue;
				if (found != null && !found.equalsIgnoreCase(phrase)) return null;
				found = phrase;
			}
			if (found != null) return found;
		}
		return null;
	}

	static String translateCommand(String command) {
		if (!command.startsWith(PREFIX) || !HAN.matcher(command).find() || !OrqolGate.isOriginRealms()
				|| OrqolConfig.get().safeMode) return command;
		var options = choices(command.substring(PREFIX.length()));
		if (options.isEmpty() || options.getFirst().match() == Match.SUGGESTION) return command;
		String query = options.getFirst().english();
		return LABEL.matcher(query).matches() ? PREFIX + query : command;
	}
}
