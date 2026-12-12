package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 过场动画优化（一）：戴雕刻南瓜时把 FOV 固定为 70。
 *
 * <p>OR 的过场用「头上戴雕刻南瓜」当标记，此时视角不应被疾跑/倍镜等改动影响。
 */
@Mixin(Camera.class)
public abstract class CutsceneCameraMixin {
	@Shadow
	private float oldFovModifier;
	@Shadow
	private float fovModifier;

	@Inject(method = "calculateFov", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$lockCutsceneFov(float partialTick, CallbackInfoReturnable<Float> cir) {
		if (!OrqolConfig.get().cutsceneEnhancements || !com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != null
			&& minecraft.player.getItemBySlot(EquipmentSlot.HEAD).getItem() == Items.CARVED_PUMPKIN) {
			cir.setReturnValue(70.0F * Mth.lerp(partialTick, this.oldFovModifier, this.fovModifier));
		}
	}
}
