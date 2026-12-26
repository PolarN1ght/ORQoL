package com.orqol.mixin;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolGate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;


/** Protect carrier state independently from optional right-click handling. */
@Mixin(NoteBlock.class)
public abstract class NoteBlockMixin {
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
		if (OrqolGate.isOriginRealms() && CustomBlockRules.family(state) != CustomBlockRules.Family.VANILLA) {
			cir.setReturnValue(state);
		}
	}

	@Inject(method = "useWithoutItem", at = @At("HEAD"), cancellable = true)
	private void orqol$useDecoration(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir) {
		if (!CustomBlockRules.enabled() || !CustomBlockRules.buildingSurface(state)) return;
		// Vanilla only calls useWithoutItem during the main-hand pass. An empty main hand
		// must not consume the click before the off hand can use its item.
		cir.setReturnValue(player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()
			? InteractionResult.SUCCESS : InteractionResult.PASS);
	}
}
