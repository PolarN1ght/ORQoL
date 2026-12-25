package com.orqol.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 服务器关闭容器时，客户端默认会 {@code gui.setScreen(null)}，把快速上架窗口一起关掉。
 *
 * <p>快速上架窗口打开期间，后台正在逐层关闭拍卖行那套服务器 GUI（每关一层服务端都会回一个
 * {@code ClientboundContainerClosePacket}），这些回包不能把我们自己的窗口关掉——只重置菜单，
 * 窗口留在原处。玩家自己按 ESC 关窗口走的是 {@code Screen#onClose}，不受这里影响。
 */
@Mixin(LocalPlayer.class)
public abstract class QuickListContainerCloseMixin {
	@ModifyArg(method = "clientSideCloseContainer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/Gui;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"), index = 0)
	private Screen orqol$navigatorCloseTarget(Screen original) {
		return com.orqol.gui.NavigatorReturn.closeTarget((LocalPlayer) (Object) this, original);
	}

	@Inject(method = "clientSideCloseContainer", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$keepQuickListWindow(CallbackInfo ci) {
		if (!com.orqol.gui.AuctionListScreen.blocksContainerScreens()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null && minecraft.player != null) {
			minecraft.player.containerMenu = minecraft.player.inventoryMenu;
		}
		ci.cancel();
	}
}
