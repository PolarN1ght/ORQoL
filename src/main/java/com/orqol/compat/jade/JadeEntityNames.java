package com.orqol.compat.jade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.lang.Lang;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.monster.cubemob.Slime;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.phys.AABB;

/**
 * Client-side species lookup for Origin Realms' packet-built mobs.
 *
 * <p>Such mobs are commonly an {@link Interaction} hitbox surrounded by {@link Display.ItemDisplay}
 * body parts. Their part items are ordinary paper/firework stars whose custom_model_data selects a
 * model below {@code custom/entities/<species>/}. The server resource pack therefore already
 * contains the identity; we only read it and require a unique species across several parts.
 */
public final class JadeEntityNames {
	private static final int MIN_PARTS_FOR_PROXY = 2;
	private static final List<ModelAlias> MODEL_ALIASES = List.of(
		new ModelAlias("custom/entities/raiders/pyro_raider/dynamite_", "dynamite"),
		new ModelAlias("custom/entities/raiders/pyro_raider/dyno_", "dynamite"),
		new ModelAlias("custom/entities/bandit_rider/rider_horse_", "horsed_bandit_rider"),
		new ModelAlias("custom/generated/pet_grizzly/", "grizzly_bear"),
		new ModelAlias("custom/dungeon/arid_dungeon/minecart/rusted_minecart", "rusted_minecart"),
		new ModelAlias("custom/entities/iceologer/ice_chunk", "ice_chunk"),
		new ModelAlias("custom/entities/raiders/lasso_raider/", "lasso_bandit"),
		new ModelAlias("custom/entities/raiders/pyro_raider/", "pyro_bandit"),
		new ModelAlias("custom/entities/scarab/", "scarab_army"),
		new ModelAlias("custom/entities/sporent/", "toxic_sporent"),
		new ModelAlias("custom/entities/boulder/", "strata_boulder"),
		new ModelAlias("custom/entities/bugs/dragon_fly", "dragonfly")
	);
	private static volatile Map<String, String> englishNames = Map.of();
	private static final Map<String, String> CHINESE_NAMES = loadChineseNames();
	private static final Variants VARIANTS = loadVariants();
	private static final Map<String, String> CHINESE_TO_SPECIES = reverseNames(CHINESE_NAMES);
	private static volatile Map<String, String> englishToSpecies = Map.of();
	private static volatile SpeciesRanges paperSpecies = SpeciesRanges.EMPTY;
	private static volatile SpeciesRanges fireworkSpecies = SpeciesRanges.EMPTY;
	private static final String HORSE_MODEL = "custom/generated/pet_horse/";
	private static final Identifier FIREWORK_MODEL = Identifier.withDefaultNamespace("firework_star");
	private static volatile Int2ObjectOpenHashMap<String> horseParts = new Int2ObjectOpenHashMap<>();
	private static final Cache<Integer, CacheEntry> CACHE = CacheBuilder.newBuilder()
		.maximumSize(512).expireAfterWrite(500, java.util.concurrent.TimeUnit.MILLISECONDS).build();

	private record CacheEntry(Entity entity, String species) {
	}

	private record ModelAlias(String prefix, String species) {
	}

	// Keep model-only species out of the vanilla entity and player-name reverse index.
	private record Variant(String english, String chinese) {}
	private record Variants(Map<String, Variant> names, Map<String, String> models) {}

	private static Variants loadVariants() {
		try (var in = JadeEntityNames.class.getResourceAsStream("/assets/orqol/jade_entity_variants.json");
				var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
			Map<String, Variant> names = new HashMap<>();
			Map<String, String> models = new HashMap<>();
			for (var entry : JsonParser.parseReader(reader).getAsJsonObject().entrySet()) {
				var value = entry.getValue().getAsJsonObject();
				String id = entry.getKey();
				names.put(id, new Variant(value.get("en").getAsString(), value.get("zh").getAsString()));
				for (var path : value.getAsJsonArray("models")) {
					String model = "custom/" + path.getAsString();
					if (models.putIfAbsent(model, id) != null) throw new IllegalArgumentException(model);
				}
			}
			return new Variants(Map.copyOf(names), Map.copyOf(models));
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL][jade] Cannot read additional creature models", e);
			return new Variants(Map.of(), Map.of());
		}
	}

	private JadeEntityNames() {
	}

	/** Called from the existing client-resource reload listener. */
	public static synchronized void reload(ResourceManager manager) {
		com.orqol.render.CityTrain.reload(null);
		try {
			Map<String, String> names = readEntityNames(manager);
			List<String> ids = new ArrayList<>(names.keySet());
			ids.sort((a, b) -> {
				int byLength = Integer.compare(b.length(), a.length());
				return byLength != 0 ? byLength : a.compareTo(b);
			});
			NavigableMap<Integer, String> paper = readSpeciesThresholds(manager, "paper", ids);
			NavigableMap<Integer, String> firework = readSpeciesThresholds(manager, "firework_star", ids);
			englishNames = Map.copyOf(names);
			englishToSpecies = reverseNames(names);
			paperSpecies = new SpeciesRanges(paper);
			fireworkSpecies = new SpeciesRanges(firework);
			CACHE.invalidateAll();
			OrQol.LOGGER.info("[ORQoL][jade] entity names: {} species, {} paper / {} firework thresholds",
				englishNames.size(), countNamedThresholds(paper), countNamedThresholds(firework));
		} catch (Throwable t) {
			englishNames = Map.of();
			horseParts = new Int2ObjectOpenHashMap<>();
			paperSpecies = SpeciesRanges.EMPTY;
			fireworkSpecies = SpeciesRanges.EMPTY;
			CACHE.invalidateAll();
			englishToSpecies = Map.of();
			OrQol.LOGGER.warn("[ORQoL][jade] failed to build entity names", t);
		}
	}

	/** The species id (matching entity.originrealms.*), or null when the target is not a known mob. */
	public static String resolve(Entity entity) {
		if (entity == null || entity instanceof net.minecraft.world.entity.player.Player) {
			return null;
		}
		// Some of the remaining custom creatures are not built from item models. When they
		// already carry a correct English/Chinese OR name, translate that name instead of
		// leaving Mistral/Poacher/Dynamite untranslated.
		String visibleName = entity.getDisplayName().getString();
		if (visibleName != null && !visibleName.isBlank()) {
			String byEnglish = englishToSpecies.get(visibleName.toLowerCase(Locale.ROOT));
			if (byEnglish != null) {
				return byEnglish;
			}
			String byChinese = CHINESE_TO_SPECIES.get(visibleName);
			if (byChinese != null) {
				return byChinese;
			}
		}
		if (entity.getCustomName() != null) {
			return null;
		}
		if (entity instanceof Display.ItemDisplay display) {
			String direct = speciesFromStack(display.getSlot(0).get());
			if (direct != null) {
				return direct;
			}
			// A recognised furniture display must stay furniture; only fall back to its
			// sibling display parts when the stack is not furniture at all (some lower body
			// parts are otherwise unnamed firework_star displays).
			if (JadeFurnitureNames.nameFromDisplay(display) != null) {
				return null;
			}
			return speciesFromProxy(entity);
		}
		if (entity instanceof ArmorStand stand) {
			// Some small creatures (Moth at CMD 2066) are an invisible armor stand whose
			// equipment item carries the custom_model_data for the creature body.
			Set<String> found = new LinkedHashSet<>();
			for (EquipmentSlot slot : EquipmentSlot.values()) {
				String id = speciesFromStack(stand.getItemBySlot(slot));
				if (id != null) {
					found.add(id);
				}
			}
			if (found.size() == 1) {
				return found.iterator().next();
			}
			if (!found.isEmpty()) {
				return null;
			}
			return null;
		}
		if (entity instanceof ItemFrame frame) {
			// Some invisible display anchors put the CMD on an item_frame instead of an
			// item_display; its held stack is still the same species table lookup.
			return speciesFromStack(frame.getItem());
		}
		if (!(entity instanceof Interaction) && !(entity instanceof Slime)) {
			return null;
		}
		return speciesFromProxy(entity);
	}

	/**
	 * Resolve a hitbox or unrecognised display part by its surrounding display parts. The
	 * carousel/slime lower hitboxes and some lower body parts do not carry the species CMD
	 * themselves, while their sibling displays do.
	 */
	private static String speciesFromProxy(Entity entity) {
		// Prefer the client-side attachment tree: a slime/anchor root can carry the interaction
		// hitbox and all body displays as passengers. Spatial lookup is only the fallback for
		// layouts which are not linked by vanilla vehicle/passenger data.
		List<Display.ItemDisplay> tree = displaysInTree(entity);
		String treeResult = speciesFromDisplays(tree);
		if (treeResult != null) {
			return treeResult;
		}
		if (entity.level() != null) {
			AABB box = entity.getBoundingBox().inflate(1.5, 1.5, 1.5);
			var displays = entity.level().getEntitiesOfClass(Display.ItemDisplay.class, box,
				display -> display != entity);
			String nearby = speciesFromDisplays(displays);
			if (nearby == null && entity instanceof Interaction interaction && !entity.hasCustomName()) {
				// A furniture lookup follows a species miss. Reuse this exact spatial query.
				JadeFurnitureNames.rememberInteraction(interaction, tree.isEmpty() ? displays : tree);
			}
			return nearby;
		}
		return null;
	}

	private static String speciesFromDisplays(List<Display.ItemDisplay> displays) {
		String species = null;
		int parts = 0;
		for (Display.ItemDisplay display : displays) {
			String id = speciesFromStack(display.getSlot(0).get());
			if (id != null) {
				// The mounted Marauder includes both horse and rider models.
				if (id.equals("horsed_bandit_rider")) id = "bandit_rider";
				if (species != null && !species.equals(id)) return null;
				species = id;
				parts++;
			}
		}
		if (parts < MIN_PARTS_FOR_PROXY) {
			return null;
		}
		return species;
	}

	/**
	 * Short-lived cache for Jade's per-tick ignore-list check. Furniture uses many interaction
	 * boxes; without it every such box would trigger a nearby-display scan every tick.
	 */
	public static String resolveCached(Entity entity) {
		if (entity == null || entity.isRemoved() || entity instanceof net.minecraft.world.entity.player.Player) return null;
		int id = entity.getId();
		CacheEntry cached = CACHE.getIfPresent(id);
		if (cached != null && cached.entity() == entity) {
			return cached.species();
		}
		String species = resolve(entity);
		CACHE.put(id, new CacheEntry(entity, species));
		return species;
	}

	public static void clearTargets() {
		CACHE.invalidateAll();
		JadeFurnitureNames.clearTargets();
	}

	public static String displayName(String species) {
		return displayName(species, Lang.translationOn());
	}

	static String displayName(String species, boolean useChinese) {
		Variant variant = VARIANTS.names.get(species);
		if (variant != null) return useChinese ? variant.chinese : variant.english;
		String english = englishNames.getOrDefault(species, species);
		if (!useChinese) {
			return english;
		}
		String chinese = CHINESE_NAMES.get(species);
		if (chinese != null && !chinese.isBlank()) {
			return chinese;
		}
		String translated = Lang.translateText(english);
		return translated == null || translated.isBlank() ? english : translated;
	}

	/** Exact world part only. The menu preview can also be a firework star. */
	public static String petHorsePart(ItemStack stack) {
		if (!stack.is(Items.FIREWORK_STAR)) return null;
		var data = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		Float cmd = data == null ? null : data.getFloat(0);
		if (cmd == null || cmd != cmd.intValue()) return null;
		String part = horseParts.get(cmd.intValue());
		return part != null && FIREWORK_MODEL.equals(stack.get(DataComponents.ITEM_MODEL)) ? part : null;
	}

	public static String speciesFromStack(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		SpeciesRanges table;
		if (stack.is(Items.PAPER)) {
			table = paperSpecies;
		} else if (stack.is(Items.FIREWORK_STAR)) {
			table = fireworkSpecies;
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
		return table.lookup(Math.round(value));
	}

	/** Immutable range_dispatch snapshot. Empty entries end a species range. */
	static final class SpeciesRanges {
		static final SpeciesRanges EMPTY = new SpeciesRanges(new TreeMap<>());
		private final int[] starts;
		private final String[] names;

		SpeciesRanges(NavigableMap<Integer, String> sorted) {
			int[] keys = new int[sorted.size()];
			String[] values = new String[sorted.size()];
			int count = 0;
			String previous = "";
			for (var entry : sorted.entrySet()) {
				if (entry.getValue().equals(previous)) continue;
				previous = entry.getValue();
				keys[count] = entry.getKey();
				values[count++] = previous.isEmpty() ? null : previous;
			}
			starts = Arrays.copyOf(keys, count);
			names = Arrays.copyOf(values, count);
		}

		String lookup(int model) {
			int pos = Arrays.binarySearch(starts, model);
			if (pos < 0) pos = -pos - 2;
			return pos < 0 ? null : names[pos];
		}
	}

	static String speciesForModel(String model, List<String> ids) {
		String lower = model.toLowerCase(Locale.ROOT);
		for (ModelAlias alias : MODEL_ALIASES) {
			if (lower.startsWith(alias.prefix())) {
				return alias.species();
			}
		}
		// Only creature-part model trees are allowed. Furniture, paintings, UI icons and
		// cosmetics often contain the same species word (crab, turkey, sniffer, ...).
		if (!lower.startsWith("custom/entities/") && !lower.startsWith("custom/generated/")) {
			return null;
		}
		// Only at resource reload. Prefer exact paths and explicit directory / part
		// prefixes. Per-frame resolution still uses the immutable SpeciesRanges.
		String variant = VARIANTS.models.get(lower);
		if (variant != null) return variant;
		for (int i = lower.length() - 1; i > 14; i--) {
			char c = lower.charAt(i);
			if (c != '/' && c != '_') continue;
			variant = VARIANTS.models.get(lower.substring(0, i + 1));
			if (variant != null) return variant;
		}
		for (String id : ids) {
			if (containsToken(lower, id)) {
				return id;
			}
		}
		return null;
	}

	static NavigableMap<Integer, String> speciesThresholds(JsonObject root, List<String> ids) {
		NavigableMap<Integer, String> found = new TreeMap<>();
		Set<Integer> ambiguous = new HashSet<>();
		collectThresholds(root, ids, found, ambiguous);
		for (Integer threshold : ambiguous) {
			found.remove(threshold);
		}
		return found;
	}

	private static Map<String, String> loadChineseNames() {
		try (InputStream in = JadeEntityNames.class.getResourceAsStream(
				"/assets/orqol/jade_entity_names_zh.json")) {
			if (in == null) {
				return Map.of();
			}
			JsonElement root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			if (!root.isJsonObject()) {
				return Map.of();
			}
			Map<String, String> found = new HashMap<>();
			for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
				if (entry.getValue().isJsonPrimitive()
						&& entry.getValue().getAsJsonPrimitive().isString()) {
					found.put(entry.getKey(), entry.getValue().getAsString());
				}
			}
			return Map.copyOf(found);
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL][jade] failed to read Chinese entity names", t);
			return Map.of();
		}
	}

	private static Map<String, String> reverseNames(Map<String, String> names) {
		Map<String, String> reversed = new HashMap<>();
		for (Map.Entry<String, String> entry : names.entrySet()) {
			if (entry.getValue() != null) {
				reversed.putIfAbsent(entry.getValue().toLowerCase(Locale.ROOT), entry.getKey());
				if (entry.getValue().contains(" ")) {
					reversed.putIfAbsent(entry.getValue(), entry.getKey());
				}
			}
		}
		return Map.copyOf(reversed);
	}

	private static void collectThresholds(JsonElement value, List<String> ids,
			NavigableMap<Integer, String> found, Set<Integer> ambiguous) {
		if (value == null) {
			return;
		}
		if (value.isJsonArray()) {
			for (JsonElement child : value.getAsJsonArray()) {
				collectThresholds(child, ids, found, ambiguous);
			}
			return;
		}
		if (!value.isJsonObject()) {
			return;
		}
		JsonObject object = value.getAsJsonObject();
		JsonElement threshold = object.get("threshold");
		JsonElement model = object.get("model");
		if (threshold != null && threshold.isJsonPrimitive() && threshold.getAsJsonPrimitive().isNumber()
				&& model != null && model.isJsonObject()) {
			JsonElement modelId = model.getAsJsonObject().get("model");
			if (modelId != null && modelId.isJsonPrimitive() && modelId.getAsJsonPrimitive().isString()) {
				String species = speciesForModel(modelId.getAsString(), ids);
				if (species != null) {
					int key = Math.round(threshold.getAsFloat());
					String previous = found.putIfAbsent(key, species);
					if (previous != null && !previous.equals(species)) {
						ambiguous.add(key);
					}
				}
			}
		}
		for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
			collectThresholds(entry.getValue(), ids, found, ambiguous);
		}
	}

	private static boolean containsToken(String text, String token) {
		int from = 0;
		while (true) {
			int at = text.indexOf(token, from);
			if (at < 0) {
				return false;
			}
			boolean left = at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1));
			int end = at + token.length();
			boolean right = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
			if (left && right) {
				return true;
			}
			from = at + 1;
		}
	}

	static List<Display.ItemDisplay> displaysInTree(Entity target) {
		if (!(target instanceof Display.ItemDisplay) && !target.isPassenger() && !target.isVehicle()) return List.of();
		List<Display.ItemDisplay> found = new ArrayList<>();
		Entity root = target.getRootVehicle();
		for (Entity entity : root.getPassengersAndSelf().toList()) {
			if (entity instanceof Display.ItemDisplay display) {
				found.add(display);
			}
		}
		return found;
	}

	private static Map<String, String> readEntityNames(ResourceManager manager) throws Exception {
		Map<String, String> names = new HashMap<>();
		// Do not use listResources here: another higher-priority resource pack (for example
		// Enchantment Outlines) can ship a partial assets/minecraft/lang/en_us.json and hide the
		// server pack's 61 entity.originrealms.* names. Merge every resource layer instead.
		Map<Identifier, List<Resource>> files = manager.listResourceStacks("lang", id ->
			"minecraft".equals(id.getNamespace()) && id.getPath().endsWith("/en_us.json"));
		for (List<Resource> stack : files.values()) {
			for (Resource resource : stack) {
				try (Reader reader = resource.openAsReader()) {
					JsonElement root = JsonParser.parseReader(reader);
					if (!root.isJsonObject()) {
						continue;
					}
					for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
						if (entry.getKey().startsWith("entity.originrealms.")
								&& entry.getValue().isJsonPrimitive()
								&& entry.getValue().getAsJsonPrimitive().isString()) {
							names.putIfAbsent(entry.getKey().substring("entity.originrealms.".length()),
								entry.getValue().getAsString());
						}
					}
				}
			}
		}
		return names;
	}

	private static NavigableMap<Integer, String> readSpeciesThresholds(ResourceManager manager,
			String item, List<String> ids) throws Exception {
		NavigableMap<Integer, String> found = new TreeMap<>();
		Set<Integer> allThresholds = new HashSet<>();
		var horses = "firework_star".equals(item) ? new Int2ObjectOpenHashMap<String>() : null;
		var file = manager.getResource(Identifier.fromNamespaceAndPath("minecraft", "items/" + item + ".json"));
		if (file.isPresent()) {
			try (Reader reader = file.get().openAsReader()) {
				JsonElement root = JsonParser.parseReader(reader);
				JsonObject object = root.isJsonObject() ? root.getAsJsonObject() : null;
				if (horses != null) com.orqol.render.CityTrain.reload(object);
				found.putAll(speciesThresholds(object, ids));
				collectThresholdKeys(object, allThresholds, horses);
			}
		}
		if (horses != null) horseParts = horses;
		// The item model range_dispatch uses floorEntry over *all* thresholds. Filling the gaps
		// prevents a furniture/cosmetic CMD from inheriting the previous species threshold.
		for (int threshold : allThresholds) {
			found.putIfAbsent(threshold, "");
		}
		return found;
	}

	private static void collectThresholdKeys(JsonElement value, Set<Integer> found,
			Int2ObjectOpenHashMap<String> horses) {
		if (value == null) {
			return;
		}
		if (value.isJsonArray()) {
			for (JsonElement child : value.getAsJsonArray()) {
				collectThresholdKeys(child, found, horses);
			}
			return;
		}
		if (!value.isJsonObject()) {
			return;
		}
		JsonObject object = value.getAsJsonObject();
		JsonElement threshold = object.get("threshold");
		if (threshold != null && threshold.isJsonPrimitive() && threshold.getAsJsonPrimitive().isNumber()) {
			int key = Math.round(threshold.getAsFloat());
			boolean first = found.add(key);
			// Reuse the parsed item tree. Keep this separate from the compressed species ranges.
			if (horses != null && !first) horses.remove(key);
			if (horses != null && first && object.has("model") && object.get("model").isJsonObject()) {
				var id = object.getAsJsonObject("model").get("model");
				if (id != null && id.isJsonPrimitive() && id.getAsString().startsWith(HORSE_MODEL)) {
					horses.put(key, id.getAsString().substring(HORSE_MODEL.length()));
				}
			}
		}
		for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
			collectThresholdKeys(entry.getValue(), found, horses);
		}
	}

	private static int countNamedThresholds(NavigableMap<Integer, String> table) {
		int count = 0;
		for (String value : table.values()) {
			if (value != null && !value.isEmpty()) {
				count++;
			}
		}
		return count;
	}
}
