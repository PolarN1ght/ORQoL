package com.orqol.mixin;

import com.orqol.render.TokenTryOn;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only the actual REI provider may opt in. A hovered inventory slot takes a different path. */
@Pseudo
@Mixin(targets = "com.imeetake.itemzoomer.compat.ReiHoveredStackProvider", remap = false)
abstract class ZoomerReiHoverMixin {
	@Inject(method = "getHoveredStack(DD)Lnet/minecraft/world/item/ItemStack;", at = @At("RETURN"), require = 0)
	private void orqol$reiToken(double x, double y, CallbackInfoReturnable<ItemStack> cir) {
		TokenTryOn.hover(cir.getReturnValue());
	}
}
