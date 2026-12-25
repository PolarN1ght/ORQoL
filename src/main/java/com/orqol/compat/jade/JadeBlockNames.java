package com.orqol.compat.jade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import java.io.Reader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Client-side names for Origin Realms blocks whose real identity is hidden inside a vanilla
 * note block, tripwire or twisting vines state.
 *
 * <p>The server resource pack maps each such state to a custom model, and the model catalogue in
 * this jar maps a curated subset of those model ids to a Chinese display name. Both halves are
 * deliberately separate: a resource pack update can move states without making us rename the
 * models, while a wrong/missing catalogue entry only makes us fall back to Jade's vanilla name.
 */
public final class JadeBlockNames {
	private static final String CATALOG_RESOURCE = "/assets/orqol/jade_block_names.json";
	private static volatile Map<String, String> catalog = Map.of();
	record Index(Map<BlockState, String> names, Set<BlockState> upperPlants) {
		String lowerName(BlockState lower, BlockState upper) {
			if (!lower.is(Blocks.TRIPWIRE) || names.containsKey(lower) || !upperPlants.contains(upper)) return null;
			return names.get(upper);
		}
	}
	private static volatile Index index = new Index(Map.of(), Set.of());
	private static volatile boolean catalogLoaded;

	private JadeBlockNames() {
	}

	/** Named blocks resolved from the last resource reload; for diagnostics and tests. */
	public static String find(BlockState state) {
		return index.names().get(state);
	}

	static String find(BlockState state, net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
		Index current = index;
		String direct = current.names().get(state);
		if (direct != null || !state.is(Blocks.TRIPWIRE) || current.upperPlants().isEmpty()
				|| !com.orqol.blocks.OrqolGate.isOriginRealms()) return direct;
		// Only a vertical neighbor in the same already-loaded chunk. Never follow a chain of wires.
		return current.lowerName(state, level.getBlockState(pos.above()));
	}

	public static int count() {
		return index.names().size();
	}

	public static int catalogSize() {
		return catalog.size();
	}

	/** Rebuilds only our two indexes; no files besides the bundled catalogue are written. */
	public static synchronized void reload(ResourceManager manager) {
		loadCatalogOnce();
		Map<BlockState, String> rebuilt = new HashMap<>();
		Set<BlockState> upper = new HashSet<>();
		Map<String, Boolean> geometry = new HashMap<>();
		int files = 0;
		for (String path : List.of("blockstates/note_block.json", "blockstates/tripwire.json",
				"blockstates/twisting_vines.json")) {
			Identifier id = Identifier.fromNamespaceAndPath("minecraft", path);
			try {
				var resource = manager.getResource(id);
				if (resource.isEmpty()) continue;
				try (Reader reader = resource.get().openAsReader()) {
					var variants = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("variants");
					if (variants == null) continue;
					rebuilt.putAll(parseVariants(blockFor(id), variants, catalog, upper,
						model -> geometry.computeIfAbsent(model, key -> extendsBelow(manager, key))));
					files++;
				}
			} catch (Exception e) {
				OrQol.LOGGER.warn("[ORQoL][jade] invalid state file {}", id, e);
			}
		}
		index = new Index(Map.copyOf(rebuilt), Set.copyOf(upper));
		OrQol.LOGGER.info("[ORQoL][jade] block names: {} states from {} state files, {} upper plant states",
			rebuilt.size(), files, upper.size());
	}

	private static boolean extendsBelow(ResourceManager manager, String model) {
		try {
			Identifier id = Identifier.parse(model);
			var file = manager.getResource(Identifier.fromNamespaceAndPath(id.getNamespace(),
				"models/" + id.getPath() + ".json"));
			if (file.isEmpty()) return false;
			try (Reader reader = file.get().openAsReader()) {
				return extendsBelow(JsonParser.parseReader(reader).getAsJsonObject());
			}
		} catch (Exception ignored) {
			return false;
		}
	}

	static boolean extendsBelow(JsonObject model) {
		if (!model.has("elements") || !model.get("elements").isJsonArray()) return false;
		// Ground covers can have long side faces hanging down the supporting block.
		// Only inherit models reaching at least halfway into BOTH cells.
		boolean below = false, above = false;
		for (JsonElement element : model.getAsJsonArray("elements")) {
			if (!element.isJsonObject()) continue;
			JsonElement from = element.getAsJsonObject().get("from");
			JsonElement to = element.getAsJsonObject().get("to");
			if (!hasY(from) || !hasY(to)) continue;
			below |= from.getAsJsonArray().get(1).getAsDouble() <= -8;
			above |= to.getAsJsonArray().get(1).getAsDouble() >= 8;
			if (below && above) return true;
		}
		return false;
	}

	private static boolean hasY(JsonElement point) {
		if (point == null || !point.isJsonArray() || point.getAsJsonArray().size() != 3) return false;
		JsonElement y = point.getAsJsonArray().get(1);
		return y.isJsonPrimitive() && y.getAsJsonPrimitive().isNumber();
	}

	static Block blockFor(Identifier id) {
		if (id.getPath().endsWith("/note_block.json")) {
			return Blocks.NOTE_BLOCK;
		}
		if (id.getPath().endsWith("/tripwire.json")) {
			return Blocks.TRIPWIRE;
		}
		if (id.getPath().endsWith("/twisting_vines.json")) {
			return Blocks.TWISTING_VINES;
		}
		return null;
	}

	// The lower block of the furniture rope shares the complete item's name and icon.
	private static String ropeName(String model) {
		if (model.startsWith("originrealms:block/decorations/rope/")) {
			return JadeFurnitureNames.modelName(model);
		}
		return model.equals("originrealms:block/furniture/bandit/hanging_rope_bottom")
			? JadeFurnitureNames.modelName("custom/furniture/bandit/hanging_rope") : null;
	}

	private static void loadCatalogOnce() {
		if (catalogLoaded) {
			return;
		}
		catalogLoaded = true;
		try (InputStream in = JadeBlockNames.class.getResourceAsStream(CATALOG_RESOURCE)) {
			if (in == null) {
				OrQol.LOGGER.warn("[ORQoL][jade] catalogue resource is missing");
				return;
			}
			JsonElement root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			if (root.isJsonObject()) {
				catalog = parseCatalog(root.getAsJsonObject());
			}
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL][jade] failed to read block-name catalogue", t);
		}
	}

	static Map<String, String> parseCatalog(JsonObject root) {
		Map<String, String> parsed = new LinkedHashMap<>();
		if (root == null || !root.has("models") || !root.get("models").isJsonObject()) {
			return Map.of();
		}
		for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("models").entrySet()) {
			if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
				String zh = entry.getValue().getAsString().trim();
				if (!entry.getKey().isBlank() && !zh.isEmpty()) {
					parsed.put(entry.getKey(), zh);
				}
			}
		}
		return Map.copyOf(parsed);
	}

	/**
	 * Converts the resource pack's variant table into exact BlockState keys. A variant is used
	 * only when all its model alternatives resolve to one unambiguous catalogue name.
	 */
	static Map<BlockState, String> parseVariants(Block block, JsonObject variants,
			Map<String, String> modelNames) {
		return parseVariants(block, variants, modelNames, new HashSet<>(), model -> false);
	}

	static Map<BlockState, String> parseVariants(Block block, JsonObject variants,
			Map<String, String> modelNames, Set<BlockState> upper, java.util.function.Predicate<String> extendsDown) {
		Map<BlockState, String> found = new HashMap<>();
		boolean vines = block == Blocks.TWISTING_VINES;
		variantsLoop:
		for (Map.Entry<String, JsonElement> variant : variants.entrySet()) {
			// Never replace every age of vanilla vines or a mixture of rope and non-rope models.
			if (vines && variant.getKey().isBlank()) continue;
			Set<String> resolved = new HashSet<>();
			List<String> models = modelsOf(variant.getValue());
			for (String model : models) {
				String name = vines ? ropeName(fullModel(model)) : modelNames.get(fullModel(model));
				if (vines && name == null) continue variantsLoop;
				if (name != null) {
					resolved.add(name);
				}
			}
			String wantedName;
			if (resolved.size() == 1) {
				wantedName = resolved.iterator().next();
			} else if (resolved.size() > 1) {
				// Some variants randomly choose between a normal and a mirrored/tall model.
				// Prefer the single already-translated name over our automatic English fallback
				// (e.g. 阴岩 over "Grimrock Mirrored"), but never guess between two translations.
				String translated = null;
				int translatedCount = 0;
				for (String name : resolved) {
					if (hasCjk(name)) {
						translated = name;
						translatedCount++;
					}
				}
				if (translatedCount != 1) {
					continue;
				}
				wantedName = translated;
			} else {
				continue;
			}
			Map<String, String> required = variantProperties(variant.getKey());
			if (required == null) {
				continue;
			}
			boolean tall = block == Blocks.TRIPWIRE && models.stream().allMatch(model ->
				model.startsWith("originrealms:block/") && model.contains("/plants/")
					&& modelNames.containsKey(model) && extendsDown.test(model));
			// Fully specified server variants select one canonical state directly.
			if (required.size() == block.getStateDefinition().getProperties().size()) {
				BlockState state = block.defaultBlockState();
				for (var entry : required.entrySet()) {
					var property = block.getStateDefinition().getProperty(entry.getKey());
					state = property == null ? null : withValue(state, property, entry.getValue());
					if (state == null) break;
				}
				if (state != null) {
					found.put(state, wantedName);
					if (tall) upper.add(state); else upper.remove(state);
				}
				continue;
			}
			for (BlockState state : block.getStateDefinition().getPossibleStates()) {
				if (matches(state, required)) {
					found.put(state, wantedName);
					if (tall) upper.add(state); else upper.remove(state);
				}
			}
		}
		return found;
	}

	private static List<String> modelsOf(JsonElement value) {
		List<String> models = new ArrayList<>(2);
		addModels(value, models);
		return models;
	}

	private static void addModels(JsonElement value, List<String> models) {
		if (value == null) {
			return;
		}
		if (value.isJsonArray()) {
			for (JsonElement element : value.getAsJsonArray()) {
				addModels(element, models);
			}
		} else if (value.isJsonObject()) {
			JsonElement model = value.getAsJsonObject().get("model");
			if (model != null && model.isJsonPrimitive()) {
				models.add(model.getAsString());
			}
		}
	}

	private static String fullModel(String model) {
		return model.contains(":") ? model : "minecraft:" + model;
	}

	private static Map<String, String> variantProperties(String key) {
		if (key == null) {
			return null;
		}
		Map<String, String> wanted = new HashMap<>();
		if (key.isBlank()) {
			return wanted;
		}
		for (String pair : key.split(",")) {
			String[] split = pair.split("=", 2);
			if (split.length != 2 || split[0].isBlank() || split[1].isBlank()) {
				return null;
			}
			wanted.put(split[0].trim(), split[1].trim());
		}
		return wanted;
	}

	private static <T extends Comparable<T>> BlockState withValue(BlockState state, Property<T> property, String value) {
		T parsed = property.getValue(value.toLowerCase(java.util.Locale.ROOT)).orElse(null);
		return parsed == null ? null : state.setValue(property, parsed);
	}

	private static boolean matches(BlockState state, Map<String, String> required) {
		for (Map.Entry<String, String> entry : required.entrySet()) {
			Property<?> property = state.getBlock().getStateDefinition().getProperty(entry.getKey());
			if (property == null) {
				return false;
			}
			Object value = state.getValue(property);
			if (value == null || !value.toString().equalsIgnoreCase(entry.getValue())) {
				return false;
			}
		}
		return true;
	}

	private static boolean hasCjk(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '\u3400' && c <= '\u9fff') {
				return true;
			}
		}
		return false;
	}
}
