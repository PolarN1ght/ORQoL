package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.color.item.Firework;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Optional neutraliser for Origin Realms' "firework colour as dye" trick.
 *
 * <p>Their furniture is a {@code minecraft:firework_star} whose {@code firework_explosion} component
 * carries the piece's colour (the component is hidden from the tooltip on purpose), and the pack's
 * item models declare {@code "tints":[{"type":"firework"}]}. That colour is what tints the model.
 *
 * <p>Only the global switch remains ({@code /orqol tint on|off}): every firework-star item reports
 * white. The crate-specific exemption and the per-position (main city display slot) exemptions were
 * removed — after the 1.8.4 shader texture fix those displays render their server colour correctly.
 */
@Mixin(Firework.class)
public abstract class FireworkTintMixin {
	@Inject(method = "calculate", at = @At("HEAD"), cancellable = true)
	private void orqol$neutralize(ItemStack stack, ClientLevel level, LivingEntity owner,
			CallbackInfoReturnable<Integer> cir) {
		OrqolConfig config = OrqolConfig.get();
		if (config.neutralizeFireworkTint) {
			cir.setReturnValue(0xFFFFFFFF);
		}
	}
}
