package com.orqol.mixin;

import com.orqol.chat.OutboundPreview;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * TAB 采用出站候选译文。
 *
 * <p>挂在 {@link Screen#keyPressed} 而不是 {@code ChatScreen#keyPressed}：后者是子类重写，
 * 注入容易因签名变化而静默失配；父类方法是所有界面按键的必经入口。
 */
@Mixin(Screen.class)
public abstract class ScreenKeyMixin {
	private static final int KEY_TAB = 258;

	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$tabAdopt(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (event == null || event.key() != KEY_TAB) {
			return;
		}
		Object self = this;
		if (!(self instanceof ChatScreen chat)) {
			return;
		}
		org.slf4j.LoggerFactory.getLogger("ORQoL/Outbound").info(
			"[出站] Screen TAB 命中，hasPreview={}", OutboundPreview.hasPreview());
		if (OutboundPreview.adopt(chat)) {
			cir.setReturnValue(true);
		}
	}
}
