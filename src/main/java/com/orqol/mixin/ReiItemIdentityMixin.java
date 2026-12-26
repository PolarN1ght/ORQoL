package com.orqol.mixin;

import com.orqol.crafting.BrowserItems;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.api.common.entry.comparison.ComparisonContext;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A REI comparator alone cannot match different carriers and cannot stop REI retrying
 * a failed search with a component-free stack. Keep its exact (storage) comparison intact.
 */
@Pseudo
@Mixin(targets = "me.shedaniel.rei.plugin.client.entry.ItemEntryDefinition", remap = false)
abstract class ReiItemIdentityMixin {
	@ModifyVariable(method = "tryGetItemStackToolTip", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
	private ItemStack orqol$recipeTooltip(ItemStack stack) {
		return BrowserItems.forTooltip(stack);
	}

	@Inject(method = "hash(Lme/shedaniel/rei/api/common/entry/EntryStack;Lnet/minecraft/world/item/ItemStack;Lme/shedaniel/rei/api/common/entry/comparison/ComparisonContext;)J",
			at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$recipeHash(EntryStack<ItemStack> entry, ItemStack stack, ComparisonContext context,
			CallbackInfoReturnable<Long> result) {
		if (!context.isFuzzy()) return;
		String key = BrowserItems.recipeKey(stack);
		if (key != null) result.setReturnValue(0x4f52000000000000L ^ Integer.toUnsignedLong(key.hashCode()));
	}

	@Inject(method = "equals(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lme/shedaniel/rei/api/common/entry/comparison/ComparisonContext;)Z",
			at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$recipeEquals(ItemStack a, ItemStack b, ComparisonContext context,
			CallbackInfoReturnable<Boolean> result) {
		if (!context.isFuzzy()) return;
		String first = BrowserItems.recipeKey(a), second = BrowserItems.recipeKey(b);
		if (first != null || second != null) result.setReturnValue(first != null && first.equals(second));
	}

	@Inject(method = "wildcard(Lme/shedaniel/rei/api/common/entry/EntryStack;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;",
			at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$keepRecipeIdentity(EntryStack<ItemStack> entry, ItemStack stack, CallbackInfoReturnable<ItemStack> result) {
		if (BrowserItems.searchKey(stack) != null) result.setReturnValue(stack.copyWithCount(1));
	}

	@Inject(method = "getIdentifier(Lme/shedaniel/rei/api/common/entry/EntryStack;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/resources/Identifier;",
			at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$recipeIdentifier(EntryStack<ItemStack> entry, ItemStack stack, CallbackInfoReturnable<Identifier> result) {
		String key = BrowserItems.searchKey(stack);
		if (key != null && key.startsWith("originrealms:")) result.setReturnValue(Identifier.parse(key));
	}
}
