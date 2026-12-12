package com.orqol.music;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** In-game MIDI browser: folders on the left, files on the right. */
public final class MusicMenuScreen extends Screen {
	private final Path root;
	private Path current;
	private Path selected;
	private List<Path> dirs = List.of();
	private List<Path> files = List.of();
	private MenuList folderList;
	private MenuList fileList;
	private Button confirm;
	private int leftPos;
	private int fileXPos;

	public MusicMenuScreen() {
		super(Component.literal("OR+ 乐谱导入"));
		Minecraft client = Minecraft.getInstance();
		this.root = client.gameDirectory.toPath().resolve("config").resolve("orqol-music")
			.toAbsolutePath().normalize();
		this.current = root;
		try {
			Files.createDirectories(root);
		} catch (IOException ignored) {
		}
		refresh();
	}

	private void refresh() {
		List<Path> nextDirs = new ArrayList<>();
		List<Path> nextFiles = new ArrayList<>();
		try (Stream<Path> stream = Files.list(current)) {
			stream.forEach(path -> {
				String name = path.getFileName().toString().toLowerCase();
				if (Files.isDirectory(path)) {
					nextDirs.add(path);
				} else if (Files.isRegularFile(path) && (name.endsWith(".mid") || name.endsWith(".midi"))) {
					nextFiles.add(path);
				}
			});
		} catch (IOException ignored) {
		}
		Comparator<Path> byName = Comparator.comparing(path -> path.getFileName().toString().toLowerCase());
		nextDirs.sort(byName);
		nextFiles.sort(byName);
		dirs = nextDirs;
		files = nextFiles;
	}

	@Override
	protected void init() {
		if (!current.startsWith(root)) {
			current = root;
		}
		refresh();
		clearWidgets();
		int top = 68;
		int listHeight = Math.max(80, this.height - 154);
		int left = 20;
		int folderWidth = Math.min(280, Math.max(170, this.width / 3));
		int fileX = left + folderWidth + 16;
		int fileWidth = Math.max(180, this.width - fileX - 20);
		this.leftPos = left;
		this.fileXPos = fileX;

		folderList = new MenuList(this.minecraft, folderWidth, listHeight, top, 22);
		folderList.setX(left);
		folderList.setY(top);
		folderList.setWidth(folderWidth);
		folderList.setHeight(listHeight);
		if (!current.equals(root)) {
			Path parent = current.getParent();
			if (parent != null && parent.startsWith(root)) {
				folderList.add("..  (返回上级)", () -> this.minecraft.execute(() -> enterFolder(parent)));
			}
		}
		for (Path dir : dirs) {
			folderList.add("[文件夹] " + dir.getFileName(), () -> this.minecraft.execute(() -> enterFolder(dir)));
		}
		addRenderableWidget(folderList);

		fileList = new MenuList(this.minecraft, fileWidth, listHeight, top, 22);
		fileList.setX(fileX);
		fileList.setY(top);
		fileList.setWidth(fileWidth);
		fileList.setHeight(listHeight);
		for (Path file : files) {
			fileList.add(file.getFileName().toString(), () -> {
				selected = file;
				if (confirm != null) {
					confirm.active = true;
				}
			});
		}
		addRenderableWidget(fileList);

		addRenderableWidget(Button.builder(Component.literal("打开指定文件夹"), button -> openCurrentFolderOs())
			.bounds(left, this.height - 38, 130, 24).build());
		confirm = Button.builder(Component.literal("确认导入"), button -> {
			if (selected != null) {
				this.minecraft.gui.setScreen(new MusicTrackScreen(selected, this));
			}
		}).bounds(this.width / 2 - 160, this.height - 38, 100, 24).build();
		confirm.active = selected != null;
		addRenderableWidget(confirm);
		Button resume = Button.builder(Component.literal("续传缺失音符"), button -> {
			MusicImport.armRepair();
			this.minecraft.gui.setScreen(null);
		}).bounds(this.width / 2 - 80, this.height - 68, 160, 24).build();
		resume.active = MusicImport.hasResumePlan();
		addRenderableWidget(resume);
		addRenderableWidget(Button.builder(Component.literal("刷新"), button -> rebuildWidgets())
			.bounds(this.width / 2 - 50, this.height - 38, 80, 24).build());
		addRenderableWidget(Button.builder(Component.literal("取消"), button -> onClose())
			.bounds(this.width / 2 + 40, this.height - 38, 100, 24).build());
	}

	private void enterFolder(Path path) {
		Path target = path.toAbsolutePath().normalize();
		if (target.startsWith(root) && Files.isDirectory(target)) {
			current = target;
			selected = null;
			rebuildWidgets();
		}
	}

	private void openCurrentFolderOs() {
		File dir = current.toFile();
		try {
			if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
				Desktop.getDesktop().open(dir);
			} else {
				new ProcessBuilder("explorer.exe", dir.getAbsolutePath()).start();
			}
		} catch (Exception ignored) {
		}
	}

	private String relativePath() {
		Path relative = root.relativize(current);
		return relative.toString().isEmpty() ? "(根目录)" : relative.toString();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, 14, 0xFFFFFFFF);
		graphics.text(this.font, "当前目录：" + relativePath(), this.leftPos, 38, 0xFFFFFF55);
		graphics.text(this.font, "文件夹（点击直接进入）", this.leftPos, 54, 0xFFAAAAAA);
		graphics.text(this.font, "MIDI 文件", this.fileXPos, 54, 0xFFAAAAAA);
		if (dirs.isEmpty() && current.equals(root)) {
			graphics.text(this.font, "（无子文件夹）", this.leftPos + 4, 74, 0xFF777777);
		}
		if (files.isEmpty()) {
			graphics.text(this.font, "这个目录里没有 .mid / .midi", this.fileXPos, 72, 0xFFAAAAAA);
		}
		if (selected != null) {
			graphics.text(this.font, "已选：" + selected.getFileName(),
				this.leftPos, this.height - 54, 0xFF55FF55);
		}
		boolean canResume = MusicImport.hasResumePlan();
		graphics.text(this.font,
			canResume
				? "可续传：" + MusicImport.resumeLabel() + "（" + MusicImport.planNotes() + " 音，只补空格）"
				: "无可续传记录：先完整导入一次",
			this.leftPos, this.height - 84, canResume ? 0xFF55FF55 : 0xFF777777);
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(null);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
