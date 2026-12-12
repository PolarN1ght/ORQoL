package com.orqol.mixin;

import com.orqol.music.MusicProbe;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records outgoing click actions so the composer's server protocol can be learned from real clicks. */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientCommonPacketListenerImplMixin {

	@Inject(method = "send", at = @At("HEAD"))
	private void orqol$logSend(Packet<?> packet, CallbackInfo ci) {
		if (com.orqol.BuildInfo.release()) {
			return;
		}
		MusicProbe.onSend(packet);
	}
}
