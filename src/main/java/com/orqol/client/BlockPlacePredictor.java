package com.orqol.client;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.mixin.BlockItemInvoker;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Preflight only. Real BlockItems already have a sequence-aware vanilla prediction. */
public final class BlockPlacePredictor {
	private BlockPlacePredictor() {}

	public static boolean isBlock(ItemStack held) {
		String id = CustomBlockItemPredictor.polymerId(held);
		return CustomBlockRules.vanillaBlock(held, id) || CustomBlockItemPredictor.knownState(held, id) != null;
	}

	/** A support can be a pillar top or the side of a bridge under a crouching
	 * player. Test the actual destination, not the block we clicked. */
	public static boolean underfoot(LocalPlayer player, BlockHitResult hit) {
		return underfoot(player.getBoundingBox(), hit, player.isSecondaryUseActive());
	}

	public static boolean underfoot(AABB box, BlockHitResult hit, boolean crouching) {
		if (hit.getType() != HitResult.Type.BLOCK) return false;
		Direction face = hit.getDirection();
		if (face != Direction.UP && !(crouching && face.getAxis().isHorizontal())) return false;
		BlockPos target = hit.getBlockPos().relative(face);
		double gap = box.minY - (target.getY() + 1.0);
		return gap >= 0 && gap < 1 && box.maxX > target.getX() && box.minX < target.getX() + 1
			&& box.maxZ > target.getZ() && box.minZ < target.getZ() + 1;
	}

	public static boolean canBuild(LocalPlayer player, InteractionHand hand, BlockHitResult hit) {
		ItemStack held = player.getItemInHand(hand);
		if (held.isEmpty() || !player.mayBuild() || player.isSpectator() || player.getCooldowns().isOnCooldown(held)
				|| !CustomBlockRules.buildingSurface(player.level().getBlockState(hit.getBlockPos()))) return false;
		String id = CustomBlockItemPredictor.polymerId(held);
		BlockState proxy = CustomBlockItemPredictor.knownState(held, id);
		if (proxy == null && !CustomBlockRules.vanillaBlock(held, id)) return false;
		BlockPlaceContext ctx = new BlockPlaceContext(player, hand, held, hit);
		BlockPos target = ctx.getClickedPos();
		if (!player.level().getWorldBorder().isWithinBounds(target) || player.level().isOutsideBuildHeight(target)
				|| !ctx.canPlace() || !player.mayUseItemAt(target, hit.getDirection(), held)) return false;
		if (proxy != null) {
			return player.level().isUnobstructed(proxy, target, CollisionContext.placementContext(player));
		}
		BlockItem item = (BlockItem) held.getItem();
		BlockPlaceContext updated = item.updatePlacementContext(ctx);
		return updated != null && ((BlockItemInvoker) item).orqol$placementState(updated) != null;
	}
}
