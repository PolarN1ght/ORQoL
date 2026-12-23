package com.orqol.mixin;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.orqol.render.finish.ExternalShaderPipeline;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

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
 * <p><b>视距缓存</b>：item_display 的 SynchedEntityData 视距在客户端一 tick 内不会变化，按
 * display.tickCount 缓存原始值，避免每帧重复查找。
 *
 * <p>用户已确认“主城性能模式”可以隐藏远处展示物细节，并允许展示物不投射光影阴影。
 */
@Mixin(Display.class)
public abstract class DisplayViewRangeMixin {
	private static boolean orqol$loggedMode;

	@Unique
	private int orqol$viewRangeCacheTick = Integer.MIN_VALUE;

	@Unique
	private float orqol$viewRangeCacheOriginal;

	@Redirect(method = "shouldRenderAtSqrDistance", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/Display;getViewRange()F"), require = 0)
	private float orqol$scaleItemDisplayViewRange(Display display) {
		OrqolConfig config = OrqolConfig.get();
		boolean itemDisplay = display instanceof Display.ItemDisplay;
		boolean cacheOnly = config.mainCityLosslessOptimization && config.losslessEntityCache;
		if (!itemDisplay || (!config.mainCityPerformanceMode && !cacheOnly)) {
			return ((DisplayAccessor) display).orqol$getViewRange();
		}
		if (config.mainCityPerformanceMode && ExternalShaderPipeline.isShadowPass()) {
			// 阴影 pass 不参与 item_display 的 shouldRender，连 extract 也省掉。
			return 0.0F;
		}
		float original = orqol$cachedViewRange(display);
		if (!config.mainCityPerformanceMode) {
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

	/**
	 * 主城性能模式与主城无损优化的 B 共用：item_display 的 SynchedEntityData 视距在客户端一
	 * tick 内不会变化，按 display.tickCount 缓存原始值，避免每帧重复查找。
	 */
	@Unique
	private float orqol$cachedViewRange(Display display) {
		int tick = display.tickCount;
		float original;
		if (this.orqol$viewRangeCacheTick == tick) {
			original = this.orqol$viewRangeCacheOriginal;
		} else {
			original = ((DisplayAccessor) display).orqol$getViewRange();
			this.orqol$viewRangeCacheTick = tick;
			this.orqol$viewRangeCacheOriginal = original;
		}
		return original;
	}
}
