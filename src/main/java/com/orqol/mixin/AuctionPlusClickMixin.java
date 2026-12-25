package com.orqol.mixin;

import com.orqol.client.AuctionQuickList;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 拍卖界面的「+」格子：左键点它时不走服务端的默认点击，而是打开 OR+ 的快速上架窗口。
 *
 * <p>按槽位里的物品认（{@code custom/ui/auction_house/listing_add} 的 custom_model_data），
 * 不按坐标：拍卖界面每次重开、换页、缩放，背景字形都会重排，坐标不可靠。
 */
@Mixin(AbstractContainerScreen.class)
public abstract class AuctionPlusClickMixin {
	@Shadow
	protected int leftPos;

	@Shadow
	protected int topPos;

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$auctionPlus(MouseButtonEvent event, boolean doubled, CallbackInfoReturnable<Boolean> cir) {
		// 26.3 的窗口是 SDL：左键 = 1（不是老版本的 0）。
		if (event == null || !com.orqol.gui.MouseButtons.isLeft(event.button())) {
			return;
		}
		if (!com.orqol.config.OrqolConfig.get().auctionQuickList) {
			return;
		}
		AbstractContainerMenu menu;
		try {
			menu = ((AbstractContainerScreen<?>) (Object) this).getMenu();
		} catch (Throwable t) {
			return;
		}
		if (menu == null || menu instanceof net.minecraft.world.inventory.InventoryMenu) {
			return;
		}
		double mx = event.x();
		double my = event.y();
		for (Slot slot : menu.slots) {
			if (slot == null || slot.getItem().isEmpty()) {
				continue;
			}
			int x = leftPos + slot.x;
			int y = topPos + slot.y;
			if (mx < x || mx >= x + 16 || my < y || my >= y + 16) {
				continue;
			}
			if (AuctionQuickList.isPlusItem(slot.getItem())) {
				cir.setReturnValue(true);
				AuctionQuickList.requestOpen((AbstractContainerScreen<?>) (Object) this);
				return;
			}
		}
	}
}
