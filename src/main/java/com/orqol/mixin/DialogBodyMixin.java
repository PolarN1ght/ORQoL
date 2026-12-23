package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.body.PlainMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Translates the body text of a server sent dialog.
 *
 * <p>The dialog screen splits the body into lines and draws them as {@code FormattedCharSequence}s, so
 * this accessor is the last point where the text is still a Component that can be rewritten.
 */
@Mixin(PlainMessage.class)
public abstract class DialogBodyMixin {
	@Inject(method = "contents", at = @At("RETURN"), cancellable = true)
	private void orqol$translateContents(CallbackInfoReturnable<Component> cir) {
		Component original = cir.getReturnValue();
		Component translated = Lang.translateDialogComponent(original);
		if (translated != original) {
			cir.setReturnValue(translated);
		}
	}
}
