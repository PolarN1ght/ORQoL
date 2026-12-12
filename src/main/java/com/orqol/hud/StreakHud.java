package com.orqol.hud;

import com.orqol.OrQol;
import com.orqol.client.StreakTasks;
import com.orqol.config.OrqolConfig;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 把「每日连续任务」要提交的材料画在 HUD 上，界面关掉以后也还在。
 *
 * <p>物品按背包里的大小画（16x16，{@link GuiGraphicsExtractor#item}），右边跟一行
 * {@code 已交/需要}：没凑齐是白色，凑齐了变绿色。列表来自 {@link StreakTasks}，
 * 服务端刷新提交要求时会跟着换。
 *
 * <p>位置由配置里的左上角坐标决定（{@code streakHudX == -1} 表示自动贴右上角），
 * 可以用 {@code /orqol streak offset <x> <y>} 调，{@code on|off} 或快捷键总开关。
 */
public class StreakHud implements HudElement {
	private static final int ICON = 16;
	private static final int ROW_GAP = 2;
	private static final int TEXT_GAP = 3;
	private static final int PADDING = 3;

	private static boolean disabledByError;
	/** 上一次画出来的清单，用来只在内容变化时打一行日志（排查「HUD 没有显示」）。 */
	private static List<StreakTasks.Entry> lastDrawn;

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		if (disabledByError) {
			return;
		}
		try {
			extract(graphics);
		} catch (Throwable t) {
			disabledByError = true;
			OrQol.LOGGER.error("[ORQoL] 提交清单 HUD 出错，已停用", t);
		}
	}

	private void extract(GuiGraphicsExtractor graphics) {
		OrqolConfig config = OrqolConfig.get();
		if (!config.streakHudEnabled) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || minecraft.font == null) {
			return;
		}
		List<StreakTasks.Entry> entries = StreakTasks.entries();
		if (entries.isEmpty()) {
			if (lastDrawn != null) {
				lastDrawn = null;
				OrQol.LOGGER.info("[ORQoL] 提交清单 HUD：清单为空，不画");
			}
			return;
		}
		Font font = minecraft.font;
		int rowHeight = ICON + ROW_GAP;

		int textWidth = 0;
		for (StreakTasks.Entry entry : entries) {
			textWidth = Math.max(textWidth, font.width(progressText(entry)));
		}
		int width = PADDING * 2 + ICON + TEXT_GAP + textWidth;
		int height = PADDING * 2 + entries.size() * rowHeight - ROW_GAP;

		int x = config.streakHudX;
		int y = config.streakHudY;
		if (x < 0) {
			x = graphics.guiWidth() - width - 6;
		}
		y = Math.max(2, Math.min(y, graphics.guiHeight() - height - 2));

		if (entries != lastDrawn) {
			lastDrawn = entries;
			OrQol.LOGGER.info("[ORQoL] 提交清单 HUD 绘制：{} 项 于 ({},{}) 尺寸 {}x{}",
				entries.size(), x, y, width, height);
		}
		drawList(graphics, font, entries, x, y);
	}

	/** 在给定左上角画一份清单（HUD 和「界面里叠一份」共用）。 */
	public static void drawList(GuiGraphicsExtractor graphics, Font font,
			List<StreakTasks.Entry> entries, int x, int y) {
		drawList(graphics, font, entries, x, y, true);
	}

	/**
	 * 画清单。{@code withIcons=false} 时只画「物品名 已交/需要」。
	 *
	 * <p>物品图标只在 HUD 阶段能正常渲染；在容器界面的绘制阶段（{@code extractRenderState}）
	 * 调 {@code graphics.item} 不会出图（0.6.5 的截图就是只有数字没有图标），所以界面叠加
	 * 走文字版。
	 */
	public static void drawList(GuiGraphicsExtractor graphics, Font font,
			List<StreakTasks.Entry> entries, int x, int y, boolean withIcons) {
		if (entries == null || entries.isEmpty()) {
			return;
		}
		int textWidth = 0;
		for (StreakTasks.Entry entry : entries) {
			textWidth = Math.max(textWidth, font.width(rowText(entry, withIcons)));
		}
		int iconWidth = withIcons ? ICON + TEXT_GAP : 0;
		int width = PADDING * 2 + iconWidth + textWidth;
		int height = PADDING * 2 + entries.size() * (ICON + ROW_GAP) - ROW_GAP;
		graphics.fill(x, y, x + width, y + height, 0x90000000);
		graphics.fill(x, y, x + width, y + 1, 0xFF6E6E6E);
		graphics.fill(x, y + height - 1, x + width, y + height, 0xFF6E6E6E);
		int rowY = y + PADDING;
		for (StreakTasks.Entry entry : entries) {
			if (withIcons) {
				graphics.item(entry.stack(), x + PADDING, rowY);
				graphics.itemDecorations(font, entry.stack(), x + PADDING, rowY);
			}
			boolean enough = StreakTasks.currentHave(entry.stack()) >= entry.need();
			graphics.text(font, Component.literal(rowText(entry, withIcons)),
				x + PADDING + iconWidth, rowY + 4,
				enough ? 0xFF55FF55 : 0xFFFFFFFF, true);
			rowY += ICON + ROW_GAP;
		}
	}

	/**
	 * 「已交/需要」。已交数量**每帧现算**（数背包），不是采集那一刻的快照：捡到材料以后
	 * HUD 上的数字要立刻跟着变，否则看起来就像「没更新」。
	 */
	private static String rowText(StreakTasks.Entry entry, boolean withIcons) {
		if (withIcons) {
			return progressText(entry);
		}
		return entry.stack().getHoverName().getString() + " " + progressText(entry);
	}

	private static String progressText(StreakTasks.Entry entry) {
		return StreakTasks.currentHave(entry.stack()) + "/" + entry.need();
	}
}
