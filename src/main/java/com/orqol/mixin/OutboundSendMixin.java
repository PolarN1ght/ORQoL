package com.orqol.mixin;

import com.orqol.lang.ChatAi;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 出站翻译的兜底接缝：在真正发包前拦下含中文的聊天内容，翻成英文再发。
 *
 * <p>放在 {@code ClientPacketListener#sendChat} 而不是 {@code ChatScreen#keyPressed}：
 * 后者在不同版本里可能改名/改签名，一旦注入不上就完全没有效果；发包口是最稳的位置。
 *
 * <p>与「私聊固定」的配合：固定私聊时不在这里改写原文，而是在翻译完成后再补
 * {@code /msg 名字} 前缀，保证翻译与预览面板都能正常工作。
 */
@Mixin(ClientPacketListener.class)
public abstract class OutboundSendMixin {
	private static final ThreadLocal<Boolean> SENDING = ThreadLocal.withInitial(() -> Boolean.FALSE);

	@Inject(method = "sendChat", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$sendChat(String message, CallbackInfo ci) {
		if (Boolean.TRUE.equals(SENDING.get())) {
			return;
		}
		if (message == null || message.isBlank()) {
			return;
		}
		// FF14 式固定频道：切换指令拦截 + 私聊指令记录。与翻译开关无关。
		String channelHandled = com.orqol.chat.ChatChannels.intercept(message);
		if (channelHandled == null) {
			ci.cancel();
			return;
		}
		if (!channelHandled.equals(message)) {
			ci.cancel();
			send((ClientPacketListener) (Object) this, channelHandled);
			return;
		}

		// 固定私聊：普通发言在发包前补 /msg 前缀（翻译只作用于正文，前缀在后补）
		boolean dm = com.orqol.chat.ChatChannels.enabled()
			&& com.orqol.chat.ChatChannels.hasDmTarget() && !message.startsWith("/");
		com.orqol.config.OrqolConfig config = com.orqol.config.OrqolConfig.get();
		boolean translate = config != null && config.langEnabled && config.chatAiEnabled
			&& containsCjk(message) && ChatAi.canOutbound();
		if (!translate) {
			if (dm) {
				ci.cancel();
				send((ClientPacketListener) (Object) this, com.orqol.chat.ChatChannels.dmPrefix() + message);
			}
			return;
		}
		ci.cancel();
		org.slf4j.LoggerFactory.getLogger("ORQoL/Outbound").info("[出站] sendChat 拦截：{}", message);
		ClientPacketListener self = (ClientPacketListener) (Object) this;
		ChatAi.outbound(message, english -> {
			// 发包前最后一道口语化收尾：小写开头、去句号/感叹号（问号保留）、去多余空白。
			String outgoing = com.orqol.lang.OutboundStyle.casualize(
				english == null || english.isBlank() ? message : english);
			// 固定私聊：译文出来后补前缀；显式命令（/msg …）由 ChatAi 保留前缀，不再重复补。
			String finalMessage = dm ? com.orqol.chat.ChatChannels.dmPrefix() + outgoing : outgoing;
			org.slf4j.LoggerFactory.getLogger("ORQoL/Outbound").info("[出站] 实际发送：{}", finalMessage);
			send(self, finalMessage);
		});
	}

	/**
	 * 指令入口：聊天框里以 "/" 开头的输入走 sendCommand，不经过 sendChat。
	 * 这里补同一套处理，保证 "/msg 名字"（不带文本）被拦住并进入私聊固定。
	 */
	@Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$sendCommand(String command, CallbackInfo ci) {
		if (Boolean.TRUE.equals(SENDING.get())) {
			return;
		}
		if (command == null || command.isBlank()) {
			return;
		}
		String original = "/" + command;
		String handled = com.orqol.chat.ChatChannels.intercept(original);
		if (handled == null) {
			ci.cancel();
			return;
		}
		if (!handled.equals(original)) {
			ci.cancel();
			send((ClientPacketListener) (Object) this, handled.startsWith("/") ? handled : "/" + handled);
		}
	}

	private static void send(ClientPacketListener self, String text) {
		SENDING.set(Boolean.TRUE);
		try {
			if (text.startsWith("/")) {
				self.sendCommand(text.substring(1));
			} else {
				self.sendChat(text);
			}
		} finally {
			SENDING.set(Boolean.FALSE);
		}
	}

	private static boolean containsCjk(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '\u4E00' && c <= '\u9FFF') {
				return true;
			}
		}
		return false;
	}
}
