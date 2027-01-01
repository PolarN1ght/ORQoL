package com.orqol.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A sighting owns one toast for as long as the client can track that balloon. */
final class BalloonTracker {
	private static final int MODEL_GRACE = 10;
	private static final int SOUND_SILENCE = 400;
	private static final int MERGE_RADIUS = 16;
	private static final String[] ZH = {"东", "东南", "南", "西南", "西", "西北", "北", "东北"};
	private static final String[] EN = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
	private final List<Sighting> sightings = new ArrayList<>();

	// The toast keeps only this small snapshot, never an entity or world reference.
	static final class Sighting {
		private UUID id;
		private Vec3 position;
		private long tick;
		private boolean ended;

		private void update(UUID id, Vec3 position, long tick) {
			this.id = id;
			this.position = position;
			this.tick = tick;
		}

		Vec3 position() { return position; }
		boolean lost(long now) {
			return ended || now - tick > (id == null ? SOUND_SILENCE : MODEL_GRACE);
		}
	}

	void clear() {
		sightings.clear();
	}

	void expire(long tick) {
		sightings.removeIf(s -> s.lost(tick));
	}

	// The crate may land far below the balloon. A sound must never dismiss a different, visible model.
	void endSoundOnly(Vec3 position) {
		Sighting nearest = null;
		double best = MERGE_RADIUS * MERGE_RADIUS;
		for (var s : sightings) {
			if (s.id != null || s.ended) continue;
			double distance = s.position.subtract(position).horizontalDistanceSqr();
			if (distance <= best) {
				nearest = s;
				best = distance;
			}
		}
		if (nearest != null) nearest.ended = true;
	}

	/** Returns a new notification target only on the first observation. */
	Sighting observe(UUID id, Vec3 position, long tick) {
		Sighting nearest = null;
		double best = Double.MAX_VALUE;
		for (var s : sightings) {
			if (id != null && id.equals(s.id)) {
				s.update(id, position, tick);
				return null;
			}
			// Never collapse two distinct visible balloons just because they are close.
			if (id != null && s.id != null) continue;
			double distance = s.position.distanceToSqr(position);
			if (distance <= MERGE_RADIUS * MERGE_RADIUS && distance < best) {
				best = distance;
				nearest = s;
			}
		}
		if (nearest != null) {
			// Prefer the tracked entity position over imprecise sound coordinates.
			if (nearest.id == null) nearest.update(id, position, tick);
			return null;
		}
		var created = new Sighting();
		created.update(id, position, tick);
		sightings.add(created);
		return created;
	}

	static boolean flyingSound(String namespace, String path) {
		return "minecraft".equals(namespace) && "custom.entity.balloon_crate.idle".equals(path);
	}

	static boolean endingSound(String namespace, String path) {
		return "minecraft".equals(namespace)
			&& ("custom.balloon_crate.pop".equals(path) || "custom.entity.balloon_crate.land".equals(path));
	}

	static String hint(Vec3 player, Vec3 balloon, boolean english) {
		var delta = balloon.subtract(player);
		int sector = (int) Math.round(Math.atan2(delta.z, delta.x) * 4 / Math.PI) & 7;
		long distance = Math.round(Math.hypot(delta.x, delta.z));
		long high = Math.round(delta.y);
		String compass = distance == 0 ? (english ? "Here" : "此处")
			: (english ? EN[sector] + " " + distance + " m" : ZH[sector] + "方 " + distance + " 格");
		if (high == 0) return compass + (english ? " · Level" : " · 同高");
		return compass + " · " + (english ? (high > 0 ? "Up " : "Down ") + Math.abs(high) + " m"
			: (high > 0 ? "高 " : "低 ") + Math.abs(high) + " 格");
	}
}
