package com.orqol.music;

import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * Finds the music sheet item the client currently knows about and extracts its server-side
 * {@code SheetLines}. The player is usually still holding the sheet while the composer dialog is
 * open, so this is a read-back of what the server actually stored, not a copy of the plan.
 */
public final class SheetCheck {
	public record Found(SheetLines.Sheet sheet, String where) {
	}

	private SheetCheck() {
	}

	/** Main hand first, then the rest of the inventory. */
	public static Found find() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			return null;
		}
		Found main = read(minecraft.player.getMainHandItem(), "主手");
		if (main != null) {
			return main;
		}
		int slot = 0;
		for (ItemStack stack : minecraft.player.getInventory()) {
			Found found = read(stack, "背包 " + slot);
			if (found != null) {
				return found;
			}
			slot++;
		}
		return null;
	}

	/** Only the main hand: used for the pre-import baseline, so an old sheet in the bag cannot
	 *  masquerade as the one being composed. */
	public static Found findHeld() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			return null;
		}
		return read(minecraft.player.getMainHandItem(), "主手");
	}

	public static Found read(ItemStack stack, String where) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) {
			return null;
		}
		String[] lines = {null};
		int[] tempo = {SheetLines.DEFAULT_TEMPO};
		walk(data.copyTag(), 0, lines, tempo);
		if (lines[0] == null || lines[0].isBlank()) {
			return null;
		}
		return new Found(SheetLines.parse(lines[0], tempo[0]), where);
	}

	private static void walk(CompoundTag tag, int depth, String[] lines, int[] tempo) {
		if (depth > 8) {
			return;
		}
		for (String key : tag.keySet()) {
			if (lines[0] == null && key.equalsIgnoreCase("SheetLines")) {
				String value = tag.getString(key).orElse(null);
				if (value != null && !value.isBlank()) {
					lines[0] = value;
				}
				continue;
			}
			if (key.equalsIgnoreCase("SheetTempo")) {
				Integer value = tag.getInt(key).orElse(null);
				if (value != null && value > 0) {
					tempo[0] = value;
				}
				continue;
			}
			CompoundTag nested = tag.getCompound(key).orElse(null);
			if (nested != null) {
				walk(nested, depth + 1, lines, tempo);
			}
		}
	}
}
