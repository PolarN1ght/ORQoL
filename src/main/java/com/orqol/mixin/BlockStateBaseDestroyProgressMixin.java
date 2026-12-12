package com.orqol.mixin;

import com.orqol.client.BreakFlickerFilter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Slows the client's own breaking of Origin Realms custom blocks.
 *
 * <p>Those blocks are note block states with a hardness low enough that the real per tick progress is
 * above {@code 1.0} with a good tool. {@code MultiPlayerGameMode.startDestroyBlock} then takes its
 * "instant break" branch, removes the block locally, and when the server answers later the 26.3
 * prediction rollback restores it - the block visibly flashes and the progress bar restarts. Capping
 * the value below {@code 1.0} makes vanilla behave like a normal slow block, so nothing is removed
 * before the server says so.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateBaseDestroyProgressMixin {
	@Inject(method = "getDestroyProgress(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/BlockGetter;"
		+ "Lnet/minecraft/core/BlockPos;)F", at = @At("RETURN"), cancellable = true)
	private void orqol$capCustomBlockProgress(Player player, BlockGetter level, BlockPos pos,
		CallbackInfoReturnable<Float> cir) {
		Object self = this;
		if (!(self instanceof BlockState state)) {
			return;
		}
		float original = cir.getReturnValueF();
		float capped = BreakFlickerFilter.capDestroyProgress(state, player, original);
		if (capped != original) {
			cir.setReturnValue(capped);
		}
	}
}
