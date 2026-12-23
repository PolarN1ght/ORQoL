package com.orqol.mixin;

import com.orqol.stash.CropStars;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws the crop-quality star immediately after an item stack is extracted. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class GuiItemStashMixin {
	@Inject(
		method = "item(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;"
			+ "Lnet/minecraft/world/item/ItemStack;III)V",
		at = @At("RETURN"),
		require = 0
	)
	private void orqol$cropStar(LivingEntity owner, Level level, ItemStack stack, int x, int y, int seed,
			CallbackInfo ci) {
		CropStars.render((GuiGraphicsExtractor) (Object) this, stack, x, y);
	}
}
