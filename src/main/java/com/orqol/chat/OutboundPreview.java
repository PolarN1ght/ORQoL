package com.orqol.chat;

import com.orqol.lang.ChatAi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;

/**
 * 出站预翻译的共享状态：聊天框里输入中文后自动向 AI 要一份英文候选，
 * 面板显示在输入框上方，TAB 采用（写回输入框），回车则交给 OR+ 的出站接缝直接发送。
 *
 * <p>状态放在这里是为了让「绘制」与「按键」两个 mixin 共用同一份数据。
 */
public final class OutboundPreview {
	private static String preview;
	private static String previewSource;
	private static String pendingSource;
	private static long pendingSince;
	private static boolean busy;
	private static long busySince;
	private static int panelX, panelY, panelW, panelH;

	private OutboundPreview() {
	}

	public static void tick(ChatScreen screen, String value) {
		if (value == null || value.isBlank()) {
			clear();
			return;
		}
		if (preview != null && value.equals(previewSource)) {
			return;
		}
		if (busy) {
			// 网络/限流异常时回调可能永远不来：8 秒后强制解锁，避免一直转圈。
			if (System.currentTimeMillis() - busySince > 8000L) {
				busy = false;
				pendingSource = value;
				pendingSince = System.currentTimeMillis();
			}
			return;
		}
		if (!containsCjk(value)) {
			return;
		}
		// 允许 "/msg xxx 中文"：只要含汉字就翻译（前缀由 ChatAi.outbound 原样保留）。
		if (false) {
			preview = null;
			previewSource = null;
			return;
		}
		long now = System.currentTimeMillis();
		if (!value.equals(pendingSource)) {
			pendingSource = value;
			pendingSince = now;
			return;
		}
		// 停顿 350ms 再请求，避免每敲一个字都发一次
		if (now - pendingSince < 350) {
			return;
		}
		busy = true;
		busySince = now;
		pendingSource = null;
		ChatAi.outbound(value, english -> {
			busy = false;
			if (english == null || english.isBlank()) {
				return;
			}
			preview = english;
			previewSource = value;
		});
	}

	public static void setPanelBounds(int x, int y, int w, int h) {
		panelX = x;
		panelY = y;
		panelW = w;
		panelH = h;
	}

	/** 鼠标点击是否落在候选面板上（点击即采用，绕开输入法吞掉 TAB 的情况）。 */
	public static boolean hitPanel(double mouseX, double mouseY) {
		return preview != null && mouseX >= panelX && mouseX <= panelX + panelW
			&& mouseY >= panelY && mouseY <= panelY + panelH;
	}

	public static boolean hasPreview() {
		return preview != null;
	}

	public static String previewFor(String currentValue) {
		return preview != null && currentValue != null && currentValue.equals(previewSource) ? preview : null;
	}

	public static boolean busy() {
		return busy;
	}

	/** 候选面板只显示译文部分：命令/玩家名前缀（如 "/msg _Erii "）不显示，但 TAB 采用时仍会拼回去。 */
	public static String displayFor(String currentValue) {
		String full = previewFor(currentValue);
		if (full == null || previewSource == null) {
			return full;
		}
		int cjk = firstCjk(previewSource);
		if (cjk > 0) {
			String prefix = previewSource.substring(0, cjk);
			if (full.startsWith(prefix)) {
				return full.substring(prefix.length());
			}
		}
		return full;
	}

	private static int firstCjk(String s) {
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c >= '\u4E00' && c <= '\u9FFF') {
				return i;
			}
		}
		return -1;
	}
	public static boolean adopt(ChatScreen screen) {
		Minecraft client = Minecraft.getInstance();
		if (client == null || screen == null) {
			return false;
		}
		String current = ((com.orqol.mixin.ChatScreenAccessor) screen).orqol$input().getValue();
		String value = previewFor(current);
		if (value == null) {
			return false;
		}
		((com.orqol.mixin.ChatScreenAccessor) screen).orqol$input().setValue(value);
		preview = null;
		previewSource = null;
		return true;
	}

	public static void clear() {
		preview = null;
		previewSource = null;
		pendingSource = null;
		pendingSince = 0L;
	}

	private static boolean containsCjk(String text) {
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c >= '\u4E00' && c <= '\u9FFF') {
				return true;
			}
		}
		return false;
	}
}
