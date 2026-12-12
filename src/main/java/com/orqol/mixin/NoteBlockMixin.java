package com.orqol.mixin;

import com.orqol.blocks.CustomBlockRules;
import com.orqol.blocks.OrqolBlockRegistry;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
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

import java.util.Optional;

/**
 * Port of Origins Enhanced "Block Enhancements" for note blocks, which Origin Realms uses as the
 * carrier for decorative custom blocks:
 * <ul>
 *     <li>placement always uses the default state,</li>
 *     <li>neighbour updates never reshape the block,</li>
 *     <li>right clicking a non-interactable custom block is swallowed instead of playing a note,
 *         unless the player holds an item, in which case the click falls through to the item so the
 *         held block can be placed against furniture ({@code /orqol interact off} restores swallowing).</li>
 * </ul>
 * See {@link CustomBlockRules} for when an interaction is swallowed.
 */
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
		if (OrqolGate.isOriginRealms()) {
			cir.setReturnValue(state);
		}
	}

	@Inject(method = "useWithoutItem", at = @At("HEAD"), cancellable = true)
	private void orqol$swallowUse(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir) {
		if (!OrqolGate.isOriginRealms()) {
			return;
		}
		Optional<OrqolBlockRegistry.CustomBlock> custom = OrqolBlockRegistry.find(state);
		boolean swallow = CustomBlockRules.shouldSwallowInteraction(custom.isPresent(),
			custom.map(OrqolBlockRegistry.CustomBlock::intractable).orElse(false),
			CustomBlockRules.isVanillaDefaultState(state));
		if (!swallow) {
			return;
		}
		ItemStack held = player.getMainHandItem();
		if (held.isEmpty()) {
			held = player.getOffhandItem();
		}
		boolean passToItem = CustomBlockRules.shouldPassToHeldItem(swallow, !held.isEmpty(),
			OrqolConfig.get().customBlockItemPass) && !player.isSecondaryUseActive();
		if (passToItem) {
			// PASS (not SUCCESS) so the caller falls through to ItemStack#useOn: the held block gets
			// placed / the held item gets used, and no note is tuned or played.
			cir.setReturnValue(InteractionResult.PASS);
			return;
		}
		cir.setReturnValue(InteractionResult.SUCCESS);
	}
}
