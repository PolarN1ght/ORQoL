package com.orqol.hud;

/**
 * Winged Sandals feather on the heart grid. The half-charge transition follows
 * a diagonal across the shaft. The outer contour stays fixed when draining.
 */
public final class RocketIcon {
	public static final int SIZE = 9;

	/** Charge available. */
	public static final String[] FULL = {
		".....ooo.",
		"....oWWWo",
		"...oWWSMo",
		"..oWWSMMo",
		"..oWSMMo.",
		".oWSMoo..",
		".oSoo....",
		"oQo......",
		"oo.......",
	};

	/** Keep the quill bright and fade the two vanes into the empty tip. */
	public static final String[] HALF = {
		".....ooo.",
		"....ogggo",
		"...oBdggo",
		"..oWAsdgo",
		"..oWSaBo.",
		".oWSMoo..",
		".oSoo....",
		"oQo......",
		"oo.......",
	};

	public static final String[] EMPTY = {
		".....ooo.",
		"....ogggo",
		"...oggggo",
		"..ogggggo",
		"..oggggo.",
		".ogggoo..",
		".ogoo....",
		"ogo......",
		"oo.......",
	};

	private RocketIcon() {
	}

	public static String[] template(RocketHudLayout.State state) {
		return switch (state) {
			case FULL -> FULL;
			case HALF -> HALF;
			case EMPTY -> EMPTY;
		};
	}

	/** ARGB colour of one pixel, or {@code 0} for transparent. */
	public static int colourOf(char pixel) {
		return switch (pixel) {
			case 'o' -> 0xFF11121B;
			case 'W' -> 0xFFFFFEF6;
			case 'M' -> 0xFFC6DFEF;
			case 'S' -> 0xFF8297B4;
			case 'Q' -> 0xFFE9BA75;
			case 'A' -> 0xFFC3C4C2;
			case 'a' -> 0xFF9BAEBF;
			case 'B' -> 0xFF6A7381;
			case 's' -> 0xFF4F5769;
			case 'd' -> 0xFF494D5A;
			case 'g' -> 0xFF383B49;
			default -> 0;
		};
	}
}
