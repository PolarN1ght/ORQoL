package com.orqol.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 没有打开任何界面时，请求确认窗画在 HUD 之上。 */
@Mixin(Hud.class)
public abstract class HudOverlayMixin {
	@Inject(method = "extractRenderState", at = @At("TAIL"), require = 0)
	private void orqol$requestOverlay(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.gui == null || minecraft.gui.screen() != null) {
			return;
		}
		com.orqol.gui.RequestConfirmScreen.renderOverlay(graphics, -1, -1);
	}
}
