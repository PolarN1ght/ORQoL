package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.orqol.client.BalloonAlerts;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Both cullers check for glowing entities before the renderer can add our gold outline. */
@Pseudo
@Mixin(targets = {
	"dev.tr7zw.entityculling.EntityCullingModBase",
	"net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer"
}, remap = false)
public abstract class BalloonOcclusionMixin {
	@ModifyExpressionValue(method = {"prefetchEntityData", "isEntityVisible"}, require = 0,
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;shouldEntityAppearGlowing(Lnet/minecraft/world/entity/Entity;)Z"))
	private boolean orqol$allowBalloon(boolean glowing, @Local(argsOnly = true) Entity entity) {
		return glowing || BalloonAlerts.exemptFromOcclusion(entity);
	}
}
