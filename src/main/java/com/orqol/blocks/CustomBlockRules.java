package com.orqol.blocks;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;

/**
 * Client-side interaction rules for Origin Realms custom blocks.
 *
 * <p>Origin Realms builds its decorative blocks out of note blocks; hitting one would normally play
 * a note, which is undesirable on furniture. The upstream custom block list marks the few blocks that
 * <em>are</em> meant to be clickable (e.g. {@code plant_box}).
 *
 * <p>Unlike the original mod, an untouched vanilla note block (default instrument/note/powered) keeps
 * normal behaviour, so player-placed note blocks still work.
 */
public final class CustomBlockRules {
	private CustomBlockRules() {
	}

	/**
	 * @param knownCustom       the state was found in the custom block list
	 * @param intractable       that entry is meant to be clickable
	 * @param vanillaDefaultRef the state is exactly a vanilla default note block
	 */
	public static boolean shouldSwallowInteraction(boolean knownCustom, boolean intractable, boolean vanillaDefaultRef) {
		if (knownCustom) {
			return !intractable;
		}
		return !vanillaDefaultRef;
	}

	/** Buckets that need the server's normal right-click on a fishing barrel. */
	public static boolean isFishingBarrelBucket(ItemStack stack, String polymerId) {
		// OR sends custom fish such as originrealms:bass_bucket as vanilla cod buckets.
		if (stack.is(Items.WATER_BUCKET) || stack.is(Items.COD_BUCKET) || stack.is(Items.SALMON_BUCKET)
				|| stack.is(Items.PUFFERFISH_BUCKET) || stack.is(Items.TROPICAL_FISH_BUCKET)) {
			return true;
		}
		// A different custom item can use the empty bucket as a carrier.
		if (polymerId == null) {
			return stack.is(Items.BUCKET);
		}
		return polymerId.equals("minecraft:bucket") || polymerId.equals("originrealms:bucket")
			|| polymerId.endsWith(":water_bucket") || polymerId.endsWith("/water_bucket");
	}

	/**
	 * Whether a swallowed interaction should instead fall through to the held item.
	 *
	 * <p>Vanilla note blocks eat a right-click: {@code useWithoutItem} tunes the note and returns
	 * {@code SUCCESS}, so the held block is never placed. On Origin Realms every decorative block is a
	 * note block, which makes it impossible to place blocks against furniture. When the player holds
	 * something, the interaction is passed through to the item ({@code BlockItem#useOn} and friends)
	 * instead of being consumed.
	 *
	 * @param swallow    the interaction would normally be swallowed (a custom, non-clickable block)
	 * @param holdingItem the interacting hand holds a non-empty stack
	 * @param enabled    the user setting is on
	 */
	public static boolean shouldPassToHeldItem(boolean swallow, boolean holdingItem, boolean enabled) {
		return enabled && swallow && holdingItem;
	}

	/**
	 * Whether the client's own answer to a right-click leaves room for a placement.
	 *
	 * <p>{@code SUCCESS} means a block took the click for itself - a chest or a workbench opened, a
	 * note block played a note. Origin Realms's custom block items are Polymer sticks, so a click that
	 * is really going to place something comes back as {@code PASS}: the client could not do it, the
	 * server will. Predicting a block after {@code SUCCESS} is what put a ghost block next to every
	 * menu.
	 */
	public static boolean resultAllowsPlacement(net.minecraft.world.InteractionResult result) {
		return result == null || !result.consumesAction();
	}

	/**
	 * Whether a right-click on this block can end with a block being placed, i.e. whether the instant
	 * preview is allowed to draw anything.
	 *
	 * <p>Right-clicking a workbench, a chest or an Origin Realms workstation with a block in hand
	 * <em>opens or uses</em> that block; nothing gets placed, and predicting a placement left a ghost
	 * block floating next to the menu for a few seconds. A block that has a block entity is handled by
	 * its own menu, and a note block furniture piece is only pass-through when it is decorative - the
	 * clickable ones (workstations, plant boxes) consume it.
	 *
	 * @param hasBlockEntity   the clicked state owns a block entity (chest, furnace, ...)
	 * @param noteBlock        the clicked state is a note block, i.e. possibly server furniture
	 * @param knownCustom      that state is in the custom block list
	 * @param intractable      that entry is meant to be clickable
	 * @param vanillaDefaultRef the state is exactly a vanilla default note block
	 */
	public static boolean canPredictPlacement(boolean hasBlockEntity, boolean noteBlock, boolean knownCustom,
			boolean intractable, boolean vanillaDefaultRef) {
		if (hasBlockEntity) {
			return false;
		}
		if (!noteBlock) {
			return true;
		}
		return shouldSwallowInteraction(knownCustom, intractable, vanillaDefaultRef);
	}

	public static boolean isVanillaDefaultState(BlockState state) {
		return state.getValue(NoteBlock.INSTRUMENT) == NoteBlockInstrument.HARP
			&& state.getValue(NoteBlock.NOTE) == 0
			&& !state.getValue(NoteBlock.POWERED);
	}
}
