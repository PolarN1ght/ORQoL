package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.orqol.crafting.RecipeLookup;
import com.orqol.gui.BeyondTransition;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 画面过渡、查询中间页与交互请求确认窗。 */
@Mixin(Screen.class)
public abstract class ScreenOverlayMixin {
    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method =
        "extractRenderStateWithTooltipAndSubtitles(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V")
    private void orqol$dialogScope(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick,
            com.llamalad7.mixinextras.injector.wrapoperation.Operation<Void> original) {
        boolean dialog = (Object) this instanceof net.minecraft.client.gui.screens.dialog.DialogScreen<?>;
        if (dialog) com.linguafranca.DialogOverlay.enterDialogRender();
        try {
            original.call(graphics, mouseX, mouseY, tick);
        } finally {
            if (dialog) com.linguafranca.DialogOverlay.exitDialogRender();
        }
    }

	// 只替代背景这一层。保留后面的状态文字、区块进度、按钮，以及原版连接和超时逻辑。
	@WrapWithCondition(method = "extractRenderStateWithTooltipAndSubtitles", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/screens/Screen;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V"))
	private boolean orqol$vanillaBackground(Screen screen, GuiGraphicsExtractor graphics,
			int mouseX, int mouseY, float partialTick) {
		return !BeyondTransition.drawIfNeeded(screen, graphics);
	}

	// 26.3 的箱子底图和暗幕在 extractBackground 阶段已经画出，必须在此之前跳过整张中间页。
	@Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("HEAD"), cancellable = true)
	private void orqol$recipeProgress(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick, CallbackInfo ci) {
		if ((Object) this instanceof AbstractContainerScreen<?> container
				&& RecipeLookup.renderProgress(container, graphics)) {
			com.orqol.gui.RequestConfirmScreen.renderOverlay(graphics, mouseX, mouseY);
			ci.cancel();
		}
	}

	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$requestEsc(net.minecraft.client.input.KeyEvent event,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		if (event == null || !event.isEscape()) {
			return;
		}
		if (com.orqol.gui.RequestConfirmScreen.visible()) {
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
