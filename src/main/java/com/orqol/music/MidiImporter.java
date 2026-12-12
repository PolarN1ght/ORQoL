package com.orqol.music;

import javax.sound.midi.MetaMessage;
import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiMessage;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads a standard MIDI file and turns one melodic track into notes on the Origin Realms composer
 * grid.
 *
 * <p>The grid's units, verified against a real sheet item's {@code SheetLines}:
 * <ul>
 *   <li>a column ("slot") is an eighth note at 100 BPM, i.e. one slot = 100 ms × {@code SheetTempo};</li>
 *   <li>pitch index = MIDI note − 36 (0 = C2, 59 = B6);</li>
 *   <li>the composer's three note lengths are 1, 2 and 6 slots.</li>
 * </ul>
 */
public final class MidiImporter {
	/** Slots per quarter note: the sheet is an eighth-note grid at its Medium tempo. */
	public static final int SLOTS_PER_QUARTER = 2;
	/** The composer stores at most 512 slots (32 pages of 16 columns). */
	public static final int MAX_SLOTS = 512;

	public record Note(int slot, int pitch, int length) {
	}

	/** A source note that was dropped because the composer cannot store it. */
	public record Drop(String reason, int instrument, int slot, int pitch) {
	}

	/** A source note whose pitch changed when it was folded into a playable range. */
	public record Alteration(String reason, int instrument, int slot, int fromPitch, int toPitch) {
	}

	/**
	 * What the MIDI → sheet conversion intentionally changed. The importer never invents notes:
	 * every row here is either a drop, a pitch fold or a duration quantisation forced by the
	 * composer's fixed 1/2/6-slot note lengths. The verifier prints this so a short sheet can be
	 * told apart from a server that silently rejected clicks.
	 */
	public static final class Stats {
		private static final int MAX_LISTED = 200;
		public int sourceNotes;
		public int keptNotes;
		public int endedNotes;
		public int outOfRange;
		public int beyondSheet;
		public int overlapDropped;
		public int duplicateDropped;
		public int durationAltered;
		public int pitchFolded;
		public int drumDropped;
		public int transposedBy;
		public int tempo;
		public int tracks;
		public int skippedTracks;
		public int skippedNotes;
		public final List<Drop> drops = new ArrayList<>();
		public final List<Alteration> alterations = new ArrayList<>();

		public void drop(String reason, int instrument, int slot, int pitch) {
			if (drops.size() < MAX_LISTED) {
				drops.add(new Drop(reason, instrument, slot, pitch));
			}
		}

		public void alter(String reason, int instrument, int slot, int fromPitch, int toPitch) {
			if (alterations.size() < MAX_LISTED) {
				alterations.add(new Alteration(reason, instrument, slot, fromPitch, toPitch));
			}
		}

		public String summary() {
			StringBuilder out = new StringBuilder();
			out.append("源 ").append(sourceNotes).append(" 音");
			if (skippedNotes > 0) {
				out.append("（整轨跳过 ").append(skippedNotes).append(" 音）");
			}
			out.append(" → 写入 ").append(endedNotes).append(" 音");
			if (transposedBy != 0) {
				out.append("；整体移调 ").append(transposedBy > 0 ? "+" : "").append(transposedBy).append(" 半音");
			}
			if (pitchFolded > 0) {
				out.append("；八度折返 ").append(pitchFolded).append(" 音");
			}
			if (durationAltered > 0) {
				out.append("；时值量化 ").append(durationAltered).append(" 音");
			}
			if (overlapDropped > 0) {
				out.append("；同音重叠丢弃 ").append(overlapDropped).append(" 音");
			}
			if (duplicateDropped > 0) {
				out.append("；重复丢弃 ").append(duplicateDropped).append(" 音");
			}
			if (beyondSheet > 0) {
				out.append("；超 512 格丢弃 ").append(beyondSheet).append(" 音");
			}
			if (drumDropped > 0) {
				out.append("；鼓件丢弃 ").append(drumDropped).append(" 音");
			}
			if (outOfRange > 0) {
				out.append("；音域外丢弃 ").append(outOfRange).append(" 音");
			}
			return out.toString();
		}
	}

	public record Song(String name, int tempo, List<Note> notes, int track, int transposedBy,
			Stats stats) {
		public int endSlot() {
			int end = 0;
			for (Note note : notes) {
				end = Math.max(end, note.slot() + note.length());
			}
			return end;
		}
	}

	/** One instrument tab's worth of notes after auto-mapping a multi-track MIDI. */
	public record Part(int instrument, List<Note> notes) {
	}

	public record MultiSong(String name, int tempo, List<Part> parts, Stats stats) {
		public int endSlot() {
			int end = 0;
			for (Part part : parts) {
				for (Note note : part.notes()) {
					end = Math.max(end, note.slot() + note.length());
				}
			}
			return end;
		}
	}

	/** What the {@code /orqol music tracks} command prints for one source track. */
	public record TrackInfo(int track, String name, int program, int instrument, int notes) {
	}

	private static final String[] INSTRUMENTS = {
		"Grand Piano", "Keyboard Piano", "Organ", "Guitar", "Electric Guitar", "Lute", "Lyre",
		"Saxophone", "Tuba", "Accordion", "Drumset", "Violin", "Flute", "Trumpet", "Microphone"
	};

	private MidiImporter() {
	}

	public static Song load(Path file, int requestedTrack) throws Exception {
		Sequence sequence = MidiSystem.getSequence(file.toFile());
		float division = sequence.getResolution();
		if (division <= 0) {
			division = 480;
		}
		double bpm = readBpm(sequence, division);

		List<TrackNotes> tracks = new ArrayList<>();
		Track[] rawTracks = sequence.getTracks();
		for (int index = 0; index < rawTracks.length; index++) {
			TrackNotes notes = readTrack(rawTracks[index], index, division);
			if (!notes.notes.isEmpty()) {
				tracks.add(notes);
			}
		}
		if (tracks.isEmpty()) {
			throw new IllegalArgumentException("MIDI 里没有可用的音符");
		}
		TrackNotes chosen;
		if (requestedTrack >= 0 && requestedTrack < rawTracks.length) {
			chosen = readTrack(rawTracks[requestedTrack], requestedTrack, division);
			if (chosen.notes.isEmpty()) {
				throw new IllegalArgumentException("轨道 " + requestedTrack + " 没有旋律音符");
			}
		} else {
			chosen = tracks.stream()
				.filter(track -> track.noteCount > 0)
				.max(Comparator.comparingInt(track -> track.noteCount))
				.orElse(tracks.getFirst());
		}

		List<RawNote> raw = new ArrayList<>(chosen.notes);
		raw.sort(Comparator.comparingLong(note -> note.start));
		if (raw.isEmpty()) {
			throw new IllegalArgumentException("选中的轨道没有旋律音符");
		}
		long offset = raw.getFirst().start;
		// Auto transpose by whole octaves so the median lands in the middle of the 5-octave range.
		int median = medianPitch(raw);
		int transposedBy = 0;
		while (median - 36 + transposedBy > 40) {
			transposedBy -= 12;
		}
		while (median - 36 + transposedBy < 24) {
			transposedBy += 12;
		}

		Stats stats = new Stats();
		stats.tracks = 1;
		stats.transposedBy = transposedBy;
		stats.sourceNotes = raw.size();
		List<Note> notes = convertNotes(raw, offset, division, transposedBy, -1, stats);
		if (notes.isEmpty()) {
			throw new IllegalArgumentException("所有音符都超出乐谱音域（C2–B6）");
		}
		stats.keptNotes = notes.size();
		stats.endedNotes = notes.size();
		int tempo = chooseTempo(bpm);
		stats.tempo = tempo;
		return new Song(file.getFileName().toString(), tempo, notes, chosen.index, transposedBy,
			stats);
	}

	/** Auto-maps every melodic track to an instrument tab and returns one part per tab. */
	public static MultiSong loadMulti(Path file) throws Exception {
		return loadMulti(file, Map.of());
	}

	/** Same as {@link #loadMulti(Path)}, but respects explicit per-track instrument overrides.
	 *  Values are 0..14; -1 skips that track. */
	public static MultiSong loadMulti(Path file, Map<Integer, Integer> overrides) throws Exception {
		Sequence sequence = MidiSystem.getSequence(file.toFile());
		float division = sequence.getResolution();
		if (division <= 0) {
			division = 480;
		}
		double bpm = readBpm(sequence, division);
		List<TrackNotes> tracks = readAllTracks(sequence, division);
		if (tracks.isEmpty()) {
			throw new IllegalArgumentException("MIDI 里没有可用的旋律音符（鼓通道会被忽略）");
		}
		long minStart = Long.MAX_VALUE;
		List<RawNote> melodic = new ArrayList<>();
		Map<Integer, Integer> mapping = new HashMap<>();
		for (TrackNotes track : tracks) {
			int instrument = overrides.containsKey(track.index)
				? overrides.get(track.index)
				: (track.drums ? 10 : suggestInstrument(track.name, track.program));
			mapping.put(track.index, instrument);
		}
		for (TrackNotes track : tracks) {
			int instrument = mapping.get(track.index);
			if (instrument < 0 || (track.drums && instrument != 10)) {
				continue;
			}
			for (RawNote note : track.notes) {
				minStart = Math.min(minStart, note.start);
				// A drum lane is not a musical pitch; letting those 36..42 values into the median
				// would transpose the whole song because of the percussion track.
				if (!track.drums && instrument != 10) {
					melodic.add(note);
				}
			}
		}
		if (minStart == Long.MAX_VALUE) {
			minStart = 0;
		}
		int transposedBy = melodic.isEmpty() ? 0 : globalTranspose(melodic);
		Stats stats = new Stats();
		stats.tracks = tracks.size();
		stats.transposedBy = transposedBy;
		for (TrackNotes track : tracks) {
			stats.sourceNotes += track.notes.size();
		}
		// Several source tracks may map to the same game instrument; merge them into one part.
		Map<Integer, List<Note>> byInstrument = new TreeMap<>();
		for (TrackNotes track : tracks) {
			int instrument = mapping.get(track.index);
			if (instrument < 0) {
				stats.skippedTracks++;
				stats.skippedNotes += track.notes.size();
				continue;
			}
			if (track.drums && instrument != 10) {
				stats.skippedTracks++;
				stats.skippedNotes += track.notes.size();
				continue;
			}
			// A melodic-channel track named "OR:Drumset" (the external tool's output) is mapped to
			// tab 10 by name; it must go through the drum converter, not be skipped. The drum
			// converter detects that it is lane-encoded (pitch 36..42) rather than GM percussion.
			List<Note> notes = instrument == 10
				? convertDrumNotes(track.notes, minStart, division, track.drums, instrument, stats)
				: convertNotes(track.notes, minStart, division, transposedBy, instrument, stats);
			if (!notes.isEmpty()) {
				byInstrument.computeIfAbsent(instrument,
					key -> new ArrayList<>()).addAll(notes);
			}
		}
		List<Part> parts = new ArrayList<>();
		for (Map.Entry<Integer, List<Note>> entry : byInstrument.entrySet()) {
			List<Note> notes = dedupe(entry.getValue(), entry.getKey(), stats);
			stats.endedNotes += notes.size();
			if (!notes.isEmpty()) {
				parts.add(new Part(entry.getKey(), notes));
			}
		}
		if (parts.isEmpty()) {
			throw new IllegalArgumentException("所有音符都超出乐谱音域（C2–B6）");
		}
		int tempo = chooseTempo(bpm);
		stats.tempo = tempo;
		return new MultiSong(file.getFileName().toString(), tempo, parts, stats);
	}

	/** Per-track mapping preview for {@code /orqol music tracks}. */
	public static List<TrackInfo> inspect(Path file) throws Exception {
		Sequence sequence = MidiSystem.getSequence(file.toFile());
		float division = sequence.getResolution() <= 0 ? 480 : sequence.getResolution();
		List<TrackInfo> out = new ArrayList<>();
		for (TrackNotes track : readAllTracks(sequence, division)) {
			out.add(new TrackInfo(track.index, track.name, track.program,
				track.drums ? 10 : suggestInstrument(track.name, track.program), track.noteCount));
		}
		return out;
	}

	public static String instrumentName(int index) {
		if (index < 0 || index >= INSTRUMENTS.length) {
			return "?";
		}
		return INSTRUMENTS[index];
	}

	/** Track name first, then General MIDI program. Unknown parts fall back to Grand Piano. */
	public static int suggestInstrument(String name, int program) {
		String text = name == null ? "" : name.toLowerCase(Locale.ROOT);
		if (text.contains("electric guitar")) {
			return 4;
		}
		if (text.contains("guitar")) {
			return 3;
		}
		if (text.contains("organ")) {
			return 2;
		}
		if (text.contains("violin") || text.contains("string")) {
			return 11;
		}
		if (text.contains("flute") || text.contains("pipe")) {
			return 12;
		}
		if (text.contains("trumpet") || text.contains("brass") || text.contains("horn")) {
			return 13;
		}
		if (text.contains("sax")) {
			return 7;
		}
		if (text.contains("tuba") || text.contains("bass")) {
			return 8;
		}
		if (text.contains("lute")) {
			return 5;
		}
		if (text.contains("lyre") || text.contains("harp")) {
			return 6;
		}
		if (text.contains("accordion")) {
			return 9;
		}
		if (text.contains("drum") || text.contains("percussion")) {
			return 10;
		}
		if (text.contains("vocal") || text.contains("voice") || text.contains("choir")
			|| text.contains("microphone")) {
			return 14;
		}
		if (text.contains("keyboard")) {
			return 1;
		}
		if (text.contains("grand piano") || text.contains("piano") || text.contains("keys")) {
			return 0;
		}
		if (program >= 0 && program <= 7) {
			return 0;
		}
		if (program >= 8 && program <= 15) {
			return 6;
		}
		if (program >= 16 && program <= 23) {
			return 2;
		}
		if (program >= 24 && program <= 31) {
			return 3;
		}
		if (program >= 32 && program <= 39) {
			return 8;
		}
		if (program >= 40 && program <= 55) {
			return 11;
		}
		if (program >= 56 && program <= 63) {
			return 13;
		}
		if (program >= 64 && program <= 71) {
			return 7;
		}
		if (program >= 72 && program <= 79) {
			return 12;
		}
		if (program >= 80 && program <= 103) {
			return 6;
		}
		if (program >= 104 && program <= 111) {
			return 9;
		}
		return 0;
	}

	private static int globalTranspose(List<RawNote> notes) {
		int median = medianPitch(notes);
		int transposedBy = 0;
		while (median - 36 + transposedBy > 40) {
			transposedBy -= 12;
		}
		while (median - 36 + transposedBy < 24) {
			transposedBy += 12;
		}
		return transposedBy;
	}

	private static List<RawNote> readAllRaw(List<TrackNotes> tracks) {
		List<RawNote> all = new ArrayList<>();
		for (TrackNotes track : tracks) {
			all.addAll(track.notes);
		}
		return all;
	}

	private static List<TrackNotes> readAllTracks(Sequence sequence, float division) {
		List<TrackNotes> tracks = new ArrayList<>();
		Track[] rawTracks = sequence.getTracks();
		for (int index = 0; index < rawTracks.length; index++) {
			TrackNotes notes = readTrack(rawTracks[index], index, division);
			if (!notes.notes.isEmpty()) {
				tracks.add(notes);
			}
		}
		return tracks;
	}

	private static List<Note> convertNotes(List<RawNote> source, long offset, float division,
			int transposedBy, int instrument, Stats stats) {
		List<RawNote> raw = new ArrayList<>(source);
		raw.sort(Comparator.comparingLong(note -> note.start));
		List<Note> notes = new ArrayList<>();
		Map<Integer, Integer> lastEnd = new HashMap<>();
		for (RawNote note : raw) {
			int slot = (int) Math.round((note.start - offset) / division * SLOTS_PER_QUARTER);
			int rawPitch = note.pitch - 36 + transposedBy;
			int pitch = rawPitch;
			while (pitch < 0) {
				pitch += 12;
			}
			while (pitch > 59) {
				pitch -= 12;
			}
			if (pitch < 0 || pitch > 59) {
				stats.outOfRange++;
				stats.drop("超出 C2–B6", instrument, slot, rawPitch);
				continue;
			}
			if (pitch != rawPitch) {
				stats.pitchFolded++;
				stats.alter("超出 C2–B6，按八度折回", instrument, slot, rawPitch, pitch);
			}
			int slots = (int) Math.round(note.duration / division * SLOTS_PER_QUARTER);
			if (slot < 0 || slot >= MAX_SLOTS) {
				stats.beyondSheet++;
				stats.drop("超出 512 格", instrument, slot, pitch);
				continue;
			}
			int rawSlots = slots;
			slots = Math.max(1, Math.min(slots, 6));
			if (slots != rawSlots) {
				stats.durationAltered++;
			}
			Integer previousEnd = lastEnd.get(pitch);
			if (previousEnd != null && slot < previousEnd) {
				stats.overlapDropped++;
				stats.drop("与同音高的前一个音重叠", instrument, slot, pitch);
				continue;
			}
			int length = bucket(slots);
			if (length != slots) {
				stats.durationAltered++;
			}
			length = Math.min(length, MAX_SLOTS - slot);
			notes.add(new Note(slot, pitch, length));
			stats.keptNotes++;
			lastEnd.put(pitch, slot + length);
		}
		notes.sort(Comparator.comparingInt(Note::slot).thenComparingInt(Note::pitch));
		return notes;
	}

	/** GM percussion note -> in-game Drumset row (0 Splash, 1 Crash, 2 Hi-Hat,
	 *  3 F.Tom, 4 R.Tom, 5 Snare, 6 Kick). Unknown percussion is dropped. */
	private static int drumLane(int gm) {
		return switch (gm) {
			case 35, 36 -> 6;                 // acoustic / electric kick
			case 37, 38, 39, 40 -> 5;         // side stick, snare, clap, electric snare
			case 42, 44, 46, 54, 56 -> 2;     // closed/pedal/open hi-hat, tambourine, cowbell
			case 41, 43, 45, 47 -> 3;         // floor toms
			case 48, 50 -> 4;                 // rack toms
			case 49, 51, 52, 57, 59 -> 1;     // crash / ride / china -> crash
			case 55 -> 0;                     // splash
			default -> -1;
		};
	}

	private static List<Note> convertDrumNotes(List<RawNote> source, long offset, float division,
			boolean rawGm, int instrument, Stats stats) {
		List<RawNote> raw = new ArrayList<>(source);
		raw.sort(Comparator.comparingLong(note -> note.start));
		List<Note> notes = new ArrayList<>();
		java.util.Set<Long> seen = new java.util.HashSet<>();
		for (RawNote note : raw) {
			int slot = (int) Math.round((note.start - offset) / division * SLOTS_PER_QUARTER);
			int lane;
			if (!rawGm && note.pitch >= 36 && note.pitch <= 42) {
				lane = note.pitch - 36;         // already lane-encoded by OR-MIDI-Studio
			} else {
				lane = drumLane(note.pitch);
			}
			if (lane < 0 || lane > 6) {
				stats.drumDropped++;
				stats.drop("未知 GM 鼓件（不在 7 行映射里）", instrument, slot, note.pitch);
				continue;
			}
			if (slot < 0 || slot >= MAX_SLOTS) {
				stats.beyondSheet++;
				stats.drop("超出 512 格", instrument, slot, lane);
				continue;
			}
			long key = ((long) slot << 32) | lane;
			if (!seen.add(key)) {
				stats.duplicateDropped++;
				stats.drop("同一格同一鼓件重复", instrument, slot, lane);
				continue;
			}
			notes.add(new Note(slot, lane, 1));
			stats.keptNotes++;
		}
		notes.sort(Comparator.comparingInt(Note::slot).thenComparingInt(Note::pitch));
		return notes;
	}

	private static List<Note> dedupe(List<Note> source, int instrument, Stats stats) {
		List<Note> sorted = new ArrayList<>(source);
		sorted.sort(Comparator.comparingInt(Note::slot).thenComparingInt(Note::pitch));
		List<Note> out = new ArrayList<>();
		Map<Integer, Integer> lastEnd = new HashMap<>();
		java.util.Set<Long> seen = new java.util.HashSet<>();
		for (Note note : sorted) {
			long key = ((long) note.slot() << 32) | (note.pitch() & 0xFFFFFFFFL);
			if (!seen.add(key)) {
				stats.duplicateDropped++;
				stats.drop("合并音轨后同一格同一音高重复", instrument, note.slot(), note.pitch());
				continue;
			}
			Integer previousEnd = lastEnd.get(note.pitch());
			if (previousEnd != null && note.slot() < previousEnd) {
				stats.overlapDropped++;
				stats.drop("合并音轨后与同音高的前一个音重叠", instrument, note.slot(), note.pitch());
				continue;
			}
			out.add(note);
			lastEnd.put(note.pitch(), note.slot() + note.length());
		}
		return out;
	}

	/** 1, 2 or 6 slots: the composer's Short / Medium / Long. */
	private static int bucket(int slots) {
		if (slots <= 1) {
			return 1;
		}
		if (slots <= 3) {
			return 2;
		}
		return 6;
	}

	/** SheetTempo is ticks per half-slot; a slot is 100 ms × tempo. Pick the closest of 2/3/4. */
	private static int chooseTempo(double bpm) {
		double desiredSlotMs = 30_000.0 / Math.max(30.0, bpm);
		int best = 3;
		double bestDistance = Double.MAX_VALUE;
		for (int tempo = 2; tempo <= 4; tempo++) {
			double distance = Math.abs(tempo * 100.0 - desiredSlotMs);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = tempo;
			}
		}
		return best;
	}

	private static double readBpm(Sequence sequence, float division) {
		for (Track track : sequence.getTracks()) {
			for (int i = 0; i < track.size(); i++) {
				MidiEvent event = track.get(i);
				MidiMessage message = event.getMessage();
				if (message instanceof MetaMessage meta && meta.getType() == 0x51) {
					byte[] data = meta.getData();
					if (data.length >= 3) {
						int microsPerQuarter = ((data[0] & 0xFF) << 16) | ((data[1] & 0xFF) << 8) | (data[2] & 0xFF);
						if (microsPerQuarter > 0) {
							return 60_000_000.0 / microsPerQuarter;
						}
					}
				}
			}
		}
		return 120.0;
	}

	private static int medianPitch(List<RawNote> notes) {
		List<Integer> pitches = new ArrayList<>(notes.size());
		for (RawNote note : notes) {
			pitches.add(note.pitch);
		}
		pitches.sort(Integer::compareTo);
		return pitches.get(pitches.size() / 2);
	}

	private record RawNote(long start, int pitch, long duration) {
	}

	private static final class TrackNotes {
		final int index;
		final List<RawNote> notes = new ArrayList<>();
		String name = "";
		int program = -1;
		int noteCount;
		boolean drums;

		TrackNotes(int index) {
			this.index = index;
		}
	}

	private static TrackNotes readTrack(Track track, int index, float division) {
		TrackNotes result = new TrackNotes(index);
		// (channel << 8 | pitch) -> start tick of the currently sounding note
		Map<Integer, Long> open = new HashMap<>();
		for (int i = 0; i < track.size(); i++) {
			MidiEvent event = track.get(i);
			MidiMessage message = event.getMessage();
			if (message instanceof MetaMessage meta) {
				int type = meta.getType();
				if (type == 0x03 || type == 0x04) {
					String text = new String(meta.getData(), StandardCharsets.UTF_8)
						.replace("\u0000", "").trim();
					if (!text.isEmpty()) {
						result.name = text;
					}
				}
				continue;
			}
			if (!(message instanceof ShortMessage shortMessage)) {
				continue;
			}
			int command = shortMessage.getCommand();
			int channel = shortMessage.getChannel();
			if (channel == 9) {
				// GM percussion: keep it, it becomes the 7-row Drumset tab.
				result.drums = true;
			}
			if (command == ShortMessage.PROGRAM_CHANGE) {
				if (result.program < 0) {
					result.program = shortMessage.getData1();
				}
				continue;
			}
			int pitch = shortMessage.getData1();
			int velocity = shortMessage.getData2();
			long tick = event.getTick();
			int key = (channel << 8) | pitch;
			if (command == ShortMessage.NOTE_ON && velocity > 0) {
				open.putIfAbsent(key, tick);
			} else if (command == ShortMessage.NOTE_OFF || (command == ShortMessage.NOTE_ON && velocity == 0)) {
				Long start = open.remove(key);
				if (start != null && tick > start) {
					result.notes.add(new RawNote(start, pitch, tick - start));
					result.noteCount++;
				}
			}
		}
		for (Map.Entry<Integer, Long> entry : open.entrySet()) {
			long start = entry.getValue();
			long end = start + (long) (division * 2);
			result.notes.add(new RawNote(start, entry.getKey() & 0xFF, end - start));
			result.noteCount++;
		}
		if (result.program < 0) {
			result.program = 0;
		}
		return result;
	}
}
