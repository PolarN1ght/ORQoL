package com.orqol.mixin;

import com.orqol.api.ModelBoxCache;
import com.orqol.api.OrqolCullBox;
import com.orqol.api.OrqolEntity;
import com.orqol.config.OrqolConfig;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Entity.class)
public abstract class EntityMixin implements OrqolEntity, OrqolCullBox {
	@Shadow
	public int tickCount;

	@Shadow
	protected abstract boolean getSharedFlag(int flag);

	@Unique
	private ItemStack orqol$backItem;

	@Unique
	private AABB orqol$cullingBox;

	@Unique
	private ModelBoxCache orqol$modelBoxCache;

	@Unique
	private int orqol$glowCacheTick = Integer.MIN_VALUE;

	@Unique
	private boolean orqol$glowCacheValue;

	@Unique
	private int orqol$nameCacheTick = Integer.MIN_VALUE;

	@Unique
	private boolean orqol$nameCacheValue;

	@Override
	public ItemStack orqol$getBackItem() {
		return this.orqol$backItem;
	}

	@Override
	public void orqol$setBackItem(ItemStack stack) {
		this.orqol$backItem = stack;
	}

	@Override
	public AABB orqol$cullingBox() {
		return this.orqol$cullingBox;
	}

	@Override
	public void orqol$setCullingBox(AABB box) {
		this.orqol$cullingBox = box;
	}

	@Override
	public ModelBoxCache orqol$modelBoxCache() {
		return this.orqol$modelBoxCache;
	}

	@Override
	public void orqol$setModelBoxCache(ModelBoxCache cache) {
		this.orqol$modelBoxCache = cache;
	}

	/**
	 * 主城性能模式与主城无损优化的 B 共用：值为 true 时按 tick 缓存这几个每帧重复读取的同步数据。
	 */
	@Unique
	private static boolean orqol$losslessCacheEnabled() {
		OrqolConfig config = OrqolConfig.get();
		return config.mainCityPerformanceMode
			|| (config.mainCityLosslessOptimization && config.losslessEntityCache);
	}

	/**
	 * 主城性能模式 / 主城无损优化：Sodium 可见性检查每帧对每个实体读取 glowing 标记。标记在一
	 * tick 内不会变化，按 tickCount 缓存可以避开每帧的 SynchedEntityData 查找。
	 */
	@Redirect(method = "isCurrentlyGlowing", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/Entity;getSharedFlag(I)Z"), require = 0)
	private boolean orqol$cachedGlowing(Entity self, int flag) {
		if (!orqol$losslessCacheEnabled()) {
			return this.getSharedFlag(flag);
		}
		int tick = this.tickCount;
		if (this.orqol$glowCacheTick == tick) {
			return this.orqol$glowCacheValue;
		}
		boolean value = this.getSharedFlag(flag);
		this.orqol$glowCacheTick = tick;
		this.orqol$glowCacheValue = value;
		return value;
	}

	/** 同上：每帧的 isCustomNameVisible 检查按 tickCount 缓存。 */
	@Redirect(method = "isCustomNameVisible", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/syncher/SynchedEntityData;get(Lnet/minecraft/network/syncher/EntityDataAccessor;)Ljava/lang/Object;"),
		require = 0)
	private Object orqol$cachedCustomNameVisible(SynchedEntityData data, EntityDataAccessor<?> accessor) {
		if (!orqol$losslessCacheEnabled()) {
			return data.get(accessor);
		}
		int tick = this.tickCount;
		if (this.orqol$nameCacheTick == tick) {
			return Boolean.valueOf(this.orqol$nameCacheValue);
		}
		Object value = data.get(accessor);
		this.orqol$nameCacheValue = value instanceof Boolean visible && visible;
		this.orqol$nameCacheTick = tick;
		return value;
	}
}
