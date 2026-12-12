package com.orqol.keys;

import com.orqol.lang.Lang;
import com.orqol.config.OrqolConfig;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Hotkey that switches the Chinese translation overlay on and off.
 *
 * <p>The switch is live: {@link Lang#translate} re-reads {@code langEnabled} on every call, so item
 * names and tooltips change on the next frame, new chat lines and newly opened screens follow
 * immediately, and boss bar titles are translated at render time. Text that was already laid out
 * (chat history, a screen that is already open) keeps its previous language until it is rebuilt.
 */
public final class LangHotkey {
	private static KeyMapping toggle;

	private LangHotkey() {
	}

	public static void register() {
		KeyMapping.Category category = KeyCategories.main();
		toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol.lang",
			InputConstants.Type.KEYBOARD, InputConstants.KEY_P, category));
	}

	public static void tick(Minecraft client) {
		if (toggle == null || client.player == null) {
			return;
		}
		if (toggle.consumeClick()) {
			boolean enabled = Lang.toggle();
			client.player.sendOverlayMessage(Component.literal("[ORQoL] 汉化已" + (enabled ? "开启" : "关闭"))
				.withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.GRAY));
		}
	}

	public static KeyMapping mapping() {
		return toggle;
	}

	/** Shared by the hotkey and {@code /orqol lang toggle}, so both report the same message. */
	public static void toggleAndReport(Minecraft client) {
		boolean enabled = Lang.toggle();
		Component message = Component.literal("[ORQoL] 汉化已" + (enabled ? "开启" : "关闭"))
			.withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.GRAY);
		if (client.player != null) {
			client.player.sendOverlayMessage(message);
		}
		OrqolConfig.get().save();
	}
}
