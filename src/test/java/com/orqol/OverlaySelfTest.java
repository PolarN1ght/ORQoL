package com.orqol;

import com.orqol.lang.PlayerNames;
import com.orqol.render.overlay.TooltipRunGrouper;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;

/**
 * 渲染层纯逻辑的离线断言（{@code gradle overlayTest}，不需要游戏运行）。
 *
 * <p>存在的原因：2026-12-08 的截图里方块提示框把 `Chair` 画成了 `C h a i r`——间距拿「上一个字形
 * 的起点」当终点算。修完之后把这段算法抽成 {@link TooltipRunGrouper} 并用这里锁死行为，
 * 避免下次改动再退化。
 */
public final class OverlaySelfTest {
	private static int checks;
	private static int failures;

	public static void main(String[] args) {
		contiguousLettersKeepNoSpaces();
		wordSpaceFromInvisibleGlyph();
		smallKerningGapAddsNothing();
		bigGapSplitsRuns();
		lineChangeSplitsRuns();
		colourChangeSplitsRuns();
		fontChangeDoesNotSplit();
		commandAndUrlDetection();
		possessivePlaceNames();
		System.out.println(failures == 0
			? "all " + checks + " overlay checks passed"
			: failures + " overlay checks FAILED (of " + checks + ")");
		if (failures != 0) {
			System.exit(1);
		}
	}

	/** 正常字距为 0：连续字母不能被插空格（就是那次事故的回归用例）。 */
	private static void contiguousLettersKeepNoSpaces() {
		TooltipRunGrouper grouper = new TooltipRunGrouper();
		List<TooltipRunGrouper.Run> runs = feed(grouper, "Chair", 1, 0f, 12f, Style.EMPTY);
		finish(grouper, runs);
		expect("contiguous", 1, runs.size());
		expect("contiguous text", "Chair", runs.get(0).text());
	}

	/** 词间空隙来自不可见空格字形的 advance：下一个可见字形与上一个终点差 8px → 补一个空格。 */
	private static void wordSpaceFromInvisibleGlyph() {
		TooltipRunGrouper grouper = new TooltipRunGrouper();
		List<TooltipRunGrouper.Run> runs = new ArrayList<>();
		addRun(runs, feed(grouper, "Right", 1, 0f, 12f, Style.EMPTY));
		// "Right" 最后一个字形起点 48、宽 12 → 终点 60；下一个词从 68 开始（中间是一个空格字形）。
		addRun(runs, feed(grouper, "Click", 1, 68f, 12f, Style.EMPTY));
		finish(grouper, runs);
		expect("word space runs", 1, runs.size());
		expect("word space text", "Right Click", runs.get(0).text());
	}

	/** 1px 的 kerning 不算空格（服务端字距微调）。 */
	private static void smallKerningGapAddsNothing() {
		TooltipRunGrouper grouper = new TooltipRunGrouper();
		List<TooltipRunGrouper.Run> runs = new ArrayList<>();
		addRun(runs, feed(grouper, "A", 1, 0f, 6f, Style.EMPTY));
		addRun(runs, feed(grouper, "B", 1, 7f, 6f, Style.EMPTY));
		finish(grouper, runs);
		expect("kerning text", "AB", runs.get(0).text());
	}

	/** 空隙过大（分栏/图标位置）视为两段，不能被拼成一句。 */
	private static void bigGapSplitsRuns() {
		TooltipRunGrouper grouper = new TooltipRunGrouper();
		List<TooltipRunGrouper.Run> runs = new ArrayList<>();
		addRun(runs, feed(grouper, "Price", 1, 0f, 12f, Style.EMPTY));
		addRun(runs, feed(grouper, "100", 1, 120f, 12f, Style.EMPTY));
		finish(grouper, runs);
		expect("big gap runs", 2, runs.size());
		expect("big gap first", "Price", runs.get(0).text());
		expect("big gap second", "100", runs.get(1).text());
	}

	private static void lineChangeSplitsRuns() {
		TooltipRunGrouper grouper = new TooltipRunGrouper();
		List<TooltipRunGrouper.Run> runs = new ArrayList<>();
		addRun(runs, feed(grouper, "One", 1, 0f, 12f, Style.EMPTY));
		addRun(runs, feed(grouper, "Two", 2, 48f, 12f, Style.EMPTY));
		finish(grouper, runs);
		expect("line runs", 2, runs.size());
		expect("line 1", 1, runs.get(0).line());
		expect("line 2", 2, runs.get(1).line());
	}

	private static void colourChangeSplitsRuns() {
		Style gold = Style.EMPTY.withColor(TextColor.fromRgb(0xFFAA00));
		TooltipRunGrouper grouper = new TooltipRunGrouper();
		List<TooltipRunGrouper.Run> runs = new ArrayList<>();
		addRun(runs, feed(grouper, "Gold", 1, 0f, 12f, gold));
		addRun(runs, feed(grouper, "Gray", 1, 48f, 12f, Style.EMPTY));
		finish(grouper, runs);
		expect("colour runs", 2, runs.size());
	}

	/** 服务端用 lineN / lineN_offset 两种字体交替排字距：字体不同不能拆段。 */
	private static void fontChangeDoesNotSplit() {
		Style a = Style.EMPTY.withFont(new FontDescription.Resource(
			Identifier.fromNamespaceAndPath("generated", "block_tooltip/line1")));
		Style b = Style.EMPTY.withFont(new FontDescription.Resource(
			Identifier.fromNamespaceAndPath("generated", "block_tooltip/line1_offset")));
		TooltipRunGrouper grouper = new TooltipRunGrouper();
		List<TooltipRunGrouper.Run> runs = new ArrayList<>();
		addRun(runs, feed(grouper, "to", 1, 0f, 12f, a));
		addRun(runs, feed(grouper, "Purchase", 1, 24f, 12f, b));
		finish(grouper, runs);
		expect("font run count", 1, runs.size());
		expect("font run text", "toPurchase", runs.get(0).text());
	}

	private static void commandAndUrlDetection() {
		expectTrue("command", PlayerNames.isCommandOrUrl("/realm invite"));
		expectTrue("url", PlayerNames.isCommandOrUrl("https://originrealms.com/x"));
		expectTrue("mention", PlayerNames.isCommandOrUrl("@Steve"));
		expectFalse("slash-number", PlayerNames.isCommandOrUrl("0/5"));
		expectFalse("plain", PlayerNames.isCommandOrUrl("Hello there"));
	}

	/** 动态地名：玩家名原样，后缀翻成中文；不是这种句式就返回 null。 */
	private static void possessivePlaceNames() {
		expect("possessive straight", "PolarN1ght 的领域",
			com.orqol.lang.PlaceNames.possessive("PolarN1ght's Realm"));
		expect("possessive curly", "mayor_mayo 的商店",
			com.orqol.lang.PlaceNames.possessive("mayor_mayo\u2019s Shop"));
		expectNull("possessive plain", com.orqol.lang.PlaceNames.possessive("Origin Isles"));
		expectNull("possessive short", com.orqol.lang.PlaceNames.possessive("A's Realm"));
		expectNull("possessive lowercase place", com.orqol.lang.PlaceNames.possessive("Bob's realm"));
	}

	private static void expectNull(String name, String actual) {
		checks++;
		if (actual != null) {
			failures++;
			System.out.println("FAIL " + name + ": expected null but was \"" + actual + '"');
		}
	}
	// ---- helpers ----

	private static List<TooltipRunGrouper.Run> feed(TooltipRunGrouper grouper, String text, int line,
			float startX, float advance, Style style) {
		List<TooltipRunGrouper.Run> out = new ArrayList<>();
		float x = startX;
		for (int i = 0; i < text.length(); i++) {
			TooltipRunGrouper.Run run = grouper.accept(line, text.charAt(i), x, advance, style);
			if (run != null) {
				out.add(run);
			}
			x += advance;
		}
		return out;
	}

	private static void addRun(List<TooltipRunGrouper.Run> target,
			List<TooltipRunGrouper.Run> produced) {
		target.addAll(produced);
	}

	/** 结束当前段并追加到结果：feed 只返回「被后续事件挤出来」的段，最后一段要手动收。 */
	private static void finish(TooltipRunGrouper grouper, List<TooltipRunGrouper.Run> runs) {
		TooltipRunGrouper.Run last = grouper.flush();
		if (last != null) {
			runs.add(last);
		}
	}

	private static void expect(String name, int expected, int actual) {
		checks++;
		if (expected != actual) {
			failures++;
			System.out.println("FAIL " + name + ": expected " + expected + " but was " + actual);
		}
	}

	private static void expect(String name, String expected, String actual) {
		checks++;
		if (!expected.equals(actual)) {
			failures++;
			System.out.println("FAIL " + name + ": expected \"" + expected + "\" but was \"" + actual + '"');
		}
	}

	private static void expectTrue(String name, boolean value) {
		checks++;
		if (!value) {
			failures++;
			System.out.println("FAIL " + name + ": expected true");
		}
	}

	private static void expectFalse(String name, boolean value) {
		checks++;
		if (value) {
			failures++;
			System.out.println("FAIL " + name + ": expected false");
		}
	}

	private OverlaySelfTest() {
	}
}
