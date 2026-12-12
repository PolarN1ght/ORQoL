package com.orqol.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The server menu button that sits to the right of the recipe book button.
 *
 * <p>It is a vanilla {@link ImageButton} wearing two 20x18 sprites built by
 * `tools/or_menu_button_sprite.py`, which copy the recipe book button: 1px black outline, 1px bevel
 * and a fill that matches the inventory panel, so the button reads as "no box" until it is hovered.
 * That is also why it is an {@code ImageButton} and not a normal button - a normal button face is far
 * heavier than anything else on that panel.
 *
 * <p>Origin Realms' menus are server driven, so pressing it cannot open a client screen: it sends the
 * server's own help command {@code /?}（原先发 {@code /navigator}，用户要求改成 {@code /?}，
 * 因为 {@code /?} 打开的是服务器总菜单）。
 */
public final class OrMenuButton {
	private static final int WIDTH = 20;
	private static final int HEIGHT = 18;
	private static final WidgetSprites SPRITES = new WidgetSprites(
		Identifier.fromNamespaceAndPath("orqol", "icon/or_menu"),
		Identifier.fromNamespaceAndPath("orqol", "icon/or_menu_highlighted"));

	private OrMenuButton() {
	}

	public static ImageButton create(int x, int y) {
		ImageButton button = new ImageButton(x, y, WIDTH, HEIGHT, SPRITES, pressed -> {
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft.player == null || minecraft.getConnection() == null) {
				return;
			}
			ImageButton.playButtonClickSound(minecraft.getSoundManager());
			minecraft.getConnection().sendCommand("?");
		});
		button.setTooltip(Tooltip.create(Component.literal("打开服务器菜单"),
			Component.literal("/?")));
		return button;
	}
}
