package com.orqol.mixin;

import com.orqol.debug.UiProbe;
import com.orqol.render.overlay.ContainerTitleOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 容器界面：整个 {@code extractLabels} 期间打开 {@link ContainerTitleOverlay} 的上下文窗口。
 *
 * <p>LF 是在 title 那一次 {@code text(...)} 调用前后开窗；26.3 里 ordinal 目标容易失配，
 * 这里改成整段 labels 期间开窗——窗口内只看绘制文本，其它控件不参与。
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerTitleProbeMixin {
	@Inject(method = "extractLabels", at = @At("HEAD"), require = 0)
	private void orqol$enterLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		ContainerTitleOverlay.enter();
		try {
			UiProbe.dump("container-title", ((AbstractContainerScreen<?>) (Object) this).getTitle());
			org.slf4j.LoggerFactory.getLogger("ORQoL/Title").debug(
				"[容器标题] enter title=\"{}\"",
				((AbstractContainerScreen<?>) (Object) this).getTitle().getString());
		} catch (Throwable ignored) {
		}
	}

	@Inject(method = "extractLabels", at = @At("RETURN"), require = 0)
	private void orqol$exitLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		ContainerTitleOverlay.exit();
		ContainerTitleOverlay.reset();
	}
}