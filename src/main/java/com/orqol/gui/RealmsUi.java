package com.orqol.gui;

import com.orqol.OrQol;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.RealmsCanvas.Box;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 菜单共享的图集按钮与完整贴图。每张带文字的贴图均含中文像素字和描边。 */
final class RealmsUi {
	static final Identifier LOGO = OrQol.id("textures/gui/sprites/realms/logo.png");
	private static final Identifier HERO = texture("isles_encore");
	private static final SystemToast.SystemToastId MODS_TOAST = new SystemToast.SystemToastId(5000L);

	private RealmsUi() {}

	static Identifier texture(String name) {
		return OrQol.id("textures/gui/realms/" + name + ".png");
	}

	static void draw(GuiGraphicsExtractor graphics, Identifier image, Box box) {
		// 源区域与源尺寸相同，始终取整张图片的 UV [0, 1]。
		graphics.blit(RenderPipelines.GUI_TEXTURED, image, box.x(), box.y(), 0f, 0f,
			box.width(), box.height(), 1, 1, 1, 1);
	}

	static void pauseBackground(GuiGraphicsExtractor graphics, int width, int height) {
		int strength = OrqolConfig.get().beyondPauseShade;
		if (strength > 0) {
			graphics.fillGradient(0, 0, width, height, BeyondPauseLayout.shadeColor(strength, false),
				BeyondPauseLayout.shadeColor(strength, true));
		}
	}

	/** 官网 Isles & Encore 头图，连接和世界过渡使用相同的裁切与遮罩。 */
	static void transitionBackground(GuiGraphicsExtractor graphics, int width, int height) {
		background(graphics, width, height, 0xC0000000);
	}

	static void background(GuiGraphicsExtractor graphics, int width, int height, int shade) {
		draw(graphics, HERO, RealmsCanvas.cover(width, height));
		if (shade != 0) graphics.fill(0, 0, width, height, shade);
	}

	static ImageButton button(Box box, String art, String name, Runnable action, String tip) {
		return button(box, art, name, action, tip, true);
	}

	static ImageButton button(Box box, String art, String name, Runnable action, String tip, boolean enabled) {
		String path = "realms/" + art;
		Identifier normal = OrQol.id(path);
		Identifier focus = art.equals("logo") ? normal : OrQol.id(path + "_hover");
		Identifier disabled = enabled ? normal : OrQol.id(path + "_disabled");
		ImageButton button = new ImageButton(box.x(), box.y(), box.width(), box.height(),
			new WidgetSprites(normal, disabled, focus, disabled), pressed -> action.run(), Component.literal(name));
		button.active = enabled;
		if (tip != null) button.setTooltip(Tooltip.create(Component.literal(tip)));
		return button;
	}

	static void openMods(Screen parent) {
		Minecraft client = Minecraft.getInstance();
		try {
			Class<? extends Screen> type = Class.forName("com.terraformersmc.modmenu.gui.ModsScreen")
				.asSubclass(Screen.class);
			Screen screen;
			try {
				screen = type.getConstructor(Screen.class).newInstance(parent);
			} catch (NoSuchMethodException ignored) {
				screen = type.getConstructor().newInstance();
			}
			client.gui.setScreen(screen);
		} catch (ReflectiveOperationException | ClassCastException | LinkageError unavailable) {
			SystemToast.add(client.gui.toastManager(), MODS_TOAST,
				Component.literal("无法打开模组列表"), Component.literal("请检查是否安装了兼容的 ModMenu。"));
		}
	}
}
