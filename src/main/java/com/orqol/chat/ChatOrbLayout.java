package com.orqol.chat;

import com.orqol.lang.PlaceNames;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * ORB（Origin Realms Beyond）聊天栏快捷设家 + 表情选择器的几何与文案。
 *
 * <p>坐标基准来自 ORB 的 {@code config/fancymenu/customization/chat_layout.txt}，并用 26.3
 * 参考客户端实测校准：GUI 640×360、{@code chatWidth=1.0} 时，表情按钮在 (330,299)，
 * 设家按钮在 (330,278)，Faces / Symbols 页签在 (351,159)/(419,159)，面板在 (351,178)，
 * 文本在 (352,180)。表情面板的 5 个元素都锚在**表情按钮**上（不是聊天输入框）。
 *
 * <p>8.9.5 起按 OR+ 的统一界面规范做等比缩放：以 640×360 为设计画布，
 * {@code scale = min(width/640, height/360)}，缩放后居中（与主菜单/暂停/设置界面一致）。
 * 这样小 GUI 下按钮不会再显得过大，窗口尺寸变化时整套工具一起缩放。
 * 设计坐标原样保留（缩放只在绘制与命中检测时通过 scale/origin 做），640×360 时与 ORB 一致。
 *
 * <p>纯逻辑，无 Minecraft 依赖，自测直接调用。
 */
public final class ChatOrbLayout {
	public static final int DESIGN_WIDTH = 640;
	public static final int DESIGN_HEIGHT = 360;

	public static final int BUTTON_SIZE = 20;
	public static final int TAB_WIDTH = 69;
	public static final int TAB_HEIGHT = 18;
	public static final int PANEL_WIDTH = 137;
	public static final int PANEL_HEIGHT = 141;
	public static final int TEXT_WIDTH = 136;
	public static final int TEXT_HEIGHT = 138;

	/** 表情按钮距离聊天输入框顶部的偏移（实测 348 → 299，ORB 配置里写的 y=-47 被夹取了 2px）。 */
	public static final int EMOJI_TOP_OFFSET = 49;
	/** 设家按钮在表情按钮上方 21px（ORB 的 advanced_posy = elementposy - 21）。 */
	public static final int SET_HOME_GAP = 21;

	public static final int FACES_TAB_OFFSET_X = 21;
	public static final int TAB_OFFSET_Y = 140;
	public static final int SYMBOLS_TAB_OFFSET_X = 89;
	public static final int PANEL_OFFSET_X = 21;
	public static final int PANEL_OFFSET_Y = 121;
	public static final int TEXT_OFFSET_X = 22;
	public static final int TEXT_OFFSET_Y = 119;

	/**
	 * 10 列表情格的排版（按 ORB 真实运行时的 markdown 表格量得）：
	 * 首列起点 x+4；列宽 = 该列最宽字形的 font.width + 2（markdown 的左右各 1px 内边距）；
	 * 首行 y+5、行距 11；表格之间空行 +9。
	 * 直接写死 10px 列距会让装好服务器资源包后的 10px 表情互相贴住，右边还空一大块。
	 */
	public static final int GRID_COLUMNS = 10;
	public static final int GRID_LEFT_INSET = 4;
	public static final int GRID_TOP_INSET = 5;
	public static final int GRID_COLUMN_PADDING = 2;
	public static final int GRID_ROW_STEP = 11;
	public static final int GRID_BLANK_STEP = 9;

	public static final int HOME_MIN = 1;
	public static final int HOME_MAX = 10;
	public static final String DEFAULT_HOME_NAME = "home";
	public static final String HOMES_COMMAND = "homes";
	private static final Pattern LOCATION_FORMAT = Pattern.compile("§[0-9a-fk-orA-FK-OR]|[\uA457-\uA45A]");
	/** 页签汉化（8.9.6）：Faces → 表情，Symbols → 符号。 */
	public static final String FACES_TAB_LABEL = "表情";
	public static final String SYMBOLS_TAB_LABEL = "符号";

	public record Box(int x, int y, int width, int height) {
		public boolean contains(double px, double py) {
			return px >= x && px < x + width && py >= y && py < y + height;
		}
	}

	/**
	 * 一帧内的几何：所有 Box 都在 640×360 设计坐标里；屏幕上要乘 {@link #scale} 再加 origin。
	 * 命中检测请用 {@link #hit(Box, double, double)}（它会把屏幕坐标反变换回设计坐标）。
	 */
	public record Geometry(float scale, float originX, float originY,
			Box setHome, Box emojiButton, Box facesTab, Box symbolsTab, Box panel, Box text) {
		/** 设计坐标 → 屏幕坐标 */
		public float screenX(float designX) {
			return designX * scale + originX;
		}

		public float screenY(float designY) {
			return designY * scale + originY;
		}

		/** 屏幕坐标 → 设计坐标（点击命中用） */
		public float designX(double screenX) {
			return (float) ((screenX - originX) / scale);
		}

		public float designY(double screenY) {
			return (float) ((screenY - originY) / scale);
		}

		public boolean hit(Box designBox, double screenX, double screenY) {
			return designBox.contains(designX(screenX), designY(screenY));
		}

		/** 名称只作显示。展开表情时右侧被面板占用，改为贴着小屋上沿右对齐。 */
		public Box homeTag(int textWidth, boolean pickerOpen) {
			int right = setHome.x() + setHome.width();
			int height = 15;
			if (pickerOpen) {
				int width = Math.min(textWidth + 6, right - 2);
				return new Box(right - width, setHome.y() - height - 2, width, height);
			}
			int x = right + 2;
			return new Box(x, setHome.y() + (setHome.height() - height) / 2,
				Math.min(textWidth + 6, DESIGN_WIDTH - x - 2), height);
		}
	}

	private ChatOrbLayout() {
	}

	/**
	 * ORB 的 advanced_posx：{@code chatWidth × 280 + 40 + 10}。chatWidth 是原版 0..1 的「聊天宽度」选项。
	 * 它**不是**相对聊天输入框，而是绝对 GUI 坐标；26.3 的输入框改成整宽后仍照 ORB 的旧公式。
	 */
	public static int emojiButtonX(double chatWidth) {
		double c = Math.max(0.0, Math.min(1.0, chatWidth));
		return (int) Math.floor(c * 280.0 + 50.0 + 1.0E-9);
	}

	/** OR+ 的统一界面缩放：640×360 设计画布等比缩放并居中。 */
	public static float scaleFor(int screenWidth, int screenHeight) {
		return Math.min(screenWidth / (float) DESIGN_WIDTH, screenHeight / (float) DESIGN_HEIGHT);
	}

	/**
	 * @param screenWidth  Screen.width
	 * @param screenHeight Screen.height
	 * @param chatWidth    options.chatWidth().get()（0..1）
	 */
	public static Geometry compute(int screenWidth, int screenHeight, double chatWidth) {
		float scale = scaleFor(screenWidth, screenHeight);
		float originX = (screenWidth - DESIGN_WIDTH * scale) / 2.0F;
		float originY = (screenHeight - DESIGN_HEIGHT * scale) / 2.0F;

		int bx = emojiButtonX(chatWidth);
		int by = DESIGN_HEIGHT - 12 - EMOJI_TOP_OFFSET;
		Box emoji = new Box(bx, by, BUTTON_SIZE, BUTTON_SIZE);
		Box setHome = new Box(emoji.x(), emoji.y() - SET_HOME_GAP, BUTTON_SIZE, BUTTON_SIZE);
		Box faces = new Box(emoji.x() + FACES_TAB_OFFSET_X, emoji.y() - TAB_OFFSET_Y, TAB_WIDTH, TAB_HEIGHT);
		Box symbols = new Box(emoji.x() + SYMBOLS_TAB_OFFSET_X, emoji.y() - TAB_OFFSET_Y, TAB_WIDTH, TAB_HEIGHT);
		Box panel = new Box(emoji.x() + PANEL_OFFSET_X, emoji.y() - PANEL_OFFSET_Y, PANEL_WIDTH, PANEL_HEIGHT);
		Box text = new Box(emoji.x() + TEXT_OFFSET_X, emoji.y() - TEXT_OFFSET_Y, TEXT_WIDTH, TEXT_HEIGHT);
		return new Geometry(scale, originX, originY, setHome, emoji, faces, symbols, panel, text);
	}

	// ------------------------------------------------------------------
	// 快捷设家：命令、编号、文案
	// ------------------------------------------------------------------

	public static int clampHomeNumber(int number) {
		return Math.max(HOME_MIN, Math.min(HOME_MAX, number));
	}

	/** 只把已识别的地名映射为固定前缀，不把标题文字或领域主人名拼进命令。 */
	public static String homePrefix(String location, String fallback) {
		if (location == null || location.isBlank()) return fallback;
		String place = LOCATION_FORMAT.matcher(location).replaceAll("").strip();
		if (PlaceNames.isPlayerRealm(place)) return "H";
		if (PlaceNames.isOriginIsles(place) || place.equals("Town Hall") || place.equals("Wizard Tower")) {
			return "OI";
		}
		return switch (place.toLowerCase(Locale.ROOT).replace("open world", "openworld")) {
			case "openworld red", "red openworld" -> "OR";
			case "openworld yellow", "yellow openworld" -> "OY";
			case "openworld green", "green openworld" -> "OG";
			case "openworld blue", "blue openworld" -> "OB";
			case "openworld orange", "orange openworld" -> "OO";
			case "openworld purple", "purple openworld" -> "OP";
			default -> fallback;
		};
	}

	public static String homeBase(String homeName) {
		return homeName == null || homeName.isBlank() ? DEFAULT_HOME_NAME : homeName.trim();
	}

	public static String homeLabel(String homeName, int homeNumber) {
		return homeBase(homeName) + clampHomeNumber(homeNumber);
	}

	public static String homeCommand(String label, boolean delete) {
		return (delete ? "delhome " : "sethome ") + label;
	}

	/**
	 * ORB 的 Sethome Scroll 监听器：滚轮向上（scrollY &gt; 0）才 +1（&lt;10 时），向下才 -1（&gt;1 时）。
	 */
	public static int scrollHomeNumber(int current, double scrollY) {
		int now = clampHomeNumber(current);
		if (scrollY > 0) {
			return Math.min(HOME_MAX, now + 1);
		}
		if (scrollY < 0) {
			return Math.max(HOME_MIN, now - 1);
		}
		return now;
	}
}
