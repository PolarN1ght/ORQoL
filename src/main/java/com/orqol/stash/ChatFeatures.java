package com.orqol.stash;

import com.orqol.config.OrqolConfig;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;

/** Chat-side OR Stash ports: indicator removal, party ping, streamer mode. */
public final class ChatFeatures {
	/** Origin Realms' party-chat channel prefix. */
	public static final char PARTY_CHAT = '\uA47A';
	private static final char[] STRIPPED_GLYPHS = {
		'\uf821', '\uf807', '\uf80a', '\uf808', '\uf801', '\n', '\r'
	};
	private static final Map<Component, Component> BOSS_CACHE = new IdentityHashMap<>();
	private static boolean loggedPartyPing;

	private ChatFeatures() {
	}

	/** Remove the grey / unread indicator next to a chat line. */
	public static GuiMessageTag removeIndicator(GuiMessageTag tag) {
		if (tag == null) {
			return null;
		}
		return StashGate.active(OrqolConfig.get().removeChatIndicators) ? null : tag;
	}

	/** True when a realm teleport chat line must be suppressed in streamer mode. */
	public static boolean shouldHideRealmTeleport(Component message) {
		if (message == null || !StashGate.active(OrqolConfig.get().streamerMode)) {
			return false;
		}
		String lower = message.getString().toLowerCase(Locale.ROOT);
		return (lower.contains("teleporting to") && lower.contains("realm"))
			|| (lower.contains("正在传送到") && lower.contains("领域"));
	}

	/** Play a pickup sound for someone else's party chat message. */
	public static void onMessage(Component message) {
		if (message == null || !StashGate.active(OrqolConfig.get().partyPing)) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft == null ? null : minecraft.player;
		if (player == null) {
			return;
		}
		String raw = stripGlyphs(message.getString());
		if (raw.isEmpty() || raw.charAt(0) != PARTY_CHAT) {
			return;
		}
		if (isOwnMessage(raw, player.getGameProfile().name())) {
			return;
		}
		player.playSound(SoundEvents.ITEM_PICKUP, 1.0F, 1.0F);
		if (!loggedPartyPing) {
			loggedPartyPing = true;
			com.orqol.OrQol.LOGGER.info("[ORQoL] 队伍消息提示音已触发");
		}
	}

	/** Hide the realm owner/name in a Boss bar title for streamer mode. */
	public static Component scrubBossName(Component name) {
		if (name == null || !StashGate.active(OrqolConfig.get().streamerMode)) {
			return name;
		}
		synchronized (BOSS_CACHE) {
			Component cached = BOSS_CACHE.get(name);
			if (cached != null) {
				return cached;
			}
		}
		String text = name.getString();
		String lower = text.toLowerCase(Locale.ROOT);
		if (!lower.contains("'s realm") && !lower.contains("’s realm")) {
			return name;
		}
		MutableComponent out = Component.empty();
		boolean removed = false;
		for (Component leaf : name.toFlatList()) {
			String leafText = leaf.getString().toLowerCase(Locale.ROOT);
			if (leafText.contains("'s realm") || leafText.contains("’s realm")) {
				removed = true;
				continue;
			}
			out.append(leaf);
		}
		if (!removed) {
			return name;
		}
		Component result = out;
		synchronized (BOSS_CACHE) {
			if (BOSS_CACHE.size() >= 16) {
				BOSS_CACHE.clear();
			}
			BOSS_CACHE.put(name, result);
		}
		return result;
	}

	static String stripGlyphs(String raw) {
		if (raw == null) {
			return "";
		}
		StringBuilder out = new StringBuilder(raw.length());
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			boolean drop = false;
			for (char stripped : STRIPPED_GLYPHS) {
				if (c == stripped) {
					drop = true;
					break;
				}
			}
			if (!drop) {
				out.append(c);
			}
		}
		return out.toString().stripLeading();
	}

	/** Compare the last alphanumeric token before the first chat delimiter with our own name. */
	static boolean isOwnMessage(String raw, String ownName) {
		if (raw == null || ownName == null || ownName.isEmpty()) {
			return false;
		}
		int cut = Integer.MAX_VALUE;
		for (String delimiter : new String[]{":", "→", "»", "->"}) {
			int at = raw.indexOf(delimiter);
			if (at >= 0 && at < cut) {
				cut = at;
			}
		}
		if (cut == Integer.MAX_VALUE || cut <= 0) {
			return false;
		}
		String prefix = raw.substring(0, cut).replaceAll("[^A-Za-z0-9_]", " ").trim();
		if (prefix.isEmpty()) {
			return false;
		}
		int space = prefix.lastIndexOf(' ');
		String sender = space >= 0 ? prefix.substring(space + 1) : prefix;
		return sender.equalsIgnoreCase(ownName);
	}
}
