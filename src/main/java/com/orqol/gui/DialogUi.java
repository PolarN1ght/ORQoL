package com.orqol.gui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.orqol.OrQol;
import com.orqol.gui.DialogLayout.Box;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 与菜单同色的像素按钮。勾叉、关闭键和导航图标直接取自已有贴图。 */
final class DialogUi {
	private static final Identifier CLOSE = RealmsUi.texture("search");
	private static final Identifier NAV = OrQol.id("textures/gui/sprites/inventory/bar.png");
	static final int INK = 0xFF202020, MUTED = 0xFF484848, ERROR = 0xFF891B24;
	static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000;

	enum Tone {
		GRAY(0xFF949494, 0xFFBABABA, 0xFF58585A, 0xFF47474A, null),
		GREEN(0xFF59B347, 0xFFABE061, 0xFF2F752F, 0xFF265E26, "confirm_tick"),
		BLUE(0xFF368EC9, 0xFF41D0EC, 0xFF2C5896, 0xFF24487A, null),
		DISABLED(0xFF696969, 0xFF888888, 0xFF505050, 0xFF474747, null);

		final int face, light, base, stroke;
		final Identifier icon;
		Tone(int face, int light, int base, int stroke, String icon) {
			this.face = face;
			this.light = light;
			this.base = base;
			this.stroke = stroke;
			this.icon = icon == null ? null : OrQol.id("textures/gui/sprites/" + icon + ".png");
		}
	}

	private DialogUi() {}

	static void fill(GuiGraphicsExtractor g, Box b, int color) {
		g.fill(b.x(), b.y(), b.right(), b.bottom(), color);
	}

	static void panel(GuiGraphicsExtractor g, Font f, Box b, String title, boolean dark) {
		fill(g, b, BLACK);
		fill(g, b.inset(1), dark ? 0xFF636363 : WHITE);
		fill(g, b.inset(2), dark ? 0xFF383838 : 0xFFC6C6C6);
		fill(g, b.at(1, 1, b.w() - 2, 22), 0xFF636363);
		fill(g, b.at(2, 2, b.w() - 4, 20), 0xFF4E4E4E);
		Component text = BeyondNativeText.label(title);
		g.text(f, text, b.x() + (b.w() - f.width(text)) / 2, b.y() + (24 - f.lineHeight) / 2, WHITE, true);
	}

	static void icon(GuiGraphicsExtractor g, Box panel, NavigatorButtons.Slot slot) {
		// 相邻图标共享一列黑边，独立显示时保留两侧边线。
		g.blit(RenderPipelines.GUI_TEXTURED, NAV, panel.x() + 7, panel.y() + 4, slot.x(), 0, slot.width(), 16,
			NavigatorButtons.BAR_WIDTH, NavigatorButtons.BAR_HEIGHT);
	}

	static void close(GuiGraphicsExtractor g, Box b, boolean hover) {
		g.blit(RenderPipelines.GUI_TEXTURED, CLOSE, b.x(), b.y(), 102, 9, 11, 11, 124, 54);
		if (hover) {
			g.outline(b.x(), b.y(), b.w(), b.h(), WHITE);
			g.requestCursor(CursorTypes.POINTING_HAND);
		}
	}

	static void label(GuiGraphicsExtractor g, Font f, Box b, String text, int color, boolean center) {
		label(g, f, b, BeyondNativeText.label(text), color, center);
	}

	static void label(GuiGraphicsExtractor g, Font f, Box b, Component line, int color, boolean center) {
		int width = f.width(line);
		float scale = Math.min(1f, b.w() / (float) Math.max(1, width));
		float x = b.x() + (center ? Math.round((b.w() - width * scale) / 2) : 0);
		var pose = g.pose();
		pose.pushMatrix();
		try {
			pose.translate(x, b.y() + Math.round((b.h() - f.lineHeight * scale) / 2));
			pose.scale(scale, scale);
			g.text(f, line, 0, 0, color, false);
		} finally {
			pose.popMatrix();
		}
	}

	static void button(GuiGraphicsExtractor g, Font f, Box b, String caption, Tone tone, boolean hover) {
		hover &= tone != Tone.DISABLED;
		if (hover) g.requestCursor(CursorTypes.POINTING_HAND);
		fill(g, b, hover ? WHITE : BLACK);
		fill(g, b.inset(1), tone.base);
		fill(g, b.at(1, 1, b.w() - 2, b.h() - 3), tone.light);
		fill(g, b.at(2, 2, b.w() - 4, b.h() - 5), tone.face);
		Component text = BeyondNativeText.label(caption);
		int x = b.x() + (b.w() - f.width(text) - (tone.icon == null ? 0 : 14)) / 2;
		int y = b.y() + (b.h() - 1 - f.lineHeight) / 2;
		if (tone.icon != null) {
			g.blit(RenderPipelines.GUI_TEXTURED, tone.icon, x, y, 11, 3, 12, 9, 34, 16);
			x += 14;
		}
		// 一格界面像素对应两个汉字点阵像素，用半格描边保留笔画之间的空隙。
		var pose = g.pose();
		pose.pushMatrix();
		try {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					if (dx == 0 && dy == 0) continue;
					pose.translate(dx * 0.5f, dy * 0.5f);
					g.text(f, text, x, y, tone.stroke, false);
					pose.translate(dx * -0.5f, dy * -0.5f);
				}
			}
		} finally {
			pose.popMatrix();
		}
		g.text(f, text, x, y, tone == Tone.DISABLED ? 0xFFC8C8C8 : WHITE, false);
	}
}
