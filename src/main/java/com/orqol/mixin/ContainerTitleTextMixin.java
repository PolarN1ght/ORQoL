package com.orqol.mixin;

import com.orqol.render.overlay.ContainerTitleOverlay;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 容器标题的重绘接管点（P2）。只在 {@link ContainerTitleOverlay} 的上下文窗口内生效，
 * 窗口外等同原版；开关 {@code containerTitleOverlay} 默认关闭。
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class ContainerTitleTextMixin {
	@Inject(
		method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private void orqol$containerTitle(Font font, Component text, int x, int y, int colour,
			boolean shadow, CallbackInfo ci) {
		if (ContainerTitleOverlay.tryRender((GuiGraphicsExtractor) (Object) this, font, text, x, y,
				colour, shadow)) {
			ci.cancel();
		}
	}
}
