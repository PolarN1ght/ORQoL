package com.orqol.mixin;

import com.orqol.api.OrqolCullBox;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Uses the model-derived box (see {@link com.orqol.render.CullingBoxes}) for display entities, so
 * decorations that are off screen stop being submitted. Falls back to the vanilla box whenever no
 * box has been measured yet or the feature is off.
 */
@Mixin(DisplayRenderer.class)
public abstract class DisplayRendererMixin {
	@Inject(method = "getBoundingBoxForCulling", at = @At("HEAD"), cancellable = true)
	private void orqol$useModelBox(Display entity, float partialTicks, CallbackInfoReturnable<AABB> cir) {
		if (!OrqolConfig.get().cullingOptimization) {
			return;
		}
		if (entity instanceof OrqolCullBox holder) {
			AABB box = holder.orqol$cullingBox();
			if (box != null) {
				cir.setReturnValue(box);
			}
		}
	}
}
