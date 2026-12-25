package com.orqol.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.orqol.OrQol;
import com.orqol.client.AuctionQuickList;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 背包底部的完整分组按钮条。每种焦点状态只绘制一张原尺寸贴图。 */
public final class NavigatorBarWidget extends AbstractWidget {
	private static final Identifier BAR_TEXTURE =
		OrQol.id("textures/gui/sprites/inventory/bar.png");

	public NavigatorBarWidget() {
		super(0, 0, NavigatorButtons.BAR_WIDTH, NavigatorButtons.BAR_HEIGHT,
			Component.literal(MenuText.tr("Origin Realms 导航栏（12 按钮）")));
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick) {
		var slot = NavigatorButtons.slotAt(mouseX - getX(), mouseY - getY());
		Identifier frame = slot == null ? BAR_TEXTURE :
			OrQol.id("textures/gui/sprites/inventory/" + slot.hoverTexture() + ".png");
		graphics.blit(RenderPipelines.GUI_TEXTURED, frame, getX(), getY(),
			0.0F, 0.0F, NavigatorButtons.BAR_WIDTH, NavigatorButtons.BAR_HEIGHT,
			NavigatorButtons.BAR_WIDTH, NavigatorButtons.BAR_HEIGHT);
		if (slot == null) return;
		graphics.requestCursor(CursorTypes.POINTING_HAND);
		showTooltip(graphics, slot, mouseX, mouseY);
	}

	/** 第一行白色标题，其余灰色说明；说明里带具体命令。 */
	private void showTooltip(GuiGraphicsExtractor graphics, NavigatorButtons.Slot hovered,
			int mouseX, int mouseY) {
		List<Component> lines = new ArrayList<>();
		lines.add(Component.literal(MenuText.tr(hovered.title())).withColor(0xFFFFFFFF));
		for (String detail : hovered.details(OrqolConfig.get().auctionQuickList)) {
			lines.add(Component.literal(MenuText.tr(detail)).withColor(0xFFA0A0A0));
		}
		graphics.setTooltipForNextFrame(Minecraft.getInstance().font, lines, Optional.empty(),
			mouseX, mouseY);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (!this.active || !this.visible) {
			return false;
		}
		NavigatorButtons.Slot slot = NavigatorButtons.slotAt(
			(int) event.x() - getX(), (int) event.y() - getY());
		if (slot == null) {
			return false;
		}

		boolean modified = event.hasShiftDown() || (slot == NavigatorButtons.Slot.AUCTION
			&& MouseButtons.isRight(event.button()) && sneakKeyHeld());
		NavigatorButtons.Action action = NavigatorButtons.clickAction(event.button(), slot, modified,
			OrqolConfig.get().auctionQuickList);
		if (action == null) {
			return false;
		}

		// 右键点了没有动作的按钮也吃掉，别让点击穿透到背包/世界。
		if (action.kind() != NavigatorButtons.Kind.NONE) {
			playDownSound(Minecraft.getInstance().getSoundManager());
			run(action);
		}
		return true;
	}

	// 打开背包后游戏会释放移动按键，改绑的潜行键需要读取实际按下状态。
	private static boolean sneakKeyHeld() {
		var binding = Minecraft.getInstance().options.keyShift;
		if (binding.isUnbound()) return false;
		var key = InputConstants.getKey(binding.saveString());
		return key.getType() == InputConstants.Type.KEYBOARD && key.getValue() >= 0
			&& InputConstants.isKeyDown(key.getValue());
	}

	private void run(NavigatorButtons.Action action) {
		Minecraft minecraft = Minecraft.getInstance();
		if (action.kind() == NavigatorButtons.Kind.OPEN_QUICK_LIST) {
			AuctionQuickList.requestFromInventory(minecraft);
			return;
		}
		if (action.kind() == NavigatorButtons.Kind.OPEN_CATALOG_SEARCH) {
			openSearch(minecraft, InventorySearchScreen.Mode.CATALOG);
			return;
		}
		if (action.kind() == NavigatorButtons.Kind.OPEN_AUCTION_SEARCH) {
			openSearch(minecraft, InventorySearchScreen.Mode.ITEM);
			return;
		}
		if (action.kind() == NavigatorButtons.Kind.OPEN_SOCIAL_SEARCH) {
			openSearch(minecraft, InventorySearchScreen.Mode.USER);
			return;
		}
		NavigatorReturn.send(minecraft, action.command());
	}

	private void openSearch(Minecraft minecraft, InventorySearchScreen.Mode mode) {
		if (minecraft.gui == null || minecraft.gui.screen() == null) {
			return;
		}
		minecraft.gui.setScreen(new InventorySearchScreen(minecraft.gui.screen(), mode));
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		this.defaultButtonNarrationText(output);
	}
}
