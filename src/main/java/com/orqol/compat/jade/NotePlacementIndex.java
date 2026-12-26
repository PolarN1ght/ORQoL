package com.orqol.compat.jade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.orqol.OrQol;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Joins bundled Polymer IDs to the active pack's item models and note-block states.
 * Rebuilt on resource reload even when neither Jade nor a recipe viewer is installed. */
final class NotePlacementIndex {
	static final NotePlacementIndex EMPTY = new NotePlacementIndex(Map.of(), Map.of(), Map.of());
	private final Map<Item, Map<Integer, String>> carriers;
	private final Map<String, String> items;
	private final Map<String, Map<Direction, BlockState>> states;

	private NotePlacementIndex(Map<Item, Map<Integer, String>> carriers, Map<String, String> items,
			Map<String, Map<Direction, BlockState>> states) {
		this.carriers = carriers;
		this.items = items;
		this.states = states;
	}

	// The unrotated model is vertical. An x rotation lays the column along Z,
	// and an additional quarter turn around Y lays it along X.
	static Direction facing(JsonElement variant) {
		if (variant.isJsonArray()) {
			if (variant.getAsJsonArray().isEmpty()) return Direction.UP;
			variant = variant.getAsJsonArray().get(0);
		}
		if (!variant.isJsonObject()) return Direction.UP;
		JsonObject variantObject = variant.getAsJsonObject();
		int x = variantObject.has("x") ? variantObject.get("x").getAsInt() : 0;
		int y = variantObject.has("y") ? variantObject.get("y").getAsInt() : 0;
		if (x == 180) return Direction.DOWN;
		if (x != 90 && x != 270) return Direction.UP;
		Direction facing = switch (y) {
			case 90 -> Direction.EAST;
			case 180 -> Direction.SOUTH;
			case 270 -> Direction.WEST;
			default -> Direction.NORTH;
		};
		return x == 90 ? facing : facing.getOpposite();
	}

	static NotePlacementIndex build(ResourceManager manager, Map<BlockState, String> notes,
			Map<BlockState, Direction> faces, Set<String> paths) {
		if (notes.isEmpty()) return EMPTY;
		Map<String, Map<Direction, BlockState>> states = new HashMap<>();
		// Stable order also handles visually identical states used by the server.
		for (var state : Blocks.NOTE_BLOCK.getStateDefinition().getPossibleStates()) {
			String path = notes.get(state);
			if (path == null) continue;
			Direction face = faces.get(state);
			if (path.endsWith("_1") && paths.contains(path.substring(0, path.length() - 2))) {
				path = path.substring(0, path.length() - 2);
				// Some copper columns use identical unrotated side models on both axes.
				if (face == Direction.UP) face = Direction.NORTH;
			}
			states.computeIfAbsent(path, k -> new EnumMap<>(Direction.class)).putIfAbsent(face, state);
		}
		states.entrySet().removeIf(e -> !e.getValue().containsKey(Direction.UP));
		Map<Item, Map<Integer, String>> carriers = new HashMap<>();
		Map<String, Map<Integer, String>> byName = new HashMap<>();
		// An item icon can itself point at the horizontal variant (e.g. a paper
		// lantern). Normalize that path before joining it to the item's ID.
		Map<String, String> modelKeys = new HashMap<>();
		for (String key : states.keySet()) {
			modelKeys.put(key, key);
			if (paths.contains(key + "_1")) modelKeys.put(key + "_1", key);
		}
		Set<String> available = new HashSet<>();
		for (Item carrier : List.of(Items.PAPER, Items.STICK, Items.FIREWORK_STAR)) {
			String name = BuiltInRegistries.ITEM.getKey(carrier).getPath();
			try {
				var table = JadeFurnitureNames.readThresholds(manager, name, modelKeys);
				table.values().removeIf(String::isEmpty);
				table.replaceAll((number, path) -> modelKeys.get(path));
				carriers.put(carrier, Map.copyOf(table));
				byName.put(name, table);
				available.addAll(table.values());
			} catch (Exception e) {
				OrQol.LOGGER.warn("[ORQoL] invalid placement models for {}", name, e);
			}
		}

		// Official ids may differ from the model basename. Never alias a different
		// catalogued item just because it happens to share that basename.
		Map<String, String> ids = new HashMap<>();
		Set<String> reserved = new HashSet<>();
		try (var input = NotePlacementIndex.class.getResourceAsStream("/assets/orqol/rei_items.tsv")) {
			if (input == null) throw new java.io.IOException("missing item table");
			try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
				for (String line; (line = reader.readLine()) != null;) {
					String[] fields = line.split("\t", -1);
					if (fields.length != 3) continue;
					String id = "originrealms:" + fields[0];
					reserved.add(id);
					var models = byName.get(fields[1]);
					if (models == null) continue;
					try {
						String path = models.get(Integer.parseInt(fields[2]));
						if (path != null) ids.put(id, path);
					} catch (NumberFormatException ignored) {
						// No integer model number on this row.
					}
				}
			}
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] cannot load bundled placement ids", e);
		}
		Set<String> named = Set.copyOf(ids.values());
		Set<String> ambiguous = new HashSet<>();
		for (String path : available) {
			String id = "originrealms:" + path.substring(path.lastIndexOf('/') + 1);
			if (reserved.contains(id) || named.contains(path)) continue;
			if (ids.putIfAbsent(id, path) != null) ambiguous.add(id);
		}
		ambiguous.forEach(ids::remove);
		Set<String> matched = Set.copyOf(ids.values());
		long columns = matched.stream().filter(m -> states.get(m).size() == 3).count();
		OrQol.LOGGER.info("[ORQoL] placement index: {} ids, {}/{} matching item models, {} columns",
			ids.size(), matched.size(), available.size(), columns);
		return new NotePlacementIndex(Map.copyOf(carriers), Map.copyOf(ids), Map.copyOf(states));
	}

	int size() { return items.size(); }

	// Reuse the same verified joins for projections. Do not re-derive block IDs from display names.
	Map<Item, Map<Integer, String>> carriers() { return carriers; }
	Map<String, String> items() { return items; }
	Map<String, Map<Direction, BlockState>> states() { return states; }

	BlockState resolve(ItemStack stack, String id, Direction face) {
		if (id == null) return null;
		var table = carriers.get(stack.getItem());
		var data = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		if (table == null || data == null) return null;
		Float number = data.getFloat(0);
		if (number == null || !Float.isFinite(number) || number != number.intValue()) return null;
		String model = table.get(number.intValue());
		if (model == null || !model.equals(items.get(id))) return null;
		var choices = states.get(model);
		// Placement identity is independent of what right-clicking the placed
		// block does. The caller still checks the actual surface and tool.
		if (choices.containsKey(face)) return choices.get(face);
		if (choices.containsKey(face.getOpposite())) return choices.get(face.getOpposite());
		if (face.getAxis().isHorizontal() && choices.size() == 2 && choices.containsKey(Direction.NORTH))
			return choices.get(Direction.NORTH);
		return choices.get(Direction.UP);
	}
}
