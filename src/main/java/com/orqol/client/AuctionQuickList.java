package com.orqol.client;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * 「快速上架」：拍卖界面点「+」→ 打开自绘窗口 → 确认后把物品换到主手、间隔发两次
 * {@code /auction 价格}。
 *
 * <p>拍卖界面的「+」是真实槽位物品（paper/firework_star + {@code custom_model_data=8598} →
 * {@code custom/ui/auction_house/listing_add}），所以入口挂在容器界面的鼠标点击上，而不是坐标。
 *
 * <p>发两次命令的原因：服务器第一次只回「Looking to auction ... Click to confirm auction...」，
 * 同价再来一次才真正上架（确认窗口约 20 秒）。
 */
public final class AuctionQuickList {
	/** listing_add 模型的 custom_model_data 阈值（服务端资源包 items/*.json）。 */
	private static final float LISTING_ADD_MODEL = 8598f;

	private record Step(int at, Runnable action) {
	}

	private static final List<Step> STEPS = new ArrayList<>();
	private static int stepTicks;
	private static boolean openPending;
	private static ItemStack pendingStack = ItemStack.EMPTY;
	/** 打开窗口前的拍卖界面：ESC 取消时原样放回去（容器没关，服务端状态还在）。 */
	private static net.minecraft.client.gui.screens.Screen previousScreen;

	private AuctionQuickList() {
	}

	/** 是不是拍卖界面里的「+」格子。 */
	public static boolean isPlusItem(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		var model = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		if (model != null) {
			Float value = model.getFloat(0);
			if (value != null && Math.abs(value - LISTING_ADD_MODEL) < 0.01f) {
				return true;
			}
		}
		var itemModel = stack.get(DataComponents.ITEM_MODEL);
		if (itemModel != null && itemModel.getPath().contains("auction_house/listing_add")) {
			return true;
		}
		// 兜底：资源包换了阈值时，按「+」格子的提示文本（Command: /auction [Price]）认。
		if (mentionsAuction(stack.getHoverName().getString())) {
			return true;
		}
		var lore = stack.get(DataComponents.LORE);
		if (lore != null) {
			for (Component line : lore.lines()) {
				if (line != null && mentionsAuction(line.getString())) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean mentionsAuction(String text) {
		return text != null && text.toLowerCase(Locale.ROOT).contains("/auction");
	}

	/** 由点击 mixin 调用：下一 tick 关掉拍卖容器并打开窗口（不在鼠标事件里改界面）。 */
	public static void requestOpen() {
		if (!OrqolConfig.get().auctionQuickList) {
			return;
		}
		openPending = true;
	}

	public static void tick(Minecraft minecraft) {
		if (openPending) {
			openPending = false;
			open(minecraft);
		}
		if (STEPS.isEmpty()) {
			return;
		}
		stepTicks++;
		Iterator<Step> iterator = STEPS.iterator();
		while (iterator.hasNext()) {
			Step step = iterator.next();
			if (stepTicks >= step.at()) {
				iterator.remove();
				try {
					step.action().run();
				} catch (Throwable t) {
					OrQol.LOGGER.warn("[ORQoL] 快速上架步骤失败", t);
				}
			}
		}
		if (STEPS.isEmpty()) {
			stepTicks = 0;
		}
	}

	private static void open(Minecraft minecraft) {
		if (minecraft == null || minecraft.player == null || minecraft.gui == null) {
			return;
		}
		// 先不关拍卖容器：ESC 取消时直接把原界面放回去即可（服务端 GUI 状态不丢）。
		// 容器在确认时才关，关掉之后才能对玩家背包（容器 0）发点击。
		previousScreen = minecraft.gui.screen();
		minecraft.gui.setScreen(new com.orqol.gui.AuctionListScreen());
		OrQol.LOGGER.info("[ORQoL] 快速上架窗口已打开");
	}

	/** ESC 取消：把拍卖界面原样放回去，不发任何命令。 */
	public static void restorePrevious() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.gui == null) {
			return;
		}
		net.minecraft.client.gui.screens.Screen screen = previousScreen;
		previousScreen = null;
		minecraft.gui.setScreen(screen);
	}

	/**
	 * 确认上架：{@code inventoryIndex} 是背包下标（0..8 快捷栏，9..35 主背包）。
	 *
	 * <p>快捷栏物品：切到那一格即可（主手就是选中格）。主背包物品：用一次
	 * {@code ContainerInput.SWAP}（数字键交换）把它换进快捷栏——优先空槽，没空槽就换进当前
	 * 选中格。换完再发命令（两次命令间隔约 1 秒）。
	 */
	public static void submit(int inventoryIndex, long price) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null || minecraft.getConnection() == null) {
			return;
		}
		Inventory inventory = minecraft.player.getInventory();
		ItemStack stack = inventory.getItem(inventoryIndex);
		if (stack.isEmpty()) {
			return;
		}
		int selected = inventory.getSelectedSlot();
		boolean needSwap = inventoryIndex >= 9;
		int hotbar = selected;
		if (needSwap) {
			for (int i = 0; i < 9; i++) {
				if (inventory.getItem(i).isEmpty()) {
					hotbar = i;
					break;
				}
			}
		}
		final int target = hotbar;
		final boolean swap = needSwap;
		final String command = "auction " + price;

		previousScreen = null;
		if (minecraft.gui != null) {
			minecraft.gui.setScreen(null);
		}
		// 面板还在的话先关掉：之后对背包（容器 0）的交换点击才有效。
		if (minecraft.player.containerMenu != minecraft.player.inventoryMenu) {
			try {
				minecraft.player.closeContainer();
			} catch (Throwable t) {
				OrQol.LOGGER.warn("[ORQoL] 快速上架：关闭拍卖容器失败", t);
			}
		}
		STEPS.clear();
		stepTicks = 0;
		pendingStack = stack.copy();
		STEPS.add(new Step(1, () -> handOff(inventoryIndex, target, swap)));
		STEPS.add(new Step(5, () -> sendIfInHand(command)));
		// 第二条无条件发：服务器确认时可能已经把主手物品收走，不能再按主手内容判断。
		STEPS.add(new Step(25, () -> send(command)));
		OrQol.LOGGER.info("[ORQoL] 快速上架：背包槽 {} 价格 {}（换手={} 目标格={}）",
			inventoryIndex, price, swap, target);
	}

	private static void handOff(int inventoryIndex, int hotbar, boolean swap) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null || minecraft.getConnection() == null) {
			return;
		}
		if (swap) {
			if (minecraft.gameMode == null) {
				return;
			}
			int slotId = findMenuSlot(minecraft.player, inventoryIndex);
			if (slotId < 0) {
				OrQol.LOGGER.warn("[ORQoL] 快速上架：背包槽 {} 在当前菜单里找不到", inventoryIndex);
				return;
			}
			AbstractContainerMenu menu = minecraft.player.containerMenu;
			minecraft.gameMode.handleContainerInput(menu.containerId, slotId, hotbar, ContainerInput.SWAP,
				minecraft.player);
		}
		minecraft.player.getInventory().setSelectedSlot(hotbar);
		minecraft.getConnection().send(new ServerboundSetCarriedItemPacket(hotbar));
	}

	private static void send(String command) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.getConnection() == null) {
			return;
		}
		minecraft.getConnection().sendCommand(command);
	}

	/**
	 * 发命令前再看一眼主手：换手失败（菜单里找不到槽位、服务器拒绝点击）时绝不能把手上原来的
	 * 东西当成要上架的物品卖掉。
	 */
	private static void sendIfInHand(String command) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null || minecraft.getConnection() == null) {
			return;
		}
		ItemStack hand = minecraft.player.getInventory().getSelectedItem();
		if (hand.isEmpty() || !ItemStack.isSameItemSameComponents(hand, pendingStack)
				|| hand.getCount() != pendingStack.getCount()) {
			OrQol.LOGGER.warn("[ORQoL] 快速上架：主手物品与要上架的不一致，取消发送 /{}", command);
			STEPS.clear();
			return;
		}
		minecraft.getConnection().sendCommand(command);
	}

	private static int findMenuSlot(Player player, int inventoryIndex) {
		AbstractContainerMenu menu = player.containerMenu;
		if (menu == null) {
			return -1;
		}
		for (Slot slot : menu.slots) {
			if (slot != null && slot.container == player.getInventory()
					&& slot.getContainerSlot() == inventoryIndex) {
				return slot.index;
			}
		}
		return -1;
	}
}
