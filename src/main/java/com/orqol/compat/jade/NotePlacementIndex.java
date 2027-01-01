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
	static final NotePlacementIndex EMPTY = new NotePlacementIndex(Map.of(), Map.of(), Map.of(), Map.of());
	private final Map<String, String> learningModels;
	private final Map<Item, Map<Integer, String>> carriers;
	private final Map<String, String> items;
	private final Map<String, Map<Direction, BlockState>> states;

	NotePlacementIndex(Map<Item, Map<Integer, String>> carriers, Map<String, String> items,
			Map<String, Map<Direction, BlockState>> states, Map<String,String> learningModels) {
		this.learningModels = learningModels;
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
		// An item icon can itself point at the horizontal variant (e.g. a paper
		// lantern). Normalize that path before joining it to the item's ID.
		Map<String, String> modelKeys = new HashMap<>();
		for (String key : states.keySet()) {
			modelKeys.put(key, key);
			if (paths.contains(key + "_1")) modelKeys.put(key + "_1", key);
		}
		return join(manager, states, modelKeys);
	}

	// Keep the ordinary block predictor and its safety rules note-only. The leaf extension belongs
	// only to the two schematic integrations. Resolve actual item thresholds, including inventory models.
	NotePlacementIndex forProjections(ResourceManager manager, Map<String, Map<Direction, BlockState>> leaves,
			Map<BlockState,String> notes, Map<BlockState,Direction> horizontal) {
		leaves.values().removeIf(faces -> !faces.containsKey(Direction.UP));
		Map<String,String> keys = new HashMap<>();
		for (String path : leaves.keySet()) {
			keys.put(path, path);
			String inventory = "custom/" + path.substring("originrealms:block/".length());
			keys.put(inventory + (path.endsWith("/liana") ? "_vertical_item" : "_inventory"), path);
		}
		var extra = leaves.isEmpty() ? EMPTY : join(manager, leaves, keys);
		var merged = new HashMap<Item,Map<Integer,String>>();
		for (Item item : List.of(Items.PAPER, Items.STICK, Items.FIREWORK_STAR)) {
			var table = new HashMap<>(carriers.getOrDefault(item, Map.of()));
			extra.carriers.getOrDefault(item, Map.of()).forEach((cmd, path) ->
				table.merge(cmd, path, (a, b) -> a.equals(b) ? a : null));
			merged.put(item, Map.copyOf(table));
		}
		var ids = new HashMap<>(items);
		extra.items.forEach((id, path) -> ids.merge(id, path, (a, b) -> a.equals(b) ? a : null));
		var combined = new HashMap<>(states);
		combined.putAll(extra.states);
		// Copper pillars have two identical side models. The pack allocates Y, Z, X in
		// consecutive states. Require both identical neighbors before using this convention.
		for (var entry : states.entrySet()) {
			String path=entry.getKey();
			if (!path.startsWith("originrealms:block/minerals/copper/copper_pillar") || entry.getValue().size()!=2) continue;
			var up=entry.getValue().get(Direction.UP);
			int n=up.getValue(net.minecraft.world.level.block.NoteBlock.NOTE);
			if (n>22) continue;
			var z=up.setValue(net.minecraft.world.level.block.NoteBlock.NOTE,n+1);
			var x=up.setValue(net.minecraft.world.level.block.NoteBlock.NOTE,n+2);
			if ((path+"_1").equals(notes.get(z)) && (path+"_1").equals(notes.get(x)))
				combined.put(path, Map.of(Direction.UP,up,Direction.NORTH,z,Direction.EAST,x));
		}
		var fronts = new HashMap<String, Map<Direction, BlockState>>();
		horizontal.forEach((state,face) -> fronts.computeIfAbsent(notes.get(state),k -> new EnumMap<>(Direction.class)).put(face,state));
		fronts.forEach((path,group) -> {
			if (group.size()==4) combined.put(path,Map.copyOf(group));
		});
		return new NotePlacementIndex(Map.copyOf(merged), Map.copyOf(ids), Map.copyOf(combined), Map.of());
	}

	private static NotePlacementIndex join(ResourceManager manager, Map<String, Map<Direction, BlockState>> states,
			Map<String,String> modelKeys) {
		Map<Item, Map<Integer, String>> carriers = new HashMap<>();
		Map<String, Map<Integer, String>> byName = new HashMap<>();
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
		return new NotePlacementIndex(Map.copyOf(carriers), Map.copyOf(ids), Map.copyOf(states),
			learningModels(ids, reserved, states.keySet()));
	}

	// A catalogue item may share a basename with another item's block (ash vs ash_block).
	// Keep verified aliases, and let new, uncatalogued blocks learn only unique, unclaimed models.
	static Map<String,String> learningModels(Map<String,String> ids, Set<String> reserved, Set<String> paths) {
		var models = new HashMap<>(ids);
		var claimed = Set.copyOf(ids.values());
		var ambiguous = new HashSet<String>();
		for (String path : paths) {
			if (!path.startsWith("originrealms:block/") || claimed.contains(path)) continue;
			String id = "originrealms:" + path.substring(path.lastIndexOf('/') + 1);
			if (reserved.contains(id) || ids.containsKey(id)) continue;
			if (models.putIfAbsent(id, path) != null) ambiguous.add(id);
		}
		ambiguous.forEach(models::remove);
		return Map.copyOf(models);
	}

	boolean canLearn(ItemStack stack, String id) {
		// A failed exact lookup with an explicit model must not be bypassed by an old save.
		return learningModels.containsKey(id) && (!items.containsKey(id) || !stack.has(DataComponents.CUSTOM_MODEL_DATA));
	}

	boolean matchesLearned(String id, String path) {
		String model = learningModels.get(id);
		return model != null && (model.equals(path) || (model + "_1").equals(path));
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
		if (choices.size()==4 && !choices.containsKey(Direction.UP)) {
			var player=net.minecraft.client.Minecraft.getInstance().player;
			return player==null || player.getDirection()==null ? null : choices.get(player.getDirection().getOpposite());
		}
		if (choices.containsKey(face)) return choices.get(face);
		if (choices.containsKey(face.getOpposite())) return choices.get(face.getOpposite());
		if (face.getAxis().isHorizontal() && choices.size() == 2 && choices.containsKey(Direction.NORTH))
			return choices.get(Direction.NORTH);
		return choices.get(Direction.UP);
	}
}
