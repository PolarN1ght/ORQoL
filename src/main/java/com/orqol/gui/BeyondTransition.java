package com.orqol.gui;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
import net.minecraft.network.chat.contents.TranslatableContents;

/** 领域重配可能已清空 level 和当前连接，根据原版过场页面识别，避免依赖服务器地址。 */
public final class BeyondTransition {
	private BeyondTransition() {}

	public static boolean drawIfNeeded(Screen screen, GuiGraphicsExtractor graphics) {
		Class<?> type = screen.getClass();
		boolean connection = type == ServerReconfigScreen.class || type == ProgressScreen.class;
		if (!connection && type != LevelLoadingScreen.class && type != GenericMessageScreen.class) {
			return false;
		}
		if (type == GenericMessageScreen.class
				&& (!(screen.getTitle().getContents() instanceof TranslatableContents message)
					|| !BeyondConnectLayout.isWorldMessage(message.getKey()))) {
			return false;
		}
		OrqolConfig config = OrqolConfig.get();
		if (config == null || config.safeMode
				|| !(connection ? config.beyondConnectScreens : config.beyondLoadingScreen)) {
			return false;
		}
		if (type == ProgressScreen.class) {
			// 原版进度标题固定在 y=70，高分辨率下可能与等比放大的字标重叠。
			RealmsUi.transitionBackground(graphics, screen.width, screen.height);
		} else {
			BeyondConnectRenderer.drawBrandBackground(graphics, screen.width, screen.height);
		}
		return true;
	}
}
