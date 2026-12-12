package com.orqol.mixin;

import com.orqol.client.PlayerFilter;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.gui.screens.social.SocialInteractionsPlayerList;
import net.minecraft.client.gui.screens.social.SocialInteractionsScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Collection;
import java.util.UUID;
import java.util.stream.Collectors;

/** 社交界面过滤（二）：在线人数、在线玩家列表与逐条添加都过滤掉假玩家。 */
@Mixin(SocialInteractionsScreen.class)
public abstract class SocialScreenMixin {
	private static boolean active() {
		return OrqolConfig.get().socialMenuFilter && com.orqol.blocks.OrqolGate.isOriginRealms();
	}

	@Redirect(require = 0, method = "updateServerLabel", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;getOnlinePlayers()Ljava/util/Collection;"))
	private Collection<PlayerInfo> orqol$filterOnlinePlayers(ClientPacketListener listener) {
		Collection<PlayerInfo> online = listener.getOnlinePlayers();
		if (!active()) {
			return online;
		}
		return online.stream().filter(PlayerFilter::isRealPlayer).collect(Collectors.toList());
	}

	@Redirect(method = "showPage", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;getOnlinePlayerIds()Ljava/util/Collection;"))
	private Collection<UUID> orqol$filterOnlineIds(ClientPacketListener listener) {
		Collection<UUID> ids = listener.getOnlinePlayerIds();
		if (!active()) {
			return ids;
		}
		return ids.stream().filter(uuid -> PlayerFilter.isRealPlayer(listener.getPlayerInfo(uuid)))
			.collect(Collectors.toList());
	}

	@Redirect(method = "onAddPlayer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/screens/social/SocialInteractionsPlayerList;addPlayer(Lnet/minecraft/client/multiplayer/PlayerInfo;Lnet/minecraft/client/gui/screens/social/SocialInteractionsScreen$Page;)V"))
	private void orqol$filterAddPlayer(SocialInteractionsPlayerList list, PlayerInfo info,
			SocialInteractionsScreen.Page page) {
		if (!active() || PlayerFilter.isRealPlayer(info)) {
			list.addPlayer(info, page);
		}
	}
}
