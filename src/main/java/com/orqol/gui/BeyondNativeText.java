package com.orqol.gui;

import com.orqol.lang.Lang;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import com.orqol.gui.BeyondSettingsLayout.Box;
import com.orqol.gui.BeyondSettingsLayout.Field;

/** 文字与对应控件共用行中心，并按当前游戏字体实测宽度。 */
final class BeyondNativeText {
	private BeyondNativeText() {}

	static void field(GuiGraphicsExtractor graphics, Font font, Field field, Component label, String value) {
		draw(graphics, font, label, field.label(), field.scale(), 0f);
		if (value != null) draw(graphics, font, label(value), field.value(), field.scale(), 1f);
	}

	static Component label(String text) {
		return Lang.cjkComponent(MenuText.tr(text), Style.EMPTY);
	}

	static void left(GuiGraphicsExtractor graphics, Font font, String text, Box area, float scale) {
		draw(graphics, font, label(text), area, scale, 0f);
	}

	static void centered(GuiGraphicsExtractor graphics, Font font, String text, Box area, float scale) {
		draw(graphics, font, label(text), area, scale, 0.5f);
	}

	/** alignment 为 0、0.5 和 1 时分别左对齐、居中和右对齐。 */
	private static void draw(GuiGraphicsExtractor graphics, Font font, Component text, Box area,
			float preferred, float alignment) {
		int width = font.width(text) + 1; // 含阴影
		float scale = area.textScale(MenuText.english(), preferred, width, font.lineHeight);
		float spare = area.width() - width * scale;
		boolean clip = spare < -0.01f;
		float x = area.x() + (clip
			? -BeyondSettingsLayout.scroll(-spare, scale, net.minecraft.util.Util.getMillis())
			: spare * alignment);
		float y = area.y() + (area.height() - font.lineHeight * scale) / 2f;
		if (clip) graphics.enableScissor(area.x(), area.y(), area.right(), area.bottom());
		var pose = graphics.pose();
		pose.pushMatrix();
		try {
			pose.translate(x, y);
			pose.scale(scale, scale);
			graphics.text(font, text, 0, 0, 0xFFFFFFFF, true);
		} finally {
			pose.popMatrix();
			if (clip) graphics.disableScissor();
		}
	}
}
