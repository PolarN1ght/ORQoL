package com.orqol.render;

import com.orqol.OrQol;
import com.orqol.api.ModelBoxCache;
import com.orqol.api.OrqolCullBox;
import com.orqol.config.OrqolConfig;
import com.orqol.compat.jade.JadeEntityNames;
import com.mojang.math.Transformation;
import net.minecraft.client.renderer.entity.state.DisplayEntityRenderState;
import net.minecraft.client.renderer.entity.state.ItemDisplayEntityRenderState;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemStack;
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
	/** 模型包围盒缓存最长 20 tick；资源重载会立即提升代次，不必等 TTL。 */
	private static final int MODEL_BOX_TTL_TICKS = 20;
	private static boolean loggedFirst;
	private static boolean disabled;
	private static volatile int modelBoxGeneration;

	private CullingBoxes() {
	}

	/** 资源包重载后模型包围盒可能变化，调用方只需提升代次。 */
	public static void invalidateModelBoxCache() {
		modelBoxGeneration++;
	}

	private static final ThreadLocal<Matrix4f> MATRIX = ThreadLocal.withInitial(Matrix4f::new);
	private static final ThreadLocal<Vector4f> CORNER = ThreadLocal.withInitial(Vector4f::new);
	/** orientation() 每次重算都要用四元数；复用后不再每个展示物 new 一个。 */
	private static final ThreadLocal<Quaternionf> ORIENTATION = ThreadLocal.withInitial(Quaternionf::new);
	/** 每 3 帧重算一次：包围盒只用于剔除，晚一帧无感，但能省 2/3 的矩阵运算与分配。 */
	private static long frame;

	public static void update(Display.ItemDisplay entity, ItemDisplayEntityRenderState state) {
		if (disabled || !OrqolConfig.get().cullingOptimization) {
			return;
		}
		if (!(entity instanceof OrqolCullBox holder)) {
			return;
		}
		// An off-screen car stops reaching extractRenderState. Its old world box can then
		// keep it culled through the next pass in front of the camera.
		if (CityTrain.isPart(entity)) {
			holder.orqol$setCullingBox(null);
			holder.orqol$setModelBoxCache(null);
			return;
		}
		Display.ItemDisplay.ItemRenderState displayItem = entity.itemRenderState();
		ItemStack displayStack = displayItem != null ? displayItem.itemStack() : null;
		if (displayStack != null && JadeEntityNames.speciesFromStack(displayStack) != null) {
			// Multi-part custom creatures (Moa, penguin, ...) animate through server-updated
			// display transforms. Their tight item-model boxes can lag or only cover part of the
			// visible silhouette, which made whole limbs disappear at some angles. Exempt these
			// creature parts; ordinary furniture keeps the tight model-box culling.
			if (holder.orqol$cullingBox() != null) {
				holder.orqol$setCullingBox(null);
			}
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
			// getModelBoundingBox 会 visitExtents 遍历整个模型（JFR 已确认是这里最大头）。
			// 同一个物品栈在 TTL 内直接复用，资源重载时代次变化也会失效。
			Display.ItemDisplay.ItemRenderState itemState = entity.itemRenderState();
			ItemStack currentStack = itemState != null ? itemState.itemStack() : null;
			ModelBoxCache cache = holder.orqol$modelBoxCache();
			int generation = modelBoxGeneration;
			int tick = entity.tickCount;
			AABB modelBox;
			if (currentStack != null && cache != null && cache.stack() == currentStack
				&& cache.generation() == generation
				&& tick - cache.tick() < MODEL_BOX_TTL_TICKS) {
				modelBox = cache.box();
			} else {
				modelBox = state.item.getModelBoundingBox();
				holder.orqol$setModelBoxCache(new ModelBoxCache(currentStack, modelBox, tick, generation));
			}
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
			CityDisplayCache geometry = CityDisplayCache.forBounds(entity);
			if (geometry != null && geometry.matches(modelBox, matrix, entity.getX(), entity.getY(), entity.getZ())) {
				// Re-evaluate the vanilla size gate even if only the server's display dimensions changed.
				AABB vanilla = entity.getInterpolatedBoundingBox(1.0F);
				double volume = vanilla.getXsize() * vanilla.getYsize() * vanilla.getZsize();
				boolean allowZero = !entity.affectedByCulling() && volume <= 0.0D;
				if (geometry.hasDecision(volume, allowZero)) {
					holder.orqol$setCullingBox(geometry.currentBox(volume, allowZero));
					return;
				}
			}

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

			// 先用标量比较体积，只有确实比原版紧时才创建世界空间 AABB；
			// 旧写法每轮都 move + inflate，会额外产生 2 个中间 AABB。
			double sizeX = (maxX - minX) + 2.0 * INFLATE;
			double sizeY = (maxY - minY) + 2.0 * INFLATE;
			double sizeZ = (maxZ - minZ) + 2.0 * INFLATE;
			AABB vanilla = entity.getInterpolatedBoundingBox(1.0F);
			double vanillaVolume = vanilla.getXsize() * vanilla.getYsize() * vanilla.getZsize();
			// 26.3 主城的 noCulling Display：没有 ZakoOpt 时 vanilla bbox 是零体积点。
			// 旧判断“模型盒必须比 vanilla 小”会让这批展示物永远拿不到 OR+ 模型盒
			// （23:16 探针看到的 435 个盒全部是 ZakoOpt 的 4 格 getInterpolatedBoundingBox
			//  改大 vanilla 后顺带产生的）。主城无损 A 允许 noCulling 且 vanilla 体积为 0 时
			// 直接用模型盒；DisplayRendererMixin 的 affectedByCulling 注入会让它被用于视锥检查。
			boolean noCulling = !entity.affectedByCulling();
			boolean allowZeroVanilla = OrqolConfig.get().mainCityLosslessOptimization
				&& OrqolConfig.get().losslessCulling && noCulling && vanillaVolume <= 0.0D;
			if (!allowZeroVanilla && sizeX * sizeY * sizeZ >= vanillaVolume) {
				if (geometry != null) {
					geometry.remember(modelBox, matrix, entity.getX(), entity.getY(), entity.getZ(),
						sizeX * sizeY * sizeZ, null);
				}
				holder.orqol$setCullingBox(null);
				return;
			}

			double dx = entity.getX();
			double dy = entity.getY();
			double dz = entity.getZ();
			AABB world = new AABB(
				minX + dx - INFLATE, minY + dy - INFLATE, minZ + dz - INFLATE,
				maxX + dx + INFLATE, maxY + dy + INFLATE, maxZ + dz + INFLATE);
			holder.orqol$setCullingBox(world);
			if (geometry != null) {
				geometry.remember(modelBox, matrix, dx, dy, dz, sizeX * sizeY * sizeZ, world);
			}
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
		Quaternionf out = ORIENTATION.get().identity();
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
