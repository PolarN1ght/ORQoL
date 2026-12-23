package com.orqol.mixin;

import com.orqol.blocks.OrqolGate;
import com.orqol.client.StreakChestHighlights;
import com.orqol.client.StreakTasks;
import com.orqol.config.OrqolConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerScreen.class)
public abstract class StreakChestMixin implements StreakChestHighlights.View {
	@Unique private boolean orqol$checkedChest;
	@Unique private StreakChestHighlights orqol$highlights;

	@Override
	public StreakChestHighlights orqol$streakHighlights() {
		return orqol$highlights;
	}

	// 原版已经将坐标平移到容器左上角，物品图标和数量会在底色之后绘制。
	@Inject(method = "extractSlots", at = @At("HEAD"))
	private void orqol$streakBackgrounds(GuiGraphicsExtractor graphics, int x, int y, CallbackInfo ci) {
		if (!((Object) this instanceof ContainerScreen screen) || !OrqolConfig.get().streakHudEnabled) return;
		var tasks = StreakTasks.entries();
		if (tasks.isEmpty() || !OrqolGate.isOriginRealms()) return;
		if (!orqol$checkedChest) {
			orqol$checkedChest = true;
			orqol$highlights = StreakChestHighlights.forChest(screen.getMenu(), screen.getTitle().getString());
		}
		if (orqol$highlights != null) orqol$highlights.draw(graphics, screen.getMenu(), tasks);
	}

	// 客户端预测移动（含 Shift 快移）成功时服务端不一定会补发物品包。
	@Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
		at = @At("RETURN"))
	private void orqol$streakLocalChange(CallbackInfo ci) {
		if (orqol$highlights != null) orqol$highlights.invalidate(-1);
	}
}
