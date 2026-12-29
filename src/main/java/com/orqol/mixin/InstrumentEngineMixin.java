package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.audio.Channel;
import com.orqol.audio.InstrumentStart;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;

@Mixin(SoundEngine.class)
public abstract class InstrumentEngineMixin {
	@Shadow private boolean loaded;

	@Inject(method = "play", at = @At("HEAD"))
	private void orqol$engineUnavailable(SoundInstance instance, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
		if (!loaded) InstrumentStart.unavailable(instance.getIdentifier(), instance.getSource());
	}

	@ModifyExpressionValue(method = "play", at = @At(value = "INVOKE",
		target = "Ljava/util/concurrent/CompletableFuture;join()Ljava/lang/Object;"), require = 1)
	private Object orqol$channelUnavailable(Object handle, SoundInstance instance) {
		if (handle == null) InstrumentStart.unavailable(instance.getIdentifier(), instance.getSource());
		return handle;
	}

	// Tag only the handle allocated for the exact sound currently being prepared.
	@WrapOperation(method = "play", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/sounds/ChannelAccess$ChannelHandle;execute(Ljava/util/function/Consumer;)V",
		ordinal = 0), require = 1)
	private void orqol$instrumentConfig(ChannelAccess.ChannelHandle handle, Consumer<Channel> configure,
			Operation<Void> original, SoundInstance instance) {
		InstrumentStart start = InstrumentStart.claim(instance.getIdentifier(), instance.getSource());
		if (start == null) {
			original.call(handle, configure);
			return;
		}
		Consumer<Channel> tagged = channel -> {
			configure.accept(channel);
			((InstrumentStart.TimedChannel) channel).orqol$prepare(start, handle);
		};
		original.call(handle, tagged);
	}
}
