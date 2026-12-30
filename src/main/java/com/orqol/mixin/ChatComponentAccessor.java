package com.orqol.mixin;

import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChatComponent.class)
public interface ChatComponentAccessor {
	@Accessor("trimmedMessages")
	List<GuiMessage.Line> orqol$trimmedMessages();

	@org.spongepowered.asm.mixin.gen.Invoker("addMessageToDisplayQueue")
	void orqol$displayMessage(GuiMessage message);

	@org.spongepowered.asm.mixin.gen.Invoker("logChatMessage")
	void orqol$logMessage(GuiMessage message);

	@Accessor("chatScrollbarPos")
	int orqol$scrollPosition();

	@Accessor("chatScrollbarPos")
	void orqol$scrollPosition(int position);
}
