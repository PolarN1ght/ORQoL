package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The dialog body is a {@code FocusableTextWidget} (a {@code MultiLineTextWidget}).
 * Translating the widget message here is a second, independent entry point in case
 * the server dialog record accessor hook is bypassed. It runs before
 * {@code FocusableTextWidget} measures its content, so the Chinese text is laid out.
 */
@Mixin(MultiLineTextWidget.class)
public abstract class MultiLineTextWidgetTranslateMixin {
	@Inject(method = "<init>(Lnet/minecraft/network/chat/Component;Lnet/minecraft/client/gui/Font;)V",
		at = @At("RETURN"))
	private void orqol$translateAfterCtor(Component message, Font font, CallbackInfo ci) {
		translateMessage();
	}

	@Inject(method = "<init>(IILnet/minecraft/network/chat/Component;Lnet/minecraft/client/gui/Font;)V",
		at = @At("RETURN"))
	private void orqol$translateAfterCtor(int x, int y, Component message, Font font, CallbackInfo ci) {
		translateMessage();
	}

	private void translateMessage() {
		MultiLineTextWidget self = (MultiLineTextWidget) (Object) this;
		Component original = self.getMessage();
		Component translated = Lang.translateDialogComponent(original);
		if (translated != original) {
			self.setMessage(translated);
		}
	}
}
