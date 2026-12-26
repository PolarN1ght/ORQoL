package com.orqol.crafting;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Presentation only. Group membership never supplies an item, a recipe or a search identity. */
public final class BrowserGroups {
	public record Group(String id, String zh, String en) {}
	private record Position(Group group, int index) {}
	private static final Position OTHER = new Position(new Group("other", "其他物品", "Other Items"), Integer.MAX_VALUE);
	private static final Position TOKEN = new Position(new Group("token", "饰品币", "Tokens"), Integer.MAX_VALUE - 1);
	private final Map<String, Position> positions = new HashMap<>();
	private final Map<String, Position> tails = new HashMap<>();

	/** Each # header contains the key and two labels. The following IDs are in display order.
	 * Keep this independent of the generated carrier/model table so icon updates never move items. */
	public static BrowserGroups load() throws IOException {
		var result = new BrowserGroups();
		var input = BrowserGroups.class.getResourceAsStream("/assets/orqol/rei_groups.txt");
		if (input == null) throw new IOException("Missing rei_groups.txt");
		try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
			Group group = null;
			int index = 0;
			for (String line; (line = reader.readLine()) != null;) {
				if (line.isBlank()) continue;
				if (line.startsWith("#")) {
					String[] labels = line.substring(1).split("\t");
					if (labels.length != 3 || result.tails.containsKey(labels[0]))
						throw new IOException("Invalid REI group: " + line);
					group = new Group(labels[0], labels[1], labels[2]);
				} else {
					if (group == null) throw new IOException("REI item without a group");
					for (String id : line.strip().split("\\s+")) {
						if (result.positions.put("originrealms:" + id, new Position(group, index++)) != null)
							throw new IOException("Duplicate REI item: " + id);
					}
				}
				// Reserve space after each group for items only known to the current server.
				result.tails.put(group.id(), new Position(group, index++));
			}
		}
		return result;
	}

	Set<String> listedKeys() { return Collections.unmodifiableSet(positions.keySet()); }

	public Group group(String key) { return position(key).group(); }

	public static String itemId(String key) { return BrowserCatalog.id(key); }

	public List<String> orderedKeys(Set<String> keys) {
		List<String> result = new ArrayList<>(keys);
		result.sort(Comparator.<String>comparingInt(k -> position(k).index()).thenComparing(Comparator.naturalOrder()));
		return result;
	}

	private Position position(String key) {
		key = BrowserCatalog.id(key);
		Position known = positions.get(key);
		if (known != null) return known;
		if (!key.startsWith("originrealms:")) return OTHER;
		return tails.getOrDefault(infer(key.substring("originrealms:".length())), key.endsWith("_token") ? TOKEN : OTHER);
	}

	// Unknown items are not classified by their vanilla carrier (often just paper).
	private static String infer(String id) {
		if (id.endsWith("_pet_skin_token")) return "pet";
		if (id.endsWith("_skin_token")) return "skin";
		if (id.endsWith("_finish_token")) return "finish";
		if (id.endsWith("_balloon_token")) return "balloon";
		if (id.endsWith("_gesture_token")) return "gesture";
		if (id.endsWith("_token")) {
			if (ends(id, "_hat_token", "_hair_token", "_helmet_token", "_crown_token")) return "hat";
			if (ends(id, "_wings_token", "_backpack_token", "_cloak_token")) return "back";
			return "token";
		}
		if (id.startsWith("music_sheet_")) return "sheet";
		if (id.startsWith("book_of_") || id.startsWith("enchanted_book_")) return "enchant";
		if (id.startsWith("bewitched_") || id.endsWith("_potion")) return "potion";
		if (id.endsWith("_plushie")) return "plush";
		if (id.endsWith("_sled")) return "sled";
		if (ends(id, "_chair", "_table", "_bench", "_sofa", "_wardrobe", "_lamp", "_rug", "_stool")) return "furniture";
		if (ends(id, "_pickaxe", "_axe", "_shovel", "_hoe", "_sword", "_spear", "_bow", "_shield",
				"_helmet", "_chestplate", "_leggings", "_boots")) return "tools";
		if (ends(id, "_wool", "_shingles", "_concrete_bricks", "_fungal_planks")) return "color";
		if (ends(id, "_log", "_planks", "_beam", "_wood")) return "wood";
		if (ends(id, "_leaves", "_flower", "_sapling")) return "plants";
		if (ends(id, "_ore", "_crystal_block", "_crystal_bricks")) return "ore";
		if (ends(id, "_bricks", "_pillar", "_slab", "_stairs", "_stone", "_tiles")) return "stone";
		if (id.endsWith("_lantern")) return "light";
		if (id.endsWith("_seeds")) return "farm";
		if (ends(id, "_fish_bucket", "_crab_bucket", "_trout_bucket")) return "fish";
		if (ends(id, "_crate", "_crate_key")) return "crate";
		if (ends(id, "_shard", "_ingot", "_dust")) return "material";
		return "other";
	}

	private static boolean ends(String id, String... suffixes) {
		for (String suffix : suffixes) if (id.endsWith(suffix)) return true;
		return false;
	}
}
