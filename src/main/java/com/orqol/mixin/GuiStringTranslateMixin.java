package com.orqol.mixin;

import com.linguafranca.TextTranslator;
import com.linguafranca.core.TermFix;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 完全对齐 LF 的 {@code GuiTextTermMixin}：**绘制接缝不做整句翻译**，只做术语修正与样式守卫。
 *
 * <p>服务器列表的副标题 / MOTD、面板说明这类「自己画字」的界面，LF 不翻译——
 * 只经 {@link TermFix#guard} 替换已知错译术语，因此**原始 § 颜色码完整保留**。
 * 之前这里按整句重画，把 §颜色 丢了（用户实测服务器列表掉色），与 LF 不一致。
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class GuiStringTranslateMixin {
	/** 仅在 tooltip 绘制期间允许替换 Component，避免影响 OR 自绘界面。 */
	private static final ThreadLocal<Boolean> IN_TOOLTIP = ThreadLocal.withInitial(() -> Boolean.FALSE);

	@Inject(method = "setTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V",
		at = @At("HEAD"), require = 0)
	private void orqol$tooltipOn1(CallbackInfo ci) {
		IN_TOOLTIP.set(Boolean.TRUE);
	}

	@Inject(method = "setTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V",
		at = @At("RETURN"), require = 0)
	private void orqol$tooltipOff1(CallbackInfo ci) {
		IN_TOOLTIP.set(Boolean.FALSE);
	}

	@Inject(method = "setComponentTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V",
		at = @At("HEAD"), require = 0)
	private void orqol$tooltipOn2(CallbackInfo ci) {
		IN_TOOLTIP.set(Boolean.TRUE);
	}

	@Inject(method = "setComponentTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V",
		at = @At("RETURN"), require = 0)
	private void orqol$tooltipOff2(CallbackInfo ci) {
		IN_TOOLTIP.set(Boolean.FALSE);
	}

	/**
	 * OR 的自绘 tooltip / 面板文字走 {@code text(Font, Component, …)}，不经过 tooltip 序列。
	 * 这里用 LF 的组件翻译（保留每个叶子的 Style）；已经是中文的组件不再二次翻译。
	 */
	private static boolean hasDialogGlyphFont(Component text) {
		if (text == null) {
			return false;
		}
		net.minecraft.network.chat.FontDescription font = text.getStyle().getFont();
		if (font instanceof net.minecraft.network.chat.FontDescription.Resource resource) {
			String path = resource.id().getPath();
			if (path.contains("dialogs/pets") || path.contains("dialogs/composer")) {
				return true;
			}
		}
		for (Component sibling : text.getSiblings()) {
			if (hasDialogGlyphFont(sibling)) {
				return true;
			}
		}
		return false;
	}

	private static Component translateIfEnglish(Component text) {
		if (text == null) {
			return null;
		}
		if (!com.orqol.lang.Lang.translationOn()) return text;
		String flat = text.getString();
		try {
			String unmasked = com.orqol.lang.Lang.unmask(flat);
			if (!unmasked.equals(flat)) {
				return net.minecraft.network.chat.Component.literal(unmasked).withStyle(text.getStyle());
			}
		} catch (Throwable ignored) {
		}
		if (flat.isEmpty()) {
			return text;
		}
		// 乐谱/歌集里登记过的“歌名 + 作者”行：OR 自绘界面也走这里翻译，必须同样放行原文。
		if (com.orqol.lang.Lang.isSongLineText(flat)) {
			return text;
		}
		for (int i = 0; i < flat.length(); i++) {
			char c = flat.charAt(i);
			if (c >= '\u4e00' && c <= '\u9fff') {
				return text;
			}
		}
		// Server dialog/container labels use private-use ASCII glyph pages. If this
		// component is drawn through GuiGraphicsExtractor.text (custom container UI),
		// decode the glyph leaf and let the normal dictionary translate it even
		// outside the tooltip window. This mirrors ContainerTitleOverlay's masking
		// role, but at the component draw seam rather than the container-title seam.
		boolean privateGlyph = false;
		for (int i = 0; i < flat.length(); i++) {
			char c = flat.charAt(i);
			if (c >= '\uE000' && c <= '\uF8FF') {
				privateGlyph = true;
				break;
			}
		}
		if (privateGlyph && hasDialogGlyphFont(text)) {
			try {
				Component glyphZh = com.orqol.lang.Lang.translateDialogComponent(text);
				if (glyphZh != null && glyphZh != text
						&& !glyphZh.getString().equals(flat)) {
					return glyphZh;
				}
			} catch (Throwable ignored) {
			}
		}
		// 只在 tooltip 绘制期间替换 Component；容器界面标题/说明由 ContainerTitleOverlay 的
		// 掩码重绘负责（它保持原坐标，不会让界面错位）。
		if (!IN_TOOLTIP.get()) {
			return text;
		}
			Component zh = com.linguafranca.TextTranslator.withChannel(
					com.linguafranca.Channel.UI,
					() -> com.orqol.lang.Lang.translate(text));
			return zh == null ? text : zh;
	}

	/**
	 * String 版绘制接缝：服务端自绘界面（宝箱购买页这类）常常直接画 String，
	 * 之前只做 TermFix，整段英文不会翻。这里补一次整句翻译；词库没有就原样返回。
	 */
	private static String translateDrawString(String text) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		try {
			String guarded = TermFix.guard(text);
			String zh = com.orqol.lang.Lang.translateText(guarded);
			return zh == null ? guarded : zh;
		} catch (Throwable ignored) {
			return text;
		}
	}
	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private String orqol$termStr(String text) {
		return TermFix.guard(text);
	}

	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private String orqol$termStrShadow(String text) {
		return TermFix.guard(text);
	}

	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private Component orqol$termComp(Component text) {
		return translateIfEnglish(text);
	}

	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private Component orqol$termCompShadow(Component text) {
		return translateIfEnglish(text);
	}

	@ModifyVariable(method = "centeredText(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private String orqol$termCenteredStr(String text) {
		return TermFix.guard(text);
	}

	@ModifyVariable(method = "centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private Component orqol$termCenteredComp(Component text) {
		return translateIfEnglish(text);
	}

	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private FormattedCharSequence orqol$termSeq(FormattedCharSequence text) {
		return TextTranslator.guardSequence(text);
	}

	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private FormattedCharSequence orqol$termSeqShadow(FormattedCharSequence text) {
		return TextTranslator.guardSequence(text);
	}

	@ModifyVariable(method = "centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private FormattedCharSequence orqol$termCenteredSeq(FormattedCharSequence text) {
		return TextTranslator.guardSequence(text);
	}

	// 屏幕 tooltip（Navigator / 社交 / 领域管理这些）走的是 setTooltipForNextFrame(List)，
	// 这里对整份列表做「相邻多行拼整句」，让被服务端拆行的描述合成一句再翻。
	@ModifyVariable(method = "setTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;Ljava/util/Optional;II)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private java.util.List<Component> orqol$joinTipList(java.util.List<Component> lines) {
		return com.orqol.lang.Lang.joinWrappedDescriptionLines(lines);
	}

	@ModifyVariable(method = "setTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;Ljava/util/Optional;IILnet/minecraft/resources/Identifier;)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private java.util.List<Component> orqol$joinTipList2(java.util.List<Component> lines) {
		return com.orqol.lang.Lang.joinWrappedDescriptionLines(lines);
	}

	@ModifyVariable(method = "setTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;Ljava/util/Optional;IILnet/minecraft/resources/Identifier;Z)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private java.util.List<Component> orqol$joinTipList3(java.util.List<Component> lines) {
		return com.orqol.lang.Lang.joinWrappedDescriptionLines(lines);
	}

	@ModifyVariable(method = "setComponentTooltipForNextFrame(Lnet/minecraft/client/gui/Font;Ljava/util/List;II)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private java.util.List<Component> orqol$joinTipList4(java.util.List<Component> lines) {
		return com.orqol.lang.Lang.joinWrappedDescriptionLines(lines);
	}

	@ModifyVariable(method = "textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V",
		at = @At("HEAD"), argsOnly = true, require = 0)
	private Component orqol$termBackdrop(Component text) {
		return translateIfEnglish(text);
	}
}
