package com.orqol.audio;

import com.orqol.config.OrqolConfig;
import com.orqol.net.OrState;
import com.orqol.net.OrqolPayload;
import com.orqol.stash.StashGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Netty timestamps packets. The game thread prepares vanilla sounds, the sound thread starts them. */
public final class InstrumentPlayback {
	private static volatile InstrumentPlayback active;
	private final ClientLevel level;
	private final ClientPacketListener listener;
	private final String location = OrState.location();
	private final InstrumentBuffer buffer = new InstrumentBuffer();
	private final ArrayDeque<InstrumentStart> pending = new ArrayDeque<>();

	private final ConcurrentHashMap<Packet<?>, InstrumentBuffer.Arrival> arrivals = new ConcurrentHashMap<>();
	// Only touched by this connection's network thread.
	private final InstrumentBuffer.Pulse pings = new InstrumentBuffer.Pulse();
	private final ServerBeatClock clock = new ServerBeatClock();
	private InstrumentBuffer.Pulse offsets = new InstrumentBuffer.Pulse();
	private int tagEntity;
	private long lastOffset = Long.MIN_VALUE;

	private InstrumentPlayback(Minecraft client) {
		level = client.level;
		listener = client.getConnection();
	}

	static long now() {
		return System.nanoTime() / 1_000_000L;
	}

	private static boolean matches(Identifier id) {
		return InstrumentBuffer.matches(id.getNamespace(), id.getPath());
	}

	public static void observe(Connection connection, Packet<?> packet) {
		InstrumentPlayback session = active;
		if (session != null && session.listener.getConnection() == connection) session.capture(packet);
	}

	private void capture(Packet<?> packet) {
		if (packet instanceof ClientboundSetTimePacket time) {
			clock.accept(time.gameTime(), now());
		} else if (packet instanceof ClientboundPingPacket) {
			pings.receive(now());
		} else if (packet instanceof ClientboundCustomPayloadPacket custom
				&& custom.payload() instanceof OrqolPayload payload
				&& payload.message() instanceof OrqolPayload.NameTagOffset offset) {
			// Many entities can update in one tick. Never count them as separate ticks.
			long time = now();
			if (lastOffset == Long.MIN_VALUE || time - lastOffset > 300) {
				tagEntity = offset.entityId();
				offsets = new InstrumentBuffer.Pulse();
			}
			if (tagEntity == offset.entityId()) {
				lastOffset = time;
				offsets.receive(time);
			}
		} else if (packet instanceof ClientboundBundlePacket bundle) {
			for (Packet<?> child : bundle.subPackets()) capture(child);
		} else if ((packet instanceof ClientboundSoundPacket at && matches(at.getSound().value().location()))
				|| (packet instanceof ClientboundSoundEntityPacket on && matches(on.getSound().value().location()))) {
			long time = now();
			if (arrivals.size() < 1024) {
				arrivals.put(packet, InstrumentBuffer.Arrival.at(time, pings.live(time) ? pings : offsets,
					clock.nearest(time)));
			}
		}
	}

	private static InstrumentPlayback session(Minecraft mc) {
		InstrumentPlayback current = active;
		if (mc.level == null || mc.player == null || mc.getConnection() == null
				|| !StashGate.active(OrqolConfig.get().smoothInstruments)) {
			if (current != null) {
				active = null;
				current.pending.forEach(InstrumentStart::cancel);
			}
			return null;
		}
		if (current == null || current.level != mc.level || current.listener != mc.getConnection()
				|| !Objects.equals(current.location, OrState.location())) {
			if (current != null) current.pending.forEach(InstrumentStart::cancel);
			active = current = new InstrumentPlayback(mc);
		}
		return current;
	}

	public static boolean enqueue(ClientPacketListener listener, ClientboundSoundPacket packet) {
		Identifier id = packet.getSound().value().location();
		if (!matches(id)) return false;
		Minecraft mc = Minecraft.getInstance();
		InstrumentPlayback current = session(mc);
		if (current == null || current.listener != listener) return false;
		current.queue(packet, id, packet.getSource(), null, () ->
			current.level.playSeededSound(mc.player, packet.getX(), packet.getY(), packet.getZ(),
				packet.getSound(), packet.getSource(), packet.getVolume(), packet.getPitch(), packet.getSeed()));
		return true;
	}

	public static boolean enqueue(ClientPacketListener listener, ClientboundSoundEntityPacket packet) {
		Identifier id = packet.getSound().value().location();
		if (!matches(id)) return false;
		Minecraft mc = Minecraft.getInstance();
		InstrumentPlayback current = session(mc);
		if (current == null || current.listener != listener) return false;
		Entity entity = current.level.getEntity(packet.getId());
		if (entity == null) {
			current.arrivals.remove(packet);
			return true;
		}
		current.queue(packet, id, packet.getSource(), entity, () ->
			current.level.playSeededSound(mc.player, entity, packet.getSound(), packet.getSource(),
				packet.getVolume(), packet.getPitch(), packet.getSeed()));
		return true;
	}

	private void queue(Packet<?> packet, Identifier id, SoundSource source, Entity entity, Runnable play) {
		InstrumentBuffer.Arrival stamp = arrivals.remove(packet);
		long time = now();
		// A second performer one block away is not a late voice of this chord.
		Object origin;
		InstrumentPairs.Voice voice = null;
		if (packet instanceof ClientboundSoundPacket at) {
			origin = BlockPos.containing(at.getX(), at.getY(), at.getZ());
			if (source == SoundSource.RECORDS) voice = InstrumentPairs.Voice.of(id.getPath(), at.getPitch());
		} else origin = entity.getId();
		long due = buffer.schedule(stamp != null ? stamp : InstrumentBuffer.Arrival.at(time, null), time, origin, voice);
		if (due == Long.MIN_VALUE) return;
		InstrumentStart start = new InstrumentStart(id, source, buffer.plan(), entity);
		if (start.prepare(play) || start.defer(play, time)) {
			if (pending.size() == 512) pending.removeFirst().cancel();
			pending.addLast(start);
		}
	}

	public static void stop(ClientPacketListener listener, ClientboundStopSoundPacket packet) {
		InstrumentPlayback current = active;
		if (current != null && current.listener == listener) {
			if (packet.getName() == null || matches(packet.getName())) current.buffer.stop(now());
			for (InstrumentStart start : current.pending) {
				if (start.matches(packet.getName(), packet.getSource())) start.cancel();
			}
		}
	}

	public static void frame(Minecraft mc) {
		InstrumentPlayback current = session(mc);
		if (current == null) return;
		long time = now();
		current.buffer.frame(time);
		if (!current.pending.isEmpty()) {
			current.pending.removeIf(start -> {
				if (!start.retire(time)) return false;
				return true;
			});
		}
	}
}
