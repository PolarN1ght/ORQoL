package com.orqol.render;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.crafting.BrowserItems;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.FireworkExplosion;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Token IDs, not shared coin models, select a wearable. Resolve model paths afresh on pack reload. */
final class TryOnModels {
	enum Slot { HAT, BACK, HAND, BALLOON }
	// During initial pack reload even vanilla item components may not have been bound yet.
	// Build only the hovered outfit, after entering the server, from this immutable description.
	record Outfit(Slot slot, Item carrier, List<Float> models, Identifier direct) {
		ItemStack primary() {
			if (direct == null) return item(carrier, models.getFirst());
			var stack = new ItemStack(carrier);
			stack.set(DataComponents.ITEM_MODEL, direct);
			return stack;
		}
		ItemStack part(int index) { return item(carrier, models.get(index)); }
	}

	static Map<String, Outfit> load(ResourceManager manager, Map<String, Float> stars) throws IOException {
		var result = new HashMap<String, Outfit>();
		var carriers = new HashMap<String, Map<String, Float>>();
		carriers.put("firework_star", stars);
		var file = TryOnModels.class.getResourceAsStream("/assets/orqol/rei_tryon.tsv");
		if (file == null) throw new IOException("Missing REI cosmetic list");
		try (var reader = new BufferedReader(new InputStreamReader(file, StandardCharsets.US_ASCII))) {
			String line;
			while ((line = reader.readLine()) != null) {
				String[] row = line.split("\t");
				String id = "originrealms:" + row[0];
				if (BrowserItems.isFinishToken(id)) continue;
				var slot = Slot.valueOf(row[1].toUpperCase(Locale.ROOT));
				var paths = row[3].split("\\|");
				// The pack includes the adventurer stick but doesn't assign it an item threshold.
				// Use a local item definition pointing at the server's model only while it exists.
				if (row[2].startsWith("orqol:")) {
					if (manager.getResource(Identifier.withDefaultNamespace("models/" + paths[0] + ".json")).isPresent())
						result.put(id, new Outfit(slot, Items.PAPER, List.of(), Identifier.parse(row[2])));
					continue;
				}
				var models = carriers.computeIfAbsent(row[2], name -> dispatch(manager, name));
				var parts = new ArrayList<Float>(paths.length);
				for (String path : paths) {
					var threshold = models.get(path);
					if (threshold == null) break;
					parts.add(threshold);
				}
				if (parts.size() != paths.length) continue;
				Item carrier = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(row[2]));
				if (carrier == null || carrier == Items.AIR) continue;
				result.put(id, new Outfit(slot, carrier, List.copyOf(parts), null));
			}
		}
		return Map.copyOf(result);
	}

	static ItemStack item(Item carrier, float model) {
		var stack = new ItemStack(carrier);
		stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(model), List.of(), List.of(), List.of()));
		if (carrier == Items.FIREWORK_STAR) {
			stack.set(DataComponents.FIREWORK_EXPLOSION, new FireworkExplosion(FireworkExplosion.Shape.SMALL_BALL,
				IntList.of(0xffffff), IntList.of(), false, false));
		}
		return stack;
	}

	// The pack uses a composite for stars, held/GUI switches for spears and instruments,
	// and using_item conditions for bows and shields. Never search unrelated nested ranges.
	static Map<String, Float> dispatch(ResourceManager manager, String carrier) {
		var file = manager.getResource(Identifier.withDefaultNamespace("items/" + carrier + ".json"));
		if (file.isEmpty()) return Map.of();
		try (var reader = file.get().openAsReader()) {
			var root = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("model");
			if (root.has("models")) root = root.getAsJsonArray("models").get(0).getAsJsonObject();
			root = idle(root);
			if (!property(root, "custom_model_data") || !root.has("entries")) return Map.of();
			var models = new HashMap<String, Float>();
			for (var value : root.getAsJsonArray("entries")) {
				var entry = value.getAsJsonObject();
				var model = idle(entry.getAsJsonObject("model"));
				if (!model.has("model") || !model.get("model").isJsonPrimitive()) continue;
				String path = model.get("model").getAsString();
				if (path.startsWith("minecraft:")) path = path.substring(10);
				if (path.startsWith("custom/")) models.putIfAbsent(path, entry.get("threshold").getAsFloat());
			}
			return models;
		} catch (RuntimeException | IOException ex) {
			OrQol.LOGGER.warn("[ORQoL] Could not read preview models for {}", carrier, ex);
			return Map.of();
		}
	}

	private static JsonObject idle(JsonObject node) {
		if (property(node, "display_context") && node.has("fallback")) return node.getAsJsonObject("fallback");
		if (property(node, "using_item") && node.has("on_false")) return node.getAsJsonObject("on_false");
		return node;
	}

	private static boolean property(JsonObject node, String key) {
		if (!node.has("property")) return false;
		String name = node.get("property").getAsString();
		return name.equals(key) || name.equals("minecraft:" + key);
	}
}
