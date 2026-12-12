package com.orqol.mixin;

import com.orqol.client.TooltipScanner;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Any screen opening triggers a text scan.
 *
 * <p>Container screens already reach {@link TooltipScanner} through the packet hooks, but the custom
 * panels Origin Realms draws itself (achievements, shop pages) may never send container packets, and
 * no command can be typed while they are open. Scanning when the screen opens needs no input from the
 * player at all.
 *
 * <p>26.3 keeps the current screen in {@code Gui} ({@code gui.screen()}), not in {@code Minecraft}, so
 * the hook lives here.
 */
@Mixin(Gui.class)
public abstract class GuiSetScreenMixin {

	/**
	 * 邀请弹窗活动时，任何“关闭当前界面”的请求都先被我们接管：
	 * 关掉弹窗本身并保持当前界面（背包/箱子）不关，而不是让 ESC 把背包关掉。
	 */
	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
	private void orqol$popupKeepScreen(Screen screen, CallbackInfo ci) {
		if (screen != null || !com.orqol.gui.RequestConfirmScreen.active()) {
			return;
		}
		net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
		Screen current = mc == null || mc.gui == null ? null : mc.gui.screen();
		if (current == null || current instanceof com.orqol.gui.RequestConfirmScreen.GateScreen) {
			return;
		}
		com.orqol.gui.RequestConfirmScreen.dismiss();
		ci.cancel();
	}

	@Inject(method = "setScreen", at = @At("HEAD"))
	private void orqol$scanOnScreenOpen(Screen screen, CallbackInfo ci) {
		// The music importer sends one composer click at a time and treats a redrawn dialog as the
		// acknowledgement; this counter is the only signal it needs.
		com.orqol.music.MusicImport.bumpScreenEpoch();
		if (screen != null) {
			TooltipScanner.requestScan();
			// 提交清单只在界面打开时补扫几次，不做常态轮询（省掉每秒遍历几十个槽位取名字/lore）。
			com.orqol.client.StreakTasks.onScreenOpened(screen);
		}
		// No command can be typed while a menu is open, so the only moment a "what is in this screen"
		// report can be taken is the moment the screen appears. Development builds only: the release
		// jar must not write a paragraph per menu into the player's log.
		if (screen != null && !com.orqol.BuildInfo.release()) {
			// Even when the dump below has nothing to say, the class name is the answer to "which
			// drawing path owns this panel" — Origin Realms' avatar grids are not container screens,
			// so without this line a missing-head report cannot be traced to a renderer.
			com.orqol.OrQol.LOGGER.info("[ORQoL] screen {} super={} menu={}",
				screen.getClass().getName(), screen.getClass().getSuperclass().getName(),
				(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container)
					? container.getMenu().getClass().getSimpleName() : "-");
			com.orqol.music.MusicProbe.onScreen(screen);
			for (String line : com.orqol.client.DialogDump.lines(screen)) {
				com.orqol.OrQol.LOGGER.info("[ORQoL] ui {}", line);
			}
			// Items usually arrive after the screen opens, so the list above is empty exactly for the
			// server panels that matter; re-dump once the packet has landed.
			com.orqol.client.DialogDump.scheduleDump(screen);
		}
	}
}
