package com.orqol.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.orqol.OrQol;
import com.orqol.blocks.CustomBlockRules;
import com.orqol.config.OrqolConfig;
import com.orqol.compat.jade.JadeBlockNames;
import com.orqol.hud.RocketBootsData;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.BlockHitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import net.minecraft.world.item.context.BlockPlaceContext;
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
 * <p>Unambiguous building models can be resolved from the active pack on the first click.
 * The other mappings are learned: after each right-click with such an item, the next custom note block
 * state that the server places at that exact position is recorded as "this polymer id looks like this state" in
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
			if (instrument == null) return null;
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

	private record Candidate(String itemKey, long until) {
	}

	private record Guess(BlockState state, BlockState old, long until, int sequence) {
	}

	private static final Map<String, NoteState> LEARNED = new LinkedHashMap<>();
	private static final Map<BlockPos, Candidate> CANDIDATES = new HashMap<>();
	private static final Map<BlockPos, Guess> GUESSES = new HashMap<>();
	private static boolean loaded;
	private static ClientLevel activeLevel;

	private CustomBlockItemPredictor() {
	}

	public static void bootstrap() {
		load();
	}

	/** Old saved files may contain tools or obsolete mappings. Never use them to simulate sneak. */
	public static BlockState knownState(ItemStack stack, String id) {
		if (!canPredict(stack, id)) return null;
		BlockState indexed = indexedState(stack, id, Direction.UP);
		if (indexed != null) return indexed;
		return JadeBlockNames.canLearnPlacement(stack, id) ? learnedState(id) : null;
	}

	private static BlockState indexedState(ItemStack stack, String id, Direction face) {
		return OrqolConfig.get().safeMode ? null : JadeBlockNames.placementState(stack, id, face);
	}

	private static BlockState learnedState(String id) {
		NoteState note = LEARNED.get(id);
		if (note == null) return null;
		BlockState state = note.toState();
		return state != null && CustomBlockRules.family(state) != CustomBlockRules.Family.VANILLA
			&& JadeBlockNames.matchesLearnedPlacement(id, state) ? state : null;
	}

	private static void switchLevel(ClientLevel level) {
		if (activeLevel == level) return;
		GUESSES.clear();
		CANDIDATES.clear();
		activeLevel = level;
	}

	/** Returns true only for a known proxy at a legal position. Unknown items can learn without
	 * claiming the click, changing input or predicting anything. */
	public static boolean onUseItem(Minecraft client, InteractionHand hand, BlockHitResult hit, InteractionResult result) {
		return onUseItem(client, hand, hit, result, -1);
	}

	/** A nonnegative sequence runs inside vanilla's use-on prediction. Return true
	 * there only if this click actually established a new local support. */
	public static boolean onUseItem(Minecraft client, InteractionHand hand, BlockHitResult hit, InteractionResult result,
			int sequence) {
		if (!CustomBlockRules.resultAllowsPlacement(result) || client.level == null || client.player == null
				|| !client.player.mayBuild() || client.player.isSpectator()) return false;
		ClientLevel level = client.level;
		switchLevel(level);
		ItemStack stack = client.player.getItemInHand(hand);
		String id = polymerId(stack);
		if (!canPredict(stack, id)
				|| client.player.getCooldowns().isOnCooldown(stack)) return false;
		BlockState clicked = level.getBlockState(hit.getBlockPos());
		if (clicked.hasBlockEntity() || clicked.is(Blocks.NOTE_BLOCK) && !CustomBlockRules.buildingSurface(clicked)) return false;
		BlockPlaceContext context = new BlockPlaceContext(client.player, hand, stack, hit);
		BlockPos target = context.getClickedPos().immutable();
		if (!level.getWorldBorder().isWithinBounds(target) || level.isOutsideBuildHeight(target) || !context.canPlace()
				|| !client.player.mayUseItemAt(target, hit.getDirection(), stack)) return false;
		BlockState indexed = indexedState(stack, id, hit.getDirection());
		if (indexed == null && !JadeBlockNames.canLearnPlacement(stack, id)) return false;
		BlockState state = indexed != null ? indexed : learnedState(id);
		if (sequence >= 0 && (state == null || !target.equals(hit.getBlockPos().relative(hit.getDirection()))
				|| !level.getBlockState(target).isAir() || indexed == null && !CustomBlockRules.buildingSurface(state))) return false;
		if (state != null && !level.isUnobstructed(state, target, CollisionContext.placementContext(client.player))) return false;
		if (!OrqolConfig.get().customBlockPredict) return state != null;
		long now = System.currentTimeMillis();
		// A horizontal log must never become the permanent appearance of every log.
		if (indexed == null) CANDIDATES.put(target, new Candidate(id, now + LEARN_WINDOW_MS));
		else CANDIDATES.remove(target);
		if (state == null) return false;
		if (OrqolConfig.get().customBlockInstantPlace) {
			BlockState old = level.getBlockState(target);
			if (level.setBlock(target, state, 3)) {
				GUESSES.put(target, new Guess(state, old, now + GUESS_TTL_MS, sequence));
				if (BreakFlickerFilter.isWatching()) LOGGER.info("[ORQoL] place preview {} hand={} item={} sequence={} feet={} crouch={} face={}",
					target, hand, id, sequence, client.player.getBoundingBox().minY,
					client.player.isSecondaryUseActive(), hit.getDirection());
			} else if (sequence >= 0) return false;
		}
		return true;
	}

	public static boolean previewAt(Level level, BlockPos target) {
		return activeLevel == level && GUESSES.containsKey(target);
	}

	public static boolean pending() {
		return !CANDIDATES.isEmpty() || !GUESSES.isEmpty();
	}

	/** An earlier use of the other hand can send AIR for this same cell.
	 * Vanilla retains the latest update until the support's own acknowledgement.
	 * Do not teach the item table from an intermediate packet. */
	public static void onServerBlockUpdate(ClientLevel level, BlockPos pos, BlockState incoming) {
		switchLevel(level);
		Guess guess = GUESSES.get(pos);
		if (guess != null && BreakFlickerFilter.isWatching()) {
			LOGGER.info("[ORQoL] place response {} sequence={} incoming={} visible={}", pos, guess.sequence(), incoming,
				level.getBlockState(pos));
		}
		if (guess == null || guess.sequence() < 0) settle(pos, incoming);
	}

	public static void onSupportSync(ClientLevel level, BlockPos pos, BlockState verified) {
		if (activeLevel != level || GUESSES.isEmpty()) return;
		Guess guess = GUESSES.get(pos);
		if (guess == null || guess.sequence() < 0) return;
		if (BreakFlickerFilter.isWatching()) LOGGER.info("[ORQoL] place sync {} sequence={} final={}", pos, guess.sequence(), verified);
		settle(pos, verified);
	}

	private static void settle(BlockPos pos, BlockState incoming) {
		GUESSES.remove(pos);
		Candidate candidate = CANDIDATES.remove(pos);
		if (candidate == null || System.currentTimeMillis() > candidate.until()
				|| !CustomBlockRules.enabled() || CustomBlockRules.family(incoming) == CustomBlockRules.Family.VANILLA) return;
		// The other hand (or another player) can change this cell during the learning window.
		if (!JadeBlockNames.matchesLearnedPlacement(candidate.itemKey(), incoming)) return;
		NoteState state = NoteState.of(incoming);
		if (!state.equals(LEARNED.put(candidate.itemKey(), state))) {
			LOGGER.info("[ORQoL] learned {} -> {}", candidate.itemKey(), state);
			save();
		}
	}

	public static void tick(Minecraft client) {
		switchLevel(client.level);
		if (!pending() || activeLevel == null) return;
		long now = System.currentTimeMillis();
		boolean enabled = CustomBlockRules.enabled() && OrqolConfig.get().customBlockPredict;
		CANDIDATES.values().removeIf(candidate -> !enabled || now > candidate.until());
		Iterator<Map.Entry<BlockPos, Guess>> iterator = GUESSES.entrySet().iterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			Guess guess = entry.getValue();
			if (!activeLevel.hasChunkAt(entry.getKey()) || activeLevel.getBlockState(entry.getKey()) != guess.state()) {
				iterator.remove();
			} else if (!enabled || !OrqolConfig.get().customBlockInstantPlace || now > guess.until()) {
				activeLevel.setBlock(entry.getKey(), guess.old(), 3);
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
		if ("originrealms:chisel".equals(id)) return true;
		for (String suffix : TOOL_SUFFIXES) {
			if (id.endsWith(suffix)) {
				return true;
			}
		}
		return false;
	}

	private static boolean excludedId(String id) {
		// The server may handle eating without sending vanilla food components.
		return looksLikeTool(id) || "originrealms:blueberry_pie".equals(id);
	}

	private static boolean canPredict(ItemStack stack, String id) {
		return id != null && id.startsWith("originrealms:") && !excludedId(id) && eligibleCarrier(stack);
	}

	public static boolean isPlaceableProxy(ItemStack stack) {
		return eligibleCarrier(stack) && !excludedId(polymerId(stack));
	}

	// Food shares the same carriers. Reject it before both lookup and learning.
	private static boolean eligibleCarrier(ItemStack stack) {
		return (stack.is(net.minecraft.world.item.Items.STICK) || stack.is(net.minecraft.world.item.Items.PAPER)
				|| stack.is(net.minecraft.world.item.Items.FIREWORK_STAR))
			&& !stack.has(DataComponents.FOOD) && !stack.has(DataComponents.CONSUMABLE)
			&& !stack.isDamageableItem()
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
			if (excludedId(entry.getKey()) || entry.getValue() == null) {
				OrQol.LOGGER.info("[ORQoL] dropped invalid learned entry {}", entry.getKey());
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
