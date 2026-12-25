package com.orqol.client;

import com.google.gson.Gson;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Client thread only. The display switch never initiates a purchase or a server request. */
public final class JackoTrades {
	private static final Gson GSON = new Gson();
	private static JackoForecast report;
	private static int minute = -1;
	private static long clockAt;
	private static int day = -1;

	private JackoTrades() {}

	private static Path cache(Minecraft client) {
		return FabricLoader.getInstance().getConfigDir().resolve("orqol-jacko-" + client.player.getUUID() + ".json");
	}

	public static void join(Minecraft client) {
		disconnect();
		if (client.player == null || !OrqolGate.isOriginRealms()) return;
		try {
			Path file = cache(client);
			if (Files.isRegularFile(file) && Files.size(file) <= 1024) {
				report = GSON.fromJson(Files.readString(file), JackoForecast.class);
				tick(client);
			}
		} catch (IOException | RuntimeException e) {
			OrQol.LOGGER.warn("[ORQoL] 无法读取 Jacko 收购情报", e);
		}
	}

	public static void disconnect() {
		report = null;
		minute = day = -1;
		clockAt = 0;
	}

	public static void onClock(Component name) {
		if (name == null || !OrqolGate.isOriginRealms()) return;
		int value = JackoForecast.clockMinute(name.getString());
		if (value >= 0) {
			minute = value;
			clockAt = System.currentTimeMillis();
		}
	}

	private static int freshMinute(long now) {
		return now >= clockAt && now - clockAt < 5_000 ? minute : -1;
	}

	public static void onDialogue(String original) {
		String order = JackoForecast.parse(original);
		if (order == null || !OrqolGate.isOriginRealms()) return;
		Minecraft client = Minecraft.getInstance();
		if (client.player == null || client.level == null) return;
		long now = System.currentTimeMillis();
		int time = freshMinute(now);
		if (time < 0) {
			// The overworld clock starts at 06:00. Only used if the server bar is missing.
			time = (Math.floorMod(client.level.getOverworldClockTime(), 24_000) * 60 / 1000 + 360) % 1440;
		}
		report = new JackoForecast(order, now, now + JackoForecast.untilReset(time));
		day = 0;
		try {
			Files.writeString(cache(client), GSON.toJson(report));
		} catch (IOException | RuntimeException e) {
			OrQol.LOGGER.warn("[ORQoL] 无法保存 Jacko 收购情报，本次连接仍可查看", e);
		}
	}

	public static void tick(Minecraft client) {
		if (report == null || client.player == null) return;
		long now = System.currentTimeMillis();
		day = report.day(now, freshMinute(now));
		if (day < 0) report = null;
	}

	public static JackoForecast current() { return report; }
	public static int day() { return day; }
}
