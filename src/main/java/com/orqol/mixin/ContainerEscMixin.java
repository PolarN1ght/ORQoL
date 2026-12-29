package com.orqol.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.orqol.crafting.RecipeLookup;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 容器界面（背包/箱子/商店）里：邀请弹窗打开时，ESC 先关弹窗，不关容器界面。 */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerEscMixin {
	// 槽位锁放行后、原版预测点击移走物品前，记录拍卖行画作预览。
	@Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;handleContainerInput(IIILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V"))
	private void orqol$navigatorClick(Slot slot, int index, int button, ContainerInput input, CallbackInfo ci) {
		com.orqol.gui.NavigatorReturn.slotClicked((AbstractContainerScreen<?>) (Object) this, slot, button, input);
	}

	// 26.3 在 LocalPlayer.closeContainer 和悬停清理后还会调用一次 Screen.onClose。
	// 若第一次关闭已回到原背包，跳过第二次 setScreen(null)。
	@Inject(method = "onClose", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/screens/Screen;onClose()V"), cancellable = true)
	private void orqol$keepReturnedInventory(CallbackInfo ci) {
		if (com.orqol.gui.NavigatorReturn.returnedFrom((AbstractContainerScreen<?>) (Object) this)) ci.cancel();
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void orqol$recipeNotice(GuiGraphicsExtractor graphics, int x, int y, float tick, CallbackInfo ci) {
		RecipeLookup.feedback((AbstractContainerScreen<?>) (Object) this, graphics);
	}

	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$containerEsc(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (event == null || !event.isEscape()) {
			return;
		}
		if (com.orqol.gui.RequestConfirmScreen.visible()) {
			com.orqol.gui.RequestConfirmScreen.dismiss();
			cir.setReturnValue(true);
		}
	}
}
