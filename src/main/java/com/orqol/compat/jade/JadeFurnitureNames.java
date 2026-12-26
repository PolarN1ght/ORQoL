package com.orqol.compat.jade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Client-side names for Origin Realms furniture made from item_display entities.
 *
 * <p>Furniture uses the same paper/firework_star custom_model_data dispatch as packet-built
 * mobs, but its models live under {@code custom/furniture/}. The names are generated from the
 * OR+ dictionary and the server resource pack by tools/gen_jade_furniture_names.py; this class
 * only resolves an already-loaded item display or a short-lived interaction/barrier target.
 */
public final class JadeFurnitureNames {
	// These bundled names also resolve placed rope blocks. Only server thresholds change on reload.
	private static final Map<String, String> NAMES = Map.copyOf(readNames());
	// Standalone props outside the furniture directories. The banker also carries the
	// same bag in his hand. Neither prop should claim a neighboring barrier or hitbox.
	private static final Set<String> FIXED_PROPS = Set.of(
		"custom/entities/banker/banker_bag", "custom/minerals/ruby/ruby_crystal");
	private static volatile NavigableMap<Integer, String> paperModels = Collections.emptyNavigableMap();
	private static volatile NavigableMap<Integer, String> fireworkModels = Collections.emptyNavigableMap();
	private static final Cache<Integer, CacheEntry> CACHE = CacheBuilder.newBuilder()
		.maximumSize(512).expireAfterWrite(500, java.util.concurrent.TimeUnit.MILLISECONDS).build();
	private static final Cache<Long, AnchorCache> ANCHOR_CACHE = CacheBuilder.newBuilder()
		.maximumSize(512).expireAfterWrite(500, java.util.concurrent.TimeUnit.MILLISECONDS).build();
	private static final double BARRIER_SEARCH_RADIUS = 3.0;

	private record CacheEntry(Entity entity, String name) {
	}

	private record AnchorCache(Level level, Display.ItemDisplay anchor) {
	}

	private JadeFurnitureNames() {
	}

	static String modelName(String model) {
		return NAMES.get(model);
	}

	public static synchronized void reload(ResourceManager manager) {
		try {
			paperModels = Collections.unmodifiableNavigableMap(readThresholds(manager, "paper", NAMES));
			fireworkModels = Collections.unmodifiableNavigableMap(readThresholds(manager, "firework_star", NAMES));
			CACHE.invalidateAll();
			ANCHOR_CACHE.invalidateAll();
			OrQol.LOGGER.info("[ORQoL][jade] furniture names: {} models, {} paper / {} firework thresholds",
				NAMES.size(), countModels(paperModels), countModels(fireworkModels));
		} catch (Throwable t) {
			paperModels = Collections.emptyNavigableMap();
			fireworkModels = Collections.emptyNavigableMap();
			CACHE.invalidateAll();
			ANCHOR_CACHE.invalidateAll();
			OrQol.LOGGER.warn("[ORQoL][jade] failed to build furniture names", t);
		}
	}

	private static int countModels(NavigableMap<Integer, String> table) {
		int count = 0;
		for (String name : table.values()) {
			if (name != null && !name.isEmpty()) {
				count++;
			}
		}
		return count;
	}

	private static Map<String, String> readNames() {
		try (InputStream in = JadeFurnitureNames.class.getResourceAsStream(
				"/assets/orqol/jade_furniture_names.json")) {
			if (in == null) {
				return Map.of();
			}
			JsonElement root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			if (!root.isJsonObject() || !root.getAsJsonObject().has("models")
					|| !root.getAsJsonObject().get("models").isJsonObject()) {
				return Map.of();
			}
			Map<String, String> found = new HashMap<>();
			for (Map.Entry<String, JsonElement> entry :
					root.getAsJsonObject().getAsJsonObject("models").entrySet()) {
				if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
					found.put(entry.getKey(), entry.getValue().getAsString());
				}
			}
			return found;
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL][jade] failed to read furniture names", t);
			return Map.of();
		}
	}

	static NavigableMap<Integer, String> readThresholds(ResourceManager manager, String item,
			Map<String, ?> modelNames) throws Exception {
		NavigableMap<Integer, String> found = new TreeMap<>();
		Set<Integer> allThresholds = new HashSet<>();
		var file = manager.getResource(Identifier.fromNamespaceAndPath("minecraft", "items/" + item + ".json"));
		if (file.isPresent()) {
			try (Reader reader = file.get().openAsReader()) {
				JsonElement root = JsonParser.parseReader(reader);
				if (root.isJsonObject()) {
					collectThresholds(root.getAsJsonObject(), modelNames, found, allThresholds);
				}
			}
		}
		for (int threshold : allThresholds) {
			found.putIfAbsent(threshold, "");
		}
		return found;
	}

	private static void collectThresholds(JsonElement value, Map<String, ?> modelNames,
			NavigableMap<Integer, String> found, Set<Integer> allThresholds) {
		if (value == null) {
			return;
		}
		if (value.isJsonArray()) {
			for (JsonElement child : value.getAsJsonArray()) {
				collectThresholds(child, modelNames, found, allThresholds);
			}
			return;
		}
		if (!value.isJsonObject()) {
			return;
		}
		JsonObject object = value.getAsJsonObject();
		JsonElement threshold = object.get("threshold");
		JsonElement model = object.get("model");
		if (threshold != null && threshold.isJsonPrimitive() && threshold.getAsJsonPrimitive().isNumber()) {
			int key = Math.round(threshold.getAsFloat());
			allThresholds.add(key);
			if (model != null && model.isJsonObject()) {
				JsonElement modelId = model.getAsJsonObject().get("model");
				if (modelId != null && modelId.isJsonPrimitive()
						&& modelId.getAsJsonPrimitive().isString()) {
					String id = modelId.getAsString();
					if (modelNames.containsKey(id)) {
						String previous = found.putIfAbsent(key, id);
						if (previous != null && !previous.isEmpty() && !previous.equals(id)) {
							// Range dispatch silently takes one of duplicate thresholds; never guess.
							found.put(key, "");
						}
					}
				}
			}
		}
		for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
			collectThresholds(entry.getValue(), modelNames, found, allThresholds);
		}
	}

	private static String modelFromStack(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		NavigableMap<Integer, String> table;
		if (stack.is(Items.PAPER)) {
			table = paperModels;
		} else if (stack.is(Items.FIREWORK_STAR)) {
			table = fireworkModels;
		} else {
			return null;
		}
		CustomModelData data = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		if (data == null) {
			return null;
		}
		Float value = data.getFloat(0);
		if (value == null || !Float.isFinite(value)) {
			return null;
		}
		Map.Entry<Integer, String> hit = table.floorEntry(Math.round(value));
		return hit == null || hit.getValue().isEmpty() ? null : hit.getValue();
	}

	public static String nameFromStack(ItemStack stack) {
		String model = modelFromStack(stack);
		return model == null ? null : NAMES.get(model);
	}

	static String displayName(String model, ItemDisplayContext context) {
		if (model == null || (FIXED_PROPS.contains(model) && context != ItemDisplayContext.FIXED)) return null;
		return NAMES.get(model);
	}

	static String nameFromDisplay(Display.ItemDisplay display) {
		return displayName(modelFromStack(display.getSlot(0).get()), display.getItemTransform());
	}

	public static String resolve(Entity entity) {
		if (entity instanceof Display.ItemDisplay display) {
			return nameFromDisplay(display);
		}
		if (entity instanceof Interaction interaction) {
			return resolveInteraction(interaction);
		}
		return null;
	}

	private static String resolveInteraction(Interaction interaction) {
		List<Display.ItemDisplay> displays = JadeEntityNames.displaysInTree(interaction);
		if (displays.isEmpty() && interaction.level() != null) {
			AABB box = interaction.getBoundingBox().inflate(1.5, 1.5, 1.5);
			displays = interaction.level().getEntitiesOfClass(Display.ItemDisplay.class, box);
		}
		return uniqueFurniture(displays);
	}

	static void rememberInteraction(Interaction interaction, List<Display.ItemDisplay> displays) {
		CACHE.put(interaction.getId(), new CacheEntry(interaction, uniqueFurniture(displays)));
	}

	static void clearTargets() {
		CACHE.invalidateAll();
		ANCHOR_CACHE.invalidateAll();
	}

	private static String uniqueFurniture(List<Display.ItemDisplay> displays) {
		String found = null;
		for (Display.ItemDisplay display : displays) {
			String model = modelFromStack(display.getSlot(0).get());
			if (model == null || FIXED_PROPS.contains(model)) continue;
			String name = NAMES.get(model);
			if (found != null && !found.equals(name)) return null;
			found = name;
		}
		return found;
	}

	public static String resolveCached(Entity entity) {
		if (!(entity instanceof Display.ItemDisplay || entity instanceof Interaction) || entity.isRemoved()) return null;
		int id = entity.getId();
		CacheEntry cached = CACHE.getIfPresent(id);
		if (cached != null && cached.entity() == entity) {
			return cached.name();
		}
		String name = resolve(entity);
		CACHE.put(id, new CacheEntry(entity, name));
		return name;
	}

	/**
	 * The closest furniture-model item_display around a hidden barrier block. Only item displays
	 * that resolve through the generated furniture name/threshold tables participate.
	 */
	public static Display.ItemDisplay barrierAnchor(Level level, BlockPos pos) {
		long key = pos.asLong();
		AnchorCache cached = ANCHOR_CACHE.getIfPresent(key);
		if (cached != null && cached.level() == level && (cached.anchor() == null || !cached.anchor().isRemoved())) {
			return cached.anchor();
		}
		Vec3 center = Vec3.atCenterOf(pos);
		AABB box = new AABB(center, center).inflate(
			BARRIER_SEARCH_RADIUS, BARRIER_SEARCH_RADIUS, BARRIER_SEARCH_RADIUS);
		Display.ItemDisplay best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Display.ItemDisplay display : level.getEntitiesOfClass(Display.ItemDisplay.class, box)) {
			String model = modelFromStack(display.getSlot(0).get());
			if (displayName(model, display.getItemTransform()) == null) continue;
			if (FIXED_PROPS.contains(model) && !display.blockPosition().equals(pos)) continue;
			double distance = display.position().distanceToSqr(center);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = display;
			}
		}
		ANCHOR_CACHE.put(key, new AnchorCache(level, best));
		return best;
	}

}
