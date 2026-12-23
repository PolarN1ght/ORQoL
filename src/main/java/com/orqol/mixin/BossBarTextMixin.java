package com.orqol.mixin;

import com.linguafranca.BossBarOverlay;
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
 * Boss 条名称的绘制接管点。
 *
 * <p>{@code BossHealthOverlay#extractRenderState} 用 {@code text(Font, Component, int, int, int)}
 * 画一次名称；这里在 HEAD 上把工作交给 {@link BossBarOverlay}，它画完（原文掩码 + 中文按原基线）
 * 就取消原绘制。不是 Boss 条字体的文本会在 {@code tryRender} 里立刻返回 false，等同于原版。
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class BossBarTextMixin {
	@Inject(
		method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private void orqol$bossBarText(Font font, Component text, int x, int y, int colour,
			CallbackInfo ci) {
		com.orqol.config.OrqolConfig config = com.orqol.config.OrqolConfig.get();
		if (config == null || !config.translationEnabled()
				|| !com.orqol.lang.Lang.translationOn()) {
			return;
		}
		if (TextTranslator.withChannel(Channel.BOSS_BAR,
				() -> BossBarOverlay.tryRenderBossBar((GuiGraphicsExtractor) (Object) this, font, text, x, y,
					colour, true))) {
			ci.cancel();
		}
	}
}
