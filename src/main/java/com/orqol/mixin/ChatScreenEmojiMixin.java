package com.orqol.mixin;

import com.orqol.chat.ChatOrbLayout;
import com.orqol.chat.ChatOrbRenderer;
import com.orqol.chat.OrbChatState;
import com.orqol.chat.OrbEmojiCatalog;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.MouseButtons;
import com.orqol.stash.StashGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ORB 聊天栏的快捷设家 + 表情选择器（Origin Realms Beyond 的 FancyMenu chat_screen 布局）。
 *
 * <p>所有几何/文本见 {@link ChatOrbLayout}（由 26.3 参考客户端实测校准），素材是 ORB 原图；
 * Faces / Symbols 两个页签用 FancyMenu custom_button 在没有自定义背景时用的原版按钮贴图。
 * 旧的 OR+ / OR Stash 表情面板（「表情」文字按钮、搜索框、8×6 滚动网格）已整体删掉。
 *
 * <p>ORB 的 emoji_picker 是 FancyMenu 的 user_variables，跨 ChatScreen 不重置；8.9.7 起按用户要求
 * 在离开 ChatScreen（{@code removed()}）时自动把面板收起来。页签（{@code emoji}）继续保留上次选择。
 */
@Mixin(ChatScreen.class)
public abstract class ChatScreenEmojiMixin {
	@Shadow
	protected EditBox input;

	@Inject(method = "init", at = @At("TAIL"), require = 0)
	private void orqol$initOrbChat(CallbackInfo ci) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null) {
			return;
		}
		// 开关关掉/不在 OR 时把状态收干净；正常离开 ChatScreen 时 removed() 已经收起来。
		if (!StashGate.active(config.emojiPicker)) {
			OrbChatState.setPickerOpen(false);
		} else {
			OrbEmojiCatalog.ensureLoaded();
		}
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$orbChatMouseClicked(MouseButtonEvent event, boolean doubleClick,
			CallbackInfoReturnable<Boolean> cir) {
		if (event == null) {
			return;
		}
		OrqolConfig config = OrqolConfig.get();
		ChatOrbLayout.Geometry geo = orqol$orbGeometry();
		if (config == null || geo == null) {
			return;
		}
		double mx = event.x();
		double my = event.y();
		boolean homeOn = StashGate.active(config.quickSethome);
		boolean emojiOn = StashGate.active(config.emojiPicker);

		if (homeOn && geo.hit(geo.setHome(), mx, my)) {
			if (MouseButtons.isLeft(event.button())) {
				orqol$sendCommand(event.hasShiftDown()
					? ChatOrbLayout.delHomeCommand(config.quickHomeName, config.quickHomeNumber)
					: ChatOrbLayout.setHomeCommand(config.quickHomeName, config.quickHomeNumber));
				orqol$clickSound();
			} else if (MouseButtons.isRight(event.button())) {
				orqol$sendCommand(ChatOrbLayout.HOMES_COMMAND);
				orqol$clickSound();
			}
			cir.setReturnValue(true);
			return;
		}

		if (emojiOn && geo.hit(geo.emojiButton(), mx, my)) {
			if (MouseButtons.isLeft(event.button())) {
				OrbChatState.togglePicker();
				orqol$clickSound();
			}
			cir.setReturnValue(true);
			return;
		}

		if (!emojiOn || !OrbChatState.isPickerOpen()) {
			return;
		}
		boolean left = MouseButtons.isLeft(event.button());
		if (left && geo.hit(geo.facesTab(), mx, my)) {
			OrbChatState.setTab(OrbEmojiCatalog.Tab.FACES);
			orqol$clickSound();
			cir.setReturnValue(true);
			return;
		}
		if (left && geo.hit(geo.symbolsTab(), mx, my)) {
			OrbChatState.setTab(OrbEmojiCatalog.Tab.SYMBOLS);
			orqol$clickSound();
			cir.setReturnValue(true);
			return;
		}
		if (geo.hit(geo.text(), mx, my) || geo.hit(geo.panel(), mx, my)) {
			if (left) {
				Minecraft minecraft = Minecraft.getInstance();
				OrbEmojiCatalog.Entry entry = OrbEmojiCatalog.entryAt(OrbChatState.tab(),
					geo.text().x(), geo.text().y(), geo.designX(mx), geo.designY(my),
					e -> minecraft.font.width(e.glyph()));
				if (entry != null) {
					orqol$insertEmoji(entry);
					orqol$clickSound();
				}
			}
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$orbChatScroll(double mouseX, double mouseY, double horizontalAmount,
			double verticalAmount, CallbackInfoReturnable<Boolean> cir) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !StashGate.active(config.quickSethome)) {
			return;
		}
		ChatOrbLayout.Geometry geo = orqol$orbGeometry();
		if (geo == null || !geo.hit(geo.setHome(), mouseX, mouseY)) {
			return;
		}
		int next = ChatOrbLayout.scrollHomeNumber(config.quickHomeNumber, verticalAmount);
		if (next != config.quickHomeNumber) {
			config.quickHomeNumber = next;
			config.save();
		}
		cir.setReturnValue(true);
	}

	/**
	 * 8.9.7：关聊天栏时把表情面板收起来（用户要求；ORB 的 user_variables 本会留着）。
	 * 任何离开 ChatScreen 的路径（ESC / 回车发送 / setScreen）都会走 removed()。
	 */
	@Inject(method = "removed", at = @At("TAIL"), require = 0)
	private void orqol$closeOrbPickerOnRemoved(CallbackInfo ci) {
		OrbChatState.setPickerOpen(false);
	}

	@Inject(method = "extractRenderState", at = @At("TAIL"), require = 0)
	private void orqol$renderOrbChat(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick, CallbackInfo ci) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null) {
			return;
		}
		boolean homeOn = StashGate.active(config.quickSethome);
		boolean emojiOn = StashGate.active(config.emojiPicker);
		if (!homeOn && !emojiOn) {
			return;
		}
		ChatOrbLayout.Geometry geo = orqol$orbGeometry();
		Minecraft minecraft = Minecraft.getInstance();
		if (geo == null || minecraft == null || minecraft.font == null) {
			return;
		}
		ChatOrbRenderer.render(graphics, minecraft.font, geo, mouseX, mouseY, homeOn, emojiOn,
			ChatOrbLayout.homeLabel(config.quickHomeName, config.quickHomeNumber));
	}

	@Unique
	private ChatOrbLayout.Geometry orqol$orbGeometry() {
		ChatScreen self = (ChatScreen) (Object) this;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.options == null) {
			return null;
		}
		return ChatOrbLayout.compute(self.width, self.height, minecraft.options.chatWidth().get());
	}

	@Unique
	private void orqol$sendCommand(String command) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null && minecraft.player != null && minecraft.player.connection != null) {
			minecraft.player.connection.sendCommand(command);
		}
	}

	@Unique
	private void orqol$insertEmoji(OrbEmojiCatalog.Entry entry) {
		if (this.input == null || entry == null) {
			return;
		}
		// ORB 的 paste_to_chat → EditBox.insertText(token)：光标处插入，不自动加空格。
		this.input.insertText(entry.token());
	}

	@Unique
	private static void orqol$clickSound() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null) {
			minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
		}
	}
}
