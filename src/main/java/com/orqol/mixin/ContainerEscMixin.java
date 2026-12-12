package com.orqol.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 容器界面（背包/箱子/商店）里：邀请弹窗打开时，ESC 先关弹窗，不关容器界面。 */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerEscMixin {
	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$containerEsc(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (event == null || !event.isEscape()) {
			return;
		}
		if (com.orqol.gui.RequestConfirmScreen.active()) {
			com.orqol.gui.RequestConfirmScreen.dismiss();
			cir.setReturnValue(true);
		}
	}
}
