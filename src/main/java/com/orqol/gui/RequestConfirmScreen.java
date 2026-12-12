package com.orqol.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 交互请求确认窗：绘制在所有界面之上的浮层（背包、箱子、菜单……），
 * 唯一不显示的情况是 ESC 暂停菜单。
 *
 * <p>不再占用一个 {@code Screen}，因此不会顶掉玩家当前打开的界面；
 * 绘制挂在 {@code Screen#extractRenderStateWithTooltipAndSubtitles} 与
 * {@code Hud#extractRenderState} 的末尾，点击由 {@code MouseHandler#onButton} 前置拦截。
 */
public final class RequestConfirmScreen {
	private static final Identifier FONT = Identifier.fromNamespaceAndPath("minecraft", "crates/purchase");
	private static final char GLYPH = '\uE004';
	private static final int GLYPH_DENY_X = 98;
	private static final int GLYPH_DENY_Y = 114;

	private static final int SLOT = 18;
	private static final int HEAD = 18;
	private static final int PANEL_W = 190;
	private static final int PANEL_H = 52;

	private static final int COL_PANEL = 0xFFC6C6C6;
	private static final int COL_OUTLINE = 0xFF373737;
	private static final int COL_WHITE = 0xFFFFFFFF;
	private static final int COL_TITLE = 0xFF3F3F3F;
	private static final int COL_RED = 0xFFB02E26;

	private static final long LIFETIME_MS = 20_000L;

	private static String title;
	private static String detail;
	private static String acceptCommand;
	private static String denyCommand;
	private static String playerName;
	private static String avatarName;
	private static int[] avatarPixels;
	private static long expiresAt;
	private static boolean expired;
	private static boolean decided;
	private static boolean toastShown;
	private static GateScreen gate;
	private static long blockScreenCloseUntil;

	private RequestConfirmScreen() {
	}

	public static boolean offer(String title, String detail, String acceptCommand, String denyCommand) {
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.player == null || mc.getConnection() == null) {
			return false;
		}
		RequestConfirmScreen.title = title;
		RequestConfirmScreen.detail = detail;
		RequestConfirmScreen.acceptCommand = acceptCommand;
		RequestConfirmScreen.denyCommand = denyCommand;
		playerName = extractName(detail);
		expiresAt = System.currentTimeMillis() + LIFETIME_MS;
		expired = false;
		decided = false;
		toastShown = false;
		avatarName = null;
		avatarPixels = null;
		if (mc.gui != null && mc.gui.screen() == null) {
			gate = new GateScreen();
			mc.gui.setScreen(gate);
		} else {
			gate = null;
		}
		return true;
	}

	public static boolean active() {
		return !decided && !expired && title != null;
	}

	/** 同一次 ESC 的后续 setScreen(null) 也要拦掉。 */
	public static boolean blockScreenCloseNow() {
		return active() || System.currentTimeMillis() < blockScreenCloseUntil;
	}

	public static void holdScreenClose() {
		blockScreenCloseUntil = System.currentTimeMillis() + 250L;
	}

	public static void tick() {
		if (title == null || decided || expired) {
			return;
		}
		Minecraft live = Minecraft.getInstance();
		if (live != null && live.gui != null && live.gui.screen() == null && gate == null
				&& !decided && !expired && title != null) {
			gate = new GateScreen();
			live.gui.setScreen(gate);
		}
		if (System.currentTimeMillis() >= expiresAt) {
			expired = true;
			closeGate();
			if (!toastShown) {
				toastShown = true;
				Minecraft mc = Minecraft.getInstance();
				if (mc != null) {
					mc.execute(() -> {
						try {
							SystemToast.add(mc.gui.toastManager(),
								SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
								Component.literal(title), Component.literal("有人正在找你（点击聊天栏查看）"));
						} catch (Throwable ignored) {
						}
					});
				}
			}
		}
	}

	public static void clear() {
		title = null;
		detail = null;
		acceptCommand = null;
		denyCommand = null;
		playerName = null;
		decided = false;
		expired = false;
	}

	private static String extractName(String detail) {
		if (detail == null || detail.isEmpty()) {
			return "";
		}
		java.util.regex.Matcher after = java.util.regex.Pattern
			.compile("(?i)(?:from|by|invited you to (?:a|the))\\s+([A-Za-z0-9_]{2,16})").matcher(detail);
		if (after.find()) {
			return after.group(1);
		}
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z0-9_]{2,16}").matcher(detail);
		return m.find() ? m.group() : "";
	}

	private static int left(GuiGraphicsExtractor g) {
		return (g.guiWidth() - PANEL_W) / 2;
	}

	private static int top(GuiGraphicsExtractor g) {
		return (g.guiHeight() - PANEL_H) / 2;
	}

	private static int rowY(int top) {
		return top + 20;
	}

	private static int slotX(int left, int index) {
		return left + 10 + index * (SLOT + 1);
	}

	/** 绘制浮层；由 Screen / Hud 的 mixin 在末尾调用。 */
	public static void renderOverlay(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		if (!active()) {
			return;
		}
		try {
			Minecraft mc0 = Minecraft.getInstance();
			g.fill(0, 0, g.guiWidth(), g.guiHeight(), 0x99000000);   // 半透明遮罩，可透视背包
			if (mouseX < 0 && mc0 != null && mc0.mouseHandler != null && mc0.getWindow() != null) {
				mouseX = (int) mc0.mouseHandler.getScaledXPos(mc0.getWindow());
				mouseY = (int) mc0.mouseHandler.getScaledYPos(mc0.getWindow());
			}
			int left = left(g);
			int top = top(g);
			Minecraft mc = Minecraft.getInstance();
			Font f = mc == null ? null : mc.font;

			g.fill(left - 2, top - 2, left + PANEL_W + 2, top + PANEL_H + 2, COL_OUTLINE);
			g.fill(left - 1, top - 1, left + PANEL_W + 1, top + PANEL_H + 1, COL_WHITE);
			g.fill(left, top, left + PANEL_W, top + PANEL_H, COL_PANEL);

			if (f != null) {
				String t = title == null ? "" : title;
				g.text(f, t, left + (PANEL_W - f.width(t)) / 2, top + 6, COL_TITLE, false);
			}

			// 服务器同款字形：红叉 (98,114)、绿钩 (134,114)，各 34×16，用剪裁区分别露出。
			if (f != null) {
				var glyph = Component.literal(String.valueOf(GLYPH)).withStyle(st ->
					st.withFont(new net.minecraft.network.chat.FontDescription.Resource(FONT)));
				int denyX = slotX(left, 1) + 1;
				int tickX = slotX(left, 6) + 1;
				int yAdj = 13;
				g.enableScissor(denyX, rowY(top) - 2, denyX + 34, rowY(top) + SLOT + 2);
				g.text(f, glyph, denyX - 98, rowY(top) - 114 + yAdj, 0xFFFFFFFF, false);
				g.disableScissor();
				g.enableScissor(tickX, rowY(top) - 2, tickX + 34, rowY(top) + SLOT + 2);
				g.text(f, glyph, tickX - 134, rowY(top) - 114 + yAdj, 0xFFFFFFFF, false);
				g.disableScissor();
			}

			// 头像
			try {
				int[] px = avatarPixels;
				if (px == null && !playerName.isEmpty()) {
					avatarName = playerName;
					var profile = net.minecraft.world.item.component.ResolvableProfile.createUnresolved(playerName);
					px = com.orqol.render.avatar.AvatarTextureResolver.resolve(profile);
					avatarPixels = px;   // 同一弹窗只合成一次
				}
				int ox = left + (PANEL_W - 14) / 2;
				int oy = rowY(top) + (SLOT - 14) / 2;
				g.fill(ox - 1, oy - 1, ox + 15, oy + 15, 0xFF000000);
				if (px == null) {
					g.fill(ox, oy, ox + 14, oy + 14, 0xFF8A8A8A);
				} else {
					for (int py = 0; py < 14; py++) {
						for (int pxi = 0; pxi < 14; pxi++) {
							g.fill(ox + pxi, oy + py, ox + pxi + 1, oy + py + 1, px[py * 14 + pxi]);
						}
					}
				}
			} catch (Throwable ignored) {
			}

			if (f != null) {
				long leftMs = Math.max(0, expiresAt - System.currentTimeMillis());
				String s = (leftMs / 1000) + "s";
				g.text(f, s, left + (PANEL_W - f.width(s)) / 2, rowY(top) + SLOT + 4, COL_RED, false);
				if (mc0 != null && mc0.gui != null && mc0.gui.screen() == null) {
					drawCursor(g, mouseX, mouseY);   // 仅无界面时自绘光标；有界面用系统光标
				}
			}
		} catch (Throwable ignored) {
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
	/** 点击浮层；返回 true 表示事件已被消费。 */
	public static boolean handleClick(double mx, double my) {
		if (!active()) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.getWindow() == null) {
		if (mc.gui != null && mc.gui.screen() instanceof net.minecraft.client.gui.screens.PauseScreen) {
			return false;   // ESC 暂停菜单期间不显示、也不接收点击
		}
			return false;
		}
		int w = mc.getWindow().getGuiScaledWidth();
		int h = mc.getWindow().getGuiScaledHeight();
		int left = (w - PANEL_W) / 2;
		int top = (h - PANEL_H) / 2;
		int y = rowY(top);
		if (my >= y && my < y + SLOT) {
			if (mx >= slotX(left, 1) && mx < slotX(left, 3)) {
				decide(false);
				return true;
			}
			if (mx >= slotX(left, 6) && mx < slotX(left, 8)) {
				decide(true);
				return true;
			}
		}
		return false;
	}

	private static void decide(boolean accept) {
		if (decided) {
			return;
		}
		decided = true;
		title = null;
		closeGate();
		Minecraft mc = Minecraft.getInstance();
		String cmd = accept ? acceptCommand : denyCommand;
		if (mc == null) {
			return;
		}
		if (cmd != null && !cmd.isBlank()) {
			mc.execute(() -> {
				if (mc.getConnection() != null) {
					mc.getConnection().sendCommand(cmd.startsWith("/") ? cmd.substring(1) : cmd);
				}
			});
		}
	}

	/** ESC 关闭弹窗：不发送任何命令，当前界面保持不动。 */
	public static void dismiss() {
		if (title == null) {
			return;
		}
		title = null;
		decided = true;
		closeGate();
	}
	/** 关闭“类背包”遮罩界面，回到世界。 */
	private static void closeGate() {
		if (gate == null) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.gui != null && mc.gui.screen() == gate) {
			mc.gui.setScreen(null);
		}
		gate = null;
	}

	/** 无界面时用这个轻量 Screen：释放鼠标、锁住视角，系统光标可见。 */
	public static final class GateScreen extends net.minecraft.client.gui.screens.Screen {
		GateScreen() {
			super(Component.empty());
		}

		@Override
		public boolean isPauseScreen() {
			return false;
		}

		@Override
		public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
			// 画面由 RequestConfirmScreen.renderOverlay 统一绘制
		}

		@Override
		public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubled) {
			return true;   // 点击由浮层接管
		}

		@Override
		public void onClose() {
			RequestConfirmScreen.title = null;
			RequestConfirmScreen.decided = true;
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.gui != null && mc.gui.screen() == this) {
				mc.gui.setScreen(null);
			}
			gate = null;
		}
	}
	/** 由 ESC 暂停菜单调用：暂停时不显示浮层。 */
	public static boolean isPausedScreen(Object screen) {
		return screen instanceof net.minecraft.client.gui.screens.PauseScreen;
	}
}
