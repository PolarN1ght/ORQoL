package com.orqol.mixin;

import com.orqol.lang.TextMask;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 零偏移掩码的字形拦截点（移植 lingua-franca 的 {@code WynnDialogueTextDrawerMixin}）。
 *
 * <p>文本在真正提交字形时会走到 {@code Font$PreparedTextBuilder#accept(int, Style, BakedGlyph)}；
 * 带 {@link TextMask} 标记的字形在这里只推进 {@code x}、返回 {@code true} 表示「已处理」，
 * 于是字形不绘制但宽度照算——排版、负空格、unicode 补位全部零偏移。
 *
 * <p>性能：非掩码文本每字形只多一次 {@code getInsertion()} 的 null 判断；没有任何掩码时
 * 整条链等同原版。
 */
@Mixin(targets = "net.minecraft.client.gui.Font$PreparedTextBuilder")
public abstract class PreparedTextMaskMixin {
	@Shadow
	private float x;

	@Inject(
		method = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private void orqol$hideMaskedGlyph(int index, Style style, BakedGlyph glyph,
			CallbackInfoReturnable<Boolean> cir) {
		if (!TextMask.isMasked(style)) {
			return;
		}
		this.x += glyph.info().getAdvance(style.isBold());
		cir.setReturnValue(true);
	}
}
