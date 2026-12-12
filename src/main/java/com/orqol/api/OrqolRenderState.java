package com.orqol.api;

import net.minecraft.client.renderer.item.ItemStackRenderState;

/** Implemented on {@link net.minecraft.client.renderer.entity.state.EntityRenderState}. */
public interface OrqolRenderState {
	ItemStackRenderState orqol$getBackItemState();
}
