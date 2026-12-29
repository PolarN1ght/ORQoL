package com.orqol.gui;

/** 导航条的一次菜单访问。按界面实例识别来源，首次响应和服务端重新开页有时限，浏览本身不限时。 */
public final class NavigatorRoute<T> {
	private static final long RESPONSE_NANOS = 5_000_000_000L;
	private static final long REOPEN_NANOS = 1_500_000_000L;
	private T parent;
	private T child;
	private T returnedFrom;
	private long deadline;
	private boolean auction;
	private int previewContainerId = -1;
	private long previewDeadline;

	public void begin(T inventory, String command, long now) {
		clear();
		if ("spawn".equals(command) || "realm tp".equals(command)) return;
		parent = inventory;
		auction = "ah".equals(command) || command.startsWith("ah ") || "auctionhouse".equals(command);
		deadline = now + RESPONSE_NANOS;
	}

	public T parent() {
		return parent;
	}

	public void shown(T screen, boolean menu, long now) {
		if (parent == null) return;
		if (screen != child) previewContainerId = -1;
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

	/** 只认当前拍卖页最后一次操作。点击本身不取消返回，预览失败后仍能按 Esc 回背包。 */
	public void slotClicked(T current, int containerId, boolean artPreview, long now) {
		if (!auction || current == null || current != child) return;
		previewContainerId = artPreview ? containerId : -1;
		previewDeadline = now + RESPONSE_NANOS;
	}

	/** 仅服务器为这次预览关窗时放行到世界。玩家主动退出仍走 closeTarget。 */
	public void serverClosing(T current, int containerId, long now) {
		if (previewContainerId > 0 && containerId == previewContainerId && current == child
				&& now - previewDeadline < 0) clear();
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
		auction = false;
		previewContainerId = -1;
	}
}
