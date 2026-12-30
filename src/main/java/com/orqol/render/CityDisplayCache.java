package com.orqol.render;

import com.mojang.math.Transformation;
import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.orqol.net.OrState;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;

/**
 * One entry per vanilla item display. Only geometric inputs are shared. Each
 * renderer still runs its own distance, frustum, section and passenger checks.
 */
public final class CityDisplayCache {
	public interface Owner {
		CityDisplayCache orqol$displayCache();
	}

	private static Thread renderThread;
	private static long frame;
	private static boolean boundsEnabled;
	private static long paddingHits, paddingChecks, boundsHits, boundsChecks, poseHits, poseChecks;
	private static long modelHits, modelChecks, rejectedHits;
	private static int sampledFrames;

	public static void beginFrame() {
		CityItemDraw.frame(false);
		renderThread = null;
		boundsEnabled = false;
		if (!OrState.inOriginIsles()) return;
		var config = OrqolConfig.get();
		if (!config.cityDisplayReuse || !config.mainCityLosslessOptimization || !config.losslessEntityCache) return;
		boundsEnabled = config.cullingOptimization && config.losslessCulling;
		renderThread = Thread.currentThread();
		frame++;
		if (!config.safeMode) CityItemDraw.frame(true);
	}

	public static void endFrame() {
		CityItemDraw.frame(false);
		if (renderThread == null) return;
		renderThread = null;
		// One diagnostic per session. No per-frame strings or entity identifiers.
		if (sampledFrames < 300 && (paddingChecks | boundsChecks | poseChecks) != 0 && ++sampledFrames == 300) {
			OrQol.LOGGER.info("[ORQoL] city display reuse (hits/checks): padding {}/{}, bounds {}/{}, interpolation {}/{}",
				paddingHits, paddingChecks, boundsHits, boundsChecks, poseHits, poseChecks);
			OrQol.LOGGER.info("[ORQoL] city item reuse: live draw {}/{}, model branch {}/{}, rejected bounds {}",
				CityItemDraw.hits, CityItemDraw.checks, modelHits, modelChecks, rejectedHits);
		}
	}

	public static long activeFrame() {
		return Thread.currentThread() == renderThread ? frame : 0;
	}

	public static CityDisplayCache forBounds(Entity entity) {
		if (!boundsEnabled || entity.getClass() != Display.ItemDisplay.class || activeFrame() == 0) {
			return null;
		}
		return entity instanceof Owner owner ? owner.orqol$displayCache() : null;
	}

	// Per display, not per stack. A selector token is a plain object with no
	// reference back to the resource pack, child models or render state.
	private Object selector;
	private long modelFrame;
	private int inputBits, branch;

	public int modelBranch(Object token, float value, long serial) {
		modelChecks++;
		if (serial != 0 && selector == token && modelFrame == serial
				&& Float.floatToRawIntBits(value) == inputBits) {
			modelHits++;
			return branch;
		}
		return Integer.MIN_VALUE;
	}

	public void rememberBranch(Object token, float value, long serial, int index) {
		selector = token;
		modelFrame = serial;
		inputBits = Float.floatToRawIntBits(value);
		branch = index;
	}

	private AABB source;
	private AABB padded;

	/** Vanilla AABB coordinates are final. A subclass could override inflate. */
	public AABB inflate(AABB box, double amount) {
		if (amount != 0.5D || box.getClass() != AABB.class) return box.inflate(amount);
		paddingChecks++;
		if (source == box) {
			paddingHits++;
			return padded;
		}
		padded = box.inflate(amount);
		source = box;
		return padded;
	}

	private Matrix4f snapshot;
	private AABB model;
	private double x, y, z;
	private AABB world;
	private double volume;

	/** Include the full camera-dependent transform and JOML fast-path flags.
	 * Never retain the mutable scratch matrix used by CullingBoxes. */
	public boolean matches(AABB box, Matrix4f matrix, double x, double y, double z) {
		boundsChecks++;
		boolean hit = model == box && snapshot != null
			&& Double.doubleToRawLongBits(this.x) == Double.doubleToRawLongBits(x)
			&& Double.doubleToRawLongBits(this.y) == Double.doubleToRawLongBits(y)
			&& Double.doubleToRawLongBits(this.z) == Double.doubleToRawLongBits(z)
			&& snapshot.properties() == matrix.properties() && snapshot.equals(matrix);
		if (hit) boundsHits++;
		return hit;
	}

	public void remember(AABB box, Matrix4f matrix, double x, double y, double z,
			double volume, AABB world) {
		if (box.getClass() != AABB.class || !matrix.isFinite()) return;
		if (snapshot == null) snapshot = new Matrix4f();
		snapshot.set(matrix);
		model = box;
		this.x = x;
		this.y = y;
		this.z = z;
		this.volume = volume;
		this.world = world;
	}

	/** Same volume test as the uncached path, including its zero-volume exception. */
	public AABB currentBox(double vanillaVolume, boolean allowZeroVanilla) {
		return !allowZeroVanilla && volume >= vanillaVolume ? null : world;
	}

	/** A rejected box has only a volume. Rebuild if the server now permits it. */
	public boolean hasDecision(double vanillaVolume, boolean allowZeroVanilla) {
		if (world != null) return true;
		if (allowZeroVanilla || !(volume >= vanillaVolume)) return false;
		rejectedHits++;
		return true;
	}

	/** Owned by one vanilla interpolation record. Its two endpoints are final. */
	public static final class Interpolation {
		private long stamp;
		private int fraction;
		private Transformation pose;

		public Transformation sample(Transformation from, Transformation to, float progress, long serial) {
			if (serial == 0 || !Float.isFinite(progress)) return from.slerp(to, progress);
			poseChecks++;
			int bits = Float.floatToRawIntBits(progress);
			if (stamp == serial && fraction == bits) {
				poseHits++;
				return pose;
			}
			pose = from.slerp(to, progress);
			fraction = bits;
			stamp = serial;
			return pose;
		}
	}
}
