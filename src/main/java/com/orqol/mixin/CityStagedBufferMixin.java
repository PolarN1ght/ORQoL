package com.orqol.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.orqol.render.CityItemDraw;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Read vanilla's own live draw, never store a builder in OR+. */
@Mixin(StagedVertexBuffer.class)
public abstract class CityStagedBufferMixin implements CityItemDraw.Live {
	@Shadow private StagedVertexBuffer.Draw lastBuildingDraw;
	@Shadow private BufferBuilder lastVertexBuilder;
	@Shadow private GpuBuffer currentVertexBuffer;

	@Override
	public BufferBuilder orqol$activeBuilder(StagedVertexBuffer.Draw draw) {
		// 26.3 getVertexBuilder first rejects upload, then checks exact Draw identity.
		// finishLastVertexBuilder clears both fields, including on a group switch.
		return currentVertexBuffer == null && draw != null && draw == lastBuildingDraw
			? lastVertexBuilder : null;
	}
}
