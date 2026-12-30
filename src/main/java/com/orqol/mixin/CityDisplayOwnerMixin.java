package com.orqol.mixin;

import com.orqol.render.CityDisplayCache;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Display.ItemDisplay.class)
public abstract class CityDisplayOwnerMixin implements CityDisplayCache.Owner {
	@Unique private CityDisplayCache orqol$geometry;

	@Override
	public CityDisplayCache orqol$displayCache() {
		if (orqol$geometry == null) orqol$geometry = new CityDisplayCache();
		return orqol$geometry;
	}
}
