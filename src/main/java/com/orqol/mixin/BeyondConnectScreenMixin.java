package com.orqol.mixin;

import com.orqol.BuildInfo;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.BeyondConnectLayout;
import com.orqol.gui.BeyondConnectRenderer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 给 FancyMenu 的 {@code connect_screen} 布局做原生替换：黑底 + 品牌 + 居中 throbber（5% 彩蛋为走路小人）
 * + 随机 Tips + Disconnect 按钮。
 *
 * <p>不替换 ConnectScreen 类本身，避免丢掉它异步连接的状态机；只在 {@code init} 里把原版 Cancel 按钮
 * 换成布局中的 Disconnect 按钮，并在 {@code extractRenderState} 的 HEAD 画 Beyond 画面。原版
 * “Connecting to ... / Joining ...”状态文字在重画范围内被覆盖，所以用 Redirect 关掉那一次绘制。
 * 只有 26.3 的原版 {@code ConnectScreen} 本身会生效，且可被 {@code beyondConnectScreens} / safeMode 关闭。
 */
@Mixin(ConnectScreen.class)
public abstract class BeyondConnectScreenMixin {
	@Unique
	private boolean orqol$active;
	@Unique
	private boolean orqol$stateSet;
	@Unique
	private boolean orqol$walking;
	@Unique
	private long orqol$seed;

	@Inject(method = "init", at = @At("TAIL"))
	private void orqol$init(CallbackInfo ci) {
		this.orqol$active = false;
		if (((Object) this).getClass() != ConnectScreen.class || !orqol$enabled()) {
			return;
		}
		Screen screen = (Screen) (Object) this;
		Button cancel = null;
		for (GuiEventListener child : new ArrayList<>(screen.children())) {
			if (child instanceof Button button
					&& button.getMessage().getString().equals(CommonComponents.GUI_CANCEL.getString())) {
				cancel = button;
				break;
			}
		}
		if (cancel == null) {
			// 找不到原版 Cancel 按钮时不接管，宁可保留原版界面也不让玩家无法取消连接。
			return;
		}
		screen.removeWidget(cancel);
		if (!this.orqol$stateSet) {
			this.orqol$stateSet = true;
			this.orqol$seed = ThreadLocalRandom.current().nextLong();
			boolean forceWalking = !BuildInfo.release() && Boolean.getBoolean("orqol.testConnectWalking");
			this.orqol$walking = forceWalking || ThreadLocalRandom.current().nextInt(100) < 5;
		}
		BeyondConnectLayout.Box box = BeyondConnectLayout.connect(screen.width, screen.height).disconnect();
		final Button cancelButton = cancel;
		Button disconnect = Button.builder(Component.literal(com.orqol.gui.MenuText.tr("断开连接")), button -> cancelButton.onPress(null))
			.bounds(box.x(), box.y(), box.width(), box.height()).build();
		screen.addRenderableWidget(disconnect);
		this.orqol$active = true;
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void orqol$render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
			CallbackInfo ci) {
		if (this.orqol$active) {
			Screen screen = (Screen) (Object) this;
			BeyondConnectRenderer.renderConnect(graphics, screen.width, screen.height, this.orqol$walking,
				this.orqol$seed);
		}
	}

	@Redirect(method = "extractRenderState",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V"))
	private void orqol$hideVanillaStatus(GuiGraphicsExtractor graphics, Font font, Component status, int x,
			int y, int color) {
		if (!this.orqol$active) {
			graphics.centeredText(font, status, x, y, color);
		}
	}

	@Unique
	private static boolean orqol$enabled() {
		OrqolConfig config = OrqolConfig.get();
		return config != null && config.beyondConnectScreens && !config.safeMode;
	}
}
