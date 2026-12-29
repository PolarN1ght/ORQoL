package com.orqol.mixin;

import com.orqol.audio.InstrumentPlayback;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class InstrumentFrameMixin {
	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;renderFrame(Z)V"))
	private void orqol$playInstruments(boolean advanceGameTime, CallbackInfo ci) {
		InstrumentPlayback.frame((Minecraft) (Object) this);
	}
}
