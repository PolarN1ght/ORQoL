package com.orqol.client;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps custom block breaking visually stable on a high latency connection.
 *
 * <p>Origin Realms custom blocks are note block states with a low hardness, so the client's own
 * {@code getDestroyProgress} for them is above {@code 1.0} per tick: a plain click looks like an
 * instant break. Vanilla then takes the instant branch of {@code startDestroyBlock}, removes the block
 * locally, and when the server turns out to take longer the 26.3 prediction rollback
 * ({@code BlockStatePredictionHandler.endPredictionsUpTo}) puts it back - which the player sees as
 * "it broke, it is back, now the bar restarts", plus a short fall when standing on it.
 *
 * <p>So for custom blocks only, the per tick progress is capped: the dig takes ~1.25 s on screen, the
 * client never removes a block on its own, and the removal the server sends is applied as it arrives.
 * A second guard skips the client's completion prediction in {@code continueDestroyBlock}.
 */
public final class BreakFlickerFilter {
	private static final Logger LOGGER = LoggerFactory.getLogger("orqol");
	/** Maximum destroy progress per tick for a custom block: fills the bar in 25 ticks. */
	private static final float MAX_STEP = 0.04F;
	/** How long {@code /orqol watch} keeps logging block updates. */
	private static final long WATCH_MS = 20000L;
	private static final double WATCH_RADIUS = 8.0;

	private static long watchUntil;
	private static long lastDeferLog;
	private static BlockPos lastDeferPos;

	private BreakFlickerFilter() {
	}

	public static void startWatch() {
		watchUntil = System.currentTimeMillis() + WATCH_MS;
	}

	public static boolean isWatching() {
		return System.currentTimeMillis() < watchUntil;
	}

	/** Whether the client should leave this break to the server instead of predicting it. */
	public static boolean deferBreak(Minecraft minecraft, BlockPos pos) {
		if (!enabled(minecraft)) {
			return false;
		}
		return isCustomBlock(minecraft.level.getBlockState(pos));
	}

	/**
	 * Caps the client's own breaking speed for custom blocks so vanilla never takes its instant break
	 * branch (see the class comment). Called for every destroy progress query.
	 */
	public static float capDestroyProgress(BlockState state, Player player, float progress) {
		if (progress <= MAX_STEP) {
			return progress;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || player != minecraft.player || !enabled(minecraft)) {
			return progress;
		}
		if (!isCustomNoteBlock(state) || minecraft.player.getAbilities().instabuild) {
			return progress;
		}
		return MAX_STEP;
	}

	/** Diagnostic: logs the break state the client is in when we hold a custom block break back. */
	public static void logDefer(BlockPos pos, float progress, boolean wasDestroying) {
		if (!isWatching()) {
			return;
		}
		long now = System.currentTimeMillis();
		if (pos.equals(lastDeferPos) && now - lastDeferLog < 1000L) {
			return;
		}
		lastDeferPos = pos.immutable();
		lastDeferLog = now;
		LOGGER.info("[ORQoL] holding break of {} progress={} isDestroying={} -> keeping the dig alive",
			pos, progress, wasDestroying);
	}

	/**
	 * Diagnostic: logs every client side block state change near the player while {@code /orqol watch} is
	 * active, together with the code that asked for it.
	 */
	public static void logLocalSetBlock(Level level, BlockPos pos, BlockState incoming, int flags) {
		if (!isWatching()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || minecraft.level != level) {
			return;
		}
		if (minecraft.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 24.0 * 24.0) {
			return;
		}
		BlockState current = level.getBlockState(pos);
		if (current == incoming) {
			return;
		}
		LOGGER.info("[ORQoL] local set {} {} -> {} flags={} instabuild={} via {}",
			pos, describe(current), describe(incoming), flags,
			minecraft.player.getAbilities().instabuild, caller());
	}

	/** Diagnostic: logs a fresh click on a custom block, with the numbers vanilla uses for instant break. */
	public static void logStartDestroy(Minecraft minecraft, BlockPos pos, BlockState state) {
		if (!isWatching() || minecraft.player == null || minecraft.level == null) {
			return;
		}
		LOGGER.info("[ORQoL] start destroy {} {} oneTickProgress={} instabuild={}",
			pos, describe(state),
			state.getDestroyProgress(minecraft.player, minecraft.level, pos),
			minecraft.player.getAbilities().instabuild);
	}

	/** Logs a server block update while {@code /orqol watch} is active. */
	public static void logServerUpdate(Minecraft minecraft, BlockPos pos, BlockState previous, BlockState incoming) {
		if (!isWatching() || minecraft.player == null) {
			return;
		}
		if (minecraft.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
			> WATCH_RADIUS * WATCH_RADIUS) {
			return;
		}
		LOGGER.info("[ORQoL] block update {} {} -> {}", pos, describe(previous), describe(incoming));
	}

	public static boolean isCustomBlock(BlockState state) {
		if (!(state.getBlock() instanceof NoteBlock) && !(state.getBlock() instanceof TripWireBlock)) {
			return false;
		}
		return state.getBlock() instanceof TripWireBlock
			|| !CustomBlockRules.isVanillaDefaultState(state);
	}

	/**
	 * Note block based custom blocks only: those are the ones with a low enough hardness to be broken in
	 * a single client tick. Tripwire based customs keep their normal speed.
	 */
	private static boolean isCustomNoteBlock(BlockState state) {
		return state.getBlock() instanceof NoteBlock && !CustomBlockRules.isVanillaDefaultState(state);
	}

	private static boolean enabled(Minecraft minecraft) {
		return OrqolConfig.get().customBlockBreakSmooth && OrqolGate.isOriginRealms() && minecraft.level != null
			&& minecraft.player != null;
	}

	private static String describe(BlockState state) {
		return state.isAir() ? "air" : state.toString();
	}

	/** The first few stack frames above the block state machinery, outermost last. */
	private static String caller() {
		StackTraceElement[] trace = new Throwable().getStackTrace();
		StringBuilder builder = new StringBuilder();
		int written = 0;
		for (StackTraceElement element : trace) {
			String className = element.getClassName();
			if (className.equals("com.orqol.client.BreakFlickerFilter")
				|| className.equals("com.orqol.mixin.LevelSetBlockMixin")
				|| className.equals("net.minecraft.world.level.Level")
				|| className.equals("net.minecraft.client.multiplayer.ClientLevel")) {
				continue;
			}
			if (written++ >= 4) {
				break;
			}
			if (builder.length() > 0) {
				builder.append(" <- ");
			}
			builder.append(className.substring(className.lastIndexOf('.') + 1))
				.append('.')
				.append(element.getMethodName());
		}
		return builder.toString();
	}
}
