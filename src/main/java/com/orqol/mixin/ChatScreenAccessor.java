package com.orqol.mixin;

import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 读取聊天输入框及当前聊天交互模式。 */
@Mixin(ChatScreen.class)
public interface ChatScreenAccessor {
	@Accessor("input")
	EditBox orqol$input();

	@Accessor("displayMode")
	ChatComponent.DisplayMode orqol$displayMode();
}
