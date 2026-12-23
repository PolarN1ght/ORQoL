package com.orqol.gui;

import com.orqol.gui.BeyondSettingsLayout.Tab;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 主菜单和暂停菜单共用的设置首页。详细选项继续由原有分类页读写。 */
final class RealmsSettingsHome extends Screen {
	private static final Identifier PANEL = RealmsUi.texture("home");
	private static final int PANEL_WIDTH = 502;
	private static final int PANEL_HEIGHT = 292;
	private static final int LEFT = (1280 - PANEL_WIDTH) / 2;
	private static final int TOP = (720 - PANEL_HEIGHT) / 2;
	private final Screen parent;
	private RealmsCanvas canvas;

	RealmsSettingsHome(Screen parent) {
		super(Component.literal("游戏设置"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		this.canvas = RealmsCanvas.fit(this.width, this.height, 536);
		add(12, 10, 32, 32, "back", "返回", this::onClose, "返回");
		add(458, 10, 32, 32, "help", "帮助", () -> open(Tab.ORB),
			"点击下方 OR+ 设置可修改全部功能和翻译接口");
		for (int i = 0; i < BeyondSettingsLayout.HOME_TABS.size(); i++) {
			Tab tab = BeyondSettingsLayout.HOME_TABS.get(i);
			add(14 + (i % 3) * 162, 62 + (i / 3) * 88, 150, 78, tab.homeSprite(), tab.narration(),
				() -> open(tab), tab == Tab.ORB ? "打开全部 OR+ 设置" : null);
		}
		add(14, 238, 474, 38, "done", "完成", this::onClose, null);
	}

	private void add(int x, int y, int w, int h, String key, String name, Runnable action, String tooltip) {
		var box = this.canvas.box(LEFT + x, TOP + y, w, h);
		addRenderableWidget(RealmsUi.button(box, "home/" + key, name, action, tooltip));
	}

	private void open(Tab tab) {
		if (tab == Tab.MODS) {
			RealmsUi.openMods(this);
		} else {
			this.minecraft.gui.setScreen(new BeyondSettingsScreen(this, tab));
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		if (this.minecraft.level == null) {
			RealmsUi.background(graphics, this.width, this.height, 0x99000000);
		} else {
			RealmsUi.pauseBackground(graphics, this.width, this.height);
		}
		RealmsUi.draw(graphics, PANEL, this.canvas.box(LEFT, TOP, PANEL_WIDTH, PANEL_HEIGHT));
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(this.parent);
	}
}
