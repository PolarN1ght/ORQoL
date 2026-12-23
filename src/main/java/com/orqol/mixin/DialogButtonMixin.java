package com.orqol.mixin;

import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.CommonButtonData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Translates the button labels and tooltips of a server sent dialog (see {@link DialogTitleMixin}). */
@Mixin(CommonButtonData.class)
public abstract class DialogButtonMixin {
	@Inject(method = "label", at = @At("RETURN"), cancellable = true)
	private void orqol$translateLabel(CallbackInfoReturnable<Component> cir) {
		Component original = cir.getReturnValue();
		Component translated = Lang.translateDialogComponent(original);
		if (translated != original) {
			cir.setReturnValue(translated);
		}
	}

	@Inject(method = "tooltip", at = @At("RETURN"), cancellable = true)
	private void orqol$translateTooltip(CallbackInfoReturnable<java.util.Optional<Component>> cir) {
		java.util.Optional<Component> original = cir.getReturnValue();
		if (original == null || original.isEmpty()) {
			return;
		}
		Component translated = Lang.translate(original.get());
		if (translated != original.get()) {
			cir.setReturnValue(java.util.Optional.of(translated));
		}
	}
}
