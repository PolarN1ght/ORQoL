package com.orqol.audio;

import java.util.HashMap;
import java.util.Map;

/**
 * Some jukebox instruments emit every note at two fixed positions. Compare the
 * complete multisets, including repeated notes. No positions are merged globally.
 * All state belongs to one playback session on the game thread.
 */
final class InstrumentPairs {
	record Voice(String sound, float pitch) {
		static Voice of(String path, float pitch) {
			if (!(path.startsWith("custom.block.acoustic_guitar.") || path.startsWith("custom.block.grand_piano."))
					|| !Float.isFinite(pitch) || pitch <= 0) return null;
			return new Voice(path, pitch);
		}
	}

	private static final int MAX_VOICES = 48;
	private static final int SETTLE_MS = 20;
	private final InstrumentRhythm rhythm = new InstrumentRhythm();
	private final Map<Voice, Integer> left = new HashMap<>(), right = new HashMap<>();
	private Object other, firstSource, secondSource;
	private InstrumentBuffer.Plan batch, last;
	private Voice firstVoice;
	private boolean varied, marked;
	private int streak;
	private long arrived, gap, priorOnset;

	void reset(long now) {
		if (last != null) rhythm.abandon(last, now);
		last = batch = null;
		firstVoice = null;
		firstSource = secondSource = other = null;
		streak = 0;
		varied = false;
		left.clear();
		right.clear();
	}

	void begin(InstrumentBuffer.Plan group, Voice voice, long time, long submitted,
			long ticks, boolean clocked, long previousOnset) {
		if (voice == null || group.source == null) {
			reset(submitted);
			return;
		}
		batch = group;
		arrived = time;
		gap = ticks;
		marked = clocked;
		priorOnset = previousOnset;
		other = null;
		left.clear();
		right.clear();
		left.put(voice, 1);
		// Channel decoding can finish before the other speaker's packets arrive.
		// Reserve the possible wake-up now, but do not move the playback deadline.
		if (last != null && !clocked && (ticks == 1 || ticks >= 4 && ticks <= 6)) {
			long wake = InstrumentRhythm.earlier(ticks, last, previousOnset);
			if (wake > submitted + 15 && wake < group.due && group.due - wake <= 80) group.earliest = wake;
		}
	}

	void add(Object source, Voice voice, long time, long submitted) {
		if (batch == null || voice == null || source == null || batch.voices > MAX_VOICES
				|| time < arrived || time - arrived >= SETTLE_MS) {
			// A late third source must also veto an already sealed tentative group.
			if (batch != null || last != null) reset(submitted);
			return;
		}
		if (batch.source.equals(source)) left.merge(voice, 1, Integer::sum);
		else {
			if (other == null) other = source;
			if (other.equals(source)) right.merge(voice, 1, Integer::sum);
			else reset(submitted);
		}
	}

	void frame(long now) {
		// Packets may already have waited a full frame before reaching the game thread.
		if (batch != null && now - arrived >= SETTLE_MS) finish(now);
	}

	void finish(long now) {
		if (batch == null) return;
		if (other == null || !left.equals(right)) {
			reset(now);
			return;
		}
		var group = batch;
		batch = null;
		if (last == null || !(group.source.equals(firstSource) && other.equals(secondSource)
				|| group.source.equals(secondSource) && other.equals(firstSource))) {
			if (last != null) rhythm.abandon(last, now);
			else rhythm.reset();
			firstSource = group.source;
			secondSource = other;
			firstVoice = left.keySet().iterator().next();
			varied = false;
			streak = 0;
		}
		varied |= left.size() > 1 || !left.containsKey(firstVoice);
		// The existing cadence test still needs ten onsets. A repeated unison
		// or a single coincident chord cannot establish a paired performance.
		if (++streak >= 4 && varied && gap > 0) {
			rhythm.advance(gap, now, last, group, marked, priorOnset);
		}
		last = group;
	}
}
