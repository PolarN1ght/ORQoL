package com.orqol.stash;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.orqol.client.CustomBlockItemPredictor;
import com.orqol.config.OrqolConfig;
import com.orqol.hud.RocketBootsData;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * "Gesture Lore": tell the player whether a gesture token is already owned.
 *
 * <p>Ownership is read from the server's tab completions for {@code /gesture } (the same source
 * OR Stash uses); no OR Stash account or web API is involved.
 */
final class GestureLore {
	private static final long REFRESH_INTERVAL_MS = 30_000L;
	private static final Set<Integer> KNOWN_GESTURE_TOKEN_MODELS = Set.of(6283, 6284, 6285, 6286, 6287);
	private static final Set<Character> TOKEN_TAGS = Set.of(
		'\uA472', '\uA473', '\uA474', '\uA475', '\uA476', '\uA477', '\uA478');

	private static volatile Set<String> owned = Set.of();
	private static volatile boolean available;
	private static volatile long lastRequest;
	private static volatile ClientPacketListener lastConnection;

	private GestureLore() {
	}

	static Component line(ItemStack stack, List<Component> lines) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		if (!StashGate.active(OrqolConfig.get().gestureLore)) {
			return null;
		}
		if (!isGestureToken(stack)) {
			return null;
		}
		refresh();
		if (!available) {
			return null;
		}
		String name = gestureName(stack);
		if (name.isEmpty()) {
			return null;
		}
		return TooltipSupport.ownership(owned.contains(name));
	}

	static boolean isGestureToken(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return false;
		}
		String raw = TooltipSupport.rawItemName(stack);
		String lower = raw.toLowerCase(Locale.ROOT);
		if (lower.endsWith(" gesture") || lower.equals("gesture")) {
			return true;
		}
		String polymer = CustomBlockItemPredictor.polymerId(stack);
		if (polymer != null && polymer.toLowerCase(Locale.ROOT).contains("gesture")) {
			return true;
		}
		Float model = RocketBootsData.customModelData(stack);
		return model != null && KNOWN_GESTURE_TOKEN_MODELS.contains(Math.round(model));
	}

	/** "Gangnam Style Gesture" -> "gangnam style". */
	static String gestureName(ItemStack stack) {
		String name = TooltipSupport.rawItemName(stack);
		StringBuilder clean = new StringBuilder(name.length());
		for (int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			if (c == '[' || c == ']' || TOKEN_TAGS.contains(c)) {
				continue;
			}
			clean.append(c);
		}
		String result = clean.toString().trim().replaceAll("\\s+", " ");
		result = result.replaceAll("(?i)\\s+gesture$", "").trim();
		return result.toLowerCase(Locale.ROOT);
	}

	private static void refresh() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.player == null) {
			return;
		}
		ClientPacketListener connection = minecraft.player.connection;
		if (connection == null) {
			return;
		}
		if (connection != lastConnection) {
			lastConnection = connection;
			owned = Set.of();
			available = false;
			lastRequest = 0L;
		}
		long now = System.currentTimeMillis();
		if (now - lastRequest < REFRESH_INTERVAL_MS) {
			return;
		}
		lastRequest = now;
		try {
			CommandDispatcher<ClientSuggestionProvider> dispatcher = connection.getCommands();
			if (dispatcher == null || dispatcher.getRoot().getChild("gesture") == null) {
				available = false;
				return;
			}
			ClientSuggestionProvider provider = connection.getSuggestionsProvider();
			ParseResults<ClientSuggestionProvider> parse = dispatcher.parse("gesture ", provider);
			CompletableFuture<Suggestions> future = dispatcher.getCompletionSuggestions(parse, 8);
			future.whenComplete((suggestions, error) -> {
				if (error != null || suggestions == null) {
					available = false;
					return;
				}
				Set<String> names = new HashSet<>();
				for (Suggestion suggestion : suggestions.getList()) {
					String text = suggestion.getText().replace("_", " ").toLowerCase(Locale.ROOT);
					if (!text.isBlank()) {
						names.add(text);
					}
				}
				owned = Set.copyOf(names);
				available = true;
			});
		} catch (Throwable t) {
			available = false;
		}
	}
}
