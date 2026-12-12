package com.orqol.mixin;

import com.orqol.keys.TextHotkeys;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lets the scanning / dumping hotkeys work while a screen has keyboard focus.
 *
 * <p>Vanilla only polls key bindings while no screen is open, so without this the ORQoL keys do
 * nothing exactly when they are useful - inside a container or the achievement panel, where no command
 * can be typed. The press is consumed so the screen does not also react to it, and typing into a text
 * box is never intercepted.
 */
@Mixin(Screen.class)
public abstract class ScreenHotkeyMixin {
	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
	private void orqol$hotkeysInScreens(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (((Screen) (Object) this).getFocused() instanceof EditBox) {
			return;
		}
		if (TextHotkeys.handleScreenKey(event)) {
			cir.setReturnValue(true);
		}
	}
}
