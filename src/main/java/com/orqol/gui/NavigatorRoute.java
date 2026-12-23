package com.orqol.gui;

/** 导航条的一次菜单访问。按界面实例识别来源，首次响应和服务端重新开页有时限，浏览本身不限时。 */
public final class NavigatorRoute<T> {
	private static final long RESPONSE_NANOS = 5_000_000_000L;
	private static final long REOPEN_NANOS = 1_500_000_000L;
	private T parent;
	private T child;
	private T returnedFrom;
	private long deadline;

	public void begin(T inventory, String command, long now) {
		clear();
		if ("spawn".equals(command) || "realm tp".equals(command)) return;
		parent = inventory;
		deadline = now + RESPONSE_NANOS;
	}

	public T parent() {
		return parent;
	}

	public void shown(T screen, boolean menu, long now) {
		if (parent == null) return;
		if (screen == parent && child != null) {
			// 拍卖行等可能在关闭子页后由服务器再次打开上一页。
			returnedFrom = child;
			child = null;
			deadline = now + REOPEN_NANOS;
		} else if (screen == null || (child == null && now - deadline >= 0)) {
			clear();
		} else if (screen != parent) {
			if (!menu) {
				clear();
				return;
			}
			child = screen;
			returnedFrom = null;
		}
	}

	public T closeTarget(T current) {
		return current != null && current == child ? parent : null;
	}

	public boolean awaitingMenu(T current, long now) {
		return current != null && current == parent && child == null && now - deadline < 0;
	}

	public boolean returned(T closed, T current) {
		return closed != null && closed == returnedFrom && current == parent;
	}

	public void clear() {
		parent = child = returnedFrom = null;
	}
}
