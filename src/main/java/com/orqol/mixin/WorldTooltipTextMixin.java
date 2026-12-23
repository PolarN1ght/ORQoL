package com.orqol.mixin;

import com.linguafranca.BlockTooltipOverlay;
import com.linguafranca.Channel;
import com.linguafranca.TextTranslator;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 世界内 2× 方块提示框的接管点：subtitle 走 {@code textWithBackdrop}。
 *
 * <p>参数里最后那个 int 是文字颜色（含 alpha）；中文重绘要用它的 alpha 保持淡入淡出。
 * 不是 OR 的多行提示框（字体不匹配）时 {@code tryRender} 直接返回 false，等同于原版。
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class WorldTooltipTextMixin {
	@Inject(
		method = "textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private void orqol$worldTooltip(Font font, Component text, int x, int y, int width, int colour,
			CallbackInfo ci) {
		if (TextTranslator.withChannel(Channel.WORLD,
				() -> BlockTooltipOverlay.tryRenderSubtitle((GuiGraphicsExtractor) (Object) this,
					font, text, colour))) {
			ci.cancel();
		}
	}
}
