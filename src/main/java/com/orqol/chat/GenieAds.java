package com.orqol.chat;

import java.util.ArrayDeque;
import java.util.regex.Pattern;

/** One per connection, accessed only on the Minecraft client thread. */
public final class GenieAds {
	private static final Pattern STORE = Pattern.compile("/store(?![\\w/-])", Pattern.CASE_INSENSITIVE);
	private static final long BEFORE_MS = 65;
	private static final long AFTER_MS = 160;
	private record Cue(long time, String id, Runnable play) {}
	private final ArrayDeque<Cue> pending = new ArrayDeque<>();
	private long muteUntil = -1;
	private boolean replaying;

	public static boolean matches(String text) {
		int bubble = text.indexOf('\ua894');
		if (bubble < 0 || !text.startsWith("\uf821")) return false;
		int body = text.indexOf('\n', bubble);
		if (body < 0 || !text.substring(bubble + 1, body).trim().equals("Genie")) return false;
		String lines = text.substring(body + 1);
		return lines.startsWith("\uf821") && !lines.contains("→") && STORE.matcher(lines).find();
	}

	// Only short notification/voice events directed at this player are eligible.
	public static boolean isCue(String id) {
		return id.startsWith("custom.voices.male") || id.startsWith("block.note_block.")
			|| id.startsWith("ui.toast.") || id.startsWith("custom.voices.genie")
			|| switch (id) {
				case "entity.experience_orb.pickup", "entity.player.levelup", "entity.item.pickup",
					"entity.villager.ambient", "entity.villager.yes", "entity.wandering_trader.ambient",
					"entity.allay.ambient_with_item", "block.amethyst_block.chime", "block.bell.use",
					"ui.button.click", "entity.evoker.prepare_summon", "entity.illusioner.cast_spell" -> true;
				default -> false;
			};
	}

	public boolean replaying() {
		return replaying;
	}

	// Servers may enqueue the sound immediately before the text. Keep candidates
	// until the next packet-listener tick, then replay through vanilla unchanged.
	public boolean intercept(long now, String id, Runnable play) {
		if (replaying || !isCue(id)) return false;
		if (now > muteUntil) {
			if (pending.size() >= 16) return false;
			pending.addLast(new Cue(now, id, play));
		}
		return true;
	}

	public void ad(long now) {
		muteUntil = now + AFTER_MS;
		while (!pending.isEmpty() && now - pending.peekLast().time() <= BEFORE_MS) {
			pending.removeLast();
		}
	}

	public java.util.List<String> recent(long now) {
		return pending.stream().filter(cue -> now - cue.time() <= BEFORE_MS).map(Cue::id).toList();
	}

	public boolean muting(long now) {
		return now <= muteUntil;
	}

	public void flush(boolean enabled) {
		if (!enabled) muteUntil = -1;
		if (pending.isEmpty()) return;
		replaying = true;
		try {
			while (!pending.isEmpty()) pending.removeFirst().play().run();
		} finally {
			replaying = false;
		}
	}
}
