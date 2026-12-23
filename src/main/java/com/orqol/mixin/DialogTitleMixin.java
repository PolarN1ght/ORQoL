package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.CommonDialogData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Translates the title of a server sent dialog.
 *
 * <p>Origin Realms' NPC dialogue uses vanilla's dialog system (26.3 ships
 * {@code ClientboundShowDialogPacket} and {@code DialogScreen}): the title, the body and every button
 * label are Components carried by these records. They never pass through the drawing hooks that cover
 * chat, tooltips and the boss bar, and the screen splits the body into {@code FormattedCharSequence}s
 * before drawing, so the draw seam cannot translate them either - the accessor is the last place where
 * the text is still a Component.
 */
@Mixin(CommonDialogData.class)
public abstract class DialogTitleMixin {
	@Inject(method = "title", at = @At("RETURN"), cancellable = true)
	private void orqol$translateTitle(CallbackInfoReturnable<Component> cir) {
		Component original = cir.getReturnValue();
		Component translated = Lang.translateDialogComponent(original);
		if (translated != original) {
			cir.setReturnValue(translated);
		}
	}

	@Inject(method = "externalTitle", at = @At("RETURN"), cancellable = true)
	private void orqol$translateExternalTitle(CallbackInfoReturnable<java.util.Optional<Component>> cir) {
		java.util.Optional<Component> original = cir.getReturnValue();
		if (original == null || original.isEmpty()) {
			return;
		}
		Component translated = Lang.translateDialogComponent(original.get());
		if (translated != original.get()) {
			cir.setReturnValue(java.util.Optional.of(translated));
		}
	}
}
