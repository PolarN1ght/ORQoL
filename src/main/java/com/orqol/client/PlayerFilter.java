package com.orqol.client;

import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.UUID;

/**
 * 社交界面过滤：去掉服务器塞进来的「表情/NPC」假玩家，只留真人。
 *
 * <p>Origin Realms 会把这些东西也注册成玩家（名字以 {@code :} 开头、或固定的手势相机 UUID），
 * 在社交列表里显得杂乱。实现同 Origins Enhanced 的 PlayerFilterHelper。
 */
public final class PlayerFilter {
	/** OR 用这个 UUID 的「玩家」当第一人称动作的相机载体。 */
	private static final UUID GESTURE_CAMERA_UUID =
		UUID.fromString("9548cddb-4615-4c12-a192-f9289e1cdf42");

	private PlayerFilter() {
	}

	public static boolean isRealPlayer(PlayerInfo info) {
		if (info == null) {
			return true;
		}
		UUID uuid = info.getProfile().id();
		if (GESTURE_CAMERA_UUID.equals(uuid)) {
			return false;
		}
		String name = info.getProfile().name();
		return !name.startsWith(":") && !name.equals("Herobrine");
	}
}
