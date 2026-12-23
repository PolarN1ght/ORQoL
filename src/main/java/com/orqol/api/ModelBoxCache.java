package com.orqol.api;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

/**
 * 展示物模型包围盒缓存：{@code ItemStackRenderState.getModelBoundingBox()} 每次都要遍历
 * 模型顶点，主城每帧有上万个展示物，是剔除热路径里最大的一笔开销。
 *
 * <p>缓存以 ItemStack 实例为键，并带 tick TTL 与资源重载代次；任何一项不匹配就重新计算。
 */
public record ModelBoxCache(ItemStack stack, AABB box, int tick, int generation) {
}
