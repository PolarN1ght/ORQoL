package com.orqol.mixin;

import com.orqol.render.overlay.ToastOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 给通知弹窗的两次文字绘制（标题行 + 副标题）开上下文窗口，理由同
 * {@link BossHealthOverlayContextMixin}：窗口外不查缓存、不做任何解析。
 */
@Mixin(AdvancementToast.class)
public abstract class AdvancementToastContextMixin {
	private static final String DRAW_COMPONENT =
		"Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V";
	private static final String DRAW_SEQUENCE =
		"Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V";

	@Inject(method = "extractRenderState", at = @At(value = "INVOKE", target = DRAW_COMPONENT), require = 0)
	private void orqol$enterToastComponent(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, long time, CallbackInfo ci) {
		ToastOverlay.enter();
	}

	@Inject(method = "extractRenderState",
		at = @At(value = "INVOKE", target = DRAW_COMPONENT, shift = At.Shift.AFTER), require = 0)
	private void orqol$exitToastComponent(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, long time, CallbackInfo ci) {
		ToastOverlay.exit();
	}

	@Inject(method = "extractRenderState", at = @At(value = "INVOKE", target = DRAW_SEQUENCE), require = 0)
	private void orqol$enterToastSequence(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, long time, CallbackInfo ci) {
		ToastOverlay.enter();
	}

	@Inject(method = "extractRenderState",
		at = @At(value = "INVOKE", target = DRAW_SEQUENCE, shift = At.Shift.AFTER), require = 0)
	private void orqol$exitToastSequence(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, long time, CallbackInfo ci) {
		ToastOverlay.exit();
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"), require = 0)
	private void orqol$resetToast(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, long time, CallbackInfo ci) {
		ToastOverlay.reset();
	}
}
