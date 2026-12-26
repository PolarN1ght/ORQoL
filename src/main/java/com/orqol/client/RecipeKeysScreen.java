package com.orqol.client;

import com.orqol.gui.MenuText;
import com.orqol.gui.RealmsScreen;

import com.mojang.blaze3d.platform.InputConstants;
import com.orqol.config.OrqolConfig;
import com.orqol.crafting.RecipeLookup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Container-only keys are independent of the realm macro and waypoint key in-world. */
final class RecipeKeysScreen extends RealmsScreen {
	private final Screen parent;
	private final OrqolConfig config = OrqolConfig.get();
	private int binding;
	private String hint = "";

	RecipeKeysScreen(Screen parent) {
		super(Component.literal("配方快捷查询"));
		this.parent = parent;
	}

	private String keyName(int id, int key) {
		if (binding == id) return "请按字母键";
		return key >= InputConstants.KEY_A && key <= InputConstants.KEY_Z
			? Character.toString('A' + key - InputConstants.KEY_A) : "未设置";
	}

	private void add(String text, int y, Runnable action) {
		addRenderableWidget(Button.builder(Component.literal(MenuText.tr(text)), b -> action.run())
			.bounds(width / 2 - 100, y, 200, 20).build());
	}

	private void listen(int id) {
		binding = id;
		hint = "";
		rebuildWidgets();
	}

	@Override protected void init() {
		int y = height / 2 - 62;
		add(MenuText.pick("快捷查询：", "Quick Lookup  ") + (config.recipeLookup ? MenuText.pick("开", "On") : MenuText.pick("关", "Off")), y, () -> {
			config.recipeLookup = !config.recipeLookup;
			config.save();
			listen(0);
		});
		add(MenuText.pick("查看配方：", "Recipes  ") + MenuText.tr(keyName(1, config.recipeKey)), y + 24, () -> listen(1));
		add(MenuText.pick("查看用途：", "Uses  ") + MenuText.tr(keyName(2, config.usesKey)), y + 48, () -> listen(2));
		add("恢复默认按键", y + 92, () -> {
			config.recipeKey = InputConstants.KEY_R;
			config.usesKey = InputConstants.KEY_U;
			config.save();
			listen(0);
		});
		add("完成", y + 116, this::onClose);
	}

	@Override public boolean keyPressed(KeyEvent event) {
		if (binding == 0) return super.keyPressed(event);
		int key = event.key();
		if (event.isEscape()) {
			listen(0);
		} else if (key < InputConstants.KEY_A || key > InputConstants.KEY_Z
				|| event.hasAltDown() || event.hasControlDown() || event.hasShiftDown()) {
			hint = "请选择单个字母键";
		} else if (key == (binding == 1 ? config.usesKey : config.recipeKey)) {
			hint = "两个操作不能使用同一按键";
		} else if (RecipeLookup.reserved(Minecraft.getInstance(), event)) {
			hint = "该键已用于背包操作，请换一个";
		} else {
			if (binding == 1) config.recipeKey = key; else config.usesKey = key;
			config.save();
			listen(0);
		}
		return true;
	}

	@Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
		super.extractRenderState(g, mx, my, partialTick);
		g.centeredText(font, getTitle(), width / 2, height / 2 - 94, 0xffffffff);
		String subtitle = RecipeLookup.BROWSER_KEYS ? "当前使用 JEI/REI 的配方按键" : "在背包或容器中悬停物品，按键查询";
		g.centeredText(font, MenuText.tr(subtitle), width / 2, height / 2 - 80, 0xffbababa);
		String message = RecipeLookup.BROWSER_KEYS ? "以上按键仅在未加载 JEI/REI 时生效" : "仅限起源服务器 · 自动保存";
		if (binding != 0) message = "按 Esc 取消改键";
		g.centeredText(font, MenuText.tr(hint.isEmpty() ? message : hint), width / 2, height / 2 + 14,
			hint.isEmpty() ? 0xffbababa : 0xffffaa55);
	}

	@Override public void onClose() {
		Minecraft.getInstance().gui.setScreen(parent);
	}
}
