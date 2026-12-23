package com.orqol.mixin;

import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records outgoing click actions so the composer's server protocol can be learned from real clicks. */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientCommonPacketListenerImplMixin {
	@org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final
	protected net.minecraft.client.multiplayer.ServerData serverData;

	@Inject(method = "handleResourcePackPush", at = @At("HEAD"))
	private void orqol$packAddress(net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket packet, CallbackInfo ci) {
		if (serverData != null) com.orqol.stash.ResourcePackOrder.connecting(serverData.ip);
	}


	@Inject(method = "onDisconnect", at = @At("HEAD"), require = 0)
	private void orqol$probeClientDisconnect(net.minecraft.network.DisconnectionDetails details, CallbackInfo ci) {
		com.orqol.stash.ResourcePackOrder.connecting(null);
	}
}
