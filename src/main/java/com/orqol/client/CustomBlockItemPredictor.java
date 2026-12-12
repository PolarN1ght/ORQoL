package com.orqol.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.orqol.OrQol;
import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import com.orqol.hud.RocketBootsData;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Instant client-side preview for Origin Realms custom block items.
 *
 * <p>Those items are not real block items on the client: e.g. a Maple Log is a {@code minecraft:stick}
 * carrying a Polymer id ({@code originrealms:maple_log} in {@code $polymer:stack.id}). Only the server
 * knows which note block state that item places, so without help the block shows up a full round trip
 * after the click, and the player first sees a plain note block before the custom look arrives.
 *
 * <p>So the mapping is learned: after each right-click with such an item, the next custom note block
 * state that the server places nearby is recorded as "this polymer id looks like this state" in
 * {@code config/orqol-blockstates.json}. From the second placement on the block is put on the client
 * immediately with the learned state, and the server's own block update simply confirms it. A guess
 * that never gets confirmed is removed after a few seconds, so a refusal cannot leave a ghost block.
 */
public final class CustomBlockItemPredictor {
	private static final Logger LOGGER = LoggerFactory.getLogger("orqol");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	/** Block states shipped in the jar; the player's own file overrides them. */
	private static final String BUILTIN_STATES = "/assets/orqol/blockstates.json";
	private static final long LEARN_WINDOW_MS = 4000L;
	private static final long GUESS_TTL_MS = 3000L;

	/** Id endings of Polymer items that are tools, weapons or armour rather than block items. */
	private static final String[] TOOL_SUFFIXES = {
		"_axe", "_pickaxe", "_shovel", "_hoe", "_sword", "_bow", "_crossbow", "_trident", "_mace",
		"_dagger", "_spear", "_scythe", "_sickle", "_hammer", "_wrench", "_rod", "_staff", "_wand",
		"_helmet", "_chestplate", "_leggings", "_boots", "_shield", "_wings", "_cape", "_elytra"
	};

	/** One learned note block state, stored as plain values so the file stays readable. */
	public record NoteState(String instrument, int note, boolean powered) {
		public BlockState toState() {
			try {
				return Blocks.NOTE_BLOCK.defaultBlockState()
					.setValue(NoteBlock.INSTRUMENT, NoteBlockInstrument.valueOf(instrument))
					.setValue(NoteBlock.NOTE, note)
					.setValue(NoteBlock.POWERED, powered);
			} catch (IllegalArgumentException e) {
				return null;
			}
		}

		public static NoteState of(BlockState state) {
			return new NoteState(state.getValue(NoteBlock.INSTRUMENT).name(),
				state.getValue(NoteBlock.NOTE), state.getValue(NoteBlock.POWERED));
		}
	}

	private record Candidate(String itemKey, BlockPos target, double x, double z, long until) {
	}

	private record Guess(BlockState state, BlockState old, long until) {
	}

	private static final Map<String, NoteState> LEARNED = new LinkedHashMap<>();
	private static final Map<BlockPos, Candidate> CANDIDATES = new HashMap<>();
	private static final Map<BlockPos, Guess> GUESSES = new HashMap<>();
	private static boolean loaded;

	private CustomBlockItemPredictor() {
	}

	public static void bootstrap() {
		load();
	}

	/** Called right after a right-click interaction was sent; records what to learn and previews. */
	public static void onUseItem(Minecraft minecraft, InteractionHand hand, BlockHitResult hit,
			InteractionResult result) {
		if (!OrqolConfig.get().customBlockPredict || !OrqolGate.isOriginRealms()) {
			return;
		}
		// Something already handled this click locally - a chest, a workbench, an Origin Realms
		// workstation, a sign, a note block that plays a note. Nothing will be placed on the server,
		// and predicting a placement there is exactly the ghost block that appeared next to those
		// menus. A genuine custom-block placement leaves the click unanswered on the client (the item
		// is a Polymer stick), so it arrives here as PASS.
		if (!CustomBlockRules.resultAllowsPlacement(result)) {
			return;
		}
		ClientLevel level = minecraft.level;
		if (level == null || minecraft.player == null) {
			return;
		}
		// Only the main hand places custom blocks on the server. Vanilla also falls back to the off
		// hand when the main hand does nothing, which would make us preview a block the server never
		// places (visible as a ghost block while right-clicking with an empty main hand).
		if (hand != InteractionHand.MAIN_HAND) {
			return;
		}
		ItemStack stack = minecraft.player.getMainHandItem();
		String itemKey = polymerId(stack);
		if (itemKey == null || looksLikeTool(itemKey) || !isPlaceableProxy(stack)) {
			// Tools, weapons and armour are Polymer items too: right-clicking with one places nothing,
			// so previewing a block for them would show a ghost until the server corrects it.
			return;
		}
		BlockPos clicked = hit.getBlockPos();
		BlockState clickedState = level.getBlockState(clicked);
		// A click that opens a menu or uses a workstation places nothing; predicting there left a ghost
		// block next to the menu until it timed out, and it also taught the wrong state.
		boolean noteBlock = clickedState.getBlock() instanceof NoteBlock;
		java.util.Optional<OrqolBlockRegistry.CustomBlock> clickedCustom =
			noteBlock ? OrqolBlockRegistry.find(clickedState) : java.util.Optional.empty();
		if (!CustomBlockRules.canPredictPlacement(clickedState.hasBlockEntity(), noteBlock,
				clickedCustom.isPresent(),
				clickedCustom.map(OrqolBlockRegistry.CustomBlock::intractable).orElse(false),
				noteBlock && CustomBlockRules.isVanillaDefaultState(clickedState))) {
			return;
		}
		BlockPos target = clickedState.isAir()
			? clicked
			: clicked.relative(hit.getDirection());
		long now = System.currentTimeMillis();
		if (!level.getBlockState(target).canBeReplaced()) {
			return;
		}
		// The candidate has to be recorded even for an item whose state is still unknown: the
		// server's own block update at this exact position is what teaches us the state in the first
		// place. Registering it only for items that were already in the table is why self-learning
		// never worked - the table could only ever be corrected, never grown, so a block nobody had
		// recorded (a dried silt, say) stayed without an instant preview forever.
		CANDIDATES.put(target.immutable(),
			new Candidate(itemKey, target.immutable(), minecraft.player.getX(), minecraft.player.getZ(),
				now + LEARN_WINDOW_MS));

		NoteState known = LEARNED.get(itemKey);
		if (known == null) {
			// Nothing to preview yet; the update that follows will record the state.
			return;
		}
		BlockState state = known.toState();
		if (state == null) {
			return;
		}
		BlockState current = level.getBlockState(target);
		if (!state.getCollisionShape(level, target).isEmpty()
			&& minecraft.player.getBoundingBox().intersects(new AABB(target))) {
			// Vanilla refuses to place a block inside the player; previewing it made the player collide
			// with an invisible-to-the-server block (it looked like sinking for a moment).
			return;
		}
		GUESSES.put(target.immutable(), new Guess(state, current, now + GUESS_TTL_MS));
		level.setBlock(target, state, 3);
	}

	/** Called for every single block update the server sends. */
	public static void onServerBlockUpdate(BlockPos pos, BlockState incoming) {
		Guess guess = GUESSES.get(pos);
		if (guess != null && !incoming.isAir()) {
			GUESSES.remove(pos);
		}
		if (!(incoming.getBlock() instanceof NoteBlock)) {
			return;
		}
		long now = System.currentTimeMillis();
		Iterator<Map.Entry<BlockPos, Candidate>> iterator = CANDIDATES.entrySet().iterator();
		while (iterator.hasNext()) {
			Map.Entry<BlockPos, Candidate> entry = iterator.next();
			Candidate candidate = entry.getValue();
			if (now > candidate.until()) {
				iterator.remove();
				continue;
			}
			if (!entry.getKey().equals(pos)) {
				// Only the exact position that was clicked counts. Learning from any block update in the
				// area is how tools and armour ended up with "this item places a maple log" entries,
				// which then flashed a ghost block on every right-click.
				continue;
			}
			NoteState state = NoteState.of(incoming);
			NoteState previous = LEARNED.put(candidate.itemKey(), state);
			iterator.remove();
			if (!state.equals(previous)) {
				LOGGER.info("[ORQoL] learned {} -> instrument={} note={} powered={}", candidate.itemKey(),
					state.instrument(), state.note(), state.powered());
				save();
			}
		}
	}

	public static void tick(Minecraft minecraft) {
		long now = System.currentTimeMillis();
		CANDIDATES.values().removeIf(candidate -> now > candidate.until());
		if (GUESSES.isEmpty()) {
			return;
		}
		Iterator<Map.Entry<BlockPos, Guess>> iterator = GUESSES.entrySet().iterator();
		while (iterator.hasNext()) {
			Map.Entry<BlockPos, Guess> entry = iterator.next();
			Guess guess = entry.getValue();
			if (minecraft.level == null) {
				iterator.remove();
				continue;
			}
			if (!minecraft.level.getBlockState(entry.getKey()).equals(guess.state())) {
				iterator.remove();
				continue;
			}
			if (now > guess.until()) {
				minecraft.level.setBlock(entry.getKey(), guess.old(), 3);
				iterator.remove();
			}
		}
	}

	/** Polymer id of an Origin Realms custom item, or {@code null} for ordinary items. */
	public static String polymerId(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		CompoundTag data = RocketBootsData.customData(stack);
		if (data == null) {
			return null;
		}
		String id = data.getCompound("$polymer:stack").map(tag -> tag.getStringOr("id", "")).orElse("");
		return id.isEmpty() ? null : id;
	}

	/** Whether a Polymer id names a tool, weapon or armour piece (those never place blocks). */
	public static boolean looksLikeTool(String id) {
		if (id == null) {
			return false;
		}
		for (String suffix : TOOL_SUFFIXES) {
			if (id.endsWith(suffix)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the held stack behaves like a placeable block item. Origin Realms block items are fake
	 * stackable sticks; a damageable or tool carrying stack is a tool, so it cannot place anything.
	 */
	private static boolean isPlaceableProxy(ItemStack stack) {
		return !stack.isDamageableItem()
			&& !stack.hasNonDefault(DataComponents.TOOL)
			&& !stack.hasNonDefault(DataComponents.MAX_DAMAGE)
			&& stack.getMaxStackSize() > 1;
	}

	public static int size() {
		return LEARNED.size();
	}

	public static Map<String, NoteState> list() {
		return Map.copyOf(LEARNED);
	}

	public static void clear() {
		LEARNED.clear();
		save();
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("orqol-blockstates.json");
	}

	/**
	 * Loads the built in table first (shipped in the jar, so a fresh install starts with the custom
	 * blocks that are already known) and then the player's own file, which wins.
	 */
	private static void load() {
		if (loaded) {
			return;
		}
		loaded = true;
		loadBuiltin();
		loadUser();
	}

	private static void loadBuiltin() {
		try (java.io.InputStream in = CustomBlockItemPredictor.class.getResourceAsStream(BUILTIN_STATES)) {
			if (in == null) {
				return;
			}
			apply(parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)), "built in");
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] failed to read built in block states", e);
		}
	}

	private static void loadUser() {
		Path path = path();
		if (!Files.exists(path)) {
			return;
		}
		try {
			apply(parse(Files.readString(path, StandardCharsets.UTF_8)), path.getFileName().toString());
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] failed to read {}", path, e);
		}
	}

	private static Map<String, NoteState> parse(String text) {
		Map<String, NoteState> parsed = GSON.fromJson(text,
			new TypeToken<Map<String, NoteState>>() {
			}.getType());
		return parsed == null ? Map.of() : parsed;
	}

	private static void apply(Map<String, NoteState> parsed, String source) {
		int added = 0;
		for (Map.Entry<String, NoteState> entry : parsed.entrySet()) {
			if (looksLikeTool(entry.getKey()) || entry.getValue() == null) {
				OrQol.LOGGER.info("[ORQoL] dropped learned entry for tool {}", entry.getKey());
				continue;
			}
			LEARNED.put(entry.getKey(), entry.getValue());
			added++;
		}
		OrQol.LOGGER.info("[ORQoL] block states from {}: {} entries, {} total", source, added, LEARNED.size());
	}

	private static void save() {
		Path path = path();
		try {
			Files.createDirectories(path.getParent());
			Files.writeString(path, GSON.toJson(LEARNED), StandardCharsets.UTF_8);
		} catch (IOException e) {
			OrQol.LOGGER.warn("[ORQoL] failed to write {}", path, e);
		}
	}
}
