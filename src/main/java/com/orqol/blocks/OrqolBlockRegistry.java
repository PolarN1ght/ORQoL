package com.orqol.blocks;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.orqol.OrQol;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Knowledge about Origin Realms' custom blocks, which the server builds out of vanilla note blocks
 * and tripwire. The upstream data file describes each custom block by the block state it uses, plus
 * whether players are supposed to be able to interact with it.
 *
 * <p>Bundled copy is used immediately; an optional refresh from the upstream asset repository runs
 * in the background, mirroring what Origins Enhanced did.
 */
public final class OrqolBlockRegistry {
	private static final String REMOTE_URL =
		"https://raw.githubusercontent.com/OriginsEnhanced/assets/master/originsenhanced/assets/data.json";
	private static final String BUNDLED_PATH = "/assets/orqol/remote/blocks.json";

	private static volatile Map<String, CustomBlock> blocks = Map.of();
	private static volatile boolean loaded;

	private OrqolBlockRegistry() {
	}

	public record CustomBlock(String name, boolean intractable, Map<String, Object> state) {
	}

	public static void bootstrap() {
		loadBundled();
		CompletableFuture.runAsync(OrqolBlockRegistry::refreshRemote);
	}

	private static void loadBundled() {
		try (var stream = OrqolBlockRegistry.class.getResourceAsStream(BUNDLED_PATH)) {
			if (stream == null) {
				OrQol.LOGGER.warn("[ORQoL] bundled custom block list is missing");
				return;
			}
			JsonObject root = new Gson().fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8), JsonObject.class);
			apply(root);
			loaded = true;
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] failed to read bundled custom block list", t);
		}
	}

	private static void refreshRemote() {
		HttpURLConnection connection = null;
		try {
			connection = (HttpURLConnection) URI.create(REMOTE_URL).toURL().openConnection();
			connection.setConnectTimeout(5000);
			connection.setReadTimeout(8000);
			connection.setRequestProperty("User-Agent", "orqol");
			if (connection.getResponseCode() != 200) {
				return;
			}
			JsonObject root;
			try (var reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
				root = new Gson().fromJson(reader, JsonObject.class);
			}
			if (root != null && root.has("blocks")) {
				apply(root);
				OrQol.LOGGER.info("[ORQoL] refreshed custom block list from upstream ({} entries)", blocks.size());
			}
		} catch (Throwable t) {
			OrQol.LOGGER.debug("[ORQoL] upstream custom block list unavailable: {}", t.toString());
		} finally {
			if (connection != null) {
				connection.disconnect();
			}
		}
	}

	private static void apply(JsonObject root) {
		Map<String, CustomBlock> parsed = new HashMap<>();
		if (root.has("blocks") && root.get("blocks").isJsonObject()) {
			for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("blocks").entrySet()) {
				JsonObject value = entry.getValue().getAsJsonObject();
				Map<String, Object> state = new HashMap<>();
				if (value.has("state") && value.get("state").isJsonObject()) {
					Gson gson = new Gson();
					for (Map.Entry<String, JsonElement> prop : value.getAsJsonObject("state").entrySet()) {
						state.put(prop.getKey(), gson.fromJson(prop.getValue(), Object.class));
					}
				}
				boolean intractable = value.has("intractable") && value.get("intractable").getAsBoolean();
				parsed.put(entry.getKey(), new CustomBlock(entry.getKey(), intractable, state));
			}
		}
		blocks = Map.copyOf(parsed);
		loaded = true;
	}

	public static int count() {
		return blocks.size();
	}

	/** Maps a live block state onto a described custom block, if any. */	public static Optional<CustomBlock> find(BlockState state) {
		if (!loaded) {
			return Optional.empty();
		}
		Map<String, Object> values = new HashMap<>();
		for (Property<?> property : state.getProperties()) {
			values.put(property.getName(), normalise(rawValue(state, property)));
		}
		for (CustomBlock candidate : blocks.values()) {
			if (!candidate.state().keySet().equals(values.keySet())) {
				continue;
			}
			boolean matched = true;
			for (var property : candidate.state().entrySet()) {
				Object expected = property.getValue();
				Object wanted = expected instanceof Double d ? Integer.valueOf(d.intValue()) : expected;
				if (!java.util.Objects.equals(values.get(property.getKey()), wanted)) {
					matched = false;
					break;
				}
			}
			if (matched) {
				return Optional.of(candidate);
			}
		}
		return Optional.empty();
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static Comparable<?> rawValue(BlockState state, Property<?> property) {
		return (Comparable<?>) state.getValue((Property) property);
	}

	private static Object normalise(Comparable<?> value) {
		if (value instanceof Enum<?> e) {
			return e.name();
		}
		return value;
	}
}
