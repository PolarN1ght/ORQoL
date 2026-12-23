package com.orqol.stash;

import com.orqol.BuildInfo;
import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Browsing updates individual entries. Only /orqol cosmetics initiates navigation. */
public final class WardrobeSync {
	private static final List<String> TABS = List.of("Hats", "Back Swags", "Props", "Balloons");
	private static final Pattern NUMBER = Pattern.compile("([1-9][0-9]?)/([1-9][0-9]?)");
	private static final Page HOME = new Page(-1, 0, 0, false);
	private static Screen observed;
	private static Page page;
	private static int state, stable;
	private static Sync pending;

	private WardrobeSync() {}

	record Page(int tab, int number, int total, boolean all) {
		String nextButton() {
			if (tab < 0) return "Cosmetics";
			if (number < total) return "Next page";
			return tab + 1 < TABS.size() ? TABS.get(tab + 1) : null;
		}

		boolean follows(Page previous) {
			if (previous == null) return this.equals(HOME) || (tab == 0 && number == 1);
			if (previous.number < previous.total) {
				return tab == previous.tab && number == previous.number + 1 && total == previous.total;
			}
			return tab == previous.tab + 1 && number == 1;
		}
	}

	static Page identify(Component title) {
		StringBuilder glyphs = new StringBuilder();
		for (Component part : title.toFlatList()) {
			if (part.getStyle().getFont() instanceof FontDescription.Resource font
					&& font.id().toString().equals("minecraft:menus/wardrobe/home")) {
				glyphs.append(part.getString());
			}
		}
		return parse(glyphs.toString(), title.getString());
	}

	static Page parse(String glyphs, String title) {
		// Token withdrawal reuses the same four tab backgrounds. Never navigate it.
		if (glyphs.indexOf('\uE04E') >= 0 || glyphs.indexOf('\uE05C') >= 0) return null;
		if (glyphs.indexOf('\uE000') >= 0) return HOME;
		var match = NUMBER.matcher(title);
		if (!match.find()) return null;
		int number = Integer.parseInt(match.group(1)), total = Integer.parseInt(match.group(2));
		if (number > total || match.find()) return null;
		for (int tab = 0; tab < TABS.size(); tab++) {
			if (glyphs.indexOf(0xE004 + tab * 2) >= 0) {
				return new Page(tab, number, total, glyphs.indexOf('\uE00C') >= 0);
			}
		}
		return null;
	}

	private static final class Sync {
		final Map<String, Boolean> entries = new HashMap<>();
		Screen clicked;
		Page previous;
		long deadline = System.nanoTime() + 6_000_000_000L;
	}

	static void register() {
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
			reset();
			CosmeticLore.reset();
		});
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			try {
				tick(mc);
			} catch (RuntimeException e) {
				OrQol.LOGGER.warn("[ORQoL] 读取衣橱失败", e);
				stop(mc, "无法读取衣橱，已停止同步");
			}
		});
	}

	public static int start(Minecraft mc) {
		if (mc.player == null || mc.getConnection() == null) return 0;
		if (!StashGate.active(OrqolConfig.get().cosmeticLore)) {
			message(mc, "请在起源群岛中开启饰品拥有提示并关闭安全模式");
			return 0;
		}
		if (pending != null || mc.player.containerMenu != mc.player.inventoryMenu
				|| !mc.player.containerMenu.getCarried().isEmpty() || com.orqol.client.StreakTasks.silentActive()) {
			message(mc, "请先结束当前菜单操作");
			return 0;
		}
		reset();
		pending = new Sync();
		if (BuildInfo.probe()) {
			var root = mc.getConnection().getCommands().getRoot();
			for (String name : List.of("cosmetics", "wardrobe")) {
				var node = root.getChild(name);
				if (node != null) {
					var target = node.getRedirect() == null ? node : node.getRedirect();
					OrQol.LOGGER.info("[ORQoL] /{} 子命令 {}", name,
						target.getChildren().stream().map(child -> child.getUsageText()).toList());
				}
			}
		}
		message(mc, "正在同步衣橱，按 Esc 可停止");
		mc.getConnection().sendCommand("cosmetics");
		return 1;
	}

	static boolean onList() {
		return page != null && page.tab >= 0 && observed == Minecraft.getInstance().gui.screen();
	}

	private static void tick(Minecraft mc) {
		if (mc.player == null || !StashGate.active(OrqolConfig.get().cosmeticLore)) {
			if (observed != null || pending != null) stop(mc, null);
			return;
		}
		CosmeticLore.select(mc.player.getUUID());
		Screen now = mc.gui.screen();
		if (pending != null && System.nanoTime() > pending.deadline) {
			stop(mc, "等待衣橱超时，已停止同步");
			return;
		}
		if (now != observed) {
			observed = now;
			page = now instanceof AbstractContainerScreen<?> screen && screen.getMenu() instanceof ChestMenu
				? identify(now.getTitle()) : null;
			stable = 0;
			if (page == null) {
				CosmeticLore.save();
				if (pending != null && (pending.previous != null || now != null)) stop(mc, "已停止同步饰品");
				return;
			}
		}
		if (page == null || !(now instanceof AbstractContainerScreen<?> screen)
				|| !(screen.getMenu() instanceof ChestMenu menu) || menu != mc.player.containerMenu) return;
		// The client may briefly predict picking up the button before the server opens the next page.
		if (pending != null && pending.clicked == now) return;
		if (pending != null && (screen.isDragging() || !menu.getCarried().isEmpty()
				|| mc.mouseHandler.isLeftPressed() || mc.mouseHandler.isRightPressed())) {
			stop(mc, "检测到手动操作，已停止同步");
			return;
		}
		if (state != menu.getStateId()) {
			state = menu.getStateId();
			stable = 0;
		}
		// The title arrives before the items. Wait for the server to finish populating this menu.
		if (stable >= 12 || ++stable < (pending == null ? 2 : 6)) return;
		Snapshot snapshot = inspect(page, menu.getItems(), menu.getRowCount() * 9);
		var entries = snapshot.entries;
		if (pending == null) {
			CosmeticLore.update(entries, false);
			if (!entries.isEmpty() || page == HOME) stable = 12;
			return;
		}
		if (!page.follows(pending.previous) || mc.gameMode == null) {
			stop(mc, "衣橱页面与预期不符，已停止同步");
			return;
		}
		if (page.tab >= 0 && !page.all) {
			stop(mc, "请将衣橱筛选设为「全部」后再同步");
			return;
		}
		String button = page.nextButton();
		int index = snapshot.index;
		if (!snapshot.ready) {
			if (stable == 12) {
				OrQol.LOGGER.warn("[ORQoL] 衣橱未就绪 {} 行数={} 条目={} 导航={} 槽位={}",
					page, menu.getRowCount(), entries.size(), button, index);
				stop(mc, "衣橱内容或翻页按钮不完整，已停止同步");
			}
			return;
		}
		if (BuildInfo.probe()) OrQol.LOGGER.info("[ORQoL] 衣橱 {} 条目={} 导航={} 槽位={}",
			page, entries.size(), button, index);
		pending.entries.putAll(entries);
		if (button == null) {
			CosmeticLore.update(pending.entries, true);
			long owned = pending.entries.values().stream().filter(Boolean::booleanValue).count();
			stop(mc, "已同步 " + pending.entries.size() + " 件饰品，已拥有 " + owned + " 件");
			mc.player.closeContainer();
			return;
		}
		pending.previous = page;
		pending.clicked = now;
		pending.deadline = System.nanoTime() + 6_000_000_000L;
		mc.gameMode.handleContainerInput(menu.containerId, index, 0, ContainerInput.PICKUP, mc.player);
	}

	record Snapshot(Map<String, Boolean> entries, int index, boolean ready) {}

	static Snapshot inspect(Page current, List<ItemStack> items, int size) {
		Map<String, Boolean> entries = new HashMap<>();
		String button = current.nextButton();
		int index = -1, sort = -1, filter = -1;
		// Only consider a footer in the replaced inventory row if its other controls match too.
		for (int i = 0; i < Math.min(size + 9, items.size()); i++) {
			ItemStack stack = items.get(i);
			if (stack.isEmpty()) continue;
			String name = TooltipSupport.rawItemName(stack).strip();
			if (current.tab >= 0 && i < size) {
				String key = CosmeticLore.key(name);
				if (!key.isEmpty()) {
					Boolean owned = CosmeticLore.wardrobeState(CosmeticLore.lore(stack));
					if (owned != null) entries.put(key, owned);
					continue;
				}
			}
			if (!stack.is(Items.PAPER)) continue;
			if (current.tab < 0) {
				if (i < size && name.equals("Cosmetics") && CosmeticLore.lore(stack).contains("Browse your hats")) {
					return new Snapshot(entries, i, true);
				}
			} else if (i >= size - 9) {
				if (name.equals("Filter by") && CosmeticLore.lore(stack).contains("Common")) filter = i;
				if (name.equals("Sort by") && CosmeticLore.lore(stack).contains("Owned First")) sort = i;
				if (name.equals("Next page") && name.equals(button) && index < 0) index = i;
			} else if (i < 27 && name.equals(button) && TABS.contains(name)) {
				index = i;
			}
		}
		boolean footer = filter >= 0 && sort == filter + 1 && sort / 9 == filter / 9;
		boolean navigation = button == null || (index >= 0 && (!"Next page".equals(button)
			|| (index < filter && index / 9 == filter / 9)));
		boolean populated = !entries.isEmpty() && (current.number == current.total || entries.size() == 27);
		return new Snapshot(entries, index, footer && navigation && populated);
	}

	private static void reset() {
		pending = null;
		observed = null;
		page = null;
	}

	private static void stop(Minecraft mc, String reason) {
		reset();
		CosmeticLore.save();
		if (reason != null) message(mc, reason);
	}

	private static void message(Minecraft mc, String text) {
		if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[OR+] " + text));
	}
}
