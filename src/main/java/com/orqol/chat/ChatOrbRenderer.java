package com.orqol.chat;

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
 * <p>素材全部是 ORB 的：sethome(_hover).png、emoji(_hover).png、chat_background.png；
 * Faces / Symbols 两个页签是 FancyMenu custom_button 在没有自定义背景时用的原版按钮贴图
 * （widget/button、widget/button_highlighted）。文字、空格与真实 26.3 ORB 客户端截图对齐。
 *
 * <p>8.9.5 起整套工具按 {@link ChatOrbLayout.Geometry#scale()} 统一缩放（pushMatrix →
 * translate → scale），字体、贴图、格子一起缩放；命中检测在 mixin 里把屏幕坐标反变换回设计坐标。
 */
public final class ChatOrbRenderer {
	private static final String NS = "orqol";

	private static final Identifier SET_HOME =
		Identifier.fromNamespaceAndPath(NS, "textures/gui/chat/sethome.png");
	private static final Identifier SET_HOME_HOVER =
		Identifier.fromNamespaceAndPath(NS, "textures/gui/chat/sethome_hover.png");
	private static final Identifier EMOJI =
		Identifier.fromNamespaceAndPath(NS, "textures/gui/chat/emoji.png");
	private static final Identifier EMOJI_HOVER =
		Identifier.fromNamespaceAndPath(NS, "textures/gui/chat/emoji_hover.png");
	private static final Identifier PANEL =
		Identifier.fromNamespaceAndPath(NS, "textures/gui/chat/chat_background.png");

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
	 * @param homeLabel     ChatOrbLayout.homeLabel(...)（如 home1）
	 */
	public static void render(GuiGraphicsExtractor g, Font font, ChatOrbLayout.Geometry geo,
			int mouseX, int mouseY, boolean homeActive, boolean emojiActive, String homeLabel) {
		boolean hoverHome = homeActive && geo.hit(geo.setHome(), mouseX, mouseY);
		boolean hoverEmoji = emojiActive && geo.hit(geo.emojiButton(), mouseX, mouseY);

		if (homeActive || emojiActive) {
			var pose = g.pose();
			pose.pushMatrix();
			pose.translate(geo.originX(), geo.originY());
			pose.scale(geo.scale(), geo.scale());
			try {
				if (homeActive) {
					blit(g, hoverHome ? SET_HOME_HOVER : SET_HOME, geo.setHome());
				}
				if (emojiActive) {
					blit(g, hoverEmoji ? EMOJI_HOVER : EMOJI, geo.emojiButton());
					if (OrbChatState.isPickerOpen()) {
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

	private static List<Component> homeTooltipLines(String homeLabel) {
		List<Component> lines = new ArrayList<>(6);
		lines.add(Component.literal("传送点").withColor(0xFFFFFFFF));
		lines.add(Component.literal("• 左键点击：").withColor(0xFFAAAAAA)
			.append(Component.literal("设置传送点").withColor(0xFF55FF55)));
		lines.add(Component.literal("• Shift+左键点击：").withColor(0xFFAAAAAA)
			.append(Component.literal("删除传送点").withColor(0xFFFF5555)));
		lines.add(Component.literal("• 右键点击：").withColor(0xFFAAAAAA)
			.append(Component.literal("打开传送点列表").withColor(0xFFFFAA00)));
		lines.add(Component.literal("• 滚动滚轮：切换传送点编号").withColor(0xFFAAAAAA));
		lines.add(Component.literal("传送点名称：" + homeLabel).withColor(0xFF555555));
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

	private static void blit(GuiGraphicsExtractor g, Identifier texture, ChatOrbLayout.Box box) {
		g.blit(RenderPipelines.GUI_TEXTURED, texture, box.x(), box.y(), 0.0F, 0.0F,
			box.width(), box.height(), box.width(), box.height());
	}
}
