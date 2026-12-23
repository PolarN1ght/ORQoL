package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** OR 的 hide_disconnect.png 依赖英文宽度。仅替换重新配置页的按钮标题。 */
@Mixin(ServerReconfigScreen.class)
public abstract class ServerReconfigScreenMixin {
	@ModifyArg(method = "init", index = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/components/Button;builder(Lnet/minecraft/network/chat/Component;Lnet/minecraft/client/gui/components/Button$OnPress;)Lnet/minecraft/client/gui/components/Button$Builder;"))
	private Component orqol$plainDisconnect(Component label) {
		// 重配期间可能已经清空连接信息，直接识别 OR 原文和译文共有的遮罩及偏移符。
		if (!label.getString().contains("\ueff7\uefe2\uefe1\uefe0\ue400\ueff4\ueff3\ueff2\ueff1")) {
			return label;
		}
		var config = OrqolConfig.get();
		if (config.safeMode) return label;
		boolean chinese = config.langEnabled || Minecraft.getInstance().getLanguageManager().getSelected().startsWith("zh_");
		return Component.literal(chinese ? "断开连接" : "Disconnect");
	}
}
