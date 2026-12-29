package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.client.RecipeTagRepair;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundRecipeBookAddPacket;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientboundRecipeBookAddPacket.Entry.class)
public abstract class RecipeBookEntryMixin {
	@ModifyExpressionValue(method = "<clinit>", at = @At(value = "FIELD",
		target = "Lnet/minecraft/world/item/crafting/display/RecipeDisplayEntry;STREAM_CODEC:Lnet/minecraft/network/codec/StreamCodec;"))
	private static StreamCodec<RegistryFriendlyByteBuf, RecipeDisplayEntry> orqol$bookEntry(
			StreamCodec<RegistryFriendlyByteBuf, RecipeDisplayEntry> codec) {
		return RecipeTagRepair.bookEntry(codec);
	}
}
