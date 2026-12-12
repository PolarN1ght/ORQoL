package com.orqol.mixin;

import com.orqol.client.BreakFlickerFilter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Stops the client from predicting the destruction of Origin Realms custom blocks.
 *
 * <p>Vanilla calls {@code startPrediction} from {@code continueDestroyBlock} once the local progress
 * reaches 100%: that removes the block locally and sends "stop digging" early. On a high-latency
 * connection the server has not finished yet, refuses, and re-sends the block, which the player sees as
 * "instant break, block pops back, progress restarts". Skipping that prediction leaves the break to the
 * server: the bar fills, no early packet is sent, and the block disappears once, when the server's own
 * block update arrives.
 *
 * <p>26.3 clears {@code isDestroying} <em>before</em> that prediction call, so cancelling it without
 * restoring the flag leaves the client in a half finished state: the next tick starts a brand new dig at
 * progress 0, which resets the crack overlay and throws a fresh burst of break particles - exactly the
 * "it broke, it is back, now the bar restarts" flash. Holding the flag keeps the dig alive instead.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeBreakMixin {
	@Shadow
	private boolean isDestroying;
	@Shadow
	private float destroyProgress;

	@Inject(method = "startDestroyBlock", at = @At("HEAD"))
	private void orqol$logStartDestroy(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.level != null) {
			BreakFlickerFilter.logStartDestroy(minecraft, pos, minecraft.level.getBlockState(pos));
		}
	}

	@Inject(method = "continueDestroyBlock", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;startPrediction"
			+ "(Lnet/minecraft/client/multiplayer/ClientLevel;"
			+ "Lnet/minecraft/client/multiplayer/prediction/PredictiveAction;)V"),
		cancellable = true)
	private void orqol$deferCustomBlockBreak(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || minecraft.player.getAbilities().instabuild) {
			return;
		}
		if (BreakFlickerFilter.deferBreak(minecraft, pos)) {
			BreakFlickerFilter.logDefer(pos, destroyProgress, isDestroying);
			// Stay "digging" so this is retried next tick; nothing is removed and no packet is sent.
			isDestroying = true;
			cir.setReturnValue(true);
		}
	}
}
