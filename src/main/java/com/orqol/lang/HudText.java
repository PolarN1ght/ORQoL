package com.orqol.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;

/** Local, whole-label lookups for the HUD. Never enqueue arbitrary scoreboard or player text. */
public final class HudText {
	private HudText() {}

	private enum Surface { BOSS, ACTION, SIDEBAR, WORLD }
	private static final Pattern COLLECT = Pattern.compile(
		"(?i)([a-z][a-z' -]{0,55}(?:\\(s\\))?) collected\\s*\\((\\d+\\s*/\\s*\\d+)\\)");
	private static final Pattern REROLL = Pattern.compile("(?i)Punch to re-?roll *\\((\\d+) remaining\\)");
	private static final Pattern COUNTER = Pattern.compile(
		"(?i)(Rubies|Players|Score|Kills|Deaths|Lives|Coins|Level|Points|Round|Balance|Remaining|Time Left|"
		+ "Fish|Energy|Growth|Queue|Water|Soil|Progress|Completed): *(\\d[\\d,]*(?:\\.\\d+)?(?: *[/：:] *\\d+)*%?)");
	private static final Pattern FRAME = Pattern.compile("(?i)Frames *([0-9]+) *[x×] *([0-9]+)");
	private static final Pattern BUTTON = Pattern.compile("(?i)(?:- *)?(?:Sneak *\\+ *)?(?:Left|Right)-Click"
		+ "(?: with (?:Locked Map|Water Bucket|Fish|Watering Can|Name Tag))? to *([a-z ]{2,38})");
	private static final Pattern PLANT = Pattern.compile("(?i)(Seeds|Fertilizer): *(?:(\\d+)x +(.+)|None)");
	private static final Pattern END_NOTE = Pattern.compile("(?i)([A-G]#?) *(Harp|Bass Drum|Flute|Bell|Chime|Guitar|Xylophone|Pling)");
	private static final Pattern PLACE = Pattern.compile("(?i)([a-z0-9_]{1,16})['’]s? (Realm|Island|Home|Plot|Shop|World)");
	private static final Pattern USER_FIELD = Pattern.compile("(?i)(Locked by|Owner|Seller): *([a-z0-9_]{1,16})");
	private static final Pattern MORE = Pattern.compile("(?i)\\+(\\d+) more");
	private static final Pattern ART = Pattern.compile("(?i).*\\bby [a-z0-9_]{1,16}$");

	private static boolean protectedText(String s) {
		return s.isBlank() || s.length() > 240 || OriginalLabels.keep(s) || PlayerNames.isKnown(s)
			|| Lang.isSongLineText(s) || Lang.isSuppressedDrawn(s) || s.startsWith("/")
			|| s.contains("://") || s.contains("{{") || ART.matcher(s).matches();
	}

	private static String known(String s) {
		if (protectedText(s)) return null;
		String hit = Lang.dictionaryExact(s);
		if (hit == null) hit = Lang.dictionaryLoose(s);
		return hit != null && Lang.hasCjk(hit) && !hit.contains("#") ? hit : null;
	}

	private static String material(String raw) {
		String name = raw.toLowerCase(Locale.ROOT).replace("(s)", "");
		name = switch (name) {
			case "glow berrie" -> "glow berries";
			case "sweet berrie" -> "sweet berries";
			case "poppies" -> "poppy";
			default -> name;
		};
		String zh = known(name);
		return zh == null ? Lang.vanillaName(name) : zh;
	}

	// The split is a source offset, so the argument keeps its own colour and font.
	private record Label(String prefix, String value, int split) {
		Label(String text) { this(text, "", -1); }
		String full() { return prefix + value; }
	}

	private static Label button(String s) {
		Matcher m = BUTTON.matcher(s);
		if (!m.matches()) return null;
		String action = switch (m.group(1).toLowerCase(Locale.ROOT)) {
			case "raise pitch" -> "升高音调";
			case "lower pitch" -> "降低音调";
			case "swap pose" -> "切换姿势";
			case "frame" -> "装裱";
			case "refill" -> "加水";
			case "take" -> "取出";
			case "play" -> "播放";
			case "harvest" -> "收获";
			case "place" -> "放置";
			case "remove" -> "移除";
			case "replace" -> "替换";
			case "change" -> "更换";
			case "purchase" -> "购买";
			case "open" -> "打开";
			case "add" -> "添加";
			case "adopt" -> "领养";
			case "heal" -> "治疗";
			case "reveal" -> "显示";
			case "sell" -> "出售";
			default -> null;
		};
		if (action == null) return null;
		String start = s.substring(0, m.start(1)).toLowerCase(Locale.ROOT);
		String tool = start.contains(" with locked map ") ? "手持锁定的地图"
			: start.contains(" with watering can ") ? "手持浇水壶"
			: start.contains(" with water bucket ") ? "手持水桶"
			: start.contains(" with name tag ") ? "手持命名牌" : start.contains(" with fish ") ? "手持鱼" : "";
		String key = (start.startsWith("-") ? "- " : "") + tool + (start.contains("sneak") ? "潜行＋" : "")
			+ (start.contains("left-click") ? "左键" : "右键");
		return new Label(key, action, m.start(1));
	}

	private static Label worldFields(String s) {
		if (s.regionMatches(true, 0, "Linked Gesture:", 0, 15)) {
			String name = s.substring(15).stripLeading();
			String hit = known("Linked Gesture: " + name);
			if (hit == null) hit = known(name);
			if (hit != null) return new Label("关联动作：", hit.replaceFirst("^.*?[:：] *", ""), s.length() - name.length());
		}
		Matcher more = MORE.matcher(s);
		if (more.matches()) return new Label("另有 " + more.group(1) + " 项");
		Matcher frame = FRAME.matcher(s);
		if (frame.matches()) return new Label("展示框：", frame.group(1) + "×" + frame.group(2), frame.start(1));
		Matcher plant = PLANT.matcher(s);
		if (plant.matches()) {
			String prefix = plant.group(1).equalsIgnoreCase("Seeds") ? "种子：" : "肥料：";
			if (plant.group(2) == null) return new Label(prefix, "无", s.length() - 4);
			String kind = known(plant.group(3));
			if (kind != null) return new Label(prefix, plant.group(2) + "× " + kind, plant.start(2));
		}
		if (s.equalsIgnoreCase("Loop:On") || s.equalsIgnoreCase("Loop:Off"))
			return new Label("循环：", s.equalsIgnoreCase("Loop:Off") ? "关" : "开", 5);
		Matcher note = END_NOTE.matcher(s);
		if (note.matches()) {
			String instrument = known(note.group(2));
			if (instrument != null) return new Label(note.group(1) + " ", instrument, note.start(2));
		}
		return null;
	}

	private static Label place(String text) {
		Matcher place = PLACE.matcher(text);
		if (place.matches()) {
			String zh = switch (place.group(2).toLowerCase(Locale.ROOT)) {
				case "realm" -> "领域";
				case "island" -> "岛屿";
				case "home" -> "家园";
				case "plot" -> "地皮";
				case "shop" -> "商店";
				default -> "世界";
			};
			return new Label(place.group(1), " 的" + zh, place.end(1));
		}
		return null;
	}

	private static Label label(String text, Surface surface) {
		if (protectedText(text) || !text.chars().anyMatch(c -> c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z')) return null;
		String lower = text.toLowerCase(Locale.ROOT);
		if (OriginalLabels.keep("• " + text)) return null;
		if (lower.startsWith("created:")) {
			String date = text.substring(8).stripLeading();
			String zh = Lang.englishDate(date);
			if (zh != null) return new Label("创建于：", zh, text.length() - date.length());
		}
		if (lower.startsWith("remaining:")) {
			String stock = Lang.stockLineTranslation(text);
			if (stock != null) return new Label(stock);
		}
		if (lower.contains(" collected")) {
			Matcher m = COLLECT.matcher(text);
			if (m.matches()) {
				String item = material(m.group(1));
				if (item != null) return new Label("已收集" + item + "（", m.group(2) + "）", m.start(2));
			}
		}
		if (lower.startsWith("punch to re")) {
			Matcher m = REROLL.matcher(text);
			if (m.matches()) return new Label("左键重掷（剩余 ", m.group(1) + " 次）", m.start(1));
		}
		if (lower.startsWith("previewing ")) {
			String item = known(text.substring(11));
			if (item != null) return new Label("正在预览：", item, 11);
		}
		if (lower.contains("-click")) {
			Label button = button(text);
			if (button != null) return button;
		}
		if (text.indexOf(':') > 0) {
			Matcher m = COUNTER.matcher(text);
			if (m.matches()) {
				String title = known(m.group(1) + ":");
				if (title == null) title = known(m.group(1));
				if (title != null) return new Label(title.replaceFirst("[:：]$", "") + "：", m.group(2), m.start(2));
			}
		}
		if (text.startsWith("∙") || text.startsWith("• ")) {
			String name = text.substring(1).stripLeading();
			String item = known(name);
			if (item != null) return new Label(text.substring(0, 1) + " ", item, text.length() - name.length());
		}
		if (text.indexOf(':') > 0) {
			Matcher user = USER_FIELD.matcher(text);
			if (user.matches()) {
				String field = switch (user.group(1).toLowerCase(Locale.ROOT)) {
					case "locked by" -> "锁定者：";
					case "owner" -> "所有者：";
					default -> "卖家：";
				};
				return new Label(field, user.group(2), user.start(2));
			}
			if (lower.startsWith("world:")) {
				String value = text.substring(6).stripLeading();
				Label place = place(value);
				if (place != null) return new Label("世界：", place.full(), text.length() - value.length());
			}
		}
		if (surface == Surface.WORLD) {
			Label fields = worldFields(text);
			if (fields != null) return fields;
		}
		if (text.endsWith("(s)")) {
			String item = material(text);
			if (item != null) return new Label(item);
		}
		Label place = place(text);
		if (place != null) return place;
		// Do not translate arbitrary single words in the action bar (e.g. a held item's custom name).
		if (surface == Surface.ACTION && text.indexOf(' ') < 0 && !text.endsWith(":")
				&& !lower.equals("previewing") && !lower.equals("aether") && !lower.equals("realm")) return null;
		String hit = known(text);
		// A hit on a neighbouring line bypasses the old per-line lookup. Also consult
		// the vanilla name table here, but only on world labels (never on players or held items).
		if (hit == null && surface == Surface.WORLD) hit = Lang.vanillaName(text);
		if (hit == null && surface != Surface.WORLD && lower.startsWith("open world ")) {
			hit = switch (lower) {
				case "open world red" -> "开放世界（红）";
				case "open world yellow" -> "开放世界（黄）";
				case "open world orange" -> "开放世界（橙）";
				default -> null;
			};
		}
		if (hit == null && text.chars().anyMatch(Character::isDigit)) {
			hit = PackText.formula(text);
			if (hit == null) hit = Lang.stockLineTranslation(text);
			if (hit == null) hit = Lang.dictionaryTemplate(text);
		}
		return hit == null || !Lang.hasCjk(hit) || hit.indexOf('\n') >= 0 ? null : new Label(hit);
	}

	public static String bossLabel(String text) {
		Label l = label(text, Surface.BOSS);
		return l == null ? null : l.full();
	}

	public static String worldRow(String text) {
		Label l = label(text, Surface.WORLD);
		return l == null ? null : l.full();
	}

	/** The subtitle renderer keeps icons, spacers and gradients as distinct draw operations. */
	public static String worldPart(String row, String part) {
		String line = row.strip();
		if (line.equals(part)) return worldRow(line);
		Label l = label(line, Surface.WORLD);
		if (l == null || l.split < 1) return null;
		if (part.equals(line.substring(0, l.split).strip())) return l.prefix;
		if (part.equals(line.substring(l.split).strip())) return l.value;
		return null;
	}

	public static Component action(Component source) { return translate(source, Surface.ACTION); }
	public static Component sidebar(Component source) { return translate(source, Surface.SIDEBAR); }
	public static Component world(Component source) { return translate(source, Surface.WORLD); }
	public static Component worldDisplay(Component source) { return translate(source, Surface.WORLD, true); }
	public static Component boss(Component source) { return translate(source, Surface.BOSS); }

	private record Edit(int from, int to, String text) {}

	private static boolean edge(char c) {
		return c == ' ' || c == '\t' || c == '\u00a0' || Lang.isIconCharPublic(c);
	}

	private static Component translate(Component source, Surface surface) {
		return translate(source, surface, false);
	}

	private static Component translate(Component source, Surface surface, boolean display) {
		if (source == null || !Lang.translationOn() || PackText.menuLabel(source)
				|| com.linguafranca.TextTranslator.autoTranslationSuppressed()) return source;
		String raw = source.getString();
		if (raw.isEmpty() || raw.length() > 1500 || !PackText.plain(source) || Lang.isSongLineText(raw)) return source;
		List<Edit> edits = null;
		for (int line = 0; line < raw.length();) {
			int end = raw.indexOf('\n', line);
			if (end < 0) end = raw.length();
			int a = line, b = end;
			while (a < b && edge(raw.charAt(a))) a++;
			while (b > a && edge(raw.charAt(b - 1))) b--;
			if (a < b && a - line + end - b <= 12) {
				String core = raw.substring(a, b);
				Label l = label(core, surface);
				if (display && l == null) {
					String zh = worldSentence(core);
					if (zh != null) l = new Label(zh);
				}
				if (l != null) {
					if (edits == null) edits = new ArrayList<>();
					int cut = l.split < 0 ? b : a + l.split;
					edits.add(new Edit(a, cut, l.prefix));
					if (cut < b) edits.add(new Edit(cut, b, l.value));
				}
			}
			line = end + 1;
		}
		if (edits == null) return source;
		if (display) return rewriteDisplay(source, raw, edits);
		if (edits.size() == 1 && edits.getFirst().from == 0 && edits.getFirst().to == raw.length())
			return PackText.rewrite(source, edits.getFirst().text);
		// Slice only the replaced ranges. Keep neighbouring price glyphs, names and line breaks exactly as sent.
		List<Component> flat = source.toFlatList();
		MutableComponent out = Component.empty();
		int pos = 0;
		for (Edit edit : edits) {
			if (pos < edit.from) out.append(slice(flat, pos, edit.from));
			Component field = slice(flat, edit.from, edit.to);
			out.append(field.getString().equals(edit.text) ? field : PackText.rewriteField(field, edit.text));
			pos = edit.to;
		}
		if (pos < raw.length()) out.append(slice(flat, pos, raw.length()));
		return out;
	}

	/** Only a plain, unprotected line may enter the world worker. */
	public static String worldSentence(String core) {
		if (core.length() < 3 || protectedText(core) || Lang.keepTranslationOrId(core)
				|| !core.chars().allMatch(c -> c >= 32 && c <= 126)
				|| core.chars().noneMatch(Character::isLetter)) return null;
		String zh = Lang.dictionaryTemplate(core);
		if (zh == null) zh = Lang.stockLineTranslation(core);
		if (zh == null) zh = Lang.editionLineTranslation(core);
		if (zh == null) zh = Lang.petUseTranslation(core);
		if (zh == null) zh = Lang.otherFormulaTranslation(core);
		if (zh == null) zh = com.linguafranca.TextTranslator.worldSentence(core);
		return zh == null || zh.equals(core) || zh.isBlank() || zh.contains("\n") || zh.contains("\r") ? null : zh;
	}

	// Preserve the exact parent/child structure. A style may be inherited from an empty parent.
	private static Component rewriteDisplay(Component source, String raw, List<Edit> edits) {
		StringBuilder target = new StringBuilder();
		int[] offsets = new int[raw.length() + 1];
		int pos = 0;
		for (Edit edit : edits) {
			while (pos < edit.from) {
				offsets[pos] = target.length();
				target.append(raw.charAt(pos++));
			}
			int[] cuts = worldCuts(raw.substring(edit.from, edit.to), edit.text);
			while (pos < edit.to) {
				offsets[pos] = target.length() + cuts[pos - edit.from];
				pos++;
			}
			target.append(edit.text);
		}
		while (pos < raw.length()) {
			offsets[pos] = target.length();
			target.append(raw.charAt(pos++));
		}
		offsets[pos] = target.length();
		return rebuild(source, target.toString(), offsets, new int[1]);
	}

	private static Component rebuild(Component source, String target, int[] offsets, int[] cursor) {
		String text = ((PlainTextContents) source.getContents()).text();
		int start = offsets[cursor[0]];
		cursor[0] += text.length();
		MutableComponent out = Component.literal(target.substring(start, offsets[cursor[0]])).setStyle(source.getStyle());
		for (Component child : source.getSiblings()) out.append(rebuild(child, target, offsets, cursor));
		return out;
	}

	// Anchor unchanged numbers, then distribute the text between them over the original colour runs.
	private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:[.,][0-9]+)*");
	private static int[] worldCuts(String source, String target) {
		Matcher numbers = NUMBER.matcher(source), translated = NUMBER.matcher(target);
		int[] cuts = new int[source.length() + 1];
		int a = 0, b = 0;
		while (numbers.find() && translated.find() && numbers.group().equals(translated.group())) {
			mapRange(cuts, a, numbers.start(), b, translated.start());
			mapRange(cuts, numbers.start(), numbers.end(), translated.start(), translated.end());
			a = numbers.end();
			b = translated.end();
		}
		mapRange(cuts, a, source.length(), b, target.length());
		cuts[0] = 0;
		cuts[source.length()] = target.length();
		for (int i = 1; i < source.length(); i++)
			if (cuts[i] < target.length() && Character.isLowSurrogate(target.charAt(cuts[i]))) cuts[i]++;
		return cuts;
	}

	public static List<String> worldRuns(List<String> runs, String target) {
		if (runs.size() == 1) return List.of(target);
		int[] cuts = worldCuts(String.join("", runs), target);
		List<String> result = new ArrayList<>(runs.size());
		int offset = 0, start = 0;
		for (String run : runs) {
			offset += run.length();
			int end = cuts[offset];
			result.add(target.substring(start, end));
			start = end;
		}
		return result;
	}

	private static void mapRange(int[] cuts, int from, int to, int left, int right) {
		for (int i = from; i < to; i++)
			cuts[i] = left + Math.round((float)(i - from) * (right - left) / (to - from));
	}

	private static Component slice(List<Component> flat, int from, int to) {
		MutableComponent out = Component.empty();
		int pos = 0;
		for (Component part : flat) {
			String text = part.getString();
			int end = pos + text.length();
			if (end > from && pos < to) out.append(Component.literal(text.substring(Math.max(0, from - pos),
				Math.min(text.length(), to - pos))).setStyle(part.getStyle()));
			if (end >= to) break;
			pos = end;
		}
		return out;
	}
}
