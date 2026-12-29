package com.orqol.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.orqol.client.InventorySnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.client.gui.screens.dialog.WaitingForResponseScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 仅由背包下方的按钮和它们的搜索框发起。所有状态都在客户端主线程更新。 */
public final class NavigatorReturn {
	private static final NavigatorRoute<Screen> ROUTE = new NavigatorRoute<>();
	private static boolean suppressRepeat;

	private NavigatorReturn() {}

	static void send(Minecraft mc, String command) {
		reset();
		if (mc.player == null || mc.getConnection() == null) return;
		if (mc.gui.screen() instanceof InventoryScreen inventory && inventory.getMenu() == mc.player.inventoryMenu) {
			if (InventorySnapshot.live(mc) && (command.equals("ah") || command.startsWith("ah "))) {
				InventorySnapshot.capture(mc.player.getInventory());
			}
			ROUTE.begin(inventory, command, System.nanoTime());
		}
		mc.getConnection().sendCommand(command);
	}

	private static boolean valid(Minecraft mc) {
		return mc.level != null && mc.player != null && mc.player.isAlive() && mc.getConnection() != null
			&& ROUTE.parent() instanceof InventoryScreen inventory && inventory.getMenu() == mc.player.inventoryMenu;
	}

	/** 在 setScreen 完成后观察实际显示的页面，跳过被别的弹窗拦截的切换。 */
	public static void screenChanged() {
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.gui == null) return;
		if (mc.gui.screen() instanceof AuctionListScreen listing && listing.fromInventory()) {
			ROUTE.begin(listing.parent(), "auctionhouse", System.nanoTime());
		}
		if (ROUTE.parent() == null) return;
		if (!valid(mc)) {
			reset();
			return;
		}
		Screen screen = mc.gui.screen();
		boolean menu = screen instanceof AbstractContainerScreen<?> container
			&& container.getMenu() == mc.player.containerMenu && container.getMenu().containerId > 0;
		boolean dialog = screen instanceof DialogScreen<?> || screen instanceof WaitingForResponseScreen;
		ROUTE.shown(screen, menu || dialog || screen instanceof AuctionListScreen, System.nanoTime());
		suppressRepeat = screen != null && screen == ROUTE.parent();
	}

	/** 此时原版已结束服务器菜单并恢复 inventoryMenu。直接切到原背包，避免鼠标先被世界抓回。 */
	public static Screen closeTarget(LocalPlayer player, Screen original) {
		if (original != null || ROUTE.parent() == null) return original;
		Minecraft mc = Minecraft.getInstance();
		if (player != mc.player || !valid(mc) || player.containerMenu != player.inventoryMenu) return original;
		return ROUTE.closeTarget(mc.gui.screen());
	}

	public static boolean returnedFrom(Screen closed) {
		return ROUTE.parent() != null && ROUTE.returned(closed, Minecraft.getInstance().gui.screen());
	}

	public static void slotClicked(AbstractContainerScreen<?> screen, Slot slot, int button, ContainerInput input) {
		if (ROUTE.closeTarget(screen) == null || !(screen.getMenu() instanceof ChestMenu menu)) return;
		// 原版已把鼠标右键转换为容器按钮 1。Shift 右键是 QUICK_MOVE，不能触发预览。
		boolean preview = input == ContainerInput.PICKUP && button == 1 && slot != null
			&& isArtPreview(slot.getItem(), slot.container == menu.getContainer());
		ROUTE.slotClicked(screen, menu.containerId, preview, System.nanoTime());
	}

	static boolean isArtPreview(ItemStack stack, boolean menuSlot) {
		// 乐谱也有相同的预览提示。只读画框的原始操作行，不依赖作品名、译文或资源包模型号。
		if (!stack.is(Items.ITEM_FRAME)) return false;
		var lore = stack.get(DataComponents.LORE);
		if (lore == null) return false;
		// 服务器也会借用玩家槽位展示挂单，此处还须有打开或撤回挂单的操作。
		boolean listing = false;
		boolean preview = false;
		for (var line : lore.lines()) {
			String text = line.getString().stripTrailing();
			if (text.endsWith("Right-Click to Preview")) preview = true;
			if (AuctionListing.openOrRemove(text)) listing = true;
		}
		return preview && (menuSlot || listing);
	}

	public static boolean keepInventoryOnServerClose(int containerId) {
		if (ROUTE.parent() == null) return false;
		Minecraft mc = Minecraft.getInstance();
		if (!valid(mc)) return false;
		long now = System.nanoTime();
		Screen screen = mc.gui.screen();
		ROUTE.serverClosing(screen, containerId, now);
		// 服务器切页时可能补发上一页的关闭包。此时保留正在等待的背包。
		return mc.player.containerMenu == mc.player.inventoryMenu && ROUTE.awaitingMenu(screen, now);
	}

	/** 只挡住长按退出键产生的自动重复，下一次主动按键仍可立即关闭背包。 */
	public static boolean repeat(int action, KeyEvent event) {
		if (!suppressRepeat) return false;
		if (action != InputConstants.REPEAT) {
			suppressRepeat = false;
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		return mc.gui.screen() == ROUTE.parent() && (event.isEscape() || mc.options.keyInventory.matches(event));
	}

	public static void reset() {
		ROUTE.clear();
		suppressRepeat = false;
	}
}
