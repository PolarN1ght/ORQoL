package com.orqol.crafting;

import com.orqol.blocks.OrqolGate;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.config.OrqolConfig;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.crafting.display.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.orqol.crafting.CatalogRules.*;

/** Sources for the optional browser. Never enumerate model thresholds or arbitrary chest slots. */
public final class BrowserItems {
	private BrowserItems() {}

	public static boolean active() {
		return OrqolGate.isOriginRealms() && !OrqolConfig.get().safeMode;
	}

	/** Null delegates to REI, including its own potion, enchantment and map comparisons. */
	public static String searchKey(ItemStack stack) {
		if (stack == null || stack.isEmpty() || (!stack.has(DataComponents.CUSTOM_DATA)
				&& !stack.has(DataComponents.CUSTOM_MODEL_DATA)) || !active()) return null;
		return key(stack);
	}

	public static ItemStack forTooltip(ItemStack stack) {
		String id = searchKey(stack);
		return id == null ? stack : BrowserCatalog.forTooltip(id, stack, com.orqol.lang.Lang.translationOn()
				&& !com.linguafranca.TextTranslator.autoTranslationSuppressed());
	}

	/** The book actually supplies the wrap model. Other shared IDs (e.g. an
	 * enchantment level) can intentionally have a generic ingredient in the book. */
	public static String recipeKey(ItemStack stack) {
		String id = searchKey(stack);
		return "originrealms:wrapped_gift".equals(id) ? id + "/" + stack.get(DataComponents.CUSTOM_MODEL_DATA) : id;
	}

	static String key(ItemStack stack) {
		String id = CustomBlockItemPredictor.polymerId(stack);
		if (id != null && id.startsWith("originrealms:") && Identifier.tryParse(id) != null) return id;
		var model = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		return model == null ? null : "cmd:" + BuiltInRegistries.ITEM.getKey(stack.getItem()) + "=" + model;
	}

	// Finishes are a partial, open-ended collection. Keep real stack identities for
	// inventory tooltips and recipe comparisons, but never list them as REI items.
	public static boolean isFinishToken(String key) {
		return key != null && key.startsWith("originrealms:") && BrowserCatalog.id(key).endsWith("_finish_token");
	}

	private static String sidebarKey(ItemStack stack) {
		String id = key(stack);
		if (isFinishToken(id)) return null;
		// Some recipe displays strip Polymer data, leaving only the finish coin model.
		if (id != null && id.startsWith("cmd:") && stack.is(Items.FIREWORK_STAR)
				&& Float.valueOf(6270).equals(stack.get(DataComponents.CUSTOM_MODEL_DATA).getFloat(0))) return null;
		return id;
	}

	private static boolean button(ItemStack stack) {
		var model = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		return stack.is(Items.PAPER) && model != null && Float.valueOf(8006).equals(model.getFloat(0));
	}

	public static boolean collectCatalog(Map<String, ItemStack> items, Component title, ChestMenu menu) {
		Page page = RecipeCatalog.page(title);
		if (menu.getRowCount() != 6 || page == Page.OTHER) return false;
		boolean changed = false;
		for (int i = 18; i < 54; i++) {
			changed |= collectResult(items, page, i, menu.getSlot(i).getItem());
		}
		return changed;
	}

	static boolean collectResult(Map<String, ItemStack> items, Page page, int index, ItemStack stack) {
		if (!resultSlot(page, index) || stack.isEmpty() || button(stack)) return false;
		// The item catalogue also lists uncraftable items with no action text.
		// Recipe pages can put station controls in the grid, so require an action there.
		if (page == Page.RECIPES) {
			var result = RecipeCatalog.result(index, stack);
			if (!result.recipes() && !result.uses()) return false;
		}
		if (page == Page.ITEMS && stack.has(DataComponents.CUSTOM_DATA)) {
			String id = sidebarKey(stack);
			if (id == null) return false;
			if (id.startsWith("originrealms:") && !BrowserCatalog.contains(id)) {
				var lore = BrowserCatalog.description(stack);
				if (lore != null) {
					var icon = presentation(id, stack);
					icon.set(DataComponents.LORE, lore);
					icon.copyFrom(DataComponents.RARITY, stack);
					var old = items.get(id);
					if (old != null && ItemStack.isSameItemSameComponents(old, icon)) return false;
					items.put(id, icon);
					return true;
				}
			}
		}
		return collectOwned(items, stack);
	}

	/** Only called for player slots in the player's own inventory menu and verified catalogue hits.
	 * Copy presentation components, never owner, rename, actions, contents or custom payloads. */
	public static boolean collectOwned(Map<String, ItemStack> items, ItemStack stack) {
		if (stack.isEmpty() || !stack.has(DataComponents.CUSTOM_DATA) || button(stack)) return false;
		String id = sidebarKey(stack);
		if (id == null || !id.startsWith("originrealms:") || items.containsKey(id)) return false;
		items.put(id, presentation(id, stack));
		return true;
	}

	private static ItemStack presentation(String id, ItemStack stack) {
		var template = BrowserCatalog.supplement(id);
		// The live item supplies the actual carrier and colours. Never import the
		// player's lore, seller, custom title, edition number or embedded contents.
		if (template != null && !stack.has(DataComponents.CUSTOM_MODEL_DATA)) return template.copy();
		ItemStack icon = icon(id, stack, stack.get(DataComponents.CUSTOM_MODEL_DATA));
		if (template == null) {
			icon.set(DataComponents.ITEM_NAME, Component.literal(RecipeCatalog.query(stack, RecipeCatalog.identity(stack))));
		} else {
			icon.copyFrom(DataComponents.ITEM_NAME, template);
			icon.copyFrom(DataComponents.LORE, template);
		}
		icon.copyFrom(DataComponents.ITEM_MODEL, stack);
		icon.copyFrom(DataComponents.DYED_COLOR, stack);
		icon.copyFrom(DataComponents.FIREWORK_EXPLOSION, stack);
		BrowserCatalog.hideCarrier(icon);
		return icon;
	}

	static ItemStack icon(String id, ItemStack base, CustomModelData model) {
		ItemStack icon = new ItemStack(base.getItem());
		var data = new CompoundTag();
		var polymer = new CompoundTag();
		polymer.putString("id", id);
		data.put("$polymer:stack", polymer);
		icon.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
		if (model != null) icon.set(DataComponents.CUSTOM_MODEL_DATA, model);
		icon.set(DataComponents.ITEM_NAME, Component.literal(itemName(id)));
		return icon;
	}

	public static Map<String, ItemStack> initial() throws IOException {
		Map<String, ItemStack> items = new LinkedHashMap<>();
		var input = BrowserItems.class.getResourceAsStream("/assets/orqol/rei_items.tsv");
		if (input == null) throw new IOException("Missing rei_items.tsv");
		try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII))) {
			for (String line; (line = reader.readLine()) != null;) {
				String[] fields = line.split("\t");
				String id = "originrealms:" + fields[0];
				var base = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(fields[1]));
				if (base == null || base == Items.AIR) continue;
				float cmd = Float.parseFloat(fields[2]);
				var model = cmd == 0 ? null : new CustomModelData(List.of(cmd), List.of(), List.of(), List.of());
				items.put(id, icon(id, new ItemStack(base), model));
			}
		}
		BrowserCatalog.populate(items);
		items.keySet().removeIf(BrowserItems::isFinishToken);
		return items;
	}

	/** Keep every catalogue variant. A bare recipe or a player's renamed item
	 * must not erase its description or substitute a different variant. */
	public static Map<String, ItemStack> merge(Map<String, ItemStack> known, Map<String, ItemStack> observed,
			Map<String, ItemStack> book) {
		var result = new LinkedHashMap<>(known);
		book.forEach((id, stack) -> {
			if (!BrowserCatalog.contains(id))
				result.put(id, BrowserCatalog.supplement(id) == null ? stack : presentation(id, stack));
		});
		observed.forEach((id, stack) -> {
			if (!BrowserCatalog.contains(id) && (stack.has(DataComponents.LORE) || !book.containsKey(id)))
				result.put(id, stack);
		});
		return result;
	}

	/** Resolve all alternatives, including a custom input that yields an ordinary vanilla output.
	 * Keep the original display (shape, amounts, alternatives and station) for REI itself. */
	public static boolean collectRecipe(Map<String, ItemStack> items, RecipeDisplay display, ContextMap context) {
		List<SlotDisplay> slots = switch (display) {
			case ShapedCraftingRecipeDisplay d -> d.ingredients();
			case ShapelessCraftingRecipeDisplay d -> d.ingredients();
			case FurnaceRecipeDisplay d -> List.of(d.ingredient());
			case SmithingRecipeDisplay d -> List.of(d.template(), d.base(), d.addition());
			case StonecutterRecipeDisplay d -> List.of(d.input());
			default -> List.of();
		};
		boolean custom = collectSlot(items, display.result(), context);
		for (SlotDisplay slot : slots) custom |= collectSlot(items, slot, context);
		return custom;
	}

	private static boolean collectSlot(Map<String, ItemStack> items, SlotDisplay slot, ContextMap context) {
		if (slot instanceof SlotDisplay.Empty || slot instanceof SlotDisplay.ItemSlotDisplay
				|| slot instanceof SlotDisplay.TagSlotDisplay) return false;
		boolean custom = false;
		for (ItemStack stack : slot.resolveForStacks(context)) {
			if (stack.isEmpty() || button(stack)) continue;
			String key = sidebarKey(stack);
			if (key == null) continue;
			if (!items.containsKey(key)) items.put(key, stack.copyWithCount(1));
			custom = true;
		}
		return custom;
	}
}
