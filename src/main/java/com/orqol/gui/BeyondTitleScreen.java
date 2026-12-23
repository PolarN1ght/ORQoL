package com.orqol.gui;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.CreditsAndAttributionScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.net.URI;

/** 主菜单。保留配置键，旧版本升级后仍可关闭自定义界面。 */
public final class BeyondTitleScreen extends Screen {
	private static final Identifier BACKGROUND = RealmsUi.texture("title_background");
	private static final String DISCORD_URL = "https://discord.gg/originrealms";
	private static final String QQ_GROUP_NUMBER = "721332884";
	private static final SystemToast.SystemToastId TOAST_ID = new SystemToast.SystemToastId(6000L);

	public BeyondTitleScreen() {
		super(Component.literal("Origin Realms"));
	}

	@Override
	protected void init() {
		var l = BeyondTitleLayout.compute(this.width, this.height);
		addRenderableWidget(RealmsUi.button(l.multiplayer(), "title/multiplayer", "多人游戏",
			this::openMultiplayer, null));
		addRenderableWidget(RealmsUi.button(l.origin(), "title/origin", "起源领域",
			this::joinOriginRealms, "直接加入起源领域"));
		addRenderableWidget(RealmsUi.button(l.singleplayer(), "title/single", "单人游戏",
			this::openSingleplayer, null));
		addRenderableWidget(RealmsUi.button(l.mods(), "title/mods", "模组", () -> RealmsUi.openMods(this), null));
		addRenderableWidget(RealmsUi.button(l.settings(), "title/settings", "设置",
			() -> this.minecraft.gui.setScreen(new RealmsSettingsHome(this)), null));
		addRenderableWidget(RealmsUi.button(l.community(), "title/community", "社群",
			this::copyGroup, "点击复制群号"));
		addRenderableWidget(RealmsUi.button(l.exit(), "title/quit", "退出游戏", this.minecraft::stop, null));
		addRenderableWidget(RealmsUi.button(l.logo(), "logo", "Origin Realms",
			this::openDiscord, "加入 Origin Realms 官方 Discord"));

		Component version = Component.literal("Minecraft " + net.minecraft.SharedConstants.getCurrentVersion().name());
		int labelWidth = this.font.width(version);
		int y = this.height - 14;
		if (labelWidth + 10 >= l.mods().x()) y = l.multiplayer().y() - 14;
		PlainTextButton credits = new PlainTextButton(6, y, labelWidth, 10, version,
			button -> this.minecraft.gui.setScreen(new CreditsAndAttributionScreen(this)), this.font);
		credits.setTooltip(Tooltip.create(Component.literal("制作人员与版权信息")));
		addRenderableWidget(credits);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		RealmsUi.draw(graphics, BACKGROUND, RealmsCanvas.cover(this.width, this.height));
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

	private void openDiscord() {
		ConfirmLinkScreen.confirmLinkNow(this, URI.create(DISCORD_URL));
	}

	private void copyGroup() {
		this.minecraft.keyboardHandler.setClipboard(QQ_GROUP_NUMBER);
		toast("社群", "已复制群号 " + QQ_GROUP_NUMBER);
	}

	private void openSingleplayer() {
		this.minecraft.gui.setScreen(new SelectWorldScreen(this));
	}

	private void openMultiplayer() {
		Screen next = this.minecraft.options.skipMultiplayerWarning
			? new JoinMultiplayerScreen(this)
			: new SafetyScreen(this);
		this.minecraft.gui.setScreen(next);
	}

	private void joinOriginRealms() {
		String ip = OrqolConfig.get().beyondServerIp;
		if (ip == null || ip.isBlank()) {
			ip = "play.originrealms.com";
		}
		try {
			ServerAddress address = ServerAddress.parseString(ip);
			ServerData server = new ServerData("Origin Realms", ip, ServerData.Type.OTHER);
			ConnectScreen.startConnecting(this, this.minecraft, address, server, false, null);
		} catch (Throwable throwable) {
			OrQol.LOGGER.warn("[ORQoL] invalid beyondServerIp '{}'", ip, throwable);
			toast("无法连接 Origin Realms", "服务器地址无效：" + ip);
		}
	}

	private void toast(String title, String message) {
		if (this.minecraft == null || this.minecraft.gui == null) {
			return;
		}
		SystemToast.add(this.minecraft.gui.toastManager(), TOAST_ID,
			Component.literal(title), Component.literal(message));
	}
}
