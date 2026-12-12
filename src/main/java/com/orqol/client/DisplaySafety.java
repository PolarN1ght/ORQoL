package com.orqol.client;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;

/**
 * Keeps the client out of exclusive fullscreen, which reliably freezes this machine.
 *
 * <p>26.3's {@code exclusiveFullscreen} option puts the window into a real display-mode swapchain.
 * Whenever the shell steals focus — opening Explorer from the "open pack folder" button, alt-tab,
 * a launcher window — the surface can no longer be acquired
 * ({@code SurfaceException: Cannot acquire minimized window}) and the render thread ends up stuck in
 * the driver with no chance to recover: window unresponsive, 0% CPU, and not even jstack/jcmd can
 * attach. Borderless fullscreen ({@code fullscreen=true, exclusiveFullscreen=false}) keeps the same
 * picture without that failure mode.
 */
public final class DisplaySafety {
	private static boolean checked;

	private DisplaySafety() {
	}

	public static void check(Minecraft client) {
		if (checked) {
			return;
		}
		checked = true;
		if (!OrqolConfig.get().forceBorderlessFullscreen) {
			return;
		}
		try {
			var option = client.options.exclusiveFullscreen();
			if (option.get()) {
				option.set(false);
				client.options.save();
				OrQol.LOGGER.warn("[ORQoL] exclusive fullscreen was enabled; switched to borderless fullscreen "
					+ "(set forceBorderlessFullscreen=false in config/orqol.json to keep the old behaviour)");
				if (client.player != null) {
					client.player.sendSystemMessage(
						net.minecraft.network.chat.Component.literal(
							"[ORQoL] 已自动关闭独占全屏（它会让你在打开文件夹/切窗时卡死）"));
				}
			}
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] could not switch off exclusive fullscreen", t);
		}
	}
}
