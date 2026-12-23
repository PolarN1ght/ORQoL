package com.orqol.api;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Implemented on {@link net.minecraft.client.renderer.entity.state.EntityRenderState}. */
public interface OrqolRenderState {
	ItemStackRenderState orqol$getBackItemState();

	/** 服务端 enhanced 多行名牌；没有数据时为 null。 */
	List<Component> orqol$getNameTagLines();

	void orqol$setNameTagLines(List<Component> lines);

	/** 多行名牌第一行的挂点（已叠加服务端偏移）。 */
	Vec3 orqol$getNameTagBase();

	void orqol$setNameTagBase(Vec3 base);
}
