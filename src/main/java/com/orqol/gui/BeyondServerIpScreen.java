package com.orqol.gui;

import com.orqol.config.OrqolConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

/** 编辑主菜单直连地址，保存后下次连接时生效。 */
public final class BeyondServerIpScreen extends RealmsScreen {
	private final Screen parent;
	private EditBox ipField;
	private Component error = Component.empty();

	public BeyondServerIpScreen(Screen parent) {
		super(Component.literal("起源领域服务器地址"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int fieldWidth = Math.min(360, Math.max(160, this.width - 40));
		int fieldY = this.height / 2 - 30;
		String draft = this.ipField == null ? null : this.ipField.getValue();
		this.ipField = new EditBox(this.font, this.width / 2 - fieldWidth / 2, fieldY,
			fieldWidth, 20, Component.literal(MenuText.tr("服务器地址")));
		this.ipField.setMaxLength(256);
		OrqolConfig config = OrqolConfig.get();
		this.ipField.setValue(draft != null ? draft : config.beyondServerIp == null ? "" : config.beyondServerIp);
		addRenderableWidget(this.ipField);
		setInitialFocus(this.ipField);

		int buttonY = fieldY + 40;
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("保存")), button -> save())
			.bounds(this.width / 2 - 105, buttonY, 100, 20).build());
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr("取消")), button -> back())
			.bounds(this.width / 2 + 5, buttonY, 100, 20).build());
	}

	private void save() {
		String value = this.ipField == null ? "" : this.ipField.getValue().trim();
		if (!ServerAddress.isValidAddress(value)) {
			this.error = Component.literal(MenuText.tr("地址无效，请输入 host 或 host:port"));
			return;
		}
		OrqolConfig config = OrqolConfig.get();
		config.beyondServerIp = value;
		config.save();
		this.error = Component.empty();
		back();
	}

	private void back() {
		if (this.minecraft == null || this.minecraft.gui == null) {
			return;
		}
		this.minecraft.gui.setScreen(this.parent == null ? new TitleScreen() : this.parent);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		BeyondConnectRenderer.drawBrandBackground(graphics, this.width, this.height);
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);

		int centerX = this.width / 2;
		int fieldWidth = Math.min(360, Math.max(160, this.width - 40));
		int fieldY = this.height / 2 - 30;
		graphics.centeredText(this.font, getTitle(), centerX, fieldY - 50, 0xFFFFFFFF);
		graphics.centeredText(this.font, Component.literal(MenuText.tr("OR+ 主菜单 Origin Realms 按钮使用的地址（可带 :端口）")),
			centerX, fieldY - 22, 0xFFA0A0A0);
		if (!this.error.getString().isEmpty()) {
			graphics.centeredText(this.font, this.error, centerX, fieldY + 24, 0xFFFF5555);
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.isConfirmation()) {
			save();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void onClose() {
		back();
	}
}
