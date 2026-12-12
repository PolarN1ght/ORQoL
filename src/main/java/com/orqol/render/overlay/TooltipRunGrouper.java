package com.orqol.render.overlay;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Style;

/**
 * 把「一串字形事件」还原成可翻译的文字段（世界内 2× 方块提示框用）。
 *
 * <p>从 {@code WorldTooltipOverlay} 里抽出来的纯逻辑，不依赖 {@code Font}/{@code GuiGraphicsExtractor}，
 * 因此可以被 {@code overlayTest} 无游戏运行地测到。抽出来的原因是一个真实 bug：
 *
 * <p>2026-12-08 的截图里 `Chair` 显示成 `C h a i r`——当时用「上一个字形的**起点**」当终点算间距，
 * 每个字母之间都算出约 12px（2× 像素）的假空隙，于是每个字母后都补了空格，整句在词典里必然 miss。
 *
 * <p>规则（都由本类负责，测试见 {@code OverlaySelfTest}）：
 * <ul>
 *   <li>间距 = 本字形起点 − 上一个字形**终点**（{@code x + advance}）；</li>
 *   <li>间距 ≥ {@link #SPACE_GAP_2X} 才补一个空格（正常字距为 0，词间空隙约 4–8）；</li>
 *   <li>行号变化、颜色变化、或间距 &gt; {@link #MAX_TEXT_GAP_2X} 视为换段；</li>
 *   <li>**字体/粗体变化不换段**：服务端用两种字体交替排字距，按样式相等拆段会把词切两半。</li>
 * </ul>
 */
public final class TooltipRunGrouper {
	/** 相邻字形空隙（2× 像素）大于它才补空格。 */
	public static final float SPACE_GAP_2X = 2.5f;
	/** 同段允许的最大空隙；超过就当换段（图标/分栏）。 */
	public static final float MAX_TEXT_GAP_2X = 14.0f;

	/** 一个已完成的文字段：所属行、还原出的文本、段首样式（颜色取它）。 */
	public record Run(int line, String text, Style style) {
	}

	private final List<Run> runs = new ArrayList<>(4);
	private final StringBuilder buffer = new StringBuilder(24);
	private int line = -1;
	private Style style;
	private float lastEndX2x;
	private int colour = Integer.MIN_VALUE;
	private boolean active;

	/**
	 * 喂入一个字形。
	 *
	 * @param lineIndex 行号（来自字体路径，1 起）
	 * @param codePoint 字符
	 * @param x2x       该字形在 2× 空间里的起点
	 * @param advance2x 该字形在 2× 空间里的宽度
	 * @param glyphStyle 字形样式（只取颜色做分段依据）
	 * @return 如果这一事件导致上一段结束，返回刚结束的段，否则 null
	 */
	public Run accept(int lineIndex, int codePoint, float x2x, float advance2x, Style glyphStyle) {
		int glyphColour = colourOf(glyphStyle);
		float gap = active ? x2x - lastEndX2x : 0f;
		Run flushed = null;
		if (active && (lineIndex != line || gap > MAX_TEXT_GAP_2X || glyphColour != colour)) {
			flushed = flush();
			gap = 0f;
		}
		if (!active) {
			active = true;
			line = lineIndex;
			style = glyphStyle;
			colour = glyphColour;
			buffer.setLength(0);
		} else if (gap >= SPACE_GAP_2X && buffer.length() > 0
				&& buffer.charAt(buffer.length() - 1) != ' ') {
			buffer.append(' ');
		}
		buffer.appendCodePoint(codePoint);
		lastEndX2x = x2x + advance2x;
		return flushed;
	}

	/** 结束当前段（换行/遇到图标时调用）。返回刚结束的段，没有则 null。 */
	public Run flush() {
		if (!active) {
			return null;
		}
		active = false;
		if (buffer.length() == 0 || line < 0) {
			return null;
		}
		Run run = new Run(line, buffer.toString(), style == null ? Style.EMPTY : style);
		buffer.setLength(0);
		return run;
	}

	/** 当前是否有一段正在累积。 */
	public boolean isActive() {
		return active;
	}

	public static int colourOf(Style style) {
		if (style == null || style.getColor() == null) {
			return Integer.MIN_VALUE;
		}
		return style.getColor().getValue();
	}
}
