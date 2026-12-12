package com.orqol.music;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.network.chat.Component;

/** A shader-pack-style scrollable row: one-click selection, full label, no per-row Button. */
final class MenuEntry extends ObjectSelectionList.Entry<MenuEntry> {
	private String label;
	private final Runnable action;

	MenuEntry(String label, Runnable action) {
		this.label = label;
		this.action = action;
	}

	void setLabel(String label) {
		this.label = label;
	}

	@Override
	public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered,
			float partialTick) {
		var font = Minecraft.getInstance().font;
		int x = getContentX() + 4;
		int y = getContentY() + 4;
		int available = Math.max(10, getContentWidth() - 12);
		int textWidth = font.width(label);
		graphics.enableScissor(getContentX(), getContentY(),
			getContentX() + getContentWidth() - 2, getContentY() + getContentHeight());
		try {
			if (textWidth <= available || !hovered) {
				graphics.text(font, label, x, y, 0xFFFFFFFF);
			} else {
				// Long row: when hovered, scroll horizontally like a shader-pack name.
				int cycle = textWidth + 20;
				int offset = (int) ((System.currentTimeMillis() / 40L) % cycle);
				graphics.text(font, label, x - offset, y, 0xFFFFFFFF);
				graphics.text(font, label, x - offset + cycle, y, 0xFFFFFFFF);
			}
		} finally {
			graphics.disableScissor();
		}
	}

	@Override
	public Component getNarration() {
		return Component.literal(label);
	}

	void run() {
		action.run();
	}
}
