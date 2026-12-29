package com.orqol.mixin;

import com.mojang.blaze3d.audio.Channel;
import com.orqol.audio.InstrumentStart;
import net.minecraft.client.sounds.ChannelAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Channel.class)
public abstract class InstrumentChannelMixin implements InstrumentStart.TimedChannel {
	@Unique private InstrumentStart orqol$pending;
	@Unique private ChannelAccess.ChannelHandle orqol$handle;

	@Override
	public void orqol$prepare(InstrumentStart start, ChannelAccess.ChannelHandle handle) {
		orqol$pending = start;
		orqol$handle = handle;
	}

	@Inject(method = "play", at = @At("HEAD"), cancellable = true)
	private void orqol$startOnTime(CallbackInfo ci) {
		if (orqol$pending == null) return;
		if (orqol$pending.finished()) {
			orqol$pending = null;
			return;
		}
		if (orqol$handle != null) {
			orqol$pending.ready(orqol$handle);
			orqol$handle = null;
		}
		ci.cancel();
	}

	@Inject(method = {"stop", "destroy"}, at = @At("HEAD"))
	private void orqol$cancelPending(CallbackInfo ci) {
		if (orqol$pending != null) orqol$pending.cancel();
	}

	@Inject(method = "stopped", at = @At("HEAD"), cancellable = true)
	private void orqol$releasePending(CallbackInfoReturnable<Boolean> cir) {
		// A cancelled AL_INITIAL source has never played. Let vanilla release its handle.
		if (orqol$pending != null && orqol$pending.cancelled()) cir.setReturnValue(true);
	}
}
