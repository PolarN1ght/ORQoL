package com.orqol.mixin;

import com.orqol.chat.ChatChannels;
import com.orqol.chat.ChatClickProbe;
import com.orqol.chat.ChatNameHint;
import com.orqol.chat.ChatOrbLayout;
import com.orqol.chat.OrbChatState;
import com.orqol.chat.OutboundPreview;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Vector2f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 仅检查原版已命中字形的聊天行。localMousePos 已扣除平移和聊天缩放。 */
@Mixin(targets = "net.minecraft.client.gui.components.ChatComponent$DrawingFocusedGraphicsAccess")
public abstract class ChatNameHoverMixin {
	@Shadow @Final private GuiGraphicsExtractor graphics;
	@Shadow @Final private Font font;
	@Shadow @Final private Vector2f localMousePos;
	@Shadow @Final private int globalMouseX;
	@Shadow @Final private int globalMouseY;
	@Shadow private Style hoveredStyle;

	@Inject(method = "handleMessage", at = @At("RETURN"))
	private void orqol$dmHint(int y, float opacity, FormattedCharSequence seq, CallbackInfoReturnable<Boolean> cir) {
		if (hoveredStyle == null || opacity <= 0 || hoveredStyle.getHoverEvent() instanceof HoverEvent.ShowItem
				|| !ChatChannels.enabled() || ChatChannels.isMenuOpen() || ChatChannels.isDmMenuOpen()
				|| OutboundPreview.hitPanel(globalMouseX, globalMouseY)) return;
		var mc = Minecraft.getInstance();
		if (mc.player == null || !(mc.gui.screen() instanceof ChatScreen screen)
				|| ((ChatScreenAccessor) screen).orqol$displayMode() != ChatComponent.DisplayMode.FOREGROUND
				|| !ChatClickProbe.isPlayerName(mc, seq, localMousePos.x)) return;
		if (OrbChatState.isPickerOpen()) {
			var geo = ChatOrbLayout.compute(screen.width, screen.height, mc.options.chatWidth().get());
			if (geo.hit(geo.panel(), globalMouseX, globalMouseY) || geo.hit(geo.text(), globalMouseX, globalMouseY)) return;
		}
		if (hoveredStyle.getHoverEvent() == null
				|| hoveredStyle.getHoverEvent() instanceof HoverEvent.ShowEntity && !mc.options.advancedItemTooltips) {
			graphics.setTooltipForNextFrame(font, ChatNameHint.HINT, globalMouseX, globalMouseY);
		} else {
			((ChatNameHint) graphics).orqol$markDmName(hoveredStyle);
		}
	}
}
