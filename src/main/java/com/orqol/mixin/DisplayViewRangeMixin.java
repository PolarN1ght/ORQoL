package com.orqol.mixin;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.orqol.render.finish.ExternalShaderPipeline;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 主城性能模式：只缩短物品展示实体（item_display）的客户端渲染视距。
 *
 * <p>26.3 的 {@code Display.shouldRenderAtSqrDistance} 用 {@code getViewRange() * 64 *
 * getViewScale()} 作为显示距离。这里仅重定向该调用点并缩放视距，文本展示、方块展示、玩家/
 * 普通实体不受影响；{@code getViewRange} 本身保持原样，F3 等调试读取不受影响。
 *
 * <p><b>回调开销修正</b>：原先在 {@code getViewRange} 的 RETURN 注入
 * {@code CallbackInfoReturnable<Float>}，每次调用都会装箱一个 Float；主城 30 秒 JFR 实测
 * Render thread 约 3.3%（101/3068）的采样落在该装箱上。改为重定向调用点后不再产生回调
 * 对象，缩放结果也只以 primitive float 传递。
 *
 * <p><b>阴影 pass</b>：item_display 本来就在性能模式下跳过 submit；这里在 shouldRender
 * 阶段直接返回 0，让其阴影 pass 的 extract 也不发生。
 *
 * <p>缓存原始视距。同步数据更新时立即失效，视距倍率和阴影判定仍逐次执行。
 *
 * <p>用户已确认“主城性能模式”可以隐藏远处展示物细节，并允许展示物不投射光影阴影。
 */
@Mixin(Display.class)
public abstract class DisplayViewRangeMixin {
	@Shadow @Final private static EntityDataAccessor<Float> DATA_VIEW_RANGE_ID;

	private static boolean orqol$loggedMode;

	@Unique
	private int orqol$viewRangeCacheTick = Integer.MIN_VALUE;

	@Unique
	private float orqol$viewRangeCacheOriginal;

	@Redirect(method = "shouldRenderAtSqrDistance", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/Display;getViewRange()F"), require = 0)
	private float orqol$scaleItemDisplayViewRange(Display display) {
		if (!(display instanceof Display.ItemDisplay)) {
			return ((DisplayAccessor) display).orqol$getViewRange();
		}
		OrqolConfig config = OrqolConfig.get();
		if (config.skipDisplayShadows() && ExternalShaderPipeline.isShadowPass()) {
			// 阴影 pass 不参与 item_display 的 shouldRender，连 extract 也省掉。
			return 0.0F;
		}
		boolean performance = config.mainCityPerformanceActive();
		if (!performance && !(config.mainCityLosslessOptimization && config.losslessEntityCache)) {
			return ((DisplayAccessor) display).orqol$getViewRange();
		}
		float original = orqol$cachedViewRange(display);
		if (!performance) {
			return original;
		}
		double scale = config.itemDisplayViewRangeScale;
		if (Double.isNaN(scale) || scale < 0.05D || scale >= 0.999D) {
			return original;
		}
		if (!orqol$loggedMode) {
			orqol$loggedMode = true;
			OrQol.LOGGER.info("[ORQoL] 主城性能模式已启用：item_display 视距 ×{}（首个原始视距 {}）", scale, original);
		}
		return original * (float) scale;
	}

	@Inject(method = "onSyncedDataUpdated(Lnet/minecraft/network/syncher/EntityDataAccessor;)V",
		at = @At("HEAD"), require = 1)
	private void orqol$invalidateViewRange(EntityDataAccessor<?> key, CallbackInfo ci) {
		if (DATA_VIEW_RANGE_ID.equals(key)) {
			this.orqol$viewRangeCacheTick = Integer.MIN_VALUE;
		}
	}

	@Unique
	private float orqol$cachedViewRange(Display display) {
		int tick = display.getClass() == Display.ItemDisplay.class ? 0 : display.tickCount;
		if (this.orqol$viewRangeCacheTick != tick) {
			this.orqol$viewRangeCacheOriginal = ((DisplayAccessor) display).orqol$getViewRange();
			this.orqol$viewRangeCacheTick = tick;
		}
		return this.orqol$viewRangeCacheOriginal;
	}
}
