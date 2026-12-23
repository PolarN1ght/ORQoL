package com.orqol.mixin;

import com.orqol.BuildInfo;
import com.orqol.blocks.OrqolGate;
import com.orqol.config.OrqolConfig;
import com.orqol.gui.NavigatorBarWidget;
import com.orqol.gui.NavigatorButtons;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 背包下方的导航条随配方书展开和 GUI 尺寸变化移动。 */
@Mixin(InventoryScreen.class)
public abstract class InventoryMenuButtonMixin {
	@Unique
	private NavigatorBarWidget orqol$navigatorBar;

	@Inject(method = "init", at = @At("TAIL"))
	private void orqol$addNavigatorBar(CallbackInfo ci) {
		if (!orqol$showNavigatorBar()) {
			orqol$navigatorBar = null;
			return;
		}
		InventoryScreen screen = (InventoryScreen) (Object) this;
		orqol$navigatorBar = new NavigatorBarWidget();
		orqol$positionNavigatorBar(screen);
		screen.addRenderableWidget(orqol$navigatorBar);
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void orqol$followRecipeBook(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick, CallbackInfo ci) {
		if (orqol$navigatorBar != null) {
			orqol$positionNavigatorBar((InventoryScreen) (Object) this);
		}
	}

	@Unique
	private static boolean orqol$showNavigatorBar() {
		OrqolConfig config = OrqolConfig.get();
		if (!config.inventoryNavigator || config.safeMode) {
			return false;
		}
		if (OrqolGate.isOriginRealms()) {
			return true;
		}
		// 开发版可在单机检查界面：-Dorqol.testNavigator=true；发行版忽略这个开关。
		return !BuildInfo.release() && Boolean.getBoolean("orqol.testNavigator");
	}

	@Unique
	private void orqol$positionNavigatorBar(InventoryScreen screen) {
		ScreenPosition book = screen.getRecipeBookButtonPosition();
		orqol$navigatorBar.setPosition(NavigatorButtons.left(book.x(), screen.width),
			NavigatorButtons.top(book.y(), screen.height));
	}
}
