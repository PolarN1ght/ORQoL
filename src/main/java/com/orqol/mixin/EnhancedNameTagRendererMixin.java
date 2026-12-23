package com.orqol.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.orqol.render.EnhancedNameTagRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 接入服务器下发的多行名牌（含头顶聊天）。
 *
 * <p>extract 阶段把服务器第 0 行写进原版 {@code nameTag}，追加行保存在 render state；
 * submit 阶段在 {@code submitNameDisplay(…, int offset)} 返回后追加第 1 行及以后。
 * 不取消原版绘制，确保玩家名始终可见；无 enhanced 数据时完全走原版 / OR+ 既有路径。
 */
@Mixin(EntityRenderer.class)
public abstract class EnhancedNameTagRendererMixin {
	@Inject(
		method = "extractRenderState(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;F)V",
		at = @At("TAIL"),
		require = 0
	)
	private void orqol$extractEnhancedNameTag(Entity entity, EntityRenderState renderState,
			float partialTick, CallbackInfo ci) {
		EnhancedNameTagRenderer.extract(entity, renderState, partialTick);
	}

	@Inject(
		method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V",
		at = @At("TAIL"),
		require = 0
	)
	private void orqol$appendEnhancedNameTag(EntityRenderState renderState, PoseStack poseStack,
			SubmitNodeCollector submitNodeCollector, CameraRenderState cameraRenderState,
			int offset, CallbackInfo ci) {
		EnhancedNameTagRenderer.appendExtraLines(renderState, poseStack, submitNodeCollector, cameraRenderState, offset);
	}
}
