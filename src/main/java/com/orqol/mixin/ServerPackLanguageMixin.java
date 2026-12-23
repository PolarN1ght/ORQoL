package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.orqol.lang.ServerPackLanguage;
import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Preserve positional placeholders and component styles by translating before vanilla formatting. */
@Mixin(ClientLanguage.class)
public abstract class ServerPackLanguageMixin {
	@ModifyReturnValue(method = "getOrDefault", at = @At("RETURN"))
	private String orqol$serverTranslation(String original, String key, String fallback) {
		String translated = ServerPackLanguage.lookup(key);
		return translated == null ? original : translated;
	}

	@ModifyReturnValue(method = "has", at = @At("RETURN"))
	private boolean orqol$hasServerTranslation(boolean original, String key) {
		return original || ServerPackLanguage.lookup(key) != null;
	}
}
