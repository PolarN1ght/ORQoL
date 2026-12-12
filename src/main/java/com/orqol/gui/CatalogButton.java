package com.orqol.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 合成台界面里、合成书按钮正下方的「物品目录」按钮。
 *
 * <p>外形与旁边的合成书按钮一致（20x18，用服务端材质包 CozyUI 的 {@code recipe_book/button} 书本图），
 * 所以两个按钮叠在一起是一套；位置由 {@code CraftingScreen#getRecipeBookButtonPosition()} 每帧推出，
 * 打开合成书、面板左移或改 GUI 缩放时都跟着走。
 *
 * <p>目录是服务端界面，客户端没有对应 Screen，所以按下就是发服务端自己的命令 {@code /catalog}。
 */
public final class CatalogButton {
	private static final int WIDTH = 20;
	private static final int HEIGHT = 18;
	private static final WidgetSprites SPRITES = new WidgetSprites(
		Identifier.fromNamespaceAndPath("orqol", "icon/catalog"),
		Identifier.fromNamespaceAndPath("orqol", "icon/catalog_highlighted"));

	private CatalogButton() {
	}

	public static ImageButton create(int x, int y) {
		ImageButton button = new ImageButton(x, y, WIDTH, HEIGHT, SPRITES, pressed -> {
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft.player == null || minecraft.getConnection() == null) {
				return;
			}
			ImageButton.playButtonClickSound(minecraft.getSoundManager());
			minecraft.getConnection().sendCommand("catalog");
		});
		button.setTooltip(Tooltip.create(Component.literal("打开物品目录"),
			Component.literal("/catalog")));
		return button;
	}
}
