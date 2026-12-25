package com.orqol.gui;

import java.util.List;

/** 背包底栏，中央 8 个入口保持服务器原图的实际分隔位置。 */
public final class NavigatorButtons {
	/** 点击后的动作类型。搜索和快速上架打开本地窗口。 */
	public enum Kind {
		COMMAND,
		OPEN_CATALOG_SEARCH,
		OPEN_AUCTION_SEARCH,
		OPEN_QUICK_LIST,
		OPEN_SOCIAL_SEARCH,
		NONE
	}

	/** 一个可执行动作：发服务器命令，或打开某个搜索弹窗。 */
	public record Action(Kind kind, String command) {
	}

	public enum Slot {
		SEARCH(0, 19, "focus/search",
			"物品目录",
			List.of("左键：中英文搜索物品", "Shift+左键：打开图鉴 (/catalog)", "右键：打开商店 (/store)")),
		JOURNAL(18, 19, "focus/journal",
			"日志",
			List.of("左键：打开日志 (/journal)")),
		MENU(36, 19, "focus/menu",
			"主菜单",
			List.of("左键：打开主菜单 (/?)", "右键：打开传送导航 (/navigator)")),
		PROFILE(54, 19, "focus/profile",
			"个人档案",
			List.of("左键：打开个人档案 (/profile)", "右键：打开衣橱 (/wardrobe)")),
		WARDROBE(72, 18, "focus/wardrobe",
			"衣橱",
			List.of("左键：打开衣橱 (/wardrobe)")),
		BADGES(89, 19, "focus/badges",
			"徽章",
			List.of("左键：打开徽章 (/badges)")),
		SOCIAL(107, 19, "focus/social",
			"社交",
			List.of("左键：打开社交菜单 (/social)", "右键：搜索玩家")),
		SPAWN(125, 19, "focus/balloon",
			"出生点",
			List.of("左键：返回出生点 (/spawn)", "Shift+左键：查看开放世界 (/navigator worlds)",
				"右键：传送到自己的领域 (/realm tp)")),
		REALMS(143, 19, "focus/realms",
			"领域",
			List.of("左键：打开领域列表 (/navigator realms)", "右键：管理领域成员 (/realm members)")),
		AUCTION(161, 19, "focus/auction",
			"拍卖行",
			List.of("左键：打开拍卖行 (/ah)", "Shift+左键：查找手中的物品 (/ah find)", "右键：搜索物品",
				"潜行+右键：快速上架")),
		PETS(179, 19, "focus/pets",
			"宠物",
			List.of("左键：打开宠物菜单 (/pets)")),
		STREAKS(197, 19, "focus/streaks",
			"每日连续任务",
			List.of("左键：查看每日连续任务 (/streaks)"));

		private final int x;
		private final int width;
		private final String hoverTexture;
		private final String title;
		private final List<String> details;

		Slot(int x, int width, String hoverTexture, String title, List<String> details) {
			this.x = x;
			this.width = width;
			this.hoverTexture = hoverTexture;
			this.title = title;
			this.details = details;
		}

		public int x() {
			return x;
		}

		public int width() {
			return width;
		}

		/** 悬浮时要叠在整条导航图上的按钮素材名（不含扩展名）。 */
		public String hoverTexture() {
			return hoverTexture;
		}

		public String title() {
			return title;
		}

		public List<String> details() {
			return details;
		}

		public List<String> details(boolean quickListEnabled) {
			return this == AUCTION && !quickListEnabled ? details.subList(0, details.size() - 1) : details;
		}
	}

	public static final int BAR_WIDTH = 216;
	public static final int BAR_HEIGHT = 16;
	public static final int HIT_HEIGHT = BAR_HEIGHT;
	private static final Slot[] SLOTS = Slot.values();

	// 176×166 背包内，配方书按钮的坐标为 (104, 61)。
	public static int left(int bookX, int screenWidth) {
		int centered = bookX - 104 + (176 - BAR_WIDTH) / 2;
		return Math.max(0, Math.min(centered, screenWidth - BAR_WIDTH));
	}

	public static int top(int bookY, int screenHeight) {
		int bottom = bookY - 61 + 166;
		return bottom + Math.clamp(screenHeight - bottom - BAR_HEIGHT, 0, 8);
	}

	private static final Action NONE = new Action(Kind.NONE, "");
	private static final Action OPEN_AUCTION_SEARCH = new Action(Kind.OPEN_AUCTION_SEARCH, "");
	private static final Action OPEN_QUICK_LIST = new Action(Kind.OPEN_QUICK_LIST, "");
	private static final Action OPEN_SOCIAL_SEARCH = new Action(Kind.OPEN_SOCIAL_SEARCH, "");

	private NavigatorButtons() {
	}

	/** 从右向左判断共用的黑色边线。 */
	public static Slot slotAt(int relativeX, int relativeY) {
		if (relativeY < 0 || relativeY >= HIT_HEIGHT) return null;
		for (int i = SLOTS.length - 1; i >= 0; --i) {
			Slot slot = SLOTS[i];
			if (relativeX >= slot.x && relativeX < slot.x + slot.width) return slot;
		}
		return null;
	}

	/**
	 * 按 26.3 的 SDL 鼠标按键编号分派：1 左键、3 右键，2（中键）和其它编号不归导航条处理。
	 * 返回 null 表示调用方应把这次点击交给下层界面。
	 */
	public static Action clickAction(int button, Slot slot, boolean shift) {
		return clickAction(button, slot, shift, true);
	}

	public static Action clickAction(int button, Slot slot, boolean shift, boolean quickListEnabled) {
		if (MouseButtons.isLeft(button)) {
			return leftClick(slot, shift);
		}
		if (MouseButtons.isRight(button)) {
			if (slot == Slot.AUCTION && shift && quickListEnabled) return OPEN_QUICK_LIST;
			return rightClick(slot);
		}
		return null;
	}

	/**
	 * Shift+左键为目录、拍卖行和出生点提供第二个动作。
	 */
	public static Action leftClick(Slot slot, boolean shift) {
		if (shift) {
			switch (slot) {
				case SEARCH:
					return command("catalog");
				case AUCTION:
					return command("ah find");
				case SPAWN:
					return command("navigator worlds");
				default:
					break;
			}
		}
		return switch (slot) {
			case SEARCH -> new Action(Kind.OPEN_CATALOG_SEARCH, "");
			case MENU -> command("?");
			case WARDROBE -> command("wardrobe");
			case PROFILE -> command("profile");
			case BADGES -> command("badges");
			case JOURNAL -> command("journal");
			case PETS -> command("pets");
			case REALMS -> command("navigator realms");
			case SOCIAL -> command("social");
			case AUCTION -> command("ah");
			case STREAKS -> command("streaks");
			case SPAWN -> command("spawn");
		};
	}

	/** 保留现有快捷动作，主菜单右键可直接打开传送导航。 */
	public static Action rightClick(Slot slot) {
		return switch (slot) {
			case MENU -> command("navigator");
			case SEARCH -> command("store");
			case PROFILE -> command("wardrobe");
			case REALMS -> command("realm members");
			case SOCIAL -> OPEN_SOCIAL_SEARCH;
			case AUCTION -> OPEN_AUCTION_SEARCH;
			case SPAWN -> command("realm tp");
			case WARDROBE, BADGES, JOURNAL, PETS, STREAKS -> NONE;
		};
	}

	private static Action command(String command) {
		return new Action(Kind.COMMAND, command);
	}
}
