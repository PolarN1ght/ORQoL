package com.orqol.keys;

import com.orqol.client.JackoTrades;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.MenuText;
import com.orqol.lang.Lang;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Style;

public final class JackoHotkey {
	private static KeyMapping toggle;

	private JackoHotkey() {}

	public static void register() {
		toggle = KeyMappingHelper.registerKeyMapping(new UnboundKeyMapping("key.orqol.jacko"));
	}

	public static void tick(Minecraft client) {
		if (client.player == null || !toggle.consumeClick()) return;
		OrqolConfig config = OrqolConfig.get();
		config.jackoHudEnabled = !config.jackoHudEnabled;
		config.save();
		String text = !config.jackoHudEnabled ? MenuText.pick("Jacko 收购提示已隐藏", "Jacko HUD hidden")
			: JackoTrades.current() == null ? MenuText.pick("已开启，向 Twiggy 获取收购情报后显示", "Jacko HUD on. Get crop intel from Twiggy.")
			: MenuText.pick("Jacko 收购提示已开启", "Jacko HUD on");
		client.player.sendOverlayMessage(Lang.cjkComponent(text,
			Style.EMPTY.withColor(config.jackoHudEnabled ? ChatFormatting.GREEN : ChatFormatting.GRAY)));
	}
}
