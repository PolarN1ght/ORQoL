package com.orqol.keys;

import com.orqol.client.TooltipScanner;
import com.orqol.lang.Lang;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hotkeys that drive the text harvesting while a screen is open.
 *
 * <p>Commands cannot be typed in a container or a custom panel, so the two actions that need running
 * from inside one get their own keys: scan what the client currently knows (inventory plus the open
 * menu) and write the harvest file. {@link com.orqol.mixin.ScreenHotkeyMixin} forwards the press even
 * when a screen has focus, which is what makes it usable from the achievement panel.
 *
 * <p>Both are unbound by default, so nothing interferes with typing or with other mods; bind them in
 * Options - Controls - ORQoL if you want them. Opening any screen already scans automatically.
 */
public final class TextHotkeys {
	private static final Logger LOGGER = LoggerFactory.getLogger("orqol");

	private static KeyMapping scanKey;
	private static KeyMapping dumpKey;

	private TextHotkeys() {
	}

	public static void register() {
		KeyMapping.Category category = KeyCategories.main();
		scanKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol.scan",
			InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), category));
		dumpKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol.dump",
			InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), category));
	}

	public static void tick(Minecraft minecraft) {
		if (scanKey == null || minecraft.player == null) {
			return;
		}
		// Screens consume clicks, so the polled binding only fires while playing; the Screen mixin
		// covers the in-GUI case.
		while (scanKey.consumeClick()) {
			scan(minecraft);
		}
		while (dumpKey.consumeClick()) {
			dump(minecraft);
		}
	}

	/** @return true when the key was one of ours, so the screen should not handle it */
	public static boolean handleScreenKey(KeyEvent event) {
		if (scanKey == null) {
			return false;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (!scanKey.isUnbound() && scanKey.matches(event)) {
			scan(minecraft);
			return true;
		}
		if (!dumpKey.isUnbound() && dumpKey.matches(event)) {
			dump(minecraft);
			return true;
		}
		return false;
	}

	private static void scan(Minecraft minecraft) {
		TooltipScanner.scan(minecraft);
		String message = "[ORQoL] 已扫描 " + TooltipScanner.lastStacks() + " 个物品，新记录 "
			+ TooltipScanner.lastHarvested() + " 条文本";
		LOGGER.info(message);
		if (minecraft.player != null) {
			minecraft.player.sendOverlayMessage(Component.literal(message));
		}
	}

	private static void dump(Minecraft minecraft) {
		boolean ok = Lang.dumpHarvest();
		String message = ok
			? "[ORQoL] 已导出 config/orqol-harvest.json（累计 " + Lang.harvestedCount() + " 条）"
			: "[ORQoL] 导出词表失败，详见日志";
		LOGGER.info(message);
		if (minecraft.player != null) {
			minecraft.player.sendOverlayMessage(Component.literal(message));
		}
	}
}

