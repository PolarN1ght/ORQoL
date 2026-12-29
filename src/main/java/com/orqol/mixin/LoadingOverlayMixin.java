package com.orqol.mixin;

import com.orqol.gui.BeyondLoadingOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在原版 LoadingOverlay 完成本帧的进度计算、淡入淡出与 onFinish 生命周期后，用自己的 Beyond
 * 加载画面覆盖整个屏幕。放在 TAIL 而不是 HEAD，是为了不打断原版 currentProgress 更新与 overlay
 * 结束逻辑；关闭配置时原版画面不受影响。
 */
@Mixin(LoadingOverlay.class)
public abstract class LoadingOverlayMixin {
	@org.spongepowered.asm.mixin.Unique
	private boolean orqol$started;

	@Shadow
	private float currentProgress;

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void orqol$renderBeyondLoadingScreen(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick, CallbackInfo ci) {
		if (!orqol$started) {
			orqol$started = true;
			BeyondLoadingOverlay.beginLoad();
		}
		if (BeyondLoadingOverlay.enabled()) {
			BeyondLoadingOverlay.render(graphics, this.currentProgress);
		}
	}
}
