package com.orqol.hud;

/**
 * Pixel art for the Winged Sandals charge row.
 *
 * <p>The icon is a 9x9 feather, the same cell size as a vanilla heart. The silhouette is the
 * vanilla feather item texture downscaled to 9x9 with a one pixel outline added, so the row sits
 * next to the armour bar without looking like a different art style (hearts are outlined for the
 * same reason: the HUD is drawn over bright terrain).
 *
 * <p>All three states share the identical silhouette, so the row never shifts while a charge
 * drains; only the palette changes.
 *
 * <p>Kept free of Minecraft imports: {@link #SIZE} and the templates are checked by the plain
 * logic test, and {@link RocketHud} only turns characters into {@code fill} calls.
 *
 * <p>{@code tools/wing_icons.py} renders the preview sheet and re-derives the templates from the
 * texture in the game jar.
 */
public final class RocketIcon {
	public static final int SIZE = 9;

	/** Charge available. */
	public static final String[] FULL = {
		"......o..",
		".....oWo.",
		"....oWWWo",
		"...ooWMWo",
		"..oWWMWo.",
		".oWWMWWo.",
		"oMMMWWo..",
		"oMMWWo...",
		".oooo....",
	};

	/** Charge partly spent: the same feather with dimmed plumage. */
	public static final String[] HALF = {
		"......o..",
		".....oMo.",
		"....oMMMo",
		"...ooMSMo",
		"..oMMSMo.",
		".oMMSMMo.",
		"oSSSMMo..",
		"oSSMMo...",
		".oooo....",
	};

	/** No charge: dark silhouette, like an empty vanilla bar slot. */
	public static final String[] EMPTY = {
		"......e..",
		".....ege.",
		"....eggge",
		"...eeggge",
		"..egggge.",
		".eggggge.",
		"eggggge..",
		"egggge...",
		".eeee....",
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
			case 'o' -> 0xFF383844;
			case 'W' -> 0xFFF2F2F7;
			case 'M' -> 0xFFC6C6CE;
			case 'S' -> 0xFF94949E;
			case 'g' -> 0xFF5E5E6A;
			case 'e' -> 0xFF33333D;
			default -> 0;
		};
	}
}
