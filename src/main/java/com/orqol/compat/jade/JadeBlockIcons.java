package com.orqol.compat.jade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;

/**
 * Builds the ItemStack that Jade renders in its block icon slot. The icon uses our own item
 * model definition, which dispatches to the same custom block model as the world block; the base
 * item is never shown to the player and is only a carrier for that model.
 */
public final class JadeBlockIcons {
	private static final String IDS_RESOURCE = "/assets/orqol/jade_block_icon_ids.json";
	private static final Identifier ICON_MODEL = Identifier.fromNamespaceAndPath("orqol", "jade_block_icon");
	private static final Map<String, Integer> IDS = loadIds();
	// IDs come only from the finite bundled catalogue. Never share a mutable ItemStack with Jade.
	private static final Map<Integer, CustomModelData> DATA = new java.util.concurrent.ConcurrentHashMap<>();

	private JadeBlockIcons() {
	}

	static CustomModelData modelData(String name) {
		Integer index = IDS.get(name);
		return index == null ? null : DATA.computeIfAbsent(index,
			id -> new CustomModelData(List.of(id.floatValue()), List.of(), List.of(), List.of()));
	}

	public static ItemStack stackForName(String name) {
		CustomModelData data = modelData(name);
		if (data == null) {
			return ItemStack.EMPTY;
		}
		ItemStack stack = new ItemStack(Items.PAPER);
		stack.set(DataComponents.ITEM_MODEL, ICON_MODEL);
		stack.set(DataComponents.CUSTOM_MODEL_DATA, data);
		return stack;
	}

	static Map<String, Integer> parseIds(JsonObject root) {
		Map<String, Integer> parsed = new LinkedHashMap<>();
		if (root == null || !root.has("ids") || !root.get("ids").isJsonObject()) {
			return Map.of();
		}
		for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("ids").entrySet()) {
			if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
				int index = entry.getValue().getAsInt();
				if (!entry.getKey().isBlank() && index > 0) {
					parsed.put(entry.getKey(), index);
				}
			}
		}
		return Map.copyOf(parsed);
	}

	private static Map<String, Integer> loadIds() {
		try (InputStream in = JadeBlockIcons.class.getResourceAsStream(IDS_RESOURCE)) {
			if (in == null) {
				OrQol.LOGGER.warn("[ORQoL][jade] block-icon ids resource is missing");
				return Map.of();
			}
			JsonElement root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			return root.isJsonObject() ? parseIds(root.getAsJsonObject()) : Map.of();
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL][jade] failed to read block-icon ids", t);
			return Map.of();
		}
	}
}
