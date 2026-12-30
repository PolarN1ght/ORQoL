package com.orqol.mixin;

import com.orqol.render.CityDisplayCache;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Enclose both LevelExtractor and the later Iris shadow pass, excluding ticks. */
@Mixin(Minecraft.class)
public abstract class CityDisplayFrameMixin {
	@Inject(method = "renderFrame(Z)V", at = @At("HEAD"))
	private void orqol$startDisplayFrame(boolean renderLevel, CallbackInfo ci) {
		CityDisplayCache.beginFrame();
	}

	@Inject(method = "renderFrame(Z)V", at = @At("RETURN"))
	private void orqol$finishDisplayFrame(boolean renderLevel, CallbackInfo ci) {
		CityDisplayCache.endFrame();
	}
}
