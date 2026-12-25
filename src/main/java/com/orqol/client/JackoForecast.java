package com.orqol.client;

import com.orqol.lang.Lang;
import net.minecraft.resources.Identifier;

import java.util.regex.Pattern;

/** A complete Twiggy report. Day 0 is the night before the first trade. */
public record JackoForecast(String order, long receivedAt, long firstTradeAt) {
	public static final int DAYS = 5;
	static final long DAY_MS = 20 * 60_000L;
	private static final int RESET_MINUTE = 7 * 60;
	private static final Pattern CLOCK = Pattern.compile("\ub001\\s+(\\d{1,2}):(\\d{2})\\s*([AP])M");
	private static final Pattern SPEAKER = Pattern.compile("\ua894[ \\t]*Twiggy[ \\t]*\\r?\\n");

	// minecraft:default_base, U+C1D7..U+C1DE. Keep duplicates in their original positions.
	public record Crop(String zh, String en, Identifier texture) {
		private Crop(String zh, String en, String path) {
			this(zh, en, Identifier.fromNamespaceAndPath("minecraft", "textures/" + path + ".png"));
		}
	}
	private static final char FIRST = '\uc1d7';
	private static final Crop[] CROPS = {
		new Crop("香蕉", "Banana", "custom/misc_items/banana"),
		new Crop("辣椒", "Chilli", "custom/misc_items/chilli"),
		new Crop("玉米", "Corn", "custom/misc_items/corn"),
		new Crop("茄子", "Eggplant", "custom/misc_items/egg_plant"),
		new Crop("生菜", "Lettuce", "custom/misc_items/lettuce"),
		new Crop("芒果", "Mango", "custom/misc_items/mango"),
		new Crop("菠萝", "Pineapple", "custom/misc_items/pineapple"),
		new Crop("苹果", "Apple", "item/apple")
	};

	public JackoForecast {
		if (order == null || order.length() != DAYS || !order.chars().allMatch(JackoForecast::isCrop)
				|| receivedAt <= 0 || firstTradeAt <= receivedAt || firstTradeAt - receivedAt > DAY_MS) {
			throw new IllegalArgumentException("Invalid Twiggy report");
		}
	}

	public Crop crop(int index) {
		return CROPS[order.charAt(index) - FIRST];
	}

	private static boolean isCrop(int c) {
		return c >= FIRST && c < FIRST + CROPS.length;
	}

	/** Only a row of five known sprites, with the original portrait spacing. */
	public static String cropRow(String line) {
		StringBuilder order = new StringBuilder(DAYS);
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (isCrop(c)) order.append(c);
			else if (!Character.isWhitespace(c) && !(c >= '\uf800' && c <= '\uf8ff')) return null;
		}
		return order.length() == DAYS ? order.toString() : null;
	}

	static String parse(String message) {
		if (!message.contains("Twiggy") || !message.contains("Jacko") || !Lang.isNpcDialogueBlock(message)) return null;
		var speaker = SPEAKER.matcher(message);
		if (!speaker.find() || message.indexOf('\ua894') != speaker.start()) return null;
		String order = null;
		for (String line : message.substring(speaker.end()).split("\n")) {
			if (line.chars().noneMatch(JackoForecast::isCrop)) continue;
			if (order != null || (order = cropRow(line)) == null) return null;
		}
		return order;
	}

	/** Clock in the server's location bar, independent of language and local sky effects. */
	static int clockMinute(String bar) {
		var match = CLOCK.matcher(bar);
		if (!match.find()) return -1;
		int h = Integer.parseInt(match.group(1)), m = Integer.parseInt(match.group(2));
		if (h < 1 || h > 12 || m >= 60) return -1;
		return (h % 12 + (match.group(3).equals("P") ? 12 : 0)) * 60 + m;
	}

	static long untilReset(int minute) {
		return (1440 - Math.floorMod(minute - RESET_MINUTE, 1440)) * DAY_MS / 1440;
	}

	/** Use elapsed time to bridge disconnects and the server's 07:00 boundary when available. */
	public int day(long now, int minute) {
		if (now < receivedAt || now - receivedAt >= (DAYS + 1) * DAY_MS) return -1;
		long delta = now - firstTradeAt;
		long d = minute < 0 ? Math.floorDiv(delta, DAY_MS) + 1
			: Math.round((delta + untilReset(minute)) / (double) DAY_MS);
		return d >= 0 && d <= DAYS ? (int) d : -1;
	}
}
