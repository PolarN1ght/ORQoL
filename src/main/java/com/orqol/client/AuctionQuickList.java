package com.orqol.client;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.AuctionListScreen;
import com.orqol.gui.MenuText;
import com.orqol.gui.RequestConfirmScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;

/**
 * 「快速上架」：背包底栏或拍卖界面「+」→ 打开自绘窗口 → 确认后把物品换到主手、间隔发两次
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

	private static final int PHASE_NONE = 0;
	private static final int PHASE_CLOSING = 1;
	private static final int PHASE_HANDOFF = 2;
	private static int phase = PHASE_NONE;
	private static int phaseTicks;
	private static int closedTicks;
	private static int pendingIndex;
	private static long pendingPrice;
	private static AuctionHandoff handoff;
	/** 仅在下一 tick 仍是点击时的同一界面和菜单时才打开。 */
	private static AbstractContainerScreen<?> openPending;
	/** >0 时倒计时，到 0 就发 auctionhouse 重新打开拍卖行界面。 */
	private static int reopenDelay;
	/** 拍卖行界面重开后，倒计时轮询「我的挂单」页签。 */
	private static int tabPoll;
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

	public static void requestFromInventory(Minecraft mc) {
		if (mc.gui == null || !(mc.gui.screen() instanceof InventoryScreen inventory)
				|| !InventorySnapshot.live(mc) || inventory.getMenu() != mc.player.inventoryMenu) return;
		if (!inventory.getMenu().getCarried().isEmpty()) {
			mc.player.sendSystemMessage(Component.literal(MenuText.tr("请先放下鼠标上的物品")));
			return;
		}
		requestOpen(inventory);
	}

	public static void requestOpen(AbstractContainerScreen<?> parent) {
		if (OrqolConfig.get().auctionQuickList && !listingInProgress()) openPending = parent;
	}

	public static void tick(Minecraft minecraft) {
		// 世界里定期记下真实背包，窗口在服务器 GUI 关干净之前先用它显示物品
		InventorySnapshot.tick(minecraft);
		if (minecraft == null || minecraft.gui == null || minecraft.player == null
				|| !minecraft.player.isAlive() || minecraft.getConnection() == null) {
			openPending = null;
			tabPoll = 0;
			resetListing();
			return;
		}
		if (openPending != null) {
			var parent = openPending;
			openPending = null;
			if (parent == minecraft.gui.screen() && parent.getMenu() == minecraft.player.containerMenu
					&& parent.getMenu().getCarried().isEmpty() && !RequestConfirmScreen.active()
					&& OrqolConfig.get().auctionQuickList && !listingInProgress()) {
				tabPoll = 0;
				minecraft.gui.setScreen(new AuctionListScreen(parent));
			}
		}
		if (listingInProgress() && !AuctionListScreen.isVisible()) {
			resetListing();
			return;
		}
		if (phase == PHASE_CLOSING) tickClosing(minecraft);
		if (phase == PHASE_HANDOFF) tickHandoff(minecraft);
		tickReopen();
		if (tabPoll > 0) {
			tickTab(minecraft);
		}
	}

	private static void resetListing() {
		phase = PHASE_NONE;
		reopenDelay = 0;
		pendingStack = ItemStack.EMPTY;
		handoff = null;
	}

	/**
	 * 确认上架的第一步：窗口还盖着，后台把拍卖行那套服务器 GUI 一层层关掉（每层一个关闭包），
	 * 等真实背包回来了再换手发命令。关闭包不能走 {@code player.closeContainer()}——它会
	 * {@code setScreen(null)} 把窗口关掉；服务端回的关闭包也由 {@code QuickListContainerCloseMixin} 挡住。
	 */
	private static void tickClosing(Minecraft minecraft) {
		if (++phaseTicks > 160) {
			OrQol.LOGGER.warn("[ORQoL] 快速上架：关闭服务器界面/等待背包恢复超时（{} tick），未上架", phaseTicks);
			resetListing();
			AuctionListScreen.setStatus("关闭拍卖行界面超时");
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
		if (!ItemStack.matches(live, pendingStack)) {
			if (++closedTicks < 60) {
				return;   // 最多再等约 3 秒
			}
			OrQol.LOGGER.warn("[ORQoL] 快速上架：背包未恢复或物品不匹配，未上架"
					+ "（槽 {} 期望「{}」x{}，实际「{}」x{}，菜单 {}）",
				pendingIndex, pendingStack.getHoverName().getString(), pendingStack.getCount(),
				live.isEmpty() ? "空" : live.getHoverName().getString(), live.getCount(),
				minecraft.player.containerMenu.getClass().getSimpleName());
			resetListing();
			AuctionListScreen.setStatus("背包物品未恢复，未上架");
			scheduleReopen(2);
			return;
		}
		OrQol.LOGGER.info("[ORQoL] 快速上架：服务器界面已关，背包已恢复（槽 {}「{}」x{}）",
			pendingIndex, live.getHoverName().getString(), live.getCount());
		startHandoff(minecraft.player.getInventory());
	}

	/** 关闭容器或换手、发命令期间，避免其他后台任务打开容器。 */
	public static boolean isBusy() {
		return phase != PHASE_NONE;
	}

	/** 关容器结束后仍有换手、确认和重开步骤，窗口在此期间不能重复提交。 */
	public static boolean listingInProgress() {
		return isBusy() || reopenDelay > 0;
	}

	private static void scheduleReopen(int ticks) {
		reopenDelay = Math.max(1, ticks);
	}

	private static void tickReopen() {
		if (reopenDelay <= 0) {
			return;
		}
		reopenDelay--;
		if (reopenDelay == 0) {
			// 让 auctionhouse 打开的拍卖行界面可以顶掉我们的窗口（否则会被拦掉）
			AuctionListScreen.allowReplaceNext();
			send("auctionhouse");
			// 界面打开后自动切到「我的挂单（Your listings）」那一页
			tabPoll = 100;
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

	/** 背包入口直接换手，只有拍卖行的「+」需要关服务端菜单并等待真背包。 */
	public static void submit(int index, long price, ItemStack selected) {
		Minecraft mc = Minecraft.getInstance();
		if (listingInProgress() || mc == null || mc.player == null || mc.getConnection() == null
				|| !(mc.gui.screen() instanceof AuctionListScreen screen)
				|| index < 0 || index >= 36 || selected.isEmpty() || price <= 0 || price > 999_999_999) return;
		if (!ItemStack.matches(screen.itemAt(index), selected)) {
			AuctionListScreen.setStatus("物品已变化，请重选");
			return;
		}
		pendingIndex = index;
		pendingPrice = price;
		pendingStack = selected.copy();
		if (screen.fromInventory()) {
			startHandoff(mc.player.getInventory());
		} else {
			phase = PHASE_CLOSING;
			phaseTicks = 0;
			closedTicks = 0;
		}
	}

	private static void startHandoff(Inventory inventory) {
		handoff = AuctionHandoff.plan(pendingIndex, pendingStack, inventory, inventory.getSelectedSlot());
		phase = PHASE_HANDOFF;
		phaseTicks = 0;
		OrQol.LOGGER.info("[ORQoL] 快速上架：背包槽 {} 价格 {}（换手={} 目标格={}）",
			pendingIndex, pendingPrice, pendingIndex >= 9, handoff.target());
	}

	private static void tickHandoff(Minecraft mc) {
		if (!InventorySnapshot.live(mc) || !mc.player.inventoryMenu.getCarried().isEmpty()) {
			abortHandoff();
			return;
		}
		Inventory inventory = mc.player.getInventory();
		switch (handoff.step(++phaseTicks, inventory, inventory.getSelectedSlot())) {
			case WAIT -> {}
			case ABORT -> abortHandoff();
			case EQUIP -> {
				if (handoff.source() >= 9) {
					int slot = findMenuSlot(mc.player, handoff.source());
					if (mc.gameMode == null || slot < 0) {
						abortHandoff();
						return;
					}
					mc.gameMode.handleContainerInput(mc.player.inventoryMenu.containerId, slot, handoff.target(),
						ContainerInput.SWAP, mc.player);
				}
				inventory.setSelectedSlot(handoff.target());
				mc.getConnection().send(new ServerboundSetCarriedItemPacket(handoff.target()));
			}
			case SEND -> send("auction " + pendingPrice);
			case REOPEN -> {
				// 浮层遮住世界时定期快照不会运行，重开拍卖行前须记录成交和换手后的全部格子。
				InventorySnapshot.capture(inventory);
				resetListing();
				scheduleReopen(1);
			}
		}
	}

	private static void abortHandoff() {
		OrQol.LOGGER.warn("[ORQoL] 快速上架：菜单、原格或主手已变化，终止后续上架命令");
		resetListing();
		AuctionListScreen.setStatus("物品已变化，请重选");
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui.screen() instanceof AuctionListScreen screen && !screen.fromInventory()) {
			if (InventorySnapshot.live(mc)) InventorySnapshot.capture(mc.player.getInventory());
			scheduleReopen(22);
		}
	}

	private static void send(String command) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null && minecraft.getConnection() != null) {
			minecraft.getConnection().sendCommand(command);
		}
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
