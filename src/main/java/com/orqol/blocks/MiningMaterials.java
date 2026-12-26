package com.orqol.blocks;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.compat.jade.JadeBlockNames;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Match the active pack at reload time. No changes to carrier tags, placement or server states. */
public final class MiningMaterials {
	private static final String CATALOG = "/assets/orqol/mining_materials.tsv";
	private record Index(Map<BlockState, BlockState> references, Map<BlockState, BlockState> ores) {}
	private static volatile Index index = new Index(Map.of(), Map.of());

	private MiningMaterials() {}

	public static BlockState reference(BlockState state) {
		return index.references().get(state);
	}

	/** Only note states whose actual model is a vanilla ore, not custom blocks
	 * that merely use the same mining hardness (e.g. ruby and diamond). */
	public static BlockState noteOre(BlockState state) {
		return index.ores().get(state);
	}

	public static Map<BlockState, BlockState> oreVariants(JsonObject variants,
			Map<String, BlockState> catalog) {
		Map<String, BlockState> ores = new HashMap<>();
		catalog.forEach((model, reference) -> {
			var key = BuiltInRegistries.BLOCK.getKey(reference.getBlock());
			if (model.endsWith("_ore") && model.equals("minecraft:block/" + key.getPath())
					&& key.getNamespace().equals("minecraft")) ores.put(model, reference);
		});
		return JadeBlockNames.miningVariants(Blocks.NOTE_BLOCK, variants, ores);
	}

	public static Map<String, BlockState> readCatalog() {
		Map<String, BlockState> models = new HashMap<>();
		try (var stream = MiningMaterials.class.getResourceAsStream(CATALOG)) {
			if (stream == null) throw new IllegalStateException(CATALOG);
			try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
				for (String line; (line = reader.readLine()) != null;) {
					if (line.isBlank() || line.startsWith("#")) continue;
					String[] fields = line.split("\t", -1);
					if (fields.length != 2) throw new IllegalArgumentException(line);
					var block = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(fields[1]));
					if (block == null || block == Blocks.AIR || models.put(fields[0], block.defaultBlockState()) != null)
						throw new IllegalArgumentException(line);
				}
			}
		} catch (Exception ex) {
			OrQol.LOGGER.warn("[ORQoL] invalid mining materials", ex);
			return Map.of();
		}
		return Map.copyOf(models);
	}

	public static void reload(ResourceManager manager) {
		Map<String, BlockState> models = readCatalog();
		Map<BlockState, BlockState> next = new HashMap<>();
		Map<BlockState, BlockState> ores = Map.of();
		for (String path : List.of("note_block", "petrified_oak_slab", "sculk_sensor",
				"waxed_cut_copper_stairs", "waxed_cut_copper_slab",
				"waxed_exposed_cut_copper_stairs", "waxed_exposed_cut_copper_slab",
				"waxed_weathered_cut_copper_stairs", "waxed_weathered_cut_copper_slab",
				"waxed_oxidized_cut_copper_stairs", "waxed_oxidized_cut_copper_slab")) {
			var carrier = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(path));
			if (carrier == null || carrier == Blocks.AIR) continue;
			try {
				var file = manager.getResource(Identifier.withDefaultNamespace("blockstates/" + path + ".json"));
				if (file.isEmpty()) continue;
				try (var reader = file.get().openAsReader()) {
					var variants = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("variants");
					if (variants == null) continue;
					next.putAll(JadeBlockNames.miningVariants(carrier, variants, models));
					if (carrier == Blocks.NOTE_BLOCK) ores = oreVariants(variants, models);
				}
			} catch (Exception ex) {
				OrQol.LOGGER.warn("[ORQoL] cannot read mining variants for {}", path, ex);
			}
		}
		index = new Index(Map.copyOf(next), Map.copyOf(ores));
		OrQol.LOGGER.info("[ORQoL] mining materials: {} models, {} matched states, {} ore notes", models.size(), next.size(), ores.size());
	}
}
