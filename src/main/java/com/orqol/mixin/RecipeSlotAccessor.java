package com.orqol.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractContainerScreen.class)
public interface RecipeSlotAccessor {

	@Invoker("getHoveredSlot")
	Slot orqol$slotAt(double x, double y);
}
