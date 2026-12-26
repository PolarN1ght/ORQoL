package com.orqol.crafting;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.orqol.lang.Lang;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Client-only presentation templates. No player data, inventory stacks or recipe objects are cached here. */
final class BrowserCatalog {
	private BrowserCatalog() {}

	private record Index(Map<String, List<ItemStack>> official, Map<String, List<ItemStack>> supplements) {}
	private static volatile Index templates = new Index(Map.of(), Map.of());

	// Several books, gifts, darts and crates share a Polymer ID. The suffix is local to
	// the ordered sidebar map. It must never reach an identifier, tooltip or server query.
	static String id(String key) {
		int marker = key.indexOf('#');
		return marker < 0 ? key : key.substring(0, marker);
	}

	static boolean contains(String key) { return key != null && templates.official.containsKey(key); }

	static ItemStack supplement(String key) {
		var icons = templates.supplements.get(key);
		return icons == null ? null : icons.getFirst();
	}

	static void populate(Map<String, ItemStack> items) throws IOException {
		var index = templates;
		if (index.official.isEmpty()) {
			var official = load("rei_catalog.json");
			var supplements = new HashMap<>(load("rei_supplement.json"));
			// Only enrich previously approved IDs. A subsequent official import supersedes a preview.
			supplements.keySet().retainAll(items.keySet());
			supplements.keySet().removeAll(official.keySet());
			templates = index = new Index(official, Map.copyOf(supplements));
		}
		index.supplements.forEach((id, variants) -> items.put(id, variants.getFirst().copy()));
		index.official.forEach((id, variants) -> {
			for (int i = 0; i < variants.size(); i++)
				items.put(i == 0 ? id : id + (i < 10 ? "#0" : "#") + i, variants.get(i).copy());
		});
	}

	private static Map<String, List<ItemStack>> load(String file) throws IOException {
		var input = BrowserCatalog.class.getResourceAsStream("/assets/orqol/" + file);
		if (input == null) throw new IOException("Missing " + file);
		try (var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
			var root = JsonParser.parseReader(reader).getAsJsonObject();
			var descriptions = new ArrayList<ItemLore>();
			for (var lines : root.getAsJsonArray("lore"))
				descriptions.add(ItemLore.CODEC.parse(JsonOps.INSTANCE, lines).getOrThrow());
			var result = new HashMap<String, List<ItemStack>>();
			for (var group : root.getAsJsonObject("items").entrySet()) {
				String id = "originrealms:" + group.getKey();
				var variants = new ArrayList<ItemStack>();
				for (var value : group.getValue().getAsJsonArray()) {
					var row = value.getAsJsonObject();
					var base = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(row.get("base").getAsString()));
					if (base == null || base == Items.AIR) throw new IOException("Invalid carrier for " + id);
					var icon = BrowserItems.icon(id, new ItemStack(base), decode(row, "model", CustomModelData.CODEC));
					icon.set(DataComponents.ITEM_NAME, decode(row, "name", ComponentSerialization.CODEC));
					if (row.has("lore")) icon.set(DataComponents.LORE, descriptions.get(row.get("lore").getAsInt()));
					if (row.has("rarity")) icon.set(DataComponents.RARITY, decode(row, "rarity", Rarity.CODEC));
					if (row.has("itemModel")) icon.set(DataComponents.ITEM_MODEL, Identifier.parse(row.get("itemModel").getAsString()));
					if (row.has("firework")) icon.set(DataComponents.FIREWORK_EXPLOSION, decode(row, "firework", FireworkExplosion.CODEC));
					if (row.has("dyed")) icon.set(DataComponents.DYED_COLOR, decode(row, "dyed", DyedItemColor.CODEC));
					if (row.has("glint")) icon.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, row.get("glint").getAsBoolean());
					hideCarrier(icon);
					variants.add(icon);
				}
				result.put(id, List.copyOf(variants));
			}
			return Map.copyOf(result);
		} catch (RuntimeException ex) {
			throw new IOException("Invalid " + file, ex);
		}
	}

	private static <T> T decode(JsonObject row, String key, Codec<T> codec) {
		return row.has(key) ? codec.parse(JsonOps.INSTANCE, row.get(key)).getOrThrow() : null;
	}

	static void hideCarrier(ItemStack icon) {
		// Server icons often use a tinted firework star. Its shape is not item lore.
		var display = TooltipDisplay.DEFAULT;
		for (var type : List.of(DataComponents.FIREWORK_EXPLOSION, DataComponents.DYED_COLOR,
				DataComponents.ATTRIBUTE_MODIFIERS, DataComponents.POTION_CONTENTS, DataComponents.STORED_ENCHANTMENTS))
			if (icon.has(type)) display = display.withHidden(type, true);
		if (display != TooltipDisplay.DEFAULT) icon.set(DataComponents.TOOLTIP_DISPLAY, display);
	}

	/** Only invoked for result cells of an authenticated item catalogue page. A blue
	 * server attribution separates the description from the catalogue mouse hints. */
	static ItemLore description(ItemStack source) {
		ItemLore lore = source.get(DataComponents.LORE);
		if (lore == null) return null;
		var result = new ArrayList<Component>();
		for (var line : lore.lines()) {
			String text = line.getString();
			if (text.equals("Origin Realms")) {
				while (!result.isEmpty() && result.getLast().getString().isBlank()) result.removeLast();
				return result.isEmpty() ? null : new ItemLore(List.copyOf(result));
			}
			if (result.size() >= 48 || text.length() > 256 || CatalogRules.hint(text, CatalogRules.Action.RECIPE)
					|| CatalogRules.hint(text, CatalogRules.Action.USES)) return null;
			var clean = Component.empty();
			for (var part : line.toFlatList()) {
				var style = part.getStyle();
				// Never retain hover/click events, insertion text, selectors or NBT.
				clean.append(Component.literal(part.getString()).withStyle(Style.EMPTY.withColor(style.getColor())
					.withFont(style.getFont()).withBold(style.isBold()).withItalic(style.isItalic())));
			}
			result.add(clean);
		}
		return null;
	}

	private static boolean plain(String text) {
		return !text.isBlank() && (text.equals(CatalogRules.clean(text))
				|| text.equals("its skin slot in /pets with it.") || text.equals("its finish slot in /pets with it.")
				|| text.equals("Set it as a pet's home in /pets"));
	}

	private static String lookup(String key) {
		String translation = Lang.dictionaryExact(key);
		return translation != null ? translation : Lang.dictionaryExact(key.toLowerCase(Locale.ROOT));
	}

	/** REI searches before the usual text rendering pass. Translate only plain, single-style
	 * descriptions with exact local matches. Leave badges, multicolour spans and song text alone. */
	private static ItemLore localized(String id, ItemLore lore) {
		if (id.startsWith("originrealms:music_sheet_")) return lore;
		var lines = lore.lines();
		List<Component> output = new ArrayList<>(lines.size());
		boolean changed = false;
		for (int i = 0; i < lines.size(); i++) {
			Component line = lines.get(i);
			var parts = line.toFlatList();
			String raw = line.getString();
			if (parts.size() == 1 && plain(raw)) {
				Style style = parts.getFirst().getStyle();
				String translated = null;
				if (i + 1 < lines.size()) {
					var next = lines.get(i + 1);
					var tail = next.toFlatList();
					if (tail.size() == 1 && style.equals(tail.getFirst().getStyle()) && plain(next.getString()))
						translated = lookup(raw + " " + next.getString());
				}
				if (translated != null) i++;
				else translated = lookup(raw);
				if (translated != null) {
					line = Component.literal(translated).withStyle(style);
					changed = true;
				}
			}
			output.add(line);
		}
		return changed ? new ItemLore(output) : lore;
	}

	/** Fill a missing tooltip on REI's own recipe ingredients without touching the recipe. */
	static ItemStack forTooltip(String id, ItemStack stack, boolean translate) {
		var index = templates;
		var choices = index.official.getOrDefault(id, index.supplements.get(id));
		if (choices == null || stack.has(DataComponents.CUSTOM_NAME)) return stack;
		var lore = stack.get(DataComponents.LORE);
		if (lore != null && !lore.lines().isEmpty()) {
			if (!translate || choices.stream().noneMatch(icon -> icon.get(DataComponents.LORE) == lore)) return stack;
			var translated = localized(id, lore);
			if (translated == lore) return stack;
			var copy = stack.copy();
			copy.set(DataComponents.LORE, translated);
			return copy;
		}
		if (choices.size() != 1) return stack;
		var icon = choices.getFirst();
		var description = icon.get(DataComponents.LORE);
		if (description == null) return stack;
		var copy = stack.copy();
		copy.set(DataComponents.LORE, translate ? localized(id, description) : description);
		copy.copyFrom(DataComponents.ITEM_NAME, icon);
		copy.copyFrom(DataComponents.RARITY, icon);
		hideCarrier(copy);
		return copy;
	}
}
