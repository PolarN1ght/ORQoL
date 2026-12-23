package com.orqol.mixin;

import com.orqol.crafting.RecipeBookCrafting;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Replaces the single recipe-book craftability test with the component-aware one. The rest of
 * {@code selectRecipes} (selection/filter bookkeeping) is untouched.
 */
@Mixin(RecipeCollection.class)
public abstract class RecipeCollectionMixin {
	@Redirect(
		method = "selectRecipes",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/item/crafting/display/RecipeDisplayEntry;canCraft"
				+ "(Lnet/minecraft/world/entity/player/StackedItemContents;)Z")
	)
	private boolean orqol$craftableWithCustomItems(RecipeDisplayEntry entry, StackedItemContents contents) {
		return RecipeBookCrafting.canCraft(entry, contents);
	}
}
