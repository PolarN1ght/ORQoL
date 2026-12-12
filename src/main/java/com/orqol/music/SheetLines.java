package com.orqol.music;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Parser and comparator for the server's {@code SheetLines} string.
 *
 * <p>A signed (or being edited) music sheet item carries its real content in
 * {@code custom_data → PublicBukkitValues → SheetLines}. The encoding is:
 *
 * <pre>
 * instrument=delta:pitch*duration[,pitch*duration] delta:pitch*duration ...
 * </pre>
 *
 * <p>One slot is the smallest grid step. The stored {@code delta}/{@code duration} numbers are
 * scaled by {@code SheetTempo} (1 slot = {@code SheetTempo} units), so dividing every number by
 * the sheet tempo yields the same slot coordinates the importer clicks on, regardless of the
 * sheet's speed setting. That is what makes it possible to compare the server's copy with the
 * importer's plan even after the user changed tempo.
 *
 * <p>This class deliberately has no Minecraft imports: {@code musicTest} runs it without a game.
 */
public final class SheetLines {
	public static final int DEFAULT_TEMPO = 3;

	private static final String[] INSTRUMENT_KEYS = {
		"grand_piano", "keyboard_piano", "organ", "guitar", "electric_guitar", "lute", "lyre",
		"saxophone", "tuba", "accordion", "drumset", "violin", "flute", "trumpet", "microphone"
	};

	/** One note as the composer stores it: grid slot, pitch index (0 = C2), length in slots. */
	public record Note(int slot, int pitch, int length) {
	}

	public record Sheet(int tempo, String raw, Map<Integer, List<Note>> notes) {
		public int count() {
			int total = 0;
			for (List<Note> list : notes.values()) {
				total += list.size();
			}
			return total;
		}

		public List<Note> on(int instrument) {
			return notes.getOrDefault(instrument, List.of());
		}
	}

	public enum Kind {
		MISSING, PITCH, EXTRA, LENGTH
	}

	public record Problem(Kind kind, int instrument, int slot, int pitch, int expectedLength,
			int actualLength, boolean preExisting, String detail) {
		public String describe() {
			return detail;
		}
	}

	public record Comparison(int plannedNotes, int actualNotes, List<Problem> problems) {
		public boolean passed() {
			return problems.isEmpty();
		}

		public int count(Kind kind) {
			int total = 0;
			for (Problem problem : problems) {
				if (problem.kind() == kind) {
					total++;
				}
			}
			return total;
		}
	}

	private SheetLines() {
	}

	/** Parses the server string; malformed parts are skipped, never thrown. */
	public static Sheet parse(String raw, int tempo) {
		int scale = tempo > 0 ? tempo : DEFAULT_TEMPO;
		Map<Integer, List<Note>> notes = new TreeMap<>();
		String text = raw == null ? "" : raw;
		if (text.isBlank()) {
			return new Sheet(scale, text, notes);
		}
		for (String part : text.split("\\|")) {
			String trimmed = part.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			int equals = trimmed.indexOf('=');
			if (equals <= 0) {
				continue;
			}
			int instrument = instrumentIndex(trimmed.substring(0, equals).trim());
			if (instrument < 0) {
				continue;
			}
			int slot = 0;
			String body = trimmed.substring(equals + 1).trim();
			for (String event : body.split("\\s+")) {
				if (event.isEmpty()) {
					continue;
				}
				int colon = event.indexOf(':');
				String deltaText = colon < 0 ? event : event.substring(0, colon);
				int delta = parseInt(deltaText, 0);
				slot += Math.max(0, Math.round(delta / (float) scale));
				if (colon < 0) {
					continue;
				}
				for (String note : event.substring(colon + 1).split(",")) {
					int star = note.indexOf('*');
					if (star <= 0) {
						continue;
					}
					int pitch = parseInt(note.substring(0, star), -1);
					int units = parseInt(note.substring(star + 1), 0);
					if (pitch < 0 || units <= 0) {
						continue;
					}
					int length = Math.max(1, Math.round(units / (float) scale));
					notes.computeIfAbsent(instrument, key -> new ArrayList<>())
						.add(new Note(slot, pitch, length));
				}
			}
		}
		return new Sheet(scale, text, notes);
	}

	/**
	 * Compares the importer's plan with the server's sheet. Notes that were already on the sheet
	 * before the import (the baseline) are not reported as extras, so importing into a non-empty
	 * sheet does not produce noise.
	 */
	public static Comparison compare(Map<Integer, List<Note>> plan, Sheet actual,
			Map<Integer, List<Note>> baseline) {
		Map<Integer, List<Note>> expected = normalise(plan);
		Map<Integer, List<Note>> got = actual == null ? Map.of() : normalise(actual.notes());
		Map<Integer, List<Note>> before = normalise(baseline);
		List<Problem> problems = new ArrayList<>();
		int planned = count(expected);

		Map<SlotKey, List<Note>> expectedBySlot = bySlot(expected);
		Map<SlotKey, List<Note>> gotBySlot = bySlot(got);
		Map<SlotKey, List<Note>> baselineBySlot = bySlot(before);

		for (Map.Entry<SlotKey, List<Note>> entry : expectedBySlot.entrySet()) {
			SlotKey slotKey = entry.getKey();
			List<Note> wanted = entry.getValue();
			List<Note> found = gotBySlot.getOrDefault(slotKey, List.of());
			List<Note> already = baselineBySlot.getOrDefault(slotKey, List.of());
			Map<Integer, Note> alreadyByPitch = byPitch(already);
			Map<Integer, Note> foundByPitch = byPitch(found);
			Map<Integer, Note> expectedByPitch = byPitch(wanted);

			List<Integer> missingPitches = new ArrayList<>();
			for (Map.Entry<Integer, Note> note : expectedByPitch.entrySet()) {
				Note have = foundByPitch.get(note.getKey());
				if (have == null) {
					missingPitches.add(note.getKey());
				} else if (have.length() != note.getValue().length()) {
					problems.add(new Problem(Kind.LENGTH, slotKey.instrument, slotKey.slot,
						note.getKey(), note.getValue().length(), have.length(), false,
						instrumentName(slotKey.instrument) + " 第 " + slotKey.slot + " 格 pitch "
							+ note.getKey() + "：时值应为 " + note.getValue().length() + " 格，实际 "
							+ have.length() + " 格"));
				}
			}

			List<Integer> unexpected = new ArrayList<>();
			for (Integer pitch : foundByPitch.keySet()) {
				if (!expectedByPitch.containsKey(pitch)) {
					unexpected.add(pitch);
				}
			}

			if (!missingPitches.isEmpty()) {
				missingPitches.sort(Integer::compareTo);
				unexpected.sort(Integer::compareTo);
				if (!unexpected.isEmpty()) {
					boolean preExisting = false;
					for (Integer pitch : unexpected) {
						if (alreadyByPitch.containsKey(pitch)) {
							preExisting = true;
						}
					}
					problems.add(new Problem(Kind.PITCH, slotKey.instrument, slotKey.slot,
						missingPitches.getFirst(), 0, 0, preExisting,
						instrumentName(slotKey.instrument) + " 第 " + slotKey.slot + " 格：计划音高 "
							+ missingPitches + "，实际 " + unexpected + originNote(unexpected, alreadyByPitch)));
				} else {
					for (Integer pitch : missingPitches) {
						Note want = expectedByPitch.get(pitch);
						problems.add(new Problem(Kind.MISSING, slotKey.instrument, slotKey.slot,
							pitch, want.length(), 0, false,
							instrumentName(slotKey.instrument) + " 第 " + slotKey.slot + " 格 pitch "
								+ pitch + "（" + want.length() + " 格）没有写进去"));
					}
				}
			} else {
				for (Integer pitch : unexpected) {
					Note have = foundByPitch.get(pitch);
					problems.add(new Problem(Kind.EXTRA, slotKey.instrument, slotKey.slot, pitch,
						0, have.length(), alreadyByPitch.containsKey(pitch),
						instrumentName(slotKey.instrument) + " 第 " + slotKey.slot
							+ " 格多出 pitch " + pitch + "（" + have.length() + " 格）"
							+ (alreadyByPitch.containsKey(pitch) ? "（导入前已有）" : "")));
				}
			}
		}

		// Extras on slots the plan never touched are still differences: the importer expects a blank
		// sheet, so a note that was already there means the finished sheet is not only the MIDI.
		// The baseline is used only to label the extra as "pre-existing" instead of hiding it.
		for (Map.Entry<SlotKey, List<Note>> entry : gotBySlot.entrySet()) {
			SlotKey slotKey = entry.getKey();
			if (expectedBySlot.containsKey(slotKey)) {
				continue;
			}
			Map<Integer, Note> already = byPitch(baselineBySlot.getOrDefault(slotKey, List.of()));
			for (Note note : entry.getValue()) {
				problems.add(new Problem(Kind.EXTRA, slotKey.instrument, slotKey.slot, note.pitch(),
					0, note.length(), already.containsKey(note.pitch()),
					instrumentName(slotKey.instrument) + " 第 " + slotKey.slot
						+ " 格多出 pitch " + note.pitch() + "（" + note.length() + " 格）"
						+ (already.containsKey(note.pitch()) ? "（导入前已有）" : "")));
			}
		}

		problems.sort(Comparator.comparingInt(Problem::instrument)
			.thenComparingInt(Problem::slot)
			.thenComparing(Problem::kind));
		return new Comparison(planned, count(got), List.copyOf(problems));
	}

	/**
	 * Plan notes whose slot is completely empty on the actual sheet. A slot that already has
	 * another pitch or the same pitch with a different length is deliberately not returned:
	 * clicking an occupied cell can replace/toggle it, so those are reported as PITCH/LENGTH
	 * and must be fixed manually.
	 */
	public static Map<Integer, List<Note>> missingNotes(Map<Integer, List<Note>> plan, Sheet actual) {
		Map<Integer, List<Note>> expected = normalise(plan);
		Map<Integer, List<Note>> got = actual == null ? Map.of() : normalise(actual.notes());
		Map<SlotKey, List<Note>> actualBySlot = bySlot(got);
		Map<Integer, List<Note>> missing = new TreeMap<>();
		for (Map.Entry<Integer, List<Note>> entry : expected.entrySet()) {
			for (Note note : entry.getValue()) {
				List<Note> atSlot = actualBySlot.getOrDefault(
					new SlotKey(entry.getKey(), note.slot()), List.of());
				if (atSlot.isEmpty()) {
					missing.computeIfAbsent(entry.getKey(), key -> new ArrayList<>()).add(note);
				}
			}
		}
		return missing;
	}

	public static int instrumentIndex(String key) {		if (key == null) {
			return -1;
		}
		String normalised = key.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
		for (int i = 0; i < INSTRUMENT_KEYS.length; i++) {
			if (INSTRUMENT_KEYS[i].equals(normalised)) {
				return i;
			}
		}
		return switch (normalised) {
			case "grandpiano", "piano" -> 0;
			case "keyboard" -> 1;
			case "electricguitar" -> 4;
			case "drum" -> 10;
			case "mic" -> 14;
			default -> -1;
		};
	}

	public static String instrumentKey(int index) {
		if (index < 0 || index >= INSTRUMENT_KEYS.length) {
			return "?";
		}
		return INSTRUMENT_KEYS[index];
	}

	public static String instrumentName(int index) {
		return MidiImporter.instrumentName(index);
	}

	/** Pitch index (0 = C2) to a readable note name, e.g. 24 -> C4. */
	public static String noteName(int pitch) {
		String[] names = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
		int midi = pitch + 36;
		int octave = Math.floorDiv(midi, 12) - 1;
		return names[Math.floorMod(midi, 12)] + octave;
	}

	/** Absolute grid position as the player sees it: slot 0 is the first cell. */
	public static String gridLocation(int slot) {
		return "slot " + slot + "（第 " + (slot + 1) + " 格）";
	}

	/** Groups the sheet's notes per instrument for a compact report. */
	public static String describeCounts(Sheet sheet) {
		if (sheet == null || sheet.count() == 0) {
			return "0 音";
		}
		StringBuilder out = new StringBuilder();
		for (Map.Entry<Integer, List<Note>> entry : sheet.notes().entrySet()) {
			if (out.length() > 0) {
				out.append("、");
			}
			out.append(instrumentName(entry.getKey())).append(" ").append(entry.getValue().size());
		}
		return out.toString();
	}

	private record SlotKey(int instrument, int slot) {
	}

	private static Map<Integer, List<Note>> normalise(Map<Integer, List<Note>> source) {
		Map<Integer, List<Note>> out = new TreeMap<>();
		if (source == null) {
			return out;
		}
		for (Map.Entry<Integer, List<Note>> entry : source.entrySet()) {
			if (entry.getValue() == null || entry.getValue().isEmpty()) {
				continue;
			}
			out.put(entry.getKey(), List.copyOf(entry.getValue()));
		}
		return out;
	}

	private static Map<SlotKey, List<Note>> bySlot(Map<Integer, List<Note>> notes) {
		Map<SlotKey, List<Note>> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, List<Note>> entry : notes.entrySet()) {
			for (Note note : entry.getValue()) {
				out.computeIfAbsent(new SlotKey(entry.getKey(), note.slot()), key -> new ArrayList<>())
					.add(note);
			}
		}
		return out;
	}

	private static Map<Integer, Note> byPitch(List<Note> notes) {
		Map<Integer, Note> out = new LinkedHashMap<>();
		for (Note note : notes) {
			out.putIfAbsent(note.pitch(), note);
		}
		return out;
	}

	private static int count(Map<Integer, List<Note>> notes) {
		int total = 0;
		for (List<Note> list : notes.values()) {
			total += list.size();
		}
		return total;
	}

	private static String originNote(List<Integer> pitches, Map<Integer, Note> baseline) {
		for (Integer pitch : pitches) {
			if (baseline.containsKey(pitch)) {
				return "（含导入前已有）";
			}
		}
		return "";
	}

	private static int parseInt(String text, int fallback) {
		try {
			return Integer.parseInt(text.trim());
		} catch (NumberFormatException e) {
			return fallback;
		}
	}
}
