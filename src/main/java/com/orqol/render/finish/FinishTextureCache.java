package com.orqol.render.finish;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.orqol.OrQol;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuDataStorage.DynamicGpuData;
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector4f;

import java.nio.ByteBuffer;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 运行时漆面图集：把「原贴图 × 漆面编号」烘焙成一张大图，物品再用它的 UV 去采样。
 *
 * <p>烘焙用的着色器在 `assets/originsenhanced/shaders/core/oe_finish_bake.*`，真正画漆面的函数
 * `oe_finish_get` 由服务端资源包覆盖，所以我们自己只提供管线与图集。
 *
 * <p><b>槽位永久复用</b>：早期实现每帧清空槽位重新排布，漆面贴图一多就装不下、整件回退成洋红，
 * 表现为「每隔一会儿闪一下」。现在每个「贴图+漆面编号」只分配一次槽位，之后原地重烘，不重新
 * 分配，因此不会溢出、也不会因为重排而闪。
 *
 * <p>重烘时机分两种：世界阶段（可安全等待 fence）按帧原地刷新以保留动画；GUI/HUD 阶段不能
 * 烘焙，只读已有槽位，没有就登记到下一帧帧首统一烘焙。
 */
public final class FinishTextureCache {
	private static final int BAKE_UBO_SIZE =
		new Std140SizeCalculator().putMat4f().putMat4f().putMat4f().putVec4().putVec4().get();
	public static final FinishTextureCache INSTANCE = new FinishTextureCache();
	private static final long MIN_FRAME_INTERVAL_NS = 16666666L;
	/** 世界阶段同一槽位多久重烘一次（帧）。约 0.1 秒，兼顾动画与开销。 */
	private static final int ANIMATED_REFRESH_FRAMES = 6;
	/** GUI/HUD 用的固定烘焙倍率：物品最大也就 16~64 px，4 倍足够。 */
	/**
	 * 统一烘焙倍率：16px 物品渲染到 128px 的槽位，GUI 与世界都够清晰。
	 * （早先按投影估算倍率，世界经常估到 1 倍，看起来就是模糊的。）
	 */
	/**
	 * 每个漆面槽位的目标像素边长（不是倍率！）。
	 * 漆面贴图尺寸并不统一（16px 的图标到 64px 的装甲贴图都有），按固定倍率烘焙会让大贴图
	 * 直接把图集撑满、随后逐级降精度到 1 倍，看起来就是糊的。这里改成按尺寸换算倍率。
	 */
	private static final int SLOT_TARGET_PX = 320;
	/** 槽位四周留出的像素边距：线性过滤若采样到相邻像素会发黑/发紫，必须留边。 */
	private static final int SLOT_PAD = 4;
	private static final Identifier ATLAS_ID = Identifier.fromNamespaceAndPath(OrQol.MOD_ID, "runtime/finish_atlas");
	private static final int MAX_SLOT_SIZE = 2048;
	private static final RenderPipeline BAKE_PIPELINE = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
		.withLocation(Identifier.fromNamespaceAndPath(OrQol.MOD_ID, "pipeline/finish_bake"))
		.withVertexShader(Identifier.fromNamespaceAndPath("originsenhanced", "core/oe_finish_bake"))
		.withFragmentShader(Identifier.fromNamespaceAndPath("originsenhanced", "core/oe_finish_bake"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("OeFinishBakeInfo", UniformType.UNIFORM_BUFFER)
			.build())
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	private static long lastFrameTimeNanos;
	private static int currentFrame;

	private final Map<ContentKey, AtlasSlot> slots = new HashMap<>();
	/**
	 * 「与贴图同尺寸的副本」缓存。
	 * 服务端 finishGet 用 textureSize(Sampler0) 当贴图尺寸，若 Sampler0 是 4096 的方块图集，
	 * uv 会被放大成上千导致满屏细噪点；所以先把贴图 1:1 复制成同尺寸纹理再交给漆面 pass。
	 */
	private final Map<Identifier, CopyTexture> spriteCopies = new HashMap<>();
	private final Set<ContentKey> pendingBakes = new HashSet<>();
	private final Set<ContentKey> failed = new HashSet<>();
	/**
	 * 烘焙参数存储。
	 *
	 * <p>不能用 {@code MappableRingBuffer}：它的 {@code currentBuffer()} 会等 GPU fence，
	 * 而 26.3 + Iris 下在实体/物品提交期间等 fence 会抛
	 * "Cannot wait on a fence for the current submit"（Origins Enhanced 1.12.0 就是这样崩的）。
	 * 1.12.2 官方改成 {@code DynamicGpuDataStorageMapped}，这里直接跟进它的做法。
	 */
	private final DynamicGpuDataStorageMapped<BakeInfo> bakeInfoStorage =
		new DynamicGpuDataStorageMapped<>("OR+ finish bake UBO", BAKE_UBO_SIZE, 128, 16);
	private FinishAtlasTexture atlasTexture;
	private int atlasWidth;
	private int atlasHeight;
	private int cursorX;
	private int cursorY;
	private int rowHeight;
	private int bakeFailures;
	/** 一次性诊断：把烘焙好的图集导出成原始 RGBA 数据，便于外部转 PNG 检查内容。 */
	private long lastDumpMillis;
	private int debugDumps;

	private FinishTextureCache() {
	}

	public static void beginFrame() {
		INSTANCE.bakeInfoStorage.endFrame();
		if (Boolean.TRUE.equals(Minecraft.getInstance().options.enableVsync().get())) {
			currentFrame++;
			return;
		}
		long now = Util.getNanos();
		if (now - lastFrameTimeNanos >= MIN_FRAME_INTERVAL_NS) {
			currentFrame++;
			lastFrameTimeNanos = now;
		}
		INSTANCE.maybeDump();
	}

	/** 图集只需导出一次：GL 缓冲映射在部分驱动上会崩，重复导出毫无意义。 */
	private static final java.util.concurrent.atomic.AtomicBoolean EXPORTED =
		new java.util.concurrent.atomic.AtomicBoolean(false);
	/** 把图集内容导出成原始 RGBA 文件（logs/orqol_finish_atlas_raw.bin + .txt 说明）。 */
	private void maybeDump() {
		if (!EXPORTED.compareAndSet(false, true)) {
			return;
		}
		if (atlasTexture == null || slots.isEmpty()) {
			return;
		}
		if (!com.orqol.config.OrqolConfig.get().finishAtlasDump) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now - lastDumpMillis < 3000L) {
			return;
		}
		lastDumpMillis = now;
		try {
			int width = atlasWidth;
			int height = atlasHeight;
			long size = (long) width * height * 4L;
			if (size > 128L * 1024 * 1024) {
				OrQol.LOGGER.warn("[ORQoL] 图集过大，跳过导出");
				return;
			}
			var buffer = RenderSystem.getDevice().createBuffer(() -> "OR+ atlas dump",
				com.mojang.renderpearl.api.buffers.GpuBuffer.USAGE_MAP_READ
					| com.mojang.renderpearl.api.buffers.GpuBuffer.USAGE_COPY_DST, size);
			String path = Minecraft.getInstance().gameDirectory.toPath()
				.resolve("logs/orqol_finish_atlas_raw.bin").toString();
			RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(atlasTexture.getTexture(),
				buffer, 0L, () -> {
					try (var view = new com.mojang.renderpearl.api.buffers.GpuBufferSlice(buffer, 0L, size)
						.map(true, false)) {
						byte[] bytes = new byte[(int) size];
						view.data().get(bytes);
						Files.write(Path.of(path), bytes);
						StringBuilder manifest = new StringBuilder();
						manifest.append(width).append('x').append(height).append('\n');
						manifest.append(slots.size()).append(" slots\n");
						for (Map.Entry<ContentKey, AtlasSlot> e : slots.entrySet()) {
							AtlasSlot s2 = e.getValue();
							manifest.append(e.getKey().finishId()).append(' ')
								.append(e.getKey().spriteId()).append(' ')
								.append(s2.x).append(' ').append(s2.y).append(' ')
								.append(s2.width).append(' ').append(s2.height).append(' ')
								.append(s2.hasContent).append('\n');
						}
						Files.writeString(Path.of(path + ".txt"), manifest.toString());
						OrQol.LOGGER.info("[ORQoL] 漆面图集已导出 {}（{}x{}）", path, width, height);
					} catch (Throwable t) {
						OrQol.LOGGER.warn("[ORQoL] 图集导出失败：{}", t.toString());
					} finally {
						buffer.close();
					}
				}, 0);
		} catch (Throwable t) {
			OrQol.LOGGER.warn("[ORQoL] 图集导出失败：{}", t.toString());
		}
	}

	/** 世界阶段：需要动画，按帧原地刷新（不重新分配槽位）。 */
	public AtlasSample resolveAnimated(TextureAtlasSprite sprite, int finishId, float requestedScale) {
		if (finishId <= 0) {
			return null;
		}
		// 世界提交内部是唯一确认可烘焙的时机，顺带把 GUI 登记的请求做掉。
		bakePending();
		ContentKey key = new ContentKey(sprite.contents().name(), finishId);
		AtlasSlot slot = slots.get(key);
		if (slot == null) {
			slot = allocate(key, sprite, 0.0F);
			if (slot == null) {
				return null;
			}
		}
		if (!slot.hasContent || currentFrame - slot.lastRenderedFrame >= ANIMATED_REFRESH_FRAMES) {
			try {
				renderSlot(slot, sprite, finishId);
				slot.lastRenderedFrame = currentFrame;
				slot.hasContent = true;
			} catch (Throwable t) {
				slot.attempts++;
				if (bakeFailures++ < 3) {
					OrQol.LOGGER.warn("[ORQoL] 漆面烘焙失败（{} 次）：{}", slot.attempts, t.toString());
				}
				// 没有内容就不能用这个槽位，交回原版路径（洋红），否则会采到透明变纯黑。
				return slot.hasContent ? slot.sample : null;
			}
		}
		return slot.hasContent ? slot.sample : null;
	}

	/** GUI/HUD：不能烘焙，只读已有槽位；没有就登记到下一帧帧首。 */
	public AtlasSample resolveCached(TextureAtlasSprite sprite, int finishId) {
		if (finishId <= 0) {
			return null;
		}
		ContentKey key = new ContentKey(sprite.contents().name(), finishId);
		AtlasSlot slot = slots.get(key);
		if (slot != null && slot.hasContent) {
			return slot.sample;
		}
		if (!failed.contains(key)) {
			pendingBakes.add(key);
		}
		return null;
	}

	private float normalizeScale(float requestedScale) {
		float scale = Math.max(1.0F, requestedScale);
		return Math.min(64.0F, (float) Math.ceil(scale * 4.0F) / 4.0F);
	}

	/** 帧首为 GUI 登记的内容烘焙（世界阶段，安全）。 */
	private void bakePending() {
		if (pendingBakes.isEmpty()) {
			return;
		}
		List<ContentKey> keys = new ArrayList<>(pendingBakes);
		pendingBakes.clear();
		for (ContentKey key : keys) {
			if (slots.containsKey(key) || failed.contains(key)) {
				continue;
			}
			TextureAtlasSprite sprite = findSprite(key.spriteId());
			if (sprite == null) {
				failed.add(key);
				continue;
			}
			AtlasSlot slot = allocate(key, sprite, 0.0F);
			if (slot == null) {
				failed.add(key);
				continue;
			}
			try {
				renderSlot(slot, sprite, key.finishId());
				slot.lastRenderedFrame = currentFrame;
				slot.hasContent = true;
			} catch (Throwable t) {
				slot.attempts++;
				if (bakeFailures++ < 3) {
					OrQol.LOGGER.warn("[ORQoL] 漆面永久缓存烘焙失败（{} 次）：{}", slot.attempts,
						t.toString());
				}
				if (slot.attempts < 120) {
					pendingBakes.add(key);
				} else {
					failed.add(key);
				}
			}
		}
	}

	private AtlasSlot allocate(ContentKey key, TextureAtlasSprite sprite, float requestedScale) {
		ensureAtlasAllocated();
		int spriteMax = Math.max(1, Math.max(sprite.contents().width(), sprite.contents().height()));
		// 由目标像素尺寸换算倍率：小贴图放大、大贴图不放大到离谱。
		float desiredScale = Math.max(1.0F, Math.min(64.0F, (float) SLOT_TARGET_PX / spriteMax));
		if (requestedScale > 0.0F && requestedScale < 1.0F) {
			desiredScale = 1.0F;
		}
		if (debugDumps < 40) {
			debugDumps++;
			OrQol.LOGGER.info("[ORQoL] 漆面槽位 {} {}x{} → 倍率 {}，finish={}，图集 {}x{}", key.spriteId(),
				sprite.contents().width(), sprite.contents().height(), desiredScale, key.finishId(),
				atlasWidth, atlasHeight);
		}
		// 图集放不下时逐级降精度，宁可糊一点也不整格消失。
		for (float scale = desiredScale; scale >= 1.0F; scale *= 0.5F) {
			AtlasSlot slot = tryAllocate(key, sprite, scale);
			if (slot != null) {
				return slot;
			}
		}
		if (bakeFailures++ < 3) {
			OrQol.LOGGER.warn("漆面图集已满，放不下 {}（图集 {}x{}）", key.spriteId(), atlasWidth,
				atlasHeight);
		}
		return null;
	}

	private AtlasSlot tryAllocate(ContentKey key, TextureAtlasSprite sprite, float scale) {
		int contentWidth = computeSlotDimension(sprite.contents().width(), scale, atlasWidth);
		int contentHeight = computeSlotDimension(sprite.contents().height(), scale, atlasHeight);
		int width = contentWidth + SLOT_PAD * 2;
		int height = contentHeight + SLOT_PAD * 2;
		if (width > atlasWidth || height > atlasHeight) {
			return null;
		}
		if (cursorX + width > atlasWidth) {
			cursorX = 0;
			cursorY += rowHeight;
			rowHeight = 0;
		}
		if (cursorY + height > atlasHeight) {
			return null;
		}
		// 烘焙内容铺满整个槽位，所以采样也必须覆盖整个槽位；
		// 以前 UV 内缩 4px 采到的只是拉伸图案的一部分（GUI 里表现为横条）。
		// 槽位自身的留边（SLOT_PAD）在这里充当相邻槽位之间的缓冲。
		AtlasSample sample = new AtlasSample(ATLAS_ID,
			(float) cursorX / atlasWidth, (float) cursorY / atlasHeight,
			(float) (cursorX + width) / atlasWidth, (float) (cursorY + height) / atlasHeight);
		AtlasSlot slot = new AtlasSlot(cursorX, cursorY, width, height, sample);
		cursorX += width;
		rowHeight = Math.max(rowHeight, height);
		slots.put(key, slot);
		return slot;
	}

	private void ensureAtlasAllocated() {
		Minecraft minecraft = Minecraft.getInstance();
		int requested = computeAtlasSize();
		if (atlasTexture != null && atlasWidth >= requested && atlasHeight >= requested) {
			return;
		}
		minecraft.getTextureManager().release(ATLAS_ID);
		atlasTexture = new FinishAtlasTexture(requested, requested);
		minecraft.getTextureManager().register(ATLAS_ID, atlasTexture);
		atlasWidth = requested;
		atlasHeight = requested;
		cursorX = 0;
		cursorY = 0;
		rowHeight = 0;
		slots.clear();
		failed.clear();
	}

	public void clear() {
		Minecraft.getInstance().getTextureManager().release(ATLAS_ID);
		slots.clear();
		pendingBakes.clear();
		failed.clear();
		for (CopyTexture copy : spriteCopies.values()) {
			copy.texture().close();
		}
		spriteCopies.clear();
		atlasTexture = null;
		atlasWidth = 0;
		atlasHeight = 0;
		cursorX = 0;
		cursorY = 0;
		rowHeight = 0;
	}

	private TextureAtlasSprite findSprite(Identifier spriteId) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getTextureManager() == null) {
			return null;
		}
		AbstractTexture texture = minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
		return texture instanceof TextureAtlas atlas ? atlas.getSprite(spriteId) : null;
	}

	private void renderSlot(AtlasSlot slot, TextureAtlasSprite sprite, int finishId) {
		if (atlasTexture == null) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		AbstractTexture source = minecraft.getTextureManager().getTexture(sprite.atlasLocation());
		// 与资源包原路径一致：Sampler0 = 方块图集，UV = 精灵在图集里的绝对范围。
		// 这样 finishGet 里 textureSize(Sampler0) 与那些 "+vec2(0.,288.)" 偏移都能对上。
		drawQuad(atlasTexture.getTextureView(), atlasWidth, atlasHeight, slot.x, slot.y,
			slot.width, slot.height, source.getTextureView(), nearestSampler(),
			sprite.getU1() - sprite.getU0(), sprite.getV1() - sprite.getV0(),
			sprite.getU0(), sprite.getV0(), finishId);
		// 有新的烘焙就标记，由帧循环限速导出。
	}

	/** 把方块图集里的一块精灵区域 1:1 复制成同尺寸纹理。 */
	private CopyTexture ensureSpriteCopy(TextureAtlasSprite sprite) {
		Identifier id = sprite.contents().name();
		CopyTexture existing = spriteCopies.get(id);
		if (existing != null) {
			return existing;
		}
		Minecraft minecraft = Minecraft.getInstance();
		int width = Math.max(1, sprite.contents().width());
		int height = Math.max(1, sprite.contents().height());
		GpuDevice device = RenderSystem.getDevice();
		GpuTexture texture = device.createTexture("OR+ finish sprite " + id, 15,
			GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		GpuTextureView view = device.createTextureView(texture);
		GpuSampler sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE,
			AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, true);
		CopyTexture copy = new CopyTexture(texture, view, sampler, width, height);
		AbstractTexture source = minecraft.getTextureManager().getTexture(sprite.atlasLocation());
		// FinishParams.x = 0 → 着色器走纯拷贝分支。
		drawQuad(view, width, height, 0, 0, width, height, source.getTextureView(),
			nearestSampler(), sprite.getU1() - sprite.getU0(), sprite.getV1() - sprite.getV0(),
			sprite.getU0(), sprite.getV0(), 0.0F);
		spriteCopies.put(id, copy);
		return copy;
	}

	/**
	 * 烘焙时采样源图集用最近邻。
	 *
	 * <p>小贴图（例如 64×64 的宝箱）会被放大若干倍写进漆面图集，源采样若用 LINEAR，
	 * 放大这一步就把像素细节插值糊掉了——光影关闭时直接用原生贴图，所以只在开光影时「变糊」。
	 * 采样器由 SamplerCache 复用，每次烘焙取一次即可（烘焙只在首次见到某个精灵+漆面时发生）。
	 */
	private static GpuSampler nearestSampler() {
		return RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE,
			AddressMode.CLAMP_TO_EDGE, FilterMode.NEAREST, FilterMode.NEAREST, false);
	}

	private void drawQuad(GpuTextureView target, int targetWidth, int targetHeight, int x, int y,
			int quadWidth, int quadHeight, GpuTextureView sourceView, GpuSampler sourceSampler,
			float uScale, float vScale, float uOffset, float vOffset, float finishId) {
		Minecraft minecraft = Minecraft.getInstance();
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		Camera camera = minecraft.gameRenderer.mainCamera();
		Matrix4f projection = new Matrix4f().ortho2D(0.0F, targetWidth, 0.0F, targetHeight);
		Matrix4f spriteMatrix = new Matrix4f()
			.translation(x, y, 0.0F)
			.scale(quadWidth, quadHeight, 1.0F);
		Matrix4f modelView = new Matrix4f();
		if (camera.isInitialized()) {
			modelView.rotation(camera.rotation().conjugate(new Quaternionf()));
		}
		GpuBufferSlice bakeInfo = bakeInfoStorage.writeData(new BakeInfo(projection, spriteMatrix,
			modelView, uScale, vScale, uOffset, vOffset, finishId));
		try (RenderPass pass = encoder.createRenderPass(() -> "OR+ finish render", target,
			Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(BAKE_PIPELINE));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("Sampler0", sourceView, sourceSampler);
			pass.setUniform("OeFinishBakeInfo", bakeInfo);
			pass.draw(6, 1, 0, 0);
		}
	}

	/** 与着色器里的 OeFinishBakeInfo 布局一一对应（std140：3 个 mat4 + 2 个 vec4）。 */
	private record BakeInfo(Matrix4f projection, Matrix4f spriteTransform, Matrix4f modelView,
			float uScale, float vScale, float uOffset, float vOffset, float finishId)
			implements DynamicGpuData {
		@Override
		public void write(java.nio.ByteBuffer buffer) {
			Std140Builder.intoBuffer(buffer)
				.putMat4f(projection)
				.putMat4f(spriteTransform)
				.putMat4f(modelView)
				.putVec4(uScale, vScale, uOffset, vOffset)
				.putVec4(finishId, 0.0F, 0.0F, 0.0F);
		}
	}

	private record CopyTexture(GpuTexture texture, GpuTextureView view, GpuSampler sampler,
			int width, int height) {
	}

	private int computeAtlasSize() {
		Minecraft minecraft = Minecraft.getInstance();
		int windowSide = Math.max(minecraft.getWindow().getWidth(), minecraft.getWindow().getHeight());
		int desired = Mth.smallestEncompassingPowerOfTwo(windowSide * 2);
		// 每个槽位约 320px，8192 的图集能放 25x25 ≈ 625 个，够服务器现有漆面数量。
		int cap = Math.min(4096, RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize());
		return Mth.clamp(desired, 2048, cap);
	}

	private int computeSlotDimension(int spriteDimension, float scale, int atlasDimension) {
		int scaled = Mth.ceil(Math.max(1, spriteDimension) * scale);
		return Mth.clamp(scaled, 1, Math.min(MAX_SLOT_SIZE, atlasDimension));
	}

	public record AtlasSample(Identifier texture, float u0, float v0, float u1, float v1) {
	}

	private static final class AtlasSlot {
		private final int x;
		private final int y;
		private final int width;
		private final int height;
		private final AtlasSample sample;
		private int lastRenderedFrame = Integer.MIN_VALUE;
		/** 只有烘焙成功过的槽位才可以交给渲染使用，否则会采到透明（纯黑）。 */
		private boolean hasContent;
		private int attempts;

		private AtlasSlot(int x, int y, int width, int height, AtlasSample sample) {
			this.x = x;
			this.y = y;
			this.width = width;
			this.height = height;
			this.sample = sample;
		}
	}

	private record ContentKey(Identifier spriteId, int finishId) {
	}

	private static final class FinishAtlasTexture extends AbstractTexture {
		private FinishAtlasTexture(int width, int height) {
			this.texture = RenderSystem.getDevice().createTexture("OR+ finish atlas", 15, GpuFormat.RGBA8_UNORM,
				width, height, 1, 1);
			this.textureView = RenderSystem.getDevice().createTextureView(this.texture);
			// 放大用 NEAREST：烘焙时贴图会被放大若干倍写进图集，LINEAR 放大再把像素细节抹平，
			// 表现就是「开光影后箱子/家具比原版糊」。缩小仍用 LINEAR + mipmap，远处不会闪。
			this.sampler = RenderSystem.getSamplerCache().getSampler(
				AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR,
				FilterMode.NEAREST, true);
			RenderSystem.getDevice().createCommandEncoder().clearColorTexture(this.texture, new Vector4f());
		}
	}
}
