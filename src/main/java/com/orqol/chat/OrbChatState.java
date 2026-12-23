package com.orqol.chat;

/**
 * ORB 聊天栏表情选择器的跨界面状态（对应 ORB 的 user_variables：emoji_picker / emoji）。
 *
 * <p>ORB 把这两个值放在 FancyMenu 的 user_variables 里，ChatScreen 重新打开时不会重置：
 * 面板开着就还开着，上次是 Symbols 页就还是 Symbols。这里用静态字段照同样的语义实现。
 */
public final class OrbChatState {
	private static volatile boolean pickerOpen;
	private static volatile OrbEmojiCatalog.Tab tab = OrbEmojiCatalog.Tab.FACES;

	private OrbChatState() {
	}

	public static boolean isPickerOpen() {
		return pickerOpen;
	}

	public static void setPickerOpen(boolean open) {
		pickerOpen = open;
	}

	public static boolean togglePicker() {
		pickerOpen = !pickerOpen;
		return pickerOpen;
	}

	public static OrbEmojiCatalog.Tab tab() {
		return tab;
	}

	public static void setTab(OrbEmojiCatalog.Tab next) {
		tab = next == null ? OrbEmojiCatalog.Tab.FACES : next;
	}

	/** 自测/写日志用，不参与逻辑。 */
	public static void reset() {
		pickerOpen = false;
		tab = OrbEmojiCatalog.Tab.FACES;
	}
}
