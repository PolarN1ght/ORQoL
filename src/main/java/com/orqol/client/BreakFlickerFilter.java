package com.orqol.client;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolGate;
import com.orqol.blocks.MiningMaterials;
import com.orqol.config.OrqolConfig;
import java.lang.ref.WeakReference;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Local mining references and conservative prediction checks. Server updates always run. */
public final class BreakFlickerFilter {
	private static final Logger LOGGER = LoggerFactory.getLogger("orqol");
	/** How long {@code /orqol watch} keeps logging block updates. */
	private static final long WATCH_MS = 20000L;
	private static final double WATCH_RADIUS = 8.0;

	private static long watchUntil;

	private record Restored(WeakReference<Level> level, BlockState state) {}
	private static final Cache<BlockPos, Restored> RESTORED = CacheBuilder.newBuilder()
		.maximumSize(32).expireAfterAccess(1500, TimeUnit.MILLISECONDS).build();

	private BreakFlickerFilter() {
	}

	public static void startWatch() {
		watchUntil = System.currentTimeMillis() + WATCH_MS;
	}

	public static boolean isWatching() {
		return System.currentTimeMillis() < watchUntil;
	}

	public static boolean enabled(Minecraft client) {
		return client.player != null && client.level != null && !client.player.getAbilities().instabuild
			&& !client.player.isSpectator() && OrqolConfig.get().customBlockBreakSmooth
			&& !OrqolConfig.get().safeMode && OrqolGate.isOriginRealms();
	}

	public static boolean managed(Minecraft client, BlockState state) {
		return (MiningMaterials.reference(state) != null || CustomBlockRules.family(state) != CustomBlockRules.Family.VANILLA)
			&& enabled(client);
	}

	/** The same state is used for the initial instant check and every subsequent tick.
	 * Let Minecraft account for tool components, effects, attributes, water and footing. */
	public static float progress(Minecraft client, BlockPos pos, float original) {
		if (!(original > 0) || client.level == null) return original;
		BlockState reference = MiningMaterials.reference(client.level.getBlockState(pos));
		if (reference == null || !enabled(client)) return original;
		float step = reference.getDestroyProgress(client.player, client.level, pos);
		return Float.isFinite(step) && step >= 0 ? step : original;
	}

	// Only a sequence correction from air/fluid to a known material indicates a rollback.
	// Placing another identical block after a confirmed break should remain responsive.
	public static void observeRollback(Level level, BlockPos pos, BlockState verified) {
		if (verified.is(net.minecraft.world.level.block.Blocks.NOTE_BLOCK) || MiningMaterials.reference(verified) == null) return;
		Minecraft client = Minecraft.getInstance();
		if (client.level != level || !enabled(client)) return;
		BlockState local = level.getBlockState(pos);
		if (local != verified && (local.isAir() || local == verified.getFluidState().createLegacyBlock())) {
			RESTORED.put(pos.immutable(), new Restored(new WeakReference<>(level), verified));
			if (isWatching()) LOGGER.info("[ORQoL] mining rollback {} -> {}", pos, verified);
		}
	}

	public static boolean restored(Level level, BlockPos pos, BlockState state) {
		var record = RESTORED.getIfPresent(pos);
		return record != null && record.level().get() == level && record.state() == state;
	}

	/** Avoid removing the player's support or a server-managed block before confirmation. */
	public static boolean keepSolid(Minecraft client, BlockPos pos, BlockState state) {
		if (state.is(net.minecraft.world.level.block.Blocks.NOTE_BLOCK)
				|| MiningMaterials.reference(state) == null || state.hasBlockEntity() || !client.player.mayBuild()) return true;
		var box = client.player.getBoundingBox();
		double top = pos.getY() + 1.0;
		return box.minY >= pos.getY() && box.minY <= top + 0.01
			&& box.maxX > pos.getX() && box.minX < pos.getX() + 1.0
			&& box.maxZ > pos.getZ() && box.minZ < pos.getZ() + 1.0;
	}

	public static void logCompletion(BlockPos pos, boolean deferred, boolean repeated) {
		if (isWatching()) LOGGER.info("[ORQoL] break {} prediction={} serverRestored={}", pos, !deferred, repeated);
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
		if (minecraft.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > WATCH_RADIUS * WATCH_RADIUS) {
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
	public static void logStartDestroy(Minecraft minecraft, BlockPos pos, BlockState state, int sequence) {
		if (!isWatching() || minecraft.player == null || minecraft.level == null) {
			return;
		}
		float step = state.getDestroyProgress(minecraft.player, minecraft.level, pos);
		LOGGER.info("[ORQoL] start destroy {} {} carrierStep={} reference={} effectiveStep={} managed={} sequence={} tick={}",
			pos, describe(state), step, MiningMaterials.reference(state), progress(minecraft, pos, step), managed(minecraft, state),
			sequence, minecraft.level.getGameTime());
	}

	public static void logCrack(MiningFeedback dig, int incoming, int shown) {
		LOGGER.info("[ORQoL] mining crack tick={} sequence={} incoming={} shown={} pending={}",
			dig.level.getGameTime(), dig.sequence, incoming, shown, dig.pending());
	}

	public static void logTick(Minecraft client, MiningFeedback dig, float carrier, float step, float applied, float actual) {
		var player = client.player;
		var fatigue = player.getEffect(net.minecraft.world.effect.MobEffects.MINING_FATIGUE);
		LOGGER.info("[ORQoL] mining tick={} sequence={} pos={} item={} slot={} carrier={} material={} applied={} before={} "
				+ "stage={} rate={} efficiency={} tool={} fatigue={} ground={}", client.level.getGameTime(), dig.sequence,
			dig.pos, player.getMainHandItem().getItem(), dig.slot, carrier, step, applied, actual,
			dig.stage(), player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_BREAK_SPEED),
			player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MINING_EFFICIENCY),
			player.getMainHandItem().getDestroySpeed(dig.reference), fatigue == null ? -1 : fatigue.getAmplifier(), player.onGround());
	}

	/** Logs a server block update while {@code /orqol watch} is active. */
	public static void logServerUpdate(Minecraft minecraft, BlockPos pos, BlockState previous, BlockState incoming) {
		if (!isWatching() || minecraft.player == null || previous == incoming) {
			return;
		}
		if (minecraft.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
			> WATCH_RADIUS * WATCH_RADIUS) {
			return;
		}
		LOGGER.info("[ORQoL] block update {} {} -> {}", pos, describe(previous), describe(incoming));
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
