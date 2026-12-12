package com.orqol.mixin;

import com.orqol.client.PlayerFilter;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.gui.screens.social.SocialInteractionsPlayerList;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** 社交界面过滤（一）：历史玩家列表只留真人。 */
@Mixin(SocialInteractionsPlayerList.class)
public abstract class SocialPlayerListMixin {
	@Redirect(require = 0, method = "addSeenPlayers", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;getSeenPlayers()Ljava/util/Map;"))
	private Map<UUID, PlayerInfo> orqol$filterSeenPlayers(ClientPacketListener listener) {
		Map<UUID, PlayerInfo> seen = listener.getSeenPlayers();
		if (!OrqolConfig.get().socialMenuFilter || !com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return seen;
		}
		return seen.entrySet().stream()
			.filter(entry -> PlayerFilter.isRealPlayer(entry.getValue()))
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}
}
