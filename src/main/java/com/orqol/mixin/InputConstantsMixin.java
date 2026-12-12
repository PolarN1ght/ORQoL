package com.orqol.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Guards the 26.3 "unbound key" crash.
 *
 * <p>{@code KeyMapping.setAll()} (called when the mouse is grabbed, e.g. on entering a world) feeds
 * every binding's raw key code into {@code InputConstants.isKeyDown(int)}, which indexes the SDL
 * keyboard-state buffer without bounds checking. A binding whose key is {@code -1} — the value of
 * {@link InputConstants#UNKNOWN}, i.e. any key the player unbound — therefore throws
 * {@code IndexOutOfBoundsException} and takes the game down. Reporting "not pressed" for negative
 * codes is what the caller means anyway.
 */
@Mixin(InputConstants.class)
public abstract class InputConstantsMixin {
	@Inject(method = "isKeyDown(I)Z", at = @At("HEAD"), cancellable = true, require = 0)
	private static void orqol$guardUnboundKey(int key, CallbackInfoReturnable<Boolean> cir) {
		if (key < 0) {
			cir.setReturnValue(false);
		}
	}
}
