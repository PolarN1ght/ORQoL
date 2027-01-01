package com.orqol.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.orqol.blocks.OrqolGate;
import com.orqol.lang.HudText;
import com.linguafranca.overlay.ActionBarOverlay;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.orqol.lang.Lang;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.network.chat.numbers.NumberFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Translate the display copy before both width measurement and draw. Leave the packet, owner and score intact. */
@Mixin(Hud.class)
public abstract class HudTextMixin {
    @WrapOperation(method = "extractOverlayMessage", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V"))
    private void orqol$compound(GuiGraphicsExtractor gfx, Font font, Component message, int x, int y, int width,
            int color, Operation<Void> original) {
        if (Lang.translationOn() && OrqolGate.isOriginRealms() && ActionBarOverlay.compound(message)) {
            ActionBarOverlay.enterOverlay();
            try {
                if (ActionBarOverlay.tryRenderOverlay(gfx, font, message, x, y, width, color)) return;
            } finally {
                ActionBarOverlay.exitOverlay();
            }
            var translated = HudText.action(message);
            if (translated != message) {
                width = font.width(translated);
                x = -width / 2;
                message = translated;
            }
        }
        original.call(gfx, font, message, x, y, width, color);
    }

    @Unique private static final java.util.regex.Pattern ORQOL_OWNER = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,16}");

	@ModifyExpressionValue(method = "extractOverlayMessage", at = @At(value = "FIELD",
		target = "Lnet/minecraft/client/gui/Hud;overlayMessageString:Lnet/minecraft/network/chat/Component;"))
	private Component orqol$actionPrompt(Component text, @Share("orqolAction") LocalRef<Component> rendered) {
		// The null check, width calculation and draw read this field separately.
		// Share the translated copy only within this draw, never across frames or language switches.
		if (text == null) return null;
		if (rendered.get() == null) {
			rendered.set(Lang.translationOn() && OrqolGate.isOriginRealms() && !ActionBarOverlay.compound(text) ? HudText.action(text) : text);
		}
		return rendered.get();
	}

	@ModifyExpressionValue(method = "displayScoreboardSidebar", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/scores/Objective;getDisplayName()Lnet/minecraft/network/chat/Component;"))
	private Component orqol$objectiveTitle(Component text) {
		return Lang.translationOn() && OrqolGate.isOriginRealms() ? HudText.sidebar(text) : text;
	}

	@ModifyExpressionValue(method = "lambda$displayScoreboardSidebar$1", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/scores/PlayerTeam;formatNameForTeam(Lnet/minecraft/world/scores/Team;"
			+ "Lnet/minecraft/network/chat/Component;)Lnet/minecraft/network/chat/MutableComponent;"))
	private MutableComponent orqol$sidebarLabel(MutableComponent text, Scoreboard board, NumberFormat format,
			PlayerScoreEntry entry) {
		if (!Lang.translationOn() || !OrqolGate.isOriginRealms()) return text;
		if (ORQOL_OWNER.matcher(entry.owner()).matches() &&
				(entry.display() == null || entry.display().getString().equalsIgnoreCase(entry.owner()))) return text;
		Component translated = HudText.sidebar(text);
		return translated instanceof MutableComponent mutable ? mutable : text;
	}
}
