package com.orqol.mixin;

import com.orqol.crafting.OrqolRecipeContents;
import com.orqol.crafting.RecipeBookCrafting;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Records the same stacks as vanilla's item-only counts, but keyed by full recipe-book identity.
 * {@code RecipeBookCrafting} then uses these counts for component-aware craftability.
 */
@Mixin(StackedItemContents.class)
public abstract class StackedItemContentsMixin implements OrqolRecipeContents {
	@Unique
	private Map<String, Integer> orqol$identityCounts;

	@Inject(method = "accountStack(Lnet/minecraft/world/item/ItemStack;I)V", at = @At("HEAD"))
	private void orqol$accountIdentity(ItemStack stack, int maxCount, CallbackInfo ci) {
		if (stack.isEmpty()) {
			return;
		}
		int counted = Math.min(maxCount, stack.getCount());
		if (counted > 0) {
			orqol$identityCounts().merge(RecipeBookCrafting.identityOf(stack), counted, Integer::sum);
		}
	}

	@Inject(method = "clear", at = @At("HEAD"))
	private void orqol$clearIdentities(CallbackInfo ci) {
		if (orqol$identityCounts != null) {
			orqol$identityCounts.clear();
		}
	}

	@Override
	public Map<String, Integer> orqol$identityCounts() {
		if (orqol$identityCounts == null) {
			orqol$identityCounts = new HashMap<>();
		}
		return orqol$identityCounts;
	}
}
