package com.orqol.music;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shader-pack-style track + instrument selection before the final "open a blank sheet" prompt. */
public final class MusicTrackScreen extends Screen {
	private static final int SKIP = 15;

	private final Path file;
	private final Screen parent;
	private List<MidiImporter.TrackInfo> tracks = List.of();
	private int[] choices = new int[0];
	private int selectedTrack;
	private MenuList trackList;
	private MenuList instrumentList;
	private int leftPos;
	private int instrumentXPos;
	private Component error = Component.empty();

	public MusicTrackScreen(Path file, Screen parent) {
		super(Component.literal("选择音轨与乐器"));
		this.file = file;
		this.parent = parent;
		try {
			tracks = MidiImporter.inspect(file);
			choices = new int[tracks.size()];
			for (int i = 0; i < tracks.size(); i++) {
				choices[i] = tracks.get(i).instrument();
			}
		} catch (Exception exception) {
			error = Component.literal("读取失败：" + exception.getMessage());
		}
	}

	@Override
	protected void init() {
		clearWidgets();
		int top = 68;
		int listHeight = Math.max(80, this.height - 158);
		int left = 20;
		int trackWidth = Math.min(420, Math.max(220, this.width / 2 - 30));
		int instrumentX = left + trackWidth + 16;
		int instrumentWidth = Math.max(180, this.width - instrumentX - 20);
		this.leftPos = left;
		this.instrumentXPos = instrumentX;

		trackList = new MenuList(this.minecraft, trackWidth, listHeight, top, 26);
		trackList.setX(left);
		trackList.setY(top);
		trackList.setWidth(trackWidth);
		trackList.setHeight(listHeight);
		for (int i = 0; i < tracks.size(); i++) {
			final int index = i;
			trackList.add(trackLabel(i), () -> selectTrack(index));
		}
		addRenderableWidget(trackList);

		instrumentList = new MenuList(this.minecraft, instrumentWidth, listHeight, top, 22);
		instrumentList.setX(instrumentX);
		instrumentList.setY(top);
		instrumentList.setWidth(instrumentWidth);
		instrumentList.setHeight(listHeight);
		addRenderableWidget(instrumentList);

		if (!tracks.isEmpty()) {
			trackList.setSelected(trackList.entry(0));
		}

		addRenderableWidget(Button.builder(Component.literal("自动选择音轨"), b -> autoSelect())
			.bounds(this.width / 2 - 230, this.height - 38, 110, 24).build());
		addRenderableWidget(Button.builder(Component.literal("确认音轨"), b -> confirm())
			.bounds(this.width / 2 - 110, this.height - 38, 100, 24).build());
		addRenderableWidget(Button.builder(Component.literal("返回"), b -> this.minecraft.gui.setScreen(parent))
			.bounds(this.width / 2 + 10, this.height - 38, 100, 24).build());
	}

	private void selectTrack(int index) {
		selectedTrack = index;
		fillInstruments();
	}

	private void fillInstruments() {
		if (instrumentList == null || tracks.isEmpty()) {
			return;
		}
		instrumentList.clear();
		MidiImporter.TrackInfo track = tracks.get(selectedTrack);
		boolean drums = track.instrument() == 10;
		int selectedIndex = 0;
		if (drums) {
			instrumentList.add(MidiImporter.instrumentName(10), () -> choose(10));
			instrumentList.add("跳过", () -> choose(SKIP));
			selectedIndex = choices[selectedTrack] == SKIP ? 1 : 0;
		} else {
			for (int i = 0; i <= 14; i++) {
				if (i == 10) {
					continue;
				}
				final int value = i;
				int at = instrumentList.children().size();
				instrumentList.add(MidiImporter.instrumentName(i), () -> choose(value));
				if (choices[selectedTrack] == i) {
					selectedIndex = at;
				}
			}
			int at = instrumentList.children().size();
			instrumentList.add("跳过", () -> choose(SKIP));
			if (choices[selectedTrack] == SKIP) {
				selectedIndex = at;
			}
		}
		instrumentList.setSelected(instrumentList.entry(selectedIndex));
	}

	private void choose(int value) {
		if (tracks.isEmpty()) {
			return;
		}
		choices[selectedTrack] = value;
		trackList.entry(selectedTrack).setLabel(trackLabel(selectedTrack));
	}

	private String trackLabel(int index) {
		MidiImporter.TrackInfo track = tracks.get(index);
		String name = track.name() == null || track.name().isBlank() ? "(未命名)" : track.name();
		String instrument = choices[index] == SKIP ? "跳过" : MidiImporter.instrumentName(choices[index]);
		return "轨 " + track.track() + "  " + name + "  (" + track.notes() + "音)  →  " + instrument;
	}

	private void autoSelect() {
		Map<Integer, Integer> overrides = new LinkedHashMap<>();
		for (int i = 0; i < tracks.size(); i++) {
			choices[i] = tracks.get(i).instrument();
			overrides.put(tracks.get(i).track(), choices[i]);
		}
		this.minecraft.gui.setScreen(new MusicReadyScreen(file, this, overrides));
	}

	private void confirm() {
		Map<Integer, Integer> overrides = new LinkedHashMap<>();
		for (int i = 0; i < tracks.size(); i++) {
			overrides.put(tracks.get(i).track(), choices[i] == SKIP ? -1 : choices[i]);
		}
		this.minecraft.gui.setScreen(new MusicReadyScreen(file, this, overrides));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, 14, 0xFFFFFFFF);
		graphics.centeredText(this.font, "文件：" + file.getFileName(), this.width / 2, 34, 0xFFFFFF55);
		graphics.text(this.font, "音轨", this.leftPos, 54, 0xFFAAAAAA);
		graphics.text(this.font, "乐器", this.instrumentXPos, 54, 0xFFAAAAAA);
		graphics.centeredText(this.font,
			"先点左侧音轨，再点右侧乐器；鼓轨只能 Drumset / 跳过",
			this.width / 2, this.height - 54, 0xFFAAAAAA);
		if (!error.getString().isEmpty()) {
			graphics.centeredText(this.font, error, this.width / 2, 60, 0xFFFF5555);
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
