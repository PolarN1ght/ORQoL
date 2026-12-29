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
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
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
 * `finishGet` 及配套函数由服务端资源包提供。没有完整函数库时保留旧入口与原色兜底。
 *
 * <p>槽位按贴图、漆面编号、面和同帧视角序号复用。图集用满时仅在下一帧开始重排，
 * 不覆盖已提交但尚未画出的物品。
 *
 * <p>重烘时机分两种：世界阶段（可安全等待 fence）按帧原地刷新以保留动画；GUI/HUD 阶段不能
 * 烘焙，只读已有槽位，没有就登记到下一帧帧首统一烘焙。
 */
public final class FinishTextureCache {
	private static final int BAKE_UBO_SIZE =
		new Std140SizeCalculator().putMat4f().putMat4f().putMat4f().putVec4().putVec4()
			.putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().get();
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
	private static final RenderPipeline LIBRARY_PIPELINE = createBakePipeline(true);
	private static final RenderPipeline LEGACY_PIPELINE = createBakePipeline(false);

	private static RenderPipeline createBakePipeline(boolean library) {
		var builder = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath(OrQol.MOD_ID,
				library ? "pipeline/finish_bake" : "pipeline/finish_bake_legacy"))
			.withVertexShader(Identifier.fromNamespaceAndPath("originsenhanced", "core/oe_finish_bake"))
			.withFragmentShader(Identifier.fromNamespaceAndPath("originsenhanced", "core/oe_finish_bake"))
			.withBindGroupLayout(BindGroupLayout.builder()
				.withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("OeFinishBakeInfo", UniformType.UNIFORM_BUFFER)
				.build())
			.withColorTargetState(ColorTargetState.DEFAULT);
		if (library) {
			builder.withShaderDefine("ORQOL_FINISH_LIBRARY");
		}
		return builder.build();
	}

	private static RenderPipeline selectBakePipeline() {
		var resources = Minecraft.getInstance().getResourceManager();
		for (String name : List.of("utils", "finish_atlas", "finish_phantom", "finishes")) {
			if (resources.getResource(Identifier.withDefaultNamespace("shaders/include/" + name + ".glsl")).isEmpty()) {
				return LEGACY_PIPELINE;
			}
		}
		return LIBRARY_PIPELINE;
	}

	private static long lastFrameTimeNanos;
	private static int currentFrame;
	// 关闭垂直同步时，多个渲染帧可能共用一个限速后的动画帧。
	private static int renderFrame;

	// Access order lets us reclaim cold rectangles without scanning the atlas per miss.
	private final java.util.LinkedHashMap<ContentKey, AtlasSlot> slots =
		new java.util.LinkedHashMap<>(256, 0.75F, true);
	private record BakeSource(Identifier atlas, Identifier sprite, int finish) {}
	private final com.orqol.util.RetryGuard<BakeSource> bakeErrors = new com.orqol.util.RetryGuard<>(2048);
	private int useRound, lastFullRound, recycled;
	private boolean touched, recycling, noRoom;
	private static final int REUSE_BUDGET = 128;

	private AtlasSlot findSlot(ContentKey key) {
		touched = true;
		AtlasSlot slot = slots.get(key);
		if (slot != null) slot.lastUsed = useRound;
		return slot;
	}

	private boolean blocked(TextureAtlasSprite sprite, ContentKey key) {
		return !bakeErrors.empty() && bakeErrors.blocked(
			new BakeSource(sprite.atlasLocation(), key.spriteId(), key.finishId()));
	}

	private boolean bake(AtlasSlot slot, TextureAtlasSprite sprite, ContentKey key, FinishView view) {
		if (pipelineFailed || blocked(sprite, key)) return false;
		try {
			renderSlot(slot, sprite, key, view);
			slot.lastRenderedFrame = currentFrame;
			slot.hasContent = true;
			if (!bakeErrors.empty()) bakeErrors.success(
				new BakeSource(sprite.atlasLocation(), key.spriteId(), key.finishId()));
			return true;
		} catch (Throwable failure) {
			if (!pipelineFailed) {
				boolean first = bakeErrors.fail(new BakeSource(sprite.atlasLocation(), key.spriteId(), key.finishId()));
				if (bakeFailures++ < 3 && first) {
					OrQol.LOGGER.warn("[ORQoL] 漆面烘焙失败，限制该贴图重试 {} finish={}：{}",
						key.spriteId(), key.finishId(), failure.toString());
				}
			}
			return false;
		}
	}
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
	// 只缓存管线描述。编译结果归游戏管理，失败状态跨帧、跨物品保留到资源重载。
	private RenderPipeline bakePipeline;
	private boolean pipelineFailed;
	/** 图集满后先记下，下一帧开头统一清槽重排，避免中途打乱本帧已经发出的 sample。 */
	private boolean atlasResetPending;
	private int atlasResets;

	private FinishTextureCache() {
	}

	boolean pipelineFailed() {
		return pipelineFailed;
	}

	public static void beginFrame() {
		renderFrame++;
		INSTANCE.bakeInfoStorage.endFrame();
		INSTANCE.resetAtlasIfFull();
		if (Boolean.TRUE.equals(Minecraft.getInstance().options.enableVsync().get())) {
			currentFrame++;
			return;
		}
		long now = Util.getNanos();
		if (now - lastFrameTimeNanos >= MIN_FRAME_INTERVAL_NS) {
			currentFrame++;
			lastFrameTimeNanos = now;
		}
	}

	private void resetAtlasIfFull() {
		// Count only frames which used the atlas. Pauses and empty GUI frames
		// must not make a still-visible slot an eviction candidate.
		if (touched) useRound++;
		touched = noRoom = false;
		recycled = 0;
		if (!atlasResetPending) {
			return;
		}
		atlasResetPending = false;
		slots.clear();
		FinishRenderHelper.clearRemappedQuads();
		pendingBakes.clear();
		failed.clear();
		cursorX = 0;
		cursorY = 0;
		rowHeight = 0;
		if (atlasResets++ < 3) {
			OrQol.LOGGER.info("[ORQoL] 漆面图集已满，已清槽并从头重烘（{}x{}，第 {} 次）",
				atlasWidth, atlasHeight, atlasResets);
		}
	}


	/** 世界阶段：需要动画，按帧原地刷新（不重新分配槽位）。 */
	public AtlasSample resolveAnimated(TextureAtlasSprite sprite, int finishId, float requestedScale) {
		return resolveAnimated(sprite, finishId, null, requestedScale);
	}

	/**
	 * 逐面 finish（服务端 finish 16）：每个面使用自己的 UV 子矩形和 faceUV 映射。
	 * {@code face == null} 时与原来整张精灵烘焙完全一致。
	 */
	public AtlasSample resolveAnimated(TextureAtlasSprite sprite, int finishId, FinishFace face,
			float requestedScale) {
		if (finishId <= 0) {
			return null;
		}
		// 世界提交内部是唯一确认可烘焙的时机，顺带把 GUI 登记的请求做掉。
		bakePending();
		if (pipelineFailed) {
			return null;
		}
		ContentKey key = new ContentKey(sprite.contents().name(), finishId, face);
		AtlasSlot slot = findSlot(key);
		if (slot == null) {
			if (blocked(sprite, key)) return null;
			slot = allocate(key, sprite, 0.0F);
			if (slot == null) return null;
		}
		if (!slot.hasContent || currentFrame - slot.lastRenderedFrame >= ANIMATED_REFRESH_FRAMES) {
			bake(slot, sprite, key, null);
		}
		return slot.hasContent ? slot.sample : null;
	}

	/**
	 * 视角相关的逐面槽位（finish 8/11/12/14/15/16，世界透视投影用）。viewPos、法线和
	 * ModelViewMat 来自当前帧真实的面几何；相机或物体一移动，view 就会变，槽位重新烘焙，
	 * 高光/反射才会跟着视角走。
	 *
	 * <p>同一面在一个渲染帧内按着色器实际使用的视角参数分槽。永久键只保存序号，
	 * 所以下一帧即使相机移动，也能复用现有槽位。烘焙始终传入原始的完整 view。
	 */
	public AtlasSample resolveView(TextureAtlasSprite sprite, int finishId, FinishFace face,
			FinishView view) {
		if (finishId <= 0 || face == null || view == null) {
			return null;
		}
		bakePending();
		if (pipelineFailed) {
			return null;
		}
		FinishViewKey viewKey = FinishViewKey.of(finishId, view, RenderSystem.getModelViewStack());
		ContentKey key = new ContentKey(sprite.contents().name(), finishId, face, 1);
		AtlasSlot slot = findSlot(key);
		if (slot != null) {
			int index = slot.viewIndex(viewKey);
			if (index > 1) {
				key = new ContentKey(key.spriteId(), finishId, face, index);
				slot = findSlot(key);
			}
		}
		if (slot == null) {
			if (blocked(sprite, key)) return null;
			slot = allocate(key, sprite, 0.0F);
			if (slot == null) {
				return null;
			}
		}
		boolean sameView = viewKey.equals(slot.lastView);
		if (slot.hasContent && sameView && currentFrame - slot.lastRenderedFrame < ANIMATED_REFRESH_FRAMES) {
			// 命中静止画面也算本帧已提交，后来的实例不能再改写它。
			slot.lastViewFrame = renderFrame;
			return slot.sample;
		}
		if (bake(slot, sprite, key, view)) {
			slot.lastView = viewKey;
			slot.lastViewFrame = renderFrame;
		} else {
			return slot.hasContent && sameView ? slot.sample : null;
		}
		return slot.hasContent ? slot.sample : null;
	}

	/** GUI/HUD：不能烘焙，只读已有槽位；没有就登记到下一帧帧首。 */
	public AtlasSample resolveCached(TextureAtlasSprite sprite, int finishId) {
		if (finishId <= 0 || pipelineFailed) {
			return null;
		}
		ContentKey key = new ContentKey(sprite.contents().name(), finishId);
		AtlasSlot slot = findSlot(key);
		if (slot != null && slot.hasContent) {
			return slot.sample;
		}
		if (!failed.contains(key) && !blocked(sprite, key)) {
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
		if (pipelineFailed || pendingBakes.isEmpty()) {
			return;
		}
		List<ContentKey> keys = new ArrayList<>(pendingBakes);
		pendingBakes.clear();
		for (ContentKey key : keys) {
			if (failed.contains(key)) continue;
			AtlasSlot slot = findSlot(key);
			if (slot != null && slot.hasContent) continue;
			TextureAtlasSprite sprite = findSprite(key.spriteId());
			if (sprite == null) {
				failed.add(key);
				continue;
			}
			if (blocked(sprite, key)) continue;
			if (slot == null) slot = allocate(key, sprite, 0.0F);
			if (slot != null) bake(slot, sprite, key, null);
			if (pipelineFailed) return;
		}
	}

	// One full repack recovers historical fragmentation. If the visible set
	// still cannot fit, retain all live slots and recycle only cold rectangles.
	private AtlasSlot recycle(ContentKey key) {
		lastFullRound = useRound;
		if (recycled >= REUSE_BUDGET || slots.isEmpty()) {
			noRoom = true;
			return null;
		}
		AtlasSlot old = slots.firstEntry().getValue();
		if (useRound - old.lastUsed < 2) {
			noRoom = true;
			return null;
		}
		slots.pollFirstEntry();
		AtlasSlot slot = new AtlasSlot(old.x, old.y, old.width, old.height, old.sample);
		slot.lastUsed = useRound;
		slots.put(key, slot);
		recycled++;
		return slot;
	}

	private AtlasSlot allocate(ContentKey key, TextureAtlasSprite sprite, float requestedScale) {
		if (atlasResetPending || noRoom) return null;
		ensureAtlasAllocated();
		if (recycling && useRound - lastFullRound <= 120) return recycle(key);
		recycling = false;
		int spriteMax = Math.max(1, Math.max(sprite.contents().width(), sprite.contents().height()));
		// 由目标像素尺寸换算倍率：小贴图放大、大贴图不放大到离谱。
		float desiredScale = Math.max(1.0F, Math.min(64.0F, (float) SLOT_TARGET_PX / spriteMax));
		if (requestedScale > 0.0F && requestedScale < 1.0F) {
			desiredScale = 1.0F;
		}
		// 图集放不下时逐级降精度，宁可糊一点也不整格消失。
		for (float scale = desiredScale; scale >= 1.0F; scale *= 0.5F) {
			AtlasSlot slot = tryAllocate(key, sprite, scale);
			if (slot != null) {
				return slot;
			}
		}
		if (!slots.isEmpty()) {
			if (atlasResets > 0 && useRound - lastFullRound <= 120) {
				recycling = true;
				return recycle(key);
			}
			lastFullRound = useRound;
			atlasResetPending = true;
		}
		if (bakeFailures++ < 3) {
			OrQol.LOGGER.warn("漆面图集已满，放不下 {}（图集 {}x{}）", key.spriteId(), atlasWidth,
				atlasHeight);
		}
		return null;
	}

	private AtlasSlot tryAllocate(ContentKey key, TextureAtlasSprite sprite, float scale) {
		FinishFace face = key.face();
		int sourceWidth = sprite.contents().width();
		int sourceHeight = sprite.contents().height();
		int contentWidth;
		int contentHeight;
		if (face == null) {
			contentWidth = computeSlotDimension(sourceWidth, scale, atlasWidth);
			contentHeight = computeSlotDimension(sourceHeight, scale, atlasHeight);
		} else {
			// 逐面槽位只覆盖该面的精灵局部 UV 矩形；尺寸按同样的倍率换算。
			int faceWidth = Math.max(1, Mth.ceil(face.uSpan() * sourceWidth));
			int faceHeight = Math.max(1, Mth.ceil(face.vSpan() * sourceHeight));
			contentWidth = computeSlotDimension(faceWidth, scale, atlasWidth);
			contentHeight = computeSlotDimension(faceHeight, scale, atlasHeight);
		}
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
		slot.lastUsed = useRound;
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
		recycling = noRoom = false;
		atlasResets = 0;
		atlasWidth = requested;
		atlasHeight = requested;
		cursorX = 0;
		cursorY = 0;
		rowHeight = 0;
		slots.clear();
		FinishRenderHelper.clearRemappedQuads();
		failed.clear();
		atlasResetPending = false;
	}

	public void clear() {
		FinishRenderHelper.resetFailures();
		bakeErrors.clear();
		atlasResets = lastFullRound = useRound = recycled = 0;
		touched = recycling = noRoom = false;
		bakePipeline = null;
		pipelineFailed = false;
		bakeFailures = 0;
		Minecraft.getInstance().getTextureManager().release(ATLAS_ID);
		slots.clear();
		FinishRenderHelper.clearRemappedQuads();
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
		atlasResetPending = false;
	}

	private TextureAtlasSprite findSprite(Identifier spriteId) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getTextureManager() == null) {
			return null;
		}
		AbstractTexture texture = minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
		return texture instanceof TextureAtlas atlas ? atlas.getSprite(spriteId) : null;
	}

	private void renderSlot(AtlasSlot slot, TextureAtlasSprite sprite, ContentKey key,
			FinishView view) {
		if (atlasTexture == null) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		AbstractTexture source = minecraft.getTextureManager().getTexture(sprite.atlasLocation());
		// 与资源包原路径一致：Sampler0 = 方块图集，UV = 精灵在图集里的绝对范围。
		// 这样 finishGet 里 textureSize(Sampler0) 与那些 "+vec2(0.,288.)" 偏移都能对上。
		float spriteURange = sprite.getU1() - sprite.getU0();
		float spriteVRange = sprite.getV1() - sprite.getV0();
		FinishFace face = key.face();
		if (face == null) {
			drawQuad(atlasTexture.getTextureView(), atlasWidth, atlasHeight, slot.x, slot.y,
				slot.width, slot.height, source.getTextureView(), nearestSampler(),
				spriteURange, spriteVRange, sprite.getU0(), sprite.getV0(), key.finishId(),
				null, view);
		} else {
			// 逐面槽位：源 UV 只取该面的子矩形，faceUV 用该面的顶点映射。
			drawQuad(atlasTexture.getTextureView(), atlasWidth, atlasHeight, slot.x, slot.y,
				slot.width, slot.height, source.getTextureView(), nearestSampler(),
				face.uSpan() * spriteURange, face.vSpan() * spriteVRange,
				sprite.getU0() + face.u0() * spriteURange,
				sprite.getV0() + face.v0() * spriteVRange, key.finishId(), face, view);
		}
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
		drawQuad(target, targetWidth, targetHeight, x, y, quadWidth, quadHeight, sourceView,
			sourceSampler, uScale, vScale, uOffset, vOffset, finishId, null);
	}

	private void drawQuad(GpuTextureView target, int targetWidth, int targetHeight, int x, int y,
			int quadWidth, int quadHeight, GpuTextureView sourceView, GpuSampler sourceSampler,
			float uScale, float vScale, float uOffset, float vOffset, float finishId,
			FinishFace face) {
		drawQuad(target, targetWidth, targetHeight, x, y, quadWidth, quadHeight, sourceView,
			sourceSampler, uScale, vScale, uOffset, vOffset, finishId, face, null);
	}

	private void drawQuad(GpuTextureView target, int targetWidth, int targetHeight, int x, int y,
			int quadWidth, int quadHeight, GpuTextureView sourceView, GpuSampler sourceSampler,
			float uScale, float vScale, float uOffset, float vOffset, float finishId,
			FinishFace face, FinishView view) {
		// 在创建渲染通道及写入 UBO 前获取管线。仅编译/加载失败停用整条管线，
		// 单一贴图或绘制错误仍走各槽位原有的回退逻辑。
		CompiledRenderPipeline compiled;
		try {
			if (bakePipeline == null) bakePipeline = selectBakePipeline();
			compiled = RenderSystem.getCompiledPipeline(bakePipeline);
		} catch (RuntimeException | Error failure) {
			pipelineFailed = true;
			pendingBakes.clear();
			OrQol.LOGGER.warn("[ORQoL] 漆面管线加载失败，暂停烘焙直到资源重载：{}", failure.toString());
			throw failure;
		}
		Minecraft minecraft = Minecraft.getInstance();
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		Camera camera = minecraft.gameRenderer.mainCamera();
		Matrix4f projection = new Matrix4f().ortho2D(0.0F, targetWidth, 0.0F, targetHeight);
		Matrix4f spriteMatrix = new Matrix4f()
			.translation(x, y, 0.0F)
			.scale(quadWidth, quadHeight, 1.0F);
		Matrix4f modelView = new Matrix4f();
		if (view != null) {
			// 视角路径下 fsh 的 normalDir 会读 ModelViewMat；它必须是本帧物品提交时的真实矩阵。
			modelView.set(RenderSystem.getModelViewMatrixCopy());
		} else if (camera.isInitialized()) {
			modelView.rotation(camera.rotation().conjugate(new Quaternionf()));
		}
		float faceM00 = 1.0F;
		float faceM01 = 0.0F;
		float faceT0 = 0.0F;
		float faceM10 = 0.0F;
		float faceM11 = 1.0F;
		float faceT1 = 0.0F;
		float patchU0 = 0.0F;
		float patchV0 = 0.0F;
		float patchUSpan = 1.0F;
		float patchVSpan = 1.0F;
		if (face != null) {
			faceM00 = face.m00();
			faceM01 = face.m01();
			faceT0 = face.t0();
			faceM10 = face.m10();
			faceM11 = face.m11();
			faceT1 = face.t1();
			patchU0 = face.u0();
			patchV0 = face.v0();
			patchUSpan = face.uSpan();
			patchVSpan = face.vSpan();
		}
		GpuBufferSlice bakeInfo = bakeInfoStorage.writeData(new BakeInfo(projection, spriteMatrix,
			modelView, uScale, vScale, uOffset, vOffset, finishId,
			faceM00, faceM01, faceT0, faceM10, faceM11, faceT1,
			patchU0, patchV0, patchUSpan, patchVSpan, view));
		try (RenderPass pass = encoder.createRenderPass(() -> "OR+ finish render", target,
			Optional.empty())) {
			pass.setPipeline(compiled);
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("Sampler0", sourceView, sourceSampler);
			pass.setUniform("OeFinishBakeInfo", bakeInfo);
			pass.draw(6, 1, 0, 0);
		}
	}

	/**
	 * 与着色器里的 OeFinishBakeInfo 布局一一对应（std140：3 个 mat4 + 8 个 vec4）。
	 * FinishParams.yzw 复用为视角槽位的投影后 normal；非视角槽位写回旧值 (0,0,1)。
	 */
	private record BakeInfo(Matrix4f projection, Matrix4f spriteTransform, Matrix4f modelView,
			float uScale, float vScale, float uOffset, float vOffset, float finishId,
			float faceM00, float faceM01, float faceT0, float faceM10, float faceM11, float faceT1,
			float patchU0, float patchV0, float patchUSpan, float patchVSpan, FinishView view)
			implements DynamicGpuData {
		@Override
		public void write(java.nio.ByteBuffer buffer) {
			Std140Builder.intoBuffer(buffer)
				.putMat4f(projection)
				.putMat4f(spriteTransform)
				.putMat4f(modelView)
				.putVec4(uScale, vScale, uOffset, vOffset)
				.putVec4(finishId,
					view == null ? 0.0F : view.nx(),
					view == null ? 0.0F : view.ny(),
					view == null ? 1.0F : view.nz())
				.putVec4(faceM00, faceM01, faceT0, 0.0F)
				.putVec4(faceM10, faceM11, faceT1, 0.0F)
				.putVec4(patchU0, patchV0, patchUSpan, patchVSpan)
				.putVec4(view == null ? 0.0F : view.ox(), view == null ? 0.0F : view.oy(),
					view == null ? 0.0F : view.oz(), view == null ? 0.0F : 1.0F)
				.putVec4(view == null ? 0.0F : view.ux(), view == null ? 0.0F : view.uy(),
					view == null ? 0.0F : view.uz(), 0.0F)
				.putVec4(view == null ? 0.0F : view.vx(), view == null ? 0.0F : view.vy(),
					view == null ? 0.0F : view.vz(), 0.0F);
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
		// 9.1.6 起视角 finish 要每面独立槽位，4096（~144 槽）在长时间游玩/翻看外观时会被用满；
		// 4K 窗口下 desired 本来就是 8192，之前的上限误把它压回 4096。
		int cap = Math.min(8192, RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize());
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
		/** 最近一次成功烘焙的视角参数。静态槽位为 null。 */
		private FinishViewKey lastView;
		private int lastViewFrame = Integer.MIN_VALUE;
		private Map<FinishViewKey, Integer> extraViews;
		/** 只有烘焙成功过的槽位才可以交给渲染使用，否则会采到透明（纯黑）。 */
		private boolean hasContent;
		private int lastUsed;

		private AtlasSlot(int x, int y, int width, int height, AtlasSample sample) {
			this.x = x;
			this.y = y;
			this.width = width;
			this.height = height;
			this.sample = sample;
		}

		/** 仅在主槽上分配本帧序号。单个实例或重复提交同一视角时无需额外映射。 */
		private int viewIndex(FinishViewKey view) {
			if (lastViewFrame != renderFrame) {
				if (extraViews != null) extraViews.clear();
				return 1;
			}
			if (view.equals(lastView)) return 1;
			if (extraViews == null) extraViews = new HashMap<>();
			return extraViews.computeIfAbsent(view, ignored -> extraViews.size() + 2);
		}
	}

	/**
	 * 槽位键。{@code face == null} 是整张精灵静态烘焙；非空是逐面槽位（世界透视的
	 * finish 8/11/12/14/15/16，以及 finish 16 的静态兜底），键里带该面的 UV 子矩形与 faceUV
	 * 映射，保证不同面不会互相覆盖。
	 * {@code viewIndex} 为 0 是静态槽位，1 是世界透视主槽，2 起是同帧其他视角。
	 */
	private record ContentKey(Identifier spriteId, int finishId, FinishFace face, int viewIndex) {
		ContentKey(Identifier spriteId, int finishId) {
			this(spriteId, finishId, null, 0);
		}

		ContentKey(Identifier spriteId, int finishId, FinishFace face) {
			this(spriteId, finishId, face, 0);
		}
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
