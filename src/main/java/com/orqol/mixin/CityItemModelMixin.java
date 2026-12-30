package com.orqol.mixin;

import com.orqol.render.CityDisplayCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.item.RangeSelectItemModel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Reuse only the binary search on a baked model's private final threshold table.
 * Property evaluation, random seed, child update and every layer still run per pass. */
@Mixin(value = RangeSelectItemModel.class, priority = 900)
public abstract class CityItemModelMixin {
	@Unique private final Object orqol$selector = new Object();

	@Shadow private static int lastIndexLessOrEqual(float[] table, float value) {
		throw new AssertionError();
	}

	@Redirect(method = "update", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/item/RangeSelectItemModel;lastIndexLessOrEqual([FF)I"))
	private int orqol$modelBranch(float[] table, float value, ItemStackRenderState state,
			ItemStack stack, ItemModelResolver resolver, ItemDisplayContext context, ClientLevel level,
			ItemOwner owner, int seed) {
		if (table.length >= 32 && Float.isFinite(value) && owner instanceof Display.ItemDisplay display) {
			CityDisplayCache cache = CityDisplayCache.forBounds(display);
			if (cache != null) {
				long frame = CityDisplayCache.activeFrame();
				int index = cache.modelBranch(orqol$selector, value, frame);
				if (index != Integer.MIN_VALUE) return index;
				index = lastIndexLessOrEqual(table, value);
				cache.rememberBranch(orqol$selector, value, frame, index);
				return index;
			}
		}
		return lastIndexLessOrEqual(table, value);
	}
}
