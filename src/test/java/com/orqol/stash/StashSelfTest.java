package com.orqol.stash;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;

/** Pure-logic checks for the OR Stash feature ports; run with {@code gradle stashTest}. */
public final class StashSelfTest {
	private static int failures;

	public static void main(String[] args) {
		WardrobeSelfTest.run();
		check("unit price 1200/7", "171.43",
			TooltipSupport.formatPrice(PricePerItem.unitPrice(1200, 7)));
		check("unit price exact", "400.00",
			TooltipSupport.formatPrice(PricePerItem.unitPrice(1200, 3)));
		check("zero price", "???", TooltipSupport.formatPrice(BigDecimal.ZERO));
		check("negative price", "不可交易",
			TooltipSupport.formatPrice(new BigDecimal("-1")));

		List<Component> lines = new ArrayList<>(List.of(
			Component.literal("Maple Log"),
			Component.literal("价格：1,200 \uA8A6"),
			Component.literal("Lore line")));
		check("price line index", 2, TooltipSupport.afterPriceLine(lines));
		check("price parse", 1200L, TooltipSupport.priceFromLines(lines));
		check("no price -> end", 2, TooltipSupport.afterPriceLine(new ArrayList<>(
			List.of(Component.literal("Maple Log"), Component.literal("Lore")))));

		check("party own message", true,
			ChatFeatures.isOwnMessage("\uA47A \uF821\uA461\uF801 PolarN1ght: hi", "PolarN1ght"));
		check("party other message", false,
			ChatFeatures.isOwnMessage("\uA47A \uF821\uA461\uF801 Someone: hi", "PolarN1ght"));
		check("strip F821/F801", "abc",
			ChatFeatures.stripGlyphs("\uF821abc\uF801"));

		check("boss realm extract", "PolarN1ght's Realm",
			DiscordRichPresence.extractRealmName(
				"x\uB002 PolarN1ght's Realm \uA45A\uF825 y"));
		check("boss realm missing", null,
			DiscordRichPresence.extractRealmName("Open World"));
		check("discord app id", true, DiscordRichPresence.validAppId("1097926740954849433"));
		check("bad discord app id", false, DiscordRichPresence.validAppId("abc"));

		check("normalize model path", "maple_log",
			BlockPicker.normalizeModel("originrealms:block/misc_blocks/wood/maple/maple_log_1"));
		check("normalize item id", "maple_log",
			BlockPicker.normalizeModel("originrealms:maple_log"));
		check("block alias moss", true, BlockPicker.matchesModelName("moss_cover", "moss"));
		check("block alias bayou", true, BlockPicker.matchesModelName("bayou_log", "mangrove_log"));
		check("block alias no false positive", false,
			BlockPicker.matchesModelName("maple_log", "oak_log"));

		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all OR Stash port checks passed");
	}

	private static void check(String name, Object expected, Object actual) {
		if (expected == null ? actual == null : expected.equals(actual)) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name + ": expected " + expected + " but got " + actual);
		}
	}
}
