package com.orqol.mixin;

import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes {@code Display#getViewRange} so the main-city performance mode can scale it without a per-call callback. */
@Mixin(Display.class)
public interface DisplayAccessor {
	@Invoker("getViewRange")
	float orqol$getViewRange();
}
