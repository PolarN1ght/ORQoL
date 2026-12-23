package com.orqol.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.orqol.render.ItemBackfaceCulling;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the default CPU transform; leave custom consumers and native fast paths alone. */
@Mixin(VertexConsumer.class)
public interface ItemQuadPositionMixin {
	@Inject(method = "putBakedQuad", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$reusePositions(PoseStack.Pose pose, BakedQuad quad, QuadInstance instance, CallbackInfo ci) {
		if (ItemBackfaceCulling.emitPending((VertexConsumer) this, pose, quad, instance)) ci.cancel();
	}
}
