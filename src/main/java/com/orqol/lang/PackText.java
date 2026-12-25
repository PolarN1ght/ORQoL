package com.orqol.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.FormattedCharSequence;

/** Server text for which splitting a line into words or colour runs changes its meaning. */
public final class PackText {
	private PackText() {}
	// Only the copies in a rank menu are exempt. Never suppress "Player" or "Guide"
	// by value in a different tooltip, even if both are rendered in one frame.
	private static final java.util.concurrent.ConcurrentMap<Object, Boolean> MENU_LABELS =
		new com.google.common.collect.MapMaker().weakKeys().makeMap();

	public static boolean menuLabel(Object value) {
		return value != null && !MENU_LABELS.isEmpty() && MENU_LABELS.containsKey(value);
	}

	private static final Pattern BUY = Pattern.compile(
		"(?i)^buy (.{1,90}?) for ([\\p{Co}$€£¥]*\\s*\\d[\\d,]*(?:\\.\\d+)?)$");
	private static final Pattern QUANTITY = Pattern.compile("(?i)^(\\d[\\d,]*)\\s*x$");
	private static final Pattern FISH = Pattern.compile("(?i)^bass\\s*\\((\\d+(?:\\.\\d+)?)\\s*cm\\)$");
	private static final Pattern LENGTH = Pattern.compile("(?i)^\\((\\d+(?:\\.\\d+)?)\\s*cm\\)$");
	private static final Pattern NUMBERED = Pattern.compile(
		"(?i)^(?:edition\\s*#|task (?:#|complete!)|you have completed task #|spend (?:more than )?\\$|"
		+ "cold leaves collected \\(|page \\d|zoom: \\d|last seen \\d|playtime: \\d|sold: \\d|uses: |recipes: |"
		+ "sells for:|each (?:cosmetic from this crate|purchase) has |days until streak resets:|"
		+ "all \\d|waters a\\s*\\d|\\d+(?:\\.\\d+)?% off the full outfit|buy \\d+x or more of this bundle|"
		+ "your planter box must be watered|(?:hard|challenging): \\(|fish:|queue:|fertilizer:\\s*\\d)");
	private static final Pattern ANCHOR = Pattern.compile("[\ua470-\ua47f] |[\\p{Co}]|\\d+(?:,\\d{3})*(?:\\.\\d+)?|[$%]|/pets|[A-Z]{2,}");

	public static String offer(String text, Function<String, String> lookup) {
		if (!text.regionMatches(true, 0, "Buy ", 0, 4)) return null;
		Matcher m = BUY.matcher(text);
		if (!m.matches()) return null;
		String price = m.group(2).strip();
		Matcher qty = QUANTITY.matcher(m.group(1));
		if (qty.matches()) return "购买 " + qty.group(1) + " 个，花费 " + price;
		String name = m.group(1);
		if (OriginalLabels.keep(name)) return "购买 " + name + "，价格 " + price;
		String item = Lang.hasCjk(name) ? name : lookup.apply(name);
		if (item == null || item.isBlank() || item.contains("#")) return null;
		return "购买" + item + "，价格 " + price;
	}

	/** Resolve the complete sentence before either translation path splits a localized name. */
	public static String namedFormula(String text, Function<String, String> lookup) {
		if (text == null || text.length() > 320) return null;
		String key = text.strip();
		if (key.regionMatches(true, 0, "Use this on your ", 0, 17)
				|| key.regionMatches(true, 0, "Its ", 0, 4)) return Lang.petUseTranslation(key);
		return offer(key, lookup);
	}

	public static String formula(String text) {
		if (text == null || text.length() > 320 || text.isEmpty()) return null;
		String key = text.strip();
		String named = namedFormula(key, Lang::dictionaryExact);
		if (named != null) return named;
		if (key.startsWith("\ue007 Playtime: ")) {
			String duration = Lang.dictionaryTemplate(key.substring(2));
			if (duration != null) return key.substring(0, 2) + duration;
		}
		if (key.equalsIgnoreCase("or dresses up a pet in /pets")) return "也可以在 /pets 中给宠物换装。";
		if (key.equalsIgnoreCase("1 hour ago")) return "1 小时前";
		boolean numeric = false;
		for (int i = 0; i < key.length(); i++) {
			char c = key.charAt(i);
			if (c >= '0' && c <= '9') { numeric = true; break; }
		}
		if (!numeric) {
			if (key.regionMatches(true, 0, "Uses: ", 0, 6) || key.regionMatches(true, 0, "Recipes: ", 0, 9))
				return Lang.dictionaryLoose(key);
			return null;
		}
		if (key.charAt(0) == '(') {
			Matcher length = LENGTH.matcher(key);
			if (length.matches()) return "（" + length.group(1) + " 厘米）";
		}
		if (key.regionMatches(true, 0, "Bass", 0, 4)) {
			Matcher fish = FISH.matcher(key);
			if (fish.matches()) return "鲈鱼（" + fish.group(1) + " 厘米）";
		}
		if (!NUMBERED.matcher(key).lookingAt()) return null;
		String exact = Lang.dictionaryExact(key);
		return exact != null ? exact : Lang.dictionaryTemplate(key);
	}

	// The client may have rendered an entity/item translation key before we see the sentence.
	// Only the name inside a recognized formula may be copied across as a localized span.
	private static String formulaName(String source) {
		String key = source.strip();
		if (key.regionMatches(true, 0, "Buy ", 0, 4)) {
			Matcher buy = BUY.matcher(key);
			return buy.matches() && !QUANTITY.matcher(buy.group(1)).matches() ? buy.group(1) : null;
		}
		return key.regionMatches(true, 0, "Use this on your ", 0, 17) ? Lang.petUseName(key) : null;
	}

	// Map unchanged digits, price glyphs, rank labels and commands to their original
	// character styles. Only the words between them are replaced.
	private static List<Style> mapStyles(String source, String target, List<Style> input, String name) {
		List<Style> styles = new ArrayList<>(target.length());
		int pos = 0;
		int cursor = 0;
		Matcher m = ANCHOR.matcher(target);
		while (m.find()) {
			int at = source.indexOf(m.group(), pos);
			if (at < 0) continue;
			while (cursor < m.start()) {
				styles.add(input.get(Math.min(pos, input.size() - 1)));
				cursor++;
			}
			for (int j = 0; j < m.group().length(); j++) styles.add(input.get(at + j));
			cursor = m.end();
			pos = at + m.group().length();
		}
		while (cursor++ < target.length()) styles.add(input.get(Math.min(pos, input.size() - 1)));
		if (name != null && target.contains(name)) {
			int from = source.indexOf(name, source.indexOf(' ') + 1), to = target.indexOf(name);
			if (from >= 0) {
				for (int i = 0; i < name.length(); i++) styles.set(to + i, input.get(from + i));
			}
		}
		return styles;
	}

	static FormattedCharSequence styled(FormattedCharSequence original, String zh) {
		var source = new StringBuilder();
		List<Style> styles = new ArrayList<>();
		original.accept((i, style, cp) -> {
			source.appendCodePoint(cp);
			for (int j = 0; j < Character.charCount(cp); j++) styles.add(style);
			return true;
		});
		if (styles.isEmpty()) return original;
		String raw = source.toString();
		List<Style> mapped = mapStyles(raw, zh, styles, formulaName(raw));
		return sink -> {
			for (int i = 0; i < zh.length();) {
				int cp = zh.codePointAt(i);
				if (!sink.accept(i, mapped.get(i), cp)) return false;
				i += Character.charCount(cp);
			}
			return true;
		};
	}

	private static boolean plain(Component component) {
		return plain(component, null);
	}

	private static boolean plain(Component component, String name) {
		if (!(component.getContents() instanceof PlainTextContents)
				&& !(name != null && component.getContents() instanceof TranslatableContents tr
					&& tr.getArgs().length == 0 && component.getSiblings().isEmpty()
					&& name.contains(component.getString()))) return false;
		if (component.getStyle().getClickEvent() != null || component.getStyle().getHoverEvent() != null) return false;
		for (Component child : component.getSiblings()) if (!plain(child, name)) return false;
		return true;
	}

	public static Component rewrite(Component original, String zh) {
		if (zh == null || original == null) return original;
		String raw = original.getString();
		String name = formulaName(raw);
		if (raw.isBlank() || raw.equals(zh) || !plain(original, name)) return original;
		String target = raw.substring(0, raw.length() - raw.stripLeading().length()) + zh
			+ raw.substring(raw.stripTrailing().length());
		if (original.getSiblings().isEmpty()) return Component.literal(target).setStyle(original.getStyle());
		List<Style> styles = new ArrayList<>();
		original.visit((style, part) -> {
			for (int i = 0; i < part.length(); i++) styles.add(style);
			return java.util.Optional.empty();
		}, Style.EMPTY);
		if (styles.size() != raw.length()) return original;
		List<Style> mapped = mapStyles(raw, target, styles, name);
		MutableComponent out = Component.empty();
		for (int i = 0; i < target.length();) {
			int j = i + 1;
			while (j < target.length() && mapped.get(j).equals(mapped.get(i))) j++;
			out.append(Component.literal(target.substring(i, j)).setStyle(mapped.get(i)));
			i = j;
		}
		return out;
	}

	// Match only adjacent server lines. No reflow, no replacement of isolated "look",
	// "a Bucket", a player's book text or arbitrary fragments in chat.
	private record Wrap(String[] en, String[] zh) {
		Wrap(String source, String translation) {
			this(source.split("\\|"), translation.split("\\|"));
			if (en.length != zh.length) throw new IllegalArgumentException(source);
		}
		boolean matches(List<String> lines, int start) {
			if (start + en.length > lines.size()) return false;
			for (int j = 0; j < en.length; j++)
				if (!en[j].equalsIgnoreCase(lines.get(start + j))) return false;
			return true;
		}
	}
	private static final List<Wrap> WRAPS = List.of(
		new Wrap("You must defeat the Marauder|boss to wield this item's power",
			"必须击败 Marauder，|才能发挥这件装备的力量。"),
		new Wrap("In the past, villagers used these log|barricades to fortify their villages and|defend themselves from the monsters that|lurked in the night. Considering the state|you find them in now, we can only imagine|the horrors they faced.",
			"从前，村民们用这些原木路障|加固村庄，抵御潜伏在|夜色中的怪物。|看看这些路障如今的模样，|真难想象他们当年|遭遇了怎样的恐怖。"),
		new Wrap("Gathered wood that has been chopped down|for carpentry, but never used. When I|was alive I would collect wood for my|research camps. It may be a miniscule|chance, but this wood could have been|chopped by me ages ago...",
			"这堆木材原本是砍来做木工活的，|却一直没派上用场。我生前|也常为考察营地收集木材。|虽说可能性微乎其微，|但这些木头说不定正是|我当年砍的……"),
		new Wrap("Gives a mob its seasonal look,|or dresses up a pet in /pets", "让生物换上节日外观，|也可以在 /pets 中给宠物换装。"),
		new Wrap("Hang between two blocks|and add lights or streamers", "把绳子挂在两个方块之间，|再挂上彩灯或彩带。"),
		new Wrap("Restore in an anvil with|Ashes o' Enchanting", "在铁砧上修复，需使用|附魔灰烬"),
		new Wrap("Travel to the air balloon at the|heart of Origin Isles", "前往起源群岛中心的|热气球"),
		new Wrap("Find a Glare in the Lush Caves|and tame it with Glow Berries", "在繁茂洞穴找到怒目怪，|用发光浆果驯服它。"),
		new Wrap("Carves two stacked stone|blocks into a Statue!", "可将上下叠放的两个石头方块|雕成雕像！"),
		new Wrap("Style with Cosmetic Tokens,|then give a Redstone Block|and a Gesture Token to perform",
			"用饰品代币装扮它，|再给它一个红石块|和一枚动作代币，它就能表演。"),
		new Wrap("Tame a Skyak with Glistering|Blueberries and milk it with|a Bucket", "用闪烁蓝莓|驯服天境牛，|再用桶给它挤奶。"),
		new Wrap("Turn cosmetics, finishes and gestures|you unlocked back into tokens, which|you can trade or redeem again",
			"将已解锁的饰品、炫彩和动作|换回代币，之后可以|交易或再次兑换。"),
		new Wrap("Find a Rascal 3 times in a row|in an Abandoned Mineshaft", "在废弃矿井中|连续 3 次找到淘气鬼"),
		new Wrap("Allow a Gullet to eat ores|and punch the Gullet to|retrieve an extra amount of|ores as a reward",
			"让大胃怪吃下矿石，|再击打它，|就能取回更多矿石|作为奖励。"),
		new Wrap("Craft a Spike Trap using Crocodile|Teeth", "用鳄鱼牙|制作尖刺陷阱"),
		new Wrap("Create or Join a party with your|friends", "与好友一起|创建或加入队伍"),
		new Wrap("Defeat the Marauder without|wearing any Armor", "不穿任何盔甲|击败 Marauder"),
		new Wrap("Harvest Obsidian with a Diamond|Pickaxe", "用钻石镐|采集黑曜石"),
		new Wrap("Follow the trail of blue flames|to your grave in the world you|died in and collect your items.",
			"沿着蓝色火焰的轨迹，|在你死亡的世界中找到墓碑，|取回你的物品。")
	);

	public static List<Component> contextual(List<Component> input, String id) {
		if (input == null || input.isEmpty() || input.size() > 128) return input;
		List<String> lines = new ArrayList<>(input.size());
		for (Component c : input) lines.add(c == null ? "" : c.getString().strip());
		String first = lines.getFirst();
		if (first.equalsIgnoreCase("Music Sheet") || first.equalsIgnoreCase("Songbook")) return input;
		String header = first.toLowerCase(Locale.ROOT);
		boolean music = header.contains("jukebox") || header.contains("instrument");
		boolean gesture = false, store = false, home = false, ranks = false;
		for (String s : lines) {
			music |= s.startsWith("Queue:") || s.equals("Bass Drum") || s.equals("Pitch:");
			gesture |= s.endsWith("Click to Perform") || s.contains("Gesture Token");
			store |= s.contains("Click to Buy") || s.contains("off the full outfit");
			ranks |= s.equalsIgnoreCase("Rank") || s.equalsIgnoreCase("Ranks") || s.equalsIgnoreCase("Rank:")
				|| s.equalsIgnoreCase("Your Rank") || s.equalsIgnoreCase("Your Rank:")
				|| s.equalsIgnoreCase("Current Rank") || s.equalsIgnoreCase("Current Rank:");
			home |= s.contains("Click to Teleport") || s.contains("Set Home");
		}
		List<Component> out = null;
		for (int i = 0; i < lines.size(); i++) {
			String raw = lines.get(i);
			if (raw.isEmpty() || raw.length() > 320) continue;
			String zh = null;
			if (i == 0 && id.startsWith("minecraft:") && id.substring(10).equals(header.replace(' ', '_'))) {
				zh = Lang.vanillaName(first);
			}
			if (ranks && !OriginalLabels.keep(raw) && OriginalLabels.keep("• " + raw)) {
				if (out == null) out = new ArrayList<>(input);
				Component label = input.get(i).copy();
				MENU_LABELS.put(label, true);
				MENU_LABELS.put(label.getVisualOrderText(), true);
				out.set(i, label);
				continue;
			}
			if (zh == null) zh = switch (raw) {
				case "Bass" -> music ? "贝斯" : id.equals("originrealms:bass") || id.contains("fishing_barrel") ? "鲈鱼" : null;
				case "No" -> i == 0 && gesture ? "摇头" : null;
				case "Yes" -> i == 0 && gesture ? "点头" : null;
				case "Mythic" -> lines.contains("Rarity:") ? "神话" : null;
				case "Play" -> music ? "播放" : lines.contains("Join Game") || lines.contains("Select Game") ? "开始游戏" : null;
				case "Not Playing" -> music ? "未在播放" : lines.contains("Player Status") ? "未在游戏中" : null;
				case "Armor" -> header.contains("stat") || lines.contains("Armor Toughness") ? "护甲值" : null;
				case "Speed" -> header.contains("potion") || lines.contains("Effects") ? "迅捷" : null;
				case "Home" -> home ? "家" : null;
				case "Open World Map" -> lines.contains("Click to Open") ? "打开世界地图" : null;
				case "Bundle" -> store ? "礼包" : null;
				default -> null;
			};
			if (zh == null && store && raw.endsWith(" Bundle") && Lang.vanillaName(raw) != null)
				zh = Lang.vanillaName(raw).replace("收纳袋", "礼包");
			if (zh != null && !Lang.isSuppressedDrawn(raw)) {
				if (out == null) out = new ArrayList<>(input);
				out.set(i, rewrite(input.get(i), zh));
				continue;
			}
			if (i + 1 == lines.size() || raw.length() < 14) continue;
			for (Wrap w : WRAPS) {
				if (!w.matches(lines, i)) continue;
				boolean safe = true;
				for (int j = 0; j < w.en.length; j++) {
					if (!plain(input.get(i + j)) || Lang.isSuppressedDrawn(lines.get(i + j))) safe = false;
				}
				if (!safe) break;
				if (out == null) out = new ArrayList<>(input);
				for (int j = 0; j < w.en.length; j++) out.set(i+j, rewrite(input.get(i+j), w.zh[j]));
				i += w.en.length - 1;
				break;
			}
		}
		return out == null ? input : out;
	}
}

