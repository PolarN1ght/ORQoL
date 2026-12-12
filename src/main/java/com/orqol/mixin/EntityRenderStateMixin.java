package com.orqol.mixin;

import com.orqol.api.OrqolRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderState.class)
public abstract class EntityRenderStateMixin implements OrqolRenderState {
	@Unique
	private final ItemStackRenderState orqol$backItemState = new ItemStackRenderState();

	@Override
	public ItemStackRenderState orqol$getBackItemState() {
		return this.orqol$backItemState;
	}
}
