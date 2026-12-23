package com.orqol.mixin;

import com.linguafranca.Channel;
import com.linguafranca.TextTranslator;
import com.orqol.render.overlay.ToastOverlay;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 右上角通知弹窗的绘制接管点。
 *
 * <p>{@code AdvancementToast#extractRenderState} 用带影的
 * {@code text(Font, FormattedCharSequence, …)} 画标题行、{@code text(Font, Component, …)} 画副标题；
 * 两个入口都交给 {@link ToastOverlay}：只处理 {@code toast_1}/{@code toast_2} 位图字体的行，
 * 其余文本在 {@code tryRender*} 里立刻返回 false，等同于原版。
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class ToastTextMixin {
	@Inject(
		method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private void orqol$toastComponent(Font font, Component text, int x, int y, int colour,
			boolean shadow, CallbackInfo ci) {
		if (TextTranslator.withChannel(Channel.TOAST,
				() -> ToastOverlay.tryRenderComponent((GuiGraphicsExtractor) (Object) this, font, text,
					x, y, colour, shadow))) {
			ci.cancel();
		}
	}

	@Inject(
		method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private void orqol$toastSequence(Font font, FormattedCharSequence text, int x, int y,
			int colour, boolean shadow, CallbackInfo ci) {
		if (TextTranslator.withChannel(Channel.TOAST,
				() -> ToastOverlay.tryRenderSequence((GuiGraphicsExtractor) (Object) this, font, text,
					x, y, colour, shadow))) {
			ci.cancel();
		}
	}
}
