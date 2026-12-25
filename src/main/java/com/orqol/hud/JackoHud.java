package com.orqol.hud;

import com.orqol.OrQol;
import com.orqol.client.JackoForecast;
import com.orqol.client.JackoTrades;
import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/** Shares only the on-screen slot with Streaks, never the task state or the container overlay. */
final class JackoHud {
	private static final int STEP = 22, HEIGHT = 46;
	private static final int GOLD = 0xFFFFCE70, GREEN = 0xFF9EF397;
	private static final String[] NUMBERS = {"1", "2", "3", "4", "5"};
	private static JackoForecast.Crop lastCrop;
	private static boolean lastNext, lastZh;
	private static Component label;
	private static boolean failed;

	private JackoHud() {}

	static boolean drawIfVisible(GuiGraphicsExtractor g) {
		JackoForecast report = JackoTrades.current();
		if (report == null || failed || !OrqolConfig.get().jackoHudEnabled) return false;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.font == null) return false;
		try {
			draw(g, mc.font, report, JackoTrades.day(), OrqolConfig.get().langEnabled);
			return true;
		} catch (RuntimeException e) {
			failed = true;
			OrQol.LOGGER.warn("[ORQoL] Jacko 收购提示绘制失败，恢复提交清单", e);
			return false;
		}
	}

	static void draw(GuiGraphicsExtractor g, Font font, JackoForecast report, int day, boolean zh) {
		int active = Math.max(0, day - 1);
		int accent = day == 0 ? GOLD : GREEN;
		var crop = report.crop(active);
		boolean next = day == 0;
		if (lastCrop != crop || lastNext != next || lastZh != zh) {
			label = zh ? Lang.cjkComponent((next ? "下次 " : "今日 ") + crop.zh(), Style.EMPTY)
				: Component.literal((next ? "Next " : "Today ") + crop.en());
			lastCrop = crop;
			lastNext = next;
			lastZh = zh;
		}
		int labelWidth = font.width(label);
		int w = Math.max(STEP * JackoForecast.DAYS + 6, font.width("Jacko") + labelWidth + 18);
		int x = g.guiWidth() - w - 6, y = 6;
		g.fill(x, y, x + w, y + HEIGHT, 0xBC171719);
		g.fill(x, y, x + w, y + 1, 0xFFB78A4D);
		g.text(font, "Jacko", x + 5, y + 4, GOLD, true);
		g.text(font, label, x + w - labelWidth - 5, y + 4, accent, true);
		int start = x + (w - STEP * JackoForecast.DAYS) / 2;
		for (int i = 0; i < JackoForecast.DAYS; i++) {
			int left = start + STEP * i;
			if (i == active) {
				g.fill(left + 1, y + 14, left + STEP - 1, y + 44, (accent & 0xFFFFFF) | 0x34000000);
				g.fill(left + 1, y + 44, left + STEP - 1, y + 45, accent);
			}
			g.blit(RenderPipelines.GUI_TEXTURED, report.crop(i).texture(), left + 3, y + 16,
				0f, 0f, 16, 16, 16, 16, i < active ? 0x80AAAAAA : 0xFFFFFFFF);
			String number = NUMBERS[i];
			g.text(font, number, left + (STEP - font.width(number)) / 2, y + 34,
				i < active ? 0xFF858585 : i == active ? accent : 0xFFF4F0E7, true);
		}
	}
}
