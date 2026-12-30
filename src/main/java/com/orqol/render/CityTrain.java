package com.orqol.render;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.orqol.net.OrState;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.Items;

/** The eight moving displays above Origin Isles use four models on the star's first layer. */
public final class CityTrain {
	private static final Identifier STAR = Identifier.withDefaultNamespace("firework_star");
	private static volatile int[] parts = {};

	private CityTrain() {}

	// Reuse the parsed item definition on reload. Never inherit a previous pack's numbers.
	public static void reload(JsonObject definition) {
		parts = new int[0];
		if (definition == null) return;
		try {
			var root = definition.getAsJsonObject("model");
			if (root == null) return;
			if (id(root.get("type")).equals("composite")) {
				root = root.getAsJsonArray("models").get(0).getAsJsonObject();
			}
			if (!id(root.get("type")).equals("range_dispatch")
					|| !id(root.get("property")).equals("custom_model_data")
					|| (root.has("index") && root.get("index").getAsFloat() != 0)
					|| (root.has("scale") && root.get("scale").getAsFloat() != 1)) return;
			var seen = new IntOpenHashSet();
			var matches = new IntOpenHashSet();
			for (var element : root.getAsJsonArray("entries")) {
				var entry = element.getAsJsonObject();
				float value = entry.get("threshold").getAsFloat();
				int key = (int) value;
				if (key != value) continue;
				if (!seen.add(key)) {
					matches.remove(key);
					continue;
				}
				var model = entry.getAsJsonObject("model");
				if (!id(model.get("type")).equals("model")) continue;
				switch (id(model.get("model"))) {
					case "custom/entities/magic_train/magic_train_front",
						"custom/entities/magic_train/magic_train_middle",
						"custom/entities/magic_train/magic_train_middle_alt",
						"custom/entities/magic_train/magic_train_end" -> matches.add(key);
				}
			}
			parts = matches.toIntArray();
		} catch (RuntimeException ignored) {
			// Unknown pack shape. Leave normal culling and the independent species index alone.
		}
	}

	private static String id(JsonElement element) {
		if (element == null || !element.isJsonPrimitive()) return "";
		String name = element.getAsString();
		return name.startsWith("minecraft:") ? name.substring(10) : name;
	}

	static boolean matches(Float value) {
		if (value == null || !Float.isFinite(value) || value != value.intValue()) return false;
		for (int part : parts) if (part == value.intValue()) return true;
		return false;
	}

	public static boolean isPart(Display.ItemDisplay display) {
		var item = display.itemRenderState();
		if (item == null || item.itemTransform() != ItemDisplayContext.HEAD || display.affectedByCulling()) return false;
		var stack = item.itemStack();
		if (!stack.is(Items.FIREWORK_STAR)) return false;
		var data = stack.get(DataComponents.CUSTOM_MODEL_DATA);
		return data != null && matches(data.getFloat(0)) && STAR.equals(stack.get(DataComponents.ITEM_MODEL))
			&& OrState.inOriginIsles();
	}
}
