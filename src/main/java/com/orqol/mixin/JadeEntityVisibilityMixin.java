package com.orqol.mixin;

import com.orqol.compat.jade.JadeEntityNames;
import com.orqol.compat.jade.JadeFurnitureNames;
import net.minecraft.world.entity.Interaction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Jade hides vanilla {@code interaction} entities by default, so its own ray trace would never
 * create the accessor that our entity provider needs. Let only interaction boxes that resolve to
 * an Origin Realms species or furniture piece through our display-part lookup bypass that
 * hide-list check. All other interactions stay hidden exactly as Jade configured them.
 */
@Pseudo
@Mixin(targets = "snownee.jade.api.config.TargetOperationRepository", remap = false)
public interface JadeEntityVisibilityMixin {
	@Inject(method = "shouldHide(Ljava/lang/Object;)Z", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$showRecognizedOriginMobs(Object target, CallbackInfoReturnable<Boolean> cir) {
		if (target instanceof Interaction interaction && com.orqol.compat.jade.OrqolJadePlugin.entityHintsEnabled()
				&& (JadeEntityNames.resolveCached(interaction) != null
					|| JadeFurnitureNames.resolveCached(interaction) != null)) {
			cir.setReturnValue(false);
		}
	}
}
