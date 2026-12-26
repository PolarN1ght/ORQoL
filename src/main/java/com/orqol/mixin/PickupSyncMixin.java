package com.orqol.mixin;

import com.orqol.client.PickupEcho;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe completed main-thread updates only. Never cancel or change the update. */
@Mixin(ClientPacketListener.class)
public abstract class PickupSyncMixin {
	@Inject(method = "handleContainerSetSlot", at = @At("RETURN"))
	private void orqol$slotApplied(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().gui.screen() instanceof PickupEcho.View view) {
			view.orqol$afterInventorySync(packet);
		}
	}

	@Inject(method = {"handleContainerContent", "handleSetCursorItem", "handleSetPlayerInventory"}, at = @At("RETURN"))
	private void orqol$inventoryApplied(CallbackInfo ci) {
		if (Minecraft.getInstance().gui.screen() instanceof PickupEcho.View view) {
			view.orqol$afterInventorySync(null);
		}
	}
}
