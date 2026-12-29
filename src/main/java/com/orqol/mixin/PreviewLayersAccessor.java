package com.orqol.mixin;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.class)
public interface PreviewLayersAccessor {
	@Accessor("activeLayerCount") int orqol$layerCount();
	@Accessor("layers") ItemStackRenderState.LayerRenderState[] orqol$layers();
}
