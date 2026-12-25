package com.orqol.mixin;

import com.orqol.stash.DiscordRichPresence;
import net.minecraft.network.chat.Component;
import net.minecraft.world.BossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Captures the server's realm Boss-bar title for the optional Discord Rich Presence. */
@Mixin(BossEvent.class)
public abstract class BossEventStashMixin {
	@Inject(method = "setName", at = @At("HEAD"), require = 0)
	private void orqol$discordRealmName(Component name, CallbackInfo ci) {
		com.orqol.client.JackoTrades.onClock(name);
		DiscordRichPresence.onBossBarName(name);
	}
}
