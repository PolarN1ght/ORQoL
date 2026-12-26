package com.orqol.client;

import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * One screen's last whole-stack placement into an empty slot. Vanilla can receive its
 * confirmation after the same stack has already been picked back up. Only the slot's
 * drawing is affected. Never delay or modify a click, menu state or inbound packet.
 */
public final class PickupEcho {
	public interface View {
		void orqol$afterInventorySync(ClientboundContainerSetSlotPacket singleSlot);
	}

	// Recorded placement-to-pickup: 119–205 ms. Old slot to full correction: 110–219 ms.
	private static final long WINDOW_NS = 350_000_000L;
	private final Slot slot;
	private final int state;
	private final ItemStack expected;
	private long since;
	private boolean pickingUp;
	private ItemStack cursor;
	private ItemStack confirmed;

	public PickupEcho(AbstractContainerMenu menu, Slot slot) {
		this.slot = slot;
		this.state = menu.getStateId();
		this.expected = menu.getCarried().copy();
		this.since = System.nanoTime();
	}

	public boolean retake(AbstractContainerMenu menu, Slot target) {
		if (pickingUp || slot != target || menu.getStateId() != state || expired()
				|| !menu.getCarried().isEmpty() || !ItemStack.matches(expected, slot.getItem())) return false;
		pickingUp = true;
		since = System.nanoTime();
		return true;
	}

	/** Validate the actual outcome, including vetoes by slot locks and partial moves. */
	public boolean afterClick(AbstractContainerMenu menu) {
		if (!pickingUp) {
			return menu.getCarried().isEmpty() && ItemStack.matches(expected, slot.getItem());
		}
		if (cursor == null) {
			if (slot.hasItem() || menu.getStateId() != state) return false;
			cursor = menu.getCarried();
		}
		return sameCursor(menu);
	}

	public boolean unchangedDoubleClick(Slot target) {
		return target == slot && cursor != null && expected.getMaxStackSize() == 1;
	}

	/** Called after vanilla has applied the update. Only the first sequential slot ack qualifies. */
	public boolean acknowledge(AbstractContainerMenu menu, ClientboundContainerSetSlotPacket packet) {
		if (packet == null || confirmed != null || cursor == null || expired()
				|| packet.getContainerId() != menu.containerId || packet.getSlot() != slot.index
				|| packet.getStateId() != ((state + 1) & 32767) || packet.getStateId() != menu.getStateId()
				|| !sameCursor(menu) || !ItemStack.matches(expected, packet.getItem())
				|| !ItemStack.matches(expected, slot.getItem())) return false;
		confirmed = slot.getItem();
		return true;
	}

	public boolean forSlot(Slot target) {
		return confirmed != null && target == slot;
	}

	public boolean stillDuplicate(AbstractContainerMenu menu) {
		return !expired() && menu.getStateId() == ((state + 1) & 32767)
			&& menu.getSlot(slot.index) == slot && slot.getItem() == confirmed
			&& sameCursor(menu) && ItemStack.matches(expected, confirmed);
	}

	private boolean sameCursor(AbstractContainerMenu menu) {
		return cursor == menu.getCarried() && ItemStack.matches(expected, cursor);
	}

	private boolean expired() {
		return System.nanoTime() - since >= WINDOW_NS;
	}
}
