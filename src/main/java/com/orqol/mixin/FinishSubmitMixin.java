package com.orqol.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.orqol.render.finish.FinishRenderHelper;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 光影下的漆面兼容入口：拦截物品渲染状态的提交，带漆面的面改走运行时图集。
 *
 * <p>注入了但没命中（{@code require = 0}）只会让这个兼容失效，不会影响启动。
 */
@Mixin(ItemStackRenderState.class)
public abstract class FinishSubmitMixin {
	private static final com.orqol.Prof.Hook HOOK = com.orqol.Prof.hook("finish.submit");

	@Inject(require = 0, method = "submit", at = @At("HEAD"), cancellable = true)
	private void orqol$submitFinish(PoseStack poseStack, SubmitNodeCollector collector, int packedLight,
			int packedOverlay, int outlineColor, CallbackInfo ci) {
		// 槽位计时：这个接缝每秒十万次，字符串键的 map 查找会污染测量结果。
		long t0 = HOOK.begin();
		try {
			if (FinishRenderHelper.submitWithCompatibility((ItemStackRenderState) (Object) this, poseStack,
				collector, packedLight, packedOverlay, outlineColor)) {
				ci.cancel();
			}
		} finally {
			HOOK.end(t0);
		}
	}
}
