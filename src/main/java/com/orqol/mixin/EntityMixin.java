package com.orqol.mixin;

import com.orqol.api.ModelBoxCache;
import com.orqol.api.OrqolCullBox;
import com.orqol.api.OrqolEntity;
import com.orqol.config.OrqolConfig;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityMixin implements OrqolEntity, OrqolCullBox {
	@Shadow
	public int tickCount;

	@Shadow
	protected abstract boolean getSharedFlag(int flag);

	@Shadow @Final protected static EntityDataAccessor<Byte> DATA_SHARED_FLAGS_ID;
	@Shadow @Final private static EntityDataAccessor<Boolean> DATA_CUSTOM_NAME_VISIBLE;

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
		// A reused display or a late pack/location update can precede the first extraction.
		if (this.orqol$cullingBox != null && (Object) this instanceof Display.ItemDisplay display
				&& com.orqol.render.CityTrain.isPart(display)) return null;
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

	// 原版物品展示实体的两个标记只来自同步数据。其它实体可能覆盖 getSharedFlag，
	// 继续按 tick 刷新。即使暂时关掉缓存，也要接收失效通知。
	@Unique
	private int orqol$visibilityEpoch() {
		return ((Object) this).getClass() == Display.ItemDisplay.class ? 0 : this.tickCount;
	}

	@Inject(method = "onSyncedDataUpdated(Lnet/minecraft/network/syncher/EntityDataAccessor;)V",
		at = @At("HEAD"), require = 1)
	private void orqol$invalidateVisibility(EntityDataAccessor<?> key, CallbackInfo ci) {
		if (DATA_SHARED_FLAGS_ID.equals(key)) {
			this.orqol$glowCacheTick = Integer.MIN_VALUE;
		} else if (DATA_CUSTOM_NAME_VISIBLE.equals(key)) {
			this.orqol$nameCacheTick = Integer.MIN_VALUE;
		}
	}

	@Unique
	private static boolean orqol$losslessCacheEnabled() {
		OrqolConfig config = OrqolConfig.get();
		return (config.mainCityLosslessOptimization && config.losslessEntityCache)
			|| config.mainCityPerformanceActive();
	}

	@Redirect(method = "isCurrentlyGlowing", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/Entity;getSharedFlag(I)Z"), require = 0)
	private boolean orqol$cachedGlowing(Entity self, int flag) {
		if (!orqol$losslessCacheEnabled()) {
			return this.getSharedFlag(flag);
		}
		int tick = orqol$visibilityEpoch();
		if (this.orqol$glowCacheTick == tick) {
			return this.orqol$glowCacheValue;
		}
		boolean value = this.getSharedFlag(flag);
		this.orqol$glowCacheTick = tick;
		this.orqol$glowCacheValue = value;
		return value;
	}

	@Redirect(method = "isCustomNameVisible", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/syncher/SynchedEntityData;get(Lnet/minecraft/network/syncher/EntityDataAccessor;)Ljava/lang/Object;"),
		require = 0)
	private Object orqol$cachedCustomNameVisible(SynchedEntityData data, EntityDataAccessor<?> accessor) {
		if (!orqol$losslessCacheEnabled()) {
			return data.get(accessor);
		}
		int tick = orqol$visibilityEpoch();
		if (this.orqol$nameCacheTick == tick) {
			return Boolean.valueOf(this.orqol$nameCacheValue);
		}
		Object value = data.get(accessor);
		this.orqol$nameCacheValue = value instanceof Boolean visible && visible;
		this.orqol$nameCacheTick = tick;
		return value;
	}
}
