package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.orqol.render.CaptureNetPreview;
import com.orqol.render.TokenTryOn;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep Item Zoomer's layout, hold suppression, delay and tooltip. Replace just its picture. */
@Pseudo
@Mixin(targets = "com.imeetake.itemzoomer.render.ZoomedItemRenderer", remap = false)
abstract class ZoomerPreviewMixin {
	@Inject(method = "doRender0", at = @At("HEAD"), require = 0)
	private static void orqol$beginHover(CallbackInfo ci) {
		TokenTryOn.hover(null);
		CaptureNetPreview.hover(null);
	}

	// Zoomer checks the actual slot before asking JEI/REI. Ignore cached tooltips and fading copies.
	@ModifyExpressionValue(method = "doRender0", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/inventory/Slot;getItem()Lnet/minecraft/world/item/ItemStack;"))
	private static ItemStack orqol$slotHover(ItemStack stack, @Local(argsOnly = true) Screen screen) {
		CaptureNetPreview.hover(stack);
		if (screen instanceof AbstractContainerScreen<?> container
				&& container.getMenu() instanceof ChestMenu menu && menu.containerId > 0) {
			TokenTryOn.hoverAuction(stack);
		}
		return stack;
	}

	@ModifyArg(method = "renderZoomedItem(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIILnet/minecraft/world/item/ItemStack;"
		+ "Lcom/imeetake/itemzoomer/config/ItemZoomerConfig;Lnet/minecraft/client/renderer/item/ItemStackRenderState;F)V",
		require = 0, index = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState;addPicturesInPictureState(Lnet/minecraft/client/renderer/state/gui/pip/PictureInPictureRenderState;)V"))
	private static PictureInPictureRenderState orqol$tryOn(PictureInPictureRenderState picture,
			@Local(argsOnly = true) ItemStack stack) {
		var net = CaptureNetPreview.preview(picture, stack);
		return net == picture ? TokenTryOn.preview(picture, stack) : net;
	}
}
