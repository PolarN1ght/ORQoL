package com.orqol.gui;

import com.orqol.gui.BeyondSettingsLayout.Box;
import com.orqol.gui.BeyondSettingsLayout.Tab;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 主菜单和暂停菜单共用的设置首页。详细选项继续由原有分类页读写。 */
final class RealmsSettingsHome extends RealmsScreen {
	private static final Identifier PANEL = RealmsUi.texture("home");
	private static final Identifier PANEL_EN = RealmsUi.texture("home_en");
	private BeyondSettingsLayout.Home home;
	private final Screen parent;
	private RealmsCanvas canvas;

	RealmsSettingsHome(Screen parent) {
		super(Component.literal("游戏设置"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		this.home = BeyondSettingsLayout.home(MenuText.english());
		this.canvas = RealmsCanvas.fit(this.width, this.height, home.panel().width() + 34);
		add(home.back(), "back", "返回", this::onClose, "返回");
		add(home.help(), "help", "帮助", () -> open(Tab.ORB),
			"点击下方 OR+ 设置可修改全部功能和翻译接口");
		for (int i = 0; i < BeyondSettingsLayout.HOME_TABS.size(); i++) {
			Tab tab = BeyondSettingsLayout.HOME_TABS.get(i);
			add(home.cards().get(i), tab.homeSprite(), tab.narration(),
				() -> open(tab), tab == Tab.ORB ? "打开全部 OR+ 设置" : null);
		}
		add(home.done(), "done", "完成", this::onClose, null);
	}

	private RealmsCanvas.Box bounds(Box box) {
		return canvas.box(box.x(), box.y(), box.width(), box.height());
	}

	private void add(Box box, String key, String name, Runnable action, String tooltip) {
		addRenderableWidget(RealmsUi.button(bounds(box), "home/" + key, name, action, tooltip));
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
		RealmsUi.draw(graphics, MenuText.english() ? PANEL_EN : PANEL, bounds(home.panel()));
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(this.parent);
	}
}
