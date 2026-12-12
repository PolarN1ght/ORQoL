package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 过场动画优化（二）：戴雕刻南瓜时锁住鼠标，避免过场里视线乱飘。
 */
@Mixin(MouseHandler.class)
public abstract class CutsceneMouseMixin {
	@Inject(require = 0, method = "turnPlayer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/Options;sensitivity()Lnet/minecraft/client/OptionInstance;",
		shift = At.Shift.BEFORE), cancellable = true)
	private void orqol$lockCutsceneMouse(CallbackInfo ci) {
		if (!OrqolConfig.get().cutsceneEnhancements || !com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (player != null && player.getItemBySlot(EquipmentSlot.HEAD).getItem() == Items.CARVED_PUMPKIN) {
			ci.cancel();
		}
	}
}
