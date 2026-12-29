package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.client.RecipeTagRepair;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RecipeDisplayEntry.class)
public abstract class RecipeRequirementCodecMixin {
	// 仅配方书的可合成条件，不修改通用标签解码器或 Ingredient 的全局编解码器。
	@ModifyExpressionValue(method = "<clinit>", at = @At(value = "FIELD",
		target = "Lnet/minecraft/world/item/crafting/Ingredient;CONTENTS_STREAM_CODEC:Lnet/minecraft/network/codec/StreamCodec;"))
	private static StreamCodec<RegistryFriendlyByteBuf, Ingredient> orqol$recipeIngredient(
			StreamCodec<RegistryFriendlyByteBuf, Ingredient> codec) {
		return RecipeTagRepair.wrap(codec, Ingredient::of);
	}
}
