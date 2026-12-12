package com.orqol.mixin;

import com.linguafranca.BlockTooltipOverlay;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 标记 {@code Hud.extractTitle} 绘制 subtitle（ordinal=1，2x 缩放）的时机，
 * 让 {@link GuiTextTermMixin} 用 {@code @Inject} 接管服务器自定义多行提示框
 * （如 Origin Realms 的 {@code generated:block_tooltip/line*}），避免使用 {@code @Redirect}
 * 与其它 HUD 模组冲突。
 */
@Mixin(Hud.class)
public abstract class SubtitleTooltipMixin {
    private static final String EXTRACT_TITLE =
            "extractTitle(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V";
    private static final String TEXT_WITH_BACKDROP =
            "Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop("
                    + "Lnet/minecraft/client/gui/Font;"
                    + "Lnet/minecraft/network/chat/Component;IIII)V";

    @Inject(method = EXTRACT_TITLE,
            at = @At(value = "INVOKE", target = TEXT_WITH_BACKDROP, ordinal = 1),
            require = 0)
    private void lingua$beforeSubtitle(GuiGraphicsExtractor gfx, DeltaTracker delta, CallbackInfo ci) {
        BlockTooltipOverlay.enterSubtitle();
    }

    @Inject(method = EXTRACT_TITLE,
            at = @At(value = "INVOKE", target = TEXT_WITH_BACKDROP, ordinal = 1, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$afterSubtitle(GuiGraphicsExtractor gfx, DeltaTracker delta, CallbackInfo ci) {
        BlockTooltipOverlay.exitSubtitle();
    }

    @Inject(method = EXTRACT_TITLE, at = @At("RETURN"), require = 0)
    private void lingua$finishTitle(GuiGraphicsExtractor gfx, DeltaTracker delta, CallbackInfo ci) {
        BlockTooltipOverlay.resetSubtitleDepth();
    }
}
