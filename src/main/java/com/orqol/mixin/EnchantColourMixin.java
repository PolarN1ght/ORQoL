package com.orqol.mixin;

import com.orqol.blocks.OrqolGate;
import com.orqol.lang.Lang;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 附魔列表颜色归一化（从 1.0 以前的实现移植）。
 *
 * <p>Origin Realms 把附魔列表画成渐变色，而且**颜色有两条来源**：
 *
 * <ol>
 *   <li>绘制调用传进来的 ARGB 颜色（前面几行）；</li>
 *   <li>预构建字符序列里每个字形自带的 Style 颜色（后面的行）——Style 颜色优先，</li>
 * </ol>
 *
 * 所以只改绘制参数，后面几行不会变。这里两条都处理：
 * <ul>
 *   <li>序列重载：先用 {@link Lang#paintSequence} 把每个字形的颜色统一；</li>
 *   <li>所有 text / centeredText / textWithBackdrop 重载：再统一绘制颜色。</li>
 * </ul>
 *
 * 规则：{@code + <附魔>} → 橙 {@code FFAA00}；{@code + Available Slot} → 灰 {@code AAAAAA}；
 * 其它行（附魔槽计数、皮肤行、属性行）一律不动。
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class EnchantColourMixin {
	/** 序列重载：把字形自身的渐变颜色改掉（只改绘制参数无效的那几行）。 */
	/** 诊断：把每一次文本绘制（路径/文本/颜色）追加进 logs/orqol-tooltip.txt。 */
	private static void orqol$dump(String kind, String text, int colour) {
		Lang.dumpDraw(kind, text, colour);
	}

	@ModifyVariable(method = {
		"text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V",
		"text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
		"centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V"
	}, at = @At("HEAD"), argsOnly = true, index = 2)
	private FormattedCharSequence orqol$paintSequence(FormattedCharSequence text) {
		if (text == null || !OrqolGate.isOriginRealms()) {
			return text;
		}
		if (Lang.tooltipDump()) {
			orqol$dump("seq", Lang.sequenceText(text), 0);
		}
		return Lang.paintSequence(text);
	}

	@ModifyVariable(method = {
		"text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
		"text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V"
	}, at = @At("HEAD"), argsOnly = true, index = 5)
	private int orqol$componentColour(int colour, Font font, Component text) {
		if (Lang.tooltipDump()) {
			orqol$dump("comp", text == null ? null : text.getString(), colour);
		}
		return text == null ? colour : orqol$colour(text.getString(), colour);
	}

	@ModifyVariable(method = "centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
		at = @At("HEAD"), argsOnly = true, index = 5)
	private int orqol$centeredComponentColour(int colour, Font font, Component text) {
		return text == null ? colour : orqol$colour(text.getString(), colour);
	}

	@ModifyVariable(method = "textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V",
		at = @At("HEAD"), argsOnly = true, index = 6)
	private int orqol$backdropColour(int colour, Font font, Component text, int x, int y, int width) {
		return text == null ? colour : orqol$colour(text.getString(), colour);
	}

	@ModifyVariable(method = {
		"text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V",
		"text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)V",
		"centeredText(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V"
	}, at = @At("HEAD"), argsOnly = true, index = 5)
	private int orqol$stringColour(int colour, Font font, String text) {
		if (Lang.tooltipDump()) {
			orqol$dump("str", text, colour);
		}
		return orqol$colour(text, colour);
	}

	@ModifyVariable(method = {
		"text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V",
		"text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
		"centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V"
	}, at = @At("HEAD"), argsOnly = true, index = 5)
	private int orqol$sequenceColour(int colour, Font font, FormattedCharSequence text) {
		return text == null ? colour : orqol$colour(Lang.sequenceText(text), colour);
	}

	private static int orqol$colour(String text, int colour) {
		if (text == null || !OrqolGate.isOriginRealms()) {
			return colour;
		}
		return Lang.enchantColour(text, colour);
	}
}
