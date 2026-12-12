package com.orqol.render;

import com.orqol.OrQol;
import com.orqol.api.OrqolCullBox;
import com.orqol.config.OrqolConfig;
import com.mojang.math.Transformation;
import net.minecraft.client.renderer.entity.state.DisplayEntityRenderState;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.world.entity.Display;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector4f;

/**
 * Tight culling box for item-display decorations.
 *
 * <p>Vanilla culls display entities with {@code entity.getInterpolatedBoundingBox()}, i.e. the
 * width/height the server set on the entity. On Origin Realms that box is usually far bigger than
 * the model actually is, so decorations behind the camera keep being submitted. The origin mod
 * ("Model optimization") solved this by deriving the box from the item model; 26.3 exposes
 * {@link net.minecraft.client.renderer.item.ItemStackRenderState#getModelBoundingBox()}, so the same
 * idea is a few lines of matrix maths.
 *
 * <p>The box is stored on the entity and used on the next frame, exactly like the original. Any
 * failure leaves vanilla culling untouched.
 */
public final class CullingBoxes {
	/** Safety margin: a slightly too big box costs nothing, a too small one makes things vanish. */
	private static final double INFLATE = 1.0;
	private static boolean loggedFirst;
	private static boolean disabled;

	private CullingBoxes() {
	}

	private static final ThreadLocal<Matrix4f> MATRIX = ThreadLocal.withInitial(Matrix4f::new);
	private static final ThreadLocal<Vector4f> CORNER = ThreadLocal.withInitial(Vector4f::new);
	/** 每 3 帧重算一次：包围盒只用于剔除，晚一帧无感，但能省 2/3 的矩阵运算与分配。 */
	private static long frame;

	public static void update(Display.ItemDisplay entity, ItemDisplayEntityRenderState state) {
		if (disabled || !OrqolConfig.get().cullingOptimization) {
			return;
		}
		if (!(entity instanceof OrqolCullBox holder)) {
			return;
		}
		frame++;
		if (holder.orqol$cullingBox() != null && ((frame + entity.getId()) % 3) != 0) {
			return;
		}
		try {
			if (state.item == null || state.item.isEmpty() || state.renderState == null) {
				holder.orqol$setCullingBox(null);
				return;
			}
			AABB modelBox = state.item.getModelBoundingBox();
			if (modelBox == null || modelBox.getXsize() <= 0.0 || modelBox.getYsize() <= 0.0
				|| modelBox.getZsize() <= 0.0) {
				holder.orqol$setCullingBox(null);
				return;
			}

			Matrix4f matrix = MATRIX.get();
			matrix.identity();
			matrix.rotation(orientation(state, state.renderState));
			Transformation transformation = state.renderState.transformation().get(state.interpolationProgress);
			if (transformation != null) {
				matrix.mul(transformation.getMatrix());
			}
			matrix.rotateY((float) Math.PI);

			float minX = Float.MAX_VALUE;
			float minY = Float.MAX_VALUE;
			float minZ = Float.MAX_VALUE;
			float maxX = -Float.MAX_VALUE;
			float maxY = -Float.MAX_VALUE;
			float maxZ = -Float.MAX_VALUE;
			Vector4f corner = CORNER.get();
			// 8 个角全部展开成标量循环：原来在循环里 new double[]，每个 display 每帧 3 次分配。
			for (int ix = 0; ix < 2; ix++) {
				float x = (float) (ix == 0 ? modelBox.minX : modelBox.maxX);
				for (int iy = 0; iy < 2; iy++) {
					float y = (float) (iy == 0 ? modelBox.minY : modelBox.maxY);
					for (int iz = 0; iz < 2; iz++) {
						float z = (float) (iz == 0 ? modelBox.minZ : modelBox.maxZ);
						corner.set(x, y, z, 1.0F);
						corner.mul(matrix);
						minX = Math.min(minX, corner.x);
						minY = Math.min(minY, corner.y);
						minZ = Math.min(minZ, corner.z);
						maxX = Math.max(maxX, corner.x);
						maxY = Math.max(maxY, corner.y);
						maxZ = Math.max(maxZ, corner.z);
					}
				}
			}

			AABB world = new AABB(minX, minY, minZ, maxX, maxY, maxZ)
				.move(entity.getX(), entity.getY(), entity.getZ())
				.inflate(INFLATE);

			// Never hand back a box larger than what vanilla would use: that would only cost work.
			AABB vanilla = entity.getInterpolatedBoundingBox(1.0F);
			if (world.getXsize() * world.getYsize() * world.getZsize()
				>= vanilla.getXsize() * vanilla.getYsize() * vanilla.getZsize()) {
				holder.orqol$setCullingBox(null);
				return;
			}

			holder.orqol$setCullingBox(world);
			if (!loggedFirst) {
				loggedFirst = true;
				OrQol.LOGGER.info("[ORQoL] culling box from model: {} (entity box {})", world, vanilla);
			}
		} catch (Throwable t) {
			disabled = true;
			OrQol.LOGGER.warn("[ORQoL] culling optimisation disabled after an error", t);
			holder.orqol$setCullingBox(null);
		}
	}

	private static Quaternionf orientation(DisplayEntityRenderState state, Display.RenderState renderState) {
		Quaternionf out = new Quaternionf();
		float entityYaw = (float) (-Math.PI / 180.0) * state.entityYRot;
		float entityPitch = (float) (Math.PI / 180.0) * state.entityXRot;
		float cameraYaw = (float) (-Math.PI / 180.0) * (state.cameraYRot - 180.0F);
		float cameraPitch = (float) (Math.PI / 180.0) * (-state.cameraXRot);
		return switch (renderState.billboardConstraints()) {
			case FIXED -> out.rotationYXZ(entityYaw, entityPitch, 0.0F);
			case VERTICAL -> out.rotationYXZ(entityYaw, cameraPitch, 0.0F);
			case HORIZONTAL -> out.rotationYXZ(cameraYaw, entityPitch, 0.0F);
			case CENTER -> out.rotationYXZ(cameraYaw, cameraPitch, 0.0F);
		};
	}
}
