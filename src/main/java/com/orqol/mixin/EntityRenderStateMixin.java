package com.orqol.mixin;

import com.orqol.api.OrqolRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;

@Mixin(EntityRenderState.class)
public abstract class EntityRenderStateMixin implements OrqolRenderState {
	@Unique
	private final ItemStackRenderState orqol$backItemState = new ItemStackRenderState();
	@Unique
	private List<Component> orqol$nameTagLines;
	@Unique
	private Vec3 orqol$nameTagBase;

	@Override
	public ItemStackRenderState orqol$getBackItemState() {
		return this.orqol$backItemState;
	}

	@Override
	public List<Component> orqol$getNameTagLines() {
		return this.orqol$nameTagLines;
	}

	@Override
	public void orqol$setNameTagLines(List<Component> lines) {
		this.orqol$nameTagLines = lines;
	}

	@Override
	public Vec3 orqol$getNameTagBase() {
		return this.orqol$nameTagBase;
	}

	@Override
	public void orqol$setNameTagBase(Vec3 base) {
		this.orqol$nameTagBase = base;
	}
}
