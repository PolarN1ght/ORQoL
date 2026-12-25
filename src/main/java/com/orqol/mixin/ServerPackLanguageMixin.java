package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.orqol.lang.ServerPackLanguage;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;
import java.util.Map;

/** Preserve positional placeholders and component styles by translating before vanilla formatting. */
@Mixin(ClientLanguage.class)
public abstract class ServerPackLanguageMixin {
	@Unique private Map<String, String> orqol$uiTranslations = Map.of();

	@ModifyReturnValue(method = "loadFrom", at = @At("RETURN"))
	private static ClientLanguage orqol$rememberUiPack(ClientLanguage language, ResourceManager manager,
			List<String> languages, boolean rtl) {
		if (languages.contains("zh_cn")) {
			((ServerPackLanguageMixin) (Object) language).orqol$uiTranslations = ServerPackLanguage.uiTranslations(manager);
		}
		return language;
	}

	@ModifyReturnValue(method = "getOrDefault", at = @At("RETURN"))
	private String orqol$serverTranslation(String original, String key, String fallback) {
		if (key != null && original != null && original.equals(orqol$uiTranslations.get(key))) return original;
		String translated = ServerPackLanguage.lookup(key);
		return translated == null ? original : translated;
	}

	@ModifyReturnValue(method = "has", at = @At("RETURN"))
	private boolean orqol$hasServerTranslation(boolean original, String key) {
		return original || ServerPackLanguage.lookup(key) != null;
	}
}
