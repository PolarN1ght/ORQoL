package com.orqol;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Guards the two failure modes that already hit the shipped build: a duplicated key in the bundled
 * dictionary (Gson's map adapter throws and the whole dictionary silently becomes empty) and a
 * single-word key leaking into an unrelated sentence.
 */
public final class LangSelfTest {
	private static int checks;

	public static void main(String[] args) throws Exception {
		InputStream in = LangSelfTest.class.getResourceAsStream("/assets/orqol/lang/zh_overrides.json");
		require(in != null, "bundled dictionary resource is missing from the jar");
		String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);

		Map<String, String> dictionary = Lang.parseDictionary(text);
		require(dictionary.size() > 150, "dictionary too small: " + dictionary.size());
		System.out.println("dictionary entries: " + dictionary.size());

		// duplicates must be tolerated, last one wins, no exception
		Map<String, String> duplicate = Lang.parseDictionary("{\"A\":\"甲\",\"A\":\"乙\"}");
		require("乙".equals(duplicate.get("A")), "duplicate key handling broke: " + duplicate);

		Lang.useDictionary(dictionary);
		require(Lang.isNamespaceId("  OR:items/foo-a.2_3  ") && !Lang.isNamespaceId("a:")
			&& !Lang.isNamespaceId("a:b:c") && !Lang.isNamespaceId("提示: 物品")
			&& !Lang.isNamespaceId(null), "namespace guard");
		require(Lang.hasOrBitVariant("0R-biT") && Lang.hasOrBitVariant("OR.一位")
			&& Lang.hasOrBitVariant("_位") && !Lang.hasOrBitVariant("OR-bitten")
			&& !Lang.hasOrBitVariant(null), "OR-Bit guard");

		// 原版物品不翻译：游戏本身就有官方中文，词典里不该有这些名字。
		require(dictionary.get("Cobblestone") == null && dictionary.get("Acacia Slab") == null
			&& dictionary.get("Arrow of Poison") == null,
			"vanilla item names must not be in the dictionary");

		require("创始人喷泉".equals(Lang.translateText("Founders Fountain")), "exact zone name");
		// Origin Realms 的 Punch 提示是左键，不能因为旧译稿把它写成右键。
		require("左键重掷（剩余 1 次）".equals(Lang.translateText("Punch to re-roll (1 Remaining)")),
			"Punch reroll one must be left click");
		require("左键重掷（剩余 2 次）".equals(Lang.translateText("Punch to re-roll (2 Remaining)")),
			"Punch reroll two must be left click");
		require("再次左键以确认重掷".equals(Lang.translateText("Punch again to confirm re-roll")),
			"Punch reroll confirmation must be left click");
		require("左键打开目录".equals(Lang.translateText("Punch to open Catalogue")),
			"Punch catalogue must be left click");
		require("音乐宝箱".equals(Lang.translateText("Music Crate")), "crate title should translate");
		// 容器标题的掩码重绘先查纯词库（translateExactWhole → exactLine → dict），
		// 词条一丢标题就只剩英文，所以在这里把宝箱界面这三条锁死。
		require("音乐宝箱".equals(Lang.dictionaryExact("Music Crate")), "crate title dictionary entry");
		require("炫彩几率".equals(Lang.dictionaryExact("Finish Chance")), "finish chance dictionary entry");
		require("此宝箱中的每件饰品都有 0.55% 的概率自带炫彩！".equals(Lang.dictionaryExact(
			"Each cosmetic from this crate has a 0.55% chance to come with a finish!")),
			"finish chance sentence dictionary entry");
		// 家具（汤锅等）界面用的是另一句措辞，词条缺了就会退回半句中文，所以单独锁一条。
		require("每次购买都有 0.55% 的概率自带炫彩！".equals(Lang.dictionaryExact(
			"Each purchase has a 0.55% chance to come with a finish!")),
			"purchase finish sentence dictionary entry");
		// 概率会随宝箱/家具变化（0.55% / 1.25%…），# 数字模板必须能泛化命中。
		require("每次购买都有 1.25% 的概率自带炫彩！".equals(Lang.dictionaryTemplate(
			"Each purchase has a 1.25% chance to come with a finish!")),
			"purchase finish sentence template");
		require("此宝箱中的每件饰品都有 2.5% 的概率自带炫彩！".equals(Lang.dictionaryTemplate(
			"Each cosmetic from this crate has a 2.5% chance to come with a finish!")),
			"crate finish sentence template");
		// 礼包（bundle）是第三套措辞：概率档位随购买数量变化，另有「买够 3 份提升几率」的说明。
		require("此礼包中的每件饰品都有 4% 概率自带炫彩！".equals(Lang.dictionaryExact(
			"Each cosmetic in this bundle has a 4% chance to come with a finish!")),
			"bundle finish sentence dictionary entry");
		require("此礼包中的每件饰品都有 6% 概率自带炫彩！".equals(Lang.dictionaryTemplate(
			"Each cosmetic in this bundle has a 6% chance to come with a finish!")),
			"bundle finish sentence template");
		require("一次购买至少 3 份此礼包，获得炫彩的几率从 2% 提升至 4%。".equals(Lang.dictionaryExact(
			"Buy 3x or more of this bundle to increase your finish chance from 2% to 4%")),
			"bundle upgrade sentence dictionary entry");
		require("一次购买至少 5 份此礼包，获得炫彩的几率从 4% 提升至 8%。".equals(Lang.dictionaryTemplate(
			"Buy 5x or more of this bundle to increase your finish chance from 4% to 8%")),
			"bundle upgrade sentence template");
		require("采矿宝箱".equals(Lang.translateText("Mining Crate")), "exact crate name");
		require("钓竿之书".equals(Lang.translateText("Book of Fishing Rods")), "whole line beats word");

		// single word keys only replace a complete string: a sentence containing "Petrify" must
		// stay untouched, while the standalone word translates
		// （不用原版物品名做样本：按用户要求原版物品不翻译，词典里不会有 Cobblestone 这类条目）
		require("some Petrify here".equals(Lang.translateText("some Petrify here")),
			"single word leaked into a sentence");
		require("石化".equals(Lang.translateText("Petrify")), "standalone single word should translate");

		// only complete lines are translated: a phrase inside a longer sentence stays untouched
		require("前往 Origin Isles 吧".equals(Lang.translateText("前往 Origin Isles 吧")),
			"partial sentence must not be translated");

		langSequenceHintKeepsColours();
				langSequenceCoversEveryTooltipEntry();
		langSequenceHintEntriesKeepBothColours();
		langEditRubiesUsesClickActionPattern();
		langStoreNormalisesAndFillsTemplates();
		langSequenceKeepsRightClickRight();
		langEnchantLevelsStayRoman();
		langRejectsConnectorFragments();
		langJoinsWrappedDescriptionLines();
		langKeepsFishingCatchesApart();
		langNumericLinesTranslate();
		langLinesJoinWrappedSentence();
		langLinesPreferWholeSentenceEntry();
		langLinesPreferSpacedSentenceEntry();
		langLinesJoinCapitalisedContinuation();
		langLinesJoinOpenWordContinuation();
		langLinesJoinLinesBuiltFromSiblings();
		langLinesKeepTranslationKeyLinesApart();
		langLinesLeaveNameAndUpperCaseLines();
		langLinesKeepUntranslatedTail();
		langTranslatesLineBuiltFromSiblings();
		langTranslatesLineWithTranslationKey();
		langToleratesInvisibleSpaces();
		langJoinsWrappedRuneDescription();
		langPutsConditionLineFirst();
		langRejectsOversizedTooltipGlyphs();
		langTranslatesDecoratedAchievementName();
		langTranslatesRewardTail();
		langRewardLineWithoutGlyphTerminates();
		langKeepsCosmeticNamesInTooltips();
		langKeepsPaintingAuthors();
		langKeepsTruncatedNames();
		langKeepsEnchantCandidates();
		langTranslatesCatalogHeaderTail();
		langTranslatesFilterSegments();
		langTranslatesPriceLabel();
		langTranslatesStateTail();
		langTranslatesDurationLabels();
		langKeepsTitleOffItsDescription();
		langDrawnTextKeepsStructureAndStyle();
		langDrawnLeavesCustomContentsAlone();
		langKeepsListRowsApart();
		langDoesNotGlueIndependentRows();
		langDrawnKeepsSpriteGlyphsInTheirFont();
		langLeavesFontArtAlone();
		langFixesFontOnAlreadyTranslatedLines();
				langKeepsDialogueAvatar();
		langKeepsDialogueAvatarFromSentenceEntry();
		langKeepsDialogueAvatarInRealShape();
		langWrapsDialogueRowsWithAvatar();
		langKeepsDialogueGlyphFont();
		langTranslatesRealDialogueBlock();
		langResolvesLocalizedDialogueName();
		langTranslatesZeroRBitBlock();
		langTranslatesHologramStockLeft();
		langKeepsPerNodeStyles();
		langKeepsChildColourOnSingleNodeRows();
		langLeavesFontArtFontAlone();
		langHasCompactHudFont();
		langNormalisesEnchantColours();
		langPaintsEnchantRowsOnTheDrawSeam();
		langForcesEnchantColourArgument();
		langRecoloursPreBuiltSequences();

		System.out.println("all " + checks + " language checks passed");
	}

	/** Two lines the server wrapped must come out as one line of Chinese. */
	private static void langLinesJoinWrappedSentence() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Jump twice to take", "二段跳以");
		dictionary.put("flight in Realms", "领域内飞行");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> lines = List.of(Component.literal("Jump twice to take"),
			Component.literal("flight in Realms"));
		List<Component> out = Lang.translateLines(lines);
		require(out.size() == 1, "wrapped sentence should be one line, got " + out.size());
		require("二段跳以领域内飞行".equals(out.get(0).getString()),
			"wrapped sentence translation: " + out.get(0).getString());
	}

	/** A dictionary entry for the whole concatenation wins over joining the parts. */
	private static void langLinesPreferWholeSentenceEntry() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Jump twice to take", "二段跳以");
		dictionary.put("flight in Realms", "领域内飞行");
		dictionary.put("Jump twice to takeflight in Realms", "二段跳即可在领域内飞行");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(Component.literal("Jump twice to take"),
			Component.literal("flight in Realms")));
		require(out.size() == 1, "whole sentence entry should merge into one line");
		require("二段跳即可在领域内飞行".equals(out.get(0).getString()),
			"whole sentence wording must win: " + out.get(0).getString());
	}

	/**
	 * The server wraps on word boundaries and capitalises the next line, so the sentence only exists in
	 * the spaced spelling ("Jump twice to take" + "Flight in Realms").
	 */
	private static void langLinesPreferSpacedSentenceEntry() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Jump twice to take", "连跳两次即可");
		dictionary.put("Flight in Realms", "领域内飞行");
		dictionary.put("Jump twice to take flight in Realms", "连跳两次即可在领域内飞行");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(Component.literal("Jump twice to take"),
			Component.literal("Flight in Realms")));
		require(out.size() == 1, "spaced whole sentence should merge into one line, got " + out.size());
		require("连跳两次即可在领域内飞行".equals(out.get(0).getString()),
			"spaced whole sentence wording: " + out.get(0).getString());
	}

	/** Without a whole sentence entry a capitalised continuation is still glued onto an open fragment. */
	private static void langLinesJoinCapitalisedContinuation() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Jump twice to take", "连跳两次即可");
		dictionary.put("Flight in Realms", "在领域内飞行");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(Component.literal("Jump twice to take"),
			Component.literal("Flight in Realms")));
		require(out.size() == 1, "capitalised continuation should merge, got " + out.size());
		require("连跳两次即可在领域内飞行".equals(out.get(0).getString()),
			"merged capitalised continuation: " + out.get(0).getString());
	}

	/** Bamboo staff lore: "Jab enemies at range and" + "vault with momentum" is one sentence. */
	private static void langLinesJoinOpenWordContinuation() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Jab enemies at range and", "远距离刺击敌人，并");
		dictionary.put("vault with momentum", "带惯性撑杆跳跃");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> lines = List.of(Component.literal("Bamboo Staff"),
			Component.literal("Jab enemies at range and"), Component.literal("vault with momentum"));
		List<Component> out = Lang.translateLines(lines);
		require(out.size() == 2, "open word continuation should merge, got " + out.size());
		require("远距离刺击敌人，并带惯性撑杆跳跃".equals(out.get(1).getString()),
			"merged open word sentence: " + out.get(1).getString());
	}

	/**
	 * The real 26.3 shape: a tooltip line is a text node plus literal siblings ("Jab enemies at range
	 * and" arrives as Text + LiteralContents). Those lines still have to be joinable.
	 */
	private static void langLinesJoinLinesBuiltFromSiblings() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Jab enemies at range and", "远距离刺击敌人，并");
		dictionary.put("vault with momentum", "带惯性撑杆跳跃");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component first = Component.empty().append(Component.literal("Jab enemies at range and"));
		Component second = Component.empty().append(Component.literal("vault with momentum"));
		List<Component> out = Lang.translateLines(List.of(first, second));
		require(out.size() == 1, "sibling built lines should merge, got " + out.size());
		require("远距离刺击敌人，并带惯性撑杆跳跃".equals(out.get(0).getString()),
			"merged sibling built sentence: " + out.get(0).getString());
	}

	/** A line that renders through a translation key must never be glued onto its neighbour. */
	private static void langLinesKeepTranslationKeyLinesApart() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Damage", "伤害");
		dictionary.put("and speed", "和速度");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component keyLine = Component.empty().append(Component.translatable("attribute.name.attack_damage"));
		List<Component> out = Lang.translateLines(List.of(
			Component.literal("Damage"), keyLine));
		require(out.size() == 2, "translation key line must stay separate, got " + out.size());
	}

	/** Item name plus a capitalised lore line must never be glued together. */
	private static void langLinesLeaveNameAndUpperCaseLines() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Legendary Axe", "传说之斧");
		dictionary.put("Increases damage dealt", "增加造成的伤害");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(Component.literal("Legendary Axe"),
			Component.literal("Increases damage dealt")));
		require(out.size() == 2, "name and lore must stay separate, got " + out.size());
		require("传说之斧".equals(out.get(0).getString()), "item name translation");
	}

	/** A tail that has no translation must not be glued to a translated head. */
	private static void langLinesKeepUntranslatedTail() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Jump twice to take", "二段跳以");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(Component.literal("Jump twice to take"),
			Component.literal("flight in Realms")));
		require(out.size() == 2, "untranslated tail must stay on its own line, got " + out.size());
		require("二段跳以".equals(out.get(0).getString()), "translated head kept");
	}

	/**
	 * Enchant lines such as "+ Efficiency V" can be assembled from several nodes ("+ ", name, level).
	 * The whole line has to match, otherwise it stays English while its siblings are translated.
	 */
	private static void langTranslatesLineBuiltFromSiblings() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("+ Efficiency V", "+ 效率 V");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component line = Component.literal("+ ").append(Component.literal("Efficiency "))
			.append(Component.literal("V"));
		Component out = Lang.translate(line);
		require("+ 效率 V".equals(out.getString()), "sibling built line: " + out.getString());
	}

	/** A line whose parts come from translation keys must also be replaceable as a whole. */
	private static void langTranslatesLineWithTranslationKey() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Efficiency V", "效率 V");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component line = Component.literal("")
			.append(Component.translatable("enchantment.minecraft.efficiency"))
			.append(Component.literal(" V"));
		// The test JVM has no language file for the enchantment key, so the resolved text is unknown;
		// the line must not be lost and must still render the original when nothing matches.
		Component out = Lang.translate(line);
		require(out != null && !out.getString().isEmpty(), "translatable line must survive translation");
	}

	/**
	 * Achievement names arrive decorated with a private use icon glyph ("Green Thumb \ue003"). The icon has
	 * to survive, and the name has to be found anyway - that mismatch kept whole classes of achievement
	 * names in English.
	 */
	private static void langTranslatesDecoratedAchievementName() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Green Thumb", "园艺高手");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		require("园艺高手 \ue003".equals(Lang.translateDecorated("Green Thumb \ue003")),
			"decorated name: " + Lang.translateDecorated("Green Thumb \ue003"));
		require("\ue006 园艺高手".equals(Lang.translateDecorated("\ue006 Green Thumb")),
			"leading icon kept: " + Lang.translateDecorated("\ue006 Green Thumb"));
	}

	/**
	 * The catalog's tab header is one glyph run plus the label ("<panel glyphs>Building Blocks").
	 * The label is translated, the glyph run is not touched.
	 */
	private static void langTranslatesCatalogHeaderTail() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Building Blocks", "建筑方块");
		dictionary.put("Channeling Rod", "引雷杖");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		// 目录页一整块面板（面板、页签、滚动按钮、分类标题）是**一条**字符序列，服务端用
		// U+E001..U+E021 这些空格微调字形按英文字宽把后面的字形拉到位置。标题一旦换成中文字体：
		// 步进不同 -> 标题后的 \ue021\ue008\ue009 整体漂移；ascent 不同 -> 标题被抬高压到页签上。
		// 所以这类"字形画 + 文字"的行现在整行原样返回，与关掉汉化时逐像素一致。
		String header = "\uffd0\ue000\ue001\ue022\ue025\ue002\ue003\ue00c\ue00d\ue010\ue00e\ue00f\ue011\ue020Building Blocks";
		require(header.equals(Lang.translateDecorated(header)),
			"catalog header must stay verbatim: " + Lang.translateDecorated(header));
		String recipes = "\uffd0\ue030\ue001\ue006\ue007\ue012\ue00e\ue00f\ue013\ue020Recipes: Channeling Rod";
		require(recipes.equals(Lang.translateDecorated(recipes)),
			"catalog recipes label must stay verbatim: " + Lang.translateDecorated(recipes));
		// a picture with no dictionary word in it stays exactly as sent
		String picture = "\uffd0\ue000\ue001\ue00c\ue00dBogus Label";
		require(picture.equals(Lang.translateDecorated(picture)),
			"unknown header tail left alone: " + Lang.translateDecorated(picture));

		// 整行不动之后，U+FFD0 仍然和字形段一起留在原字体里。
		Component built = Lang.cjkComponent(Lang.translateDecorated(header));
		require(built.getSiblings().get(0).getString().startsWith("\uffd0"),
			"U+FFD0 must stay with the sprite run, got \""
				+ built.getSiblings().get(0).getString().replace("\uffd0", "<FFD0>") + "\"");
		require(new net.minecraft.network.chat.FontDescription.Resource(
				net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft", "default"))
				.equals(built.getSiblings().get(0).getStyle().getFont()),
			"the sprite run must keep the vanilla font, got "
				+ built.getSiblings().get(0).getStyle().getFont());
	}

	/** A description line ends with "&bull; Rewards: 200<icon> 50<icon>"; the tail has to stay readable. */
	private static void langTranslatesRewardTail() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Obtain a full set of Diamond Armor", "获得一整套钻石盔甲");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		String line = "Obtain a full set of Diamond Armor • Rewards: 200\ue000 50\ue001";
		// 奖励行按用户要求整行保持英文原样（贴近服务器原版，图标不离开原字体上下文）。
		require(line.equals(Lang.translateDecorated(line)),
			"reward line must stay verbatim: " + Lang.translateDecorated(line));
	}

	/**
	 * 回归 0.3.7 卡死：奖励行的图标是普通 Unicode（♥ ◉ 🔶），不是私有区字形。这种行既不该被
	 * 翻译，也绝不能让行表重建空转——旧代码在这里 end == index，index 永不前进，界面直接死住。
	 */
	private static void langRewardLineWithoutGlyphTerminates() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Obtain a full set of Diamond Armor", "获得一整套钻石盔甲");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		String reward = "• Rewards: 200 \u2665 50 \u25c9 1 \ud83d\udd36";
		List<Component> lines = List.of(Component.literal("Obtain a full set of Diamond Armor"),
			Component.literal(reward));
		List<Component> out = Lang.translateLines(lines);
		require(out.size() == 2, "reward list keeps both lines, got " + out.size());
		require("获得一整套钻石盔甲".equals(out.get(0).getString()),
			"description line translated: " + out.get(0).getString());
		require(reward.equals(out.get(1).getString()),
			"reward line verbatim: " + out.get(1).getString());
	}

	/**
	 * 装扮/宠物名这类专有名词只在物品 tooltip 里翻：它们单独出现时和玩家名长得一样，
	 * 走通用路径会把领域玩家列表、聊天、名牌里的玩家名也翻掉。
	 */
	private static void langKeepsCosmeticNamesInTooltips() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Charlotte", "夏洛特");
		dictionary.put("Ender Pearl", "末影珍珠");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		require("Charlotte".equals(Lang.translateDecorated("Charlotte")),
			"cosmetic name must stay English outside tooltips: " + Lang.translateDecorated("Charlotte"));
		// 普通条目不受影响，照样在通用路径翻译
		require("末影珍珠".equals(Lang.translateDecorated("Ender Pearl")),
			"ordinary entry still translates: " + Lang.translateDecorated("Ender Pearl"));

		List<Component> out = Lang.translateLines(List.of(Component.literal("Charlotte")));
		require("夏洛特".equals(out.get(0).getString()),
			"cosmetic name translated inside a tooltip: " + out.get(0).getString());
		// 出 tooltip 之后立刻恢复：同一线程后续的绘制不能再命中
		require("Charlotte".equals(Lang.translateDecorated("Charlotte")),
			"tooltip context must not leak: " + Lang.translateDecorated("Charlotte"));
	}

	/**
	 * 带作者名字的画作（"Starry Night by NessieOfTheLoch"）整行保持英文：作者名不译，
	 * 把画名单独换成中文会让这一行变成中英混排，和服务器原版差别太大。
	 */
	private static void langKeepsPaintingAuthors() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Starry Night", "星月夜");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		for (String line : new String[] {
				"Starry Night by NessieOfTheLoch",
				"Starry Nightby NessieOfTheLoch",
				"The Ender Dragon by IMreeR",
				"The Outsider by feadhit" }) {
			require(line.equals(Lang.translateDecorated(line)),
				"painting with author must stay English: " + Lang.translateDecorated(line));
		}
	}

	/**
	 * 附魔台货架上的候选附魔书：名字保持服务器原样（货架标签与实际发放对不上，翻了会误导），
	 * tooltip 里其余行（花费、经验）照常翻译。
	 */
	private static void langKeepsEnchantCandidates() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Looting", "抢夺");
		dictionary.put("Cost: 3 Lapis Lazuli", "花费：3颗青金石");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> offer = Lang.translateLines(List.of(
			Component.literal("Looting"),
			Component.literal("???"),
			Component.literal("???"),
			Component.literal("Cost: 3 Lapis Lazuli")));
		String candidate = offer.get(0).getString();
		require("Looting".equals(candidate),
			"enchant candidate name must stay verbatim: " + candidate);
		require("Looting".equals(Lang.translateDrawnString(candidate)),
			"the draw seam must not translate the candidate name again: "
				+ Lang.translateDrawnString(candidate));
		// \u63a5\u7f1d\u4f1a\u518d\u67e5\u4e00\u6b21\u8bcd\u5178\uff0c\u8fd9\u884c\u5fc5\u987b\u4e5f\u67e5\u4e0d\u5230
		require("花费：3颗青金石".equals(offer.get(offer.size() - 1).getString()),
			"cost line still translates: " + offer.get(offer.size() - 1).getString());

		// 普通 tooltip（没有 ??? 行）不受影响
		List<Component> normal = Lang.translateLines(List.of(Component.literal("Looting")));
		require("抢夺".equals(normal.get(0).getString()),
			"ordinary tooltip still translates: " + normal.get(0).getString());
	}

	/**
	 * 服务器截断长名字时会在末尾接一个 "..."（附魔台候选词条："Sharpnes..."）。这种行只剩半个词，
	 * 翻出来会让玩家以为买到的就是这个附魔，实际拿到的是另一个，所以整行保持原文。
	 */
	private static void langKeepsTruncatedNames() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Sharpness", "锋利");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> truncated = Lang.translateLines(
			List.of(Component.literal("Sharpnes"), Component.literal("...")));
		String joined = truncated.get(0).getString() + truncated.get(1).getString();
		require("Sharpnes...".equals(joined),
			"truncated name must stay verbatim: " + joined);

		List<Component> full = Lang.translateLines(List.of(Component.literal("Sharpness")));
		require("锋利".equals(full.get(0).getString()),
			"full name still translates: " + full.get(0).getString());
	}

	/** Auction filter labels combine words freely ("• All • Blocks"); each segment is translated. */
	private static void langTranslatesFilterSegments() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("All", "全部");
		dictionary.put("Blocks", "方块");
		dictionary.put("Completed", "已完成");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		require("ꑞ • 全部 • 方块".equals(Lang.translateDecorated("ꑞ • All • Blocks")),
			"filter segments: " + Lang.translateDecorated("ꑞ • All • Blocks"));
		// one unknown segment means the whole label is left alone, instead of half translated
		require("• All • Mystery".equals(Lang.translateDecorated("• All • Mystery")),
			"unknown segment: " + Lang.translateDecorated("• All • Mystery"));
	}

	/** Auction rows carry numbers and a currency glyph: "Price: 1,000 ꢦ". */
	private static void langTranslatesPriceLabel() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Dummy", "占位");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		require("价格：1,000 ꢦ".equals(Lang.translateDecorated("Price: 1,000 ꢦ")),
			"price label: " + Lang.translateDecorated("Price: 1,000 ꢦ"));
		require("剩余时间：16 小时".equals(Lang.translateDecorated("Time left: 16 hours")),
			"time left: " + Lang.translateDecorated("Time left: 16 hours"));
	}

	/** Achievement rows end with "&bull; Completed: 1 year and 2 months ago"; the tail is translated too. */
	private static void langTranslatesStateTail() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Achieve a 15 Day Streak by completing the tasks that Badger gives you",
			"连续 15 天完成 Badger 交给你的任务");
		dictionary.put("Completed", "已完成");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		String line = "ꑞ Achieve a 15 Day Streak by completing the tasks that Badger gives you"
			+ " • Completed: 1 year and 2 months ago";
		require(("ꑞ 连续 15 天完成 Badger 交给你的任务 • 已完成：1 年 2 个月前")
			.equals(Lang.translateDecorated(line)),
			"state tail: " + Lang.translateDecorated(line));
	}

	/**
	 * 带时长的标签行：拍卖行的 "Time left:"、领域面板的 "Next Reset:"、创建时间的 "Created: … ago"。
	 * 时长是动态的，词库里不可能有条目，必须由标签前缀换算。
	 */
	private static void langTranslatesDurationLabels() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		require("下次重置：11 小时 32 分钟".equals(
				Lang.translateDecorated("Next Reset: 11 hours and 32 minutes")),
			"next reset: " + Lang.translateDecorated("Next Reset: 11 hours and 32 minutes"));
		require("创建于：4 年 11 个月前".equals(
				Lang.translateDecorated("Created: 4 years and 11 months ago")),
			"created ago: " + Lang.translateDecorated("Created: 4 years and 11 months ago"));
		require("剩余时间：3 小时 59 分钟".equals(
				Lang.translateDecorated("Time left: 3 hours and 59 minutes")),
			"time left: " + Lang.translateDecorated("Time left: 3 hours and 59 minutes"));
	}

	/**
	 * An achievement title is not part of its description: "来硬的" ends on 的, which must not be read as
	 * an open clause, otherwise the title gets glued onto the sentence below it.
	 */
	private static void langKeepsTitleOffItsDescription() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Acquire Hardware", "来硬的");
		dictionary.put("Smelt Raw Iron in a furnace to obtain an Iron Ingot", "在熔炉中冶炼粗铁以获得铁锭");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(
			Component.literal("Acquire Hardware"),
			Component.literal("Smelt Raw Iron in a furnace to obtain an Iron Ingot")));
		require(out.size() == 2, "title must stay separate, got " + out.size());
		require("来硬的".equals(out.get(0).getString()), "title translation: " + out.get(0).getString());
	}

	/**
	 * Translating a line that is about to be drawn has to keep the component tree and its styles: the GUI
	 * resolves hover, click and the selected-filter highlight through the component path.
	 */
	private static void langDrawnTextKeepsStructureAndStyle() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Show items", "显示物品");
		dictionary.put("Sort by", "排序");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component original = Component.literal("Show items")
			.withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFAA00));
		Component withSibling = original.copy().append(Component.literal("Sort by"));
		Component out = Lang.translateDrawn(withSibling);

		require("显示物品排序".equals(out.getString()), "drawn text: " + out.getString());
		require(out.getSiblings().size() == 1, "sibling must survive, got " + out.getSiblings().size());
		require(out.getStyle().getColor() != null && out.getStyle().getColor().getValue() == 0xFFAA00,
			"colour must survive");
		require(out.getStyle().getFont() != null
				&& out.getStyle().getFont().toString().contains("orqol"),
			"Chinese must switch to the CJK font (the server's default font has no CJK), got "
				+ out.getStyle().getFont());
	}

	/**
	 * The server draws its own interface with nodes whose contents are not plain text (glyph sheets,
	 * sprites, translation keys). Those must be handed back untouched - replacing them wiped the whole
	 * interface out.
	 */
	private static void langDrawnLeavesCustomContentsAlone() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Show items", "显示物品");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component key = Component.translatable("gui.ok");
		require(Lang.translateDrawn(key) == key, "translation key node must be untouched");

		Component unchanged = Component.literal("nothing to translate here");
		require(Lang.translateDrawn(unchanged) == unchanged, "unchanged node must be returned as is");

		Component mixed = Component.literal("Show items").append(Component.translatable("gui.ok"));
		Component out = Lang.translateDrawn(mixed);
		require(out.getSiblings().size() == 1, "custom sibling must be kept");
		require(out.getSiblings().get(0).getContents() instanceof
			net.minecraft.network.chat.contents.TranslatableContents, "custom contents must survive");
	}

	/**
	 * Menu rows must never be joined: "• All" and "• Blocks" are two entries of a dropdown, and gluing them
	 * turns the list into two items per row and breaks the row the GUI highlights as current.
	 */
	private static void langKeepsListRowsApart() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("All", "全部");
		dictionary.put("Blocks", "方块");
		// a stale entry from an earlier harvest; it must not be usable for joining two rows
		dictionary.put("• All • Blocks", "• 全部 • 方块");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(
			Component.literal("Show items"),
			Component.literal("• All"),
			Component.literal("• Blocks")));
		require(out.size() == 3, "list rows must stay apart, got " + out.size());
		require("• 全部".equals(out.get(1).getString()), "row translation: " + out.get(1).getString());
		require("• 方块".equals(out.get(2).getString()), "row translation: " + out.get(2).getString());
	}

	/**
	 * The auction filter rows are a styled root wrapping a single child that carries the real colour:
	 * {@code {colour=aa00aa} -> {"• All", colour=ffffff}}. The row itself must keep that child colour -
	 * using the root repaints every row purple and the selected entry stops standing out.
	 */
	private static void langKeepsChildColourOnSingleNodeRows() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("• All", "• 全部");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component line = Component.empty()
			.withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xAA00AA).withItalic(true))
			.append(Component.literal("• All")
				.withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFFFF)));

		List<Component> out = Lang.translateLines(List.of(line));
		require(out.size() == 1, "one line in, one line out");
		Component translated = out.get(0);
		require("• 全部".equals(translated.getString()), "text: " + translated.getString());
		require(translated.getStyle().getColor() != null
				&& translated.getStyle().getColor().getValue() == 0xFFFFFF,
			"the row must keep the white of its own node, got "
				+ (translated.getStyle().getColor() == null ? "none"
					: Integer.toHexString(translated.getStyle().getColor().getValue())));
	}

	/**
	 * The navigator panel is drawn as "\uFFD0\uE000\uE001" with the pack's own font. U+FFD0 looks like a
	 * fullwidth character but is a sprite code, so it must not be treated as Chinese - doing that swapped
	 * the font, dropped the glyphs and pushed the menu out of its frame.
	 */
	private static void langLeavesFontArtFontAlone() {
		Lang.useDictionary(new java.util.LinkedHashMap<>());
		Lang.forceForTest();

		net.minecraft.network.chat.FontDescription panelFont =
			new net.minecraft.network.chat.FontDescription.Resource(
				net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft", "menus/navigator/home"));
		Component art = Component.literal("\uFFD0\uE000\uE001")
			.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(panelFont));
		require(Lang.translateDrawn(art) == art,
			"a sprite glyph line must not be rebuilt");
	}

	/**
	 * The same failure without the bullets: a stats grid ("Price" / "Seller") or a header
	 * ("Show items:") plus its rows are independent lines too, and a stale entry that glued them
	 * must not be able to merge them at draw time.
	 */
	private static void langDoesNotGlueIndependentRows() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Price", "价格");
		dictionary.put("Seller", "卖家");
		dictionary.put("Show items", "显示物品");
		// stale harvest noise: the concatenations of neighbouring rows
		dictionary.put("PriceSeller", "价格卖家");
		dictionary.put("Price Seller", "价格卖家");
		dictionary.put("Show itemsBudget", "显示物品预算");
		dictionary.put("Budget", "预算");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> stats = Lang.translateLines(List.of(
			Component.literal("Price"),
			Component.literal("Seller")));
		require(stats.size() == 2, "stats rows must stay apart, got " + stats.size());
		require("价格".equals(stats.get(0).getString()), "price: " + stats.get(0).getString());
		require("卖家".equals(stats.get(1).getString()), "seller: " + stats.get(1).getString());

		List<Component> header = Lang.translateLines(List.of(
			Component.literal("Show items:"),
			Component.literal("Budget")));
		require(header.size() == 2, "a header must not swallow the next line, got " + header.size());
		require("预算".equals(header.get(1).getString()), "header tail: " + header.get(1).getString());
	}

	/**
	 * Origin Realms draws its menus as font sprites: a button is a private use glyph whose glyph provider
	 * is a bitmap page shipped in the server pack. Switching such a line to our CJK font made the sprite
	 * unresolvable (the button drew as nothing), so the icons have to stay on the pack font while only
	 * the translated core switches.
	 */
	private static void langDrawnKeepsSpriteGlyphsInTheirFont() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Realm", "领域");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		net.minecraft.network.chat.FontDescription packFont =
			new net.minecraft.network.chat.FontDescription.Resource(
				net.minecraft.resources.Identifier.fromNamespaceAndPath("originrealms", "menus/navigator/home"));
		Component original = Component.literal("\uE000Realm")
			.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(packFont));

		Component out = Lang.translateDrawn(original);
		require("\uE000领域".equals(out.getString()), "sprite glyph must survive: " + out.getString());
		require(out.getSiblings().size() == 2, "icon and core must be separate nodes, got "
			+ out.getSiblings().size());
		require(packFont.equals(out.getSiblings().get(0).getStyle().getFont()),
			"the sprite glyph must keep the pack font, got "
				+ out.getSiblings().get(0).getStyle().getFont());
		require(out.getSiblings().get(1).getStyle().getFont() != null
				&& out.getSiblings().get(1).getStyle().getFont().toString().contains("orqol"),
			"the Chinese core must use the CJK font, got "
				+ out.getSiblings().get(1).getStyle().getFont());

		// nothing to translate: the very same instance comes back, style and all
		Component untouched = Component.literal("\uE000Open World")
			.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(packFont));
		require(Lang.translateDrawn(untouched) == untouched,
			"an untranslated line must not be rebuilt");
	}

	/**
	 * The server colours the selected filter entry white and the rest grey, with one node per run. A
	 * whole-line translation must keep those nodes: collapsing the line into one literal repaints every
	 * row in the line's root colour, which is exactly why the selection highlight disappeared.
	 */
	private static void langKeepsPerNodeStyles() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("• All", "• 全部");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		net.minecraft.network.chat.Style grey =
			net.minecraft.network.chat.Style.EMPTY.withColor(0xAAAAAA).withItalic(true);
		net.minecraft.network.chat.Style white =
			net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFFFF).withItalic(true);
		Component line = Component.empty()
			.append(Component.literal("• ").withStyle(grey))
			.append(Component.literal("All").withStyle(white));

		List<Component> out = Lang.translateLines(List.of(line));
		require(out.size() == 1, "one line in, one line out");
		Component translated = out.get(0);
		require("• 全部".equals(translated.getString()), "text: " + translated.getString());

		String labelColour = null;
		for (Component node : translated.getSiblings()) {
			if (node.getString().contains("全部") && node.getStyle().getColor() != null) {
				labelColour = Integer.toHexString(node.getStyle().getColor().getValue());
			}
		}
		require("ffffff".equals(labelColour),
			"the selected entry must stay white, got " + labelColour
				+ " (line text " + translated.getString() + ")");
	}

	private static void langFixesFontOnAlreadyTranslatedLines() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Unrelated", "无关");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		net.minecraft.network.chat.FontDescription packFont =
			new net.minecraft.network.chat.FontDescription.Resource(
				net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft", "boss_bar_1"));
		Component line = Component.literal("起源群岛")
			.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(packFont));

		Component out = Lang.translateDrawn(line);
		require("起源群岛".equals(out.getString()), "text must stay as it is: " + out.getString());
		require(out.getStyle().getFont() != null
				&& out.getStyle().getFont().toString().contains("orqol"),
			"the CJK font must be applied even without a text change, got "
				+ out.getStyle().getFont());
	}

	/**
	 * The server's menus are font art: a button is "\u0010\u0011", a 256 pixel bitmap page followed by a
	 * negative advance. Rewriting any part of such a line deletes the picture - that is the menu that
	 * went blank.
	 */
	private static void langLeavesFontArtAlone() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Realm", "领域");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component art = Component.literal("\u0010\u0011");
		require(Lang.translateDrawn(art) == art, "font art must be returned untouched");
		require("\u0010\u0011Realm".equals(Lang.translateDrawnString("\u0010\u0011Realm")),
			"a string carrying glyph codes must not be translated");
		// A String draw has no style of its own, so the original draw is cancelled and re-issued as a
		// Component styled with orqol:cjk (see GuiTextTranslateMixin). The string seam therefore has to
		// return the Chinese; the font handling is the mixin's job.
		require("领域".equals(Lang.translateDrawnString("Realm")),
			"the string seam must return the translation: " + Lang.translateDrawnString("Realm"));
		require(Lang.hasCjk("领域") && !Lang.hasCjk("Realm"),
			"hasCjk must tell the mixin which draw path to use");
		require(Lang.cjkStyle().getFont() != null
				&& Lang.cjkStyle().getFont().toString().contains("orqol"),
			"cjkStyle must point at the orqol CJK font, got " + Lang.cjkStyle().getFont());

		// a translated sibling must not drag the art node into a rebuild
		Component mixed = Component.literal("\u0010\u0011").append(Component.literal("Realm"));
		Component out = Lang.translateDrawn(mixed);
		require(out.getString().startsWith("\u0010\u0011"), "art must survive a sibling rewrite");
	}

	/**
	 * The compact HUD font has to ship with the jar: it is the only thing that can draw a Chinese zone
	 * name at something close to the pack's 8 pixel HUD size.
	 */
	private static void langHasCompactHudFont() throws Exception {
		InputStream json = LangSelfTest.class.getResourceAsStream("/assets/orqol/font/cjk_compact.json");
		require(json != null, "compact font definition missing from the jar");
		String text = new String(json.readAllBytes(), StandardCharsets.UTF_8);
		json.close();
		require(text.contains("cjk_compact.png"), "the atlas must be referenced: " + text.length());
		require(text.contains("\"height\": 10"), "the atlas must be 10 pixels tall");
		require(text.contains("unifont"), "unknown characters must fall back to unifont");
		// A bitmap provider's "file" is resolved against textures/: the json says orqol:font/x.png
		// while the resource itself lives in assets/orqol/textures/font/. Missing that directory
		// made the whole font fail to build, so the atlas is checked where the game will look.
		InputStream png = LangSelfTest.class
			.getResourceAsStream("/assets/orqol/textures/font/cjk_compact.png");
		require(png != null, "compact atlas png must be under assets/orqol/textures/font/");
		png.close();
	}

	/**
	 * The server colours enchantment lines its own way, so the same enchantment can be white on one
	 * weapon and orange on the next. Every "+ <enchantment>" line becomes orange and every free slot
	 * grey, whatever colour the server sent.
	 */
	private static void langNormalisesEnchantColours() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("+ Sharpness V", "+ 锋利 V");
		dictionary.put("+ Available Slot", "+ 可用槽位");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		net.minecraft.network.chat.Style white =
			net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFFFF);
		List<Component> out = Lang.translateLines(List.of(
			Component.literal("+ Sharpness V").withStyle(white),
			Component.literal("+ Available Slot").withStyle(white)));

		int enchant = out.get(0).getStyle().getColor() == null ? 0
			: out.get(0).getStyle().getColor().getValue();
		int free = out.get(1).getStyle().getColor() == null ? 0
			: out.get(1).getStyle().getColor().getValue();
		require("+ 锋利 V".equals(out.get(0).getString()), "text: " + out.get(0).getString());
		require(enchant == 0xFFAA00, "enchant lines must be orange, got "
			+ Integer.toHexString(enchant));
		require(free == 0xAAAAAA, "free slots must be grey, got " + Integer.toHexString(free));

		// a stat line ("+26 挖掘效率") must not be recoloured
		Component stat = Component.literal("+26 mining speed").withStyle(white);
		List<Component> stats = Lang.translateLines(List.of(stat));
		require(stats.get(0).getStyle().getColor() != null
				&& stats.get(0).getStyle().getColor().getValue() == 0xFFFFFF,
			"stat lines keep their colour");
	}

	/**
	 * Tooltips are drawn straight from their components, so a line that reaches the draw seam has to be
	 * painted there too - otherwise the same enchantment stays white while its neighbours are orange.
	 */
	private static void langPaintsEnchantRowsOnTheDrawSeam() {
		Lang.useDictionary(new java.util.LinkedHashMap<>());
		Lang.forceForTest();

		net.minecraft.network.chat.Style white =
			net.minecraft.network.chat.Style.EMPTY.withColor(0xFFFFFF);
		Component enchant = Lang.translateDrawn(Component.literal("+ Siphon I").withStyle(white));
		Component slot = Lang.translateDrawn(Component.literal("+ Available Slot").withStyle(white));

		int enchantColour = enchant.getStyle().getColor() == null ? 0
			: enchant.getStyle().getColor().getValue();
		int slotColour = slot.getStyle().getColor() == null ? 0 : slot.getStyle().getColor().getValue();
		require(enchantColour == 0xFFAA00, "an enchantment row must be orange at the draw seam, got "
			+ Integer.toHexString(enchantColour));
		require(slotColour == 0xAAAAAA, "a free slot must be grey at the draw seam, got "
			+ Integer.toHexString(slotColour));
		require("+ Siphon I".equals(enchant.getString()), "text must not change: " + enchant.getString());
	}

	/**
	 * Origin Realms draws the enchantment list as a fade: the drawn colour is what reaches the screen, so
	 * the last rows come out white or grey. The colour argument itself has to be replaced.
	 */
	private static void langForcesEnchantColourArgument() {
		int white = 0xFFFFFFFF;
		require(Lang.enchantColour("+ Siphon I", white) == 0xFFFFAA00,
			"an enchantment must be drawn orange, got "
				+ Integer.toHexString(Lang.enchantColour("+ Siphon I", white)));
		require(Lang.enchantColour("+ 可用槽位", white) == 0xFFAAAAAA,
			"a free slot must be drawn grey, got "
				+ Integer.toHexString(Lang.enchantColour("+ 可用槽位", white)));
		require(Lang.enchantColour("\uE000 + Sharpness V", white) == 0xFFFFAA00,
			"a leading sprite glyph must not stop the row from being coloured");
		require(Lang.enchantColour("+ Blossom Skin", white) == white,
			"a skin line keeps its colour");
		require(Lang.enchantColour("+26 mining speed", white) == white,
			"a stat line keeps its colour");
		require(Lang.enchantColour("+ Sharpness V", 0xFFA7AEBA) == 0xFFFFAA00,
			"the caller's alpha is kept");
		require(Lang.enchantColour("ordinary text", white) == white, "plain text is untouched");
	}

	/**
	 * A glyph keeps its own style, and a style colour wins over the colour argument of the draw call.
	 *
	 * <p>The tooltip lines the server builds itself carry their colour inside the sequenced styles, so
	 * replacing the colour argument left them unchanged on screen - the last row of a list kept the
	 * server's white. The sequence itself has to be rebuilt.
	 */
	private static void langRecoloursPreBuiltSequences() {
		Style white = Style.EMPTY.withColor(0xFFFFFF);
		FormattedCharSequence enchant = FormattedCharSequence.forward("+ Siphon I", white);
		FormattedCharSequence painted = Lang.paintSequence(enchant);
		require(painted != enchant, "an enchantment row must be rebuilt");
		require(0xFFAA00 == styleColour(painted), "an enchantment row must be orange, got "
			+ Integer.toHexString(styleColour(painted)));
		require("+ Siphon I".equals(Lang.sequenceText(painted)),
			"the text must not change: " + Lang.sequenceText(painted));

		FormattedCharSequence free = Lang.paintSequence(
			FormattedCharSequence.forward("+ 可用槽位", white));
		require(0xAAAAAA == styleColour(free), "a free slot must be grey, got "
			+ Integer.toHexString(styleColour(free)));

		FormattedCharSequence skin = FormattedCharSequence.forward("+ Blossom Skin", white);
		require(Lang.paintSequence(skin) == skin, "a skin line keeps its colour");

		FormattedCharSequence plain = FormattedCharSequence.forward("Attack Damage", white);
		require(Lang.paintSequence(plain) == plain, "plain text is untouched");
	}

	private static int styleColour(FormattedCharSequence sequence) {
		int[] colour = { -1 };
		sequence.accept((index, style, codePoint) -> {
			colour[0] = style.getColor() == null ? -1 : style.getColor().getValue();
			return false;
		});
		return colour[0];
	}

	/**
	 * A rune description is one sentence the server wraps into two lines, and both lines have entries
	 * of their own once they have been harvested. The whole sentence has to win.
	 */
	private static void langJoinsWrappedRuneDescription() throws Exception {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Protect your gear", "保护你的装备");
		dictionary.put("from breaking once!", "免于一次损坏！");
		dictionary.put("Protect your gear from breaking once!", "保护你的装备，使其免于一次损坏！");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(
			Component.literal("Protect your gear"),
			Component.literal("from breaking once!")));
		require(out.size() == 1, "the two wrapped lines must be joined, got " + describe(out));
		require("保护你的装备，使其免于一次损坏！".equals(out.get(0).getString()),
			"the whole sentence must be used: " + describe(out));

		// The same two lines with the real dictionary: the fragment entries harvested from the wrapped
		// lines must not win over the sentence entry.
		InputStream in = LangSelfTest.class.getResourceAsStream("/assets/orqol/lang/zh_overrides.json");
		Map<String, String> real = Lang.parseDictionary(
			new String(in.readAllBytes(), StandardCharsets.UTF_8));
		in.close();
		Lang.useDictionary(real);
		List<Component> drawn = Lang.translateLines(List.of(
			Component.literal("Protect your gear"),
			Component.literal("from breaking once!")));
		require(drawn.size() == 1, "real dictionary must join too, got " + describe(drawn));
		require("保护你的装备，使其免于一次损坏！".equals(drawn.get(0).getString()),
			"real dictionary sentence: " + describe(drawn));

		// A sentence the server drew as one component with one node per fragment must be joined too.
		Component split = Component.empty()
			.append(Component.literal("Protect your gear"))
			.append(Component.literal("from breaking once!"));
		require("保护你的装备，使其免于一次损坏！".equals(Lang.translateDrawn(split).getString()),
			"split component: " + Lang.translateDrawn(split).getString());

		// The shape the game actually sends for the slot rune: two tooltip lines, and both of them
		// have a dictionary entry of their own (harvested from the same wrapped sentence). The
		// independent-rows rule used to win here, which printed the sentence in two pieces.
		List<Component> slit = Lang.translateLines(List.of(
			Component.literal("Add an Enchant"),
			Component.literal("Slot to your gear!")));
		require(slit.size() == 1, "the slot rune lines must be joined, got " + describe(slit));
		require("为你的装备增加一个附魔槽！".equals(slit.get(0).getString()),
			"slot rune sentence: " + describe(slit));

		// Independent menu rows must still stay apart even though each one is a known line.
		Lang.useDictionary(Map.of(
			"• All", "• 全部",
			"• Blocks", "• 方块"));
		List<Component> rows = Lang.translateLines(List.of(
			Component.literal("• All"),
			Component.literal("• Blocks")));
		require(rows.size() == 2, "menu rows must not be glued, got " + describe(rows));
	}

	private static String describe(List<Component> lines) {
		StringBuilder builder = new StringBuilder();
		for (Component line : lines) {
			if (builder.length() > 0) {
				builder.append(" | ");
			}
			builder.append(line.getString());
		}
		return builder.toString();
	}

	/** Invisible space differences must not stop a line from being translated. */	private static void langToleratesInvisibleSpaces() {		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("+ Efficiency V", "+ 效率 V");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		require("+ 效率 V".equals(Lang.translateText("+ Efficiency V ")), "trailing space");
		require("+ 效率 V".equals(Lang.translateText("+ Efficiency\u00A0V")), "non breaking space");
	}

	/**
	 * An enchant description is "effect line" plus "condition line". Chinese puts the condition first:
	 * "提高行走速度" + "潜行时" has to read "潜行时提高行走速度".
	 */
	private static void langPutsConditionLineFirst() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Increases walking speed", "提高行走速度");
		dictionary.put("when sneaking", "潜行时");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		List<Component> out = Lang.translateLines(List.of(Component.literal("Increases walking speed"),
			Component.literal("when sneaking")));
		require(out.size() == 1, "condition sentence should be one line, got " + out.size());
		require("潜行时提高行走速度".equals(out.get(0).getString()),
			"condition must come first: " + out.get(0).getString());
	}

	/**
	 * One glyph of the server pack is a 1500 px background box; a whole tooltip is then 1641 px wide and
	 * its background sprite is stretched across the screen. The threshold is the rule that decides whether
	 * a glyph stays (or is swapped for the small key hint font) or is dropped.
	 */
	private static void langRejectsOversizedTooltipGlyphs() {
		require(Lang.tooltipGlyphTooWide(1500), "a 1500 px glyph must be rejected");
		require(Lang.tooltipGlyphTooWide(201), "201 px is over the tooltip limit");
		require(!Lang.tooltipGlyphTooWide(200), "200 px still fits a tooltip");
		require(!Lang.tooltipGlyphTooWide(7), "a 7 px key hint icon must be kept");
		require(!Lang.tooltipGlyphTooWide(0), "a missing glyph is not oversized");
	}

	/**
	 * An NPC dialogue block carries the avatar as five private use glyphs at the head of every line.
	 * Returning the dictionary's Chinese on its own deleted the avatar and the name line, so the
	 * rebuilt block has to put both back: avatar + name line, then the avatar run + one paragraph.
	 */
	private static void langKeepsDialogueAvatar() {
		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		String head = avatar + "\ua894 Louis";
		String english = head + "\n" + avatar + "Mon cher, listen to this. Rumor"
			+ "\n" + avatar + "has it that Douglas is back..."
			+ "\n" + avatar + "Locked up of course, but where?";
		String chinese = "\u4eb2\u7231\u7684\uff0c\u542c\u542c\u8fd9\u4e2a\u3002\u636e\u8bf4 Douglas \u56de\u6765\u4e86"
			+ "\u2026\u2026\u5f53\u7136\u662f\u88ab\u5173\u7740\u7684\uff0c\u53ef\u5173\u5728\u54ea\u513f\u5462\uff1f";

		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put(english, head + "\n" + avatar + chinese);
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component out = Lang.translate(Component.literal(english));
		String text = out.getString();
		require(text.startsWith(head + "\n" + avatar), "avatar and name line lost: " + escape(text));
		require(text.endsWith("\n"), "block must end with a blank line: " + escape(text));
		require(dialogueBody(text, avatar).equals(chinese),
			"dialogue paragraph changed: " + escape(text));
	}

	/** Same block, but the shipped dictionary only has the sentence row: the avatar still has to survive. */
	private static void langKeepsDialogueAvatarFromSentenceEntry() {
		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		String english = avatar + "\ua894 Louis\n" + avatar + "Mon cher, listen to this.\n"
			+ avatar + "Locked up of course, but where?";
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Louis Mon cher, listen to this. Locked up of course, but where?",
			"Louis\uff1a\u4eb2\u7231\u7684\uff0c\u542c\u542c\u8fd9\u4e2a\u3002\u5f53\u7136\u662f\u88ab\u5173\u7740\u7684\u3002");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		String text = Lang.translate(Component.literal(english)).getString();
		require(text.startsWith(avatar + "\ua894 Louis\n" + avatar), "avatar run lost: " + escape(text));
		require(!text.contains("Mon cher"), "sentence left untranslated: " + escape(text));
		String body = dialogueBody(text, avatar);
		require(!body.contains("Louis"), "english name leaked into the paragraph: " + escape(text));
		require(body.contains("\u4eb2\u7231\u7684"), "translation missing: " + escape(text));
	}

	/**
	 * The shipped shape has an extra decoration row: a name plate glyph line, then the bubble + name
	 * line, then the text, and a truncated avatar run at the very end. The end run must not stop the
	 * block from matching, and it must not be copied into the output.
	 */
	private static void langKeepsDialogueAvatarInRealShape() {
		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		String plate = "\uf821\ua301\uf80a\uf808\uf807\ua34a";
		String head = plate + "\n" + avatar + "\ua894 Louis";
		String text = avatar + "Mon cher, listen to this. Rumor";
		String text2 = avatar + "has it that Douglas is back...";
		String block = head + "\n" + text + "\n" + text2 + "\n" + avatar + "Locked up of course";
		String raw = block + "\n" + "\uf821";
		String chinese = "\u4eb2\u7231\u7684\u4e2d\u6587";
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put(block, head + "\n" + avatar + chinese);
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		String out = Lang.translate(Component.literal(raw)).getString();
		require(out.replaceAll("\\n+$", "").equals(head + "\n" + avatar + chinese),
			"real dialogue shape must keep plate, avatar and name line: " + escape(out));
	}

	/** 过长译文按聊天框宽度自己折行，每一行都重新带一遍头像串，否则续行会压在头像上。 */
	private static void langWrapsDialogueRowsWithAvatar() {
		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		String chinese = "\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341"
			+ "\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341"
			+ "\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341"
			+ "\u4e00\u4e8c\u4e09\u56db\u4e94\u516d\u4e03\u516b\u4e5d\u5341";
		String english = avatar + "\ua894 Long\n" + avatar + "a very long sentence\n"
			+ avatar + "that needs wrapping";
		dictionary.put(english, chinese);
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		String text = Lang.translate(Component.literal(english)).getString();
		String[] rows = text.split("\n", -1);
		// 第0行是名字行，最后一行是给头像留白的空行
		require(rows.length > 3, "long paragraph must be wrapped into rows: " + escape(text));
		for (int i = 1; i < rows.length; i++) {
			if (rows[i].isEmpty()) {
				continue;
			}
			require(rows[i].startsWith(avatar), "row " + i + " lost the avatar run: " + escape(text));
		}
		require(dialogueBody(text, avatar).equals(chinese),
			"wrapping must not lose or reorder text: " + escape(text));
	}

	/**
	 * Rebuilds the body by dropping the name row, every row's avatar run and the trailing blank line.
	 */
	private static String dialogueBody(String text, String avatar) {
		String body = text.substring(text.indexOf('\n') + 1);
		if (body.startsWith(avatar)) {
			body = body.substring(avatar.length());
		}
		body = body.replace("\n" + avatar, "");
		while (body.endsWith("\n")) {
			body = body.substring(0, body.length() - 1);
		}
		return body;
	}

	/**
	 * The exact block the server sent for Louis, checked against the shipped dictionary: this is the
	 * case that regressed to English and lost the avatar in game.
	 */
	private static void langTranslatesRealDialogueBlock() throws Exception {
		InputStream in = LangSelfTest.class.getResourceAsStream("/assets/orqol/lang/zh_overrides.json");
		require(in != null, "bundled dictionary resource is missing");
		Map<String, String> shipped = Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		Lang.useDictionary(shipped);
		Lang.forceForTest();

		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		String plate = "\uf821\ua301\uf80a\uf808\uf807\ua34a";
		String raw = plate + "\n" + avatar + "\ua894 Louis"
			+ "\n" + avatar + "Mon cher, listen to this. Rumor"
			+ "\n" + avatar + "has it that Douglas is back..."
			+ "\n" + avatar + "Locked up of course, but where?"
			+ "\n" + "\uf821";

		String out = Lang.translate(Component.literal(raw)).getString();
		require(out.startsWith(plate + "\n" + avatar + "\ua894 Louis\n" + avatar),
			"real dialogue block lost its avatar: " + escape(out));
		require(out.contains("\u4eb2\u7231\u7684"),
			"real dialogue block must be translated: " + escape(out));
		require(!out.contains("Mon cher"), "real dialogue block left English: " + escape(out));
	}

	/**
	 * Server-pack-localized NPC names ("冒险者" for Adventurer) must still match the
	 * English-name dictionary row by the dialogue sentence.
	 */
	private static void langResolvesLocalizedDialogueName() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Adventurer Back from adventure, eh? Menu →",
			"冒险回来了");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		String plate = "\uf821\ua301\uf80a\uf808\uf807\ua34a";
		String raw = plate + "\n" + avatar + "\ua894 冒险者"
			+ "\n" + avatar + "Back from adventure, eh?"
			+ "\n" + avatar + "Menu →";
		String out = Lang.translate(Component.literal(raw)).getString();
		require(out.contains("冒险回来了"),
			"localized speaker name must resolve the English dictionary row: " + escape(out));
	}

	/** 0R-Bit reward rows use ruby/badge icon code points inside the sentence; the key must match. */
	private static void langTranslatesZeroRBitBlock() throws Exception {
		InputStream in = LangSelfTest.class.getResourceAsStream("/assets/orqol/lang/zh_overrides.json");
		require(in != null, "bundled dictionary resource is missing");
		Lang.useDictionary(Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
		Lang.forceForTest();

		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		String plate = "\uf821\ua301\uf80a\uf808\uf807\ua34a";
		String raw = plate + "\n" + avatar + "\ua894 0R-Bit"
			+ "\n" + avatar + "You have been rewarded 10\ue001, 100\ue000 and Sprout Hat (Default)! "
			+ "Good job for completing the Breaking Ground Badge."
			+ "\n" + avatar + "\uf821";
		String out = Lang.translate(Component.literal(raw)).getString();
		require(out.contains("你已获得") && out.contains("破土动工"),
			"0R-Bit reward block must translate: " + escape(out));
		require(out.contains("\ue001") && out.contains("\ue000"),
			"0R-Bit reward icons must survive: " + escape(out));
	}

	/** Stock-count world text: left means remaining, not the direction left. */
	private static void langTranslatesHologramStockLeft() throws Exception {
		InputStream in = LangSelfTest.class.getResourceAsStream("/assets/orqol/lang/zh_overrides.json");
		require(in != null, "bundled dictionary resource is missing");
		Lang.useDictionary(Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
		Lang.forceForTest();
		require("剩余 308/400 个".equals(
			Lang.translateHologram(Component.literal("308 of 400 left")).getString()),
			"stock count must translate");
		require("剩余 308/400 个".equals(
			Lang.translateHologram(Component.literal("308 / 400 LEFT")).getString()),
			"stock count uppercase/slash must translate");
		require("剩余 308/400 个".equals(
			Lang.translateHologram(Component.literal("Remaining: 308 / 400")).getString()),
			"remaining line must translate");
		require("冰霜飞马".equals(
			Lang.translateHologram(Component.literal("FROZEN PEGASUS")).getString()),
			"uppercase hologram title must resolve the dictionary row");
		String multi = Lang.translateHologram(Component.literal(
			"FROZEN PEGASUS\n3,000\n134 / 400 LEFT\nClick to Purchase")).getString();
		require(multi.contains("剩余 134/400 个") && !multi.contains("左手"),
			"multi-line hologram stock line must translate as a whole: " + escape(multi));
		Component split = Component.empty()
			.append(Component.literal("FROZEN PEGASUS\n").withStyle(Style.EMPTY.withColor(0x55AAFF)))
			.append(Component.literal("3,000\n").withStyle(Style.EMPTY.withColor(0xFFFFFF)))
			.append(Component.literal("134 / 400 ").withStyle(Style.EMPTY.withColor(0xFFFFFF)))
			.append(Component.literal("LEFT").withStyle(Style.EMPTY.withColor(0xAAAAAA)))
			.append(Component.literal("\nClick to Purchase"));
		String splitOut = Lang.translateHologram(split).getString();
		require(splitOut.contains("剩余 134/400 个") && !splitOut.contains("左手"),
			"split-style hologram stock line must translate as a whole: " + escape(splitOut));
		FormattedCharSequence stockSeq = FormattedCharSequence.forward(
			"308 of 400 left", Style.EMPTY.withColor(0xFFFFFF));
		FormattedCharSequence stockOut = Lang.translateSequence(stockSeq);
		StringBuilder stockText = new StringBuilder();
		int[] stockColor = {-1};
		stockOut.accept((index, style, codePoint) -> {
			stockText.appendCodePoint(codePoint);
			if (stockColor[0] < 0 && style != null && style.getColor() != null) {
				stockColor[0] = style.getColor().getValue();
			}
			return true;
		});
		require("剩余 308/400 个".equals(stockText.toString()),
			"stock sequence must translate as a whole: " + stockText);
		require(stockColor[0] == 0xFFFFFF, "stock sequence style must survive");
		FormattedCharSequence editionSeq = FormattedCharSequence.forward(
			"Edition #028 / 400", Style.EMPTY.withColor(0xFFFFFF));
		StringBuilder editionText = new StringBuilder();
		Lang.translateSequence(editionSeq).accept((index, style, codePoint) -> {
			editionText.appendCodePoint(codePoint);
			return true;
		});
		require("限量编号 028 / 400".equals(editionText.toString()),
			"edition line must keep both numbers and leading zeroes: " + editionText);
		FormattedCharSequence petSeq = FormattedCharSequence.forward(
			"Use this on your Baby Ghast pet, or click its finish slot in /pets with it. Edition #123 / 400",
			Style.EMPTY.withColor(0xFFFFFF));
		StringBuilder petText = new StringBuilder();
		Lang.translateSequence(petSeq).accept((index, style, codePoint) -> {
			petText.appendCodePoint(codePoint);
			return true;
		});
		require("将它用于幼年恶魂宠物，或手持它在 /pets 中点击该宠物的炫彩槽。限量编号 123 / 400".equals(
			petText.toString()), "pet formula should cover species/slot/edition: " + petText);
		FormattedCharSequence petFirst = FormattedCharSequence.forward(
			"Use this on your Wolf pet, or click", Style.EMPTY.withColor(0xFFFFFF));
		StringBuilder petFirstText = new StringBuilder();
		Lang.translateSequence(petFirst).accept((index, style, codePoint) -> {
			petFirstText.appendCodePoint(codePoint);
			return true;
		});
		require("将它用于狼宠物，或手持它".equals(petFirstText.toString()),
			"pet formula first fragment: " + petFirstText);
		require("卖家：AcidicPlate".equals(Lang.patternTranslate("Seller: AcidicPlate")),
			"seller label must preserve player name");
		require("所有者：AcidicPlate 玩家：2".equals(
			Lang.patternTranslate("Owner: AcidicPlate players: 2")),
			"owner+players formula missing");
		require("加入日期：2023年6月13日（下午12:31）".equals(
			Lang.patternTranslate("Join date: June 13, 2023 (12:31 pm)")),
			"join date formula missing");
		require("购买 1 个，花费 800".equals(Lang.patternTranslate("Buy 1x for 800")),
			"buy count/price order formula missing");
		require("你的宠物".equals(Lang.translateHoverTextCached(
			net.minecraft.network.chat.Component.literal("Your Pets")).getString()),
			"hover event text must use translation cache");
		net.minecraft.network.chat.ClickEvent petClick =
			new net.minecraft.network.chat.ClickEvent.RunCommand("/pets");
		net.minecraft.network.chat.Component dialogBody = net.minecraft.network.chat.Component.empty().append(
			net.minecraft.network.chat.Component.literal("Summon").withStyle(
				net.minecraft.network.chat.Style.EMPTY.withClickEvent(petClick)));
		net.minecraft.network.chat.Component dialogZh = Lang.translateDialogComponent(dialogBody);
		require("召唤".equals(dialogZh.getString()), "clickable dialog label missing: " + dialogZh);
		require(dialogZh.getSiblings().size() == 1
				&& dialogZh.getSiblings().get(0).getStyle().getClickEvent() == petClick,
			"clickable dialog label must keep its ClickEvent");
		requireWholeSequence("Grand Piano", "三角钢琴");
		requireWholeSequence("Vol 100", "音量 100");
		requireWholeSequence("100 BPM", "100 拍/分");
		requireWholeSequence("Summon", "召唤");
		net.minecraft.network.chat.FontDescription composerFont =
			new net.minecraft.network.chat.FontDescription.Resource(
				net.minecraft.resources.Identifier.parse("minecraft:dialogs/composer"));
		net.minecraft.network.chat.FontDescription petsFont =
			new net.minecraft.network.chat.FontDescription.Resource(
				net.minecraft.resources.Identifier.parse("minecraft:dialogs/pets"));
		net.minecraft.network.chat.Component glyphPlay =
			net.minecraft.network.chat.Component.literal(glyphLabel(0xE300, "Play"))
				.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(composerFont));
		net.minecraft.network.chat.Component glyphPlayZh = Lang.translateDialogComponent(glyphPlay);
		require("播放".equals(glyphPlayZh.getString()),
			"composer glyph label Play missing; raw=" + escape(glyphPlay.getString())
				+ " out=" + escape(glyphPlayZh.getString()) + " font=" + composerFont);
		require("三角钢琴".equals(Lang.translateDialogComponent(
			net.minecraft.network.chat.Component.literal(glyphLabel(0xE300, "Grand Piano"))
				.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(composerFont))).getString()),
			"composer glyph label Grand Piano missing");
		require("100 拍/分".equals(Lang.translateDialogComponent(
			net.minecraft.network.chat.Component.literal(glyphLabel(0xE300, "100 BPM"))
				.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(composerFont))).getString()),
			"composer glyph label 100 BPM missing");
		com.linguafranca.DjBoothTextTest.run();
		// 乐谱播放页的纯 ASCII 标签不在 OR+ 主词典里，只能走 DialogOverlay 的作曲台白名单。
		Class<?> dialogOverlay = Class.forName("com.linguafranca.DialogOverlay");
		java.lang.reflect.Method composerLabel = dialogOverlay
			.getDeclaredMethod("translateComposerLabel", String.class);
		composerLabel.setAccessible(true);
		require("速度（BPM）".equals(composerLabel.invoke(null, "Tempo (BPM)")),
			"composer label Tempo (BPM) missing");
		require("可变".equals(composerLabel.invoke(null, "Varies")),
			"composer label Varies missing");
		require("谱页".equals(composerLabel.invoke(null, "Sheet")),
			"composer label Sheet missing");
		require("作者".equals(composerLabel.invoke(null, "By")),
			"composer label By missing");
		java.lang.reflect.Method translatable = dialogOverlay
			.getDeclaredMethod("isTranslatableLabel", String.class);
		translatable.setAccessible(true);
		require(Boolean.TRUE.equals(translatable.invoke(null, "By")),
			"composer label By must not be filtered by the 3-letter guard");
		net.minecraft.network.chat.Component glyphPet =
			net.minecraft.network.chat.Component.literal(glyphLabel(0xE200, "Put Away"))
				.withStyle(net.minecraft.network.chat.Style.EMPTY.withFont(petsFont).withClickEvent(petClick));
		net.minecraft.network.chat.Component glyphPetZh = Lang.translateDialogComponent(glyphPet);
		require("收起".equals(glyphPetZh.getString()), "pet glyph label Put Away missing");
		require(glyphPetZh.getStyle().getClickEvent() == petClick,
			"pet glyph label must keep its ClickEvent");
		require("将它用于马宠物，或手持它在 /pets 中点击该宠物的皮肤槽。".equals(
			Lang.dictionaryExact("Use this on your Horse pet, or click its skin slot in /pets with it.")),
			"horse pet description full sentence missing");
		require("在 /pets 中点击该宠物的皮肤槽。".equals(
			Lang.dictionaryExact("its skin slot in /pets with it.")),
			"horse pet description fragment missing");
	}

	/**
	 * The avatar and the speech bubble are drawn from a bitmap font the server attaches to those nodes.
	 * Rebuilding the block as one new literal dropped that font, so the glyphs drew as tofu boxes even
	 * though the Chinese was right. Their styles have to survive the rebuild.
	 */
	private static void langKeepsDialogueGlyphFont() {
		String avatar = "\uf821\uf82a\uf829\uf826\uf821";
		String plate = "\uf821\ua301\uf80a\uf808\uf807\ua34a";
		net.minecraft.network.chat.FontDescription spriteFont =
			new net.minecraft.network.chat.FontDescription.Resource(
				net.minecraft.resources.Identifier.fromNamespaceAndPath("originrealms", "sprites"));
		Style glyphStyle = Style.EMPTY.withFont(spriteFont);
		Style textStyle = Style.EMPTY.withColor(0xF0A020);
		String english = plate + "\n" + avatar + "\ua894 Louis\n" + avatar + "Mon cher, listen";
		Component input = Component.empty()
			.append(Component.literal(plate).withStyle(glyphStyle))
			.append(Component.literal("\n"))
			.append(Component.literal(avatar + "\ua894 Louis").withStyle(glyphStyle))
			.append(Component.literal("\n"))
			.append(Component.literal(avatar).withStyle(glyphStyle))
			.append(Component.literal("Mon cher, listen").withStyle(textStyle));
		require(english.equals(input.getString()), "test input string: " + escape(input.getString()));

		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Louis Mon cher, listen", "Louis\uff1a\u4eb2\u7231\u7684");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Component out = Lang.translate(input);
		String text = out.getString();
		require(text.replaceAll("\\n+$", "").endsWith(avatar + "\u4eb2\u7231\u7684"), "paragraph after avatar: " + escape(text));
		java.util.List<Component> nodes = new java.util.ArrayList<>();
		flatten(out, nodes);
		int spriteNodes = 0;
		boolean paragraphStyled = false;
		for (Component node : nodes) {
			if (!(node.getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents plain)) {
				continue;
			}
			Style style = node.getStyle();
			String part = plain.text();
			if (part.indexOf('\uf821') >= 0) {
				require(spriteFont.equals(style.getFont()),
					"avatar glyph lost its font (" + style.getFont() + "): " + escape(part));
				spriteNodes++;
			}
			if (part.startsWith("\u4eb2\u7231\u7684")) {
				require(style.getColor() != null && style.getColor().getValue() == 0xF0A020,
					"paragraph lost the server colour: " + style.getColor());
				paragraphStyled = true;
			}
		}
		require(spriteNodes >= 2, "avatar glyph runs missing from the rebuilt block: " + spriteNodes);
		require(paragraphStyled, "translated paragraph not found");
	}

	private static void flatten(Component component, java.util.List<Component> out) {
		out.add(component);
		for (Component sibling : component.getSiblings()) {
			flatten(sibling, out);
		}
	}

	private static String escape(String text) {
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			out.append(c < 0x20 || c > 0x7E ? String.format("\\u%04x", (int) c) : String.valueOf(c));
		}
		return out.toString();
	}

	/**
	 * 拍卖行的「图标 + 浅蓝按键 + 蓝色动作」行必须：整行翻成中文、两段颜色各自保留、
	 * 不残留英文（用户实测过 `Left-Click to 更换背饰` 这种半句）。
	 */
	private static void langSequenceHintKeepsColours() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Left-Click", "左键点击");
		dictionary.put("to Open Listing", "打开商品");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		net.minecraft.network.chat.Style icon = net.minecraft.network.chat.Style.EMPTY
			.withColor(0xFFFFFF);
		net.minecraft.network.chat.Style key = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x55FFFF);
		net.minecraft.network.chat.Style action = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x0000FF);
		net.minecraft.network.chat.MutableComponent line =
			net.minecraft.network.chat.Component.empty();
		line.append(net.minecraft.network.chat.Component.literal("\uE100 ").withStyle(icon));
		line.append(net.minecraft.network.chat.Component.literal("Left-Click").withStyle(key));
		line.append(net.minecraft.network.chat.Component.literal(" to open Listing").withStyle(action));

		net.minecraft.util.FormattedCharSequence out =
			Lang.translateSequence(line.getVisualOrderText());
		StringBuilder text = new StringBuilder();
		java.util.List<Integer> colours = new java.util.ArrayList<>();
		out.accept((index, style, codePoint) -> {
			text.appendCodePoint(codePoint);
			net.minecraft.network.chat.TextColor colour =
				style == null ? null : style.getColor();
			colours.add(colour == null ? -1 : colour.getValue());
			return true;
		});
		require(text.toString().contains("左键点击") && text.toString().contains("打开商品"),
			"auction hint must be fully translated: " + text);
		require(!text.toString().contains("Left-Click") && !text.toString().contains("Listing"),
			"auction hint must not leave English behind: " + text);
		require(colours.contains(0x55FFFF) && colours.contains(0x0000FF),
			"auction hint must keep the key/action colours: " + colours);
	}

	/**
	 * **全量 tooltip 覆盖**：把词典里每一条「像 tooltip 行」的英文键，按 tooltip 序列走一遍
	 * `Lang.translateSequence`，要求：
	 * <ol>
	 *   <li>必须翻成中文（词典里有这条，序列接缝就绝不能漏）；</li>
	 *   <li>原文的颜色必须保留（单色行翻译后仍是同一颜色）。</li>
	 * </ol>
	 * 失败时打印前若干条样本，便于一次性定位是哪类行（碎片、大小写、图标前缀、数字串）。
	 */
	private static void langSequenceCoversEveryTooltipEntry() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		try (InputStream in = LangSelfTest.class
			.getResourceAsStream("/assets/orqol/lang/zh_overrides.json")) {
			require(in != null, "dictionary resource missing");
			dictionary = Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		int attempted = 0;
		java.util.List<String> notTranslated = new java.util.ArrayList<>();
		java.util.List<String> colourLost = new java.util.ArrayList<>();
		java.util.List<String> cases = new java.util.ArrayList<>(dictionary.keySet());
		java.util.Collections.sort(cases);
		for (String key : cases) {
			if (key == null || key.length() < 3 || key.length() > 80) {
				continue;
			}
			if (!key.matches("(?s).*[A-Za-z]{2,}.*") || !key.matches("(?s)[\\x20-\\x7E]+")) {
				continue; // 只测纯 ASCII 行（含图标/控制字符的行另有守卫）
			}
			if (key.trim().length() < 4) {
				continue; // " for" 这类残片键，本来就不是可翻译的 tooltip 行
			}
			// 半句键（连接词开头/结尾）按规则不参与整行翻译，不在全量 tooltip 断言范围内。
			if (com.orqol.lang.Translator.isFragment(key.strip())) {
				continue;
			}
			String value = dictionary.get(key);
			// 值里没有中文的条目（玩家名、品牌、命令串、自映射碎片）本来就不该被要求翻译。
			if (value == null || !value.matches("(?s).*[\\u4e00-\\u9fff].*")) {
				continue;
			}
			attempted++;
			var grey = net.minecraft.network.chat.Style.EMPTY.withColor(0xAAAAAA);
			var input = net.minecraft.network.chat.Component.literal(key).withStyle(grey).getVisualOrderText();
			var out = com.linguafranca.TextTranslator.withChannel(com.linguafranca.Channel.TOOLTIP,
				() -> Lang.translateSequence(input));
			StringBuilder text = new StringBuilder();
			boolean[] keptColour = {false};
			boolean[] anyColour = {false};
			out.accept((index, style, codePoint) -> {
				text.appendCodePoint(codePoint);
				if (style != null && style.getColor() != null) {
					anyColour[0] = true;
					if (style.getColor().getValue() == 0xAAAAAA) {
						keptColour[0] = true;
					}
				}
				return true;
			});
			if (!text.toString().matches("(?s).*[\\u4e00-\\u9fff].*")) {
				notTranslated.add(key);
			} else if (!key.startsWith("+ ") && (!anyColour[0] || !keptColour[0])) {
				// 附魔行（"+ 名字"）会被统一重涂成金色，颜色本就该变，不算颜色丢失。
				colourLost.add(key);
			}
		}
		System.out.println("tooltip entries checked: " + attempted);
		require(attempted == 0 || notTranslated.isEmpty(),
			"tooltip entries not translated: " + notTranslated.size()
				+ " e.g. " + notTranslated.subList(0, Math.min(8, notTranslated.size())));
		require(colourLost.isEmpty(),
			"tooltip entries lost colour: " + colourLost.size()
				+ " e.g. " + colourLost.subList(0, Math.min(8, colourLost.size())));
	}

	/**
	 * **按键提示类 tooltip 行全量双色测试**：每一条 `Left-Click/Right-Click/Shift-click + to …`
	 * 的行都拆成两段不同颜色，要求：整行翻成中文、不残留英文按键名、两段颜色都在。
	 */
	private static void langSequenceHintEntriesKeepBothColours() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		try (InputStream in = LangSelfTest.class
			.getResourceAsStream("/assets/orqol/lang/zh_overrides.json")) {
			require(in != null, "dictionary resource missing");
			dictionary = Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		net.minecraft.network.chat.Style keyStyle = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x55FFFF);
		net.minecraft.network.chat.Style actionStyle = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x0000FF);
		java.util.List<String> failures = new java.util.ArrayList<>();
		int checked = 0;
		for (String key : dictionary.keySet()) {
			java.util.regex.Matcher matcher = java.util.regex.Pattern
				.compile("(?i)^((?:left|right|shift)-click)\\s+(to\\s+.*)$").matcher(key);
			if (!matcher.matches()) {
				continue;
			}
			// 一行两组提示（"… Shift-click …"）在真实界面里是**整行一条词条**，
			// 不是「按键段 + 动作段」两段；这里只测单提示行，整行形态由全量词条测试覆盖。
			if (matcher.group(2).matches("(?is).*(?:left|right|shift)-click.*")) {
				continue;
			}
			checked++;
			String prefix = matcher.group(1);
			String suffix = matcher.group(2);
			net.minecraft.network.chat.MutableComponent line =
				net.minecraft.network.chat.Component.empty();
			line.append(net.minecraft.network.chat.Component.literal(prefix).withStyle(keyStyle));
			line.append(net.minecraft.network.chat.Component.literal(" " + suffix).withStyle(actionStyle));
			net.minecraft.util.FormattedCharSequence out =
				Lang.translateSequence(line.getVisualOrderText());
			StringBuilder text = new StringBuilder();
			boolean[] keyColour = {false};
			boolean[] actionColour = {false};
			out.accept((index, style, codePoint) -> {
				text.appendCodePoint(codePoint);
				if (style != null && style.getColor() != null) {
					if (style.getColor().getValue() == 0x55FFFF) {
						keyColour[0] = true;
					} else if (style.getColor().getValue() == 0x0000FF) {
						actionColour[0] = true;
					}
				}
				return true;
			});
			String rendered = text.toString();
			boolean compound = suffix.matches("(?is).*(?:left|right|shift)-click.*");
			boolean ok = rendered.matches("(?s).*[\\u4e00-\\u9fff].*")
				&& !rendered.toLowerCase(java.util.Locale.ROOT).contains("click")
				// 一行里有两组提示（"...  Shift-click ..."）时源序列本来就是多段，
				// 这里只要求整行有中文、不残留英文；颜色由真实多段序列的逐段路径保证。
				&& (compound || (keyColour[0] && actionColour[0]));
			if (!ok) {
				failures.add(key + " -> " + rendered + " [kc=" + keyColour[0] + ",ac=" + actionColour[0] + ",min=" + rendered.toLowerCase(java.util.Locale.ROOT).contains("click") + "]");
			}
		}
		System.out.println("hint entries checked: " + checked);
		require(failures.isEmpty(), "hint entries broken: " + failures.size()
			+ " e.g. " + failures.subList(0, Math.min(8, failures.size())));
	}

	/** lingua-franca 第 4 层：# 数字模板归一与回填。 */
	/**
	 * 「Left-click to edit rubies!」必须走左右键 + 动作定式，而不是整句词条；
	 * 两段颜色（左键浅蓝、动作蓝）也要各自保留。
	 */
	private static void langEditRubiesUsesClickActionPattern() throws Exception {
		Map<String, String> dictionary;
		try (InputStream in = LangSelfTest.class
			.getResourceAsStream("/assets/orqol/lang/zh_overrides.json")) {
			require(in != null, "dictionary resource missing");
			dictionary = Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
		require(dictionary.get("Left-click to edit rubies!") == null,
			"click action must not be a full-line dictionary entry");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();
		String whole = Lang.translateText("Left-click to edit rubies!");
		require("左键编辑红宝石！".equals(whole), "click action pattern: " + whole);

		net.minecraft.network.chat.Style keyStyle = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x55FFFF);
		net.minecraft.network.chat.Style actionStyle = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x0000FF);
		net.minecraft.network.chat.MutableComponent line =
			net.minecraft.network.chat.Component.empty();
		line.append(net.minecraft.network.chat.Component.literal("Left-click").withStyle(keyStyle));
		line.append(net.minecraft.network.chat.Component.literal(" to edit rubies!").withStyle(actionStyle));
		net.minecraft.util.FormattedCharSequence out =
			Lang.translateSequence(line.getVisualOrderText());
		StringBuilder text = new StringBuilder();
		boolean[] keyColour = {false};
		boolean[] actionColour = {false};
		out.accept((index, style, codePoint) -> {
			text.appendCodePoint(codePoint);
			if (style != null && style.getColor() != null) {
				if (style.getColor().getValue() == 0x55FFFF) {
					keyColour[0] = true;
				} else if (style.getColor().getValue() == 0x0000FF) {
					actionColour[0] = true;
				}
			}
			return true;
		});
		String rendered = text.toString();
		require("左键点击编辑红宝石！".equals(rendered.replace(" ", "")),
			"click action sequence text: " + rendered);
		require(keyColour[0] && actionColour[0],
			"click action sequence lost colours: " + keyColour[0] + "/" + actionColour[0]);
	}

	private static void langStoreNormalisesAndFillsTemplates() {
		require("#".equals(com.orqol.lang.TranslationStore.templateKey("250")),
			"single number becomes template: "
				+ com.orqol.lang.TranslationStore.templateKey("250"));
		require("You earned # Coins".equals(
			com.orqol.lang.TranslationStore.templateKey("You earned 250 Coins")),
			"number inside sentence becomes template");
		require("你获得了 250 金币".equals(com.orqol.lang.TranslationStore.fill(
			"你获得了 # 金币", "You earned 250 Coins")),
			"template fills the number back");
		String cleaned = com.orqol.lang.TranslationStore.clean("\uE100  Hello   world  ");
		require("Hello world".equals(cleaned), "clean strips glyphs and collapses spaces: " + cleaned);
	}

	/**
	 * 商店：「左键查看饰品」和「右键预览」必须各自保留左右键 —— 用户实测第二行被译成了「左键」。
	 * 这里用真实词典跑序列，覆盖「带 - 前缀 + 图标 + 两段颜色」的真实形态。
	 */
	private static void langSequenceKeepsRightClickRight() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		try (InputStream in = LangSelfTest.class
			.getResourceAsStream("/assets/orqol/lang/zh_overrides.json")) {
			require(in != null, "dictionary resource missing");
			dictionary = Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		requireSequence("- Left-Click to View Cosmetic", "左键", "查看饰品");
		requireSequence("- Right-Click to Preview Cosmetic", "右键", "预览");
		requireSequence("- Right-Click to Preview", "右键", "预览");
	}

	/**
	 * 附魔等级是罗马数字，不能被词库当成词翻掉（LF 词库里 `iii → 三`，
	 * 曾让所有 III 级附魔显示成「三」）。
	 */
	/**
	 * 半句键（以 to/for/and… 开头）只能在按键提示的后续段使用；
	 * 整行查表必须拒绝，否则会单独显示「锁定最近的未击破幽灵尖塔」这种半句话。
	 */
	private static void langRejectsConnectorFragments() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("to target the nearest undefeated Spirit Spire", "锁定最近的未击破幽灵尖塔");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();
		require(com.orqol.lang.Translator.lookup("to target the nearest undefeated Spirit Spire") == null,
			"whole-line lookup must reject connector fragments");
		require(com.orqol.lang.Translator.lookup("to target the nearest undefeated Spirit Spire", true)
			!= null, "hint segment lookup must still allow fragments");
		// 以连接词结尾的半句同样不许整行命中（"Enter your personal Realm for"）。
		require(com.orqol.lang.Translator.lookup("Enter your personal Realm for") == null,
			"dangling-connector fragment must be rejected on whole lines");
		// 聊天里单独出现的半句（没有按键前缀）必须保持英文。
		String chatOnly = Lang.translateSequence(
			net.minecraft.network.chat.Component.literal("to target the nearest undefeated Spirit Spire")
				.withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xAAAAAA))
				.getVisualOrderText()).toString();
		StringBuilder chatText = new StringBuilder();
		Lang.translateSequence(net.minecraft.network.chat.Component
			.literal("to target the nearest undefeated Spirit Spire")
			.withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xAAAAAA))
			.getVisualOrderText()).accept((i, st, cp) -> {
				chatText.appendCodePoint(cp);
				return true;
			});
		require(!chatText.toString().contains("幽灵尖塔"),
			"standalone connector fragment in chat must stay English: " + chatText);
	}

	/** 服务端拆成两行的描述必须用整句词条翻，再按原行数回填。 */
	private static void langJoinsWrappedDescriptionLines() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Enter your personal Realm for the first time", "首次进入你的个人领域");
		dictionary.put("Enter your personal Realm for", "进入你的个人领域，");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();
		net.minecraft.network.chat.Style grey = net.minecraft.network.chat.Style.EMPTY
			.withColor(0xAAAAAA);
		// 真实服务端的行是「root + 子叶子」，这里按同样结构构造，确保拼接不依赖「无 siblings」。
		net.minecraft.network.chat.MutableComponent firstLine =
			net.minecraft.network.chat.Component.empty().withStyle(grey);
		firstLine.append(net.minecraft.network.chat.Component.literal("Enter your personal Realm for"));
		net.minecraft.network.chat.MutableComponent secondLine =
			net.minecraft.network.chat.Component.empty().withStyle(grey);
		secondLine.append(net.minecraft.network.chat.Component.literal("the first time"));
		java.util.List<net.minecraft.network.chat.Component> lines = java.util.List.of(firstLine, secondLine);
		java.util.List<net.minecraft.network.chat.Component> out = Lang.joinWrappedDescriptionLines(lines);
		require(out.size() == 2, "wrapped join must keep the line count: " + out.size());
		String joined = out.get(0).getString() + out.get(1).getString();
		require(joined.equals("首次进入你的个人领域"),
			"wrapped join must use the whole-sentence entry: " + joined);
	}

	/**
	 * 钓鱼桶渔获行是独立的「鱼名 (尺寸 cm)」清单，不能把相邻行拼成一句话：
	 * 否则会变成一段、行数错乱，而且整段会被第一行的颜色重画。
	 */
	private static void langKeepsFishingCatchesApart() {
		require(Lang.isCatchSizeLine("Bass (60 cm)"), "catch line detection");
		require(!Lang.isCatchSizeLine("Fish: 3/6"), "fish count is not a catch line");
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		// 故意放入拼接后的整句译文：若没有渔获行屏障，这两行会被合并。
		dictionary.put("Gar (500 cm) Yellow Perch (80 cm)",
			"雀鳝（500 厘米）黄鲈（80 厘米）");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();

		Style aqua = Style.EMPTY.withColor(0x55FFFF);
		Style yellow = Style.EMPTY.withColor(0xFFFF55);
		Style dim = Style.EMPTY.withColor(0xAAAAAA);
		Component first = Component.empty().withStyle(Style.EMPTY)
			.append(Component.literal("Gar").withStyle(aqua))
			.append(Component.literal(" (500 cm)").withStyle(dim));
		Component second = Component.empty().withStyle(Style.EMPTY)
			.append(Component.literal("Yellow Perch").withStyle(yellow))
			.append(Component.literal(" (80 cm)").withStyle(dim));

		List<Component> out = Lang.joinWrappedDescriptionLines(List.of(first, second));
		require(out.size() == 2, "fishing catches must stay two rows, got " + out.size());
		require("Gar (500 cm)".equals(out.get(0).getString()),
			"first catch row must stay intact: " + out.get(0).getString());
		require("Yellow Perch (80 cm)".equals(out.get(1).getString()),
			"second catch row must stay intact: " + out.get(1).getString());
		require(out.get(0).getSiblings().get(0).getStyle().getColor() != null
				&& out.get(0).getSiblings().get(0).getStyle().getColor().getValue() == 0x55FFFF,
			"Gar must keep its aqua colour");
		require(out.get(1).getSiblings().get(0).getStyle().getColor() != null
				&& out.get(1).getSiblings().get(0).getStyle().getColor().getValue() == 0xFFFF55,
			"Yellow Perch must keep its yellow colour");
	}

	/** 完成时间行由本体词典的 # 模板条目裁决（数据驱动）。 */
	private static void langNumericLinesTranslate() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		try (InputStream in = LangSelfTest.class
			.getResourceAsStream("/assets/orqol/lang/zh_overrides.json")) {
			require(in != null, "dictionary resource missing");
			dictionary = Lang.parseDictionary(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
		Lang.useDictionary(dictionary);
		Lang.forceForTest();
		String translated = com.orqol.lang.Translator.lookup("Completed: 30 days and 14 hours ago");
		require(translated != null && translated.contains("已完成") && translated.contains("天")
			&& translated.contains("小时") && translated.endsWith("前"),
			"completed line must translate via # template: " + translated);
		String counter = com.orqol.lang.Translator.lookup("Completed: 10/71");
		require(counter != null && counter.contains("已完成"), "completed counter via template: " + counter);
		// LF 条目合法性规则（不是白名单）：罗马数字/单字碎片不算合法词条。
		require(!com.orqol.lang.Translator.isValidLfEntry("iii", "三"),
			"roman numeral LF entry must be rejected by rule");
		require(com.orqol.lang.Translator.isValidLfEntry("Acquire Hardware", "获得装备"),
			"normal phrase LF entry must be accepted");
	}

	private static void langEnchantLevelsStayRoman() {
		Map<String, String> dictionary = new java.util.LinkedHashMap<>();
		dictionary.put("Sharpness", "锋利");
		dictionary.put("+ Sharpness III", "+ 锋利 III");
		Lang.useDictionary(dictionary);
		Lang.forceForTest();
		require(com.orqol.lang.Translator.lookup("III") == null,
			"roman numeral must not be looked up: " + com.orqol.lang.Translator.lookup("III"));
		require(com.orqol.lang.Translator.lookup("12") == null, "plain number must not be looked up");
		for (String level : new String[] {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"}) {
			net.minecraft.util.FormattedCharSequence out = Lang.translateSequence(
				net.minecraft.network.chat.Component.literal("+ Sharpness " + level)
					.withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(0xFFAA00))
					.getVisualOrderText());
			StringBuilder text = new StringBuilder();
			out.accept((index, style, codePoint) -> {
				text.appendCodePoint(codePoint);
				return true;
			});
			require(text.toString().contains(level) && !text.toString().contains("三"),
				"enchant level " + level + " must stay roman: " + text);
		}
	}

	private static String glyphLabel(int block, String english) {
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < english.length(); i++) {
			char c = english.charAt(i);
			if (c == ' ') {
				out.append('\uE042');
			} else if (c >= 33 && c <= 126) {
				out.append((char) (block + c - 33));
				out.append('\uE030');
			} else {
				out.append(c);
			}
		}
		return out.toString();
	}

	private static void requireWholeSequence(String english, String expected) {
		net.minecraft.util.FormattedCharSequence out = Lang.translateSequence(
			net.minecraft.util.FormattedCharSequence.forward(english, net.minecraft.network.chat.Style.EMPTY));
		if (out == null) {
			require(false, english + " -> null sequence");
			return;
		}
		StringBuilder text = new StringBuilder();
		out.accept((index, style, codePoint) -> {
			text.appendCodePoint(codePoint);
			return true;
		});
		require(expected.equals(text.toString()), english + " -> " + text);
	}

	private static void requireSequence(String english, String mustContain, String mustContain2) {
		net.minecraft.network.chat.Style icon = net.minecraft.network.chat.Style.EMPTY
			.withColor(0xFFFFFF);
		net.minecraft.network.chat.Style key = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x55FFFF);
		net.minecraft.network.chat.Style action = net.minecraft.network.chat.Style.EMPTY
			.withColor(0x0000FF);
		String click = english.contains("Right") ? "Right-Click" : "Left-Click";
		String rest = english.substring(english.indexOf(click) + click.length());
		net.minecraft.network.chat.MutableComponent line =
			net.minecraft.network.chat.Component.empty();
		line.append(net.minecraft.network.chat.Component.literal("\uE100 ").withStyle(icon));
		line.append(net.minecraft.network.chat.Component.literal("- ").withStyle(icon));
		line.append(net.minecraft.network.chat.Component.literal(click).withStyle(key));
		line.append(net.minecraft.network.chat.Component.literal(rest).withStyle(action));
		net.minecraft.util.FormattedCharSequence out =
			Lang.translateSequence(line.getVisualOrderText());
		StringBuilder text = new StringBuilder();
		out.accept((index, style, codePoint) -> {
			text.appendCodePoint(codePoint);
			return true;
		});
		String rendered = text.toString();
		require(rendered.contains(mustContain) && rendered.contains(mustContain2),
			english + " -> codepoints=" + codepoints(rendered)
				+ "（必须含 " + mustContain + " / " + mustContain2 + "）");
	}

	private static String codepoints(String text) {
		StringBuilder out = new StringBuilder();
		text.codePoints().forEach(cp -> out.append(String.format("%04X ", cp)));
		return out.toString();
	}

	private static void require(boolean condition, String message) {
		checks++;
		if (!condition) {
			throw new AssertionError("[LangSelfTest] " + message);
		}
	}
}
