package com.orqol;

import com.orqol.music.SheetLines;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plain-Java checks for the SheetLines parser/comparator; run with {@code gradle musicTest}. */
public final class MusicSheetSelfTest {
	private static int failures;

	public static void main(String[] args) {
		// Real twinkle test sheet: tempo 3, every note Medium (2 slots), deltas are also 3 units.
		SheetLines.Sheet twinkle = SheetLines.parse(
			"organ=0:24*6 6:24*6 6:31*6 6:31*6 6:33*6 6:33*6 6:31*6 6:29*6 6:29*6 6:28*6"
				+ " 6:28*6 6:26*6 6:26*6 6:24*6", 3);
		expectEqual("twinkle count", twinkle.count(), 14);
		expectEqual("twinkle first slot", twinkle.on(2).getFirst().slot(), 0);
		expectEqual("twinkle second slot", twinkle.on(2).get(1).slot(), 2);
		expectEqual("twinkle last slot", twinkle.on(2).getLast().slot(), 26);
		expectEqual("twinkle length", twinkle.on(2).getFirst().length(), 2);

		// Tempo 2 sample: duration 2 = Short, 12 = Long; deltas 4 = 2 slots.
		SheetLines.Sheet fast = SheetLines.parse(
			"microphone=0:26*2 4:26*2 4:26*2 4:33*2 4:26*4 8:28*2 4:28*12", 2);
		expectEqual("fast count", fast.count(), 7);
		expectEqual("fast slot 0", fast.on(14).get(0).slot(), 0);
		expectEqual("fast slot 2", fast.on(14).get(1).slot(), 2);
		expectEqual("fast slot 4", fast.on(14).get(2).slot(), 4);
		expectEqual("fast medium", fast.on(14).get(4).length(), 2);
		expectEqual("fast long", fast.on(14).getLast().length(), 6);

		// Multi-track sheet from the 2026-12-06 acceptance run (tempo 3).
		SheetLines.Sheet multi = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3|organ=0:12*18 24:19*18", 3);
		expectEqual("multi counts", multi.count(), 4);
		expectEqual("multi piano length", multi.on(0).getFirst().length(), 1);
		expectEqual("multi organ length", multi.on(2).getFirst().length(), 6);
		expectEqual("multi organ slot", multi.on(2).get(1).slot(), 8);

		// Same logical notes encoded at tempo 2 must compare equal to a tempo-3 copy.
		SheetLines.Sheet slowCopy = SheetLines.parse("organ=0:24*2 4:24*2 4:31*2 4:31*2", 2);
		SheetLines.Sheet normal = SheetLines.parse("organ=0:24*3 6:24*3 6:31*3 6:31*3", 3);
		expectTrue("tempo invariance",
			SheetLines.compare(normal.notes(), slowCopy, Map.of()).passed());

		// Plan vs actual: equal, then one mutation per failure kind.
		Map<Integer, List<SheetLines.Note>> plan = new LinkedHashMap<>();
		plan.put(0, List.of(
			new SheetLines.Note(0, 24, 1), new SheetLines.Note(2, 24, 1),
			new SheetLines.Note(4, 31, 2)));
		plan.put(2, List.of(new SheetLines.Note(0, 12, 6), new SheetLines.Note(8, 19, 6)));
		SheetLines.Sheet actual = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3 6:31*6|organ=0:12*18 24:19*18", 3);
		SheetLines.Comparison same = SheetLines.compare(plan, actual, Map.of());
		expectTrue("equal plan", same.passed());
		expectEqual("equal planned", same.plannedNotes(), 5);
		expectEqual("equal actual", same.actualNotes(), 5);

		SheetLines.Sheet missing = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3|organ=0:12*18 24:19*18", 3);
		SheetLines.Comparison missingResult = SheetLines.compare(plan, missing, Map.of());
		expectEqual("missing count", missingResult.count(SheetLines.Kind.MISSING), 1);
		expectEqual("missing first pitch", missingResult.problems().getFirst().pitch(), 31);

		Map<Integer, List<SheetLines.Note>> repair = SheetLines.missingNotes(plan, missing);
		expectEqual("repair missing group", repair.size(), 1);
		expectEqual("repair missing notes", repair.get(0).size(), 1);
		expectEqual("repair missing pitch", repair.get(0).getFirst().pitch(), 31);
		expectEqual("repair nothing", SheetLines.missingNotes(plan, actual).size(), 0);

		SheetLines.Sheet shorter = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3 6:31*3|organ=0:12*18 24:19*18", 3);
		SheetLines.Comparison shorterResult = SheetLines.compare(plan, shorter, Map.of());
		expectEqual("length count", shorterResult.count(SheetLines.Kind.LENGTH), 1);
		expectEqual("length expected", shorterResult.problems().getFirst().expectedLength(), 2);
		expectEqual("length actual", shorterResult.problems().getFirst().actualLength(), 1);

		SheetLines.Sheet wrongPitch = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3 6:33*6|organ=0:12*18 24:19*18", 3);
		SheetLines.Comparison wrongPitchResult = SheetLines.compare(plan, wrongPitch, Map.of());
		expectEqual("pitch count", wrongPitchResult.count(SheetLines.Kind.PITCH), 1);
		expectTrue("pitch detail", wrongPitchResult.problems().getFirst().describe().contains("实际 [33]"));
		expectEqual("repair occupied pitch", SheetLines.missingNotes(plan, wrongPitch).size(), 0);
		expectEqual("repair wrong length", SheetLines.missingNotes(plan, shorter).size(), 0);

		SheetLines.Sheet extra = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3 6:31*6 6:35*3|organ=0:12*18 24:19*18", 3);
		SheetLines.Comparison extraResult = SheetLines.compare(plan, extra, Map.of());
		expectEqual("extra count", extraResult.count(SheetLines.Kind.EXTRA), 1);

		// A note that was already on the sheet before the import is still a difference: the
		// importer expects a blank sheet. It is only labelled as pre-existing, not hidden.
		SheetLines.Sheet preexisting = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3 6:31*6 6:35*3|organ=0:12*18 24:19*18", 3);
		Map<Integer, List<SheetLines.Note>> baseline = new LinkedHashMap<>();
		baseline.put(0, List.of(new SheetLines.Note(6, 35, 1)));
		SheetLines.Comparison baselineResult = SheetLines.compare(plan, preexisting, baseline);
		expectEqual("baseline extra count", baselineResult.count(SheetLines.Kind.EXTRA), 1);
		expectTrue("baseline extra labelled",
			baselineResult.problems().getFirst().describe().contains("导入前已有"));
		expectTrue("baseline extra flag", baselineResult.problems().getFirst().preExisting());
		expectTrue("normal extra flag", !extraResult.problems().getFirst().preExisting());

		// The same rule across instrument tabs: a manually added Accordion note is an extra even
		// when it was present before the import (this is the 2026-12-09 in-game test).
		SheetLines.Sheet otherTab = SheetLines.parse(
			"grand_piano=0:24*3 6:24*3 6:31*6|organ=0:12*18 24:19*18|accordion=6:20*3", 3);
		Map<Integer, List<SheetLines.Note>> otherBaseline = new LinkedHashMap<>();
		otherBaseline.put(9, List.of(new SheetLines.Note(2, 20, 1)));
		SheetLines.Comparison otherResult = SheetLines.compare(plan, otherTab, otherBaseline);
		expectEqual("other instrument extra", otherResult.count(SheetLines.Kind.EXTRA), 1);
		expectTrue("other instrument labelled",
			otherResult.problems().getFirst().describe().contains("导入前已有"));
		expectTrue("other instrument flag", otherResult.problems().getFirst().preExisting());

		// Pitch index -> note name (0 = C2, 24 = C4, 59 = B6).
		expectString("note C2", SheetLines.noteName(0), "C2");
		expectString("note C4", SheetLines.noteName(24), "C4");
		expectString("note B6", SheetLines.noteName(59), "B6");

		// Instrument names: exact server keys plus a couple of aliases.
		expectEqual("instrument grand", SheetLines.instrumentIndex("grand_piano"), 0);
		expectEqual("instrument mic", SheetLines.instrumentIndex("microphone"), 14);
		expectEqual("instrument alias", SheetLines.instrumentIndex("Grand Piano"), 0);
		expectEqual("instrument unknown", SheetLines.instrumentIndex("banjo"), -1);

		// Empty / malformed input must not throw.
		expectEqual("empty sheet", SheetLines.parse("", 0).count(), 0);
		expectEqual("garbage", SheetLines.parse("a=b|c=d", 3).count(), 0);

		if (failures > 0) {
			System.out.println(failures + " music sheet check(s) failed");
			System.exit(1);
		}
		System.out.println("all music sheet checks passed");
	}

	private static void expectTrue(String name, boolean value) {
		if (!value) {
			failures++;
			System.out.println("FAIL " + name);
		} else {
			System.out.println("ok   " + name);
		}
	}

	private static void expectEqual(String name, int actual, int expected) {
		if (actual != expected) {
			failures++;
			System.out.println("FAIL " + name + ": expected " + expected + ", got " + actual);
		} else {
			System.out.println("ok   " + name);
		}
	}

	private static void expectString(String name, String actual, String expected) {
		if (!expected.equals(actual)) {
			failures++;
			System.out.println("FAIL " + name + ": expected " + expected + ", got " + actual);
		} else {
			System.out.println("ok   " + name);
		}
	}
}
