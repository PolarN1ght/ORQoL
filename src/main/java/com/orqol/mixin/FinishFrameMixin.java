package com.orqol.mixin;

import com.orqol.render.finish.FinishTextureCache;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 每帧开头推进漆面图集的帧号（限制烘焙频率）。 */
@Mixin(GameRenderer.class)
public abstract class FinishFrameMixin {
	@Inject(require = 0, method = "render", at = @At("HEAD"))
	private void orqol$beginFinishFrame(CallbackInfo ci) {
		FinishTextureCache.beginFrame();
	}
}
