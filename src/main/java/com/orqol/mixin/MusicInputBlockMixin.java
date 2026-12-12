package com.orqol.mixin;

import com.orqol.music.MusicImport;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Swallows mouse input while the music importer is writing, so an accidental click on the sheet
 * grid, Clear or Sign cannot interrupt or corrupt the import. Escape still closes the dialog.
 *
 * <p>Targets the concrete {@link Screen} class (not the input interface) and uses {@code require=0}:
 * if a future client moves these handlers, the guard simply stops working instead of failing to
 * launch.
 */
@Mixin(Screen.class)
public abstract class MusicInputBlockMixin {

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$blockClick(MouseButtonEvent event, boolean doubleClick,
			CallbackInfoReturnable<Boolean> cir) {
		if (MusicImport.isRunning()) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$blockRelease(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (MusicImport.isRunning()) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$blockScroll(double mouseX, double mouseY, double horizontal, double vertical,
			CallbackInfoReturnable<Boolean> cir) {
		if (MusicImport.isRunning()) {
			cir.setReturnValue(true);
		}
	}
}
