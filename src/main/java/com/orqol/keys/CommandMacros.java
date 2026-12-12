package com.orqol.keys;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One key press = one server command.
 *
 * <p>Origin Realms drives most of its UI through commands ({@code /navigator}, {@code /gesture},
 * {@code /spawn}, {@code /realm tp}). The original mods bound a few of those to raw keys; here each
 * macro is a real {@link KeyMapping}, so the keys appear in Options &rarr; Controls &rarr; Key Binds
 * under their own "ORQoL" category and can be rebound like anything else. The command text itself
 * lives in {@code config/orqol.json} and can be changed in game with {@code /orqol macro set}.
 */
public final class CommandMacros {
	private static final Map<String, String> DEFAULTS = new LinkedHashMap<>();
	private static final Map<String, Integer> DEFAULT_KEYS = new LinkedHashMap<>();
	private static final Map<String, KeyMapping> MAPPINGS = new LinkedHashMap<>();

	static {
		DEFAULTS.put("navigator", "navigator");
		DEFAULTS.put("gesture", "gesture");
		DEFAULTS.put("spawn", "spawn");
		DEFAULTS.put("realm", "realm tp");

		DEFAULT_KEYS.put("navigator", InputConstants.KEY_N);
		DEFAULT_KEYS.put("gesture", InputConstants.KEY_G);
		DEFAULT_KEYS.put("spawn", InputConstants.KEY_H);
		DEFAULT_KEYS.put("realm", InputConstants.KEY_R);
	}

	private CommandMacros() {
	}

	public static void register() {
		KeyMapping.Category category = KeyCategories.main();
		for (Map.Entry<String, String> entry : DEFAULTS.entrySet()) {
			String id = entry.getKey();
			KeyMapping mapping = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.orqol." + id,
				InputConstants.Type.KEYBOARD, DEFAULT_KEYS.get(id), category));
			MAPPINGS.put(id, mapping);
		}
	}

	/** Called every client tick; fires at most one macro per binding press. */
	public static void tick(Minecraft client) {
		OrqolConfig config = OrqolConfig.get();
		if (!config.commandMacrosEnabled || client.player == null) {
			return;
		}
		for (Map.Entry<String, KeyMapping> entry : MAPPINGS.entrySet()) {
			if (entry.getValue().consumeClick()) {
				send(client, command(config, entry.getKey()));
			}
		}
	}

	private static void send(Minecraft client, String command) {
		String text = command == null ? "" : command.trim();
		while (text.startsWith("/")) {
			text = text.substring(1);
		}
		if (text.isEmpty() || client.player == null || client.player.connection == null) {
			return;
		}
		client.player.connection.sendCommand(text);
		OrQol.LOGGER.debug("[ORQoL] macro sent /{}", text);
	}

	/** Command for a macro id, falling back to the built-in default when the config entry is blank. */
	public static String command(OrqolConfig config, String id) {
		String configured = config.commandMacros == null ? null : config.commandMacros.get(id);
		if (configured == null || configured.isBlank()) {
			return DEFAULTS.getOrDefault(id, "");
		}
		return configured;
	}

	public static Map<String, String> defaults() {
		return DEFAULTS;
	}

	public static Map<String, KeyMapping> mappings() {
		return MAPPINGS;
	}
}
