package com.orqol.mixin;

import com.orqol.blocks.OrqolGate;
import com.orqol.client.StreakChestHighlights;
import com.orqol.config.OrqolConfig;
import com.orqol.client.PickupEcho;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

@Mixin(AbstractContainerScreen.class)
public abstract class InventoryDragMixin implements PickupEcho.View {
	@Shadow @Final protected Set<Slot> quickCraftSlots;
	@Shadow private int quickCraftingType;
	@Shadow protected abstract void slotClicked(Slot slot, int index, int button, ContainerInput input);

	/**
	 * 26.3 的 AbstractContainerMenu.doClick 最终把单格拖放递归为同按键的 PICKUP。
	 * 起源会为前两步 QUICK_CRAFT 回传旧光标，放下后却只同步目标格，留下重复物品。
	 * 在第一步发出前走原版单击入口，保留槽位锁和配方书回调，不过滤服务器纠正。
	 */
	@Inject(method = "quickCraftToSlots", at = @At("HEAD"), cancellable = true)
	private void orqol$singleInventoryDrop(CallbackInfo ci) {
		if (quickCraftSlots.size() != 1
			|| (quickCraftingType != AbstractContainerMenu.QUICKCRAFT_TYPE_CHARITABLE
				&& quickCraftingType != AbstractContainerMenu.QUICKCRAFT_TYPE_GREEDY)) return;

		Slot slot = quickCraftSlots.iterator().next();
		if (!orqol$eligible(slot)) return;
		var menu = ((AbstractContainerScreen<?>) (Object) this).getMenu();
		// 按下和松开之间可能发生过同步，重查原版加入拖放集合的条件。
		var carried = menu.getCarried();
		if (carried.isEmpty() || !AbstractContainerMenu.canItemQuickReplace(slot, carried, true)
			|| !slot.mayPlace(carried) || !menu.canDragTo(slot)) return;

		slotClicked(slot, slot.index, quickCraftingType, ContainerInput.PICKUP);
		ci.cancel();
	}

	@Unique
	private boolean orqol$eligible(Slot slot) {
		var screen = (AbstractContainerScreen<?>) (Object) this;
		var client = Minecraft.getInstance();
		var player = client.player;
		var menu = screen.getMenu();
		if (player == null || client.gui.screen() != screen || player.containerMenu != menu
			|| OrqolConfig.get().safeMode || !OrqolGate.isOriginRealms()) return false;

		if (slot.index < 0 || slot.index >= menu.slots.size() || menu.getSlot(slot.index) != slot) return false;
		if (screen instanceof InventoryScreen) {
			if (menu != player.inventoryMenu || slot.container != player.getInventory()
				|| slot.index < InventoryMenu.INV_SLOT_START || slot.index >= InventoryMenu.USE_ROW_SLOT_END) return false;
		} else if (!orqol$storageScreen(screen, menu)) {
			return false;
		}
		return true;
	}

	@Unique private PickupEcho orqol$echo;

	// Arm only for a real screen click that has passed the slot-lock hook.
	@Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;handleContainerInput(IIILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V"))
	private void orqol$beforeClick(Slot slot, int index, int button, ContainerInput input, CallbackInfo ci) {
		var previous = orqol$echo;
		orqol$echo = null;
		if (slot == null || button != 0) return;
		if (input == ContainerInput.PICKUP_ALL && previous != null && previous.unchangedDoubleClick(slot)) {
			orqol$echo = previous;
			return;
		}
		if (input != ContainerInput.PICKUP || !orqol$eligible(slot)) return;
		var menu = ((AbstractContainerScreen<?>) (Object) this).getMenu();
		if (!slot.hasItem() && !menu.getCarried().isEmpty()) {
			orqol$echo = new PickupEcho(menu, slot);
		} else if (previous != null && previous.retake(menu, slot)) {
			orqol$echo = previous;
		}
	}

	@Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
		at = @At("RETURN"))
	private void orqol$afterClick(Slot slot, int index, int button, ContainerInput input, CallbackInfo ci) {
		if (orqol$echo != null && !orqol$echo.afterClick(((AbstractContainerScreen<?>) (Object) this).getMenu())) {
			orqol$echo = null;
		}
	}

	@Override
	public void orqol$afterInventorySync(ClientboundContainerSetSlotPacket packet) {
		if (orqol$echo != null && !orqol$echo.acknowledge(((AbstractContainerScreen<?>) (Object) this).getMenu(), packet)) {
			orqol$echo = null;
		}
	}

	@Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true)
	private void orqol$drawSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
		if (orqol$echo == null || !orqol$echo.forSlot(slot)) return;
		var menu = ((AbstractContainerScreen<?>) (Object) this).getMenu();
		if (orqol$echo.stillDuplicate(menu) && orqol$eligible(slot)) ci.cancel();
		else orqol$echo = null;
	}

	@Inject(method = "removed", at = @At("HEAD"))
	private void orqol$forgetPickup(CallbackInfo ci) {
		orqol$echo = null;
	}

	@Unique
	private static boolean orqol$storageScreen(AbstractContainerScreen<?> screen, AbstractContainerMenu menu) {
		if (screen instanceof ShulkerBoxScreen && menu instanceof ShulkerBoxMenu) return true;
		if (!(screen instanceof ContainerScreen) || !(menu instanceof ChestMenu chest)
			|| !StreakChestHighlights.storage(chest.getRowCount(), screen.getTitle().getString())) return false;

		// 起源也会用双箱模拟菜单，甚至把玩家背包换成按钮。单格松手时再检查一次两侧。
		for (Slot slot : chest.slots) {
			var stack = slot.getItem();
			if (!stack.is(Items.PAPER)) continue;
			var model = stack.get(DataComponents.CUSTOM_MODEL_DATA);
			if (model != null && Float.valueOf(8006).equals(model.getFloat(0))) return false;
		}
		return true;
	}
}
