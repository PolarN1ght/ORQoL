package com.orqol.lang;

import net.minecraft.network.chat.Style;

/**
 * 零偏移掩码：把一段文字的「字形」隐藏掉，但保留它的「字宽」。
 *
 * <p>做法是给 {@link Style} 打一个 {@code insertion} 标记（26.3 的 Style 里这个字段没人使用，
 * 不参与排版），再由 {@code PreparedTextMaskMixin} 在字形提交点拦住带标记的字形：
 * 只把游标按 advance 前进、不提交绘制。这样原来的英文看不见了，但它在屏幕上的
 * 每个字形位置、负空格、阴影配对、点击热区全部保持不变，中文可以按原坐标重绘。
 *
 * <p>这是移植 lingua-franca 的 {@code WynnDialogueInlineMaskStyle}（{@code translate_allinone}
 * 的做法）。所有「服务器自绘位图字体界面」的翻译都依赖它：世界内 2× 方块提示框、
 * 容器侧栏说明框、日志正文、Boss 条胶囊、右上角 Toast。
 *
 * <p>性能：没有掩码的文本零成本——{@code Style.getInsertion()} 为 null，一次 null 判断即返回。
 */
public final class TextMask {
	/** 稳定标记串；不要改，改了会让旧会话里生成的缓存样式失效。 */
	private static final String INSERTION = "orqol:text_mask";

	private TextMask() {
	}

	/** 给样式打上掩码标记（保留原有颜色/字体/粗体等）。 */
	public static Style mask(Style style) {
		return (style == null ? Style.EMPTY : style).withInsertion(INSERTION);
	}

	/** 这个样式是否带掩码标记。热路径：先比长度再比内容，避免逐字形跑完整 equals。 */
	public static boolean isMasked(Style style) {
		if (style == null) {
			return false;
		}
		String insertion = style.getInsertion();
		return insertion != null
			&& insertion.length() == INSERTION.length()
			&& INSERTION.equals(insertion);
	}
}
