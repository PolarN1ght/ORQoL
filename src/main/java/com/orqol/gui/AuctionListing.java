package com.orqol.gui;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;

/** Server listings can occupy either half of a chest menu, even the player's hotbar. */
public final class AuctionListing {
	private AuctionListing() {}

	static boolean openOrRemove(String line) {
		return line.endsWith("Left-Click to Open Listing")
			|| line.endsWith("Shift-Click to Remove and Collect Item");
	}

	public static boolean matches(ItemStack stack) {
		var lore = stack.get(DataComponents.LORE);
		if (lore == null) return false;
		// Read the original footer first. Sale history has no click actions.
		boolean price = false, seller = false, status = false;
		for (var line : lore.lines().reversed()) {
			String text = line.getString().strip();
			if (openOrRemove(text) || text.endsWith("Shift-Click to View user's Auctions")) return true;
			if (text.startsWith("Price: ")) price = true;
			if (text.startsWith("Seller: ")) seller = true;
			if (text.startsWith("Time Left: ") || text.startsWith("Sold: ") || text.startsWith("Status: Auction ")) status = true;
			if (price && seller && status) return true;
		}
		return false;
	}
}
