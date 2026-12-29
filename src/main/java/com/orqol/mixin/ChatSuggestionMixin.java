package com.orqol.mixin;

import com.orqol.blocks.OrqolGate;
import com.orqol.chat.ChatCompletion;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;

/**
 * 补全增强：输入 {@code @} 只提示玩家、输入 {@code :} 只提示表情；没打冒号时不混入表情。
 *
 * <p>OR 把表情和玩家名混在同一个补全列表里，不区分前缀时会一直弹一堆表情。
 */
@Mixin(ClientSuggestionProvider.class)
public abstract class ChatSuggestionMixin {
	@Inject(method = "getOnlinePlayerNames", at = @At("RETURN"), cancellable = true)
	private void orqol$filterNames(CallbackInfoReturnable<Collection<String>> cir) {
		if (OrqolConfig.get().autoCompletion && OrqolGate.isOriginRealms()) {
			cir.setReturnValue(orqol$completion().onlineNames(cir.getReturnValue()));
		}
	}

	@Inject(method = "getCustomTabSuggestions", at = @At("RETURN"), cancellable = true)
	private void orqol$filterChat(CallbackInfoReturnable<Collection<String>> cir) {
		if (OrqolConfig.get().autoCompletion && OrqolGate.isOriginRealms()) {
			cir.setReturnValue(orqol$completion().chatSuggestions(cir.getReturnValue()));
		}
	}

	@Unique
	private static ChatCompletion orqol$completion() {
		var gui = Minecraft.getInstance().gui;
		if (gui != null && gui.screen() instanceof ChatScreen chat) {
			EditBox input = ((ChatScreenAccessor) chat).orqol$input();
			if (input != null) {
				return ChatCompletion.at(input.getValue(), input.getCursorPosition());
			}
		}
		return ChatCompletion.PLAIN;
	}
}
