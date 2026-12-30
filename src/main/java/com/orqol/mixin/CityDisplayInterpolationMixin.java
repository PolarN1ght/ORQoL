package com.orqol.mixin;

import com.mojang.math.Transformation;
import com.orqol.render.CityDisplayCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Do not intercept custom interpolators, static poses, or the tick-time update. */
@Mixin(targets = "net.minecraft.world.entity.Display$TransformationInterpolator", priority = 900)
public abstract class CityDisplayInterpolationMixin {
	@Unique private CityDisplayCache.Interpolation orqol$pose;

	@Redirect(method = "get(F)Lcom/mojang/math/Transformation;", require = 0,
		at = @At(value = "INVOKE", target = "Lcom/mojang/math/Transformation;slerp(Lcom/mojang/math/Transformation;F)Lcom/mojang/math/Transformation;"))
	private Transformation orqol$samplePose(Transformation from, Transformation to, float progress) {
		long serial = CityDisplayCache.activeFrame();
		if (serial == 0) return from.slerp(to, progress);
		if (orqol$pose == null) orqol$pose = new CityDisplayCache.Interpolation();
		return orqol$pose.sample(from, to, progress, serial);
	}
}
