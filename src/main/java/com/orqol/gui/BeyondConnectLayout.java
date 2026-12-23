package com.orqol.gui;

/** 连接、断开和地址编辑共用的字标与状态区域。 */
public final class BeyondConnectLayout {
	public static final int DESIGN_WIDTH = 640;
	public static final int DESIGN_HEIGHT = 360;

	public record Box(int x, int y, int width, int height) {
	}

	public record ConnectLayout(Box brandLogo, Box brandUrl, Box throbber, Box walking,
			Box disconnect, Box tips) {
	}

	public record DisconnectedLayout(Box brandLogo, Box brandUrl, Box text,
			Box changeIp, Box back) {
	}

	private static final Box BRAND_LOGO = new Box(272, 8, 96, 48);
	private static final Box BRAND_URL = new Box(284, 340, 71, 8);
	private static final Box THROBBER = new Box(295, 155, 50, 50);
	private static final Box WALKING = new Box(288, 148, 65, 65);
	private static final Box DISCONNECT = new Box(270, 223, 100, 20);
	private static final Box TIPS = new Box(195, 253, 250, 50);
	private static final Box ERROR_TEXT = new Box(1, 143, 639, 67);
	private static final Box CHANGE_IP = new Box(220, 211, 98, 26);
	private static final Box BACK = new Box(322, 211, 98, 26);

	private BeyondConnectLayout() {
	}

	/** 仅接管读写世界的消息，不影响其它通用提示或启动早期的资源初始化。 */
	public static boolean isWorldMessage(String key) {
		return switch (key) {
			case "menu.savingLevel", "selectWorld.data_read", "selectWorld.resource_load",
				"dataPack.validation.working" -> true;
			default -> false;
		};
	}

	public static float scale(int screenWidth, int screenHeight) {
		return Math.min(screenWidth / (float) DESIGN_WIDTH, screenHeight / (float) DESIGN_HEIGHT);
	}

	public static ConnectLayout connect(int screenWidth, int screenHeight) {
		float scale = scale(screenWidth, screenHeight);
		float left = screenWidth / 2.0F - DESIGN_WIDTH * scale / 2.0F;
		float top = screenHeight / 2.0F - DESIGN_HEIGHT * scale / 2.0F;
		return new ConnectLayout(
			scale(BRAND_LOGO, left, top, scale),
			scale(BRAND_URL, left, top, scale),
			scale(THROBBER, left, top, scale),
			scale(WALKING, left, top, scale),
			scale(DISCONNECT, left, top, scale),
			scale(TIPS, left, top, scale));
	}

	public static DisconnectedLayout disconnected(int screenWidth, int screenHeight) {
		float scale = scale(screenWidth, screenHeight);
		float left = screenWidth / 2.0F - DESIGN_WIDTH * scale / 2.0F;
		float top = screenHeight / 2.0F - DESIGN_HEIGHT * scale / 2.0F;
		return new DisconnectedLayout(
			scale(BRAND_LOGO, left, top, scale),
			scale(BRAND_URL, left, top, scale),
			scale(ERROR_TEXT, left, top, scale),
			scale(CHANGE_IP, left, top, scale),
			scale(BACK, left, top, scale));
	}

	private static Box scale(Box box, float left, float top, float scale) {
		return new Box(
			Math.round(left + box.x() * scale),
			Math.round(top + box.y() * scale),
			Math.max(1, Math.round(box.width() * scale)),
			Math.max(1, Math.round(box.height() * scale)));
	}
}
