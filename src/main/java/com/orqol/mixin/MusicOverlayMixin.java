package com.orqol.mixin;

import com.orqol.music.MusicImport;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the music-import status after the current screen.
 *
 * <p>The sheet composer is a server dialog that covers the chat/HUD, so chat feedback is invisible
 * while the import runs. Injecting after the screen's own extraction puts the banner above the
 * dialog panel.
 */
@Mixin(Screen.class)
public abstract class MusicOverlayMixin {

	@Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("TAIL"), require = 0)
	private void orqol$musicOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick, CallbackInfo ci) {
		MusicImport.renderOverlay(graphics);
	}
}
