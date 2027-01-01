package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import com.orqol.net.OrState;
import com.orqol.api.OrqolCullBox;
import com.orqol.render.ItemBackfaceCulling;
import com.orqol.render.finish.ExternalShaderPipeline;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.Display;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 主城无损优化 C：Interaction 没有可见内容（注册的是 NoopRenderer，什么也不画），但原版仍会
 * 让每个 Interaction 走完 shouldRender → 提取 EntityRenderState → submit。主城载入的实体里
 * Interaction 常占三成以上。这里在可见性入口直接判不可见，省掉它们的每帧扫描、建状态与提交。
 *
 * <p>只对 Interaction 生效，不影响玩家可交互性（服务端/点击命中另走实体选择，不走这里），
 * 也不影响任何有可见渲染的实体。关闭 {@code mainCityLosslessOptimization} 或
 * {@code losslessNoopSkip} 即恢复原版行为。
 */
@Mixin(LevelExtractor.class)
public abstract class LevelExtractorNoopSkipMixin {
	/**
	 * A 把更多 noCulling Display 判成 shouldRender=false 之后，原版会对每个被剔的实体调用
	 * Entity.hasIndirectPassenger(player)。玩家不骑马时它对每个实体都要重新读一次
	 * player.getVehicle()（26.3 JFR：A 开启后它占 Render thread 6.2%）。
	 * 一帧的可见性扫描开始时算一次玩家是否在骑乘；不在骑乘时直接返回 false。
	 */
	@Unique
	private static boolean orqol$skipPassengerScan = false;

	/** T4：本帧 16³ 区块簇 AABB 的 frustum 可见性；0=未知,1=可见,2=不可见。 */
	@Unique
	private static final Long2ByteOpenHashMap orqol$clusterVisibility = new Long2ByteOpenHashMap();
	@Unique
	private static boolean orqol$clusterScan = false;

	/** T5：相机中心射线遮挡的 display id；每 0.5s 或相机移动时重算。 */
	@Unique
	private static final IntOpenHashSet orqol$hiZHidden = new IntOpenHashSet();
	@Unique
	private static boolean orqol$hiZScan = false;
	@Unique
	private static boolean orqol$hiZCacheValid = false;
	@Unique
	private static long orqol$hiZLastFill = 0L;
	@Unique
	private static double orqol$hiZCamX, orqol$hiZCamY, orqol$hiZCamZ;

	@Inject(method = "extractVisibleEntities(Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/renderer/state/level/LevelRenderState;)V",
		at = @At("HEAD"))
	private void orqol$beginVisibilityScan(Camera camera, Frustum frustum, DeltaTracker deltaTracker,
			LevelRenderState state, CallbackInfo ci) {
		OrqolConfig config = OrqolConfig.get();
		Minecraft minecraft = Minecraft.getInstance();
		orqol$skipPassengerScan = config.mainCityLosslessOptimization && config.losslessCulling
			&& config.losslessPassengerScan && minecraft.player != null && !minecraft.player.isPassenger();
		orqol$clusterScan = config.mainCityLosslessOptimization && config.losslessCulling
			&& config.losslessClusterCulling;
		if (orqol$clusterScan) {
			orqol$clusterVisibility.clear();
		}
		orqol$hiZScan = false;
		if (config.mainCityLosslessOptimization && config.losslessCulling && config.losslessHiZOcclusion
			&& !ExternalShaderPipeline.isShadowPass() && minecraft.level != null && minecraft.player != null) {
			Vec3 cameraPosition = minecraft.gameRenderer.mainCamera().position();
			long now = System.nanoTime();
			double dx = cameraPosition.x - orqol$hiZCamX;
			double dy = cameraPosition.y - orqol$hiZCamY;
			double dz = cameraPosition.z - orqol$hiZCamZ;
			boolean moved = dx * dx + dy * dy + dz * dz > 1.0E-4;
			if (!orqol$hiZCacheValid || moved || now - orqol$hiZLastFill >= 500_000_000L) {
				orqol$hiZHidden.clear();
				for (Entity candidate : minecraft.level.entitiesForRendering()) {
					if (!(candidate instanceof Display)) {
						continue;
					}
					AABB box = candidate instanceof OrqolCullBox holder ? holder.orqol$cullingBox() : null;
					if (box == null || !frustum.isVisible(box)) {
						continue;
					}
					HitResult hit = minecraft.level.clip(new ClipContext(cameraPosition, box.getCenter(),
						ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, candidate));
					ItemBackfaceCulling.statHiZTests++;
					if (hit.getType() == HitResult.Type.BLOCK) {
						orqol$hiZHidden.add(candidate.getId());
						ItemBackfaceCulling.statHiZHidden++;
					}
				}
				orqol$hiZCacheValid = true;
				orqol$hiZLastFill = now;
				orqol$hiZCamX = cameraPosition.x;
				orqol$hiZCamY = cameraPosition.y;
				orqol$hiZCamZ = cameraPosition.z;
			}
			orqol$hiZScan = true;
		}
	}

	@Inject(method = "extractVisibleEntities(Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/renderer/state/level/LevelRenderState;)V",
		at = @At("RETURN"))
	private void orqol$endVisibilityScan(Camera camera, Frustum frustum, DeltaTracker deltaTracker,
			LevelRenderState state, CallbackInfo ci) {
		// 给其它直接调 isEntityVisible 的代码留回原版行为。
		orqol$skipPassengerScan = false;
		orqol$clusterScan = false;
		orqol$clusterVisibility.clear();
		orqol$hiZScan = false;
	}

	@Redirect(method = "isEntityVisible(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDFJ)Z",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/Entity;hasIndirectPassenger(Lnet/minecraft/world/entity/Entity;)Z"))
	private boolean orqol$skipPassengerScanWhenNotRiding(Entity entity, Entity player) {
		if (orqol$skipPassengerScan) {
			return false;
		}
		return entity.hasIndirectPassenger(player);
	}

	// Only the world scan needs this filter. Preserve vanilla and other mods' visibility
	// checks for candidates without allocating a cancellable callback for every entity.
	@Redirect(method = "extractVisibleEntities(Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/renderer/state/level/LevelRenderState;)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;isEntityVisible(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDFJ)Z"),
		require = 0)
	private boolean orqol$visibleInScan(LevelExtractor extractor, Entity entity, Frustum frustum,
			double camX, double camY, double camZ, float partialTick, long visibleMillis) {
		return !orqol$skipNoopEntities(entity, frustum, camX, camY, camZ)
			&& extractor.isEntityVisible(entity, frustum, camX, camY, camZ, partialTick, visibleMillis);
	}

	@Unique
	private static boolean orqol$skipNoopEntities(Entity entity, Frustum frustum, double camX, double camY, double camZ) {
		OrqolConfig config = OrqolConfig.get();
		if (orqol$clusterScan) {
			AABB box = entity instanceof OrqolCullBox holder ? holder.orqol$cullingBox() : null;
			if (box == null) {
				box = entity.getBoundingBox();
			}
			int sectionX = (int) Math.floor(entity.getX()) >> 4;
			int sectionY = (int) Math.floor(entity.getY()) >> 4;
			int sectionZ = (int) Math.floor(entity.getZ()) >> 4;
			double minX = sectionX * 16.0;
			double minY = sectionY * 16.0;
			double minZ = sectionZ * 16.0;
			// 只有整个剔除盒都在簇盒子内才能用簇的结论。
			if (box.minX >= minX && box.maxX <= minX + 16.0
				&& box.minY >= minY && box.maxY <= minY + 16.0
				&& box.minZ >= minZ && box.maxZ <= minZ + 16.0) {
				long key = net.minecraft.core.SectionPos.asLong(sectionX, sectionY, sectionZ);
				byte visible = orqol$clusterVisibility.get(key);
				if (visible == 0) {
					visible = frustum.isVisible(new AABB(minX, minY, minZ,
						minX + 16.0, minY + 16.0, minZ + 16.0)) ? (byte) 1 : (byte) 2;
					orqol$clusterVisibility.put(key, visible);
				}
				com.orqol.render.ItemBackfaceCulling.statClusterChecks++;
				if (visible == 2) {
					com.orqol.render.ItemBackfaceCulling.statClusterHidden++;
					return true;
				}
			}
		}
		if (config.mainCityLosslessOptimization && config.losslessNoopSkip && entity instanceof Interaction) {
			return true;
		}
		// EntityRenderer would reject it at the same coordinates. Keep the passenger
		// exception and let custom display subclasses use their own renderer.
		if (entity.getClass() == Display.ItemDisplay.class && config.mainCityLosslessOptimization
			&& config.losslessCulling && OrState.inOriginIsles()
			&& !entity.shouldRender(camX, camY, camZ) && !entity.isVehicle()) {
			return true;
		}
		if (orqol$hiZScan && com.orqol.client.BalloonAlerts.highlighted(entity)) return false;
		return orqol$hiZScan && orqol$hiZHidden.contains(entity.getId());
	}
}
