package com.orqol.compat.jade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.blocks.MiningMaterials;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CaveVinesBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TwistingVinesBlock;
import net.minecraft.world.level.block.WeepingVinesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Client-side names for Origin Realms blocks whose real identity is hidden inside a vanilla
 * block state (note blocks, tripwire, vines and foliage).
 *
 * <p>The server resource pack maps each such state to a custom model, and the model catalogue in
 * this jar maps a curated subset of those model ids to a Chinese display name. Both halves are
 * deliberately separate: a resource pack update can move states without making us rename the
 * models, while a wrong/missing catalogue entry only makes us fall back to Jade's vanilla name.
 */
public final class JadeBlockNames {
	// Share the carrier classes with Jade registration, including subclasses of LeavesBlock.
	static final List<Class<? extends Block>> CARRIERS = List.of(NoteBlock.class, TripWireBlock.class,
		TwistingVinesBlock.class, LeavesBlock.class, CaveVinesBlock.class, WeepingVinesBlock.class, CampfireBlock.class);
	private static final Map<Identifier, Block> STATE_FILES = stateFiles();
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
	// This class loads even without Jade. Behaviour must never depend on a translated name.
	private record Notes(Map<BlockState, String> models, Set<String> paths, Set<String> items,
			NotePlacementIndex placements) {}
	private static volatile Notes notesIndex = new Notes(Map.of(), Set.of(), Set.of(), NotePlacementIndex.EMPTY);

	public static String noteModel(BlockState state) {
		return notesIndex.models().get(state);
	}

	public static boolean hasNoteModel(String model) {
		return notesIndex.paths().contains(model);
	}

	/** Exact item/model names are enough for choosing a hand, never for predicting orientation. */
	public static boolean hasNoteItem(String id) {
		return notesIndex.items().contains(id);
	}

	public static BlockState placementState(ItemStack stack, String id, Direction face) {
		return notesIndex.placements().resolve(stack, id, face);
	}

	public static int placementCount() {
		return notesIndex.placements().size();
	}

	static Map<BlockState, String> parseNoteModels(JsonObject variants) {
		return parseNoteModels(variants, new HashMap<>());
	}

	private static Map<BlockState, String> parseNoteModels(JsonObject variants, Map<BlockState, Direction> faces) {
		Map<BlockState, String> result = new HashMap<>();
		for (var entry : variants.entrySet()) {
			var props = variantProperties(entry.getKey());
			if (props == null || props.size() != 3) continue;
			BlockState state = Blocks.NOTE_BLOCK.defaultBlockState();
			for (var prop : props.entrySet()) {
				var property = Blocks.NOTE_BLOCK.getStateDefinition().getProperty(prop.getKey());
				state = property == null ? null : withValue(state, property, prop.getValue());
				if (state == null) break;
			}
			if (state == null) continue;
			List<String> models = modelsOf(entry.getValue());
			if (models.isEmpty() || models.stream().anyMatch(m -> !m.startsWith("originrealms:block/")
					&& !m.startsWith("custom/") && !m.startsWith("minecraft:custom/"))) continue;
			String model = models.getFirst();
			// Random rotations and mirrored variants must agree on the behavioural family.
			var family = com.orqol.blocks.CustomBlockRules.family(model);
			if (models.stream().allMatch(m -> com.orqol.blocks.CustomBlockRules.family(m) == family)) {
				faces.put(state, NotePlacementIndex.facing(entry.getValue()));
				result.put(state, model);
			}
		}
		return Map.copyOf(result);
	}

	// Projection uses only dry, fully identified leaf states. Exclude vanilla foliage and barriers.
	static void collectLeaves(Block block, JsonObject variants, Map<String, Map<Direction, BlockState>> leaves) {
		for (var entry : variants.entrySet()) {
			var props = variantProperties(entry.getKey());
			if (props == null || !props.keySet().containsAll(Set.of("distance", "persistent"))) continue;
			var paths = modelsOf(entry.getValue());
			if (paths.isEmpty()) continue;
			String path = paths.getFirst();
			if (!path.startsWith("originrealms:block/") || path.endsWith("/barrier")) continue;
			Direction axis = Direction.UP;
			if (path.contains("/leaves/liana/")) {
				var choices = entry.getValue().isJsonArray() ? entry.getValue().getAsJsonArray() : null;
				var first = choices == null ? entry.getValue().getAsJsonObject() : choices.get(0).getAsJsonObject();
				int y = first.has("y") ? first.get("y").getAsInt() : 0;
				String base = path.replaceFirst("_[0-9]+$", "");
				if (paths.stream().anyMatch(m -> !m.replaceFirst("_[0-9]+$", "").equals(base))) continue;
				if (base.endsWith("horizontal")) axis = y % 180 == 0 ? Direction.NORTH : Direction.EAST;
				path = "originrealms:block/misc_blocks/leaves/liana/liana";
			} else {
				// The randomized leaf texture inserts "1" before the color suffix.
				String canonical = path.replaceFirst("(leaves|flowers|transition)1(?=_|$)", "$1");
				if (!paths.stream().allMatch(m -> m.replaceFirst("(leaves|flowers|transition)1(?=_|$)", "$1").equals(canonical))) continue;
				path = canonical;
			}
			for (var state : block.getStateDefinition().getPossibleStates()) {
				if (!state.getValue(LeavesBlock.WATERLOGGED) && matches(state, props))
					leaves.computeIfAbsent(path, k -> new java.util.EnumMap<>(Direction.class)).put(axis, state);
			}
		}
	}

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
		Map<BlockState, String> notes = Map.of();
		Map<String, Map<Direction, BlockState>> leaves = new HashMap<>();
		Map<BlockState, Direction> horizontal = new HashMap<>();
		Map<BlockState, Direction> faces = new HashMap<>();
		for (var file : STATE_FILES.entrySet()) {
			Identifier id = file.getKey();
			Block block = file.getValue();
			try {
				var resource = manager.getResource(id);
				if (resource.isEmpty()) continue;
				try (Reader reader = resource.get().openAsReader()) {
					var variants = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("variants");
					if (variants == null) continue;
					if (block == Blocks.NOTE_BLOCK) {
						notes = parseNoteModels(variants, faces);
						for (var row : notes.entrySet()) {
							if (!row.getValue().endsWith("/carved_gourd") && !row.getValue().endsWith("/ghoul_o_lantern")) continue;
							var state=row.getKey();
							String key="instrument="+state.getValue(NoteBlock.INSTRUMENT).getSerializedName()+",note="+
								state.getValue(NoteBlock.NOTE)+",powered="+state.getValue(NoteBlock.POWERED);
							var model=variants.get(key);
							if (model==null || !model.isJsonObject()) continue;
							var yaw=model.getAsJsonObject().get("y");
							int deg=yaw==null?0:yaw.getAsInt();
							if (deg%90==0) horizontal.put(state,Direction.fromYRot(deg+180));
						}
					}
					if (block instanceof LeavesBlock) collectLeaves(block, variants, leaves);
					rebuilt.putAll(parseVariants(block, variants, catalog, upper,
						model -> geometry.computeIfAbsent(model, key -> extendsBelow(manager, key))));
					files++;
				}
			} catch (Exception e) {
				OrQol.LOGGER.warn("[ORQoL][jade] invalid state file {}", id, e);
			}
		}
		Set<String> items = new HashSet<>();
		for (String model : notes.values()) {
			String name = model.substring(model.lastIndexOf('/') + 1);
			if (model.startsWith("originrealms:block/") && !name.isEmpty()) items.add("originrealms:" + name);
		}
		Set<String> paths = Set.copyOf(notes.values());
		notesIndex = new Notes(notes, paths, Set.copyOf(items), NotePlacementIndex.build(manager, notes, faces, paths));
		MiningMaterials.reload(manager);
		index = new Index(Map.copyOf(rebuilt), Set.copyOf(upper));
		ProjectionMaterials.reload(notesIndex.placements().forProjections(manager, leaves, notes, horizontal), manager);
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

	private static Map<Identifier, Block> stateFiles() {
		Map<Identifier, Block> files = new HashMap<>();
		for (Block block : BuiltInRegistries.BLOCK) {
			Identifier key = BuiltInRegistries.BLOCK.getKey(block);
			if (!key.getNamespace().equals("minecraft") || CARRIERS.stream().noneMatch(c -> c.isInstance(block))) {
				continue;
			}
			files.put(Identifier.withDefaultNamespace("blockstates/" + key.getPath() + ".json"), block);
		}
		return Map.copyOf(files);
	}

	static Block blockFor(Identifier id) {
		return STATE_FILES.get(id);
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
		// Only the legacy note/tripwire tables allow an unknown random decoration.
		boolean strict = block != Blocks.NOTE_BLOCK && block != Blocks.TRIPWIRE;
		variantsLoop:
		for (Map.Entry<String, JsonElement> variant : variants.entrySet()) {
			if (strict && variant.getKey().isBlank()) continue;
			Set<String> resolved = new HashSet<>();
			List<String> models = modelsOf(variant.getValue());
			if (strict && variant.getValue().isJsonArray()
					&& models.size() != variant.getValue().getAsJsonArray().size()) continue;
			for (String model : models) {
				String name = vines ? ropeName(fullModel(model)) : modelNames.get(fullModel(model));
				if (strict && name == null) continue variantsLoop;
				if (name != null) {
					resolved.add(name);
				}
			}
			String wantedName;
			if (resolved.size() == 1) {
				wantedName = resolved.iterator().next();
			} else if (!strict && resolved.size() > 1) {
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
			// The pack normally omits waterlogged. Match both values, but never infer a
			// whole species from e.g. a lone waterlogged flag.
			if (required == null || (block instanceof LeavesBlock
					&& !(required.containsKey("distance") && required.containsKey("persistent")))) {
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

	/** Require agreement for every random model. Only waterlogging may be implicit. */
	public static Map<BlockState, BlockState> miningVariants(Block block, JsonObject variants,
			Map<String, BlockState> references) {
		Map<BlockState, BlockState> found = new HashMap<>();
		var definition = block.getStateDefinition();
		for (var entry : variants.entrySet()) {
			List<String> models = modelsOf(entry.getValue());
			if (models.isEmpty() || entry.getValue().isJsonArray()
					&& models.size() != entry.getValue().getAsJsonArray().size()) continue;
			BlockState reference = references.get(fullModel(models.getFirst()));
			if (reference == null || models.stream().anyMatch(m -> references.get(fullModel(m)) != reference)) continue;
			var props = variantProperties(entry.getKey());
			if (props == null || props.isEmpty() || definition.getProperties().stream()
					.anyMatch(p -> !p.getName().equals("waterlogged") && !props.containsKey(p.getName()))) continue;
			BlockState state = block.defaultBlockState();
			for (var prop : props.entrySet()) {
				var property = definition.getProperty(prop.getKey());
				state = property == null ? null : withValue(state, property, prop.getValue());
				if (state == null) break;
			}
			if (state == null) continue;
			found.put(state, reference);
			var water = net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;
			if (state.hasProperty(water) && !props.containsKey("waterlogged")) {
				found.put(state.cycle(water), reference);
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
