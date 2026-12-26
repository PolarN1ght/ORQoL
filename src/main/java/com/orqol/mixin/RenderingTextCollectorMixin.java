package com.orqol.mixin;

import com.linguafranca.DialogOverlay;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 拦截 {@code GuiGraphicsExtractor$RenderingTextCollector.accept}，
 * 在 {@code DialogScreen}（如 Origin Realms 乐谱作曲台 {@code dialogs/composer}）内零偏移翻译文本与按钮。
 */
@Mixin(targets = "net.minecraft.client.gui.GuiGraphicsExtractor$RenderingTextCollector")
public abstract class RenderingTextCollectorMixin {
    private static final String ACCEPT_FCS =
            "accept(Lnet/minecraft/client/gui/TextAlignment;II"
                    + "Lnet/minecraft/client/gui/ActiveTextCollector$Parameters;"
                    + "Lnet/minecraft/util/FormattedCharSequence;)V";

    @Inject(method = ACCEPT_FCS, at = @At("HEAD"), cancellable = true, require = 0)
    private void lingua$dialogText(
            TextAlignment align,
            int x,
            int y,
            ActiveTextCollector.Parameters params,
            FormattedCharSequence seq,
            CallbackInfo ci
    ) {
        if (DialogOverlay.tryRenderDialogText(
                (ActiveTextCollector) (Object) this, align, x, y, params, seq)) {
            ci.cancel();
        }
    }
}
