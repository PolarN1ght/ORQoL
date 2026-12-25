package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.orqol.api.OrqolCullBox;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Uses the model-derived box (see {@link com.orqol.render.CullingBoxes}) for display entities, so
 * decorations that are off screen stop being submitted. Falls back to the vanilla box whenever no
 * box has been measured yet or the feature is off.
 */
@Mixin(DisplayRenderer.class)
public abstract class DisplayRendererMixin {
	/**
	 * 主城无损优化 A：26.3 的 EntityRenderer.shouldRender 在 affectedByCulling() 为 false 时直接
	 * return true，连 getBoundingBoxForCulling 都不调用。noCulling 的 Display 正是这种情况，所以
	 * CullingBoxes 算出的模型包围盒对它们完全不起作用。只要已经有有效模型盒，就让原版继续走
	 * 它自己的视锥检查（下一步会拿到上面的紧凑盒）；没有盒时仍保持原版行为，不会扩大剔除范围。
	 */
	@ModifyReturnValue(method = "affectedByCulling(Lnet/minecraft/world/entity/Display;)Z", at = @At("RETURN"))
	private boolean orqol$cullWithModelBox(boolean vanilla, Display entity) {
		if (vanilla) return true;
		OrqolConfig config = OrqolConfig.get();
		return config.cullingOptimization && config.mainCityLosslessOptimization && config.losslessCulling
			&& entity instanceof OrqolCullBox holder && holder.orqol$cullingBox() != null;
	}

	@Redirect(method = "getBoundingBoxForCulling(Lnet/minecraft/world/entity/Display;F)Lnet/minecraft/world/phys/AABB;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Display;getInterpolatedBoundingBox(F)Lnet/minecraft/world/phys/AABB;"))
	private AABB orqol$useModelBox(Display entity, float partialTicks) {
		if (OrqolConfig.get().cullingOptimization && entity instanceof OrqolCullBox holder) {
			AABB box = holder.orqol$cullingBox();
			if (box != null) return box;
		}
		return entity.getInterpolatedBoundingBox(partialTicks);
	}
}
