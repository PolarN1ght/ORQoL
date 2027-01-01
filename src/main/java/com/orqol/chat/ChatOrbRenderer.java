package com.orqol.chat;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.orqol.config.OrqolConfig;
import com.orqol.lang.PackText;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 画 ORB 聊天栏快捷设家 / 表情选择器。
 *
 * <p>快捷按钮沿用起源菜单的像素边框，表情面板保留 ORB 的 chat_background.png；
 * Faces / Symbols 两个页签是 FancyMenu custom_button 在没有自定义背景时用的原版按钮贴图
 * （widget/button、widget/button_highlighted）。文字、空格与真实 26.3 ORB 客户端截图对齐。
 *
 * <p>8.9.5 起整套工具按 {@link ChatOrbLayout.Geometry#scale()} 统一缩放（pushMatrix →
 * translate → scale），字体、贴图、格子一起缩放；命中检测在 mixin 里把屏幕坐标反变换回设计坐标。
 */
public final class ChatOrbRenderer {
	private enum Icon { HOME, EMOJI }

	private static final Identifier PANEL =
		Identifier.fromNamespaceAndPath("orqol", "textures/gui/chat/chat_background.png");

	/** chat_background.png 的原始尺寸（布局里按 137×141 显示）。 */
	private static final int PANEL_SRC_W = 144;
	private static final int PANEL_SRC_H = 146;

	private static final Identifier BUTTON =
		Identifier.withDefaultNamespace("widget/button");
	private static final Identifier BUTTON_HOVER =
		Identifier.withDefaultNamespace("widget/button_highlighted");

	private ChatOrbRenderer() {
	}

	/**
	 * @param homeActive    /orqol config 的「快捷设家」且当前在 Origin Realms
	 * @param emojiActive   「表情选择器」且当前在 Origin Realms
	 */
	public static void render(GuiGraphicsExtractor g, Font font, ChatOrbLayout.Geometry geo,
			int mouseX, int mouseY, boolean homeActive, boolean emojiActive, OrqolConfig config) {
		boolean hoverHome = homeActive && geo.hit(geo.setHome(), mouseX, mouseY);
		boolean hoverEmoji = emojiActive && geo.hit(geo.emojiButton(), mouseX, mouseY);
		boolean pickerOpen = emojiActive && OrbChatState.isPickerOpen();
		String homeLabel = homeActive ? config.quickHomeLabel() : null;

		if (homeActive || emojiActive) {
			var pose = g.pose();
			pose.pushMatrix();
			pose.translate(geo.originX(), geo.originY());
			pose.scale(geo.scale(), geo.scale());
			try {
				if (homeActive) {
					quickButton(g, geo.setHome(), Icon.HOME, hoverHome);
					drawHomeTag(g, font, geo, homeLabel, pickerOpen);
				}
				if (emojiActive) {
					quickButton(g, geo.emojiButton(), Icon.EMOJI, hoverEmoji);
					if (pickerOpen) {
						renderPicker(g, font, geo, geo.designX(mouseX), geo.designY(mouseY));
					}
				}
			} finally {
				pose.popMatrix();
			}
		}

		if (hoverHome) {
			g.setTooltipForNextFrame(font, homeTooltipLines(homeLabel), Optional.empty(), mouseX, mouseY);
		} else if (hoverEmoji) {
			g.setTooltipForNextFrame(Component.literal("表情"), mouseX, mouseY);
		}
	}

	private static void drawHomeTag(GuiGraphicsExtractor g, Font font, ChatOrbLayout.Geometry geo,
			String label, boolean pickerOpen) {
		int width = font.width(label);
		ChatOrbLayout.Box tag = geo.homeTag(width, pickerOpen);
		g.fill(tag.x(), tag.y(), tag.x() + tag.width(), tag.y() + tag.height(), 0xB0000000);
		// 仅在自定义名称超出画布时缩小，保留末尾编号。
		float scale = Math.min(1F, (tag.width() - 6F) / Math.max(1, width));
		var pose = g.pose();
		pose.pushMatrix();
		try {
			pose.translate(tag.x() + 3, tag.y() + Math.round((tag.height() - font.lineHeight * scale) / 2));
			pose.scale(scale, scale);
			g.text(font, label, 0, 0, 0xFFFFFFFF, true);
		} finally {
			pose.popMatrix();
		}
	}

	private static List<Component> homeTooltipLines(String homeLabel) {
		List<Component> lines = new ArrayList<>(6);
		lines.add(Component.literal("传送点").withColor(0xFFFFFFFF));
		lines.add(Component.literal("• 左键点击：").withColor(0xFFAAAAAA)
			.append(Component.literal("设置传送点").withColor(0xFF55FF55)));
		lines.add(Component.literal("• Shift+左键点击：").withColor(0xFFAAAAAA)
			.append(Component.literal("删除传送点").withColor(0xFFFF5555)));
		lines.add(Component.literal("• 右键点击：").withColor(0xFFAAAAAA)
			.append(Component.literal("打开传送点列表").withColor(0xFFFFAA00)));
		lines.add(Component.literal("• 滚轮：切换编号，各区域分别记忆").withColor(0xFFAAAAAA));
		lines.add(Component.literal("传送点名称：").withColor(0xFFAAAAAA)
			.append(Component.literal(homeLabel).withColor(0xFFFFFFFF)));
		// Shift is a physical key here. The last row also contains a user-defined home name.
		lines.replaceAll(PackText::preserveLabel);
		return lines;
	}

	private static void renderPicker(GuiGraphicsExtractor g, Font font, ChatOrbLayout.Geometry geo,
			float designMouseX, float designMouseY) {
		ChatOrbLayout.Box panel = geo.panel();
		g.blit(RenderPipelines.GUI_TEXTURED, PANEL, panel.x(), panel.y(), 0.0F, 0.0F,
			panel.width(), panel.height(), PANEL_SRC_W, PANEL_SRC_H);

		drawTab(g, font, geo.facesTab(), ChatOrbLayout.FACES_TAB_LABEL,
			geo.facesTab().contains(designMouseX, designMouseY));
		drawTab(g, font, geo.symbolsTab(), ChatOrbLayout.SYMBOLS_TAB_LABEL,
			geo.symbolsTab().contains(designMouseX, designMouseY));

		if (!OrbEmojiCatalog.available()) {
			return;
		}
		ChatOrbLayout.Box text = geo.text();
		int x0 = text.x() + ChatOrbLayout.GRID_LEFT_INSET;
		int y = text.y() + ChatOrbLayout.GRID_TOP_INSET;
		for (OrbEmojiCatalog.Block block : OrbEmojiCatalog.blocks(OrbChatState.tab())) {
			// ORB 的 markdown 表格列宽 = 该列字形宽度 + 左右内边距 2（装服务器资源包后是 10→13px）。
			int[] widths = OrbEmojiCatalog.columnWidths(block, e -> font.width(e.glyph()));
			for (List<OrbEmojiCatalog.Entry> row : block.rows()) {
				int x = x0;
				for (int col = 0; col < widths.length; col++) {
					int cw = widths[col];
					if (cw <= 0) {
						continue;
					}
					if (col < row.size()) {
						OrbEmojiCatalog.Entry e = row.get(col);
						if (e != null) {
							int gw = font.width(e.glyph());
							g.text(font, e.glyph(), x + (cw - gw) / 2, y, 0xFFFFFFFF, true);
						}
					}
					x += cw;
				}
				y += ChatOrbLayout.GRID_ROW_STEP;
			}
			y += ChatOrbLayout.GRID_BLANK_STEP;
		}
	}

	private static void drawTab(GuiGraphicsExtractor g, Font font, ChatOrbLayout.Box box,
			String label, boolean hovered) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, hovered ? BUTTON_HOVER : BUTTON,
			box.x(), box.y(), box.width(), box.height());
		int textX = box.x() + (box.width() - font.width(label)) / 2;
		int textY = box.y() + (box.height() - font.lineHeight) / 2;
		g.text(font, label, textX, textY, 0xFFFFFFFF, true);
	}

	/** 沿用背包导航条的灰底白图标，悬停时绿底白边、收起下沿，图标下移一格。 */
	private static void quickButton(GuiGraphicsExtractor g, ChatOrbLayout.Box box, Icon icon, boolean hover) {
		int x = box.x(), y = box.y();
		int right = x + box.width(), bottom = y + box.height();
		int face = hover ? 0xFF59B347 : 0xFF949494;
		int ink = 0xFFFFFFFF;
		g.fill(x, y, right, bottom, hover ? ink : 0xFF000000);
		g.fill(x + 1, y + 1, right - 1, bottom - 1, hover ? 0xFFABE061 : 0xFFBABABA);
		g.fill(x + 2, y + 2, right - 2, bottom - (hover ? 2 : 3), face);
		if (hover) {
			g.requestCursor(CursorTypes.POINTING_HAND);
			y++;
		} else {
			g.fill(x + 1, bottom - 2, right - 1, bottom - 1, 0xFF58585A);
		}
		if (icon == Icon.HOME) {
			// 两侧各留两格屋檐，缩小时仍能看出房屋轮廓。
			for (int row = 0; row < 6; row++) {
				g.fill(x + 9 - row, y + 4 + row, x + 11 + row, y + 5 + row, ink);
			}
			g.fill(x + 6, y + 10, x + 14, y + 15, ink);
			g.fill(x + 9, y + 11, x + 11, y + 15, face);
		} else {
			// 笑脸留出两格宽的眼睛，小窗口下也能分辨。
			g.fill(x + 7, y + 3, x + 13, y + 15, ink);
			g.fill(x + 5, y + 4, x + 15, y + 14, ink);
			g.fill(x + 4, y + 6, x + 16, y + 12, ink);
			g.fill(x + 7, y + 6, x + 9, y + 9, face);
			g.fill(x + 11, y + 6, x + 13, y + 9, face);
			g.fill(x + 6, y + 10, x + 8, y + 12, face);
			g.fill(x + 12, y + 10, x + 14, y + 12, face);
			g.fill(x + 8, y + 11, x + 12, y + 13, face);
		}
	}
}
