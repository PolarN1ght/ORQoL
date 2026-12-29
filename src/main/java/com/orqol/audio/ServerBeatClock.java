package com.orqol.audio;

import java.util.Arrays;

/** Recover the phase of the 20 Hz grid, not the time or contents of any individual note.
 * Only used by the connection's network thread. */
final class ServerBeatClock {
	static final long UNKNOWN = Long.MIN_VALUE;
	private final long[] offsets = new long[7];
	private int samples;
	private long tick, received, base;

	void accept(long gameTime, long now) {
		if (samples == 0 || now - received > 4200) {
			reset(gameTime, now);
			return;
		}
		long delta = gameTime - tick;
		// OR also sends time corrections one or two ticks after its normal sync.
		// They follow a different phase. Ignore them, including the next cycle
		// when the first packet of the connection happened to be a correction.
		if (delta <= 0 || delta > 80 || delta % 20 != 0) {
			if (samples == 1 && now - received > 500 && delta > 0) reset(gameTime, now);
			return;
		}
		long predicted = base + delta * 50;
		if (Math.abs(now - predicted) > 180) {
			reset(gameTime, now);
			return;
		}
		for (int i = 0; i < Math.min(samples, offsets.length); i++) offsets[i] += delta * 50;
		offsets[samples % offsets.length] = now;
		samples++;
		var window = Arrays.copyOf(offsets, Math.min(samples, offsets.length));
		Arrays.sort(window);
		long median = window[window.length / 2];
		// Once locked, a single delayed sync must not shift the whole song.
		base = samples <= 3 ? median : predicted + Math.clamp(median - predicted, -2L, 2L);
		tick = gameTime;
		received = now;
	}

	private void reset(long gameTime, long now) {
		samples = 1;
		tick = gameTime;
		received = base = offsets[0] = now;
	}

	long nearest(long now) {
		if (samples < 3 || now - received > 3200) return UNKNOWN;
		// Network jitter usually delays delivery. Allow 30 ms late, 20 ms early.
		return base + Math.floorDiv(now - base + 20, 50) * 50;
	}
}
