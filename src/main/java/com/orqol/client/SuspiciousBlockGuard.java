package com.orqol.client;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Stops the client from destroying archaeology: suspicious sand and suspicious gravel.
 *
 * <p>A suspicious block is lost for good as soon as it loses its support, because it falls and breaks.
 * So breaking one of these is refused:
 *
 * <ul>
 *   <li>the suspicious block itself;</li>
 *   <li>the block directly underneath it;</li>
 *   <li>the block underneath any column of falling blocks that is capped by a suspicious block - dig
 *       out the bottom of "sand, sand, suspicious sand" and the whole column drops, taking the
 *       suspicious block with it. Anything that does not fall (stone, dirt, an ore block...) stops the
 *       search, because then nothing above it can move.</li>
 * </ul>
 *
 * <p>Classic shovel digging of plain sand or gravel is unaffected: it only blocks when a suspicious
 * block is actually part of what would come down. Refusal happens on the client, so no
 * {@code START_DESTROY_BLOCK} is sent and the server never destroys anything. Sneaking overrides the
 * guard, and creative mode is never blocked.
 */
public final class SuspiciousBlockGuard {
	private static final long MESSAGE_COOLDOWN_MS = 1500L;
	/** How far up the falling column is followed; a taller one is not worth the check cost. */
	private static final int MAX_COLUMN = 48;

	private static long lastMessage;

	private SuspiciousBlockGuard() {
	}

	/** Whether breaking {@code pos} would destroy a suspicious block; then it is refused. */
	public static boolean shouldBlock(Minecraft minecraft, BlockPos pos) {
		if (!OrqolConfig.get().protectSuspiciousBlocks) {
			return false;
		}
		if (minecraft.player == null || minecraft.level == null) {
			return false;
		}
		if (minecraft.player.getAbilities().instabuild || minecraft.player.isSecondaryUseActive()) {
			return false;
		}
		Level level = minecraft.level;
		return isSuspicious(level.getBlockState(pos)) || columnEndsInSuspicious(level, pos);
	}

	/**
	 * True when the blocks above {@code pos} are a column of falling blocks capped by a suspicious
	 * block: removing {@code pos} would drop that whole column.
	 */
	private static boolean columnEndsInSuspicious(Level level, BlockPos pos) {
		for (int height = 1; height <= MAX_COLUMN; height++) {
			BlockState state = level.getBlockState(pos.above(height));
			if (isSuspicious(state)) {
				return true;
			}
			if (!isFalling(state)) {
				// Nothing above can move any more, so a suspicious block further up is safe.
				return false;
			}
		}
		return false;
	}

	public static boolean isSuspicious(BlockState state) {
		return state.is(Blocks.SUSPICIOUS_SAND) || state.is(Blocks.SUSPICIOUS_GRAVEL);
	}

	/**
	 * Blocks that move when what is under them disappears. Suspicious blocks are treated as moving too,
	 * which is how Origin Realms loses them.
	 */
	private static boolean isFalling(BlockState state) {
		return state.getBlock() instanceof FallingBlock || isSuspicious(state);
	}

	/** Short action bar hint, rate limited so holding the button does not spam it. */
	public static void notifyBlocked(Minecraft minecraft) {
		long now = System.currentTimeMillis();
		if (now - lastMessage < MESSAGE_COOLDOWN_MS || minecraft.player == null) {
			return;
		}
		lastMessage = now;
		minecraft.player.sendOverlayMessage(Component.literal(
			"⚠ 挖掉这里会让可疑方块掉落损毁（按住潜行可强制挖掘）"));
	}
}
