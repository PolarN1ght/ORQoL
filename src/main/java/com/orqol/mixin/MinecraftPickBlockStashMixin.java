package com.orqol.mixin;

import com.orqol.stash.BlockPicker;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets the block picker answer middle-click before vanilla sends its pick-item packet. */
@Mixin(Minecraft.class)
public abstract class MinecraftPickBlockStashMixin {
	@Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$pickCustomBlock(CallbackInfo ci) {
		if (BlockPicker.handlePick((Minecraft) (Object) this)) {
			ci.cancel();
		}
	}
}
