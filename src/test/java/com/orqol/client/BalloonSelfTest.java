package com.orqol.client;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

public final class BalloonSelfTest {
	private static void check(boolean ok, String message) {
		if (!ok) throw new AssertionError(message);
	}

	public static void main(String[] args) {
		String prefix = "custom/entities/balloons/balloon_";
		for (String suffix : List.of("1", "large", "valentine", "patrick", "halloween",
				"christmas", "christmas_large", "christmas_small", "lunar", "lunar_small", "lunar_large",
				"spring", "spring_small", "spring_large", "summer", "summer_small", "summer_large"))
			check(BalloonModels.crate(prefix + suffix) != null, suffix);
		for (String path : List.of(prefix + "crate_1", prefix + "crate_christmas", prefix + "crate_summer_floor",
				prefix + "christmas_small_extra", "custom/entities/air_balloon/air_balloon_top",
				"custom/cosmetics/christmas/train_balloon_front", "custom/furniture/vote/penguin/penguin_balloons",
				"originrealms:block/misc_blocks/balloon_crate/balloon_crate"))
			check(BalloonModels.crate(path) == null, path);
		var root = JsonParser.parseString("""
			{"model":{"type":"minecraft:composite","models":[
				{"type":"range_dispatch","property":"minecraft:custom_model_data","entries":[
					{"threshold":19,"model":{"type":"model","model":"custom/entities/balloons/balloon_1"}},
					{"threshold":20,"model":{"type":"model","model":"custom/entities/balloons/balloon_crate_1"}},
					{"threshold":24,"model":{"type":"minecraft:model","model":"minecraft:custom/entities/balloons/balloon_christmas_large"}},
					{"threshold":25,"model":{"type":"model","model":"custom/entities/balloons/balloon_large"}},
					{"threshold":25,"model":{"type":"model","model":"custom/cosmetics/large"}}]},
				{"type":"empty"}]}}
			""").getAsJsonObject();
		BalloonModels.reload("firework_star", root);
		check("Christmas Balloon Crate".equals(BalloonModels.lookup("firework_star", 24f)), "star");
		check(BalloonModels.lookup("paper", 24f) == null, "wrong carrier");
		var base = root.getAsJsonObject("model").getAsJsonArray("models").get(0).getAsJsonObject();
		root.add("model", base);
		BalloonModels.reload("paper", root);
		check("Balloon Crate".equals(BalloonModels.lookup("paper", 19f)), "plain paper");
		for (float f : new float[]{18f, 19.5f, 20f, 21f, 25f, Float.NaN, Float.POSITIVE_INFINITY})
			check(BalloonModels.lookup("paper", f) == null, "invalid " + f);
		base.getAsJsonArray("entries").get(0).getAsJsonObject().addProperty("threshold", 123);
		BalloonModels.reload("paper", root);
		check(BalloonModels.lookup("paper", 19f) == null && BalloonModels.lookup("paper", 123f) != null, "reload");
		base.addProperty("index", 1);
		BalloonModels.reload("paper", root);
		check(BalloonModels.lookup("paper", 123f) == null, "wrong float index");
		BalloonModels.clear();
		check(BalloonModels.lookup("firework_star", 24f) == null, "pack removed");

		var tracker = new BalloonTracker();
		var first = new UUID(1, 2);
		var second = new UUID(1, 3);
		var pos = new Vec3(1, 90, 1);
		var target = tracker.observe(first, pos, 0);
		check(target != null, "first");
		check(tracker.observe(second, pos, 0) != null, "different balloon at same location");
		for (int i = 5; i < 3000; i += 5) {
			pos = pos.add(.5, 0, 0);
			tracker.expire(i);
			check(tracker.observe(first, pos, i) == null, "moving");
			check(tracker.observe(null, pos.add(2, -4, 1), i) == null, "duplicate flight");
			check(target.position().equals(pos) && !target.lost(i), "track the moving envelope");
		}
		tracker.expire(3005);
		check(!target.lost(3005) && tracker.observe(first, pos, 3005) == null, "brief metadata gap");
		check(target.lost(3016), "hide stale position");
		tracker.expire(3700);
		var returned = tracker.observe(first, pos, 3700);
		check(returned != null && returned != target && target.lost(3700), "restore after leaving tracking range");
		for (int i = 3705; i < 10000; i += 5) {
			tracker.expire(i);
			check(tracker.observe(first, pos, i) == null && !returned.lost(i), "stationary balloon");
		}
		tracker.clear();
		var cue = tracker.observe(null, pos, 0);
		check(cue != null, "sound before model");
		check(tracker.observe(first, pos.add(2, 6, 0), 5) == null && cue.position().equals(pos.add(2, 6, 0)), "merge model");
		var distant = tracker.observe(null, pos.add(50, 0, 0), 10);
		check(distant != null, "distant sound");
		tracker.endSoundOnly(pos);
		check(!cue.lost(10) && !distant.lost(10), "do not retire a visible or distant balloon");
		tracker.endSoundOnly(pos.add(50, -32, 0));
		check(distant.lost(10), "landed below sound");
		tracker.expire(15);
		var audible = tracker.observe(null, pos.add(50, 0, 0), 15);
		check(audible != null && !audible.lost(415), "active sound");
		check(tracker.observe(null, pos.add(51, 0, 0), 415) == null
			&& !audible.lost(815) && audible.lost(816), "renew on sound and clear on silence");
		tracker.expire(3000);
		check(tracker.observe(first, pos, 3000) != null, "expiry");
		tracker.clear();
		check(tracker.observe(first, pos, 0) != null, "world changed");
		String idle = "custom.entity.balloon_crate.idle";
		check(BalloonTracker.flyingSound("minecraft", idle) && !BalloonTracker.flyingSound("other", idle), "idle");
		check(BalloonTracker.endingSound("minecraft", "custom.balloon_crate.pop")
			&& BalloonTracker.endingSound("minecraft", "custom.entity.balloon_crate.land")
			&& !BalloonTracker.endingSound("other", "custom.balloon_crate.pop")
			&& !BalloonTracker.endingSound("minecraft", idle), "end cues");
		for (String path : List.of("custom.balloon_crate.pop", "custom.balloon_crate.sleigh",
				"custom.entity.balloon_crate.land", "custom.air_balloon.burner", "entity.breeze.idle_air"))
			check(!BalloonTracker.flyingSound("minecraft", path), path);
		check("东北方 5 格 · 高 12 格".equals(BalloonTracker.hint(pos, pos.add(3, 12, -4), false)), "NE");
		check("SW 5 m · Down 12 m".equals(BalloonTracker.hint(pos, pos.add(-3, -12, 4), true)), "SW");
		check("此处 · 高 8 格".equals(BalloonTracker.hint(pos, pos.add(0, 8, 0), false)), "overhead");
		System.out.println("Balloon models, reload, flight-only sound, direction and deduplication passed");
	}
}
