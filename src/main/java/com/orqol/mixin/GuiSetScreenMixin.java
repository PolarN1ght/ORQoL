package com.orqol.mixin;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Any screen opening triggers a text scan.
 *
 * <p>Container screens already reach {@link TooltipScanner} through the packet hooks, but the custom
 * panels Origin Realms draws itself (achievements, shop pages) may never send container packets, and
 * no command can be typed while they are open. Scanning when the screen opens needs no input from the
 * player at all.
 *
 * <p>26.3 keeps the current screen in {@code Gui} ({@code gui.screen()}), not in {@code Minecraft}, so
 * the hook lives here.
 */
@Mixin(Gui.class)
public abstract class GuiSetScreenMixin {
	@Inject(method = "setScreen", at = @At("TAIL"))
	private void orqol$trackNavigatorScreen(Screen screen, CallbackInfo ci) {
		com.orqol.gui.NavigatorReturn.screenChanged();
	}

	/**
	 * 邀请弹窗活动时，任何“关闭当前界面”的请求都先被我们接管：
	 * 关掉弹窗本身并保持当前界面（背包/箱子）不关，而不是让 ESC 把背包关掉。
	 */
	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$popupKeepScreen(Screen screen, CallbackInfo ci) {
		if (screen != null || !com.orqol.gui.RequestConfirmScreen.active()) {
			return;
		}
		net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
		Screen current = mc == null || mc.gui == null ? null : mc.gui.screen();
		if (current == null || current instanceof com.orqol.gui.RequestConfirmScreen.GateScreen) {
			return;
		}
		com.orqol.gui.RequestConfirmScreen.dismiss();
		ci.cancel();
	}

	/**
	 * 快速上架窗口显示期间，服务器 GUI（关拍卖行时服务端会重新打开上一层界面）不要再顶掉窗口：
	 * 新界面不显示，只把它的菜单记进 {@code player.containerMenu}，由 AuctionQuickList 继续关。
	 */
	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$keepQuickListOnTop(Screen screen, CallbackInfo ci) {
		if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
				&& com.orqol.gui.AuctionListScreen.blocksContainerScreens()) {
			ci.cancel();
		}
	}

	/**
	 * OR+ 主菜单：原版标题界面一设置就把整个界面换成 {@link com.orqol.gui.BeyondTitleScreen}。
	 * 只匹配 TitleScreen 本身（不是子类），避免误伤其它模组自己的标题界面；可在设置里关闭。
	 */
	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$replaceTitleScreen(Screen screen, CallbackInfo ci) {
		if (screen == null || screen.getClass() != net.minecraft.client.gui.screens.TitleScreen.class) {
			return;
		}
		com.orqol.config.OrqolConfig config = com.orqol.config.OrqolConfig.get();
		if (!config.beyondMainMenu || config.safeMode) {
			return;
		}
		net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
		if (mc == null || mc.gui == null) {
			return;
		}
		ci.cancel();
		mc.gui.setScreen(new com.orqol.gui.BeyondTitleScreen());
	}

	/**
	 * OR+ 暂停菜单：只替换正常的暂停界面（showsPauseMenu=true），不碰那些把 PauseScreen
	 * 当作背景的子界面；可在设置或 safeMode 下关闭。
	 */
	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$replacePauseScreen(Screen screen, CallbackInfo ci) {
		if (!(screen instanceof net.minecraft.client.gui.screens.PauseScreen pause)
				|| screen.getClass() != net.minecraft.client.gui.screens.PauseScreen.class
				|| !pause.showsPauseMenu()) {
			return;
		}
		com.orqol.config.OrqolConfig config = com.orqol.config.OrqolConfig.get();
		if (!config.beyondPauseMenu || config.safeMode) {
			return;
		}
		net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
		if (mc == null || mc.gui == null) {
			return;
		}
		ci.cancel();
		mc.gui.setScreen(new com.orqol.gui.BeyondPauseScreen());
	}

	/**
	 * OR+ 断开界面：原版 DisconnectedScreen 只负责保存 parent/details，界面本身全部由我们的
	 * BeyondDisconnectedScreen 重画（Connection Failed + 原因、Change IP / Back）。只匹配类本身。
	 */
	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$replaceDisconnectedScreen(Screen screen, CallbackInfo ci) {
		if (!(screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen)
				|| screen.getClass() != net.minecraft.client.gui.screens.DisconnectedScreen.class) {
			return;
		}
		com.orqol.config.OrqolConfig config = com.orqol.config.OrqolConfig.get();
		if (!config.beyondConnectScreens || config.safeMode) {
			return;
		}
		net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
		if (mc == null || mc.gui == null) {
			return;
		}
		DisconnectedScreenAccessor access = (DisconnectedScreenAccessor) (Object) screen;
		ci.cancel();
		mc.gui.setScreen(new com.orqol.gui.BeyondDisconnectedScreen(access.orqol$parent(),
			access.orqol$details(), screen.getTitle()));
	}

	@Inject(method = "setScreen", at = @At("HEAD"))
	private void orqol$scanOnScreenOpen(Screen screen, CallbackInfo ci) {
		if (screen != null) {
			// 提交清单只在界面打开时补扫几次，不做常态轮询（省掉每秒遍历几十个槽位取名字/lore）。
			com.orqol.client.StreakTasks.onScreenOpened(screen);
		}
	}
}
