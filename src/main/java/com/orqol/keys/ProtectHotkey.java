package com.orqol.keys;

import com.orqol.config.OrqolConfig;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 可疑方块（考古）防护开关：拿铲子时不误挖可疑沙子/沙砾及其支撑列。
 *
 * <p>与 {@code /orqol protect on|off} 同一个配置项（{@code protectSuspiciousBlocks}），
 * 按下即切换并立即保存。
 */
public final class ProtectHotkey {
	private static KeyMapping toggle;

	private ProtectHotkey() {
	}

	public static void register() {
		KeyMapping.Category category = KeyCategories.main();
		toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol.protect",
			InputConstants.Type.KEYBOARD, -1, category));
	}

	public static void tick(Minecraft client) {
		if (toggle == null || client.player == null) {
			return;
		}
		if (toggle.consumeClick()) {
			toggleAndReport(client);
		}
	}

	/** 热键与命令共用，保证提示一致。 */
	public static void toggleAndReport(Minecraft client) {
		OrqolConfig config = OrqolConfig.get();
		config.protectSuspiciousBlocks = !config.protectSuspiciousBlocks;
		config.save();
		Component message = Component.literal("[ORQoL] 可疑方块防护已"
			+ (config.protectSuspiciousBlocks ? "开启" : "关闭"))
			.withStyle(config.protectSuspiciousBlocks ? ChatFormatting.GREEN : ChatFormatting.GRAY);
		if (client.player != null) {
			client.player.sendOverlayMessage(message);
		}
	}

	public static KeyMapping mapping() {
		return toggle;
	}
}
