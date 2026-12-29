package com.orqol.mixin;

import com.orqol.chat.ChatChannels;
import com.orqol.chat.ChatClickProbe;
import com.orqol.chat.OutboundPreview;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.MouseButtons;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 出站预翻译的「候选面板」：聊天框输入中文后自动向 AI 要英文候选，
 * 用与世界紫色面板一致的美术风格画在输入框上方；TAB 采用（见 ScreenKeyMixin）。
 */
@Mixin(ChatScreen.class)
public abstract class ChatScreenOutboundMixin {
	@Shadow
	protected EditBox input;
	@Shadow
	private ChatComponent.DisplayMode displayMode;

	/** 频道牌占位：把输入框右移，牌子放在原输入框左端，不遮挡输入与聊天。 */
	@Inject(method = "init", at = @At("TAIL"), require = 0)
	private void orqol$layoutInput(CallbackInfo ci) {
		if (input == null || !ChatChannels.enabled()) {
			return;
		}
		orqol$badgeLeft = input.getX();
		input.setX(input.getX() + 18);
		input.setWidth(Math.max(40, input.getWidth() - 18));
	}

	@Inject(method = "removed", at = @At("TAIL"))
	private void orqol$closeChannelMenu(CallbackInfo ci) {
		ChatChannels.closeMenu();
	}

	private int orqol$badgeLeft = -1;

	/** 聊天频道固定：输入框左侧频道牌（全/区/队/私），点击循环切换。 */
	@Inject(method = "extractRenderState", at = @At("TAIL"), require = 0)
	private void orqol$channelBadge(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
			CallbackInfo ci) {
		if (input == null || !ChatChannels.enabled()) {
			return;
		}
		try {
			Minecraft client = Minecraft.getInstance();
			if (client == null || client.font == null) {
				return;
			}
			String text = ChatChannels.badge();
			Font font = client.font;
			int w = font.width(text) + 8;
			int h = 12;
			int x = (orqol$badgeLeft >= 0 ? orqol$badgeLeft : input.getX()) - 2;
			int y = input.getY() + (input.getHeight() - h) / 2 - 2;
			if (x < 1) {
				x = 1;
			}
			ChatChannels.setBadgeBounds(x, y, w, h);
			graphics.fill(x, y, x + w, y + h, 0xCC100010);
			graphics.fill(x, y, x + w, y + 1, 0xFF2E0057);
			graphics.fill(x, y + h - 1, x + w, y + h, 0xFF2E0057);
			graphics.fill(x, y, x + 1, y + h, 0xFF2E0057);
			graphics.fill(x + w - 1, y, x + w, y + h, 0xFF2E0057);
			graphics.text(font, text, x + 4, y + 2, 0xFFFFFFFF, false);
			if (ChatChannels.isDmMenuOpen()) {
				drawDmMenu(graphics, font, mouseX, mouseY, x, y);
			}
			if (ChatChannels.isMenuOpen()) {
				drawChannelMenu(graphics, font, mouseX, mouseY, x, y);
			}
		} catch (Throwable ignored) {
		}
	}


	/** 点击候选面板即采用（输入法激活时 TAB 可能被 IME 吞掉，给一个鼠标备用通道）。 */
	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$click(net.minecraft.client.input.MouseButtonEvent event,
			boolean doubled, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		if (event == null) {
			return;
		}
		if (ChatChannels.handleClick(event.x(), event.y())) {
			cir.setReturnValue(true);
			return;
		}
		if (OutboundPreview.hitPanel(event.x(), event.y()) && OutboundPreview.adopt((ChatScreen) (Object) this)) {
			org.slf4j.LoggerFactory.getLogger("ORQoL/Outbound").info("[出站] 点击候选面板已采用译文");
			cir.setReturnValue(true);
		}
	}

	/** 频道菜单、表情和命令补全已优先处理。仅接管右键命中玩家名的事件。 */
	@Inject(method = "mouseClicked", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"),
		cancellable = true)
	private void orqol$fixDm(net.minecraft.client.input.MouseButtonEvent event, boolean doubled,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		if (!MouseButtons.isRight(event.button()) || !ChatChannels.enabled()
				|| OutboundPreview.hitPanel(event.x(), event.y())) return;
		String name = ChatClickProbe.nameAt(Minecraft.getInstance(), displayMode, event.x(), event.y());
		if (name != null) {
			ChatChannels.openDm(name);
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$dmScroll(double mx, double my, double horizontal, double vertical,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		if (ChatChannels.scrollDmMenu(mx, my, vertical)) {
			cir.setReturnValue(true);
		}
	}

	private void drawDmMenu(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, int badgeX, int badgeY) {
		var names = ChatChannels.dmMenu();
		String empty = "（未识别到玩家名）";
		int rowH = ChatChannels.MENU_ROW_H;
		int visible = Math.clamp(names.size(), 1, ChatChannels.DM_VISIBLE_ROWS);
		int w = names.isEmpty() ? font.width(empty) + 18 : font.width("私聊") + 24;
		for (var candidate : names) {
			w = Math.max(w, font.width(candidate.name()) + 18);
		}
		w = Math.min(w, 150);
		int h = rowH * visible + 2;
		int chW = 0;
		for (String r : ChatChannels.menuRows()) {
			chW = Math.max(chW, font.width(r));
		}
		chW += 14;
		int x = badgeX + chW + 2;
		int y = badgeY - h - 2;
		if (y < 2) {
			y = 2;
		}
		if (x + w > g.guiWidth() - 2) {
			x = g.guiWidth() - 2 - w;
		}
		if (x < 2) {
			x = 2;
		}
		g.fill(x, y, x + w, y + h, 0xF0100010);
		g.fill(x, y, x + w, y + 1, 0xFF2E0057);
		g.fill(x, y + h - 1, x + w, y + h, 0xFF2E0057);
		g.fill(x, y, x + 1, y + h, 0xFF2E0057);
		g.fill(x + w - 1, y, x + w, y + h, 0xFF2E0057);
		int scroll = ChatChannels.dmScroll();
		ChatChannels.setDmMenuBounds(x, y + 1, w, rowH * visible);
		if (names.isEmpty()) {
			g.text(font, empty, x + 6, y + 4, 0xFFAAAAAA, false);
			return;
		}
		int hovered = -1;
		if (mouseX >= x && mouseX < x + w && mouseY >= y + 1 && mouseY < y + h - 1) {
			hovered = (mouseY - y - 1) / rowH;
		}
		for (int i = 0; i < visible; i++) {
			int idx = scroll + i;
			if (idx >= names.size()) {
				break;
			}
			int ry = y + 1 + i * rowH;
			if (i == hovered) {
				g.fill(x + 1, ry, x + w - 1, ry + rowH, 0x66FFFFFF);
			}
			var candidate = names.get(idx);
			g.text(font, candidate.name(), x + 6, ry + 3, candidate.gold() ? 0xFFFFAA00 : 0xFFFFFFFF, false);
		}
		if (names.size() > visible) {
			int trackTop = y + 2;
			int trackBottom = y + h - 2;
			g.fill(x + w - 2, trackTop, x + w - 1, trackBottom, 0x66FFFFFF);
			int trackH = trackBottom - trackTop;
			int thumbH = Math.max(4, trackH * visible / names.size());
			int maxScroll = names.size() - visible;
			int thumbY = trackTop + (trackH - thumbH) * scroll / Math.max(1, maxScroll);
			g.fill(x + w - 2, thumbY, x + w - 1, thumbY + thumbH, 0xFFFFD24A);
		}
	}
	private void drawChannelMenu(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, int badgeX, int badgeY) {
		String[] rows = ChatChannels.menuRows();
		int rowH = ChatChannels.MENU_ROW_H;
		int w = 0;
		for (String r : rows) {
			w = Math.max(w, font.width(r));
		}
		w += 14;
		int h = rowH * rows.length + 2;
		int x = badgeX;
		int y = badgeY - h - 2;
		if (y < 2) {
			y = badgeY + 14;
		}
		if (x + w > g.guiWidth() - 2) {
			x = g.guiWidth() - 2 - w;
		}
		if (x < 2) {
			x = 2;
		}
		g.fill(x, y, x + w, y + h, 0xF0100010);
		g.fill(x, y, x + w, y + 1, 0xFF2E0057);
		g.fill(x, y + h - 1, x + w, y + h, 0xFF2E0057);
		g.fill(x, y, x + 1, y + h, 0xFF2E0057);
		g.fill(x + w - 1, y, x + w, y + h, 0xFF2E0057);
		int hovered = -1;
		if (mouseX >= x && mouseX < x + w && mouseY >= y + 1 && mouseY < y + h - 1) {
			hovered = (mouseY - y - 1) / rowH;
		}
		for (int i = 0; i < rows.length; i++) {
			int ry = y + 1 + i * rowH;
			if (i == hovered) {
				g.fill(x + 1, ry, x + w - 1, ry + rowH, 0x66FFFFFF);
			}
			int color = i < 3 && rows[i].equals(ChatChannels.badge()) ? 0xFFFFD24A : 0xFFFFFFFF;
			g.text(font, rows[i], x + 7, ry + 3, color, false);
		}
		ChatChannels.setMenuBounds(x, y + 1, w, rowH * rows.length);
	}
	/** TAB 采用候选：直接挂在 ChatScreen 自己的 keyPressed 上（父类 Screen 的那条会被子类提前吞掉）。 */
	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$tab(net.minecraft.client.input.KeyEvent event,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		if (event == null || event.key() != 258) {
			return;
		}
		org.slf4j.LoggerFactory.getLogger("ORQoL/Outbound").info(
			"[出站] ChatScreen TAB 命中，input=\"{}\" hasPreview={}",
			input == null ? "<null>" : input.getValue(), OutboundPreview.hasPreview());
		if (OutboundPreview.adopt((ChatScreen) (Object) this)) {
			org.slf4j.LoggerFactory.getLogger("ORQoL/Outbound").info("[出站] TAB 已采用译文");
			cir.setReturnValue(true);
		} else {
			org.slf4j.LoggerFactory.getLogger("ORQoL/Outbound").info("[出站] TAB 采用失败（无候选或输入已变）");
		}
	}
	@Inject(method = "extractRenderState", at = @At("TAIL"), require = 0)
	private void orqol$preview(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
			CallbackInfo ci) {
		OrqolConfig config = OrqolConfig.get();
		if (config == null || !config.translationEnabled() || input == null) {
			return;
		}
		try {
			OutboundPreview.tick((ChatScreen) (Object) this, input.getValue());
			Minecraft client = Minecraft.getInstance();
			if (client == null || client.font == null) {
				return;
			}
			String value = input.getValue();
			String english = OutboundPreview.displayFor(value);
			boolean busy = OutboundPreview.busy();
			if (english == null && !busy) {
				return;
			}
			drawPanel(graphics, client.font, english, busy);
		} catch (Throwable ignored) {
			// 绘制失败不影响游戏
		}
	}

	private void drawPanel(GuiGraphicsExtractor g, Font font, String english, boolean busy) {
		String body = busy ? "正在翻译…" : "→ " + english;
		int maxWidth = Math.max(160, g.guiWidth() - 40);
		List<String> lines = wrap(font, body, maxWidth - 10);
		int lineHeight = 10;
		int padX = 6;
		int padY = 5;
		int width = 0;
		for (String line : lines) {
			width = Math.max(width, font.width(line));
		}
		width += padX * 2;
		String hint = "鼠标点击面板采用 · 回车直接发送";
		width = Math.max(width, font.width(hint) + padX * 2);
		width = Math.min(width, maxWidth);
		int height = padY * 2 + lines.size() * lineHeight + 12;

		int x = input.getX() - 2;
		int bottom = input.getY() - 4;
		if (ChatChannels.isMenuOpen() && ChatChannels.menuTop() > 0) {
			bottom = Math.min(bottom, ChatChannels.menuTop() - 4);
		}
		int y = bottom - height;
		if (x + width > g.guiWidth() - 4) {
			x = g.guiWidth() - 4 - width;
		}
		if (x < 4) {
			x = 4;
		}

		// 与 BlockTooltipOverlay 一致的紫框 + 深底
		g.fill(x, y, x + width, y + height, 0xF0100010);
		g.fill(x, y, x + width, y + 1, 0xFF2E0057);
		g.fill(x, y + height - 1, x + width, y + height, 0xFF2E0057);
		g.fill(x, y, x + 1, y + height, 0xFF2E0057);
		g.fill(x + width - 1, y, x + width, y + height, 0xFF2E0057);

		int textY = y + padY;
		for (String line : lines) {
			g.text(font, line, x + padX, textY, 0xFFFFFFFF, false);
			textY += lineHeight;
		}
		g.text(font, hint, x + padX, y + height - padY - 9, 0xFFAAAAAA, false);
		OutboundPreview.setPanelBounds(x, y, width, height);
	}

	private static List<String> wrap(Font font, String text, int maxWidth) {
		List<String> lines = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		for (String word : text.split(" ")) {
			String candidate = current.length() == 0 ? word : current + " " + word;
			if (font.width(candidate) > maxWidth && current.length() > 0) {
				lines.add(current.toString());
				current = new StringBuilder(word);
			} else {
				current = new StringBuilder(candidate);
			}
		}
		if (current.length() > 0) {
			lines.add(current.toString());
		}
		if (lines.isEmpty()) {
			lines.add(text);
		}
		return lines;
	}
}
