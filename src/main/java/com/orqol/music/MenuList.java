package com.orqol.music;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ObjectSelectionList;

/** Selection list whose row selection fires the row's action (like shader-pack lists). */
final class MenuList extends ObjectSelectionList<MenuEntry> {
	MenuList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
		super(minecraft, width, height, y, itemHeight);
	}

	void add(String label, Runnable action) {
		addEntry(new MenuEntry(label, action));
	}

	void clear() {
		clearEntries();
	}

	MenuEntry entry(int index) {
		return children().get(index);
	}

	@Override
	public void setSelected(MenuEntry entry) {
		super.setSelected(entry);
		if (entry != null) {
			entry.run();
		}
	}
}
