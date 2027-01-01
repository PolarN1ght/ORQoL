package com.orqol.mixin;

import com.linguafranca.TextTranslator;
import com.orqol.lang.Lang;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.orqol.chat.ChatTranslationRows;
import net.minecraft.client.multiplayer.chat.GuiMessage;

/**
 * 头像气泡对话原位翻译；只有玩家发言与私聊进入聊天 AI。
 *
 * <p>26.3 的玩家聊天走 {@code addPlayerMessage}（这条永远是玩家发言，直接翻）；
 * 而服务器的玩家发言格式化文本、私聊、以及各种系统消息都会走
 * {@code addServerSystemMessage} / {@code addClientSystemMessage} / {@code addMessage}。
 * 后三条只在 {@link com.orqol.client.ChatOrigin#isPlayerSpeech} 判定为
 * “玩家发言或私聊”时才交给 LF 翻译，服务器公告、任务、拍卖、加入离开、命令反馈等
 * 不交给 AI。带 OR 提示图标的固定系统句式只走本地词库。
 */
@Mixin(ChatComponent.class)
public abstract class ChatTranslateMixin {
	@Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
		at = @At("HEAD"))
	private void orqol$anyMessage(Component message, net.minecraft.network.chat.MessageSignature signature,
			net.minecraft.client.multiplayer.chat.GuiMessageSource source,
			net.minecraft.client.multiplayer.chat.GuiMessageTag tag, CallbackInfo ci) {
		String raw = message.getString();
		boolean npc = Lang.isNpcDialogueBlock(raw);
		com.orqol.chat.ChatChannels.inspectFeedback(raw);
		if (!npc) com.orqol.chat.ChatChannels.observeMessage(raw, source);
		// 交互请求提醒：TP/TPA/@/交易/私聊，用原文匹配（译文可能改写措辞）。
		com.orqol.client.InteractionAlerts.inspect(message, source);
		// 拍卖成交提示音要在翻译之前用原文匹配（翻成中文后就认不出句式了）。
		com.orqol.client.AuctionPing.inspect(message);
	}

	@org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final
	private java.util.List<GuiMessage> allMessages;

	// All three entry points converge here once, after cancellation, filtering and storage.
	@Inject(method = "addMessageToQueue", at = @At("TAIL"))
	private void orqol$translateStored(GuiMessage stored, CallbackInfo ci) {
		Component message = stored.content();
		String raw = message.getString();
		if (stored.source() == net.minecraft.client.multiplayer.chat.GuiMessageSource.SYSTEM_SERVER
				&& raw.indexOf('\n') >= 0 && !Lang.isNpcDialogueBlock(raw)) {
			if (stored.signature() == null && com.orqol.blocks.OrqolGate.isOriginRealms()) {
				Lang.requestExhibitPage(message, translated -> ChatTranslationRows.replaceExhibit(
					(ChatComponentAccessor) (Object) this, allMessages, stored, translated));
			}
			if (Lang.isExhibitLayout(raw)) return;
		}
		if (!Lang.isNpcDialogueBlock(raw)
				&& (stored.source() == net.minecraft.client.multiplayer.chat.GuiMessageSource.PLAYER
				|| com.orqol.client.ChatOrigin.isPlayerSpeech(message))) {
			TextTranslator.onStoredChat((ChatComponent) (Object) this, stored);
		}
	}

	@WrapOperation(method = "addMessageToDisplayQueue",
		at = @At(value = "INVOKE", target = "Ljava/util/List;addFirst(Ljava/lang/Object;)V"))
	private void orqol$insertTranslation(java.util.List<Object> rows, Object row, Operation<Void> original) {
		int index = ChatTranslationRows.insertionIndex(((GuiMessage.Line) row).parent());
		if (index == 0) original.call(rows, row);
		else rows.add(index, row);
	}

	@Inject(method = "addMessageToDisplayQueue", at = @At("TAIL"))
	private void orqol$restoreTranslation(GuiMessage stored, CallbackInfo ci) {
		ChatTranslationRows.restore((ChatComponentAccessor) (Object) this, stored);
	}

	// Inspect the original request and auction text at HEAD, then localize the stored display.
	@org.spongepowered.asm.mixin.injection.ModifyArg(method = "addMessage",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/chat/GuiMessage;<init>(ILnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V"), index = 1)
	private Component orqol$notice(int tick, Component message, net.minecraft.network.chat.MessageSignature signature,
			net.minecraft.client.multiplayer.chat.GuiMessageSource source, net.minecraft.client.multiplayer.chat.GuiMessageTag tag) {
		return source == net.minecraft.client.multiplayer.chat.GuiMessageSource.SYSTEM_SERVER
			&& com.orqol.blocks.OrqolGate.isOriginRealms() ? Lang.translateServerNotice(message) : message;
	}

	@ModifyVariable(method = "addPlayerMessage", at = @At("HEAD"), argsOnly = true)
	private Component orqol$playerMessage(Component message) {
		String raw = message.getString();
		if (Lang.isNpcDialogueBlock(raw)) {
			com.orqol.client.JackoTrades.onDialogue(raw);
			return Lang.translateNpcChat(message);
		}
		com.orqol.chat.ChatChannels.inspectFeedback(raw);
		return message;
	}

	@ModifyVariable(method = "addServerSystemMessage", at = @At("HEAD"), argsOnly = true)
	private Component orqol$serverSystem(Component message) {
		String raw = message.getString();
		if (Lang.isNpcDialogueBlock(raw)) {
			com.orqol.client.JackoTrades.onDialogue(raw);
			return Lang.translateNpcChat(message);
		}
		com.orqol.chat.ChatChannels.inspectFeedback(raw);
		return message;
	}

	@ModifyVariable(method = "addClientSystemMessage", at = @At("HEAD"), argsOnly = true)
	private Component orqol$clientSystem(Component message) {
		if (Lang.isNpcDialogueBlock(message.getString())) {
			return Lang.translateNpcChat(message);
		}
		com.orqol.chat.ChatChannels.inspectFeedback(message.getString());
		return message;
	}
}
