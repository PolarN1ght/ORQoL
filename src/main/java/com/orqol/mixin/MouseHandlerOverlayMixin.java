package com.orqol.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 请求确认窗的点击拦截：浮层按钮优先于当前界面接收点击。 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerOverlayMixin {
	@Inject(method = "onButton", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$requestClick(long window, net.minecraft.client.input.MouseButtonInfo button, int action,
			CallbackInfo ci) {
		if (action != 1) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.getWindow() == null) {
			return;
		}
		MouseHandler self = (MouseHandler) (Object) this;
		double mx = self.getScaledXPos(minecraft.getWindow());
		double my = self.getScaledYPos(minecraft.getWindow());
		if (com.orqol.gui.RequestConfirmScreen.handleClick(mx, my, button.button())
				|| com.orqol.crafting.RecipeLookup.mousePress(minecraft)) {
			ci.cancel();
		}
	}
}
