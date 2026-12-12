package com.orqol.mixin;

import com.orqol.render.overlay.WorldTooltipOverlay;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 给 {@code Hud.extractTitle} 里 subtitle 那一次 {@code textWithBackdrop} 开上下文窗口。
 *
 * <p>ordinal = 1 是 subtitle（跨在屏幕中央、2 倍缩放画的那条）；ordinal 0 是 title 本身。
 * 只有窗口内 {@link WorldTooltipOverlay} 才会尝试接管，其余每帧只剩一次静态 int 读取。
 */
@Mixin(Hud.class)
public abstract class HudSubtitleContextMixin {
	private static final String DRAW =
		"Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop(Lnet/minecraft/client/gui/Font;"
			+ "Lnet/minecraft/network/chat/Component;IIII)V";

	@Inject(method = "extractTitle",
		at = @At(value = "INVOKE", target = DRAW, ordinal = 1), require = 0)
	private void orqol$enterSubtitle(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		WorldTooltipOverlay.enter();
	}

	@Inject(method = "extractTitle",
		at = @At(value = "INVOKE", target = DRAW, ordinal = 1, shift = At.Shift.AFTER), require = 0)
	private void orqol$exitSubtitle(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		WorldTooltipOverlay.exit();
	}

	@Inject(method = "extractTitle", at = @At("RETURN"), require = 0)
	private void orqol$resetSubtitle(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		WorldTooltipOverlay.reset();
	}
}
