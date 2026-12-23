package com.orqol.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.orqol.gui.RequestConfirmScreen;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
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
	@Unique private boolean orqol$ignoredByEscape;

	@Inject(method = "keyPress", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$popupEsc(long window, int key, KeyEvent event, CallbackInfo ci) {
		if (event == null) {
			return;
		}
		if (event.isEscape() && orqol$ignoredByEscape) {
			orqol$ignoredByEscape = key == InputConstants.REPEAT;
			if (orqol$ignoredByEscape) {
				ci.cancel();
				return;
			}
		}
		if (key != InputConstants.RELEASE && RequestConfirmScreen.visible()) {
			if (event.isEscape()) {
				RequestConfirmScreen.dismiss();
				orqol$ignoredByEscape = true;
			}
			// 防止回车确认下层的上架或搜索，也不要让快捷键操作背包。
			if (event.key() < InputConstants.KEY_F1 || event.key() > InputConstants.KEY_F12) ci.cancel();
			return;
		}
		if (com.orqol.gui.NavigatorReturn.repeat(key, event)
				|| com.orqol.crafting.RecipeLookup.key(window, key, event)) ci.cancel();
	}
}
