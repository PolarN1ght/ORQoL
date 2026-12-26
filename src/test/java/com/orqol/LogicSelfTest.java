package com.orqol;

import com.orqol.hud.RocketHudLayout;
import com.orqol.hud.RocketHudLayout.GravityRow;
import com.orqol.hud.RocketIcon;

import java.util.List;

/** Dependency-free checks for the pure layout maths; run with {@code gradle logicTest}. */
public final class LogicSelfTest {
	private static int failures;

	public static void main(String[] args) {
		// 60 charge item, 45 charges left -> 75% -> 7 full, 1 half, 2 empty
		expectCounts("75% of 60", RocketHudLayout.compute(60, 45, 400, 300, 1, 10, false, 0, 0), 7, 1, 2);
		expectCounts("50% of 30", RocketHudLayout.compute(30, 15, 400, 300, 1, 10, true, 0, 0), 5, 0, 5);
		expectCounts("last half", RocketHudLayout.compute(30, 1.5, 400, 300, 1, 10, true, 0, 0), 0, 1, 9);
		expectCounts("over half", RocketHudLayout.compute(30, 1.6, 400, 300, 1, 10, true, 0, 0), 1, 0, 9);
		expectCounts("last sliver", RocketHudLayout.compute(30, 0.1, 400, 300, 1, 10, true, 0, 0), 0, 1, 9);

		// drained
		expectCounts("empty", RocketHudLayout.compute(60, 0, 400, 300, 1, 10, false, 0, 0), 0, 0, 10);

		// full 12 charge item
		expectCounts("full", RocketHudLayout.compute(12, 12, 400, 300, 1, 10, false, 0, 0), 10, 0, 0);

		// over-capped fuel should not draw more than ten icons
		expectCounts("over cap", RocketHudLayout.compute(12, 24, 400, 300, 1, 10, false, 0, 0), 10, 0, 0);

		// 30 charge item, 6 charges -> 20% -> 2 full, 0 half, 8 empty
		expectCounts("20% of 30", RocketHudLayout.compute(30, 6, 400, 300, 1, 10, false, 0, 0), 2, 0, 8);

		// unknown total -> nothing drawn
		expectTrue("no total", RocketHudLayout.compute(0, 10, 400, 300, 1, 10, false, 0, 0).isEmpty());

		// anchored just above the single health row: heartsTop = 300 - 39, minus icon and gap
		List<RocketHudLayout.Slot> base = RocketHudLayout.compute(60, 60, 400, 300, 1, 10, false, 0, 0);
		expectTrue("single row y", base.getFirst().y() == 300 - 39 - 9 - 1);
		expectTrue("row x", base.getFirst().x() == 400 / 2 - 91);
		expectTrue("slot spacing", base.get(1).x() - base.get(0).x() == 8);
		expectTrue("ten slots", base.size() == 10);
		// ten icons at the vanilla pitch cover the same pixels as ten hearts (start + 9 * 8 + 9 wide)
		expectTrue("row ends with the heart row",
			base.getLast().x() + RocketHudLayout.ICON_SIZE == 400 / 2 - 91 + 9 * 8 + 9);

		// armour row pushes the indicator up by one line
		List<RocketHudLayout.Slot> armoured = RocketHudLayout.compute(60, 60, 400, 300, 1, 10, true, 0, 0);
		expectTrue("armour row", armoured.getFirst().y() == base.getFirst().y() - 10);

		// two health rows: top row is one healthRowHeight higher
		List<RocketHudLayout.Slot> twoRows = RocketHudLayout.compute(60, 60, 400, 300, 2, 10, false, 0, 0);
		expectTrue("two health rows", twoRows.getFirst().y() == base.getFirst().y() - 10);

		// offsets shift the row
		List<RocketHudLayout.Slot> shifted = RocketHudLayout.compute(60, 60, 400, 300, 1, 10, false, 2, 7);
		expectTrue("row offset", shifted.getFirst().y() == base.getFirst().y() - 20);
		expectTrue("x offset", shifted.getFirst().x() == base.getFirst().x() + 7);

		var upper = RocketHudLayout.compute(30, 21.8, 400, 300, 2, 10, true, 0, 0, GravityRow.UPPER);
		expectTrue("above upper flight icons", upper.getFirst().y() == 300 - 79);
		expectCounts("live 262/360", upper, 7, 1, 2);
		expectTrue("above lower flight icons",
			RocketHudLayout.compute(30, 15, 400, 300, 1, 11, true, 0, 0, GravityRow.LOWER).getFirst().y() == 300 - 69);
		expectTrue("already clear vertically",
			RocketHudLayout.compute(30, 15, 400, 300, 2, 10, true, 1, 0, GravityRow.UPPER).equals(
				RocketHudLayout.compute(30, 15, 400, 300, 2, 10, true, 1, 0)));
		expectTrue("already clear horizontally",
			RocketHudLayout.compute(30, 15, 400, 300, 2, 10, true, 0, 100, GravityRow.UPPER).equals(
				RocketHudLayout.compute(30, 15, 400, 300, 2, 10, true, 0, 100)));
		expectTrue("compressed health rows leave 1px",
			RocketHudLayout.compute(30, 15, 400, 300, 3, 9, true, 0, 0, GravityRow.UPPER).getFirst().y() == 300 - 79);
		expectTrue("expired flight icons restore original row",
			RocketHudLayout.compute(30, 15, 400, 300, 2, 10, true, 0, 0, GravityRow.NONE).getFirst().y() == 300 - 69);

		// Icon templates: 9x9, known pixels only, all three states the same silhouette so the row
		// never jitters while a charge drains.
		for (RocketHudLayout.State state : RocketHudLayout.State.values()) {
			String[] rows = RocketIcon.template(state);
			expectTrue(state + " height", rows.length == RocketIcon.SIZE);
			boolean widthOk = true;
			boolean knownOk = true;
			int filled = 0;
			for (String row : rows) {
				widthOk &= row.length() == RocketIcon.SIZE;
				for (char pixel : row.toCharArray()) {
					knownOk &= pixel == '.' || RocketIcon.colourOf(pixel) != 0;
					filled += pixel == '.' ? 0 : 1;
				}
			}
			expectTrue(state + " width", widthOk);
			expectTrue(state + " pixels", knownOk);
			expectTrue(state + " not empty", filled > 20 && filled < 60);
		}
		int bright = 0, dark = 0, blend = 0;
		for (int row = 0; row < RocketIcon.SIZE; row++) {
			expectTrue("silhouette matches on row " + row,
				silhouette(RocketIcon.FULL[row]).equals(silhouette(RocketIcon.HALF[row]))
					&& silhouette(RocketIcon.FULL[row]).equals(silhouette(RocketIcon.EMPTY[row])));
			for (int col = 0; col < RocketIcon.SIZE; col++) {
				char full = RocketIcon.FULL[row].charAt(col), empty = RocketIcon.EMPTY[row].charAt(col);
				char half = RocketIcon.HALF[row].charAt(col);
				if (full == empty) continue;
				if (half == full) bright++;
				else if (half == empty) dark++;
				else blend++;
			}
		}
		expectTrue("half feather has filled, empty and blended pixels", bright > 0 && dark > 0 && blend > 0);
		expectTrue("diagonal charge fades toward the tip", RocketIcon.HALF[2].charAt(6) == RocketIcon.EMPTY[2].charAt(6)
			&& RocketIcon.HALF[4].charAt(6) != RocketIcon.EMPTY[4].charAt(6)
			&& RocketIcon.HALF[4].charAt(6) != RocketIcon.FULL[4].charAt(6)
			&& RocketIcon.HALF[5].charAt(2) == RocketIcon.FULL[5].charAt(2));

		if (failures > 0) {
			System.out.println("FAILED: " + failures + " check(s)");
			System.exit(1);
		}
		System.out.println("all layout checks passed");
	}


	private static void expectCounts(String name, List<RocketHudLayout.Slot> slots, int full, int half, int empty) {
		long f = slots.stream().filter(s -> s.state() == RocketHudLayout.State.FULL).count();
		long h = slots.stream().filter(s -> s.state() == RocketHudLayout.State.HALF).count();
		long e = slots.stream().filter(s -> s.state() == RocketHudLayout.State.EMPTY).count();
		if (f != full || h != half || e != empty) {
			failures++;
			System.out.printf("FAIL %s: expected full=%d half=%d empty=%d, got full=%d half=%d empty=%d%n",
				name, full, half, empty, f, h, e);
		} else {
			System.out.printf("ok   %s: full=%d half=%d empty=%d%n", name, f, h, e);
		}
	}

	/** The occupied pixels of a row, ignoring which palette entry fills them. */
	private static String silhouette(String row) {
		StringBuilder shape = new StringBuilder(row.length());
		for (char pixel : row.toCharArray()) {
			shape.append(pixel == '.' ? '.' : '#');
		}
		return shape.toString();
	}

	private static void expectTrue(String name, boolean condition) {
		if (condition) {
			System.out.println("ok   " + name);
		} else {
			failures++;
			System.out.println("FAIL " + name);
		}
	}
}
