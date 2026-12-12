package com.orqol.keys;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Opens the in-game MIDI import browser. */
public final class MusicMenuHotkey {
	private static KeyMapping open;

	private MusicMenuHotkey() {
	}

	public static void register() {
		open = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol.music_menu",
			InputConstants.Type.KEYBOARD, InputConstants.KEY_J, KeyCategories.main()));
	}

	public static void tick(Minecraft client) {
		if (open == null || client.player == null) {
			return;
		}
		if (open.consumeClick() && client.gui.screen() == null) {
			client.gui.setScreen(new com.orqol.music.MusicMenuScreen());
		}
	}
}
