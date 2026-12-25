package com.orqol.gui;

import com.orqol.keys.LangHotkey;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** In-world bindings are normally suspended while a menu is open. Honor the rebound key here too. */
public abstract class RealmsScreen extends Screen {
	private boolean languageKeyDown;

	protected RealmsScreen(Component title) {
		super(title);
	}

	@Override
	public Component getTitle() {
		String original = title.getString();
		String translated = MenuText.tr(original);
		return original.equals(translated) ? title : Component.literal(translated);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		var mapping = LangHotkey.mapping();
		if (mapping == null || !mapping.matches(event) || (event.modifiers() & 15) != 0
				|| getFocused() instanceof EditBox) return super.keyPressed(event);
		if (!languageKeyDown) {
			languageKeyDown = true;
			LangHotkey.toggleAndReport(minecraft);
			rebuildWidgets();
		}
		return true;
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		if (LangHotkey.mapping() != null && LangHotkey.mapping().matches(event)) languageKeyDown = false;
		return super.keyReleased(event);
	}

	@Override
	public void removed() {
		languageKeyDown = false;
		super.removed();
	}
}
