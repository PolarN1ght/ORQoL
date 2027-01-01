package com.orqol.net;

import com.orqol.chat.QuickHomeSlots;
import com.orqol.config.OrqolConfig;
import com.orqol.stash.StashGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Read-only completion queries, server notices and the visible homes menu. Client thread only. */
public final class QuickHomeSync {
	private static final String HOME = "/home ";
	private static final String DELETE = "/delhome ";
	private static final long TIMEOUT_NANOS = 3_000_000_000L;
	private static final long REFRESH_NANOS = 60_000_000_000L;
	private static final Pattern HOME_NAME = Pattern.compile("[\\p{L}\\p{N}_-]{1,32}");
	// The server's 6-row menu has a 3 x 5 grid at slots 29..33, 38..42, 47..51.
	// null = unknown, "" = explicit /sethome placeholder. Never keep stacks or the menu alive.
	private static final List<String> PAGE = Arrays.asList(new String[QuickHomeSlots.PAGE_SIZE]);
	private static int pageId;
	private static boolean partialPage;
	// Independent from vanilla's pending chat completion (IDs start at zero).
	private static int sequence = 0x4F520000;
	private static int pending;
	private static long sentAt;
	private static boolean tried, alternate, inChat, newerEvidence;
	private static Set<String> firstReply;

	private QuickHomeSync() {}

	private static boolean active() {
		var config = OrqolConfig.get();
		return config != null && StashGate.active(config.quickSethome);
	}

	private static void cancelRequest() {
		pending = 0;
		firstReply = null;
	}

	static void reset() {
		cancelRequest();
		tried = alternate = inChat = newerEvidence = partialPage = false;
		clearPage();
	}

	public static void tick(Minecraft client) {
		if (client.player == null || client.level == null || client.gui == null) return;
		boolean chat = client.gui.screen() instanceof ChatScreen;
		boolean opened = chat && !inChat;
		inChat = chat;
		boolean closed = pageId != 0 && client.player.containerMenu.containerId != pageId;
		if (closed) clearPage();
		if (tried && pending == 0 && !opened && !(closed && partialPage)) return;
		if (!active() || (!chat && OrState.locationOrBar() == null)) return;
		var connection = client.getConnection();
		if (connection == null || !connection.isAcceptingMessages()) return;
		long now = System.nanoTime();
		if (pending != 0) {
			if (now - sentAt < TIMEOUT_NANOS) return;
			cancelRequest();
			if (!alternate) request(connection, true, now);
		} else if (!tried || now - sentAt >= (partialPage ? TIMEOUT_NANOS : REFRESH_NANOS)) {
			request(connection, false, now);
		}
	}

	private static void request(ClientPacketListener connection, boolean fallback, long now) {
		if (!fallback) partialPage = false;
		newerEvidence = false;
		tried = true;
		alternate = fallback;
		sentAt = now;
		pending = ++sequence;
		connection.send(new ServerboundCommandSuggestionPacket(pending, fallback ? DELETE : HOME));
	}

	public static void suggestions(ClientPacketListener connection, ClientboundCommandSuggestionsPacket packet) {
		if (pending == 0 || packet.id() != pending || connection != Minecraft.getInstance().getConnection()) return;
		Set<String> previous = firstReply;
		cancelRequest();
		if (!active()) return;
		int start = (alternate ? DELETE : HOME).length();
		// Some proxies strip the leading slash. Ignore root command suggestions.
		if (packet.length() == 0 && (packet.start() == start || packet.start() == start - 1)) {
			var names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			for (var entry : packet.suggestions()) names.add(entry.text());
			var homes = OrState.HOMES;
			String fallback = OrqolConfig.get().quickHomeName;
			boolean recognized = homes.suggestions(names, fallback);
			if (recognized && (newerEvidence || homes.coveredBy(names))) return;
			// A shorter list could be truncated. Ask once for the other unfiltered argument
			// before dropping names. A root-level empty reply or a timeout is never a deletion.
			if (!newerEvidence && names.stream().allMatch(name -> HOME_NAME.matcher(name).matches())) {
				if (!alternate && connection.isAcceptingMessages()) firstReply = names;
				else if (alternate && names.equals(previous)) homes.snapshot(names, fallback);
			}
		}
		if (!alternate && connection.isAcceptingMessages()) request(connection, true, System.nanoTime());
	}

	public static void notice(Component message) {
		if (!active()) return;
		var result = OrState.HOMES.notice(message.getString(), OrqolConfig.get().quickHomeName);
		if (result == QuickHomeSlots.Notice.IGNORED) return;
		clearPage();
		// A delayed list may add names after creation but cannot erase the new home or undo a deletion.
		if (result == QuickHomeSlots.Notice.DELETED) cancelRequest();
		newerEvidence = true;
	}

	private static int chestSize(int id) {
		var player = Minecraft.getInstance().player;
		if (player == null || !(player.containerMenu instanceof ChestMenu chest)
				|| chest.containerId != id || !active()) return 0;
		return chest.getRowCount() * 9;
	}

	public static void contents(int id, List<ItemStack> items) {
		if (id <= 0) return;
		int size = chestSize(id);
		if (size == 0) return;
		clearPage();
		int count = Math.min(size, items.size());
		for (int slot = 0; slot < count; slot++) readSlot(id, size, slot, items.get(slot));
		if (pageId != 0) reconcilePage();
	}

	public static void slot(int id, int slot, ItemStack stack) {
		if (id <= 0 || slot < 0 || (stack.isEmpty() && pageId != id)) return;
		int size = chestSize(id);
		if (slot >= size) return;
		if (pageId != id) clearPage();
		if (readSlot(id, size, slot, stack)) reconcilePage();
	}

	private static void clearPage() {
		if (pageId != 0) Collections.fill(PAGE, null);
		pageId = 0;
	}

	private static boolean readSlot(int id, int size, int slot, ItemStack stack) {
		String name = entryName(stack);
		if (name != null) {
			OrState.HOMES.menuEntry(name, OrqolConfig.get().quickHomeName);
			newerEvidence = true;
		}
		int column = slot % 9 - 2;
		if (size != 54 || slot < 29 || column < 0 || column >= 5) return false;
		int index = (slot / 9 - 3) * 5 + column;
		if (name == null && isFreeSlot(stack)) name = "";
		if (name == null && PAGE.get(index) == null) return false;
		pageId = id;
		PAGE.set(index, name);
		return true;
	}

	private static void reconcilePage() {
		partialPage = !OrState.HOMES.reconcilePage(PAGE, OrqolConfig.get().quickHomeName);
		if (!partialPage) cancelRequest();
	}

	private static boolean isFreeSlot(ItemStack stack) {
		if (!stack.is(Items.PAPER)) return false;
		var model = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		if (model == null || !Float.valueOf(8274).equals(model.getFloat(0))) return false;
		// Friend and party menus reuse this model with different commands.
		String name = itemName(stack);
		return name != null && name.contains("/sethome ");
	}

	private static String entryName(ItemStack stack) {
		if (stack.isEmpty()) return null;
		var lore = stack.get(DataComponents.LORE);
		if (lore == null || lore.lines().size() < 5) return null;
		var lines = lore.lines();
		int last = lines.size() - 1;
		if (!lines.get(last).getString().endsWith("Right-Click to Delete")
				|| !lines.get(last - 1).getString().endsWith("Left-Click to Teleport")
				|| !lines.get(0).getString().startsWith("Created:")
				|| !lines.get(1).getString().startsWith("World:")
				|| !lines.get(2).getString().startsWith("Position:")) return null;
		String name = itemName(stack);
		return name == null || name.isBlank() ? null : name;
	}

	private static String itemName(ItemStack stack) {
		Component name = stack.get(DataComponents.CUSTOM_NAME);
		if (name == null) name = stack.get(DataComponents.ITEM_NAME);
		return name == null ? null : name.getString();
	}
}
