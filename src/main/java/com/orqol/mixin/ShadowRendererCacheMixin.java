package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * T6 VSM 静态阴影缓存的原型摸底：先验证“影子图隔帧复用”在 Iris 上有没有收益。
 * 真正的 UE VSM 是缓存 128² 的静态页面；这里没有暴露页表，先用
 * ShadowRenderer.renderShadows 的隔帧 skip 当上界测试。
 *
 * <p>只测试，默认关闭。若开启后画面/影子错乱或没有收益，立即关回。
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
public abstract class ShadowRendererCacheMixin {
	@Unique
	private static int orqol$shadowCallCounter;

	@Inject(method = "renderShadows", at = @At("HEAD"), cancellable = true)
	private void orqol$skipAlternateShadowPass(CallbackInfo ci) {
		if (!OrqolConfig.get().losslessShadowTemporalCache) {
			return;
		}
		if ((orqol$shadowCallCounter++ & 1) != 0) {
			ci.cancel();
		}
	}
}
