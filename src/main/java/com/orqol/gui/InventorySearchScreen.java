package com.orqol.gui;

import com.orqol.crafting.CatalogSearch;
import com.mojang.blaze3d.platform.InputConstants;
import com.orqol.lang.ChatAi;
import com.orqol.lang.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * 背包导航条搜索弹窗：目录左键搜图鉴，拍卖行和社交按钮右键分别搜物品、玩家。
 *
 * <p>弹窗位于背包导航栏下方，右上角的关闭图标和点击区域使用相同坐标。
 *
 * <p>输入回车后发送服务器命令（{@code /ah find <text>} 或 {@code /profile <user>}），
 * 然后关闭弹窗回到原背包界面；X 或 ESC 只关闭弹窗。
 *
 * <p>拍卖行中文搜索复用图鉴的英文关键词和物品候选。没有候选时，提交后再查
 * 拍卖词典，必要时使用已配置的在线翻译。英文输入直接提交。
 */
public final class InventorySearchScreen extends Screen {
	/** 玩家名与拍卖行英文原文不参与选词。 */
	public enum Mode {
		CATALOG("搜索物品图鉴", "中文或英文名称", "catalog search", "回车搜索 · ↑↓ 选词"),
		ITEM("搜索拍卖行", "输入物品名…", "ah find", "建议使用英文搜索"),
		USER("搜索玩家", "输入玩家名…", "profile", null);

		private final String title;
		private final String hint;
		private final String command;
		private final String searchTip;

		Mode(String title, String hint, String command, String searchTip) {
			this.title = title;
			this.hint = hint;
			this.command = command;
			this.searchTip = searchTip;
		}

		public String title() {
			return title;
		}

		public String hint() {
			return hint;
		}

		public String command() {
			return command;
		}

		public String searchTip() {
			return searchTip;
		}

		public java.util.List<CatalogSearch.Choice> choices(String text) {
			return this == CATALOG || (this == ITEM && Lang.hasCjk(text))
				? CatalogSearch.choices(text) : java.util.List.of();
		}
	}

	private static final String NO_API_MESSAGE = "词库未命中，请在 O 键设置开启在线翻译";
	private static final String TRANSLATING_MESSAGE = "正在翻译…";
	private static final String TRANSLATE_FAILED_MESSAGE = "翻译失败，无法搜索该内容";

	private InventorySearchLayout layout;
	private final Screen parent;
	private final Mode mode;
	private EditBox input;
	/** 弹窗底部状态行；null 时显示 mode 的常驻英文搜索提示。 */
	private String status;
	private int statusColor;
	private boolean waitingForTranslation;
	/** 输入变化/关闭窗口时递增，丢弃已经过期的 API 回调。 */
	private int requestSerial;
	private java.util.List<CatalogSearch.Choice> choices = java.util.List.of();
	private int selected = -1;

	public InventorySearchScreen(Screen parent, Mode mode) {
		super(Component.literal(MenuText.tr(mode.title())));
		this.parent = parent;
		this.mode = mode;
	}

	@Override
	protected void init() {
		// 与 InventoryMenuButtonMixin 用同一个锚点，配方书展开时两者一同向右移动。
		int bookX = (this.width - 176) / 2 + 104, bookY = (this.height - 166) / 2 + 61;
		if (this.parent instanceof InventoryScreen inventory) {
			if (inventory.width != width || inventory.height != height) inventory.resize(width, height);
			var book = inventory.getRecipeBookButtonPosition();
			bookX = book.x();
			bookY = book.y();
		}
		layout = InventorySearchLayout.belowBar(NavigatorButtons.left(bookX, width),
			NavigatorButtons.top(bookY, height), height);
		String previous = input == null ? "" : input.getValue();
		this.input = new EditBox(this.font, layout.fieldX() + 2, layout.fieldY() + 2,
			layout.fieldWidth() - 4, 10, Component.literal(MenuText.tr(this.mode.title())));
		this.input.setBordered(false);
		this.input.setMaxLength(mode == Mode.CATALOG ? 80 : 256);
		this.input.setTextColor(0xFFE0E0E0);
		this.input.setTextShadow(false);
		this.input.setValue(previous);
		this.input.setResponder(value -> {
			this.status = null;
			this.statusColor = 0;
			this.waitingForTranslation = false;
			this.requestSerial++;
			choices = mode.choices(value);
			selected = CatalogSearch.initialSelection(choices);
			if (!value.isBlank() && (mode == Mode.CATALOG || !choices.isEmpty())) showChoice();
		});
		addRenderableWidget(this.input);
		setInitialFocus(this.input);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick) {
		if (this.parent == null) return;
		// 矮窗口上移背包时，将原版渐变遮罩的底色补到窗口边缘。
		int lift = layout.lift();
		if (lift > 0) graphics.fill(0, height - lift, width, height, 0xD0101010);
		graphics.pose().pushMatrix();
		try {
			graphics.pose().translate(0, -lift);
			this.parent.extractBackground(graphics, mouseX, mouseY + lift, partialTick);
		} finally {
			graphics.pose().popMatrix();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
			float partialTick) {
		if (this.parent != null) {
			graphics.pose().pushMatrix();
			try {
				graphics.pose().translate(0, -layout.lift());
				this.parent.extractRenderState(graphics, -1, -1, partialTick);
			} finally {
				graphics.pose().popMatrix();
			}
		}
		graphics.nextStratum();

		var panel = layout.panel();
		if (layout.compact()) {
			DialogUi.fill(graphics, panel, DialogUi.BLACK);
			DialogUi.fill(graphics, panel.inset(1), 0xFF636363);
			DialogUi.fill(graphics, panel.inset(2), 0xFF383838);
			DialogUi.fill(graphics, panel.at(2, 2, panel.w() - 4, 18), 0xFF4E4E4E);
			DialogUi.label(graphics, font, panel.at(7, 3, 55, 16), mode.title(), DialogUi.WHITE, false);
		} else {
			DialogUi.panel(graphics, font, panel, mode.title(), true);
			DialogUi.icon(graphics, panel, switch (mode) {
				case CATALOG -> NavigatorButtons.Slot.SEARCH;
				case ITEM -> NavigatorButtons.Slot.AUCTION;
				case USER -> NavigatorButtons.Slot.SOCIAL;
			});
		}
		DialogUi.close(graphics, layout.close(), layout.hitsClose(mouseX, mouseY));
		boolean enabled = !waitingForTranslation && !input.getValue().isBlank()
			&& (mode != Mode.CATALOG || selected >= 0);
		DialogUi.button(graphics, font, layout.submit(), "搜索", enabled ? DialogUi.Tone.BLUE : DialogUi.Tone.DISABLED,
			layout.submit().contains(mouseX, mouseY));
		int fieldX = layout.fieldX();
		int fieldY = layout.fieldY();
		int fieldWidth = layout.fieldWidth();
		int fieldHeight = 14;
		int border = this.input.isFocused() ? 0xFFFFFFFF : 0xFFA0A0A0;
		graphics.fill(fieldX, fieldY, fieldX + fieldWidth, fieldY + fieldHeight, border);
		graphics.fill(fieldX + 1, fieldY + 1, fieldX + fieldWidth - 1,
			fieldY + fieldHeight - 1, 0xFF000000);
		if (this.input.getValue().isEmpty()) {
			graphics.text(this.font, MenuText.tr(this.mode.hint()), fieldX + 3, fieldY + 3,
				0xFF999999, false);
		}
		String tip = status != null ? status : mode.searchTip() != null ? mode.searchTip() : "输入玩家名后按回车查看资料";
		DialogUi.label(graphics, font, layout.tip(), tip, status == null ? 0xFFC6C6C6 : statusColor, false);

		// 底色和边框已经画好，这里只负责把原版 EditBox 的文字/光标叠上去。
		graphics.nextStratum();
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (MouseButtons.isLeft(event.button()) && layout.hitsClose(event.x(), event.y())) {
			onClose();
			return true;
		}
		if (MouseButtons.isLeft(event.button()) && layout.submit().contains(event.x(), event.y())) {
			submit();
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
			submit();
			return true;
		}
		if (!choices.isEmpty() && (event.key() == InputConstants.KEY_UP || event.key() == InputConstants.KEY_DOWN)) {
			boolean down = event.key() == InputConstants.KEY_DOWN;
			if (selected < 0) selected = down ? 0 : choices.size() - 1;
			else selected = Math.floorMod(selected + (down ? 1 : -1), choices.size());
			showChoice();
			return true;
		}
		return super.keyPressed(event);
	}

	private void showChoice() {
		if (choices.isEmpty()) {
			setStatus("未匹配，请换词或用英文", 0xffffad72);
			return;
		}
		if (selected < 0) {
			setStatus("↑↓ 选择物品或换词", 0xffffad72);
			return;
		}
		var choice = choices.get(selected);
		String prefix = choices.size() > 1 ? "↑↓ " + (selected + 1) + "/" + choices.size() + " " : "";
		String label = switch (choice.match()) {
			case KEYWORD -> MenuText.tr("模糊搜索") + " · " + choice.english();
			case EXACT -> choice.english();
			case SUGGESTION -> choice.chinese() + " · " + choice.english();
		};
		setStatus(font.plainSubstrByWidth(prefix + label, layout.tip().w()), 0xff9adebc);
	}

	private void submit() {
		if (this.waitingForTranslation || RequestConfirmScreen.visible()) {
			return;
		}
		String text = this.input.getValue() == null ? "" : this.input.getValue().trim();
		if (text.isEmpty()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || minecraft.getConnection() == null) {
			onClose();
			return;
		}
		// 去掉控制字符，命令里的参数不能把聊天框切行。
		text = text.replaceAll("[\\r\\n\\t]", " ").trim();
		if (text.isEmpty()) {
			return;
		}
		if (this.mode == Mode.CATALOG || !choices.isEmpty()) {
			if (selected >= 0) sendAndClose(choices.get(selected).english());
			else showChoice();
			return;
		}
		if (this.mode == Mode.ITEM && Lang.hasCjk(text)) {
			String dictionary = Lang.englishForChinese(text);
			if (dictionary != null) {
				sendAndClose(dictionary);
				return;
			}
			if (!ChatAi.apiConfigured()) {
				setStatus(NO_API_MESSAGE, 0xFFFF6B6B);
				return;
			}
			beginApiTranslation(text);
			return;
		}
		sendAndClose(text);
	}

	private void beginApiTranslation(String text) {
		this.waitingForTranslation = true;
		this.status = TRANSLATING_MESSAGE;
		this.statusColor = 0xFFB0B0B0;
		int serial = ++this.requestSerial;
		ChatAi.searchTerm(text, english -> {
			if (serial != this.requestSerial) {
				return;
			}
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft == null || minecraft.gui == null || minecraft.gui.screen() != this) {
				return;
			}
			this.waitingForTranslation = false;
			if (english == null || english.isBlank()) {
				setStatus(TRANSLATE_FAILED_MESSAGE, 0xFFFF6B6B);
				return;
			}
			sendAndClose(english);
		});
	}

	private void sendAndClose(String query) {
		String clean = query == null ? "" : query.replaceAll("[\\r\\n\\t]", " ").trim();
		if (clean.isEmpty()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		onClose();
		if (minecraft.gui.screen() == parent) {
			NavigatorReturn.send(minecraft, this.mode.command() + " " + clean);
		}
	}

	private void setStatus(String message, int color) {
		this.status = message;
		this.statusColor = color;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		this.requestSerial++;
		this.waitingForTranslation = false;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null && minecraft.gui != null) {
			minecraft.gui.setScreen(this.parent);
		}
	}
}
