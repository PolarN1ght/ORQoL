package com.orqol.mixin;

import com.orqol.chat.ChatNameHint;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.List;

/** 在原版完成翻译、折行或实体信息筛选后追加。若别的控件接管了悬停，则保留它自己的提示。 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class ChatNameTooltipMixin implements ChatNameHint {
	@Shadow private Style hoveredTextStyle;
	@Unique private Style orqol$dmNameStyle;

	@Override public void orqol$markDmName(Style style) {
		orqol$dmNameStyle = style;
	}

	@ModifyArg(method = "componentHoverEffect", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;setTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V"), index = 1)
	private List<FormattedCharSequence> orqol$dmText(List<FormattedCharSequence> lines) {
		return orqol$dmNameStyle != null && orqol$dmNameStyle == hoveredTextStyle
			? ChatNameHint.append(lines, ChatNameHint.HINT.getVisualOrderText()) : lines;
	}

	@ModifyArg(method = "componentHoverEffect", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;setComponentTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V"), index = 1)
	private List<Component> orqol$dmEntity(List<Component> lines) {
		return orqol$dmNameStyle != null && orqol$dmNameStyle == hoveredTextStyle
			? ChatNameHint.append(lines, ChatNameHint.HINT) : lines;
	}
}
