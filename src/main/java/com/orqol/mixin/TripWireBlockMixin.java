package com.orqol.mixin;

import com.orqol.blocks.OrqolGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Port of Origins Enhanced "Block Enhancements" for tripwire, which Origin Realms uses for custom
 * foliage/plants. Without this the client re-evaluates the tripwire connections (and fires
 * neighbour updates on placement/removal), which makes custom plants render incorrectly.
 */
@Mixin(TripWireBlock.class)
public abstract class TripWireBlockMixin {
	@Inject(method = "getStateForPlacement", at = @At("HEAD"), cancellable = true)
	private void orqol$keepDefaultPlacementState(BlockPlaceContext context, CallbackInfoReturnable<BlockState> cir) {
		if (OrqolGate.isOriginRealms()) {
			cir.setReturnValue(((Block) (Object) this).defaultBlockState());
		}
	}

	@Inject(method = "updateShape", at = @At("HEAD"), cancellable = true)
	private void orqol$keepStateOnNeighbourUpdate(BlockState state, LevelReader level, ScheduledTickAccess ticks,
			BlockPos pos, Direction direction, BlockPos neighbourPos, BlockState neighbourState, RandomSource random,
			CallbackInfoReturnable<BlockState> cir) {
		if (OrqolGate.isOriginRealms()) {
			cir.setReturnValue(state);
		}
	}

	@Inject(method = "onPlace", at = @At("HEAD"), cancellable = true)
	private void orqol$skipOnPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston,
			CallbackInfo ci) {
		if (OrqolGate.isOriginRealms()) {
			ci.cancel();
		}
	}

	@Inject(method = "affectNeighborsAfterRemoval", at = @At("HEAD"), cancellable = true)
	private void orqol$skipRemovalUpdate(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston,
			CallbackInfo ci) {
		if (OrqolGate.isOriginRealms()) {
			ci.cancel();
		}
	}
}
