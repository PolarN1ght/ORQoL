package com.orqol.mixin;

import com.orqol.client.BreakFlickerFilter;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.client.MiningFeedback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe the original sequence acknowledgement. Never change its state or player correction. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMiningMixin {
	@Inject(method = "syncBlockState", at = @At("HEAD"))
	private void orqol$observeRollback(BlockPos pos, BlockState verified, Vec3 previousPos, CallbackInfo ci) {
		BreakFlickerFilter.observeRollback((ClientLevel) (Object) this, pos, verified);
	}

	@Inject(method = "handleBlockChangedAck", at = @At("RETURN"))
	private void orqol$acknowledged(int through, CallbackInfo ci) {
		Minecraft client = Minecraft.getInstance();
		if (client.level == (Object) this && client.gameMode instanceof MiningFeedback.Listener listener) {
			listener.orqol$ack(through);
		}
	}

	// Single-block and section packets both reach this method. A packet queued in
	// vanilla prediction does not count as a world change until syncBlockState.
	@Inject(method = "setServerVerifiedBlockState", at = @At("RETURN"))
	private void orqol$afterPacket(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
		orqol$verified(pos, state);
	}

	@Inject(method = "syncBlockState", at = @At("RETURN"))
	private void orqol$afterSync(BlockPos pos, BlockState state, Vec3 previousPos, CallbackInfo ci) {
		CustomBlockItemPredictor.onSupportSync((ClientLevel) (Object) this, pos, state);
		orqol$verified(pos, state);
	}

	@Unique
	private void orqol$verified(BlockPos pos, BlockState state) {
		com.orqol.compat.projection.CoralCare.verified((ClientLevel)(Object)this, pos, state);
		com.orqol.compat.projection.ProjectionPlacement.verified((ClientLevel)(Object)this, pos, state);
		com.orqol.compat.projection.ProjectionStrip.verified((ClientLevel)(Object)this, pos, state);
		Minecraft client = Minecraft.getInstance();
		if (client.level == (Object) this && client.gameMode instanceof MiningFeedback.Listener listener) {
			listener.orqol$verified(pos, state);
		}
	}
}
