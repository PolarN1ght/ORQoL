package com.orqol.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;

/**
 * 玩家真实背包的客户端快照。
 *
 * <p>服务器 GUI（拍卖行、主菜单…）会把玩家背包 36 格换成它自己的按钮，这时 {@code player.getInventory()}
 * 读到的不是真物品。这里在世界里（没有界面、菜单就是玩家背包）定期把 36 格复制一份，快速上架窗口
 * 在服务器 GUI 还没关干净时先显示快照——窗口一出现就有物品，不需要先关界面再开窗。
 *
 * <p>快照只用于**显示和选择**；真正换手前会核对服务端恢复后的真实背包，内容不一致就拒绝。
 */
public final class InventorySnapshot {
	private static final ItemStack[] STACKS = new ItemStack[36];
	private static int ticks;

	static {
		Arrays.fill(STACKS, ItemStack.EMPTY);
	}

	private InventorySnapshot() {
	}

	/**
	 * 由客户端 tick 调用：只在「世界 + 玩家背包菜单」时刷新，避免把服务器 GUI 的按钮当成背包。
	 *
	 * <p>性能：每 10 tick 才跑一次，稳态下只做 36 次 {@code ItemStack.matches} 比较（无分配、无字符串），
	 * 只有真的变了的格子才 {@code copy()} 一个新栈。
	 */
	public static void tick(Minecraft minecraft) {
		if (++ticks % 10 != 0) {
			return;
		}
		if (minecraft == null || minecraft.player == null || minecraft.gui == null) {
			return;
		}
		if (minecraft.gui.screen() != null) {
			return;
		}
		if (minecraft.player.containerMenu != minecraft.player.inventoryMenu) {
			return;
		}
		var inventory = minecraft.player.getInventory();
		for (int i = 0; i < 36; i++) {
			ItemStack live = inventory.getItem(i);
			if (!ItemStack.matches(STACKS[i], live)) {
				STACKS[i] = live.copy();
			}
		}
	}

	/** 快照内容；没有快照时是空。 */
	public static ItemStack get(int index) {
		if (index < 0 || index >= 36) {
			return ItemStack.EMPTY;
		}
		return STACKS[index];
	}

	/** 现在能不能读真实背包（服务器 GUI 已关干净）。 */
	public static boolean live(Minecraft minecraft) {
		return minecraft != null && minecraft.player != null
			&& minecraft.player.containerMenu == minecraft.player.inventoryMenu;
	}

	/** 优先真实背包，服务器 GUI 还没关干净时退回快照。 */
	public static ItemStack item(Minecraft minecraft, int index) {
		if (live(minecraft)) {
			return minecraft.player.getInventory().getItem(index);
		}
		return get(index);
	}
}
