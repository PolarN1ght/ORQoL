package com.orqol.crafting;

import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.client.CustomBlockItemPredictor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.*;
import static com.orqol.crafting.CatalogRules.*;

final class RecipeCatalog {
	private RecipeCatalog() {}
	private static volatile Map<String, String> english = Map.of();
	static Map<String, String> englishNames() { return english; }

	static void reload(ResourceManager manager) {
		Map<String, String> names = new HashMap<>();
		Map<String, String> server = new HashMap<>();
		// Low to high priority. The server's English item labels take precedence over cosmetic packs.
		for (var resource : manager.getResourceStack(Identifier.fromNamespaceAndPath("minecraft", "lang/en_us.json"))) {
			try (var reader = resource.openAsReader()) {
				var entries = JsonParser.parseReader(reader).getAsJsonObject();
				boolean fromServer = resource.sourcePackId().startsWith("server/");
				for (var entry : entries.entrySet()) {
					String key = entry.getKey();
					if (!(key.startsWith("item.") || key.startsWith("block."))) continue;
					if (!entry.getValue().isJsonPrimitive()) continue;
					(fromServer ? server : names).put(key, entry.getValue().getAsString());
				}
			} catch (Exception ex) {
				OrQol.LOGGER.warn("[ORQoL] Skipped invalid English item catalogue", ex);
			}
		}
		names.putAll(server);
		english = Map.copyOf(names);
	}

	static Identity identity(ItemStack stack) {
		String id = CustomBlockItemPredictor.polymerId(stack);
		if (id == null) id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
		var cmd = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		Object variant = null;
		if (id.startsWith("originrealms:enchanted_book_level_") || id.equals("originrealms:wrapped_gift")) {
			// The level alone doesn't identify the enchantment. Each book and gift
			// style has its own model even when the underlying server ID is shared.
			variant = cmd;
		} else if (id.equals("originrealms:tipped_dart") || id.startsWith("originrealms:") && id.endsWith("_crate")) {
			// Darts can share a colour but differ in duration. Crates can differ
			// only in the reward rules. Ignore the menu footer and mouse hints.
			var lore = stack.get(DataComponents.LORE);
			if (lore != null && (id.equals("originrealms:tipped_dart") || lore.lines().stream()
					.anyMatch(line -> line.getString().equals("Click and hold to reveal")))) {
				var lines = new ArrayList<Component>();
				for (var line : lore.lines()) {
					if (line.getString().equals("Origin Realms")) break;
					lines.add(line);
				}
				while (!lines.isEmpty() && lines.getLast().getString().isBlank()) lines.removeLast();
				if (!lines.isEmpty()) variant = Arrays.asList(stack.get(DataComponents.ITEM_NAME), lines);
			}
		} else if (!id.startsWith("originrealms:")) {
			var potion = stack.get(DataComponents.POTION_CONTENTS);
			var book = stack.get(DataComponents.STORED_ENCHANTMENTS);
			if (cmd != null || potion != null || book != null) variant = Arrays.asList(cmd, potion, book);
		}
		return new Identity(id, cmd == null ? null : cmd.getFloat(0), variant);
	}

	static String query(ItemStack stack, Identity target) {
		String id = target.id();
		if (id.equals("originrealms:golden_apple")) return "Golden Apple";
		String translated;
		if (id.startsWith("minecraft:")) {
			String path = id.substring("minecraft:".length());
			String key = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id)
				? stack.getItem().getDescriptionId() : "item.minecraft." + path;
			translated = clean(english.getOrDefault(key, english.get("block.minecraft." + path)));
		} else if (id.startsWith("originrealms:")) {
			String path = id.substring("originrealms:".length());
			translated = clean(english.getOrDefault("item.originrealms." + path, english.get("block.originrealms." + path)));
			// Only the item's own label, never the player's rename, lore or translated tooltip.
			Component label = stack.get(DataComponents.ITEM_NAME);
			if (target.variant() != null && label != null && !(label.getContents() instanceof TranslatableContents)) {
				String specific = clean(label.getString());
				if (!specific.isEmpty()) return specific;
			}
			if (translated.isEmpty() && label != null) {
				if (label.getContents() instanceof TranslatableContents key) {
					// An unlabelled custom axe may still carry the vanilla Diamond Axe component.
					if (!key.getKey().equals(stack.getItem().getDescriptionId())) {
						translated = clean(english.get(key.getKey()));
					}
				} else {
					translated = clean(label.getString());
				}
			}
		} else return "";
		return translated.isEmpty() ? itemName(id) : translated;
	}

	static Page page(Component title) {
		for (Component part : title.toFlatList()) {
			if (!(part.getStyle().getFont() instanceof FontDescription.Resource r)
					|| !r.id().getNamespace().equals("minecraft")) continue;
			switch (r.id().getPath()) {
				case "menus/catalog/items": return Page.ITEMS;
				case "menus/catalog/recipes": return Page.RECIPES;
			}
		}
		return Page.OTHER;
	}

	static boolean serverMenu(Component title) {
		for (Component part : title.toFlatList()) {
			if (part.getStyle().getFont() instanceof FontDescription.Resource r
					&& r.id().getPath().startsWith("menus/")) return true;
		}
		return false;
	}

	static Result result(int slot, ItemStack stack) {
		boolean recipes = false, uses = false;
		var lore = stack.get(DataComponents.LORE);
		if (lore != null) for (Component line : lore.lines()) {
			String text = line.getString();
			recipes |= hint(text, Action.RECIPE);
			uses |= hint(text, Action.USES);
		}
		return new Result(slot, identity(stack), recipes, uses);
	}

	static int select(ChestMenu menu, Identity target, Action action) {
		List<Result> hits = new ArrayList<>(2);
		for (int slot = 18; slot < 54; slot++) {
			if (!resultSlot(Page.ITEMS, slot)) continue;
			ItemStack stack = menu.getSlot(slot).getItem();
			if (!stack.isEmpty() && target.matches(identity(stack))) hits.add(result(slot, stack));
		}
		return CatalogRules.select(hits, target, action);
	}

	static boolean filterButton(ItemStack stack) {
		if (!stack.is(Items.PAPER) || !Float.valueOf(8006).equals(identity(stack).model())) return false;
		String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
		if (!name.contains("filter") && !name.contains("筛选") && !name.contains("过滤")) return false;
		var lore = stack.get(DataComponents.LORE);
		if (lore == null) return false;
		boolean origin = false, vanilla = false;
		for (Component line : lore.lines()) {
			String text = line.getString().toLowerCase(Locale.ROOT);
			origin |= text.contains("origin realms") || text.contains("起源");
			vanilla |= text.contains("minecraft") || text.contains("我的世界") || text.contains("原版");
		}
		return origin && vanilla;
	}
}
