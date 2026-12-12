package com.orqol.mixin;

import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 全局 ESC 拦截：邀请弹窗活动时，ESC 先关闭弹窗，不让当前界面（背包/箱子）被关掉。
 *
 * <p>挂在 {@code KeyboardHandler#keyPress} 的入口，比 {@code Screen#keyPressed} 更靠前。
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerOverlayMixin {
	@Inject(method = "keyPress", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$popupEsc(long window, int key, KeyEvent event, CallbackInfo ci) {
		if (event == null) {
			return;
		}
		boolean active = com.orqol.gui.RequestConfirmScreen.active();
		if (event.key() != 256 || !active) {
			return;
		}
		com.orqol.gui.RequestConfirmScreen.dismiss();
		com.orqol.gui.RequestConfirmScreen.holdScreenClose();
		ci.cancel();
	}
}
