package com.orqol.render.finish;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.PoseStack.Pose;
import com.mojang.math.Axis;
import com.orqol.config.OrqolConfig;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState.LayerRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.BakedQuad.MaterialInfo;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 光影（Iris）下的漆面兼容：把带漆面的面重新烘焙到运行时图集，再用图集 UV 提交。
 *
 * <p>识别规则：tint 为 {@code R=255, B=255, G<255} 的面是漆面（{@code G/2+1} 是编号，最低位是
 * 自发光）。Iris 会替换掉资源包的核心着色器，控制色因此被当普通颜色相乘，整件洋红；这里在
 * 提交阶段把漆面面换成图集里的烘焙结果，其余面照常提交（清掉对应 tint 位，避免二次着色）。
 *
 * <p><b>两阶段提交</b>：先把所有图层要提交的内容（烘焙结果 / 原面）全部算好，再统一提交。
 * 因为 GUI 物品图集阶段不允许同步等待 fence，烘焙会失败；如果边算边提交，失败时已经画了一部分，
 * 外层又会整件重画，就会出现「底图与漆面重叠、闪烁」。两阶段保证失败时一个面都不提交。
 */
public final class FinishRenderHelper {
	private static final int[] NO_TINTS = new int[0];
	private static final int MAX_FAILURES = 20;
	/** 服务端 finish 16（finishBubble）读取 per-quad 的 faceUV；它必须逐面烘焙。 */
	private static final int FACE_UV_FINISH_ID = 16;

	private static int failures;
	private static boolean facePathLogged;

	// Only the remapped geometry is stable. resolveView still updates the texture
	// for each camera, animation and frame before we consult this cache.
	private static final int MAX_REMAPPED_QUADS = 8192;
	private static final Map<BakedQuad, RemappedQuad> REMAPPED = new IdentityHashMap<>();
	private record RemappedQuad(FinishTextureCache.AtlasSample sample, FinishFace face, BakedQuad quad) {}

	static void clearRemappedQuads() {
		REMAPPED.clear();
	}

	private FinishRenderHelper() {
	}

	/** @return true 表示已完全接管这次提交，调用方应取消原渲染。 */
	public static boolean submitWithCompatibility(ItemStackRenderState state, PoseStack poseStack,
			SubmitNodeCollector collector, int packedLight, int packedOverlay, int outlineColor) {
		if (failures >= MAX_FAILURES || !shouldHandleBase()) {
			return false;
		}
		FinishMarker[][] markersByLayer;
		try {
			markersByLayer = scanFinishMarkers(state);
		} catch (Throwable t) {
			failFail(t);
			return false;
		}
		// 没有漆面的物品占绝大多数：先做零分配的 tint 扫描，再查光影状态；
		// 避免每件物品都走两次 Iris 反射（旧顺序）。
		if (markersByLayer == null || !shadersCanTakeOver()) {
			return false;
		}
		List<PendingLayer> pending;
		try {
			pending = plan(state, poseStack, packedLight, packedOverlay, markersByLayer);
		} catch (Throwable t) {
			failFail(t);
			return false;
		}
		if (pending == null) {
			return false;
		}
		for (PendingLayer layer : pending) {
			submitLayer(state.displayContext, layer.layer, collector, poseStack, layer.light,
				layer.overlay, outlineColor, layer.tints, layer.quads);
		}
		return true;
	}

	private static void failFail(Throwable t) {
		failures++;
		if (failures <= 3) {
			com.orqol.OrQol.LOGGER.warn("[ORQoL] 漆面兼容回退：{}", t.toString());
		} else if (failures == MAX_FAILURES) {
			com.orqol.OrQol.LOGGER.warn("[ORQoL] 漆面兼容已停用（失败过多），本次会话不再尝试");
		}
	}

	/**
	 * 只做计算与烘焙，不提交任何几何。
	 *
	 * @return 待提交的图层列表；返回 null 表示本件物品不该由这里接管（走原路径）。
	 */
	private static List<PendingLayer> plan(ItemStackRenderState state, PoseStack poseStack,
			int packedLight, int packedOverlay, FinishMarker[][] markersByLayer) {
		LayerRenderState[] layers = state.layers;
		int activeLayers = state.activeLayerCount;
		if (activeLayers <= 0 || markersByLayer == null) {
			return null;
		}
		List<PendingLayer> pending = new ArrayList<>();
		FinishFace.Scratch faceScratch = null;
		FinishView.Scratch viewScratch = null;
		boolean perspective = RenderSystem.getProjectionType() == ProjectionType.PERSPECTIVE;
		for (int i = 0; i < activeLayers; i++) {
			LayerRenderState layer = layers[i];
			List<BakedQuad> quads = layer.quads.all();
			if (layer.specialRenderer != null || quads.isEmpty()) {
				return null;
			}
			int[] tintLayers = tintsOf(layer);
			FinishMarker[] markers = markersByLayer[i];
			if (markers == null) {
				pending.add(new PendingLayer(layer, packedLight, packedOverlay, tintLayers, quads));
				continue;
			}
			List<BakedQuad> baseQuads = new ArrayList<>(quads.size());
			Map<FinishGroupKey, List<BakedQuad>> finishQuads = new HashMap<>();
			for (BakedQuad quad : quads) {
				FinishMarker marker = null;
				if (quad.materialInfo().isTinted()) {
					int tintIndex = quad.materialInfo().tintIndex();
					marker = tintIndex >= 0 && tintIndex < markers.length ? markers[tintIndex] : null;
				}
				if (marker == null) {
					baseQuads.add(quad);
				} else {
					FinishGroupKey key = new FinishGroupKey(marker, quad.materialInfo().sprite());
					finishQuads.computeIfAbsent(key, ignored -> new ArrayList<>()).add(quad);
				}
			}
			int[] sanitizedTints = Arrays.copyOf(tintLayers, tintLayers.length);
			for (FinishMarker marker : markers) {
				if (marker != null && marker.tintIndex() >= 0 && marker.tintIndex() < sanitizedTints.length) {
					sanitizedTints[marker.tintIndex()] = -1;
				}
			}
			Pose layerPose = null;
			Matrix4f layerModelView = null;
			Matrix4f layerViewMatrix = null;
			Matrix4f viewProjection = null;
			for (Map.Entry<FinishGroupKey, List<BakedQuad>> entry : finishQuads.entrySet()) {
				FinishGroupKey group = entry.getKey();
				int finishId = group.marker().finishId();
				// 烘焙参数走普通 uniform 缓冲 + writeToBuffer，不再等 fence，
				// 因此 GUI/HUD 与世界都可以当场烘焙，不需要延迟登记。
				FinishTextureCache.AtlasSample sample = FinishTextureCache.INSTANCE.resolveAnimated(
					group.sprite(), finishId, 0.0F);
				if (sample == null) {
					// 烘焙失败（GUI 阶段不允许等 fence）：整件退回原版路径。
					// 不能把漆面面挪进「基础面」——整件都是漆面面时那样会提交 0 个面，
					// 外层又因「已接管」取消原版绘制，结果物品直接消失。
					return null;
				}
				List<BakedQuad> quadsInGroup = entry.getValue();
				boolean viewPath = perspective && isViewDependentFinish(finishId);
				if (viewPath && viewProjection == null) {
					viewProjection = currentViewProjection(state.displayContext);
				}
				if (viewPath && viewProjection == null) {
					viewPath = false;
				}
				List<BakedQuad> baked;
				if (viewPath || finishId == FACE_UV_FINISH_ID) {
					if (viewPath && layerViewMatrix == null) {
						layerPose = poseStack.last().copy();
						layer.applyTransform(layerPose);
						layerModelView = RenderSystem.getModelViewMatrixCopy();
						layerViewMatrix = new Matrix4f(layerModelView).mul(layerPose.pose());
					}
					baked = new ArrayList<>(quadsInGroup.size());
					if (faceScratch == null) faceScratch = new FinishFace.Scratch();
					if (viewPath && viewScratch == null) viewScratch = new FinishView.Scratch();
					int faceCount = 0;
					for (BakedQuad quad : quadsInGroup) {
						FinishFace face = FinishFace.from(quad, faceScratch);
						FinishTextureCache.AtlasSample faceSample = null;
						if (face != null) {
							if (viewPath) {
								Vector3f normal = layerPose.transformNormal(
									quad.direction().getUnitVec3f(), viewScratch.normal);
								FinishView view = FinishView.from(quad, layerViewMatrix, layerModelView,
									viewProjection, normal, viewScratch);
								if (view != null) {
									faceSample = FinishTextureCache.INSTANCE.resolveView(
										group.sprite(), finishId, face, view);
								}
							}
							// 视角槽位不可用（图集满/几何退化）时，finish 16 仍退回已验收的静态逐面槽位。
							if (faceSample == null && finishId == FACE_UV_FINISH_ID) {
								faceSample = FinishTextureCache.INSTANCE.resolveAnimated(
									group.sprite(), finishId, face, 0.0F);
							}
						}
						if (faceSample != null) {
							baked.add(remapFace(quad, faceSample, face));
							faceCount++;
						} else {
							// 面数据退化或图集已满：保留整张贴图的旧近似，至少仍能正常显示。
							baked.add(rewriteQuadUvToAtlas(quad, sample, null));
						}
					}
					if (!facePathLogged && finishId == FACE_UV_FINISH_ID) {
						facePathLogged = true;
						com.orqol.OrQol.LOGGER.info(
							"[ORQoL] 漆面逐面兼容启用：{} finish={}（{} 个面，{} 个逐面）",
							group.sprite().contents().name(), finishId,
							quadsInGroup.size(), faceCount);
					}
				} else {
					baked = rewriteToAtlas(quadsInGroup, sample);
				}
				int light = group.marker().emissive() ? 15728880 : packedLight;
				pending.add(new PendingLayer(layer, light, packedOverlay, NO_TINTS, baked));
			}
			if (!baseQuads.isEmpty()) {
				pending.add(new PendingLayer(layer, packedLight, packedOverlay, sanitizedTints, baseQuads));
			}
		}
		return pending.isEmpty() ? null : pending;
	}

	private record PendingLayer(LayerRenderState layer, int light, int overlay, int[] tints,
			List<BakedQuad> quads) {
	}

	private static int[] tintsOf(LayerRenderState layer) {
		IntList tints = layer.tintLayers;
		return tints != null ? tints.toIntArray() : NO_TINTS;
	}

	private static List<BakedQuad> rewriteToAtlas(List<BakedQuad> quads, FinishTextureCache.AtlasSample sample) {
		List<BakedQuad> baked = new ArrayList<>(quads.size());
		for (BakedQuad quad : quads) {
			baked.add(rewriteQuadUvToAtlas(quad, sample));
		}
		return baked;
	}

	private static void submitLayer(ItemDisplayContext displayContext, LayerRenderState layer,
			SubmitNodeCollector collector, PoseStack poseStack, int packedLight, int packedOverlay,
			int outlineColor, int[] tints, List<BakedQuad> quads) {
		poseStack.pushPose();
		layer.applyTransform(poseStack.last());
		collector.submitItem(poseStack, displayContext, packedLight, packedOverlay, outlineColor, tints,
			ItemQuads.split(quads), layer.foilType);
		poseStack.popPose();
	}

	/** 只扫描不分配：命中「红=255、蓝=255、绿<255」的漆面标记才返回 true。 */
	private static boolean hasFinishMarker(LayerRenderState layer) {
		it.unimi.dsi.fastutil.ints.IntList tints = layer.tintLayers;
		if (tints == null || tints.isEmpty()) {
			return false;
		}
		for (int i = 0, n = tints.size(); i < n; i++) {
			int color = tints.getInt(i);
			int green = color >> 8 & 0xFF;
			if ((color >> 16 & 0xFF) == 255 && (color & 0xFF) == 255 && green < 255) {
				return true;
			}
		}
		return false;
	}

	private static FinishMarker[] collectFinishMarkers(int[] tintLayers) {
		if (tintLayers == null || tintLayers.length == 0) {
			return null;
		}
		FinishMarker[] markers = null;
		for (int i = 0; i < tintLayers.length; i++) {
			int color = tintLayers[i];
			int red = color >> 16 & 0xFF;
			int green = color >> 8 & 0xFF;
			int blue = color & 0xFF;
			if (red == 255 && blue == 255 && green < 255) {
				if (markers == null) {
					markers = new FinishMarker[tintLayers.length];
				}
				markers[i] = new FinishMarker(i, green / 2 + 1, (green & 1) == 1);
			}
		}
		return markers;
	}

	/** 预扫描所有活动图层的漆面标记；没有漆面时返回 null（不分配标记数组）。 */
	private static FinishMarker[][] scanFinishMarkers(ItemStackRenderState state) {
		LayerRenderState[] layers = state.layers;
		int activeLayers = state.activeLayerCount;
		if (activeLayers <= 0) {
			return null;
		}
		FinishMarker[][] markersByLayer = null;
		for (int i = 0; i < activeLayers; i++) {
			if (!hasFinishMarker(layers[i])) {
				continue;
			}
			FinishMarker[] markers = collectFinishMarkers(tintsOf(layers[i]));
			if (markers != null) {
				if (markersByLayer == null) {
					markersByLayer = new FinishMarker[activeLayers][];
				}
				markersByLayer[i] = markers;
			}
		}
		return markersByLayer;
	}

	private static BakedQuad rewriteQuadUvToAtlas(BakedQuad quad, FinishTextureCache.AtlasSample sample) {
		return rewriteQuadUvToAtlas(quad, sample, null);
	}

	static BakedQuad remapFace(BakedQuad source, FinishTextureCache.AtlasSample sample, FinishFace face) {
		if (!RenderSystem.isOnRenderThread() || !OrqolConfig.get().mainCityLosslessOptimization) {
			return rewriteQuadUvToAtlas(source, sample, face);
		}
		RemappedQuad cached = REMAPPED.get(source);
		if (cached != null && cached.sample == sample && cached.face.equals(face)) {
			return cached.quad;
		}
		BakedQuad result = rewriteQuadUvToAtlas(source, sample, face);
		if (cached == null && REMAPPED.size() >= MAX_REMAPPED_QUADS) REMAPPED.clear();
		REMAPPED.put(source, new RemappedQuad(sample, face, result));
		return result;
	}

	/**
	 * 把面重写到槽位。{@code face} 非空表示 sample 只对应这个面的 UV 子矩形，需要先把四边形
	 * 的精灵局部 UV 变换到面内坐标；为空时 sample 对应整张精灵，保持原逻辑。
	 */
	private static BakedQuad rewriteQuadUvToAtlas(BakedQuad quad, FinishTextureCache.AtlasSample sample,
			FinishFace face) {
		MaterialInfo material = quad.materialInfo();
		TextureAtlasSprite sprite = material.sprite();
		float uRange = Math.max(1.0E-6F, sprite.getU1() - sprite.getU0());
		float vRange = Math.max(1.0E-6F, sprite.getV1() - sprite.getV0());
		long uv0 = remapUv(quad.packedUV0(), sprite, uRange, vRange, sample, face);
		long uv1 = remapUv(quad.packedUV1(), sprite, uRange, vRange, sample, face);
		long uv2 = remapUv(quad.packedUV2(), sprite, uRange, vRange, sample, face);
		long uv3 = remapUv(quad.packedUV3(), sprite, uRange, vRange, sample, face);
		return new BakedQuad(quad.position0(), quad.position1(), quad.position2(), quad.position3(),
			uv0, uv1, uv2, uv3, quad.direction(), finishMaterial(material, sample.texture()));
	}

	private static MaterialInfo finishMaterial(MaterialInfo material, Identifier texture) {
		return new MaterialInfo(material.sprite(), material.layer(),
			RenderTypes.itemTranslucent(texture), RenderTypes.itemTranslucentGlint(texture),
			RenderTypes.itemTranslucentGlintSpecial(texture), -1,
			material.shadeDirectionOverride(), material.lightEmission());
	}

	private static long remapUv(long packedUv, TextureAtlasSprite sprite, float uRange, float vRange,
			FinishTextureCache.AtlasSample sample) {
		return remapUv(packedUv, sprite, uRange, vRange, sample, null);
	}

	private static long remapUv(long packedUv, TextureAtlasSprite sprite, float uRange, float vRange,
			FinishTextureCache.AtlasSample sample, FinishFace face) {
		float u = UVPair.unpackU(packedUv);
		float v = UVPair.unpackV(packedUv);
		float localU = Mth.clamp((u - sprite.getU0()) / uRange, 0.0F, 1.0F);
		float localV = Mth.clamp((v - sprite.getV0()) / vRange, 0.0F, 1.0F);
		if (face != null) {
			localU = Mth.clamp((localU - face.u0()) / Math.max(1.0E-6F, face.uSpan()), 0.0F, 1.0F);
			localV = Mth.clamp((localV - face.v0()) / Math.max(1.0E-6F, face.vSpan()), 0.0F, 1.0F);
		}
		return UVPair.pack(Mth.lerp(localU, sample.u0(), sample.u1()), Mth.lerp(localV, sample.v0(), sample.v1()));
	}

	private static boolean shouldHandleBase() {
		// 不依赖光影的廉价门控；光影反射留到确认有漆面之后再查。
		return OrqolConfig.get().finishCompatibility
			&& com.orqol.blocks.OrqolGate.isOriginRealms();
	}

	private static boolean shadersCanTakeOver() {
		return ExternalShaderPipeline.isActive() && !ExternalShaderPipeline.isShadowPass();
	}

	/**
	 * 服务端 finishes.glsl（2026-12-21 的 d7e7ccad 资源包）里显式读取视线相关数据的 finish：
	 * 8 = finishChrome、11 = finishCrate、12 = finishPearl（虹彩）、14 = finishSnow、
	 * 15 = finishSoap、16 = finishBubble。其余 finish 只依赖 UV / GameTime，不重新逐面烘焙。
	 * 其中 8/12/14 经 normalDir / normalDirSnow 读 normal 和 ModelViewMat；11 直接读 normal；
	 * 15/16 读 viewPos（soapSurface 还看 ProjMat）。
	 */
	private static boolean isViewDependentFinish(int finishId) {
		return switch (finishId) {
			case 8, 11, 12, 14, 15, 16 -> true;
			default -> false;
		};
	}

	/**
	 * 当前物品提交阶段，服务端 item.vsh 真正会使用的投影矩阵（CPU 侧副本）。
	 *
	 * <p>世界透视：以 cameraState.projectionMatrix 为底，复刻 GameRenderer.renderLevel 的
	 * bobHurt / bobView 与传送门/反胃旋转；手持第一人称：按 GameRenderer.render3dHud 的同一组
	 * 参数重建 hudProjection（它不走 level projection）。这样算出的
	 * {@code ProjMat * ModelViewMat * Normal} 才能和原版 item.vsh 对上。
	 */
	private static Matrix4f currentViewProjection(ItemDisplayContext displayContext) {
		var minecraft = Minecraft.getInstance();
		var gameState = minecraft.gameRenderer.gameRenderState();
		var cameraState = gameState.levelRenderState.cameraRenderState;
		if (cameraState == null) {
			return null;
		}
		if (displayContext.firstPerson()) {
			Projection hudProjection = new Projection();
			hudProjection.setupPerspective(0.05F, cameraState.depthFar, cameraState.hudFov,
				gameState.windowRenderState.width, gameState.windowRenderState.height);
			return hudProjection.getMatrix(new Matrix4f());
		}
		Matrix4f projection = new Matrix4f(cameraState.projectionMatrix);
		PoseStack bobStack = new PoseStack();
		var entity = cameraState.entityRenderState;
		if (entity.isLiving) {
			float hurt = entity.hurtTime;
			if (entity.isDeadOrDying) {
				float duration = Math.min(entity.deathTime, 20.0F);
				bobStack.rotateDegrees(Axis.ZP, 40.0F - 8000.0F / (duration + 200.0F));
			}
			if (!(hurt < 0.0F)) {
				hurt /= entity.hurtDuration;
				hurt = Mth.sin(hurt * hurt * hurt * hurt * (float) Math.PI);
				float hurtDir = entity.hurtDir;
				bobStack.rotateDegrees(Axis.YP, -hurtDir);
				float tiltAmount = (float)(-hurt * 14.0
					* gameState.optionsRenderState.damageTiltStrength);
				bobStack.rotateDegrees(Axis.ZP, tiltAmount);
				bobStack.rotateDegrees(Axis.YP, hurtDir);
			}
		}
		if (gameState.optionsRenderState.bobView && entity.isPlayer) {
			float walk = entity.backwardsInterpolatedWalkDistance;
			float bob = entity.bob;
			bobStack.translate(
				Mth.sin(walk * (float) Math.PI) * bob * 0.5F,
				-Math.abs(Mth.cos(walk * (float) Math.PI) * bob),
				0.0F);
			bobStack.rotateDegrees(Axis.ZP, Mth.sin(walk * (float) Math.PI) * bob * 3.0F);
			bobStack.rotateDegrees(Axis.XP,
				Math.abs(Mth.cos(walk * (float) Math.PI - 0.2F) * bob) * 5.0F);
		}
		projection.mul(bobStack.last().pose());
		var playerState = gameState.levelRenderState.playerRenderState;
		float screenEffectScale = gameState.optionsRenderState.screenEffectScale;
		float spinning = Math.max(playerState.portalEffectIntensity, playerState.nauseaEffectIntensity)
			* (screenEffectScale * screenEffectScale);
		if (spinning > 0.0F) {
			float skew = 5.0F / (spinning * spinning + 5.0F) - spinning * 0.04F;
			skew *= skew;
			Vector3f axis = new Vector3f(0.0F, Mth.SQRT_OF_TWO / 2.0F, Mth.SQRT_OF_TWO / 2.0F);
			float angle = playerState.spinningEffectAngle * (float) (Math.PI / 180.0);
			projection.rotate(angle, axis);
			projection.scale(1.0F / skew, 1.0F, 1.0F);
			projection.rotate(-angle, axis);
		}
		return projection;
	}

	private static float estimateRequestedScale(List<BakedQuad> quads, PoseStack poseStack,
			LayerRenderState layer, ItemDisplayContext displayContext) {
		Pose pose = poseStack.last().copy();
		layer.applyTransform(pose);
		Matrix4f localMatrix = pose.pose();
		return RenderSystem.getProjectionType() == ProjectionType.ORTHOGRAPHIC
			? estimateOrthographicScale(quads, localMatrix)
			: estimatePerspectiveScale(quads, localMatrix, displayContext);
	}

	private static float estimateOrthographicScale(List<BakedQuad> quads, Matrix4f localMatrix) {
		float maxScale = 1.0F;
		Vector3f v0 = new Vector3f();
		Vector3f v1 = new Vector3f();
		Vector3f v2 = new Vector3f();
		Vector3f v3 = new Vector3f();
		for (BakedQuad quad : quads) {
			maxScale = Math.max(maxScale, estimateQuadScaleOrthographic(quad, localMatrix, v0, v1, v2, v3));
		}
		return maxScale;
	}

	private static float estimatePerspectiveScale(List<BakedQuad> quads, Matrix4f localMatrix,
			ItemDisplayContext displayContext) {
		Minecraft minecraft = Minecraft.getInstance();
		Matrix4f viewMatrix = RenderSystem.getModelViewMatrixCopy().mul(localMatrix);
		float focalLength = (float) (minecraft.getWindow().getHeight()
			/ (2.0 * Math.tan(Math.toRadians(getPerspectiveFov(displayContext) * 0.5F))));
		float maxScale = 1.0F;
		Vector3f local0 = new Vector3f();
		Vector3f local1 = new Vector3f();
		Vector3f local2 = new Vector3f();
		Vector3f local3 = new Vector3f();
		Vector3f view0 = new Vector3f();
		Vector3f view1 = new Vector3f();
		Vector3f view2 = new Vector3f();
		Vector3f view3 = new Vector3f();
		for (BakedQuad quad : quads) {
			maxScale = Math.max(maxScale, estimateQuadScalePerspective(quad, localMatrix, viewMatrix,
				focalLength, local0, local1, local2, local3, view0, view1, view2, view3));
		}
		return maxScale;
	}

	private static float estimateQuadScaleOrthographic(BakedQuad quad, Matrix4f localMatrix,
			Vector3f v0, Vector3f v1, Vector3f v2, Vector3f v3) {
		v0.set(quad.position0()).mulPosition(localMatrix);
		v1.set(quad.position1()).mulPosition(localMatrix);
		v2.set(quad.position2()).mulPosition(localMatrix);
		v3.set(quad.position3()).mulPosition(localMatrix);
		return requestedScaleFromGeometry(transformedSpan(v0, v1, v2, v3), 16.0F);
	}

	private static float estimateQuadScalePerspective(BakedQuad quad, Matrix4f localMatrix,
			Matrix4f viewMatrix, float focalLength, Vector3f local0, Vector3f local1, Vector3f local2,
			Vector3f local3, Vector3f view0, Vector3f view1, Vector3f view2, Vector3f view3) {
		local0.set(quad.position0()).mulPosition(localMatrix);
		local1.set(quad.position1()).mulPosition(localMatrix);
		local2.set(quad.position2()).mulPosition(localMatrix);
		local3.set(quad.position3()).mulPosition(localMatrix);
		if (!transformToView(quad.position0(), viewMatrix, view0)
			|| !transformToView(quad.position1(), viewMatrix, view1)
			|| !transformToView(quad.position2(), viewMatrix, view2)
			|| !transformToView(quad.position3(), viewMatrix, view3)) {
			return 1.0F;
		}
		float averageDistance = averageDistance(view0, view1, view2, view3);
		if (averageDistance <= 0.001F) {
			return 1.0F;
		}
		return requestedScaleFromGeometry(transformedSpan(local0, local1, local2, local3),
			focalLength / averageDistance);
	}

	private static boolean transformToView(Vector3fc position, Matrix4f viewMatrix, Vector3f out) {
		out.set(position).mulPosition(viewMatrix);
		return -out.z > 0.001F;
	}

	private static float requestedScaleFromGeometry(TransformSpan span, float lodScale) {
		return span.width() > 0.0F && span.height() > 0.0F && lodScale > 0.0F
			? Math.max(1.0F, lodScale / 16.0F) : 1.0F;
	}

	private static float getPerspectiveFov(ItemDisplayContext displayContext) {
		return displayContext.firstPerson() ? 70.0F
			: ((Integer) Minecraft.getInstance().options.fov().get()).floatValue();
	}

	private static TransformSpan transformedSpan(Vector3f v0, Vector3f v1, Vector3f v2, Vector3f v3) {
		return new TransformSpan(Math.max(edgeLength(v0, v1), edgeLength(v2, v3)),
			Math.max(edgeLength(v1, v2), edgeLength(v3, v0)));
	}

	private static float averageDistance(Vector3f v0, Vector3f v1, Vector3f v2, Vector3f v3) {
		return (v0.length() + v1.length() + v2.length() + v3.length()) * 0.25F;
	}

	private static float edgeLength(Vector3f a, Vector3f b) {
		float dx = a.x - b.x;
		float dy = a.y - b.y;
		float dz = a.z - b.z;
		return Mth.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private record FinishGroupKey(FinishMarker marker, TextureAtlasSprite sprite) {
	}

	private record TransformSpan(float width, float height) {
	}
}
