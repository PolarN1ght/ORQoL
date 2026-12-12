package com.orqol.mixin;

import com.orqol.client.SuspiciousBlockGuard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Refuses to start or continue breaking a suspicious block, or the block that keeps one up, while a
 * shovel is held. Nothing is removed locally and no packet is sent, so the server cannot destroy it
 * either. See {@link SuspiciousBlockGuard}.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class SuspiciousBlockGuardMixin {
	@Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
	private void orqol$guardStart(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
		Minecraft minecraft = Minecraft.getInstance();
		if (!SuspiciousBlockGuard.shouldBlock(minecraft, pos)) {
			return;
		}
		SuspiciousBlockGuard.notifyBlocked(minecraft);
		((MultiPlayerGameMode) (Object) this).stopDestroyBlock();
		cir.setReturnValue(false);
	}

	@Inject(method = "continueDestroyBlock", at = @At("HEAD"), cancellable = true)
	private void orqol$guardContinue(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
		Minecraft minecraft = Minecraft.getInstance();
		if (!SuspiciousBlockGuard.shouldBlock(minecraft, pos)) {
			return;
		}
		SuspiciousBlockGuard.notifyBlocked(minecraft);
		((MultiPlayerGameMode) (Object) this).stopDestroyBlock();
		cir.setReturnValue(false);
	}
}
