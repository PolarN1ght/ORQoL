package com.orqol.keys;

import com.orqol.config.OrqolConfig;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 快捷键：开关「每日连续任务」提交清单的 HUD。
 *
 * <p>默认不绑键（键码 -1），避免和服务器/其它模组的默认键冲突；
 * 在「按键绑定 → OR+」里自己设一个即可。开关状态写进配置，下次启动保持。
 */
public final class StreakHotkey {
	private static KeyMapping toggle;

	private StreakHotkey() {
	}

	public static void register() {
		// 默认不绑键：键码 -1 = 未分配，避免和服务器/其它模组的默认键冲突。
		toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol.streak",
			InputConstants.Type.KEYBOARD, InputConstants.KEY_Z, KeyCategories.main()));
	}

	public static void tick(Minecraft client) {
		if (toggle == null || client.player == null) {
			return;
		}
		if (!toggle.consumeClick()) {
			return;
		}
		OrqolConfig config = OrqolConfig.get();
		config.streakHudEnabled = !config.streakHudEnabled;
		config.save();
		if (config.streakHudEnabled) {
			// 打开 HUD 时主动静默拉一次清单（不弹界面）：清单为空/过期才真的发，
			// 之后靠「界面打开时补扫」和打包数据更新，不做常态轮询。
			com.orqol.client.StreakTasks.requestIfStale();
		}
		client.player.sendOverlayMessage(Component.literal("[ORQoL] 提交清单显示已"
			+ (config.streakHudEnabled ? "开启" : "关闭"))
			.withStyle(config.streakHudEnabled ? ChatFormatting.GREEN : ChatFormatting.GRAY));
	}
}
