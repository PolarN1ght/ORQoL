package com.orqol.mixin.projection;

import com.orqol.compat.projection.NearbyStock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(MultiPlayerGameMode.class)
abstract class BpStorage {
	@Inject(method="useItemOn",at=@At("HEAD"))
	private void orqol$target(LocalPlayer player,InteractionHand hand,BlockHitResult hit,CallbackInfoReturnable<InteractionResult> cir) {
		NearbyStock.used(Minecraft.getInstance(),hit.getBlockPos());
	}
}

@Mixin(ClientPacketListener.class)
abstract class BpStorageSync {
	@Inject(method="handleOpenScreen",at=@At("RETURN"))
	private void orqol$open(ClientboundOpenScreenPacket packet,CallbackInfo ci) {
		NearbyStock.opened(Minecraft.getInstance(),packet.getContainerId());
	}
	@Inject(method="handleContainerContent",at=@At("RETURN"))
	private void orqol$contents(ClientboundContainerSetContentPacket packet,CallbackInfo ci) {
		NearbyStock.synced(Minecraft.getInstance(),packet.containerId());
	}
}

@Mixin(LocalPlayer.class)
abstract class BpStorageClose {
	@Inject(method="clientSideCloseContainer",at=@At("HEAD"))
	private void orqol$close(CallbackInfo ci) {
		NearbyStock.closed(Minecraft.getInstance());
	}
}
