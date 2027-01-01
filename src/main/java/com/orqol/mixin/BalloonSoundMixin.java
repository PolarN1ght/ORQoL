package com.orqol.mixin;

import com.orqol.client.BalloonAlerts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe the server's sound id after vanilla handling, independent of the client's volume. */
@Mixin(ClientPacketListener.class)
public abstract class BalloonSoundMixin {
	@Inject(method = "handleSoundEvent", at = @At("TAIL"))
	private void orqol$balloonAt(ClientboundSoundPacket packet, CallbackInfo ci) {
		var id = packet.getSound().value().location();
		if (!BalloonAlerts.relevant(id)) return;
		BalloonAlerts.heard(Minecraft.getInstance(), id, new Vec3(packet.getX(), packet.getY(), packet.getZ()));
	}

	@Inject(method = "handleSoundEntityEvent", at = @At("TAIL"))
	private void orqol$balloonOn(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
		var id = packet.getSound().value().location();
		if (!BalloonAlerts.relevant(id)) return;
		var mc = Minecraft.getInstance();
		var entity = mc.level == null ? null : mc.level.getEntity(packet.getId());
		if (entity != null) BalloonAlerts.heard(mc, id, entity.position());
	}
}
