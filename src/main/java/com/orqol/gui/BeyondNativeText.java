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
		draw(graphics, font, label, field.label(), field.scale(), false);
		if (value != null) draw(graphics, font, label(value), field.value(), field.scale(), true);
	}

	static Component label(String text) {
		return Lang.cjkComponent(text, Style.EMPTY);
	}

	static void left(GuiGraphicsExtractor graphics, Font font, String text, Box area, float scale) {
		draw(graphics, font, label(text), area, scale, false);
	}

	static void centered(GuiGraphicsExtractor graphics, Font font, String text, Box area, float scale) {
		Component component = label(text);
		int width = font.width(component) + 1;
		scale = fit(font, area, width, scale);
		paint(graphics, font, component, area.x() + (area.width() - width * scale) / 2f,
			area.y() + (area.height() - font.lineHeight * scale) / 2f, scale);
	}

	private static float fit(Font font, Box area, int width, float preferred) {
		return Math.min(preferred, Math.min(area.width() / (float) width, area.height() / (float) font.lineHeight));
	}

	private static void draw(GuiGraphicsExtractor graphics, Font font, Component text, Box area,
			float preferred, boolean right) {
		int width = font.width(text) + 1; // 含阴影
		float scale = fit(font, area, width, preferred);
		float x = right ? area.right() - width * scale : area.x();
		paint(graphics, font, text, x, area.y() + (area.height() - font.lineHeight * scale) / 2f, scale);
	}

	private static void paint(GuiGraphicsExtractor graphics, Font font, Component text, float x, float y,
			float scale) {
		var pose = graphics.pose();
		pose.pushMatrix();
		try {
			pose.translate(x, y);
			pose.scale(scale, scale);
			graphics.text(font, text, 0, 0, 0xFFFFFFFF, true);
		} finally {
			pose.popMatrix();
		}
	}
}
