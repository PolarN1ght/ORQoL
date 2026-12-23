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
	private static final int PHASE_NONE = 0;
	private static final int PHASE_CLOSING = 1;
	/** 确认后正在后台关闭服务器 GUI 的阶段。 */
	private static int phase = PHASE_NONE;
	private static int phaseTicks;
	private static int closedTicks;
	private static int pendingIndex;
	private static long pendingPrice;
	/** 下一 tick 打开快速上架窗口。 */
	private static boolean openPending;
	/** >0 时倒计时，到 0 就发 auctionhouse 重新打开拍卖行界面。 */
	private static int reopenDelay;
	/** 拍卖行界面重开后，倒计时轮询「我的挂单」页签。 */
	private static int tabPoll;
	private static int tabClicks;
	/** 要上架的物品快照：发命令前核对主手用。 */
	private static ItemStack pendingStack = ItemStack.EMPTY;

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

	/** 由点击 mixin 调用：下一 tick 把窗口盖在拍卖行界面上，拍卖行界面保持打开。 */
	public static void requestOpen() {
		if (!OrqolConfig.get().auctionQuickList) {
			return;
		}
		openPending = true;
	}

	public static void tick(Minecraft minecraft) {
		// 世界里定期记下真实背包，窗口在服务器 GUI 关干净之前先用它显示物品
		InventorySnapshot.tick(minecraft);
		if (openPending) {
			openPending = false;
			if (minecraft != null && minecraft.gui != null && minecraft.player != null) {
				com.orqol.gui.AuctionListScreen.setPreviousScreen(minecraft.gui.screen());
				minecraft.gui.setScreen(new com.orqol.gui.AuctionListScreen());
				OrQol.LOGGER.info("[ORQoL] 快速上架窗口已打开（拍卖行界面保持打开，窗口盖在上面）");
			}
		}
		if (phase == PHASE_CLOSING) {
			tickClosing(minecraft);
		}
		tickReopen();
		if (tabPoll > 0) {
			tickTab(minecraft);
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

	/**
	 * 确认上架的第一步：窗口还盖着，后台把拍卖行那套服务器 GUI 一层层关掉（每层一个关闭包），
	 * 等真实背包回来了再换手发命令。关闭包不能走 {@code player.closeContainer()}——它会
	 * {@code setScreen(null)} 把窗口关掉；服务端回的关闭包也由 {@code QuickListContainerCloseMixin} 挡住。
	 */
	private static void tickClosing(Minecraft minecraft) {
		if (minecraft == null || minecraft.player == null || minecraft.getConnection() == null) {
			phase = PHASE_NONE;
			return;
		}
		if (++phaseTicks > 160) {
			OrQol.LOGGER.warn("[ORQoL] 快速上架：关闭服务器界面/等待背包恢复超时（{} tick），未上架", phaseTicks);
			phase = PHASE_NONE;
			com.orqol.gui.AuctionListScreen.setStatus("关闭拍卖行界面超时");
			scheduleReopen(2);
			return;
		}
		if (minecraft.player.containerMenu != minecraft.player.inventoryMenu) {
			int containerId = minecraft.player.containerMenu.containerId;
			OrQol.LOGGER.info("[ORQoL] 快速上架：关闭服务器界面 id={} menu={}",
				containerId, minecraft.player.containerMenu.getClass().getSimpleName());
			minecraft.player.containerMenu = minecraft.player.inventoryMenu;
			minecraft.getConnection().send(
				new net.minecraft.network.protocol.game.ServerboundContainerClosePacket(containerId));
			closedTicks = 0;
			return;
		}
		// 界面都关了：服务器把真实背包还回来可能滞后几个 tick，轮询等它
		ItemStack live = minecraft.player.getInventory().getItem(pendingIndex);
		boolean match = !live.isEmpty() && ItemStack.isSameItemSameComponents(live, pendingStack)
			&& live.getCount() == pendingStack.getCount();
		if (!match) {
			if (++closedTicks < 60) {
				return;   // 最多再等约 3 秒
			}
			OrQol.LOGGER.warn("[ORQoL] 快速上架：背包未恢复或物品不匹配，未上架"
					+ "（槽 {} 期望「{}」x{}，实际「{}」x{}，菜单 {}）",
				pendingIndex, pendingStack.getHoverName().getString(), pendingStack.getCount(),
				live.isEmpty() ? "空" : live.getHoverName().getString(), live.getCount(),
				minecraft.player.containerMenu.getClass().getSimpleName());
			phase = PHASE_NONE;
			com.orqol.gui.AuctionListScreen.setStatus("背包物品未恢复，未上架");
			scheduleReopen(2);
			return;
		}
		OrQol.LOGGER.info("[ORQoL] 快速上架：服务器界面已关，背包已恢复（槽 {}「{}」x{}）",
			pendingIndex, live.getHoverName().getString(), live.getCount());
		phase = PHASE_NONE;
		startHandoff(pendingIndex, pendingPrice);
	}

	/** 上架流程（后台关 GUI）进行中：这时 ESC 不关窗口。 */
	public static boolean isBusy() {
		return phase != PHASE_NONE;
	}

	/** 关容器结束后仍有换手、确认和重开步骤，窗口在此期间不能重复提交。 */
	public static boolean listingInProgress() {
		return isBusy() || !STEPS.isEmpty() || reopenDelay > 0;
	}

	/** 安排若干 tick 后重新打开拍卖行界面（用户要求：确认上架或 ESC 取消后都回到拍卖行）。 */
	public static void scheduleReopen(int ticks) {
		reopenDelay = Math.max(1, ticks);
	}

	private static void tickReopen() {
		if (reopenDelay <= 0) {
			return;
		}
		reopenDelay--;
		if (reopenDelay == 0) {
			// 让 auctionhouse 打开的拍卖行界面可以顶掉我们的窗口（否则会被拦掉）
			com.orqol.gui.AuctionListScreen.allowReplaceNext();
			send("auctionhouse");
			// 界面打开后自动切到「我的挂单（Your listings）」那一页
			tabPoll = 100;
			tabClicks = 0;
			OrQol.LOGGER.info("[ORQoL] 快速上架：重新打开拍卖行界面，准备切到我的挂单");
		}
	}

	/** 拍卖行界面打开后，点一下「我的挂单/Your listings」页签。 */
	private static void tickTab(Minecraft minecraft) {
		tabPoll--;
		if (tabPoll <= 0 || minecraft == null || minecraft.player == null || minecraft.gui == null
				|| minecraft.gameMode == null) {
			return;
		}
		if (!(minecraft.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)) {
			return;
		}
		var menu = minecraft.player.containerMenu;
		if (menu == null || menu == minecraft.player.inventoryMenu) {
			return;
		}
		for (Slot slot : menu.slots) {
			ItemStack stack = slot.getItem();
			if (stack.isEmpty()) {
				continue;
			}
			String name = stack.getHoverName().getString();
			if (isMyListingsTab(name)) {
				minecraft.gameMode.handleContainerInput(menu.containerId, slot.index, 0,
					ContainerInput.PICKUP, minecraft.player);
				tabPoll = 0;
				tabClicks++;
				OrQol.LOGGER.info("[ORQoL] 快速上架：切到「{}」页（槽 {}）", name, slot.index);
				return;
			}
		}
	}

	private static boolean isMyListingsTab(String name) {
		if (name == null || name.isEmpty()) {
			return false;
		}
		return name.contains("Your listings") || name.contains("你的上架") || name.contains("我的上架")
			|| name.contains("我的挂单") || name.contains("你的挂单") || name.contains("挂单");
	}

	/**
	 * ESC 取消：只关窗口。拍卖行界面在开窗前已经被关掉（不然看不到真背包），
	 * 需要回拍卖行时由玩家用 /auctionhouse 重新打开。
	 */
	public static void restorePrevious() {
		// 不再恢复旧界面：拍卖行容器的菜单已经关了，回去要靠 /auctionhouse。
	}

	/**
	 * 确认上架：{@code inventoryIndex} 是背包下标（0..8 快捷栏，9..35 主背包）。
	 *
	 * <p>拍卖行界面还开着（窗口盖在上面），所以先进入 CLOSING 阶段：后台逐层关掉服务器 GUI，
	 * 等真实背包回来、核对物品无误后再换手发命令。窗口全程不动，玩家看不到切换。
	 */
	public static void submit(int inventoryIndex, long price) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null || minecraft.getConnection() == null) {
			return;
		}
		if (phase != PHASE_NONE) {
			return;
		}
		ItemStack wanted = InventorySnapshot.item(minecraft, inventoryIndex);
		if (wanted.isEmpty()) {
			com.orqol.gui.AuctionListScreen.setStatus("这个格子里没有物品");
			return;
		}
		pendingIndex = inventoryIndex;
		pendingPrice = price;
		pendingStack = wanted.copy();
		phase = PHASE_CLOSING;
		phaseTicks = 0;
		closedTicks = 0;
		com.orqol.gui.AuctionListScreen.setStatus("上架中…");
	}

	/** 背包已恢复真实物品：换手（SWAP 进快捷栏）+ 发两次命令 + 重开拍卖行。 */
	private static void startHandoff(int inventoryIndex, long price) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null || minecraft.getConnection() == null) {
			return;
		}
		Inventory inventory = minecraft.player.getInventory();
		ItemStack stack = inventory.getItem(inventoryIndex);
		if (stack.isEmpty()) {
			com.orqol.gui.AuctionListScreen.setStatus("物品已经不在原来的格子里了");
			scheduleReopen(2);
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

		STEPS.clear();
		stepTicks = 0;
		pendingStack = stack.copy();
		STEPS.add(new Step(3, () -> handOff(inventoryIndex, target, swap)));
		STEPS.add(new Step(6, () -> sendIfInHand(command)));
		// 第二条无条件发：服务器确认时可能已经把主手物品收走，不能再按主手内容判断。
		// 两次 /auction 间隔 22 tick（1.1 秒）：服务端有“说话太快”限速，0.5 秒间隔偶尔会被拦。
		STEPS.add(new Step(28, () -> send(command)));
		// 两条命令发完后再隔 22 tick（1.1 秒）才发 auctionhouse，避免第三条命令立刻撞上限速。
		scheduleReopen(50);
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
