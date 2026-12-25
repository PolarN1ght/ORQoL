package com.orqol.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Guards against legacy negative keyboard codes.
 *
 * <p>{@code KeyMapping.setAll()} (called when the mouse is grabbed, e.g. on entering a world) feeds
 * every binding's raw key code into {@code InputConstants.isKeyDown(int)}, which indexes the SDL
 * keyboard-state buffer without bounds checking. A legacy binding whose key is {@code -1}
 * can throw {@code IndexOutOfBoundsException}. 26.3 uses {@link InputConstants#UNKNOWN}
 * for an unbound key. Keep this guard for negative codes from other sources.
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
