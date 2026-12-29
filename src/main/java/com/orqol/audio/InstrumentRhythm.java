package com.orqol.audio;

/** Timing only. A late packet and a genuine next tick are indistinguishable on their own. */
final class InstrumentRhythm {
	private final long[] ticks = new long[20];
	private final int[] voices = new int[ticks.length];
	private int size, cursor;
	private long current;
	private InstrumentBuffer.Plan suspect;
	private int expected;
	private int anchorVoices, candidateIndex;
	private boolean waiting, provisional, lastSingleTick;
	private long anchor;
	private int fast;
	private int chords;

	void reset() {
		size = cursor = fast = chords = 0;
		waiting = provisional = lastSingleTick = false;
		current = 0;
		suspect = null;
		remember();
	}

	void abandon(InstrumentBuffer.Plan plan, long now) {
		if (suspect == plan && now + 15 < plan.earliest) plan.due = plan.original;
		reset();
	}

	// Two smaller batches in a dense passage can be parts of a familiar
	// chord size. Do not merge two ordinary full-size attacks on that basis.
	private boolean fragment() {
		if (suspect.voices == 1 && anchorVoices > 1) return true;
		int combined = suspect.voices + anchorVoices;
		int similar = 0;
		for (int i = 0; i < size; i++) {
			if (voices[i] >= combined) similar++;
		}
		return similar >= 5 && Integer.bitCount(chords) >= 7;
	}

	private void remember() {
		ticks[cursor] = current;
		voices[cursor] = 0;
		cursor = (cursor + 1) % ticks.length;
		if (size < ticks.length) size++;
	}

	// Prefer a regular subdivision. A non-integral number of ticks per slot can
	// also produce an alternating 2/3-tick pattern with occasional 5-tick rests.
	private int cadence() {
		if (size < 10 || fast > 0) return 0;
		int flexible = 0;
		for (int step = 5; step >= 2; step--) {
			int aligned = 0;
			for (int i = 0; i < size; i++) {
				if ((current - ticks[i]) % step == 0) aligned++;
			}
			if (aligned * 4 >= size * 3) return step;
		}
		for (int i = 1; i < size; i++) {
			int j = (cursor + ticks.length - i) % ticks.length;
			long gap = ticks[j] - ticks[(j + ticks.length - 1) % ticks.length];
			if (gap == 0 || gap == 2 || gap == 3 || gap == 5) flexible++;
		}
		return flexible * 5 >= (size - 1) * 4 ? -1 : 0;
	}

	static long earlier(long gap, InstrumentBuffer.Plan previous, long previousOnset) {
		return gap == 1 ? previous.due : previousOnset + (gap - 1) * 50 + InstrumentBuffer.BUFFER_MS;
	}

	void advance(long gap, long submitted, InstrumentBuffer.Plan previous, InstrumentBuffer.Plan plan,
			boolean marked, long previousOnset) {
		long next = current + gap;
		boolean rapid = lastSingleTick && gap == 1;
		lastSingleTick = gap == 1;
		voices[(cursor + ticks.length - 1) % ticks.length] = previous.voices;
		chords = ((chords << 1) | (previous.voices > 1 ? 1 : 0)) & 0xFFF;
		if (suspect != null) {
			// When subdivisions alternate between two and three ticks, two adjacent
			// one-tick gaps could also be the start of a fast run. Look one group
			// further ahead, and never fold a full attack into another full one.
			long distance = next - anchor;
			boolean fragment = expected == -1 && fragment();
			if (!marked && expected == -1 && !waiting && gap == 1 && fragment
					&& submitted + 15 < suspect.earliest) {
				waiting = true;
				current = next;
				remember();
				return;
			}
			boolean confirmed = gap >= 2 && (expected > 0 ? distance % expected == 0 :
				fragment && (waiting ? distance == 4 || distance == 5 : distance == 3 || distance == 5));
			if (submitted + 15 < suspect.earliest) {
				if (!marked && confirmed) suspect.due = suspect.earliest;
				else if (provisional) suspect.due = suspect.original;
			}
			if (suspect.due == suspect.earliest) ticks[candidateIndex] = anchor;
			if (gap == 1) fast = 8;
			suspect = null;
		}
		if (!marked && !rapid && gap <= 6 && submitted < plan.due) {
			int step = cadence();
			boolean split = gap == 1 && (step >= 3 || step == -1 && !plan.mixed)
				&& (previous.voices > 1 || Integer.bitCount(chords) >= 5);
			boolean late = step >= 3 && gap == step + 1;
			if (split || late) {
				long earlier = earlier(gap, previous, previousOnset);
				if (earlier > submitted + 15 && earlier < plan.due && plan.due - earlier <= 80
						&& (!plan.mixed || plan.earliest == earlier)) {
					suspect = plan;
					if (!plan.mixed) plan.earliest = earlier;
					// A 300 ms subdivision can outlast the entire buffer. On an
					// established polyphonic grid, provisionally group the offbeat.
					// Leave two full ticks to veto it if a fast run follows.
					provisional = split && step >= 3 && Integer.bitCount(chords) >= 5
						&& earlier > submitted + 115;
					if (provisional) plan.due = earlier;
					expected = step;
					candidateIndex = cursor;
					anchorVoices = previous.voices;
					waiting = false;
					anchor = next - 1;
				}
			}
		}
		if (fast > 0) fast--;
		current = next;
		remember();
	}
}
