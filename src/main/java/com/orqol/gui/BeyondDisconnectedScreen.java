package com.orqol.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;

/** 显示服务器断开原因，并提供编辑连接地址和返回两个入口。 */
public final class BeyondDisconnectedScreen extends RealmsScreen {
	private final Screen parent;
	private final DisconnectionDetails details;

	public BeyondDisconnectedScreen(Screen parent, DisconnectionDetails details, Component title) {
		super(title == null ? Component.literal("连接失败") : title);
		this.parent = parent;
		this.details = details;
	}

	@Override
	protected void init() {
		BeyondConnectLayout.DisconnectedLayout layout =
			BeyondConnectLayout.disconnected(this.width, this.height);
		BeyondConnectLayout.Box changeIp = layout.changeIp();
		BeyondConnectLayout.Box back = layout.back();
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("更改 IP")), button -> {
			if (this.minecraft != null && this.minecraft.gui != null) {
				this.minecraft.gui.setScreen(new BeyondServerIpScreen(this));
			}
		}).bounds(changeIp.x(), changeIp.y(), changeIp.width(), changeIp.height()).build());
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("返回")), button -> back())
			.bounds(back.x(), back.y(), back.width(), back.height()).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		BeyondConnectRenderer.renderDisconnected(graphics, this.width, this.height,
			this.details == null ? Component.empty() : this.details.reason());
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	private void back() {
		if (this.minecraft == null || this.minecraft.gui == null) {
			return;
		}
		this.minecraft.gui.setScreen(this.parent == null ? new TitleScreen() : this.parent);
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

	@Override
	public void onClose() {
		back();
	}
}
