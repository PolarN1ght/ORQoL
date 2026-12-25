package com.orqol.lang;

import com.google.gson.JsonParser;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Keyed OR strings, separate from the literal dictionary and the global Minecraft language. */
public final class ServerPackLanguage {
	private static final Map<String, String> STRINGS = load();

	private ServerPackLanguage() {}

	public static boolean isUiPack(String id) {
		return id.contains("lingua-originrealms-ui-zh");
	}

	/** Snapshot only enabled resources when Minecraft builds a language. No pack I/O during drawing. */
	public static Map<String, String> uiTranslations(ResourceManager manager) {
		var result = new HashMap<String, String>();
		for (var file : manager.getResourceStack(Identifier.withDefaultNamespace("lang/zh_cn.json"))) {
			if (!isUiPack(file.sourcePackId())) continue;
			try (var reader = file.openAsReader()) {
				JsonParser.parseReader(reader).getAsJsonObject().entrySet().forEach(e -> {
					if (STRINGS.containsKey(e.getKey()) && e.getValue().isJsonPrimitive()) {
						String value = e.getValue().getAsString();
						if (!value.isBlank()) result.put(e.getKey(), value);
					}
				});
			} catch (Exception e) {
				OrQol.LOGGER.warn("[ORQoL] Cannot read enabled UI translations", e);
			}
		}
		return Map.copyOf(result);
	}

	private static Map<String, String> load() {
		try (var in = ServerPackLanguage.class.getResourceAsStream("/assets/orqol/originrealms_zh.json");
				var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
			var result = new HashMap<String, String>();
			JsonParser.parseReader(reader).getAsJsonObject().entrySet()
				.forEach(e -> result.put(e.getKey(), e.getValue().getAsString()));
			return Map.copyOf(result);
		} catch (Exception e) {
			OrQol.LOGGER.warn("[ORQoL] Cannot read Origin Realms language keys", e);
			return Map.of();
		}
	}

	public static String lookup(String key) {
		String text = key == null ? null : STRINGS.get(key);
		if (text == null || !OrqolGate.isOriginRealms()) return null;
		return Lang.translationOn() ? text : null;
	}

	/** TranslatableContents caches its decomposed text by Language identity. Refresh only languages. */
	public static void onToggle() {
		Minecraft client = Minecraft.getInstance();
		if (client == null || client.level == null || !OrqolGate.isOriginRealms()) return;
		try {
			client.getLanguageManager().onResourceManagerReload(client.getResourceManager());
		} catch (RuntimeException e) {
			OrQol.LOGGER.warn("[ORQoL] Could not refresh cached language components", e);
		}
	}
}
