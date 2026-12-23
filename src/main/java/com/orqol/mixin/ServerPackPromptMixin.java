package com.orqol.mixin;

import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 进入 Origin Realms 时跳过“是否使用服务器材质包”的询问。
 *
 * <p>26.3 的服务器资源包提示由 {@code ServerData.ServerPackStatus} 控制：默认是
 * {@code PROMPT}，连接成功解析配置阶段收到资源包时会弹出 {@code PackConfirmScreen}；用户以前
 * 选择“是/否”后，状态才会被写成 {@code ENABLED}/{@code DISABLED}。OR+ 两套实例没有改动
 * {@code servers.dat}，所以每次进服都会重新询问。这里在 {@link ConnectScreen#startConnecting}
 * 真正创建连接之前，把 Origin Realms 条目从 Prompt 改为 Enabled，让原版
 * {@code DownloadedPackSource.configureForServerControl} 走 {@code ALLOWED} 分支：仍然下载、
 * 启用服务器资源包，但不弹确认界面。用户手动选过 Disabled 的条目不会被覆盖。
 */
@Mixin(ConnectScreen.class)
public abstract class ServerPackPromptMixin {

	@Inject(method = "startConnecting", at = @At("HEAD"))
	private static void orqol$autoAcceptOriginPacks(Screen parent, Minecraft minecraft, ServerAddress hostAndPort,
			ServerData data, boolean isQuickPlay, TransferState transferState, CallbackInfo ci) {
		com.orqol.stash.ResourcePackOrder.connecting(data == null ? null : data.ip);
		OrqolConfig config = OrqolConfig.get();
		if (config == null || config.safeMode || !config.autoAcceptOriginServerPacks) {
			return;
		}
		if (data == null || data.getResourcePackStatus() != ServerData.ServerPackStatus.PROMPT
				|| !OrqolGate.isOriginRealms(data)) {
			return;
		}
		data.setResourcePackStatus(ServerData.ServerPackStatus.ENABLED);
		OrQol.LOGGER.debug("[ORQoL] 自动启用 Origin Realms 服务器资源包（跳过询问）");
	}
}
