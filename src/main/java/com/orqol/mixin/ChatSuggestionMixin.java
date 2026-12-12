package com.orqol.mixin;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.stream.Collectors;

/**
 * 补全增强：输入 {@code @} 只提示玩家、输入 {@code :} 只提示表情；没打冒号时不混入表情。
 *
 * <p>OR 把表情和玩家名混在同一个补全列表里，不区分前缀时会一直弹一堆表情。
 */
@Mixin(ClientSuggestionProvider.class)
public abstract class ChatSuggestionMixin {
	@Inject(method = "getOnlinePlayerNames", at = @At("RETURN"), cancellable = true, require = 0)
	private void orqol$filterSuggestions(CallbackInfoReturnable<Collection<String>> cir) {
		if (!OrqolConfig.get().autoCompletion || !com.orqol.blocks.OrqolGate.isOriginRealms()) {
			return;
		}
		Collection<String> original = cir.getReturnValue();
		if (original == null) {
			return;
		}
		if (Minecraft.getInstance().gui != null
			&& Minecraft.getInstance().gui.screen() instanceof ChatScreen chat) {
			String value = ((ChatScreenAccessor) chat).orqol$input().getValue();
			if (!value.endsWith(" ")) {
				String[] parts = value.split(" ");
				String word = parts.length == 0 ? "" : parts[parts.length - 1];
				if (word.startsWith("@")) {
					cir.setReturnValue(original.stream()
						.filter(name -> !name.startsWith(":"))
						.map(name -> "@" + name)
						.collect(Collectors.toList()));
					return;
				}
				if (word.startsWith(":")) {
					cir.setReturnValue(original.stream()
						.filter(name -> name.startsWith(":"))
						.collect(Collectors.toList()));
					return;
				}
			}
		}
		cir.setReturnValue(original.stream()
			.filter(name -> !name.startsWith(":"))
			.collect(Collectors.toList()));
	}
}
