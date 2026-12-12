package com.orqol.music;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.Map;

/** Confirmation step: explains that a blank sheet must be opened, then arms the normal auto-import. */
public final class MusicReadyScreen extends Screen {
	private final Path file;
	private final Screen parent;
	private final Map<Integer, Integer> overrides;
	private Component error = Component.empty();

	public MusicReadyScreen(Path file, Screen parent) {
		this(file, parent, Map.of());
	}

	public MusicReadyScreen(Path file, Screen parent, Map<Integer, Integer> overrides) {
		super(Component.literal("导入准备"));
		this.file = file;
		this.parent = parent;
		this.overrides = overrides;
	}

	@Override
	protected void init() {
		clearWidgets();
		addRenderableWidget(Button.builder(Component.literal("开始导入"), button -> start())
			.bounds(this.width / 2 - 90, this.height / 2 + 40, 120, 24).build());
		addRenderableWidget(Button.builder(Component.literal("返回"), button -> this.minecraft.gui.setScreen(parent))
			.bounds(this.width / 2 + 40, this.height / 2 + 40, 80, 24).build());
	}

	private void start() {
		try {
			MidiImporter.MultiSong song = MidiImporter.loadMulti(file, overrides);
			MusicImport.armMulti(song);
			this.minecraft.gui.setScreen(null);
		} catch (Exception exception) {
			error = Component.literal("读取失败：" + exception.getMessage());
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, this.height / 2 - 90, 0xFFFFFFFF);
		graphics.centeredText(this.font, "已选择：" + file.getFileName(),
			this.width / 2, this.height / 2 - 60, 0xFFFFFF55);
		graphics.centeredText(this.font, "请先准备一张空白乐谱。", this.width / 2, this.height / 2 - 30, 0xFFFFFFFF);
		graphics.centeredText(this.font, "点击“开始导入”后，右键打开空白乐谱，导入会自动开始。",
			this.width / 2, this.height / 2 - 8, 0xFFAAAAAA);
		graphics.centeredText(this.font, "导入期间不要操作；完成后点 Sign 保存。",
			this.width / 2, this.height / 2 + 10, 0xFFAAAAAA);
		if (!error.getString().isEmpty()) {
			graphics.centeredText(this.font, error, this.width / 2, this.height / 2 + 76, 0xFFFF5555);
		}
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
