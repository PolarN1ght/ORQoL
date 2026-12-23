package com.orqol.stash;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

final class WardrobeSelfTest {
	private static final String EQUIP = "\uE100 - Left-Click to Equip";
	private static final String UNEQUIP = "\uE100 - Left-Click to Unequip";
	private static final String PREVIEW = "\uE101 - Right-Click to Preview";
	private static final String LOCK = "\uA464 Unlock it by opening cosmetic keys";

	static void run() {
		net.minecraft.SharedConstants.tryDetectVersion();
		net.minecraft.server.Bootstrap.bootStrap();
		Items.PAPER.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
		check("已拥有: ✔".equals(TooltipSupport.ownership(true).getString()), "owned");
		check("已拥有: ✘".equals(TooltipSupport.ownership(false).getString()), "locked");
		check(TooltipSupport.ownership(null).getString().contains("待同步"), "no false negative");
		check(CosmeticLore.key("Bamboo Hat").isEmpty(), "ordinary names");
		check(!CosmeticLore.key("ꑶ Electric Guitar").equals(CosmeticLore.key("ꑳ Electric Guitar")), "rarities");
		check(CosmeticLore.isCosmetic("Linked Gesture: Raven Hover\nRedeem this cosmetic at\nCosmo's Cosmetics store!",
			"originrealms:fallen_raven_wings_token"), "linked gesture");
		check(!CosmeticLore.isCosmetic("Redeem this finish at Cosmo's Cosmetics store!", null), "finish");
		check(!CosmeticLore.isCosmetic("Redeem this instrument", "originrealms:organ_gesture_token"), "gesture");
		check(CosmeticLore.isCosmetic("Redeem this instrument", "originrealms:accordion_token"), "instrument");
		check(CosmeticLore.wardrobeState(PREVIEW) == null, "unknown preview");
		check(CosmeticLore.wardrobeState(EQUIP + PREVIEW + LOCK) == null, "conflicting hints");
		check(CosmeticLore.wardrobeState("Left-Click to Withdraw") == null, "withdrawal screen");

		var font = new FontDescription.Resource(Identifier.parse("minecraft:menus/wardrobe/home"));
		var home = WardrobeSync.identify(Component.literal("\ue002\ue000").withStyle(Style.EMPTY.withFont(font)));
		var title = Component.literal("\ue004").withStyle(Style.EMPTY.withFont(font))
			.append(Component.literal("1/8")).append(Component.literal("\ue00c\ue06a"));
		var hats = WardrobeSync.identify(title);
		check(hats != null && hats.all() && hats.follows(home) && hats.nextButton().equals("Next page"), "hats");
		check(WardrobeSync.identify(Component.literal(title.getString())) == null, "wrong font");
		check(WardrobeSync.parse("\ue004\ue04e", "1/2") == null, "withdraw tokens");
		check(!WardrobeSync.parse("\ue006\ue064", "1/1").all(), "restricted");
		check(WardrobeSync.parse("\ue008", "5/4") == null, "impossible page");
		check(!hats.follows(hats), "replayed page");
		var previous = home;
		int[] totals = {8, 6, 5, 4};
		for (int tab = 0; tab < totals.length; tab++) {
			for (int i = 1; i <= totals[tab]; i++) {
				var next = WardrobeSync.parse((char) (0xE004 + 2 * tab) + "\ue00c", i + "/" + totals[tab]);
				check(next.follows(previous), "page order");
				previous = next;
			}
		}
		check(previous.nextButton() == null, "end");
		var grid = new ArrayList<>(Collections.nCopies(90, ItemStack.EMPTY));
		grid.set(39, item("Cosmetics"));
		check(!WardrobeSync.inspect(home, grid, 54).ready(), "unrelated store button");
		grid.set(40, item("Cosmetics", "Browse your hats, back swags,", "props and balloons"));
		check(WardrobeSync.inspect(home, grid, 54).index() == 40, "verified entry");
		grid.set(10, item("Back Swags"));
		grid.set(27, item("ꑲ EDM Headset", UNEQUIP, PREVIEW));
		grid.set(28, item("ꑵ Marauder Skull", "• Marauder Skull (Gold) (Locked)", EQUIP, PREVIEW));
		grid.set(29, item("ꑲ Angelic Halo", LOCK, "Left-Click to Open Shop", PREVIEW));
		grid.set(59, item("Next page"));
		grid.set(61, item("Filter by", "• All", "• Common"));
		grid.set(62, item("Sort by", "• Owned First", "• Alphabetical"));
		grid.set(65, item("ꑲ Example", EQUIP, PREVIEW));
		var partial = WardrobeSync.inspect(hats, grid, 54);
		check(!partial.ready() && partial.entries().size() == 3, "partial page and inventory");
		check(partial.entries().get("ꑲ edm headset"), "equipped");
		check(partial.entries().get("ꑵ marauder skull"), "locked variant");
		check(!partial.entries().get("ꑲ angelic halo"), "locked");
		for (int i = 30; i < 54; i++) grid.set(i, item("ꑳ Hat " + i, EQUIP, PREVIEW));
		var full = WardrobeSync.inspect(hats, grid, 54);
		check(full.ready() && full.index() == 59, "verified footer");
		check(WardrobeSync.inspect(new WardrobeSync.Page(0, 8, 8, true), grid, 54).index() == 10, "next tab");
		grid.set(62, ItemStack.EMPTY);
		check(!WardrobeSync.inspect(hats, grid, 54).ready(), "no unverified inventory clicks");
		System.out.println("wardrobe checks passed");
	}

	private static ItemStack item(String name, String... lines) {
		var stack = new ItemStack(Items.PAPER);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
		stack.set(DataComponents.LORE, new ItemLore(List.of(lines).stream().<Component>map(Component::literal).toList()));
		return stack;
	}

	private static void check(boolean value, String label) {
		if (!value) throw new AssertionError(label);
	}
}
