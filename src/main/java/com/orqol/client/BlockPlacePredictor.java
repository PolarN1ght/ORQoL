package com.orqol.client;

import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import com.orqol.mixin.BlockItemInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Instant local feedback for block placement against Origin Realms furniture.
 *
 * <p>Placing against a furniture note block goes through the held-item path, and the server (which
 * decides whether the click is a note or a placement) only answers after a full round trip. On high
 * ping that is very visible. Vanilla predicts block changes too, but when the client side of the
 * interaction does not end up changing the world, nothing is shown until the server replies.
 *
 * <p>So after such an interaction, if the target position still holds the old block, the placement is
 * applied to the client world directly. The server's block update is authoritative and simply
 * overwrites it; any pending guess that never gets a confirmation is rolled back after a few seconds,
 * so a rejection cannot leave a ghost block behind.
 */
public final class BlockPlacePredictor {
	/** How long an unconfirmed guess stays on screen before it is rolled back. */
	private static final long TTL_MS = 5000L;

	private record Guess(BlockState predicted, BlockState old, long expiresAt) {
	}

	private static final Map<BlockPos, Guess> GUESSES = new HashMap<>();
	private static ClientLevel lastLevel;

	private BlockPlacePredictor() {
	}

	/** Called after the right-click interaction ran; no-op when nothing would be placed. */
	public static void tryPredict(Minecraft client, LocalPlayer player, InteractionHand hand, BlockHitResult hit) {
		if (!OrqolConfig.get().customBlockInstantPlace || !OrqolGate.isOriginRealms()) {
			return;
		}
		ClientLevel level = client.level;
		if (level == null || !(level.getBlockState(hit.getBlockPos()).getBlock() instanceof NoteBlock)) {
			return;
		}
		ItemStack stack = player.getItemInHand(hand);
		if (!(stack.getItem() instanceof BlockItem item)) {
			return;
		}
		BlockPlaceContext context = new BlockPlaceContext(player, hand, stack, hit);
		if (!context.canPlace()) {
			return;
		}
		BlockPos pos = context.getClickedPos();
		BlockState current = level.getBlockState(pos);
		if (current.getBlock() == item.getBlock()) {
			// The ordinary prediction already put it there; nothing to compensate.
			return;
		}
		if (!current.canBeReplaced(context)) {
			return;
		}
		BlockState placement = ((BlockItemInvoker) item).orqol$placementState(context);
		if (placement == null || !placement.canSurvive(level, pos)) {
			return;
		}
		GUESSES.put(pos.immutable(), new Guess(placement, current, System.currentTimeMillis() + TTL_MS));
		level.setBlock(pos, placement, 3);
	}

	/** A block update packet arrived: the server answered, so every guess is now stale. */
	public static void onServerBlockUpdate() {
		GUESSES.clear();
	}

	public static void tick(Minecraft client) {
		ClientLevel level = client.level;
		if (level == null) {
			GUESSES.clear();
			lastLevel = null;
			return;
		}
		if (level != lastLevel) {
			GUESSES.clear();
			lastLevel = level;
		}
		if (GUESSES.isEmpty()) {
			return;
		}
		long now = System.currentTimeMillis();
		Iterator<Map.Entry<BlockPos, Guess>> iterator = GUESSES.entrySet().iterator();
		while (iterator.hasNext()) {
			Map.Entry<BlockPos, Guess> entry = iterator.next();
			Guess guess = entry.getValue();
			BlockState state = level.getBlockState(entry.getKey());
			if (!state.equals(guess.predicted())) {
				// The server replaced it (accept wrote the same state, reject wrote the old one back).
				iterator.remove();
				continue;
			}
			if (now >= guess.expiresAt()) {
				level.setBlock(entry.getKey(), guess.old(), 3);
				iterator.remove();
			}
		}
	}

	public static int pendingCount() {
		return GUESSES.size();
	}
}
