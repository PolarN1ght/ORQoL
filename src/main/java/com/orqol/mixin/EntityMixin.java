package com.orqol.mixin;

import com.orqol.api.OrqolCullBox;
import com.orqol.api.OrqolEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Entity.class)
public abstract class EntityMixin implements OrqolEntity, OrqolCullBox {
	@Unique
	private ItemStack orqol$backItem;

	@Unique
	private AABB orqol$cullingBox;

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
}
