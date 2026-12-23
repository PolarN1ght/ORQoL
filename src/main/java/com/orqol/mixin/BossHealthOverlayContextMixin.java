package com.orqol.mixin;

import com.linguafranca.BossBarOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 给 Boss 条名称那一次绘制开一个上下文窗口。
 *
 * <p>没有这个门控，{@code GuiGraphicsExtractor#text(Font, Component, …)} 这个重载会被全游戏
 * 几十处调用，每次都要进解析缓存判断一遍——非 Boss 条文本会不停把 16 条缓存挤爆。
 * 有了窗口，窗口外只多一次静态 int 读取（{@link BossBarOverlay#isRendering()} 里的 depth）。
 */
@Mixin(BossHealthOverlay.class)
public abstract class BossHealthOverlayContextMixin {
	private static final String DRAW_TEXT =
		"Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V";

	@Inject(method = "extractRenderState", at = @At(value = "INVOKE", target = DRAW_TEXT), require = 0)
	private void orqol$enterBossBar(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		BossBarOverlay.enterBossBar();
	}

	@Inject(method = "extractRenderState",
		at = @At(value = "INVOKE", target = DRAW_TEXT, shift = At.Shift.AFTER), require = 0)
	private void orqol$exitBossBar(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		BossBarOverlay.exitBossBar();
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"), require = 0)
	private void orqol$resetBossBar(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		BossBarOverlay.resetBossBarDepth();
	}
}
