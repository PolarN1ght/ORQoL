package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.orqol.blocks.MiningMaterials;
import com.orqol.client.BreakFlickerFilter;
import com.orqol.client.MiningFeedback;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vanilla owns inputs, swing and packet sequencing. Projected cracks cannot complete a dig. */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeBreakMixin implements MiningFeedback.Listener {
	@Shadow private ItemStack destroyingItem;
	@Shadow private Direction destroyDirection;
	@Shadow private float destroyTicks;
	@Shadow private boolean isDestroying;
	@Shadow private float destroyProgress;

	@Unique private BlockPos orqol$deferred;
	@Unique private BlockState orqol$deferredState;
	@Unique private ItemStack orqol$deferredTool;
	@Unique private int orqol$remaining;

	@Unique private MiningFeedback orqol$dig;
	@Unique private boolean orqol$needsStart;


	// This lambda runs only after the vanilla border, permission and same-target checks.
	@Inject(method = "lambda$startDestroyBlock$1", at = @At("HEAD"))
	private void orqol$begin(BlockState state, BlockPos pos, Direction direction, int sequence,
			CallbackInfoReturnable<Packet<?>> cir) {
		orqol$clearDeferred();
		var prior = orqol$dig;
		orqol$dig = null;
		orqol$needsStart = false;
		Minecraft client = Minecraft.getInstance();
		BlockState reference = MiningMaterials.reference(state);
		if (reference != null && state.is(Blocks.NOTE_BLOCK) && BreakFlickerFilter.enabled(client)) {
			orqol$dig = new MiningFeedback(client, pos, state, reference, sequence);
			if (prior != null && prior.sameTarget(client, pos)) {
				orqol$dig.inherit(prior);
			}
		}
		if (BreakFlickerFilter.isWatching()) BreakFlickerFilter.logStartDestroy(client, pos, state, sequence);
	}

	@ModifyExpressionValue(method = "lambda$startDestroyBlock$1",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;getDestroyProgress("
			+ "Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"))
	private float orqol$materialProgress(float original, @Local(argsOnly = true) BlockPos pos) {
		// Even a locally instant tool needs a live target while the custom server processes START.
		return orqol$dig == null ? BreakFlickerFilter.progress(Minecraft.getInstance(), pos, original) : 0;
	}

	@ModifyExpressionValue(method = "continueDestroyBlock",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;getDestroyProgress("
			+ "Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"))
	private float orqol$advance(float original, @Local(argsOnly = true) BlockPos pos) {
		Minecraft client = Minecraft.getInstance();
		float step = BreakFlickerFilter.progress(client, pos, original);
		if (orqol$dig == null || !orqol$dig.pos.equals(pos)) return step;
		float applied = orqol$dig.advance(client, destroyProgress, step);
		if (BreakFlickerFilter.isWatching()) BreakFlickerFilter.logTick(client, orqol$dig, original, step, applied, destroyProgress);
		return applied;
	}

	@Inject(method = "getDestroyStage", at = @At("RETURN"), cancellable = true)
	private void orqol$crack(CallbackInfoReturnable<Integer> cir) {
		if (orqol$dig != null && (isDestroying || orqol$dig.pending()) && BreakFlickerFilter.enabled(Minecraft.getInstance())) {
			cir.setReturnValue(orqol$dig.stage());
		}
	}

	@Inject(method = "sameDestroyTarget", at = @At("RETURN"), cancellable = true)
	private void orqol$checkTool(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		var dig = orqol$dig;
		if (dig == null || !isDestroying || !dig.pos.equals(pos)) return;
		Minecraft client = Minecraft.getInstance();
		if (dig.level != client.level || !BreakFlickerFilter.enabled(client)
				|| client.level.getBlockState(pos) != dig.state || MiningMaterials.reference(dig.state) != dig.reference
				|| dig.slot != client.player.getInventory().getSelectedSlot()) {
			cir.setReturnValue(false);
			return;
		}
		// Don't mask vanilla's tool change when the server switches mining mode.
		// The next START can inherit cracks in begin(), never numeric progress.
		if (cir.getReturnValueZ()) return;
		if (MiningFeedback.cosmeticRefresh(destroyingItem, client.player.getMainHandItem())) {
			destroyingItem = client.player.getMainHandItem();
			cir.setReturnValue(true);
		}
	}

	@Override
	public void orqol$ack(int sequence) {
		if (orqol$dig != null) orqol$dig.acknowledge(sequence);
	}

	@Override
	public int orqol$serverCrack(int id, BlockPos pos, int stage) {
		var dig = orqol$dig;
		var client = Minecraft.getInstance();
		if (dig == null || (!isDestroying && !dig.pending()) || client.player == null
				|| id != client.player.getId() || !dig.sameTarget(client, pos)) return stage;
		int shown = dig.serverCrack(stage);
		if (BreakFlickerFilter.isWatching()) BreakFlickerFilter.logCrack(dig, stage, shown);
		return shown;
	}

	@Unique
	private void orqol$clearOverlay(MiningFeedback dig) {
		var client = Minecraft.getInstance();
		if (dig.level == client.level && client.player != null) {
			dig.level.destroyBlockProgress(client.player.getId(), dig.pos, -1);
		}
	}

	// Vanilla skips target checks during its post-STOP cooldown. Never leave an
	// overlay on the old cell when the crosshair or the selected tool changes.
	@Inject(method = "continueDestroyBlock", at = @At("HEAD"))
	private void orqol$checkOverlay(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
		var dig = orqol$dig;
		if (dig == null || !dig.pending()) return;
		var client = Minecraft.getInstance();
		if (!dig.sameTarget(client, pos)) {
			orqol$clearOverlay(dig);
			orqol$dig = null;
		} else if (dig.waitingTick()) {
			dig.level.destroyBlockProgress(client.player.getId(), dig.pos, dig.stage());
		}
	}

	@Override
	public void orqol$verified(BlockPos pos, BlockState state) {
		var dig = orqol$dig;
		if (dig == null || !dig.pos.equals(pos) || dig.state == state || dig.level.getBlockState(pos) != state) return;
		orqol$finish(dig);
	}

	@Unique
	private void orqol$finish(MiningFeedback dig) {
		orqol$dig = null;
		// The server can finish a zero-rate dig without a client STOP. Clear just this
		// dig before the next hit, including when the server replaces it in the same cell.
		if (isDestroying) {
			isDestroying = false;
			destroyProgress = destroyTicks = 0;
			destroyDirection = null;
		}
		orqol$clearOverlay(dig);
		orqol$needsStart = true;
	}

	// All vanilla block/tool/permission checks have run. Ordinary materials proceed into
	// playerWillDestroy and the original prediction transaction, including fluid replacement.
	@Inject(method = "destroyBlock", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/block/Block;playerWillDestroy(Lnet/minecraft/world/level/Level;"
			+ "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;"
			+ "Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/level/block/state/BlockState;"),
		cancellable = true)
	private void orqol$checkPrediction(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		Minecraft client = Minecraft.getInstance();
		BlockState state = client.level.getBlockState(pos);
		if (!BreakFlickerFilter.managed(client, state)) return;
		boolean repeated = BreakFlickerFilter.restored(client.level, pos, state);
		boolean defer = repeated || BreakFlickerFilter.keepSolid(client, pos, state);
		BreakFlickerFilter.logCompletion(pos, defer, repeated);
		if (!defer) return;
		if (destroyProgress >= 1 && orqol$dig != null && orqol$dig.pos.equals(pos)) {
			orqol$dig.waitForRemoval();
		}
		// An instant break has no vanilla post-break delay. Debounce only this exact
		// deferred target, never a different block under the moving crosshair.
		if (destroyProgress < 1.0F) {
			orqol$deferred = pos.immutable();
			orqol$deferredState = state;
			orqol$deferredTool = client.player.getMainHandItem().copy();
			orqol$remaining = 5;
		}
		cir.setReturnValue(false);
	}

	@Inject(method = "continueDestroyBlock", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;sameDestroyTarget(Lnet/minecraft/core/BlockPos;)Z"),
		cancellable = true)
	private void orqol$deferredHit(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
		if (orqol$deferred == null) return;
		Minecraft client = Minecraft.getInstance();
		if (pos.equals(orqol$deferred) && BreakFlickerFilter.enabled(client)
				&& client.level.getBlockState(pos) == orqol$deferredState && orqol$remaining-- > 0
				&& ItemStack.isSameItemSameComponents(orqol$deferredTool, client.player.getMainHandItem())) {
			cir.setReturnValue(true);
		} else {
			orqol$clearDeferred();
		}
	}

	// A rejected STOP leaves position and stack equal even though the old dig finished.
	@ModifyExpressionValue(method = "continueDestroyBlock", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;sameDestroyTarget(Lnet/minecraft/core/BlockPos;)Z"))
	private boolean orqol$activeTarget(boolean same, BlockPos pos, Direction direction) {
		if (!same || isDestroying) return same;
		if (orqol$needsStart) return false;
		Minecraft client = Minecraft.getInstance();
		return !BreakFlickerFilter.managed(client, client.level.getBlockState(pos));
	}

	@Inject(method = "stopDestroyBlock", at = @At("HEAD"))
	private void orqol$cancelPending(CallbackInfo ci) {
		if (orqol$dig != null && orqol$dig.pending()) orqol$clearOverlay(orqol$dig);
		orqol$dig = null;
		orqol$clearDeferred();
	}

	@Unique
	private void orqol$clearDeferred() {
		orqol$deferred = null;
		orqol$deferredState = null;
		orqol$deferredTool = null;
	}
}
