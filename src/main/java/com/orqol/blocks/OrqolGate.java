package com.orqol.blocks;

import com.orqol.net.OrqolNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.util.Locale;

/** Decides whether Origin Realms specific client-side behaviour should be active. */
public final class OrqolGate {
	private OrqolGate() {
	}

	/** 上次判定的服务器地址与结论（地址不变就不再重复 toLowerCase + contains）。 */
	private static volatile String gatedIp;
	private static volatile boolean gated;

	public static boolean isOriginRealms() {
		if (OrqolNetworking.isHandshakeComplete()) {
			return true;
		}
		Minecraft minecraft = Minecraft.getInstance();
		// A client language lookup can run before the client singleton is assigned.
		if (minecraft == null) return false;
		ServerData server = minecraft.getCurrentServer();
		if (server == null || server.ip == null) {
			return false;
		}
		// 热路径：渲染/提交接缝每秒调用十万次，服务器地址没变就直接返回上次结论，
		// 不再每次分配一个 toLowerCase 字符串。
		if (server.ip.equals(gatedIp)) {
			return gated;
		}
		String ip = server.ip.toLowerCase(Locale.ROOT);
		boolean result = ip.contains("originrealms");
		gated = result;
		gatedIp = server.ip;
		return result;
	}

	/**
	 * 连接线程尚未建立、握手还没完成时，用待连接的 {@link ServerData} 单独判断目标服务器。
	 * 与 {@link #isOriginRealms()} 使用同一地址规则（地址包含 originrealms）。
	 */
	public static boolean isOriginRealms(ServerData server) {
		return server != null && server.ip != null
			&& server.ip.toLowerCase(Locale.ROOT).contains("originrealms");
	}
}
