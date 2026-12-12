package com.orqol.keys;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * 快捷键：打开 OR+ 设置界面（默认 O）。
 *
 * <p>在「按键绑定 → OR+」里可以改键；只在没有打开其它界面的游戏中生效。
 */
public final class ConfigHotkey {
	private static KeyMapping open;

	private ConfigHotkey() {
	}

	public static void register() {
		open = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol.config",
			InputConstants.Type.KEYBOARD, InputConstants.KEY_O, KeyCategories.main()));
	}

	public static void tick(Minecraft client) {
		if (open == null || client.player == null) {
			return;
		}
		if (!open.consumeClick()) {
			return;
		}
		if (client.gui == null || client.gui.screen() != null) {
			return;
		}
		client.gui.setScreen(new com.orqol.client.OrqolConfigScreen(client.gui.screen()));
	}
}
