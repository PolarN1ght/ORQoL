package com.orqol.mixin;

import com.orqol.render.CityDisplayCache;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = EntityRenderer.class, priority = 900)
public abstract class CityDisplayPaddingMixin {
	@Redirect(method = "shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDF)Z",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;inflate(D)Lnet/minecraft/world/phys/AABB;"),
		require = 0)
	private AABB orqol$displayPadding(AABB box, double amount, Entity entity, Frustum frustum,
			double x, double y, double z, float partialTick) {
		CityDisplayCache cache = CityDisplayCache.forBounds(entity);
		return cache == null ? box.inflate(amount) : cache.inflate(box, amount);
	}
}
