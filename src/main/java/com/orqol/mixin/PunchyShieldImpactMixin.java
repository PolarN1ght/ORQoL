package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.ref.WeakReference;

/** Punchy 3.2c keeps shield recoil on the arm, even after changing items or worlds. */
@Pseudo
@Mixin(targets = "punchy.client.render.ShieldImpactPhysics", remap = false)
abstract class PunchyShieldImpactMixin {
	@Unique private WeakReference<ClientLevel> orqol$impactLevel;

	@Inject(method = "trigger(Lnet/minecraft/world/entity/HumanoidArm;)V", at = @At("TAIL"), require = 0)
	private void orqol$rememberImpactLevel(CallbackInfo ci) {
		ClientLevel level = Minecraft.getInstance().level;
		if (level != null) orqol$impactLevel = new WeakReference<>(level);
	}

	// A negative elapsed time otherwise repeats the first tick on every render tick.
	// Use Punchy's inactive sentinel at the initial check, leaving normal timing untouched.
	@ModifyExpressionValue(method = "applyTo(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/entity/HumanoidArm;F)V",
			at = @At(value = "FIELD", target = "Lpunchy/client/render/ShieldImpactPhysics;startTick:J", ordinal = 0),
			require = 0)
	private long orqol$ignoreStaleImpact(long start) {
		if (start < 0 || orqol$impactLevel == null) return start;
		ClientLevel origin = orqol$impactLevel.get();
		if (origin != null && origin == Minecraft.getInstance().level && origin.getGameTime() >= start) return start;
		if (OrqolConfig.get().safeMode || !OrqolGate.isOriginRealms()) return start;

		// Clock catch-up must not revive a discarded hit. Only a new trigger can re-arm it.
		if (origin != null) orqol$impactLevel.clear();
		return -1L;
	}
}
