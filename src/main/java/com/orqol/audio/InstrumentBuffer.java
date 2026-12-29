package com.orqol.audio;

import java.util.regex.Pattern;

/** One ordered stream of server ticks, shared by all parts of a performance. Times in monotonic ms. */
final class InstrumentBuffer {
	static final int BUFFER_MS = 280;
	static final int MAX_LATE_MS = 150;
	private static final int MAX_BACKLOG_MS = BUFFER_MS + 2 * MAX_LATE_MS;
	private static final int TICK_MS = 50;
	private static final Pattern INSTRUMENT = Pattern.compile(
		"custom\\.(?:block\\.drumset\\.(?:kick|snare|hihat|floor_tom|rack_tom|crash|splash)"
		+ "|(?:block\\.(?:grand_piano|keyboard_piano|organ|acoustic_guitar|microphone\\.(?:male|female))"
		+ "|gesture\\.(?:accordion|banjo|cello|clarinet|electric_bass|electric_guitar|flute|lute|lyre|"
		+ "punk_guitar|saxophone|trumpet|tuba|upright_bass|violin|xylophone))"
		+ "\\.(?:(?:octave|quick|medium|short|long)_)?(?:k-?\\d{1,2}|\\d))");

	static boolean matches(String namespace, String path) {
		return namespace.equals("minecraft") && path.startsWith("custom.") && INSTRUMENT.matcher(path).matches();
	}

	// A sound has no timestamp. Only use an interleaved stream as a tick counter after
	// observing a regular 20 Hz cadence. A delayed burst may briefly trail the clock.
	static final class Pulse {
		private long first, last, count;
		private int regular;
		private Object epoch;

		void receive(long now) {
			long gap = now - last;
			long drift = now - (first + count * TICK_MS);
			if (count == 0 || gap > 300 || drift < -45 || drift > 200) {
				first = now;
				count = regular = 0;
				epoch = null;
			} else {
				if (epoch == null) {
					if (gap >= 25 && gap <= 75) regular++;
					// A longer observation still works if jitter prevents eight clean intervals.
					if (count >= 10 && (regular >= 8 || count >= 20) && Math.abs(drift) <= 30) {
						epoch = new Object();
					} else if (count >= 25) {
						first = now;
						count = regular = 0;
					}
				}
				if (epoch != null) first += Math.clamp(drift, -1L, 1L);
			}
			last = now;
			count++;
		}

		boolean live(long now) {
			// The marker may follow the sounds of its tick, including on a stalled read.
			return epoch != null && now - last <= 200;
		}
	}

	record Arrival(long time, Object epoch, long tick, long grid) {
		static Arrival at(long now, Pulse pulse) {
			return at(now, pulse, ServerBeatClock.UNKNOWN);
		}

		static Arrival at(long now, Pulse pulse, long grid) {
			return pulse != null && pulse.live(now)
				? new Arrival(now, pulse.epoch, pulse.count, grid) : new Arrival(now, null, 0, grid);
		}
	}

	// All voices in one attack share a deadline. The game thread may revise
	// a tentative alignment before the sound thread reaches the first deadline.
	static final class Plan {
		final long original;
		final Object source;
		boolean mixed;
		long earliest;
		volatile long due;
		int voices = 1;

		Plan(long due, Object source) {
			original = earliest = this.due = due;
			this.source = source;
		}

		boolean sameSource(Object other) {
			return !mixed && java.util.Objects.equals(source, other);
		}
	}

	private final InstrumentRhythm rhythm = new InstrumentRhythm();
	private final InstrumentPairs pairs = new InstrumentPairs();
	private Arrival previous;
	private long onset;
	private long recovery;
	private Plan plan;

	Plan plan() {
		return plan;
	}

	void frame(long now) {
		pairs.frame(now);
	}

	void stop(long now) {
		pairs.reset(now);
		if (plan != null) rhythm.abandon(plan, now);
	}

	// A packet just before the assigned tick could belong to the previous one.
	// Do not round that uncertainty up to a full tick. Ordinary late arrivals
	// still benefit from the full correction back to their assigned tick.
	private static long residual(long error) {
		if (error >= -12) return 0;
		return Math.max(error, 2 * (error + 12));
	}

	long schedule(Arrival stamp, long submitted) {
		return schedule(stamp, submitted, null);
	}

	long schedule(Arrival stamp, long submitted, Object source) {
		return schedule(stamp, submitted, source, null);
	}

	/** Called on the game thread. Returns the provisional deadline, or MIN_VALUE if stale. */
	long schedule(Arrival stamp, long submitted, Object source, InstrumentPairs.Voice voice) {
		long now = stamp.time;
		long target = stamp.grid == ServerBeatClock.UNKNOWN ? now : stamp.grid;
		long prior = onset;
		boolean restart = previous == null || now - previous.time > 1000;
		boolean clocked = !restart && stamp.epoch != null && stamp.epoch == previous.epoch;
		long ticks = 0;
		if (restart) {
			pairs.reset(submitted);
			onset = target;
			recovery = 0;
			rhythm.reset();
		} else {
			long elapsed = now - onset;
			ticks = Math.round((double) (target - onset) / TICK_MS);
			if (now - previous.time < 20 && (!clocked || stamp.tick == previous.tick)) {
				ticks = 0;
			} else if (clocked) {
				long delta = stamp.tick - previous.tick;
				long error = elapsed - delta * TICK_MS;
				if (delta > 0 && error >= -40 && error <= BUFFER_MS + TICK_MS) {
					ticks = delta;
				}
			}
			if (ticks > 0) {
				onset += ticks * TICK_MS;
				onset += Math.clamp(target - onset, -1L, 1L);
			}
		}
		previous = stamp;
		long age = submitted - onset;
		if (age > MAX_BACKLOG_MS) {
			pairs.reset(submitted);
			plan = null;
			recovery = 0;
			rhythm.reset();
			return Long.MIN_VALUE;
		}
		if (!restart && ticks <= 0 && plan != null) {
			if (submitted - plan.due > MAX_LATE_MS) return Long.MIN_VALUE;
			if (!plan.sameSource(source)) {
				plan.mixed = true;
				rhythm.abandon(plan, submitted);
			}
			plan.voices++;
			pairs.add(source, voice, now, submitted);
			return plan.due;
		}
		pairs.finish(submitted);
		long adjust = clocked || restart ? 0 : residual(Math.max(now - onset, -25L));
		// Keep a moderately late first attack together after a render stall.
		// Do not drain the queued notes at the 25 ms emergency spacing. Absorb
		// the extra wait in rests or by shortening normal intervals by at most 5%.
		if (!restart && recovery > 0) {
			long gap = Math.max(0, onset - prior);
			recovery = Math.max(0, recovery - Math.max(gap / 20, gap - 350));
		}
		if (age > BUFFER_MS + MAX_LATE_MS) {
			recovery = Math.max(recovery, age - BUFFER_MS + 25);
		}
		long ideal = onset + BUFFER_MS + adjust + recovery;
		long minimum = restart || plan == null ? submitted : Math.max(submitted, plan.original + 25);
		Plan group = new Plan(Math.max(ideal, minimum), source);
		if (!restart && ticks > 0 && plan != null) {
			if (plan.sameSource(source)) rhythm.advance(ticks, submitted, plan, group, clocked, prior + recovery);
			else rhythm.reset();
		}
		pairs.begin(group, voice, now, submitted, ticks, clocked, prior + recovery);
		plan = group;
		return group.due;
	}
}
