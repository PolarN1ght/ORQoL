package com.orqol.mixin;

import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import net.minecraft.network.syncher.EntityDataAccessor;
import com.linguafranca.TextTranslator;
import com.orqol.lang.Lang;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Translate whole rows before vanilla builds its text and line caches. */
@Mixin(Display.TextDisplay.class)
public abstract class TextDisplayTranslateMixin {
	@Shadow @Final private static EntityDataAccessor<Component> DATA_TEXT_ID;

	@Inject(method = "getText", at = @At("RETURN"), cancellable = true, require = 0)
	private void orqol$text(CallbackInfoReturnable<Component> cir) {
		if (!Lang.translationOn()) {
			return;
		}
		Component original = cir.getReturnValue();
		if (original == null) {
			return;
		}
		try {
			Display.TextDisplay display = (Display.TextDisplay)(Object)this;
			if (!display.level().isClientSide()) return;
			Component out = TextTranslator.worldDisplay(original, () ->
				net.minecraft.client.Minecraft.getInstance().execute(() -> {
					// Only invalidate the same live sign. Vanilla rebuilds both caches next tick.
					if (!display.isRemoved() && display.getEntityData().get(DATA_TEXT_ID) == original)
						display.onSyncedDataUpdated(DATA_TEXT_ID);
				}));
			if (out != original) cir.setReturnValue(out);
		} catch (Throwable ignored) {
			// 任何异常都退回原文：宁可显示英文，也不要把世界文字弄没。
		}
	}
}
