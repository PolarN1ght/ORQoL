package com.orqol.render;

import com.google.gson.JsonParser;
import com.mojang.math.Transformation;
import java.util.Arrays;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

public final class CityDisplayCacheTest {
	private static void check(boolean ok, String message) {
		if (!ok) throw new AssertionError(message);
	}

	private static void same(AABB expected, AABB actual) {
		check(expected.equals(actual), "box changed: " + expected + " vs " + actual);
	}

	private static void trainModels() {
		var file = JsonParser.parseString("""
			{"model":{"type":"minecraft:composite","models":[
				{"type":"range_dispatch","property":"minecraft:custom_model_data","entries":[
					{"threshold":2892,"model":{"type":"model","model":"custom/entities/magic_train/magic_train_front"}},
					{"threshold":2893,"model":{"type":"model","model":"custom/entities/magic_train/magic_train_middle"}},
					{"threshold":2894,"model":{"type":"model","model":"minecraft:custom/entities/magic_train/magic_train_middle_alt"}},
					{"threshold":2895,"model":{"type":"model","model":"custom/entities/magic_train/magic_train_end"}},
					{"threshold":2896,"model":{"type":"model","model":"custom/entities/magic_train/magic_train_end_extra"}},
					{"threshold":2919,"model":{"type":"model","model":"custom/entities/train_layout/engine"}},
					{"threshold":10280,"model":{"type":"model","model":"custom/cosmetics/christmas/train_balloon_front"}},
					{"threshold":15528,"model":{"type":"model","model":"custom/furniture/christmas/magic_train_engine"}}
				]}, {"type":"empty"}]}}
			""").getAsJsonObject();
		CityTrain.reload(file);
		for (int cmd : new int[]{2892,2893,2894,2893,2894,2893,2894,2895})
			check(CityTrain.matches((float) cmd), "missing car " + cmd);
		for (float cmd : new float[]{2891,2892.1f,2896,2919,10280,15528,Float.NaN,Float.POSITIVE_INFINITY})
			check(!CityTrain.matches(cmd), "unexpected train " + cmd);
		var branch = file.getAsJsonObject("model").getAsJsonArray("models").get(0).getAsJsonObject();
		var entries = branch.getAsJsonArray("entries");
		entries.get(0).getAsJsonObject().addProperty("threshold", 4000);
		entries.get(5).getAsJsonObject().addProperty("threshold", 2893);
		CityTrain.reload(file);
		check(CityTrain.matches(4000f) && !CityTrain.matches(2892f), "stale pack index");
		check(!CityTrain.matches(2893f), "ambiguous threshold");
		branch.addProperty("index", 1);
		CityTrain.reload(file);
		check(!CityTrain.matches(4000f), "wrong float channel");
		CityTrain.reload(null);
		check(!CityTrain.matches(null) && !CityTrain.matches(2894f), "missing pack");
		System.out.println("CityTrain OK: eight cars, exclusions, exact thresholds, pack changes");
	}

	// Independent corner enumeration with the same float rounding and safety margin.
	private static AABB reference(AABB b, Matrix4f m, double x, double y, double z) {
		Vector3f min = new Vector3f(Float.MAX_VALUE);
		Vector3f max = new Vector3f(-Float.MAX_VALUE);
		for (int i = 0; i < 8; i++) {
			Vector4f v = new Vector4f((float)((i & 1) == 0 ? b.minX : b.maxX),
				(float)((i & 2) == 0 ? b.minY : b.maxY), (float)((i & 4) == 0 ? b.minZ : b.maxZ), 1);
			v.mul(m);
			min.min(new Vector3f(v.x, v.y, v.z));
			max.max(new Vector3f(v.x, v.y, v.z));
		}
		return new AABB(min.x + x - 1, min.y + y - 1, min.z + z - 1,
			max.x + x + 1, max.y + y + 1, max.z + z + 1);
	}

	public static void main(String[] args) {
		trainModels();
		Random r = new Random(263105001);
		CityDisplayCache geometry = new CityDisplayCache();
		AABB model = new AABB(-0.5, -1, -0.8, 1, 2, 1.25);
		AABB reload = new AABB(-0.5, -1, -0.8, 1, 2, 1.25);
		Matrix4f m = new Matrix4f();
		for (int i = 0; i < 10000; i++) {
			double x = r.nextInt(4000) - 2000, y = r.nextDouble() * 200, z = r.nextDouble() * -2000;
			m.translation(r.nextFloat(), r.nextFloat(), r.nextFloat())
				.rotateYXZ(r.nextFloat() * 6, r.nextFloat() * 6, r.nextFloat() * 6)
				.scale((i % 2 == 0 ? -1 : 1) * r.nextFloat(), r.nextFloat(), r.nextFloat());
			check(!geometry.matches(model, m, x, y, z), "stale transform");
			AABB world = reference(model, m, x, y, z);
			double volume = world.getXsize() * world.getYsize() * world.getZsize();
			geometry.remember(model, m, x, y, z, volume, world);
			Matrix4f copy = new Matrix4f(m);
			check(geometry.matches(model, copy, x, y, z), "missing identical input");
			same(reference(model, copy, x, y, z), geometry.currentBox(volume + 1, false));
			check(geometry.currentBox(volume, false) == null, "equal volume");
			check(geometry.currentBox(0, false) == null, "zero vanilla");
			check(geometry.currentBox(0, true) == world, "zero exception");
			check(geometry.hasDecision(volume + 1, false), "lost accepted world");
			geometry.remember(model, m, x, y, z, volume, null);
			check(geometry.matches(model, copy, x, y, z), "rejected inputs lost");
			check(geometry.hasDecision(volume, false), "equal volume should reject");
			check(geometry.hasDecision(Math.nextDown(volume), false), "smaller vanilla should reject");
			check(!geometry.hasDecision(Math.nextUp(volume), false), "changed server size needs world");
			check(!geometry.hasDecision(0, true), "changed zero exception needs world");
			check(!geometry.hasDecision(Double.NaN, false), "cannot infer rejection");
			geometry.remember(model, copy, x, y, z, volume, world);
			check(geometry.hasDecision(0, true) && geometry.currentBox(0, true) == world, "rebuilt world");
			check(!geometry.matches(reload, m, x, y, z), "model changed");
			check(!geometry.matches(model, m, Math.nextUp(x), y, z), "position changed");
			check(!geometry.matches(model, m, x, Math.nextUp(y), z), "height changed");
			check(!geometry.matches(model, m, x, y, Math.nextUp(z)), "depth changed");
			m.m20(Math.nextUp(m.m20()));
			check(!geometry.matches(model, m, x, y, z), "scratch matrix mutated");
			AABB first = geometry.inflate(world, 0.5);
			same(world.inflate(0.5), first);
			check(geometry.inflate(world, 0.5) == first, "padding not reused");
			same(world.inflate(0.125), geometry.inflate(world, 0.125));
			check(geometry.inflate(world.move(1, 1, 1), 0.5) != first, "source changed");
		}
		CityDisplayCache.Interpolation memo = new CityDisplayCache.Interpolation();
		Transformation from = Transformation.IDENTITY;
		Transformation to = new Transformation(new Vector3f(1.5f, -2, 3), new Quaternionf().rotateX(1.4f),
			new Vector3f(-1, 0.5f, 2), new Quaternionf().rotateZ(-0.75f));
		for (int i = 1; i <= 2000; i++) {
			float f = r.nextFloat();
			Transformation a = memo.sample(from, to, f, i);
			check(a.getMatrix().equals(from.slerp(to, f).getMatrix()), "slerp result changed");
			check(memo.sample(from, to, f, i) == a, "same frame and progress");
			check(memo.sample(from, to, f, 0) != a, "outside rendering");
			check(memo.sample(from, to, f, i + 1) != a, "stale frame");
			check(memo.sample(from, to, Math.nextUp(f), i + 1).getMatrix()
				.equals(from.slerp(to, Math.nextUp(f)).getMatrix()), "changed progress");
		}
		Object selector = new Object(), reloaded = new Object();
		float[] thresholds = new float[1024];
		for (int i = 0; i < thresholds.length; ++i) thresholds[i] = (i / 3) - 50;
		for (int i = 1; i <= 10000; ++i) {
			float value = i == 1 ? -0.0F : i % 2 == 0 ? r.nextInt(512) - 150 : r.nextFloat() * 512 - 150;
			int found = Arrays.binarySearch(thresholds, value);
			int index = found >= 0 ? found : -found - 2;
			geometry.rememberBranch(selector, value, i, index);
			check(geometry.modelBranch(selector, value, i) == index, "index changed");
			check(geometry.modelBranch(selector, value, 0) == Integer.MIN_VALUE, "inactive frame");
			check(geometry.modelBranch(selector, value, i + 1) == Integer.MIN_VALUE, "old frame");
			check(geometry.modelBranch(reloaded, value, i) == Integer.MIN_VALUE, "resource reload");
			check(geometry.modelBranch(selector, Math.nextUp(value), i) == Integer.MIN_VALUE, "new value");
			if (i == 1) check(geometry.modelBranch(selector, 0.0F, i) == Integer.MIN_VALUE, "signed zero");
		}
		System.out.println("CityDisplayCache OK: 10000 transforms and rejection changes, 2000 animation samples, 10000 model indices");
	}
}
