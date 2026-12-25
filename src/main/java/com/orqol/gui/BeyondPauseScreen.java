package com.orqol.gui;

import com.orqol.BuildInfo;
import com.orqol.OrQol;
import com.orqol.blocks.OrqolGate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.dialog.Dialogs;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 直接在暂停后的世界上放置按钮，不绘制整块菜单底板。 */
public final class BeyondPauseScreen extends RealmsScreen {
	private static final Identifier LOGO = RealmsUi.texture("or_plus");
	private static final SystemToast.SystemToastId TOAST_ID = new SystemToast.SystemToastId(6000L);
	private BeyondPauseLayout.Layout layout;

	public BeyondPauseScreen() {
		super(Component.literal("游戏菜单"));
	}

	@Override
	protected void init() {
		var l = BeyondPauseLayout.compute(this.width, this.height);
		this.layout = l;
		boolean origin = showsOriginContent();
		String unavailable = "仅限起源领域服务器";
		addRenderableWidget(RealmsUi.button(l.resume(), "pause/resume", "继续游戏", this::resume, null));
		addRenderableWidget(RealmsUi.button(l.settings(), "pause/settings", "游戏设置",
			() -> this.minecraft.gui.setScreen(new RealmsSettingsHome(this)), null));
		addRenderableWidget(RealmsUi.button(l.quit(), "pause/quit", "断开连接", this::saveAndQuit,
			this.minecraft.hasSingleplayerServer() ? "保存并退出世界" : "断开连接"));
		addRenderableWidget(RealmsUi.button(l.profile(), "pause/profile", "个人档案", this::openProfile,
			origin ? "个人档案" : unavailable, origin));
		addRenderableWidget(RealmsUi.button(l.friends(), "pause/social", "好友", this::openFriends,
			origin ? "好友" : unavailable, origin));
		addRenderableWidget(RealmsUi.button(l.mods(), "pause/mods", "模组", () -> RealmsUi.openMods(this), "模组"));
		addRenderableWidget(RealmsUi.button(l.links(), "pause/link", "服务器链接", this::openServerLinks,
			origin ? "服务器链接" : unavailable, origin));
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		RealmsUi.pauseBackground(graphics, this.width, this.height);
		RealmsUi.draw(graphics, LOGO, this.layout.titleImage());
	}

	private static boolean showsOriginContent() {
		return OrqolGate.isOriginRealms()
			|| (!BuildInfo.release() && Boolean.getBoolean("orqol.testBeyondOrigin"));
	}

	private void resume() {
		this.minecraft.gui.setScreen(null);
	}

	private void saveAndQuit() {
		if (this.minecraft.level instanceof ClientLevel) {
			this.minecraft.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
		} else {
			this.minecraft.gui.setScreen(null);
		}
	}

	private void openProfile() {
		if (this.minecraft.player == null || this.minecraft.player.connection == null) {
			return;
		}
		this.minecraft.player.connection.sendCommand("profile");
	}

	private void openFriends() {
		if (this.minecraft.player == null || this.minecraft.player.connection == null) {
			return;
		}
		// 参考布局原本打开 FriendsOverlayScreen；它属于可选的好友模组/服务，实际两套实例都没有，
		// 点击会因缺少提供者版本而崩溃。改为 Origin Realms 自己的 /friend 好友菜单命令。
		this.minecraft.player.connection.sendCommand("friend");
	}

	/**
	 * 用原版服务器链接对话框呈现服务端下发的 Server Links（与暂停界面的同名按钮一致）。
	 * 服务端没有提供链接时保持明确的 Toast，不假装打开网页。
	 */
	private void openServerLinks() {
		if (this.minecraft.player == null || this.minecraft.player.connection == null) {
			return;
		}
		var connection = this.minecraft.player.connection;
		if (connection.serverLinks().isEmpty()) {
			toast("服务器链接", "当前服务器没有提供可用的链接。");
			return;
		}
		try {
			var dialogRegistry = connection.registryAccess().lookupOrThrow(Registries.DIALOG);
			dialogRegistry.get(Dialogs.SERVER_LINKS).ifPresentOrElse(
				dialog -> connection.showDialog(dialog, this),
				() -> toast("服务器链接", "当前服务器没有提供可用的链接。"));
		} catch (RuntimeException exception) {
			toast("服务器链接", "当前服务器没有提供可用的链接。");
		}
	}

	private void toast(String title, String message) {
		if (this.minecraft == null || this.minecraft.gui == null) {
			return;
		}
		SystemToast.add(this.minecraft.gui.toastManager(), TOAST_ID,
			Component.literal(MenuText.tr(title)), Component.literal(MenuText.tr(message)));
	}
}
