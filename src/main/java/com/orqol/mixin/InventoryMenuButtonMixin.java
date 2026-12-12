package com.orqol.mixin;

import com.orqol.gui.CatalogButton;
import com.orqol.gui.OrMenuButton;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在背包界面合成书按钮右边排两个按钮：服务器菜单、物品目录。
 *
 * <p>三个按钮都是 20x18，横向间距固定 1 px（{@link #STEP}），所以站成整齐的一排、底边同高：
 * 合成书按钮在 {@code getRecipeBookButtonPosition()}，服务器菜单在 +21，物品目录在 +42。
 *
 * <p>位置来源和合成书按钮同源，并且每帧在 {@code extractRenderState} 头部重取一次：打开合成书时
 * 整个面板会左移、原版也会把书本按钮一起搬走，在 {@code init} 里取一次会让两个按钮留在原地漂在
 * 世界上。
 */
@Mixin(InventoryScreen.class)
public abstract class InventoryMenuButtonMixin {
	/** 按钮宽度 20 + 1 px 间隙。 */
	@Unique
	private static final int orqol$STEP = 21;

	@Unique
	private ImageButton orqol$menuButton;

	@Unique
	private ImageButton orqol$catalogButton;

	@Inject(method = "init", at = @At("TAIL"))
	private void orqol$addServerMenuButton(CallbackInfo ci) {
		InventoryScreen screen = (InventoryScreen) (Object) this;
		ScreenPosition book = screen.getRecipeBookButtonPosition();
		orqol$menuButton = OrMenuButton.create(book.x() + orqol$STEP, book.y());
		orqol$catalogButton = CatalogButton.create(book.x() + orqol$STEP * 2, book.y());
		screen.addRenderableWidget(orqol$menuButton);
		screen.addRenderableWidget(orqol$catalogButton);
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void orqol$followRecipeBook(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick, CallbackInfo ci) {
		ScreenPosition book = ((InventoryScreen) (Object) this).getRecipeBookButtonPosition();
		int y = book.y();
		if (orqol$menuButton != null) {
			orqol$menuButton.setPosition(book.x() + orqol$STEP, y);
		}
		if (orqol$catalogButton != null) {
			orqol$catalogButton.setPosition(book.x() + orqol$STEP * 2, y);
		}
	}
}
