package com.orqol.gui;

/**
 * Minecraft 26.3 的鼠标按键编号（SDL 编号），供 OR+ 自己的点击处理统一使用。
 *
 * <p>26.3 把鼠标事件换成了 SDL 的 button 值：左键 1、中键 2、右键 3。原版
 * {@code AbstractWidget.isValidClickButton} 也只接受 1（左键）；{@code MouseHandler.onButton}
 * 分别用 1/2/3 设置 {@code isLeftPressed/isMiddlePressed/isRightPressed}。这里集中成常量，
 * 避免再把 GLFW 的 0/1 习惯带进来（8.7.6 的导航条与两个自绘按钮曾因此把左键当右键、右键无反应）。
 *
 * <p>纯逻辑类，不引用 Minecraft 类型，可供不启动客户端的自测调用。
 */
public final class MouseButtons {
	public static final int LEFT = 1;
	public static final int MIDDLE = 2;
	public static final int RIGHT = 3;

	private MouseButtons() {
	}

	public static boolean isLeft(int button) {
		return button == LEFT;
	}

	public static boolean isMiddle(int button) {
		return button == MIDDLE;
	}

	public static boolean isRight(int button) {
		return button == RIGHT;
	}
}
