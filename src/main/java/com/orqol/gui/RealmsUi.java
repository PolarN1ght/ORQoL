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
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** 菜单共享的图集按钮与完整贴图。纯图标与徽标共用。 */
final class RealmsUi {
	static final Identifier LOGO = OrQol.id("textures/gui/sprites/realms/logo.png");
	private static final Identifier[] POSTERS = RealmsPosters.PATHS.stream().map(RealmsUi::texture).toArray(Identifier[]::new);
	private static final RealmsPosters ROTATION = new RealmsPosters(new Random());
	private static final Set<Identifier> RETIRED = new HashSet<>();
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

	static void transitionBackground(GuiGraphicsExtractor graphics, int width, int height) {
		poster(graphics, width, height, 0xC0000000, true);
	}

	static void background(GuiGraphicsExtractor graphics, int width, int height, int shade) {
		poster(graphics, width, height, shade, false);
	}

	private static void poster(GuiGraphicsExtractor graphics, int width, int height, int shade, boolean loading) {
		Minecraft client = Minecraft.getInstance();
		boolean reloading = client.gui.overlay() instanceof LoadingOverlay;
		// 原版淡出时会先画底下的菜单，再画加载层。两次绘制必须认作同一个阶段。
		int old = ROTATION.current();
		ROTATION.update(Util.getMillis(), loading || (reloading && BeyondLoadingOverlay.enabled()));
		int current = ROTATION.current();
		if (old != current) RETIRED.add(POSTERS[old]);
		// 让原版按需加载。资源重载完成后再释放退场贴图，避免整套海报常驻显存。
		if (!reloading && !RETIRED.isEmpty()) {
			RETIRED.remove(POSTERS[current]);
			for (Identifier id : RETIRED) client.getTextureManager().release(id);
			RETIRED.clear();
		}
		Box box = RealmsCanvas.cover(width, height);
		draw(graphics, POSTERS[current], box);
		if (ROTATION.alpha() > 0) {
			graphics.blit(RenderPipelines.GUI_TEXTURED, POSTERS[ROTATION.next()], box.x(), box.y(), 0f, 0f,
				box.width(), box.height(), 1, 1, 1, 1, (ROTATION.alpha() << 24) | 0xFFFFFF);
		}
		if (shade != 0) graphics.fill(0, 0, width, height, shade);
	}

	static ImageButton button(Box box, String art, String name, Runnable action, String tip) {
		return button(box, art, name, action, tip, true);
	}

	static ImageButton button(Box box, String art, String name, Runnable action, String tip, boolean enabled) {
		boolean icon = art.equals("logo") || art.equals("home/back") || art.equals("home/help")
			|| art.equals("pause/link") || art.equals("pause/profile") || art.equals("pause/social") || art.equals("pause/mods");
		String path = (MenuText.english() && !icon ? "realms/en/" : "realms/") + art;
		Identifier normal = OrQol.id(path);
		Identifier focus = art.equals("logo") ? normal : OrQol.id(path + "_hover");
		Identifier disabled = enabled ? normal : OrQol.id(path + "_disabled");
		ImageButton button = new ImageButton(box.x(), box.y(), box.width(), box.height(),
			new WidgetSprites(normal, disabled, focus, disabled), pressed -> action.run(), Component.literal(MenuText.tr(name)));
		button.active = enabled;
		if (tip != null) button.setTooltip(Tooltip.create(Component.literal(MenuText.tr(tip))));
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
				Component.literal(MenuText.tr("无法打开模组列表")), Component.literal(MenuText.tr("请检查是否安装了兼容的 ModMenu。")));
		}
	}
}
