package com.orqol.client;

import com.orqol.config.OrqolConfig;
import com.orqol.lang.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * Harvests the server's item text without the player hovering over anything.
 *
 * <p>Tooltips are only built when the cursor rests on a stack, so the dictionary used to grow only as
 * fast as the player was willing to sweep the mouse over every slot. The text itself already arrived
 * with the items: the server sends every container's stacks, and the client can build their tooltip
 * lines on its own. So whenever container contents change, every stack the client knows about gets its
 * tooltip lines built once and thrown away; {@link Lang} harvests the strings on the way through (and
 * the same lines are translated, so the wrapping the tooltip shows is exactly what gets learnt).
 *
 * <p>This is also what makes the sentence merging useful for tooltips the player never opens, because
 * the wrapped lines are seen together, in order.
 */
public final class TooltipScanner {
	/** Slots scanned per pass; the whole inventory plus an open menu is well below this. */
	private static final int MAX_STACKS = 256;
	/** Minimum gap between passes triggered by packets, so opening a chest does not scan 60 times. */
	private static final long DEBOUNCE_MS = 100L;
	/** While a screen stays open its content can arrive late (pages, tabs); refresh now and then. */
	private static final long SCREEN_INTERVAL_MS = 2000L;
	/** Harvest is written out on its own, so the data is readable without running a command. */
	private static final long AUTO_DUMP_MS = 60_000L;

	private static boolean pending;
	private static long lastScan;
	private static long lastDump;
	private static int lastDumped = -1;
	private static int lastHarvested;
	private static int lastStacks;

	private TooltipScanner() {
	}

	/** Queues a pass for the next client tick (never do this inside a packet handler). */
	public static void requestScan() {
		pending = true;
	}

	public static int lastStacks() {
		return lastStacks;
	}

	public static int lastHarvested() {
		return lastHarvested;
	}

	public static void tick(Minecraft minecraft) {
		if (com.orqol.config.OrqolConfig.get().safeMode) {
			return;
		}
		if (!pending) {
			// A screen that stays open (achievements, shop pages) keeps getting new content; refresh
			// periodically so pages that arrive later are harvested without any command or click.
			if (minecraft.player != null && minecraft.level != null && minecraft.gui != null && minecraft.gui.screen() != null
				&& System.currentTimeMillis() - lastScan >= SCREEN_INTERVAL_MS) {
				pending = true;
			}
			if (!pending) {
				return;
			}
		}
		if (minecraft.player == null || minecraft.level == null) {
			pending = false;
			return;
		}
		long now = System.currentTimeMillis();
		if (now - lastScan < DEBOUNCE_MS) {
			return;
		}
		pending = false;
		lastScan = now;
		scan(minecraft);
	}

	/** Builds the tooltip lines of every stack in the player inventory and the open menu. */
	public static void scan(Minecraft minecraft) {
		if (minecraft.player == null || minecraft.level == null) {
			return;
		}
		OrqolConfig config = OrqolConfig.get();
		if (!config.langEnabled || !config.langHarvest) {
			return;
		}
		int before = Lang.harvestedCount();
		Item.TooltipContext context = Item.TooltipContext.of(minecraft.level);
		int stacks = 0;

		stacks += scanContainer(minecraft, context, minecraft.player.getInventory());
		AbstractContainerMenu menu = minecraft.player.containerMenu;
		if (menu != null) {
			int limit = Math.min(menu.slots.size(), MAX_STACKS - stacks);
			for (int i = 0; i < limit; i++) {
				Slot slot = menu.slots.get(i);
				if (slot != null && buildTooltip(minecraft, context, slot.getItem())) {
					stacks++;
				}
			}
		}

		lastStacks = stacks;
		lastHarvested = Lang.harvestedCount() - before;
		autoDump();
	}

	/**
	 * Writes the harvest file whenever new strings were learnt, on a virtual thread so the render thread
	 * never waits for the disk. The dump merges with the file, so repeated writes are additive.
	 */
	private static void autoDump() {
		int harvested = Lang.harvestedCount();
		if (harvested == lastDumped) {
			return;
		}
		long now = System.currentTimeMillis();
		if (lastDump != 0 && now - lastDump < AUTO_DUMP_MS) {
			return;
		}
		lastDump = now;
		lastDumped = harvested;
		Thread.ofVirtual().name("orqol-harvest-dump").start(Lang::dumpHarvest);
	}

	private static int scanContainer(Minecraft minecraft, Item.TooltipContext context, Container container) {
		int stacks = 0;
		int size = Math.min(container.getContainerSize(), MAX_STACKS);
		for (int i = 0; i < size; i++) {
			if (buildTooltip(minecraft, context, container.getItem(i))) {
				stacks++;
			}
		}
		return stacks;
	}

	private static boolean buildTooltip(Minecraft minecraft, Item.TooltipContext context, ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		// Building the lines is the point: the translate hook harvests (and translates) them.
		stack.getTooltipLines(context, minecraft.player, TooltipFlag.NORMAL);
		return true;
	}
}

