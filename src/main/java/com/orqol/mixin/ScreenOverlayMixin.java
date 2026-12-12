package com.orqol.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 交互请求确认窗的绘制入口（任意界面之上，ESC 暂停菜单除外）。 */
@Mixin(Screen.class)
public abstract class ScreenOverlayMixin {
	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$requestEsc(net.minecraft.client.input.KeyEvent event,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		if (event == null || event.key() != 256) {
			return;
		}
		if (com.orqol.gui.RequestConfirmScreen.active()) {
			com.orqol.gui.RequestConfirmScreen.dismiss();   // 先关弹窗，背包/界面保持打开
			cir.setReturnValue(true);
		}
	}
	@Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("TAIL"), require = 0)
	private void orqol$requestOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick, CallbackInfo ci) {
		if (com.orqol.gui.RequestConfirmScreen.isPausedScreen(this)) {
			return;
		}
		com.orqol.gui.RequestConfirmScreen.renderOverlay(graphics, mouseX, mouseY);
	}
}
