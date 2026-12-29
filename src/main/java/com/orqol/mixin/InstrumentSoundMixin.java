package com.orqol.mixin;

import com.orqol.audio.InstrumentPlayback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class InstrumentSoundMixin {
	@Inject(method = "handleSoundEvent", at = @At("HEAD"), cancellable = true)
	private void orqol$instrumentAt(ClientboundSoundPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()
				&& InstrumentPlayback.enqueue((ClientPacketListener) (Object) this, packet)) ci.cancel();
	}

	@Inject(method = "handleSoundEntityEvent", at = @At("HEAD"), cancellable = true)
	private void orqol$instrumentOn(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()
				&& InstrumentPlayback.enqueue((ClientPacketListener) (Object) this, packet)) ci.cancel();
	}

	@Inject(method = "handleStopSoundEvent", at = @At("HEAD"))
	private void orqol$stopInstrument(ClientboundStopSoundPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()) {
			InstrumentPlayback.stop((ClientPacketListener) (Object) this, packet);
		}
	}
}
