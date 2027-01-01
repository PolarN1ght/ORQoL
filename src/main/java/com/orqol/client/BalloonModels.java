package com.orqol.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.orqol.OrQol;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;

/** Index the actual pack's balloon envelopes. The suspended crate survives the shot. */
public final class BalloonModels {
	private static final String PREFIX = "custom/entities/balloons/balloon_";
	private static volatile Int2ObjectOpenHashMap<String> paper = new Int2ObjectOpenHashMap<>();
	private static volatile Int2ObjectOpenHashMap<String> star = new Int2ObjectOpenHashMap<>();

	private BalloonModels() {}

	public static void clear() {
		paper = new Int2ObjectOpenHashMap<>();
		star = new Int2ObjectOpenHashMap<>();
	}

	private static String id(JsonElement value) {
		if (value == null || !value.isJsonPrimitive()) return "";
		String name = value.getAsString();
		return name.startsWith("minecraft:") ? name.substring(10) : name;
	}

	static String crate(String model) {
		if (!model.startsWith(PREFIX)) return null;
		return switch (model.substring(PREFIX.length())) {
			case "1", "large", "valentine", "patrick" -> "Balloon Crate";
			case "christmas", "christmas_small", "christmas_large" -> "Christmas Balloon Crate";
			case "halloween" -> "Halloween Balloon Crate";
			case "lunar", "lunar_small", "lunar_large" -> "Lunar Balloon Crate";
			case "spring", "spring_small", "spring_large" -> "Spring Balloon Crate";
			case "summer", "summer_small", "summer_large" -> "Summer Balloon Crate";
			default -> null;
		};
	}

	// Called on the two already-parsed Jade item definitions. The star's second layer is a tint overlay.
	public static void reload(String item, JsonObject definition) {
		var matches = new Int2ObjectOpenHashMap<String>();
		try {
			if (definition != null) index(definition.getAsJsonObject("model"), matches);
		} catch (RuntimeException badPack) {
			matches.clear();
			OrQol.LOGGER.warn("[OR+] Cannot read balloon models for {}", item, badPack);
		}
		if ("paper".equals(item)) paper = matches;
		if ("firework_star".equals(item)) star = matches;
	}

	private static void index(JsonObject root, Int2ObjectOpenHashMap<String> matches) {
		if (root == null) return;
		if ("composite".equals(id(root.get("type"))))
			root = root.getAsJsonArray("models").get(0).getAsJsonObject();
		if (!"range_dispatch".equals(id(root.get("type"))) || !"custom_model_data".equals(id(root.get("property")))
				|| root.has("index") && root.get("index").getAsFloat() != 0
				|| root.has("scale") && root.get("scale").getAsFloat() != 1) return;
		var seen = new IntOpenHashSet();
		for (var element : root.getAsJsonArray("entries")) {
			var entry = element.getAsJsonObject();
			float value = entry.get("threshold").getAsFloat();
			int key = (int) value;
			if (value != key) continue;
			if (!seen.add(key)) {
				matches.remove(key);
				continue;
			}
			var model = entry.getAsJsonObject("model");
			if (!"model".equals(id(model.get("type")))) continue;
			String name = crate(id(model.get("model")));
			if (name != null) matches.put(key, name);
		}
	}

	static String lookup(String path, Float value) {
		if (value == null || !Float.isFinite(value) || value != value.intValue()) return null;
		return switch (path) {
			case "paper" -> paper.get(value.intValue());
			case "firework_star" -> star.get(value.intValue());
			default -> null;
		};
	}

	static String detect(ItemStack stack) {
		if (stack.isEmpty()) return null;
		var model = stack.get(DataComponents.ITEM_MODEL);
		if (model == null || !"minecraft".equals(model.getNamespace())) return null;
		String path = model.getPath();
		if (path.startsWith(PREFIX)) return crate(path);
		if (!"paper".equals(path) && !"firework_star".equals(path)) return null;
		var data = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		return data == null ? null : lookup(path, data.getFloat(0));
	}
}
