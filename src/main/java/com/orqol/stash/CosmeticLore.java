package com.orqol.stash;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.config.OrqolConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Last observed server state. Missing entries are unknown, including after a partial scan. */
final class CosmeticLore {
	private static final Map<String, Boolean> known = new HashMap<>();
	private static UUID owner;
	private static boolean dirty;

	private CosmeticLore() {}

	// Keep the rarity badge: the Punk and Music versions of Electric Guitar share a name.
	static String key(String name) {
		String text = name.strip();
		if (text.length() < 2 || text.charAt(0) < '\uA472' || text.charAt(0) > '\uA478') return "";
		return text.toLowerCase(Locale.ROOT);
	}

	static String lore(ItemStack stack) {
		var lore = stack.get(DataComponents.LORE);
		if (lore == null) return "";
		StringBuilder text = new StringBuilder();
		for (Component line : lore.lines()) text.append(line.getString().strip()).append('\n');
		return text.toString();
	}

	static Boolean wardrobeState(String text) {
		if (!text.contains("Right-Click to Preview")) return null;
		boolean owned = text.contains("Left-Click to Equip") || text.contains("Left-Click to Unequip");
		// "(Locked)" on an individual variant does not lock the base cosmetic.
		boolean locked = text.indexOf('\uA464') >= 0;
		return owned == locked ? null : Boolean.valueOf(owned);
	}

	static boolean isCosmetic(String text, String id) {
		if (text.contains("Redeem this cosmetic") || text.contains("Left-Click to View Cosmetic")
				|| text.contains("Right-Click to Preview Cosmetic") || text.contains("You have this cosmetic")) return true;
		return text.contains("Redeem this instrument") && id != null && id.endsWith("_token")
			&& !id.endsWith("_gesture_token");
	}

	static Component line(ItemStack stack) {
		if (stack.isEmpty() || !StashGate.active(OrqolConfig.get().cosmeticLore)) return null;
		String key = key(TooltipSupport.rawItemName(stack));
		if (key.isEmpty()) return null;
		var player = Minecraft.getInstance().player;
		if (player == null) return null;
		String text = lore(stack);
		if (WardrobeSync.onList()) {
			Boolean state = wardrobeState(text);
			if (state != null) return TooltipSupport.ownership(state);
		}
		String id = CustomBlockItemPredictor.polymerId(stack);
		Boolean cached = player.getUUID().equals(owner) ? known.get(key) : null;
		if (!isCosmetic(text, id)) {
			// Crate previews can lack the redemption instructions. Only match confirmed entries.
			if (cached == null || id != null || text.contains("Click to") || GestureLore.isGestureToken(stack)
					|| (!text.contains("Exclusive") && text.indexOf('\uA45E') < 0)) return null;
		}
		if (text.contains("You have this cosmetic")) return TooltipSupport.ownership(true);
		return TooltipSupport.ownership(cached);
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("orqol-cosmetics").resolve(owner + ".json");
	}

	static void select(UUID uuid) {
		if (uuid.equals(owner)) return;
		reset();
		owner = uuid;
		try {
			if (!Files.isRegularFile(file())) return;
			var data = JsonParser.parseString(Files.readString(file())).getAsJsonObject();
			for (var entry : data.entrySet()) {
				var value = entry.getValue();
				if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
					known.put(entry.getKey(), value.getAsBoolean());
				}
			}
		} catch (IOException | RuntimeException e) {
			OrQol.LOGGER.warn("[ORQoL] 无法读取饰品记录", e);
		}
	}

	static void update(Map<String, Boolean> entries, boolean complete) {
		if (complete) dirty |= known.keySet().retainAll(entries.keySet());
		entries.forEach((name, value) -> {
			if (!value.equals(known.put(name, value))) dirty = true;
		});
	}

	static void save() {
		if (!dirty || owner == null) return;
		try {
			Path path = file();
			Files.createDirectories(path.getParent());
			Path tmp = path.resolveSibling(owner + ".tmp");
			Files.writeString(tmp, new Gson().toJson(known));
			Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
			dirty = false;
		} catch (IOException | RuntimeException e) {
			OrQol.LOGGER.warn("[ORQoL] 无法保存饰品记录", e);
		}
	}

	static void reset() {
		save();
		known.clear();
		owner = null;
		dirty = false;
	}
}
