package com.orqol.keys;

import com.orqol.chat.ChatOrbLayout;
import com.orqol.config.OrqolConfig;
import com.orqol.stash.StashGate;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** 仅在正常游玩时设家。删除仍需 Shift 加鼠标左键，避免潜行时误删。 */
public final class QuickHomeHotkey {
	static final String NAME = "key.orqol.quick_home";
	private static KeyMapping setHome;
	private static boolean held;

	private QuickHomeHotkey() {}

	public static void register() {
		setHome = KeyMappingHelper.registerKeyMapping(new UnboundKeyMapping(NAME));
	}

	public static void tick(Minecraft client) {
		// 先消费按键，避免关闭界面、重新启用功能或切服后补发。
		boolean pressed = false;
		while (setHome.consumeClick()) pressed = true;
		boolean wasHeld = held;
		held = setHome.isDown();
		if (!pressed || wasHeld || setHome.isUnbound() || client.player == null || client.player.connection == null
				|| client.gui == null || client.gui.screen() != null || client.gui.overlay() != null) return;
		OrqolConfig config = OrqolConfig.get();
		if (StashGate.active(config.quickSethome)) {
			client.player.connection.sendCommand(ChatOrbLayout.homeCommand(config.quickHomeLabel(), false));
		}
	}
}
