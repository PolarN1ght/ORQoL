package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.client.RecipeTagRepair;
import net.minecraft.core.HolderSet;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SlotDisplay.TagSlotDisplay.class)
public abstract class RecipeSlotTagMixin {
	@ModifyExpressionValue(method = "<clinit>", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/codec/ByteBufCodecs;holderSet(Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/network/codec/StreamCodec;"))
	private static StreamCodec<RegistryFriendlyByteBuf, HolderSet<Item>> orqol$slotTag(
			StreamCodec<RegistryFriendlyByteBuf, HolderSet<Item>> codec) {
		return RecipeTagRepair.wrap(codec, tag -> tag);
	}
}
