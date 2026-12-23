package com.orqol.stash;

import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.minecraft.network.chat.Component;
import java.util.List;

/** Registers the tooltip features ported from OR Stash. */
public final class StashTooltips {
	private StashTooltips() {
	}

	public static void register() {
		WardrobeSync.register();
		ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> {
			// Keep OR Stash's order (PricePerItem, GestureLore, SpecialColorLore) and insert every
			// line after the price line, or at the end when the item has no price.
			int index = Math.min(TooltipSupport.afterPriceLine(lines), lines.size());
			index = insert(lines, index, PricePerItem.line(stack, lines));
			Component cosmetic = CosmeticLore.line(stack);
			index = insert(lines, index, cosmetic != null ? cosmetic : GestureLore.line(stack, lines));
			insert(lines, index, SpecialColorLore.line(stack, lines));
		});
	}

	private static int insert(List<Component> lines, int index, Component line) {
		if (line == null) {
			return index;
		}
		lines.add(Math.min(index, lines.size()), line);
		return index + 1;
	}
}
