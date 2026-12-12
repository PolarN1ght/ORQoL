package com.orqol.mixin;

import com.linguafranca.TextTranslator;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 入站聊天翻译：**只翻玩家发言与私聊**（其余一律原样）。
 *
 * <p>26.3 的玩家聊天走 {@code addPlayerMessage}（这条永远是玩家发言，直接翻）；
 * 而服务器的玩家发言格式化文本、私聊、以及各种系统消息都会走
 * {@code addServerSystemMessage} / {@code addClientSystemMessage} / {@code addMessage}。
 * 后三条只在 {@link com.orqol.client.ChatOrigin#isPlayerSpeech} 判定为
 * “玩家发言或私聊”时才交给 LF 翻译，服务器公告、任务、拍卖、加入离开、命令反馈等
 * 一律不翻。
 */
@Mixin(ChatComponent.class)
public abstract class ChatTranslateMixin {
	@Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
		at = @At("HEAD"))
	private void orqol$anyMessage(Component message, net.minecraft.network.chat.MessageSignature signature,
			net.minecraft.client.multiplayer.chat.GuiMessageSource source,
			net.minecraft.client.multiplayer.chat.GuiMessageTag tag, CallbackInfo ci) {
		TextTranslator.setChat((ChatComponent) (Object) this);
		com.orqol.chat.ChatChannels.inspectFeedback(message.getString());
		// 交互请求提醒：TP/TPA/@/交易/私聊，用原文匹配（译文可能改写措辞）。
		com.orqol.client.InteractionAlerts.inspect(message);
		// 拍卖成交提示音要在翻译之前用原文匹配（翻成中文后就认不出句式了）。
		com.orqol.client.AuctionPing.inspect(message);
		if (com.orqol.client.ChatOrigin.isPlayerSpeech(message)) {
			TextTranslator.onChat((ChatComponent) (Object) this, message);
		}
	}

	@ModifyVariable(method = "addPlayerMessage", at = @At("HEAD"), argsOnly = true)
	private Component orqol$playerMessage(Component message) {
		TextTranslator.setChat((ChatComponent) (Object) this);
		com.orqol.chat.ChatChannels.inspectFeedback(message.getString());
		// 这条入口本身就是玩家发言，无需再判定。
		TextTranslator.onChat((ChatComponent) (Object) this, message);
		return message;
	}

	@ModifyVariable(method = "addServerSystemMessage", at = @At("HEAD"), argsOnly = true)
	private Component orqol$serverSystem(Component message) {
		TextTranslator.setChat((ChatComponent) (Object) this);
		com.orqol.chat.ChatChannels.inspectFeedback(message.getString());
		if (com.orqol.client.ChatOrigin.isPlayerSpeech(message)) {
			TextTranslator.onChat((ChatComponent) (Object) this, message);
		}
		return message;
	}

	@ModifyVariable(method = "addClientSystemMessage", at = @At("HEAD"), argsOnly = true)
	private Component orqol$clientSystem(Component message) {
		TextTranslator.setChat((ChatComponent) (Object) this);
		com.orqol.chat.ChatChannels.inspectFeedback(message.getString());
		if (com.orqol.client.ChatOrigin.isPlayerSpeech(message)) {
			TextTranslator.onChat((ChatComponent) (Object) this, message);
		}
		return message;
	}
}
