package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.orqol.client.BalloonAlerts;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.ArmorStandRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Feed the vanilla outline pass without changing the entity's flags or team colour. */
@Mixin(EntityRenderer.class)
public abstract class BalloonOutlineMixin {
	@ModifyReturnValue(method = "createRenderState(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/client/renderer/entity/state/EntityRenderState;",
		at = @At("RETURN"))
	private EntityRenderState orqol$balloonOutline(EntityRenderState state, Entity entity, float partialTick) {
		if (state.appearsGlowing() || !BalloonAlerts.highlighted(entity)) return state;
		state.outlineColor = 0xFFFFCC40;
		// Marker rendering skips the invisible wooden body but still submits the head item.
		if (state instanceof ArmorStandRenderState stand && stand.isInvisible) stand.isMarker = true;
		return state;
	}
}
