package com.orqol.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/** 每个箱子界面各自缓存命中格子。双箱最多 54 格，一个 long 就够。 */
public final class StreakChestHighlights {
	public interface View {
		StreakChestHighlights orqol$streakHighlights();
	}

	private static final int GREEN = 0x7044FF66;
	private final int containerId;
	private final long allSlots;
	private long dirty;
	private List<StreakTasks.Entry> scannedTasks;
	private long matches;

	StreakChestHighlights(int containerId, int size) {
		this.containerId = containerId;
		allSlots = (1L << size) - 1;
	}

	// 只标记当前箱子中受影响的槽位，同一批更新合并到下一帧。-1 代表整包。
	public static void onContentsChanged(int containerId, int slot) {
		if (containerId <= 0 || !(Minecraft.getInstance().gui.screen() instanceof View view)) return;
		StreakChestHighlights cache = view.orqol$streakHighlights();
		if (cache != null && cache.containerId == containerId) cache.invalidate(slot);
	}

	public void invalidate(int slot) {
		if (slot == -1) dirty = allSlots;
		else if (slot >= 0 && slot < 54) dirty |= allSlots & (1L << slot);
	}

	public static boolean storage(int rows, String title) {
		// OR 的商店、图鉴等也使用 ChestMenu，面板标题以自定义偏移字形开头。
		return (rows == 3 || rows == 6) && !title.startsWith("\ueff3");
	}

	public static StreakChestHighlights forChest(ChestMenu menu, String title) {
		return storage(menu.getRowCount(), title)
			? new StreakChestHighlights(menu.containerId, menu.getRowCount() * 9) : null;
	}

	long matchingSlots(Container chest, List<StreakTasks.Entry> tasks) {
		if (scannedTasks != tasks) {
			scannedTasks = tasks;
			dirty = allSlots;
		}
		matches &= ~dirty;
		for (; dirty != 0; dirty &= dirty - 1) {
			int i = Long.numberOfTrailingZeros(dirty);
			ItemStack stack = chest.getItem(i);
			if (stack.isEmpty()) continue;
			for (int j = 0; j < tasks.size(); j++) {
				if (StreakTasks.sameRequirement(stack, tasks.get(j).stack())) {
					matches |= 1L << i;
					break;
				}
			}
		}
		return matches;
	}

	public void draw(GuiGraphicsExtractor graphics, ChestMenu menu, List<StreakTasks.Entry> tasks) {
		// 只取箱子自身的物品，不扫描后面的玩家背包。稳定帧只遍历置位的槽位。
		long bits = matchingSlots(menu.getContainer(), tasks);
		if (bits == 0) return;
		// OR 的双箱标题字形覆盖整个箱子。让绿底排在标题贴图后、原版物品前，全箱共用一层。
		graphics.nextStratum();
		for (; bits != 0; bits &= bits - 1) {
			Slot slot = menu.slots.get(Long.numberOfTrailingZeros(bits));
			graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, GREEN);
		}
	}
}
