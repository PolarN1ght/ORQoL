package com.orqol.render.finish;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.PoseStack.Pose;
import com.orqol.config.OrqolConfig;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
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

	private static int failures;

	private FinishRenderHelper() {
	}

	/** @return true 表示已完全接管这次提交，调用方应取消原渲染。 */
	public static boolean submitWithCompatibility(ItemStackRenderState state, PoseStack poseStack,
			SubmitNodeCollector collector, int packedLight, int packedOverlay, int outlineColor) {
		if (!shouldHandle() || failures >= MAX_FAILURES) {
			return false;
		}
		List<PendingLayer> pending;
		try {
			pending = plan(state, poseStack, packedLight, packedOverlay);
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
			int packedLight, int packedOverlay) {
		LayerRenderState[] layers = state.layers;
		int activeLayers = state.activeLayerCount;
		if (activeLayers <= 0) {
			return null;
		}
		FinishMarker[][] markersByLayer = null;
		for (int i = 0; i < activeLayers; i++) {
			// 绝大多数物品根本没有漆面标记：先零分配扫一遍 tint 值，
			// 不命中就直接跳过（旧写法每次都 toIntArray + new 标记数组，主城每秒 9 万次提交）。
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
		if (markersByLayer == null) {
			return null;
		}
		List<PendingLayer> pending = new ArrayList<>();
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
			for (Map.Entry<FinishGroupKey, List<BakedQuad>> entry : finishQuads.entrySet()) {
				FinishGroupKey group = entry.getKey();
				// 烘焙参数走普通 uniform 缓冲 + writeToBuffer，不再等 fence，
				// 因此 GUI/HUD 与世界都可以当场烘焙，不需要延迟登记。
				FinishTextureCache.AtlasSample sample = FinishTextureCache.INSTANCE.resolveAnimated(
					group.sprite(), group.marker().finishId(), 0.0F);
				if (sample == null) {
					// 烘焙失败（GUI 阶段不允许等 fence）：整件退回原版路径。
					// 不能把漆面面挪进「基础面」——整件都是漆面面时那样会提交 0 个面，
					// 外层又因「已接管」取消原版绘制，结果物品直接消失。
					return null;
				}
				List<BakedQuad> baked = rewriteToAtlas(entry.getValue(), sample);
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

	private static BakedQuad rewriteQuadUvToAtlas(BakedQuad quad, FinishTextureCache.AtlasSample sample) {
		MaterialInfo material = quad.materialInfo();
		TextureAtlasSprite sprite = material.sprite();
		float uRange = Math.max(1.0E-6F, sprite.getU1() - sprite.getU0());
		float vRange = Math.max(1.0E-6F, sprite.getV1() - sprite.getV0());
		long uv0 = remapUv(quad.packedUV0(), sprite, uRange, vRange, sample);
		long uv1 = remapUv(quad.packedUV1(), sprite, uRange, vRange, sample);
		long uv2 = remapUv(quad.packedUV2(), sprite, uRange, vRange, sample);
		long uv3 = remapUv(quad.packedUV3(), sprite, uRange, vRange, sample);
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
		float u = UVPair.unpackU(packedUv);
		float v = UVPair.unpackV(packedUv);
		float localU = Mth.clamp((u - sprite.getU0()) / uRange, 0.0F, 1.0F);
		float localV = Mth.clamp((v - sprite.getV0()) / vRange, 0.0F, 1.0F);
		return UVPair.pack(Mth.lerp(localU, sample.u0(), sample.u1()), Mth.lerp(localV, sample.v0(), sample.v1()));
	}

	private static boolean shouldHandle() {
		// 贵的放最后：每秒十万次提交，光影没开时根本不需要查服务器门控。
		return OrqolConfig.get().finishCompatibility
			&& ExternalShaderPipeline.isActive()
			&& !ExternalShaderPipeline.isShadowPass()
			&& com.orqol.blocks.OrqolGate.isOriginRealms();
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
