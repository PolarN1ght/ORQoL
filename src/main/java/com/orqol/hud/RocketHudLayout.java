package com.orqol.hud;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure layout maths for the rocket boots indicator, kept free of rendering so it can be tested
 * without a running client.
 *
 * <p>Placement is anchored to the vanilla 26.3 HUD: the heart line sits at {@code guiHeight - 39}
 * and each additional health row moves up by {@code healthRowHeight}; the armour row, when present,
 * occupies one more line above the hearts. The rocket row is drawn just above whatever is highest.
 */
public final class RocketHudLayout {
	public static final int ICON_SIZE = 9;
	/** Same pitch as the vanilla heart and armour rows: a 9 pixel icon every 8 pixels. */
	public static final int ICON_SPACING = 8;
	public static final int MAX_ICONS = 10;
	/**
	 * Left edge of the vanilla status bars: {@code guiWidth / 2 - 91} (see {@code Hud.extractPlayerHealth}),
	 * so ten icons here end on the same pixel as ten hearts.
	 */
	public static final int BAR_LEFT = -91;
	/** Vertical gap between the rocket row and the bar above it. */
	public static final int GAP = 1;

	private RocketHudLayout() {
	}

	public enum State {
		FULL,
		HALF,
		EMPTY
	}

	public record Slot(int x, int y, State state) {
	}

	// 26.3 action bar baseline is height - 65. gravity_flight.png in minecraft:hud
	// has two 9px variants with ascents 4 and -6, both anchored to the left of the hearts.
	public enum GravityRow {
		NONE(0), UPPER(69), LOWER(59);

		private final int fromBottom;

		GravityRow(int fromBottom) {
			this.fromBottom = fromBottom;
		}
	}

	public static List<Slot> compute(int fuelTotal, double fuelRemaining, int guiWidth, int guiHeight,
			int healthRows, int healthRowHeight, boolean hasArmour, int rowOffset, int xOffset) {
		return compute(fuelTotal, fuelRemaining, guiWidth, guiHeight, healthRows, healthRowHeight,
			hasArmour, rowOffset, xOffset, GravityRow.NONE);
	}

	/**
	 * @param fuelTotal       maximum number of rocket charges encoded by the item
	 * @param fuelRemaining   charges remaining (already divided by the per-charge fuel cost)
	 * @param guiWidth        current scaled GUI width
	 * @param guiHeight       current scaled GUI height
	 * @param healthRows      number of 10-heart rows (see vanilla {@code extractPlayerHealth})
	 * @param healthRowHeight vertical distance between health rows
	 * @param hasArmour       whether an armour row is displayed above the hearts
	 * @param rowOffset       extra vertical shift in 10px steps (positive = further up)
	 * @param xOffset         extra horizontal shift in pixels
	 * @param gravity         visible Gravitite flight bar in the server action bar
	 */
	public static List<Slot> compute(int fuelTotal, double fuelRemaining, int guiWidth, int guiHeight,
			int healthRows, int healthRowHeight, boolean hasArmour, int rowOffset, int xOffset, GravityRow gravity) {
		if (fuelTotal <= 0) {
			return List.of();
		}

		int heartsTop = guiHeight - 39 - Math.max(0, healthRows - 1) * healthRowHeight;
		if (hasArmour) {
			heartsTop -= 10;
		}
		int y = heartsTop - ICON_SIZE - GAP - rowOffset * 10;
		int x = guiWidth / 2 + BAR_LEFT + xOffset;
		int gravityTop = guiHeight - gravity.fromBottom;
		int barWidth = (MAX_ICONS - 1) * ICON_SPACING + ICON_SIZE;
		if (gravity != GravityRow.NONE && Math.abs(xOffset) < barWidth
				&& Math.abs(y - gravityTop) < ICON_SIZE + GAP) {
			y = gravityTop - ICON_SIZE - GAP;
		}

		// Like half-hearts, keep a non-zero remainder visible until the last half is spent.
		int halves = (int) Math.ceil(Math.clamp(fuelRemaining, 0.0, fuelTotal) * (2 * MAX_ICONS) / fuelTotal);

		List<Slot> slots = new ArrayList<>(MAX_ICONS);
		for (int i = 0; i < MAX_ICONS; i++) {
			int remaining = halves - 2 * i;
			State state = remaining >= 2 ? State.FULL : remaining == 1 ? State.HALF : State.EMPTY;
			slots.add(new Slot(x + ICON_SPACING * i, y, state));
		}
		return slots;
	}
}
