package com.orqol.stash;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.config.OrqolConfig;
import com.orqol.hud.RocketBootsData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;

/**
 * "Block Picker": middle-click an Origin Realms custom block / furniture piece and select the
 * matching custom item from the player's inventory.
 *
 * <p>The client cannot know which item produced a note-block state, so the CustomBlock NBT of
 * block items and the server resource pack's blockstate models are matched. The resource pack is
 * read at runtime; nothing from the OR Stash jar is shipped.
 */
public final class BlockPicker {
	private static final String ALIAS_RESOURCE = "/assets/orqol/stash/block_aliases.tsv";
	private static final Map<String, Set<String>> MODEL_ALIASES = loadAliases();
	private static volatile Map<BlockState, String> stateModels = Map.of();
	private static boolean logged;
	private static boolean failed;

	private BlockPicker() {
	}

	private static Map<String, Set<String>> loadAliases() {
		Map<String, Set<String>> result = new HashMap<>();
		var stream = BlockPicker.class.getResourceAsStream(ALIAS_RESOURCE);
		if (stream == null) {
			return Map.of();
		}
		try (BufferedReader reader = new BufferedReader(
			new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.isBlank() || line.startsWith("#")) {
					continue;
				}
				String[] parts = line.split("\t", 2);
				if (parts.length == 2 && !parts[0].isBlank() && !parts[1].isBlank()) {
					result.computeIfAbsent(normalizeModel(parts[0]), key -> new HashSet<>())
						.add(normalizeModel(parts[1]));
				}
			}
		} catch (Exception ignored) {
			return Map.of();
		}
		Map<String, Set<String>> frozen = new HashMap<>();
		for (Map.Entry<String, Set<String>> entry : result.entrySet()) {
			frozen.put(entry.getKey(), Set.copyOf(entry.getValue()));
		}
		return Map.copyOf(frozen);
	}

	/** Called on every client resource reload. */
	public static void reload(ResourceManager manager) {
		try {
			Map<BlockState, String> found = new HashMap<>();
			Map<Identifier, net.minecraft.server.packs.resources.Resource> files =
				manager.listResources("blockstates", id -> id.getPath().endsWith(".json"));
			for (Map.Entry<Identifier, net.minecraft.server.packs.resources.Resource> entry : files.entrySet()) {
				Identifier id = entry.getKey();
				Optional<Block> block = BuiltInRegistries.BLOCK.getOptional(id);
				if (block.isEmpty()) {
					continue;
				}
				try (Reader reader = entry.getValue().openAsReader()) {
					JsonElement parsed = JsonParser.parseReader(reader);
					if (!parsed.isJsonObject()) {
						continue;
					}
					JsonObject root = parsed.getAsJsonObject();
					if (root.has("variants") && root.get("variants").isJsonObject()) {
						parseVariants(block.get(), id, root.getAsJsonObject("variants"), found);
					}
					if (root.has("multipart") && root.get("multipart").isJsonArray()) {
						parseMultipart(block.get(), id, root.getAsJsonArray("multipart"), found);
					}
				} catch (Exception ignored) {
					// One malformed or incompatible blockstate file must not disable the feature.
				}
			}
			stateModels = Map.copyOf(found);
			if (!logged) {
				logged = true;
				OrQol.LOGGER.info("[ORQoL] block picker loaded {} custom block states", stateModels.size());
			}
		} catch (Throwable t) {
			failed = true;
			OrQol.LOGGER.warn("[ORQoL] block picker failed to read blockstates", t);
		}
	}

	private static void parseVariants(Block block, Identifier id, JsonObject variants,
			Map<BlockState, String> found) {
		for (Map.Entry<String, JsonElement> entry : variants.entrySet()) {
			String model = modelFrom(entry.getValue());
			if (model == null || !isCustomModel(model, id)) {
				continue;
			}
			Map<Property<?>, String> required = variantProperties(block, entry.getKey());
			if (required == null) {
				continue;
			}
			for (BlockState state : block.getStateDefinition().getPossibleStates()) {
				if (matches(state, required)) {
					found.put(state, normalizeModel(model));
				}
			}
		}
	}

	private static void parseMultipart(Block block, Identifier id, JsonArray parts,
			Map<BlockState, String> found) {
		for (JsonElement part : parts) {
			if (!part.isJsonObject()) {
				continue;
			}
			JsonObject element = part.getAsJsonObject();
			String model = modelFrom(element.get("apply"));
			if (model == null || !isCustomModel(model, id)) {
				continue;
			}
			Map<Property<?>, String> required = Map.of();
			if (element.has("when") && element.get("when").isJsonObject()) {
				// Multipart conditions that use arrays (OR) are skipped; the simple single-value
				// form covers the custom blocks that use multipart.
				Map<String, String> wanted = new LinkedHashMap<>();
				boolean simple = true;
				for (Map.Entry<String, JsonElement> condition : element.getAsJsonObject("when").entrySet()) {
					if (!condition.getValue().isJsonPrimitive()) {
						simple = false;
						break;
					}
					wanted.put(condition.getKey(), condition.getValue().getAsString());
				}
				if (!simple) {
					continue;
				}
				required = resolveProperties(block, wanted);
				if (required == null) {
					continue;
				}
			}
			for (BlockState state : block.getStateDefinition().getPossibleStates()) {
				if (matches(state, required)) {
					found.put(state, normalizeModel(model));
				}
			}
		}
	}

	private static Map<Property<?>, String> variantProperties(Block block, String variantKey) {
		Map<String, String> wanted = new LinkedHashMap<>();
		if (variantKey != null && !variantKey.isBlank()) {
			for (String pair : variantKey.split(",")) {
				String[] split = pair.split("=", 2);
				if (split.length == 2) {
					wanted.put(split[0].trim(), split[1].trim());
				}
			}
		}
		return resolveProperties(block, wanted);
	}

	private static Map<Property<?>, String> resolveProperties(Block block, Map<String, String> wanted) {
		Map<Property<?>, String> required = new LinkedHashMap<>();
		for (Map.Entry<String, String> entry : wanted.entrySet()) {
			Property<?> property = block.getStateDefinition().getProperty(entry.getKey());
			if (property == null) {
				return null;
			}
			required.put(property, entry.getValue());
		}
		return required;
	}

	private static boolean matches(BlockState state, Map<Property<?>, String> required) {
		for (Map.Entry<Property<?>, String> entry : required.entrySet()) {
			Object value = state.getValue(entry.getKey());
			if (value == null || !value.toString().equalsIgnoreCase(entry.getValue())) {
				return false;
			}
		}
		return true;
	}

	private static String modelFrom(JsonElement element) {
		if (element == null) {
			return null;
		}
		try {
			JsonElement model = element;
			if (model.isJsonArray()) {
				JsonArray array = model.getAsJsonArray();
				if (array.isEmpty()) {
					return null;
				}
				model = array.get(0);
			}
			if (!model.isJsonObject()) {
				return null;
			}
			JsonElement value = model.getAsJsonObject().get("model");
			return value == null || !value.isJsonPrimitive() ? null : value.getAsString();
		} catch (Exception e) {
			return null;
		}
	}

	private static boolean isCustomModel(String model, Identifier file) {
		if (model.contains("custom/") || model.contains("originrealms")) {
			return true;
		}
		return file.getPath().contains("note_block") && model.endsWith("_ore");
	}

	static String normalizeModel(String model) {
		String value = model.replace("\"", "").trim();
		int slash = value.lastIndexOf('/');
		if (slash >= 0) {
			value = value.substring(slash + 1);
		}
		int colon = value.lastIndexOf(':');
		if (colon >= 0) {
			value = value.substring(colon + 1);
		}
		value = value.replaceAll("_\\d+$", "");
		return value.toLowerCase(Locale.ROOT);
	}

	private static List<String> itemCandidates(ItemStack stack) {
		List<String> candidates = new ArrayList<>(4);
		String polymer = CustomBlockItemPredictor.polymerId(stack);
		if (polymer != null) {
			candidates.add(polymer);
		}
		CompoundTag data = RocketBootsData.customData(stack);
		if (data != null) {
			String customBlock = data.getStringOr("CustomBlock", "");
			if (!customBlock.isEmpty()) {
				candidates.add(customBlock);
			}
			data.getCompound("PublicBukkitValues")
				.map(values -> values.getStringOr("xcore:item-block", ""))
				.filter(value -> !value.isEmpty())
				.ifPresent(candidates::add);
			String rooted = data.getStringOr("xcore:item-block", "");
			if (!rooted.isEmpty()) {
				candidates.add(rooted);
			}
		}
		String hover = TooltipSupport.rawItemName(stack);
		String name = hover.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_")
			.replaceAll("^_+|_+$", "");
		if (!name.isEmpty()) {
			candidates.add(name);
		}
		return candidates;
	}

	private static boolean matchesItem(ItemStack stack, String target) {
		if (stack == null || stack.isEmpty() || target == null || target.isEmpty()) {
			return false;
		}
		for (String candidate : itemCandidates(stack)) {
			if (candidate != null && matchesModelName(target, candidate)) {
				return true;
			}
		}
		return false;
	}

	/** Also accepts the model/item name changes listed in the bundled compatibility table. */
	static boolean matchesModelName(String target, String candidate) {
		String value = normalizeModel(candidate);
		return value.equals(target) || MODEL_ALIASES.getOrDefault(target, Set.of()).contains(value);
	}

	/**
	 * Called from {@code Minecraft#pickBlockOrEntity} HEAD.
	 *
	 * @return true if this handler took over the pick (the vanilla server packet is suppressed)
	 */
	public static boolean handlePick(Minecraft minecraft) {
		if (failed) {
			return false;
		}
		OrqolConfig config = OrqolConfig.get();
		if (!StashGate.active(config.blockPicker)) {
			return false;
		}
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		if (player == null || level == null || gameMode == null || !(minecraft.hitResult instanceof BlockHitResult hit)) {
			return false;
		}
		BlockState state = level.getBlockState(hit.getBlockPos());
		String target = stateModels.get(state);
		if (target == null) {
			return false;
		}
		Inventory inventory = player.getInventory();
		if (matchesItem(player.getOffhandItem(), target)) {
			player.connection.send(new ServerboundPlayerActionPacket(
				ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
				BlockPos.ZERO, Direction.DOWN));
			return true;
		}
		for (int slot = 0; slot < 9; slot++) {
			if (matchesItem(inventory.getItem(slot), target)) {
				inventory.setSelectedSlot(slot);
				player.connection.send(new ServerboundSetCarriedItemPacket(slot));
				return true;
			}
		}
		for (int slot = 9; slot < inventory.getContainerSize(); slot++) {
			if (!matchesItem(inventory.getItem(slot), target)) {
				continue;
			}
			if (!(player.containerMenu instanceof InventoryMenu menu)) {
				return false;
			}
			int hotbar = inventory.getSuitableHotbarSlot();
			gameMode.handleContainerInput(menu.containerId, slot, hotbar, ContainerInput.SWAP, player);
			inventory.setSelectedSlot(hotbar);
			player.connection.send(new ServerboundSetCarriedItemPacket(hotbar));
			return true;
		}
		return false;
	}
}
