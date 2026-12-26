package com.orqol.mixin;

import com.orqol.BuildInfo;
import com.orqol.OrQol;
import com.orqol.chat.GenieAds;
import com.orqol.config.OrqolConfig;
import com.orqol.stash.StashGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Filter before chat translation, narration and chat history. */
@Mixin(ClientPacketListener.class)
public abstract class GenieAdsMixin {
	@Unique private final GenieAds orqol$genie = new GenieAds();

	@Unique
	private boolean orqol$genieEnabled() {
		return StashGate.active(OrqolConfig.get().hideGenieStoreAds);
	}

	@Inject(method = "handleSystemChat", at = @At("HEAD"), cancellable = true)
	private void orqol$genieSystem(ClientboundSystemChatPacket packet, CallbackInfo ci) {
		if (!packet.overlay()) orqol$filterGenie(packet.content(), ci);
	}

	@Inject(method = "handleDisguisedChat", at = @At("HEAD"), cancellable = true)
	private void orqol$genieDisguised(ClientboundDisguisedChatPacket packet, CallbackInfo ci) {
		orqol$filterGenie(packet.message(), ci);
	}

	@Unique
	private void orqol$filterGenie(Component message, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread() || !orqol$genieEnabled()
				|| !GenieAds.matches(message.getString())) return;
		long now = System.nanoTime() / 1_000_000L;
		if (BuildInfo.probe()) OrQol.LOGGER.info("[ORQoL] Genie 广告已屏蔽，前置提示音 {}", orqol$genie.recent(now));
		orqol$genie.ad(now);
		ci.cancel();
	}

	@Inject(method = "handleSoundEvent", at = @At("HEAD"), cancellable = true)
	private void orqol$genieSound(ClientboundSoundPacket packet, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (!mc.isSameThread() || orqol$genie.replaying() || mc.player == null
				|| mc.player.distanceToSqr(packet.getX(), packet.getY(), packet.getZ()) > 9.0) return;
		ClientPacketListener listener = (ClientPacketListener) (Object) this;
		orqol$filterCue(packet.getSound().value().location(), () -> listener.handleSoundEvent(packet), ci);
	}

	@Inject(method = "handleSoundEntityEvent", at = @At("HEAD"), cancellable = true)
	private void orqol$genieEntitySound(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (!mc.isSameThread() || orqol$genie.replaying() || mc.player == null
				|| packet.getId() != mc.player.getId()) return;
		ClientPacketListener listener = (ClientPacketListener) (Object) this;
		orqol$filterCue(packet.getSound().value().location(), () -> listener.handleSoundEntityEvent(packet), ci);
	}

	@Unique
	private void orqol$filterCue(Identifier id, Runnable play, CallbackInfo ci) {
		if (!orqol$genieEnabled()) return;
		long now = System.nanoTime() / 1_000_000L;
		boolean intercepted = id.getNamespace().equals("minecraft") && orqol$genie.intercept(now, id.getPath(), play);
		if (orqol$genie.muting(now) && BuildInfo.probe()) {
			OrQol.LOGGER.info("[ORQoL] Genie 广告后音效 {} 屏蔽={}", id, intercepted);
		}
		if (intercepted) ci.cancel();
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void orqol$flushCues(CallbackInfo ci) {
		orqol$genie.flush(orqol$genieEnabled());
	}
}
