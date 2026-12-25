package com.orqol.mixin;

import com.google.common.collect.Iterables;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.config.OrqolConfig;
import com.orqol.net.OrState;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.phys.Vec3;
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
	// Iris has its own entity loop. Filter its local iterable once per shadow pass,
	// before dispatching thousands of shouldRender calls. Never change the level's list.
	@ModifyExpressionValue(method = "extractVisibleEntities", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/ClientLevel;entitiesForRendering()Ljava/lang/Iterable;"),
		require = 0)
	private Iterable<Entity> orqol$shadowCandidates(Iterable<Entity> entities, Camera camera) {
		OrqolConfig config = OrqolConfig.get();
		boolean skipItems = config.skipDisplayShadows();
		boolean town = config.mainCityLosslessOptimization && OrState.inOriginIsles();
		boolean skipNoop = (town || skipItems) && config.mainCityLosslessOptimization && config.losslessNoopSkip;
		boolean checkRange = town && config.losslessCulling && !skipItems;
		if (!skipItems && !skipNoop && !checkRange) {
			return entities;
		}
		// Use Iris's camera and the entity's own distance test. Do not cull shadows
		// against the player's frustum: off-screen objects can still cast visible shadows.
		Vec3 pos = camera.position();
		return Iterables.filter(entities, entity -> {
			if (entity instanceof Display.ItemDisplay) {
				if (skipItems) return false;
				return !checkRange || entity.getClass() != Display.ItemDisplay.class
					|| entity.shouldRender(pos.x, pos.y, pos.z) || entity.isVehicle();
			}
			return !skipNoop || entity.getClass() != Interaction.class
				|| entity.hasCustomName() || entity.displayFireAnimation();
		});
	}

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
