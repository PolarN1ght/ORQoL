package com.orqol.render;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.world.item.ItemDisplayContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 主城无损优化 D：静态 item_display 的几何预烘焙（第一版：同 pose 提交复用）。
 *
 * <p>ItemFeatureRenderer 每一帧都对每个 item submit 的每个 BakedQuad 重新做一次
 * 顶点变换（pose * 4 个 position、法线变换、UV 解包、灯光/颜色）然后写进 VertexConsumer。
 * 主城里有几千个完全静止的展示物；当地址姿态（相机位置、显示变换、billboard 朝向等）
 * 与上一帧完全一样时，这份结果可以原样复用，只保留必须的 VertexConsumer 写入。
 *
 * <p>本类不做任何近似：只有提交的 pose 矩阵、法线矩阵、BakedQuad 列表、tint、光源、
 * overlay、display context 与 foil 都完全一致时才命中；否则走原版路径。命中用的顶点
 * 标量是第一次走原版 {@link VertexConsumer#putBakedQuad} 默认实现时截获的，确保数值
 * 与原版一致。条目有 LRU 上限，行走/转视角时不会无限涨内存。
 */
public final class StaticItemGeometryCache {
	private static final int MAX_ENTRIES = 32768;
	private static final int MAX_LISTED_FAILURES = 5;

	/** 公开只为探针读取，不在业务路径使用。 */
	public static long statBegins;
	public static long statHits;
	public static long statMisses;
	public static long statHitFrames;
	public static long statMissFrames;
	public static long statFailures;

	private static final ThreadLocal<Session> SESSION = ThreadLocal.withInitial(Session::new);
	private static final Map<Key, Entry> CACHE = new LinkedHashMap<>(256, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Key, StaticItemGeometryCache.Entry> eldest) {
			return size() > MAX_ENTRIES;
		}
	};
	private static boolean loggedFirstHit;
	private static int loggedFailures;
	private static boolean broken;
	private static final com.orqol.util.RetryGuard<Key> errors = new com.orqol.util.RetryGuard<>(256);

	public static void reset() {
		CACHE.clear();
		errors.clear();
		broken = false;
		loggedFailures = 0;
	}

	private StaticItemGeometryCache() {
	}

	public static void begin(ItemFeatureRenderer.Submit submit) {
		Session session = SESSION.get();
		session.active = false;
		session.key = null;
		session.entry = null;
		session.built = null;
		session.index = 0;
		session.failed = false;
		session.hit = false;

		OrqolConfig config = OrqolConfig.get();
		if (broken || !config.mainCityLosslessOptimization || !config.losslessGeometryCache) {
			return;
		}
		// 带描边的走 prepareOutlineSubmit（不是 prepareMainSubmit），SPECIAL foil 走
		// putBakedQuadWithGlint（不是我们重定向的 putBakedQuad），两者都不缓存。
		if (submit.outlineColor() != 0
			|| submit.foilType() == ItemStackRenderState.FoilType.SPECIAL) {
			return;
		}
		try {
			Key key = Key.of(submit);
			if (!errors.empty() && errors.blocked(key)) return;
			Entry entry = CACHE.get(key);
			session.active = true;
			session.key = key;
			statBegins++;
			if (entry != null && entry.quads.length == key.quads.size()) {
				session.entry = entry;
				session.hit = true;
				statHits++;
			} else {
				session.built = new ArrayList<>(key.quads.size());
				statMisses++;
			}
		} catch (Throwable throwable) {
			session.active = false;
			statFailures++;
			broken = true;
			failOnce("begin", throwable);
		}
	}

	public static void end() {
		Session session = SESSION.get();
		if (!session.active) {
			return;
		}
		session.active = false;
		if (session.hit) {
			if (!session.failed && session.index == session.entry.quads.length) {
				statHitFrames++;
				if (!loggedFirstHit) {
					loggedFirstHit = true;
					OrQol.LOGGER.info("[ORQoL] 静态 item_display 几何缓存首次命中（{} blocks）",
						session.entry.quads.length);
				}
			} else {
				statFailures++;
				reject(session);
				failOnce("hit-shape", null);
			}
			return;
		}
		if (session.failed || session.built == null || session.key == null
			|| session.built.size() != session.key.quads.size()) {
			statFailures++;
			reject(session);
			return;
		}
		errors.success(session.key);
		QuadData[] data = session.built.toArray(new QuadData[0]);
		CACHE.put(session.key, new Entry(data));
		statMissFrames++;
	}

	private static void reject(Session session) {
		if (session.key != null) {
			CACHE.remove(session.key);
			errors.fail(session.key);
		}
	}

	// Preserve the index of a culled face. It may become visible in another
	// pass, in which case we record it then instead of replaying a missing quad.
	static void skip(BakedQuad quad) {
		Session session = SESSION.get();
		if (!session.active || session.failed) return;
		if (!session.hit) session.built.add(new QuadData(quad, null, null));
		session.index++;
	}

	public static void putBakedQuad(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad,
			QuadInstance instance) {
		Session session = SESSION.get();
		if (!session.active || session.failed) {
			consumer.putBakedQuad(pose, quad, instance);
			return;
		}
		if (session.hit) {
			if (!session.failed && session.index < session.entry.quads.length
				&& session.entry.quads[session.index].equals(quad)) {
				QuadData data = session.entry.data[session.index];
				if (data.floats == null) {
					RecordingVertexConsumer recorder = new RecordingVertexConsumer(consumer);
					recorder.putBakedQuad(pose, quad, instance);
					if (recorder.complete()) session.entry.data[session.index] = recorder.toQuadData(quad);
					else session.failed = true;
				} else {
					data.emit(consumer);
				}
				session.index++;
				return;
			}
			// 命中数据形态不对（理论上不该发生：key 里锁了完整 BakedQuad 列表）；
			// 本提交剩余的 quad 全部退回原版。
			session.failed = true;
			failOnce("hit-mismatch", null);
			consumer.putBakedQuad(pose, quad, instance);
			return;
		}

		// 未命中：走 VertexConsumer 的默认 putBakedQuad（与我们命中时保存的是同一个
		// 顶点标量序列），并在 RecordingVertexConsumer 里截获 addVertex 的 11 个参数。
		RecordingVertexConsumer recorder = new RecordingVertexConsumer(consumer);
		recorder.putBakedQuad(pose, quad, instance);
		if (!recorder.complete()) {
			session.failed = true;
			return;
		}
		if (session.built == null) {
			session.built = new ArrayList<>();
		}
		if (session.built.size() <= session.index) {
			session.built.add(recorder.toQuadData(quad));
		}
		session.index++;
	}

	private static void failOnce(String where, Throwable throwable) {
		if (loggedFailures >= MAX_LISTED_FAILURES) {
			return;
		}
		loggedFailures++;
		if (throwable == null) {
			OrQol.LOGGER.warn("[ORQoL] 静态 item_display 几何缓存失败（{}）", where);
		} else {
			OrQol.LOGGER.warn("[ORQoL] 静态 item_display 几何缓存失败（{}）", where, throwable);
		}
	}

	/** 一次 prepareMainSubmit 的完整提交键。 */
	private static final class Key {
		final float[] pose;
		final float[] normal;
		final List<BakedQuad> quads;
		final int[] tint;
		final int light;
		final int overlay;
		final int outline;
		final ItemDisplayContext context;
		final ItemStackRenderState.FoilType foil;
		final int hash;

		private Key(float[] pose, float[] normal, List<BakedQuad> quads, int[] tint, int light,
				int overlay, int outline, ItemDisplayContext context, ItemStackRenderState.FoilType foil) {
			this.pose = pose;
			this.normal = normal;
			this.quads = quads;
			this.tint = tint;
			this.light = light;
			this.overlay = overlay;
			this.outline = outline;
			this.context = context;
			this.foil = foil;
			int h = Arrays.hashCode(pose);
			h = 31 * h + Arrays.hashCode(normal);
			h = 31 * h + quadListHash(quads);
			h = 31 * h + Arrays.hashCode(tint);
			h = 31 * h + light;
			h = 31 * h + overlay;
			h = 31 * h + outline;
			h = 31 * h + (context == null ? 0 : context.hashCode());
			h = 31 * h + (foil == null ? 0 : foil.hashCode());
			this.hash = h;
		}

		/**
		 * BakedQuad 是 record：直接调用 quads.hashCode() 会对每个 quad 的 4 个 Vector3f、
		 * 4 个 packedUV、Direction、MaterialInfo 递归 Objects.hashCode（D 版 JFR 显示它
		 * 单独吃掉 4.4% 的 Render thread 采样）。此处用同一批标量做便宜哈希；相等
		 * 的对象必然哈希相等，碰撞仍会被 equals 挡下，不会影响正确性。
		 */
		private static int quadListHash(List<BakedQuad> quads) {
			int hash = 1;
			hash = 31 * hash + quads.size();
			for (BakedQuad quad : quads) {
				hash = 31 * hash + Float.floatToIntBits(quad.position0().x());
				hash = 31 * hash + Float.floatToIntBits(quad.position0().y());
				hash = 31 * hash + Float.floatToIntBits(quad.position0().z());
				hash = 31 * hash + Float.floatToIntBits(quad.position1().x());
				hash = 31 * hash + Float.floatToIntBits(quad.position1().y());
				hash = 31 * hash + Float.floatToIntBits(quad.position1().z());
				hash = 31 * hash + Float.floatToIntBits(quad.position2().x());
				hash = 31 * hash + Float.floatToIntBits(quad.position2().y());
				hash = 31 * hash + Float.floatToIntBits(quad.position2().z());
				hash = 31 * hash + Float.floatToIntBits(quad.position3().x());
				hash = 31 * hash + Float.floatToIntBits(quad.position3().y());
				hash = 31 * hash + Float.floatToIntBits(quad.position3().z());
				hash = 31 * hash + Long.hashCode(quad.packedUV0());
				hash = 31 * hash + Long.hashCode(quad.packedUV1());
				hash = 31 * hash + Long.hashCode(quad.packedUV2());
				hash = 31 * hash + Long.hashCode(quad.packedUV3());
				hash = 31 * hash + quad.direction().ordinal();
			}
			return hash;
		}

		static Key of(ItemFeatureRenderer.Submit submit) {
			float[] pose = new float[16];
			submit.pose().pose().get(pose);
			float[] normal = new float[9];
			submit.pose().normal().get(normal);
			int[] tint = submit.tintLayers();
			if (tint == null) {
				tint = new int[0];
			} else {
				tint = tint.clone();
			}
			return new Key(pose, normal, List.copyOf(submit.quads()), tint, submit.lightCoords(),
				submit.overlayCoords(), submit.outlineColor(), submit.displayContext(), submit.foilType());
		}

		@Override
		public int hashCode() {
			return hash;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) {
				return true;
			}
			if (!(other instanceof Key key)) {
				return false;
			}
			return light == key.light && overlay == key.overlay && outline == key.outline
				&& context == key.context && foil == key.foil
				&& Arrays.equals(pose, key.pose) && Arrays.equals(normal, key.normal)
				&& Arrays.equals(tint, key.tint) && quads.equals(key.quads);
		}
	}

	private static final class Entry {
		final BakedQuad[] quads;
		final QuadData[] data;

		Entry(QuadData[] data) {
			this.quads = new BakedQuad[data.length];
			this.data = data;
			for (int i = 0; i < data.length; i++) {
				this.quads[i] = data[i].quad;
			}
		}
	}

	/** 一个 BakedQuad 写入时的 4 个顶点参数。 */
	private static final class QuadData {
		static final int FLOATS_PER_VERTEX = 8;
		static final int INTS_PER_VERTEX = 3;
		final BakedQuad quad;
		final float[] floats;
		final int[] ints;

		QuadData(BakedQuad quad, float[] floats, int[] ints) {
			this.quad = quad;
			this.floats = floats;
			this.ints = ints;
		}

		void emit(VertexConsumer consumer) {
			for (int i = 0; i < 4; i++) {
				int f = i * FLOATS_PER_VERTEX;
				int k = i * INTS_PER_VERTEX;
				consumer.addVertex(
					floats[f], floats[f + 1], floats[f + 2], ints[k],
					floats[f + 3], floats[f + 4], ints[k + 1], ints[k + 2],
					floats[f + 5], floats[f + 6], floats[f + 7]);
			}
		}
	}

	/** 原版 VertexConsumer 默认 putBakedQuad 的截获器；只记录不改变语义。 */
	private static final class RecordingVertexConsumer implements VertexConsumer {
		private final VertexConsumer delegate;
		private final float[] floats = new float[4 * QuadData.FLOATS_PER_VERTEX];
		private final int[] ints = new int[4 * QuadData.INTS_PER_VERTEX];
		private int count;
		private boolean overflow;

		RecordingVertexConsumer(VertexConsumer delegate) {
			this.delegate = delegate;
		}

		@Override
		public void addVertex(float x, float y, float z, int color, float u, float v, int overlay,
				int light, float nx, float ny, float nz) {
			if (count < 4) {
				int f = count * QuadData.FLOATS_PER_VERTEX;
				int k = count * QuadData.INTS_PER_VERTEX;
				floats[f] = x;
				floats[f + 1] = y;
				floats[f + 2] = z;
				floats[f + 3] = u;
				floats[f + 4] = v;
				floats[f + 5] = nx;
				floats[f + 6] = ny;
				floats[f + 7] = nz;
				ints[k] = color;
				ints[k + 1] = overlay;
				ints[k + 2] = light;
			} else {
				overflow = true;
			}
			count++;
			delegate.addVertex(x, y, z, color, u, v, overlay, light, nx, ny, nz);
		}

		boolean complete() {
			return count == 4 && !overflow;
		}

		QuadData toQuadData(BakedQuad quad) {
			return new QuadData(quad, floats.clone(), ints.clone());
		}

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			delegate.addVertex(x, y, z);
			return this;
		}

		@Override
		public VertexConsumer setColor(int red, int green, int blue, int alpha) {
			delegate.setColor(red, green, blue, alpha);
			return this;
		}

		@Override
		public VertexConsumer setColor(int color) {
			delegate.setColor(color);
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			delegate.setUv(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			delegate.setUv1(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			delegate.setUv2(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv3(float u, float v) {
			delegate.setUv3(u, v);
			return this;
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			delegate.setNormal(x, y, z);
			return this;
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			delegate.setLineWidth(width);
			return this;
		}
	}

	private static final class Session {
		boolean active;
		Key key;
		Entry entry;
		ArrayList<QuadData> built;
		int index;
		boolean hit;
		boolean failed;
	}
}
