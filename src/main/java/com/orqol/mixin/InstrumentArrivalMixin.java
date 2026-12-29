package com.orqol.mixin;

import com.orqol.audio.InstrumentPlayback;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Record arrival before a slow frame can collapse distinct network reads. */
@Mixin(Connection.class)
public abstract class InstrumentArrivalMixin {
	@Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
		at = @At("HEAD"))
	private void orqol$instrumentArrival(ChannelHandlerContext ctx, Packet<?> packet, CallbackInfo ci) {
		InstrumentPlayback.observe((Connection) (Object) this, packet);
	}
}
