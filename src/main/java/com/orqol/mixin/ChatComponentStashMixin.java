package com.orqol.mixin;

import com.orqol.stash.ChatFeatures;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Chat hooks for the pure-client OR Stash ports. */
@Mixin(ChatComponent.class)
public abstract class ChatComponentStashMixin {
	private static final String ADD_MESSAGE =
		"addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;"
			+ "Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;"
			+ "Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V";

	@ModifyVariable(method = ADD_MESSAGE, at = @At("HEAD"), argsOnly = true, require = 0)
	private GuiMessageTag orqol$hideIndicator(GuiMessageTag tag) {
		return ChatFeatures.removeIndicator(tag);
	}

	@Inject(method = ADD_MESSAGE, at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$onMessage(Component message, MessageSignature signature, GuiMessageSource source,
			GuiMessageTag tag, CallbackInfo ci) {
		if (ChatFeatures.shouldHideRealmTeleport(message)) {
			ci.cancel();
			return;
		}
		// Local [译] lines are client-generated copies of the same chat message; they must not
		// ring the party sound a second time.
		if (source != GuiMessageSource.SYSTEM_CLIENT) {
			ChatFeatures.onMessage(message);
		}
	}
}
