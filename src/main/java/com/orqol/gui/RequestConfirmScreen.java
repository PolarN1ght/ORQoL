package com.orqol.gui;

import com.orqol.gui.DialogLayout.Box;
import com.orqol.gui.DialogUi.Tone;
import com.orqol.render.avatar.AvatarTextureResolver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.ResolvableProfile;

/** 邀请叠在原界面上。只有点接受才能发送命令，忽略和 Esc 仅关闭本地浮层。 */
public final class RequestConfirmScreen {
	private static Invitation current;
	private static int[] avatarPixels;
	private static long retryAvatarAt;
	private static GateScreen gate;

	private RequestConfirmScreen() {}

	public static void offer(String title, String raw, String description, String acceptCommand) {
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.player == null || mc.getConnection() == null || acceptCommand.isBlank()) return;
		current = new Invitation(title, Invitation.senderOf(raw), description, acceptCommand,
			System.currentTimeMillis() + Invitation.LIFETIME_MS);
		avatarPixels = null;
		retryAvatarAt = 0;
		ensureGate(mc);
	}

	// 连续收到邀请时复用当前 GateScreen，避免最后一次关闭后鼠标仍被空界面占用。
	private static void ensureGate(Minecraft mc) {
		if (mc.gui != null && mc.gui.screen() == null) {
			gate = new GateScreen();
			mc.gui.setScreen(gate);
		}
	}

	public static boolean active() {
		return current != null;
	}

	public static boolean isPausedScreen(Object screen) {
		return screen instanceof PauseScreen || screen instanceof BeyondPauseScreen;
	}

	public static boolean visible() {
		if (!active()) return false;
		Minecraft mc = Minecraft.getInstance();
		return mc != null && mc.gui != null && !isPausedScreen(mc.gui.screen());
	}

	public static void tick() {
		Invitation request = current;
		if (request == null) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.player == null || mc.getConnection() == null) {
			clear();
		} else if (request.remaining(System.currentTimeMillis()) == 0) {
			dismiss();
			SystemToast.add(mc.gui.toastManager(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
				Component.literal(request.title()), Component.literal("弹窗已收起，可在聊天栏查看"));
		} else {
			ensureGate(mc);
		}
	}

	public static void clear() {
		dismiss();
	}

	public static void renderOverlay(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Invitation request = current;
		if (request == null || !visible()) return;
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		if (mouseX < 0 && mc.mouseHandler != null && mc.getWindow() != null) {
			mouseX = (int) mc.mouseHandler.getScaledXPos(mc.getWindow());
			mouseY = (int) mc.mouseHandler.getScaledYPos(mc.getWindow());
		}
		var layout = DialogLayout.request(g.guiWidth(), g.guiHeight());
		long now = System.currentTimeMillis();
		int seconds = request.seconds(now);
		g.nextStratum();
		g.fill(0, 0, g.guiWidth(), g.guiHeight(), 0x99000000);
		DialogUi.panel(g, font, layout.panel(), request.title(), false);
		DialogUi.icon(g, layout.panel(), NavigatorButtons.Slot.SOCIAL);
		DialogUi.label(g, font, layout.timer(), seconds + " 秒", seconds <= 5 ? 0xFFFFB28E : 0xFFE3E3E3, true);
		drawAvatar(g, font, layout.avatar(), request.sender(), now);
		DialogUi.label(g, font, layout.name(), request.sender().isEmpty() ? "玩家名见聊天栏" : request.sender(),
			DialogUi.INK, false);
		DialogUi.label(g, font, layout.detail(), request.description(), DialogUi.MUTED, false);

		Box track = layout.progress();
		DialogUi.fill(g, track, 0xFF939393);
		int length = request.progress(track.w(), now);
		if (length > 0) DialogUi.fill(g, track.at(0, 0, length, track.h()), seconds <= 5 ? 0xFFBF4A48 : 0xFF368EC9);
		DialogUi.button(g, font, layout.ignore(), "忽略", Tone.GRAY, layout.ignore().contains(mouseX, mouseY));
		DialogUi.button(g, font, layout.accept(), "接受", seconds > 0 ? Tone.GREEN : Tone.DISABLED,
			layout.accept().contains(mouseX, mouseY));
		if (mc.gui.screen() == null) drawCursor(g, mouseX, mouseY);
	}

	private static void drawAvatar(GuiGraphicsExtractor g, Font font, Box b, String name, long now) {
		if (!name.isEmpty() && avatarPixels == null && now >= retryAvatarAt) {
			retryAvatarAt = now + 1000;
			try {
				avatarPixels = AvatarTextureResolver.resolve(ResolvableProfile.createUnresolved(name));
			} catch (RuntimeException ignored) {
				// 离线或头像加载失败时，仍然显示玩家名和操作按钮。
			}
		}
		DialogUi.fill(g, b, DialogUi.BLACK);
		DialogUi.fill(g, b.inset(1), DialogUi.WHITE);
		DialogUi.fill(g, b.inset(2), 0xFF636363);
		if (avatarPixels == null || avatarPixels.length < 196) {
			DialogUi.label(g, font, b, name.isEmpty() ? "?" : name.substring(0, 1), DialogUi.WHITE, true);
			return;
		}
		for (int i = 0; i < 196; i++) {
			int x = b.x() + 2 + i % 14, y = b.y() + 2 + i / 14;
			g.fill(x, y, x + 1, y + 1, avatarPixels[i]);
		}
	}

	private static void drawCursor(GuiGraphicsExtractor g, int mx, int my) {
		if (mx < 0 || my < 0) {
			return;
		}
		for (int i = 0; i < 11; i++) {
			int w = 1 + i / 2;
			g.fill(mx, my + i, mx + w + 1, my + i + 1, 0xFF000000);
		}
		for (int i = 0; i < 11; i++) {
			int w = 1 + i / 2;
			g.fill(mx, my + i, mx + w, my + i + 1, 0xFFFFFFFF);
		}
	}

	/** 弹窗打开时屏蔽下层点击，避免误操作背包。 */
	public static boolean handleClick(double mx, double my, int button) {
		if (!visible()) return false;
		Minecraft mc = Minecraft.getInstance();
		var window = mc.getWindow();
		var layout = DialogLayout.request(window.getGuiScaledWidth(), window.getGuiScaledHeight());
		Invitation request = current;
		switch (request.action(layout, mx, my, button, System.currentTimeMillis())) {
			case NONE -> { }
			case IGNORE -> dismiss();
			case ACCEPT -> {
				dismiss();
				String command = request.accept();
				if (mc.getConnection() != null) {
					mc.getConnection().sendCommand(command.startsWith("/") ? command.substring(1) : command);
				}
			}
		}
		return true;
	}

	public static void dismiss() {
		current = null;
		avatarPixels = null;
		GateScreen previous = gate;
		gate = null;
		if (previous == null) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.gui != null && mc.gui.screen() == previous) mc.gui.setScreen(null);
	}

	/** 只有原来没有界面时才用它释放光标。 */
	public static final class GateScreen extends Screen {
		GateScreen() { super(Component.empty()); }

		@Override
		public boolean isPauseScreen() { return false; }

		@Override
		public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
			// 在所有屏幕共用的最后一层绘制。
		}

		@Override
		public void onClose() { dismiss(); }
	}
}
