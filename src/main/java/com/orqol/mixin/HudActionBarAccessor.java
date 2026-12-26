package com.orqol.mixin;

import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the same live message and lifetime as Hud.extractOverlayMessage. */
@Mixin(Hud.class)
public interface HudActionBarAccessor {
	@Accessor("overlayMessageString")
	Component orqol$actionBar();

	@Accessor("overlayMessageTime")
	int orqol$actionBarTicks();
}
