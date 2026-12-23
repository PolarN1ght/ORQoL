package com.orqol.render;

import com.orqol.config.OrqolConfig;
import com.orqol.render.finish.ExternalShaderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Vector3f;

/**
 * 主城无损优化：面片级 CPU 背面预剔除。
 *
 * <p>借鉴 GPU-driven 游戏里的 meshlet / cluster 级预剔除：在 {@code putBakedQuad} 做 4 个
 * 顶点的矩阵变换前，先用 BakedQuad 的面法线和 pose 把整面转成相机相对坐标，点积判断
 * 它是否朝向相机。RenderType 的 pipeline 若本来就会背面剔除（isCull），被 GPU 丢掉的
 * 这一半面完全可以在 CPU 变换之前就跳过；不改变任何最终可见像素（背面本来就不可见）。
 *
 * <p>只在主 pass、FoilType.NONE 上启用。阴影 pass 的光照相机不是主相机，不能套用这个
 * 判断，直接跳过（仍由原逻辑完整渲染）。所有判断不通过（未开、cull=false、正值等）都
 * 回落原版 putBakedQuad。
 */
public final class ItemBackfaceCulling {
	private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);

	public static long statQuads;
	public static long statCulled;
	public static long statClusterChecks;
	public static long statClusterHidden;
	public static long statHiZTests;
	public static long statHiZHidden;

	private ItemBackfaceCulling() {
	}

	public static void begin(ItemFeatureRenderer.Submit submit) {
		State state = STATE.get();
		state.enabled = false;
		OrqolConfig config = OrqolConfig.get();
		if (!config.mainCityLosslessOptimization || !config.losslessQuadCulling) {
			return;
		}
		if (submit.foilType() != ItemStackRenderState.FoilType.NONE) {
			return;
		}
		// 背包/快捷栏/HUD 的物品也走 ItemFeatureRenderer，但它们的顶点不是“相机相对
		// 世界坐标”，套用主相机的背面判断会把方块正面错误剔除（实机：背包泥土/草方块
		// 少两个面）。只对世界主 pass 的物品显示生效；开任何界面时直接关掉。
		if (Minecraft.getInstance().gui.screen() != null
			|| submit.displayContext() == ItemDisplayContext.GUI
			|| submit.displayContext().firstPerson()) {
			return;
		}
		if (ExternalShaderPipeline.isShadowPass()) {
			if (!config.losslessQuadCullingShadow) {
				return;
			}
		}
		state.enabled = true;
		state.reuse = config.losslessReuseQuadPositions && !config.losslessGeometryCache;
	}

	public static void submit(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, QuadInstance instance) {
		State state = STATE.get();
		if (state.enabled && quad.materialInfo().itemRenderType().pipeline().isCull()) {
			if (shouldCull(state, pose, quad)) return;
			if (state.reuse && consumer.getClass() == BufferBuilder.class) {
				// Keep Sodium's putBakedQuad wrapper (including sprite tracking) intact.
				state.pending = quad;
				state.pose = pose;
				try {
					consumer.putBakedQuad(pose, quad, instance);
				} finally {
					state.pending = null;
					state.pose = null;
				}
				return;
			}
		}
		StaticItemGeometryCache.putBakedQuad(consumer, pose, quad, instance);
	}

	static boolean shouldCull(State state, PoseStack.Pose pose, BakedQuad quad) {
		statQuads++;
		// 用变换后的真实三角形叉积（与 GPU 的绕序背面剔除一致），不用 direction：
		// display 的变换可以带负缩放，镜像会把绕序反过来。
		Vector3f p0 = pose.pose().transformPosition(quad.position(0), state.pos0);
		Vector3f p1 = pose.pose().transformPosition(quad.position(1), state.pos1);
		Vector3f p2 = pose.pose().transformPosition(quad.position(2), state.pos2);
		float e1x = p1.x - p0.x;
		float e1y = p1.y - p0.y;
		float e1z = p1.z - p0.z;
		float e2x = p2.x - p0.x;
		float e2y = p2.y - p0.y;
		float e2z = p2.z - p0.z;
		float nx = e1y * e2z - e1z * e2y;
		float ny = e1z * e2x - e1x * e2z;
		float nz = e1x * e2y - e1y * e2x;
		if (Math.abs(nx) + Math.abs(ny) + Math.abs(nz) < 1.0E-9F) {
			return false;
		}
		// 相机在提交坐标系原点（LevelRenderer 已减去 camera pos），pos 是相机→面片的向量。
		// 外向法线朝向相机时 dot(normal, pos) < 0 才是正面；>= 0 是背面/侧边，直接丢弃。
		if (nx * p0.x + ny * p0.y + nz * p0.z >= 0.0F) {
			statCulled++;
			return true;
		}
		return false;
	}

	public static boolean emitPending(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, QuadInstance instance) {
		State state = STATE.get();
		if (state.pending != quad || state.pose != pose || consumer.getClass() != BufferBuilder.class) return false;
		state.pending = null;
		emit(state, consumer, pose, quad, instance);
		return true;
	}

	// Same per-vertex inputs as 26.3 VertexConsumer.putBakedQuad. Iris still receives
	// all four addVertex calls and computes its own extended attributes.
	static void emit(State state, VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, QuadInstance instance) {
		Vector3f normal = pose.transformNormal(quad.direction().getUnitVec3f(), state.normal);
		int emission = quad.materialInfo().lightEmission();
		pose.pose().transformPosition(quad.position(3), state.pos3);
		for (int i = 0; i < 4; i++) {
			Vector3f p = state.positions[i];
			long uv = quad.packedUV(i);
			consumer.addVertex(p.x, p.y, p.z, instance.getColor(i), UVPair.unpackU(uv), UVPair.unpackV(uv),
				instance.overlayCoords(), instance.getLightCoordsWithEmission(i, emission), normal.x, normal.y, normal.z);
		}
	}

	static final class State {
		boolean enabled;
		boolean reuse;
		BakedQuad pending;
		PoseStack.Pose pose;
		final Vector3f pos0 = new Vector3f();
		final Vector3f pos1 = new Vector3f();
		final Vector3f pos2 = new Vector3f();
		final Vector3f pos3 = new Vector3f();
		final Vector3f normal = new Vector3f();
		final Vector3f[] positions = {pos0, pos1, pos2, pos3};
	}
}
