package com.orqol.mixin;

import com.orqol.render.ItemBackfaceCulling;
import com.orqol.render.StaticItemGeometryCache;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 主城无损优化 D：为静态 item_display 的 ItemFeatureRenderer.prepareMainSubmit 接入
 * {@link StaticItemGeometryCache}。只有与上一帧提交状态完全一致时才复用预烘焙的顶点标量，
 * 否则走原版路径。回放只调用原版 VertexConsumer.addVertex 的同一组参数。
 */
@Mixin(ItemFeatureRenderer.class)
public abstract class ItemFeatureRendererGeometryCacheMixin {
	@Inject(method = "prepareMainSubmit", at = @At("HEAD"))
	private void orqol$beginGeometryCache(ItemFeatureRenderer.Submit submit, CallbackInfo ci) {
		StaticItemGeometryCache.begin(submit);
		ItemBackfaceCulling.begin(submit);
		com.orqol.render.CityItemDraw.begin(submit);
	}

	@Inject(method = "prepareMainSubmit", at = @At("RETURN"))
	private void orqol$endGeometryCache(ItemFeatureRenderer.Submit submit, CallbackInfo ci) {
		com.orqol.render.CityItemDraw.end();
		StaticItemGeometryCache.end();
	}

	@Redirect(method = "prepareMainSubmit",
		at = @At(value = "INVOKE",
			target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBakedQuad(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V"))
	private void orqol$cachedBakedQuad(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad,
			QuadInstance instance) {
		ItemBackfaceCulling.submit(consumer, pose, quad, instance);
	}
}
