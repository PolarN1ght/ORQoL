package com.orqol.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.orqol.render.CityItemDraw;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Leave Group's draw selection, ordering and batch boundaries intact. */
@Mixin(targets = "net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer$Group", priority = 900)
public abstract class CityDrawGroupMixin {
	@Redirect(method = "getVertexBuilder", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;getVertexBuilder(Lnet/minecraft/client/renderer/StagedVertexBuffer$Draw;)Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
	private VertexConsumer orqol$liveDraw(StagedVertexBuffer buffer, StagedVertexBuffer.Draw draw) {
		return CityItemDraw.builder(buffer, draw);
	}
}
