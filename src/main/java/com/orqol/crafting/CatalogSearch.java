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
	private static final Pattern WORD = Pattern.compile("[\\p{IsLatin}]{2,}");
	// The glossary also contains objectives and tooltip fragments. Do not suggest a
	// sentence such as "Use a Totem of Undying to cheat death" as an item name.
	private static final Pattern PROSE = Pattern.compile("\\b(?:[a-z]+ ){2}[a-z]+\\b");
	private static final Set<String> CONNECTORS = Set.of("of", "the", "and", "or", "to", "with", "in", "on",
		"for", "an", "at", "as", "by", "from", "into", "is", "it");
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

	/** Never submit the first concrete item in place of a fuzzy search. */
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
				if (PROSE.matcher(entry.getValue()).find()) continue;
				if (!labels.add(entry.getValue().toLowerCase(Locale.ROOT))) continue;
				choices.add(new Choice(zh, entry.getValue(), Match.SUGGESTION));
			}
		}
		// A complete name or alias keeps priority. All keywords precede the individual suggestions.
		int position = exact == null ? 0 : 1;
		if (choices.size() == position) return choices;
		List<String> keywords = sharedKeywords(choices, labels);
		if (keywords.isEmpty()) keywords = groupKeywords(key, choices);
		for (String keyword : keywords) {
			if (keyword.equalsIgnoreCase(exact)) continue;
			choices.removeIf(c -> c.english().equalsIgnoreCase(keyword));
			choices.add(position++, new Choice(key, keyword, Match.KEYWORD));
		}
		return choices;
	}

	/** One Chinese fragment can refer to several English families (图腾 → Totem, Effigy). */
	private static List<String> groupKeywords(String key, List<Choice> choices) {
		Map<String, String> words = new LinkedHashMap<>();
		Set<String> alternatives = new LinkedHashSet<>();
		List<String> names = new ArrayList<>();
		for (var choice : choices) {
			names.add(choice.english().toLowerCase(Locale.ROOT));
			var matcher = WORD.matcher(choice.english());
			String edge = null;
			while (matcher.find()) {
				String word = matcher.group();
				String lower = word.toLowerCase(Locale.ROOT);
				if (CONNECTORS.contains(lower)) continue;
				words.putIfAbsent(lower, word);
				// If no two names share a word, try the same end of each name as the input.
				if (edge == null || choice.chinese().endsWith(key)) edge = lower;
			}
			if (edge != null) alternatives.add(edge);
		}

		// Count each distinct name once. Shorter Chinese matches give stronger evidence for
		// the fragment itself. A subgroup already covered by a broader term adds no option.
		record Group(String word, BitSet hits, double score) {}
		List<Group> groups = new ArrayList<>();
		for (var entry : words.entrySet()) {
			// Two-letter fragments match too many unrelated names (e.g. IV in Olive).
			if (entry.getKey().length() < 3) continue;
			BitSet hits = new BitSet();
			double score = 0;
			for (int i = 0; i < names.size(); i++) {
				if (!names.get(i).contains(entry.getKey())) continue;
				hits.set(i);
				score += 1.0 / (1 + choices.get(i).chinese().length() - key.length());
			}
			if (hits.cardinality() >= 2) groups.add(new Group(entry.getValue(), hits, score));
		}
		groups.sort(Comparator.comparingDouble(Group::score).reversed());
		List<String> keywords = new ArrayList<>();
		BitSet covered = new BitSet();
		for (var group : groups) {
			group.hits().andNot(covered);
			// In the one-line picker, keep the strongest group and require subsequent
			// words to add at least 5% new coverage. Never truncate the item list.
			int added = group.hits().cardinality();
			if (added < 2 || (!keywords.isEmpty() && added * 20 < names.size())) continue;
			keywords.add(group.word());
			covered.or(group.hits());
		}
		if (keywords.isEmpty()) alternatives.forEach(word -> keywords.add(words.get(word)));
		return keywords;
	}

	/** Prefer the longest shared phrases, keeping ties in display order. */
	private static List<String> sharedKeywords(List<Choice> choices, Set<String> labels) {
		if (choices.size() < 2) return List.of();
		String shortest = choices.stream().map(Choice::english)
			.min(Comparator.comparingInt(String::length)).orElseThrow();
		String[] words = shortest.split(" +");
		for (int size = words.length; size > 0; size--) {
			Map<String, String> found = new LinkedHashMap<>();
			for (int start = 0; start + size <= words.length; start++) {
				String phrase = String.join(" ", Arrays.copyOfRange(words, start, start + size));
				String lower = phrase.toLowerCase(Locale.ROOT);
				if (lower.length() < 2 || !Character.isLetter(lower.charAt(0)) || CONNECTORS.contains(lower)) continue;
				if (!labels.stream().allMatch(label -> label.contains(lower))) continue;
				found.putIfAbsent(lower, phrase);
			}
			if (!found.isEmpty()) return List.copyOf(found.values());
		}
		return List.of();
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
