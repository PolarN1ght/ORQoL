package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTextTooltip;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * tooltip 的**序列接缝**（照 lingua-franca 的 {@code TooltipTextMixin}）：
 * 在「文本行 → 客户端组件」这一步换字符，**逐字符保留 Style**（颜色/字体都在 Style 里），
 * 且发生在布局之前，宽度按译文重算。
 *
 * <p>为什么不继续在上游改 Component：上游重建会把「根样式白色 + 文字叶子灰色」这类结构压平，
 * 只能事后猜颜色；序列层换字符则颜色天然不变。
 */
@Mixin(ClientTooltipComponent.class)
public interface TooltipSequenceMixin {
	@Inject(
		method = "create(Lnet/minecraft/util/FormattedCharSequence;)Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipComponent;",
		at = @At("RETURN"),
		cancellable = true,
		require = 0
	)
	private static void orqol$create(FormattedCharSequence sequence,
			CallbackInfoReturnable<ClientTooltipComponent> cir) {
		if (sequence == null || !Lang.translationOn()) {
			return;
		}
		try {
			String text = sequenceText(sequence);
			if (com.orqol.config.OrqolConfig.get() != null
					&& com.orqol.config.OrqolConfig.get().uiProbe) {
				com.orqol.debug.UiProbe.dump("tooltip-seq", componentOf(sequence));
				if (text.contains("Cosmetic") || text.contains("Preview")) {
					org.slf4j.LoggerFactory.getLogger("ORQoL/TooltipProbe")
						.info("[ORQoL] tooltip-seq raw=\"{}\" styles={}", text, stylesOf(sequence));
				}
			}
		} catch (Throwable ignored) {
			// 探针失败不影响翻译
		}

		// 乐谱/歌本：服务器用颜色区分作品名与作者名；作者行在送翻译之前直接跳过。

		FormattedCharSequence translated = Lang.translateSequence(sequence);
		if (translated != null && translated != sequence) {
			cir.setReturnValue(new ClientTextTooltip(translated));
		}
	}

	private static String sequenceText(FormattedCharSequence sequence) {
		StringBuilder text = new StringBuilder();
		sequence.accept((index, style, codePoint) -> {
			text.appendCodePoint(codePoint);
			return true;
		});
		return text.toString();
	}

	private static String stylesOf(FormattedCharSequence sequence) {
		StringBuilder out = new StringBuilder();
		sequence.accept((index, style, codePoint) -> {
			int color = style == null || style.getColor() == null ? -1 : style.getColor().getValue();
			out.append(String.format("U+%04X#%06X ", codePoint, color & 0xFFFFFF));
			return true;
		});
		return out.toString();
	}

	private static Component componentOf(FormattedCharSequence sequence) {
		MutableComponent out = Component.empty();
		sequence.accept((index, style, codePoint) -> {
			out.append(Component.literal(new String(Character.toChars(codePoint)))
				.withStyle(style));
			return true;
		});
		return out;
	}
}
