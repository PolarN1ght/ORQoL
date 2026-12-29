package com.orqol.net;

import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.world.BossEvent;

/** OR 的地名胶囊。按标题 ID 跟踪，其他 Boss、活动和时钟行不影响当前位置。 */
public final class LocationBar implements ClientboundBossEventPacket.Handler {
	private UUID id;
	private String location;

	String location() {
		return location;
	}

	public void clear() {
		id = null;
		location = null;
	}

	@Override
	public void add(UUID key, Component name, float progress, BossEvent.BossBarColor color,
			BossEvent.BossBarOverlay overlay, boolean darken, boolean music, boolean fog) {
		updateName(key, name);
	}

	@Override
	public void updateName(UUID key, Component name) {
		String value = extract(name.getString());
		if (value != null) {
			id = key;
			location = value;
		} else {
			remove(key);
		}
	}

	@Override
	public void remove(UUID key) {
		if (key.equals(id)) {
			clear();
		}
	}

	public static String extract(String text) {
		int start = text == null ? -1 : text.indexOf('\uB002');
		if (start < 0) return null;
		int end = text.indexOf('\uF825', start + 1);
		if (end < 0) return null;
		String value = text.substring(start + 1, end).strip();
		return value.isEmpty() ? null : value;
	}
}
