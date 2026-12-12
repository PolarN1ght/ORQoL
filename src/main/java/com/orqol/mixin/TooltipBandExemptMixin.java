package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 标记「正在画 tooltip」。
 *
 * <p>标题带规则（见 {@link Lang#inTitleBand(int)}）会把容器界面顶部的文字锁成英文，
 * 但 tooltip 是跟着鼠标走的，悬停第一行物品时它会压在面板顶边以上，被误当成标题。
 * 这个 mixin 只在 tooltip 绘制期间打开豁免标记，退出时关掉。
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class TooltipBandExemptMixin {
	@Inject(method = "tooltip", at = @At("HEAD"))
	private void orqol$beginTooltip(Font font, java.util.List<ClientTooltipComponent> components,
			int mouseX, int mouseY, ClientTooltipPositioner positioner, Identifier style,
			boolean bl, CallbackInfo ci) {
		Lang.beginTooltipDraw();
	}

	@Inject(method = "tooltip", at = @At("RETURN"))
	private void orqol$endTooltip(Font font, java.util.List<ClientTooltipComponent> components,
			int mouseX, int mouseY, ClientTooltipPositioner positioner, Identifier style,
			boolean bl, CallbackInfo ci) {
		Lang.endTooltipDraw();
	}
}
