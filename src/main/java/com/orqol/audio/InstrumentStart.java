package com.orqol.audio;

import com.mojang.blaze3d.audio.Channel;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A single vanilla sound. Resolve, configure and decode normally, delay only the start. */
public final class InstrumentStart {
	public interface TimedChannel {
		void orqol$prepare(InstrumentStart start, ChannelAccess.ChannelHandle handle);
	}

	private static final ScheduledThreadPoolExecutor TIMER = timer();
	private static final ThreadLocal<InstrumentStart> PREPARING = new ThreadLocal<>();
	private final Identifier sound;
	private final SoundSource source;
	private final InstrumentBuffer.Plan plan;
	private final Entity entity;
	private volatile boolean cancelled, finished;
	private boolean claimed, unavailable;
	private Runnable retry;
	private long retryAt;

	private static ScheduledThreadPoolExecutor timer() {
		var timer = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon(true)
			.name("OR+ instrument clock").factory());
		timer.setKeepAliveTime(10, TimeUnit.SECONDS);
		timer.allowCoreThreadTimeOut(true);
		return timer;
	}

	InstrumentStart(Identifier sound, SoundSource source, InstrumentBuffer.Plan plan, Entity entity) {
		this.sound = sound;
		this.source = source;
		this.plan = plan;
		this.entity = entity;
	}

	boolean prepare(Runnable play) {
		InstrumentStart before = PREPARING.get();
		PREPARING.set(this);
		try {
			play.run();
			return claimed;
		} finally {
			if (before == null) PREPARING.remove();
			else PREPARING.set(before);
		}
	}

	// Only retry an explicit engine/handle failure. Silence, distance filtering,
	// a missing asset or a stop request must never cause a second submission.
	public static void unavailable(Identifier id, SoundSource source) {
		InstrumentStart current = PREPARING.get();
		if (current != null && !current.claimed && current.matches(id, source)) current.unavailable = true;
	}

	boolean defer(Runnable play, long now) {
		if (source != SoundSource.RECORDS || !unavailable || claimed || cancelled || plan.earliest - now < 65) return false;
		retryAt = Math.min(plan.earliest - 45, now + 140);
		retry = play;
		return true;
	}

	public static InstrumentStart claim(Identifier id, SoundSource source) {
		InstrumentStart current = PREPARING.get();
		if (current == null || current.claimed || !current.matches(id, source)) return null;
		current.claimed = true;
		return current;
	}

	boolean matches(Identifier id, SoundSource group) {
		return (id == null || sound.equals(id)) && (group == null || group == source);
	}

	boolean retire(long now) {
		if (finished || cancelled) return true;
		if (now - plan.due > InstrumentBuffer.MAX_LATE_MS || (entity != null && entity.isRemoved())) cancel();
		if (!cancelled && retry != null && now >= retryAt) {
			Runnable play = retry;
			retry = null;
			if (now >= plan.due || !prepare(play)) cancel();
		}
		return cancelled;
	}

	public void cancel() {
		cancelled = true;
	}

	public boolean cancelled() {
		return cancelled;
	}

	/** Called on the sound thread, once the actual buffer is attached. */
	public void ready(ChannelAccess.ChannelHandle handle) {
		if (cancelled || InstrumentPlayback.now() - plan.due > InstrumentBuffer.MAX_LATE_MS) {
			cancel();
			return;
		}
		schedule(handle, plan.earliest);
	}

	private void schedule(ChannelAccess.ChannelHandle handle, long at) {
		// A new packet may confirm an earlier start before this timer fires.
		// Resolve the deadline once more without ever delaying the sound thread.
		TIMER.schedule(() -> {
			if (cancelled) return;
			long due = plan.due;
			if (due > at) schedule(handle, due);
			else handle.execute(this::start);
		}, Math.max(0, at - InstrumentPlayback.now()), TimeUnit.MILLISECONDS);
	}

	private void start(Channel channel) {
		if (cancelled || InstrumentPlayback.now() - plan.due > InstrumentBuffer.MAX_LATE_MS) {
			cancel();
			return;
		}
		finished = true;
		channel.play();
	}

	public boolean finished() {
		return finished;
	}
}
