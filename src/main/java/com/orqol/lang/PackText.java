package com.orqol.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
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
	// Exempt only individual copies of a rank or custom title. Never suppress "Player" or "Guide"
	// by value in a different tooltip, even if both are rendered in one frame.
	private static final java.util.concurrent.ConcurrentMap<Object, Boolean> MENU_LABELS =
		new com.google.common.collect.MapMaker().weakKeys().makeMap();

	public static boolean menuLabel(Object value) {
		return value != null && !MENU_LABELS.isEmpty() && MENU_LABELS.containsKey(value);
	}

	public static Component preserveLabel(Component source) {
		Component label = source.copy();
		MENU_LABELS.put(label, true);
		MENU_LABELS.put(label.getVisualOrderText(), true);
		return label;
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
	private static final Pattern BALANCE = Pattern.compile("You have ([\ue000-\ue00f]) ([0-9][0-9,]*)");
	private static final Pattern RESET = Pattern.compile("Next Reset: (\\d+) (hours?|minutes?) and (\\d+) (minutes?|seconds?)");
	private static final Pattern MEASUREMENTS = Pattern.compile("\\d+(?:\\.\\d+)? cm(?: \\| \\d+(?:\\.\\d+)? cm){2}");
	private static final Pattern ANCHOR = Pattern.compile("[\ua470-\ua47f] |[\\p{Co}]|\\d+(?:,\\d{3})*(?:\\.\\d+)?|[$%•✕→]|/(?:pets|friend|trade|navigator)|[A-Z]{2,}");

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

	// The click prefix and its action can be adjacent components with no space between them.
	private static final Pattern JOINED_ACTION = Pattern.compile(
		"^(?:[\ue100-\ue103\ue200-\ue203] )?(?:- )?((?:Shift\\+)?(?:Left|Right|Shift)-Click to[A-Z].*)$");

	// Structured rows need their marker and its original style even when a dictionary
	// value only contains the prose. Do not generalize this to player names or song titles.
	static String tooltipLabel(String raw) {
		if (raw.length() <= 200 && raw.contains("-Click to")) {
			Matcher action = JOINED_ACTION.matcher(raw);
			if (action.matches()) {
				String hint = Lang.patternTranslate(action.group(1));
				if (hint != null && !hint.equals(action.group(1))) return raw.substring(0, action.start(1)) + hint;
			}
		}
		if (raw.length() < 3 || raw.length() > 200 || raw.charAt(1) != ' '
				|| "•✕→".indexOf(raw.charAt(0)) < 0) return null;
		if (raw.startsWith("• ") && !(raw.endsWith(" first") || raw.endsWith(" (Default)") || raw.endsWith(" (ascending)")
				|| raw.endsWith(" (descending)"))) return null;
		String zh = Lang.dictionaryExact(raw);
		if (zh == null) return null;
		return zh.startsWith(raw.substring(0, 1)) ? zh : raw.substring(0, 2) + zh;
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
		if (key.startsWith("You have ")) {
			Matcher balance = BALANCE.matcher(key);
			if (balance.matches()) return "你有 " + balance.group(1) + " " + balance.group(2);
		}
		if (key.startsWith("Next Reset: ")) {
			Matcher reset = RESET.matcher(key);
			if (reset.matches()) {
				boolean hours = reset.group(2).startsWith("hour");
				if (hours != reset.group(4).startsWith("minute")) return null;
				return "下次重置：" + reset.group(1) + (hours ? "小时" : "分钟")
					+ reset.group(3) + (hours ? "分钟" : "秒");
			}
		}
		if (key.endsWith(" cm") && MEASUREMENTS.matcher(key).matches()) return key.replace(" cm", " 厘米");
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
	private static Map<String, List<Wrap>> wrapIndex(Wrap... phrases) {
		var index = new TreeMap<String, List<Wrap>>(String.CASE_INSENSITIVE_ORDER);
		for (Wrap w : phrases) index.computeIfAbsent(w.en[0], k -> new ArrayList<>()).add(w);
		// Complete paragraphs must win over shorter descriptions with the same opening.
		for (var rows : index.values()) rows.sort((a, b) -> Integer.compare(b.en.length, a.en.length));
		return index;
	}

	private static final Map<String, List<Wrap>> WRAPS = wrapIndex(
		new Wrap("Heavenly melodies once played with the|strum of this elegant instrument. It seemed,|for the time, the Aether was truly serene.",
			"这件雅致的乐器曾奏响|天籁般的旋律。那时的天境，|仿佛真的一片安宁。"),
		new Wrap("Use on two blocks to|hang garland between them",
			"依次对两个方块使用，|即可在两者之间挂上花环。"),
		new Wrap("The Iguanos too are capable of crafting|such fine tapestry and weaponry! Their|spears are carefully crafted; A crocodile's|tooth carved into a spearhead, attached to|a stick wrapped with moss.|Impressive handicraft!",
			"鬣蜥人也能织出精美的挂毯，|打造精良的武器！他们制作长矛时|十分讲究，先把鳄鱼牙|雕成矛头，再绑到一根|缠着苔藓的木棍上。|真是好手艺！"),
		new Wrap("The delicate ceramic pottery found|throughout the ancient villages of the|Overworld held high value in the past.|Often crafted by the most skilled artisans|of the old days- they are highly sought|after for their beautiful simplicity.",
			"在主世界的古老村庄里，|随处可见这种精致的陶器。|它们当年可值钱了。|这些陶器大多出自当年的|能工巧匠之手，凭借简约之美|深受人们喜爱。"),
		new Wrap("The remnants of a ruined industrial|structure. Ash from the deltas|falls like snow over the ruins, produced|long ago from an ancient volcanic|eruption. Since then, the factories remain|silent.",
			"这里曾是一座工厂。|很久以前，一场火山喷发|留下的灰烬从三角洲飘来，|像雪一样落在废墟上。|从那以后，工厂便再也|没有响起过机器声。"),
		new Wrap("These old banners used to act as beacons|for travelers to signify safe shelters and|hideouts during dark times. Considering the|banner's tattered state, it can only|assumed the locations in question aren't|so secure anymore.",
			"在那段黑暗的岁月里，|这些旧旗帜曾为旅人指路，|标出安全的避难所和藏身处。|看着这些破烂的旗帜，|恐怕当年的那些地方|如今也不再安全了。"),
		new Wrap("These wooden stakes, commonly found in|the ruins of ancient villages, were used|as a defense against monsters spoken of|in archaic writings. Seemingly, the|stakes only kept these unseen horrors|at bay for so long.",
			"这些木桩常见于古老村庄的|废墟中，曾用来抵御|古籍中记载的怪物。|看来，这些木桩也只能|暂时挡住那些|看不见的威胁。"),
		new Wrap("explorers used blazing torches like|this to guide them through the dead|of night and the depths of the|Overworld. Now that torch is passed|down to you, use it to embark on|your own journey!",
			"探险者们曾用这样的烈焰火把|在漆黑的夜里照亮道路，|探索主世界的深处。|如今这支火把传到了你手中，|带上它，踏上|属于你自己的旅程吧！"),
		new Wrap("Stored within these long-abandoned|caskets are the resources harvested from|a great excavation held ages ago.|Whoever left them for you to discover,|did not do so intentionally...",
			"这些废弃已久的箱子里，|存放着很久以前一场|大规模挖掘的收获。|把东西留在这里的人，|可没打算让你找到它们……"),
		new Wrap("The Iguanos too are capable of crafting|such fine tapestry and weaponry! Their|spears are carefully crafted; A crocodile's|tooth carved into a spearhead, attached to|a stick wrapped with moss.",
			"鬣蜥人也能织出精美的挂毯，|打造精良的武器！他们制作长矛时|十分讲究，先把鳄鱼牙|雕成矛头，再绑到一根|缠着苔藓的木棍上。"),
		new Wrap("These fascinating pottery pieces, crafted by|the claws of lizard artificers- are used for|more than simple storage. Though essential|for carrying water, these sacred ceramics|contained the belongings of bygone brethren.",
			"蜥蜴工匠用利爪塑出了这些|精美的陶器。它们的用途|远不止储物。除了用来盛水，|这些神圣的陶器还曾装着|逝去同胞的遗物。"),
		new Wrap("This age-old form of currency was once|used by my people, but it became obsolete|when the villagers of the Overworld|discovered opulent green and red gems.|One man's trash is another man's treasure!",
			"我的族人曾用这种古老的货币。|后来，主世界的村民发现了|璀璨的绿色和红色宝石，|这种货币也就被淘汰了。|有人弃如敝屣，有人视若珍宝！"),
		new Wrap("This prestigious cup was drank from the|wealthiest of the Overworld- but some might|have never envisioned that their demise|would arrive from the sip of a poisoned|refreshment.",
			"主世界最富有的人曾用这只|名贵的杯子喝酒。|其中一些人或许从未想过，|一口被人下了毒的饮料|就会要了他们的命。"),
		new Wrap("Eventually, they became obsolete after|the invention of the sturdy and|efficient Iron minecart- developed by an|innovative miner.",
			"后来，一位富有创意的矿工|发明了铁矿车。|铁矿车既结实又高效，|这些木矿车也就被淘汰了。"),
		new Wrap("These age-old torches illuminate many|archaic structures throughout the|Overworld- even the ancient ruins you|found these from.",
			"这些古老的火把照亮了|主世界的许多古建筑，|也照亮了你发现它们的|那片远古遗迹。"),
		new Wrap("This age-old form of currency was once|used by my people, but it became obsolete|when the villagers of the Overworld|discovered opulent green and red gems.",
			"我的族人曾用这种古老的货币。|后来，主世界的村民发现了|璀璨的绿色和红色宝石，|这种货币也就被淘汰了。"),
		new Wrap("such fine tapestry and weaponry! Their|spears are carefully crafted; A crocodile's|tooth carved into a spearhead, attached to|a stick wrapped with moss.",
			"如此精美的挂毯和武器！|他们制作长矛时十分讲究，|把鳄鱼牙雕成矛头，|绑在缠着苔藓的木棍上。"),
		new Wrap("Miners of the old days used these rickety|wooden minecarts for transportation|through caves deep within the Overworld.",
			"过去，矿工们乘坐这些|摇摇晃晃的木矿车，|穿行于主世界深处的洞穴中。"),
		new Wrap("Obtain a rare Relic by slaying|Wraiths, Toxic Sporents, or The|Marauder",
			"击败幽魂、剧毒孢子兽或|以下首领，可获得稀有遗物：|Marauder"),
		new Wrap("Often crafted by the most skilled artisans|of the old days- they are highly sought|after for their beautiful simplicity.",
			"这些陶器大多出自当年的|能工巧匠之手，凭借简约之美|深受人们喜爱。"),
		new Wrap("Shift-click a player or use|/friend to add them as a|friend",
			"按住潜行键点击玩家，|或使用 /friend 命令|将其加为好友"),
		new Wrap("Soil is consumed when the|crop begins to grow, and is|only required once per harvest.",
			"作物开始生长时会消耗土壤，|每一轮种植|只需使用一次。"),
		new Wrap("Stored within these long-abandoned|caskets are the resources harvested from|a great excavation held ages ago.",
			"这些废弃已久的箱子里，|存放着很久以前一场|大规模挖掘的收获。"),
		new Wrap("The delicate ceramic pottery found|throughout the ancient villages of the|Overworld held high value in the past.",
			"在主世界的古老村庄里，|随处可见这种精致的陶器。|它们当年可值钱了。"),
		new Wrap("This means spending money on our|webstore will guarantee you to get|ranks as a bonus reward.",
			"也就是说，在我们的|网页商店消费，就会|额外获得 Rank 奖励。"),
		new Wrap("Timeworn furnishings that, surprisingly,|remain adequate, due to their ancient,|yet sufficient carpentry techniques.",
			"这些家具年头虽久，|用起来却还很趁手。|看来当年的木匠自有一套本事。"),
		new Wrap("Trade items with another player|by Shift-Clicking them or with|/trade",
			"按住潜行键点击其他玩家，|或输入以下命令与其交易：|/trade"),
		new Wrap("Turn gestures you unlocked back|into tokens, which you can trade|or redeem again",
			"将已解锁的动作还原为代币，|可用来交易，|也可以再次兑换"),
		new Wrap("Using soil will allow your|planter box to grow higher|star quality crops.",
			"在种植箱中加入土壤，|就能种出星级|更高的作物。"),
		new Wrap("Watering can be done with|buckets, watering cans and|even sprinklers.",
			"浇水时可以使用|水桶、浇水壶，|也可以用洒水器。"),
		new Wrap("/friend to add them as a|friend",
			"使用 /friend|加他们为好友"),
		new Wrap("Allows walking on water|by freezing it momentarily",
			"能让水面短暂结冰，|使你能在水上行走"),
		new Wrap("Click a token in your inventory|to place it, then redeem it",
			"点击背包中的代币放入此处，|然后兑换"),
		new Wrap("Dash forward when|performing jab attacks",
			"进行突刺攻击时|向前冲刺"),
		new Wrap("Everything Origin Realms has|to offer, one click away",
			"起源领域的一切，|一键直达"),
		new Wrap("Incomplete - Put together fragments in an|Archeology Table to complete this Artifact.",
			"尚未集齐。请在考古台|拼合碎片，还原这件神器。"),
		new Wrap("Insert Fragments to|restore into Artifacts",
			"放入碎片，|还原神器"),
		new Wrap("Makes ore drops automatically get|smelted from mined blocks",
			"挖掘矿石时，|掉落物会自动熔炼"),
		new Wrap("Pose limbs, equip armor|and paint in any color",
			"调整四肢姿势、穿戴盔甲，|还可以涂上任意颜色"),
		new Wrap("Purchased from Jacko's market|or looted through the world.",
			"可在 Jacko 的摊位购买，|也可在世界各地搜寻获得。"),
		new Wrap("Purchased from Jeckyl's|market stall at Origin Isles.",
			"可在起源群岛集市上|Jeckyl 的摊位购买。"),
		new Wrap("Read the rules of|Origin Realms",
			"阅读起源领域|服务器规则"),
		new Wrap("Redeem tokens for cosmetics|and finishes",
			"使用代币兑换|饰品和炫彩"),
		new Wrap("Set your Realm chat|to private or global",
			"将领域聊天设为|私密或全局"),
		new Wrap("Techniques that I used to practice back|in the day when I was alive!",
			"这些手艺，|我生前也常练习！"),
		new Wrap("Travel to the Open World using|/navigator",
			"使用以下命令前往开放世界：|/navigator"),
		new Wrap("Travel to your Aether|to reset it",
			"前往你的天境|进行重置"),
		new Wrap("Travel to your Nether|to reset it",
			"前往你的下界|进行重置"),
		new Wrap("View your profile|and stats",
			"查看个人资料|和统计数据"),
		new Wrap("Whoever left them for you to discover,|did not do so intentionally...",
			"把东西留在这里的人，|可没打算让你找到它们……"),
		new Wrap("Wraiths, Toxic Sporents, or The|Marauder",
			"幽魂、剧毒孢子兽或|Marauder"),
		new Wrap("a stick wrapped with moss.|Impressive handicraft!",
			"一根缠着苔藓的木棍。|真是好手艺！"),
		new Wrap("Travel to your Overworld|to reset it",
			"前往你的主世界|进行重置"),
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
			if (raw.isEmpty() || raw.length() > 320 || menuLabel(input.get(i))) continue;
			String zh = i == 0 && ItemNames.isLabel(first) && com.orqol.blocks.OrqolGate.isOriginRealms()
				? ItemNames.title(id, first) : null;
			if (zh == null && i == 0 && id.startsWith("minecraft:") && id.substring(10).equals(header.replace(' ', '_'))) {
				zh = Lang.vanillaName(first);
			}
			if (ranks && !OriginalLabels.keep(raw) && OriginalLabels.keep("• " + raw)) {
				if (out == null) out = new ArrayList<>(input);
				out.set(i, preserveLabel(input.get(i)));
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
			for (Wrap w : WRAPS.getOrDefault(raw, List.of())) {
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

