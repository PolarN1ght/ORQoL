package com.orqol.api;

import net.minecraft.world.item.ItemStack;

/** Implemented on {@link net.minecraft.world.entity.Entity} to store the Origin Realms back cosmetic. */
public interface OrqolEntity {
	ItemStack orqol$getBackItem();

	void orqol$setBackItem(ItemStack stack);
}
