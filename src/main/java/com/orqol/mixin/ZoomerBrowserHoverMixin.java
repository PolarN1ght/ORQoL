package com.orqol.mixin;

import com.orqol.render.CaptureNetPreview;
import com.orqol.render.TokenTryOn;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Browser entries come from Item Zoomer's optional providers, independently of container slots. */
@Pseudo
@Mixin(targets = {"com.imeetake.itemzoomer.compat.ReiHoveredStackProvider",
	"com.imeetake.itemzoomer.compat.JeiHoveredStackProvider"}, remap = false)
abstract class ZoomerBrowserHoverMixin {
	@Inject(method = "getHoveredStack(DD)Lnet/minecraft/world/item/ItemStack;", at = @At("RETURN"), require = 0)
	private void orqol$browserToken(double x, double y, CallbackInfoReturnable<ItemStack> cir) {
		CaptureNetPreview.hover(cir.getReturnValue());
		TokenTryOn.hover(cir.getReturnValue());
	}
}
