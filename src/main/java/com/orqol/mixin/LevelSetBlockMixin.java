package com.orqol.mixin;

import com.orqol.client.BreakFlickerFilter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Diagnostic hook only: every block state change on the client funnels through
 * {@code Level.setBlock(pos, state, flags, recursion)}, whichever subsystem asked for it.
 *
 * <p>While {@code /orqol watch} is active this logs the position, the old and new state, the flags and
 * the caller, so a block that visually flashes can be traced to the exact code that removed it - server
 * packet, local break prediction, prediction rollback, or one of our own predictors.
 */
@Mixin(Level.class)
public abstract class LevelSetBlockMixin {
	@Inject(
		method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
		at = @At("HEAD"))
	private void orqol$logSetBlock(BlockPos pos, BlockState state, int flags, int recursion,
		CallbackInfoReturnable<Boolean> cir) {
		BreakFlickerFilter.logLocalSetBlock((Level) (Object) this, pos, state, flags);
	}
}
